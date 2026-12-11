# المرحلة 1 — جرد مسارات التنفيذ والعقود الأساسية (1.1–1.6)

الحالة: **منفّذ محلياً + مختبر محلياً (53 اختبار وحدة)**. لم يُشغَّل بناء Gradle/Android كامل ولا اختبارات جهاز/CI في هذه الجلسة (لا يوجد Android SDK ولا شبكة). لا يوجد تغيير في السلوك الظاهر للمستخدم.

## 1.1 جرد المسارات ونقاط الاستدعاء

| المجال | الموقع | الملاحظة |
|---|---|---|
| إنشاء `DurableTask` لكل رسالة دردشة مقبولة | `ui/viewmodel/ChatViewModel.kt` (~3756) | السلوك القديم: كل رسالة مقبولة تملك مهمة دائمة (الراية `DURABLE_CHAT_TASK_ADMISSION`) |
| تمرير الهوية إلى حلقة الوكيل | `ChatViewModel` → `runChatAgentLoop` → `AgentLoop.run(durableTaskId, durableTaskRunId)` | جديد: يُمرَّر `taskId/taskRunId` فقط (لا `stepId` عمداً) |
| بدء الرسم البياني | `AgentLoop` (3 استدعاءات `ExecutionStatusBus.onGraphStarted`) | كانت بلا `taskId/runId`؛ تمرّرهما الآن عند توفرهما |
| المنسّق القديم | `ProductionAgentOrchestrator` | يستخدم `executionId` كـ `taskId` و`runId` معاً (aliasing مخزَّن) |
| عامل المهام الدائمة | `DurableTaskManager` | `executionId = currentRunId ?: taskId`، `sessionId = projectId ?: taskId` |
| إسقاط تشغيل الوكيل | `data/run/AgentRunStore.kt` (+ `AgentRunMapper`) | الجدول بلا أعمدة `taskId/taskRunId`؛ رأس الجلسة `trace-<executionId>` |
| الأرشيف | `core/ExecutionTraceArchive.kt` | يحمل الآن `schemaVersion` لكل حدث (2؛ القديم = 1) |
| سجل التدقيق | `ExecutionAuditLog` (سلسلة HMAC jsonl) | بلا إصدار؛ **لم يُمسّ عمداً** |
| مستطلعات العمليات الخارجية | `ExternalOperationPollerRegistry.register` / `beginExternalOperation` | **بلا مستدعين في الإنتاج** (بنية غير موصولة) |
| GenUI | بوابة GenUI تُستعمل في `ChatViewModel` فقط | |

## معاني `runId` الثلاثة (لا تُخلَط)
1. معرّف تشغيل المهمة الدائمة (`ExecutionTraceEvent.runId`, `AgentEvent.runId`, `ExecutionGovernanceAudit.runId`).
2. `AgentRunEntity.id` / `AgentRunEventEntity.runId` = معرّف رأس تتبّع محلي (`trace-<executionId>` أو UUID) — ليس taskRunId ولا W3C trace id.
3. `runId = traceId` في استدعاءات `UniversalRuntimeTrace` داخل `AgentLoop`.

## 1.2 `AgentExecutionIdentity` — `core/AgentExecutionIdentity.kt`
هوية موحّدة (taskId, taskRunId, stepId, executionId, traceId, messageId, sessionId, parent*) مع `validate(STRICT | LEGACY_TOLERANT)`، و`aliasGaps()`، و`AgentExecutionIdentityResolver`. `runId` بلا `taskId` لا يُرقّى إلى هوية (ثغرة `ORPHAN_RUN_ID_WITHOUT_TASK`). `traceId` يبقى null للقديم.

## 1.3 `CanonicalTaskEvent` — `core/CanonicalTaskEvent.kt`
العقد: `schemaVersion=1`، `sequence` تُسند من قاعدة البيانات لاحقاً (المحوّلات تتركها null)، معاينة الحمولة ≤ 500 حرف، تصنيف `GOVERNING/DISPLAY` شامل لكل `ExecutionTraceKind` (المجهول ⇒ GOVERNING)، ونطاقات مطلوبة لكل نوع.

