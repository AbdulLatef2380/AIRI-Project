# المرحلة الخامسة — خطة تنفيذ سجل الأدلة والخصوصية والمهام الفرعية وGenUI

> **للعاملين الآليين:** نفّذ المهام بالتسلسل، واختبر كل عقد قبل الانتقال لما يعتمد عليه. استخدم checkboxes لتسجيل التقدم.

**الهدف:** إكمال 5.4–5.6 على `main` الحالي، بوصل سجل الأدلة والأداة والمهام الفرعية ووثيقة GenUI وArtifacts مع ضمان الخصوصية.

**المعمارية:** يحتفظ `CanonicalTaskEvent` بسجل الأدلة؛ حالة الأداة تتحقق من transitions وهوية ثابتة قبل التسجيل. يحمل child lineage والميزانية في عقد مستقل وتبقى سجلاته منفصلة قابلة للاسترجاع. تُخزن GenUI كوثيقة مستقلة محققة مرتبطة بـmessage part، وتستخدم Artifact IDs فقط.

**التقنية:** Kotlin/JVM، Android/Room، Jetpack Compose، Coroutines، Gson.

**المواصفات:** `docs/specs/PHASE5_EVIDENCE_LINEAGE_GENUI_AR.md`.

## القيود العامة

- كل payload غير موثوق؛ لا تحفظ raw secrets ولا تنفذ code من GenUI.
- لا توسع صلاحيات child؛ أدواته لا تتجاوز `allowedTools` للأب.
- schema/message records القديمة قابلة للقراءة، ولا هجرة DB إلا إذا أثبتت الحاجة.
- حد GenUI الدائم 64 KiB؛ العمق/عدد العقد لا يتجاوزان الحدود الموثقة في compiler.
- تظل سجلات المطور معزولة ولا تُعرض في `UserEvidenceEntry`.
- commit/push إلى `main` عادي فقط؛ لا force-push.

## نقاط المراجعة

1. طلب أداة مكرر أو اختلاف اسم الأداة لنفس `actionId` يجب رفضه دون بدء أو terminal زائف.
2. cancellation أو timeout أثناء output/action لا يتحول إلى success، ويُغلق كل action مفتوح.
3. أخطاء الهجرة/deserialize/renderer version غير المدعوم ترفض العرض وتحتفظ بالسجل بدل إسقاطه أو تخمينه.
4. تجاوز الميزانية المتزامن من sibling children لا يتجاوز حد الأب بسبب فحص محلي غير ذري.
5. artifact ID موجود لكنه يعود لمالك/project/task/run مختلف يجب ألا يقرأ أو يعرض من GenUI.

---

### المهمة 1: إكمال عقد ودورة دليل الأداة (5.4)

**الملفات المتوقع تعديلها:** `ExecutionTraceBuffer.kt`, `ExecutionToolTraceLifecycle.kt`, `ExecutionStatusBus.kt`, `CanonicalTaskEvent.kt`, `CanonicalEventMapper.kt`, `TraceEventContract.kt`, `AgentTrace`/projectors ذات `when` exhaustive.
**الاختبارات:** `ExecutionToolTraceLifecycleTest`, `ExecutionToolTraceLifecycleTest` (new cases), `ExecutionTraceGatewayTest`, canonical mapping tests.

- [ ] اختبار حالات requested→validated→approval→started→output→terminal→verification، ثبات `actionId` و`toolName`، ورفض transition مكرر/متضارب.
- [ ] تشغيل `./gradlew :app:testDebugUnitTest --tests 'com.airi.assistant.core.ExecutionToolTraceLifecycleTest' --tests 'com.airi.assistant.core.ExecutionToolTraceLifecycleTest'` لإثبات الفشل قبل التعديل.
- [ ] إضافة أنواع أحداث compatible (validated/unknown/verification completed) وتوسيع آلة الحالة لإثبات tool identity، مع إبقاء enums القديمة قابلة للاسترجاع.
- [ ] وصل validation/approval/start/output/terminal والتحقق في المسارات الفعلية للأدوات، لا في الاختبارات وحدها؛ استعمل نفس `actionId`، ونقّح قبل append.
- [ ] شغّل اختبارات lifecycle وcanonical mapping ذات الصلة، ثم `git diff --check`.

### المهمة 2: privacy projection وحدود التخزين (5.4)

**الملفات المتوقع تعديلها:** `PrivacyGuard.kt`, `UserEvidenceProjection.kt`, `TaskEventWriter.kt`, `AgentFileHistory.kt`, `ArtifactManager.kt`, اختبارات الخصوصية/Artifact.

- [ ] أضف regressions لكشف secret marker بعد حد preview، أسرار tool args/provider/stacktrace/file history وArtifact description/preview.
- [ ] شغّل اختبارات `PrivacyGuardTest`, `PrivacyGuardTraceRedactionTest`, `UserEvidenceProjectionTest`, `ArtifactProvenanceTest` للتحقق من أن الحالات تكشف الفجوات.
- [ ] وحّد redaction قبل التخزين والتحقق من UTF-8/الحجم قبل كتابة الملف؛ افصل output reference عن user-facing prose، ولا تعرض developer diagnostics.
- [ ] اكمل التحقق من الملكية/hash/magic bytes على كل القراءة والاسترجاع/الحذف، مع عدم كشف المسار الداخلي أو رفض legacy metadata بطريقة تكسر reload.
- [ ] شغّل اختبارات الخصوصية والـArtifact كاملة وراجع السلوك التوافقي.

