# AIRI Response Stability Implementation Plan

> **For agentic workers:** تنفيذ الخطوات بالترتيب داخل الفرع `main`؛ لا تبدأ push إلا بعد اجتياز جميع بوابات الاختبار.

**Goal:** استكمال إصلاح دورة الاستجابة ذات النتائج النهائية typed والمربوطة بطلبها ومنع قبول callbacks المتأخرة.

**Architecture:** إصلاح عائق build/localization أولًا، ثم تقوية terminal gate، ثم إضافة مسار failure type متوافق عبر backend وAgentLoop، ثم حفظ فشل الأدوات وإسقاط النتيجة النهائية في Chat UI. تختبر كل طبقة قبل تركيبها بالطبقة التالية.

**Tech Stack:** Kotlin، Coroutines، Jetpack Compose، JUnit، Gradle، Android CI.

**Spec:** `docs/superpowers/specs/airi-response-stability.md`

## Global Constraints

- لا تُجرِ schema/dependency change ما لم يفرضه إثبات تقني مباشر.
- لا تقبل callback بعد terminal/cancel/generation mismatch.
- لا تعِد side effects تلقائيًا ولا تستدعِ synthesis بعد فشل artifact.
- لا تستنتج failure type من نص المزود في المسار الأساسي، ولا تعرض raw provider body.
- احتفظ بمعرف الطلب والجزء المتولد ونتائج الأدوات في النتيجة النهائية.
- لا تُعلن اختبار جهاز فعلي ما لم يكن جهاز Android متصلًا فعلًا.

## Review Focus

- Token يصل بعد `onError` أو بعد عدم تطابق terminal النصي: اختبار يثبت إسقاطه.
- فشل HTTP rate/quota دون raw-message inference: اختبار mapping type/recovery/retry-after.
- artifact نجح عند المزود لكن ضاع التأكيد/الاستلام: لا replay، مع side-effect state غير محسوم.
- cancel أثناء local streaming دون native callback: القناة/الطلب ينتهيان ولا يسجل نجاح زائف.
- timeout قبل أول token: result failure terminal واحد مع request ID وstoppage reason.

---

### Task 1: إزالة عائق البناء والتعريب

**Files:**
- Modify: `app/src/main/java/com/airi/assistant/ui/screens/ChatScreenPreviews.kt`
- Modify: `app/src/main/res/values-es/strings.xml`
- Modify: `app/src/main/res/values-zh/strings.xml`
- Verify: `tools/verify_core_changes.py`, `scripts/airi_localization_health.py`

- [ ] استبدال `AttachmentPresentationState.LOADING` بحالة lifecycle الموجودة (`PROCESSING`) في preview.
- [ ] ترجمة القيم المبلغ عنها في الإسبانية والصينية وحفظ placeholders كما هي.
- [ ] تشغيل source-contract وstrict localization وإصلاح كل مخالفة في النطاق.

### Task 2: إحكام terminal gate

**Files:**
- Modify: `app/src/main/java/com/airi/assistant/execution/HybridOrchestrator.kt`
- Test: `app/src/test/java/com/airi/assistant/execution/HybridOrchestratorTest.kt` (أو fixture المناظر القائم)

- [ ] اختبار backend يرسل `onError` ثم token متأخرًا، ويتحقق أن terminal يُسلّم مرة واحدة ولا token بعده.
- [ ] اختبار final-text mismatch أو generation cancel يثبت تجاهل callback المتأخر.
- [ ] اجعل `onToken` وterminal callbacks تفحص guard والجيل نفسه قبل تعديل stream/UI state.

### Task 3: تمرير عقد failure typed

**Files:**
- Add: `app/src/main/java/com/airi/assistant/execution/ExecutionFailure.kt`
- Modify: `RuntimeBackend.kt`, `AgentOrchestrator.kt`, `CloudBackend.kt`, `HybridOrchestrator.kt`
- Modify: `app/src/main/java/com/airi/assistant/ui/viewmodel/ExecutionFailurePolicy.kt`
- Test: اختبارات backend/orchestrator و`ExecutionFailurePolicyTest.kt`

- [ ] تعريف failure type/stage وحقول provider/model/retry/recovery/partial output/side-effect.
- [ ] توفير adapter legacy لاختبارات وbackends التي لا تنتج إلا String؛ تصنيفها UNKNOWN/LEGACY دون تحليل الكلمات.
- [ ] تحويل `CloudErrorType`, HTTP code و`Retry-After` إلى عقد موحد مع الحفاظ على redaction.
- [ ] إبقاء واجهة نصية متوافقة، وإضافة path typed يصل إلى UI ويغطي local cancellation وtimeout.
- [ ] اختبار أنّ اختلاف صياغة الرسالة لا يغيّر تصنيف failure typed.

### Task 4: integrity لفشل الأداة وAgentLoop

**Files:**
- Modify: `ToolDispatcher.kt`, `AgentLoop.kt`, callers التي تستهلك `LoopResult`
- Test: `AgentLoopVerticalIntegrationTest.kt` أو اختبار policy/fixture يثبت عدم استدعاء synthesis

- [ ] إضافة metadata typed لنتيجة LoopResult (الأداة/الكود/retryability/provenance/side-effect/recovery).
- [ ] إعادة الفشل الحقيقي من `ToolResult.Error` بدل الرسالة العامة.
- [ ] تثبيت حاجز artifact failure قبل self-healing أو final synthesis؛ لا replay تلقائيًا لأثر جانبي مجهول النتيجة.
- [ ] اختبار provider/tool call counts والنتيجة النهائية مع المحافظة على قيم metadata.

### Task 5: projection نهائي واحد لكل طلب

**Files:**
- Modify: `ChatViewModel.kt`, `ChatScreen.kt`, `ExecutionFailureProjection`/policy resources
- Test: tests لـViewModel/presentation identity

- [ ] اعتمد `requestId` و`replyToMessageId` في إنشاء الإسقاط النهائي، لا مجرد تخزينهما.
- [ ] ادمج النص الجزئي وtool outputs وسبب الفشل وحالة recovery ضمن terminal projection واحدة.
- [ ] امنع صفوف stop/error منفصلة أو stale projection لرسالة سابقة، واختبر طلبين متتاليين.
- [ ] اعرض فئة الخطأ والإجراء عبر الموارد المترجمة دون raw provider prose.

### Task 6: regression والاستعادة والتحقق النهائي

**Files:**
- Add/Modify: اختبارات coordinator, local backend, timeout, durable recovery, Compose projection

- [ ] `LocalLlamaBackend`: إلغاء مع callback native غائب ينهي الـstream ويلغي job والقناة مرة واحدة، ولا يكمل نجاحًا.
- [ ] coordinator: dispatch → cancel/stop → dispatch ثاني يوجّه الثاني ولا يتلف أولويات teardown.
- [ ] timeout قبل أول token ينتج terminal reason مرتبطًا بالطلب ويمسح isStreaming.
- [ ] حفظ/استعادة durable task لا يعيد تنفيذ side effect مجهول النتيجة.
- [ ] تشغيل `git diff --check`, source contracts, strict localization, JVM tests, build والاختبارات المتاحة.
- [ ] فحص remote `main`، commit فقط تغييرات النطاق، push عادي والتحقق من SHA/workflow.