## 1.4 النماذج والمحوّلات
`CanonicalEventMapper` (من `ExecutionTraceEvent` و`AgentEvent`)، `AgentRunCanonicalAdapter` (من صف `agent_run_events` — بلا هوية مهمة ⇒ `NoTaskScope` ولا يُنسخ معرّف الرأس إلى أي معرّف قانوني)، `CanonicalTaskEventCodec` (JSON مع تحمّل الحقول المجهولة، ورفض الإصدار الأحدث كـ `UnsupportedVersion`، وغياب الإصدار = `Corrupt`).

## 1.5 الإصدارات والترحيل — `core/PersistedContractVersions.kt`
سجل لكل عقد مخزَّن + اختبار مصدر يتحقق من تطابق الأرقام مع التصريحات الفعلية:
AiriDatabase v20، AgentRunDatabase v3 (إسقاط غير حاكم)، DurableTaskFileDocument 1، checkpoint 1، TaskContinuitySnapshot 1، AgentTrace 2، أرشيف الأحداث 2، CanonicalTaskEvent 1، ExecutionAuditLog غير مُصدَّر.
اختبارات حارسة: `fallbackToDestructiveMigration` مسموح فقط في `AgentRunStore.kt`، ولا `DROP TABLE/COLUMN` على جداول `durable_*`/`agent_run*`.

### نتائج/مخاطر مكتشفة (غير مُعالَجة لأنها خارج النطاق أو تحتاج بيئة)
- **مخططات Room 15–20 غائبة** من `app/schemas/com.airi.assistant.memory.AiriDatabase/` (الموجود حتى `14.json` بينما الإصدار 20). لم تُختلق؛ تُولَّد بـ `./gradlew :app:kspDebugKotlin`/`assembleDebug` ثم تُرفع.
- `AgentRunDatabase` يستخدم `fallbackToDestructiveMigration(true)` — مقبول لأنه إسقاط غير حاكم، وموثَّق ومحروس باختبار.
- في Phase 2: المحرّر القانوني يجب أن يقرّر سياسة أحداث `ProductionAgentOrchestrator` المُدمجة المعرّفات (STRICT يرفضها).
- الهوية تُمرَّر من مسار الدردشة فقط.

## 1.6 رايات الميزات — `core/AgentFeatureFlags.kt`
11 راية، كلها **false** افتراضياً عدا `CANONICAL_EXECUTION_IDENTITY` (**true**، الوحيدة المستهلَكة حالياً: تمرير `taskId/taskRunId` في ChatViewModel والتحقق الصارم في المحوّل الحي). كل راية لها `fallback` موثَّق وتبعيات (writer/admission/router → identity؛ projection/reconciler/genui journal → writer؛ external reconciliation → task reconciler؛ detail UI → projection). التخزين: `SharedPreferencesAgentFeatureFlagStore` (يُربط في `AIRIApplication`). اختبار يثبت أن تبديل كل الرايات لا يغيّر الأحداث المخزّنة ولا يحذف شيئاً.

## بوابة المرحلة 1
- لا تغيير سلوكي ظاهر: الراية الوحيدة المفعّلة تضيف معرّفات اختيارية فقط لحدث `onGraphStarted`.
- لا خلط بين taskRunId / traceId / executionId: مغطى باختبارات المحوّلات.
- الجرد: مكتمل أعلاه.

## ما لم يُتحقق منه
بناء Gradle الكامل، اختبارات Android/Instrumentation، وتعديلات `ChatViewModel`/`AgentLoop`/`AIRIApplication`/`ExecutionTraceArchive` (تحقق نصي + اختبارات مصدر فقط، ولم تُصرَّف مع Android). شغّل `./gradlew testDebugUnitTest` محلياً أو في CI.