### المهمة 3: lineage والميزانية والملكية (5.5)

**الملفات المتوقع تعديلها:** `SubAgentContext.kt`, `SubAgentAuthorization.kt`, `SubAgentRegistry.kt`, `SubAgentTraceAdapter.kt`, `ProductionAgentOrchestrator.kt`, `SharedCognitiveBus.kt`, timeline/read model، واختبارات subagent.

- [ ] أضف اختبارات lineage immutable ذات الحقول الستة، والعمق الأقصى، والوقت monotonic غير المتجدد، والتزامن/token reserve ذري، وتقاطع الأدوات.
- [ ] شغّل `SubAgentRegistryConcurrencyTest` و`SubAgentTraceAdapterTest` واختبارات جديدة لإثبات الفشل.
- [ ] مرر lineage والbudget scope عبر إنشاء child/delegation/retry؛ child ينتج identity مستقلًا ويمتلك trace منفصلًا، والأب يحتفظ بمرجع child واحد فقط.
- [ ] اجعل authorization fail-closed لحدود أدوات الأب، واستخدم shared concurrency/token budget، وstructured cancellation مع event terminal typed.
- [ ] وفر projection شجري يحمّل child history بطلب منفصل ويحفظه بعد parent completion؛ لا تكرر تفاصيل child في timeline الأب.
- [ ] أضف اختبارات bus تمنع payload غير المنقح وتثبت task/run/execution/action correlation، ثم أعد اختبارات المجموعة.

### المهمة 4: عقد GenUI الدائم والتحقق (5.6)

**الملفات المتوقع تعديلها:** `GenerativeUiSchema.kt` أو ملفات document/codec جديدة، `ChatMessageParts.kt`, `GenerativeUiMessageProjectionPolicy.kt`, `ChatViewModel.kt`, renderer/source gate، اختبارات codec/compiler/presentation.

- [ ] أضف اختبارات document metadata/owner/version/actions/refs، حجم 64 KiB، العمق والمكونات allowlisted، unknown version/component/action، code payload، artifact ownership failure، serialize/reload.
- [ ] نفّذ `GenUiDocument` codec مستقلاً deterministic مع schema/renderer versions وحالة validation وعقود actions ومراجع artifact/data فقط.
- [ ] ضمّن مستندًا validated مع `GenUiMessagePart.documentReference` في persistence الفعلية بعد معرفة messageId، واحتفظ بنص الرسالة منفصلًا؛ اربط task/run/message/execution.
- [ ] اجعل renderer يقبل document reloaded بعد إعادة تحقق ownership/schema/version ولا يعيد compile نص الرسالة كسلطة بديلة.
- [ ] اربط كل interaction بـdocument/component/action identity؛ فالأفعال المحلية آمنة محليًا، والموافقة عبر ApprovalContract، وأي عمل خارجي يعاد إلى ToolOperation/policy.
- [ ] شغّل اختبارات GenUI وChatMessageParts persistence.

### المهمة 5: Artifact references والربط الشامل

**الملفات المتوقع تعديلها:** `ArtifactManager.kt`, `ArtifactProvenance.kt`, `ArtifactEntity.kt` عند الضرورة، `ChatMessageParts.kt`, `ChatViewModel.kt`, `GenUiArtifactWorkspace.kt`.

- [ ] أضف tests لـartifact references من GenUI، محتوى كبير لا يدخل document، واستعادة الملف بعد تعديل bytes/hash/path/owner.
- [ ] اربط create/list/read/open/delete بمحدد owner/project/task/run/execution وتحقق magic/hash، واجعل reference منسوخًا من المستند canonical.
- [ ] أضف migration additive فقط إذا احتاجت entity columns؛ حدّث schema export وmigration tests.
- [ ] أعد اختبارات artifacts وGenUI بعد دمج العقدين.

### المهمة 6: التكامل والتحقق والتسليم

**الملفات المتوقع تعديلها:** integration tests, `docs/PHASE5_AUDIT_AR.md`, capability map/spec/plan/tasklist.

- [ ] أضف test end-to-end JVM من tool request حتى verification plus privacy، وشجرة child منفصلة مع cancellation/history، وGenUI message/document/action/artifact reload.
- [ ] شغّل الاختبارات الموجهة ثم `./gradlew :app:testDebugUnitTest` و`./gradlew :app:assembleDebug` و`git diff --check`.
- [ ] راجع الأسرار والملفات المولدة وschema migration وجميع call sites؛ سجّل بدقة اختبارات غير متاحة.
- [ ] حدّث audit إلى delivered/verified with evidence. افحص status/diff، commit الملفات المقصودة فقط مع attribution إذا كان session policy ينطبق، ادفع `main` بدفع عادي، وتحقق من SHA البعيد وCI المتاح.
