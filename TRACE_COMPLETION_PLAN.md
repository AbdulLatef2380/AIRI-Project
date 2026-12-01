# خطة استكمال ميزة سجل تتبع الوكيل

## 1. الهدف ونطاق العمل

الهدف هو تحويل سجل تتبع الوكيل من سجل تشخيصي جزئي إلى سجل مستقل، قابل لإعادة بناء التشغيل، قابل للتدقيق، آمن من ناحية الخصوصية، ومثبت فعلياً على Android وداخل مسارات النماذج والمزودين. ستنفذ جميع الأعمال على الفرع `main-trace` فقط، مع إبقاء `main` مستقراً وقابلاً للمقارنة.

لا يُعتبر أي بند مكتملًا بمجرد وجود Class أو Interface أو اختبار تجميلي. اكتمال البند يتطلب ربطه بمسار التشغيل الفعلي، ووجود اختبار مناسب، ومرور بوابة التحقق المتعلقة به.

## 2. خط الأساس الحالي

تم إنشاء الفرع `main-trace` من آخر نسخة مدفوعة على `origin/main`، وهي commit:

`794f66aff8632d5ee7d38a2a20c9881b6cf2e25f`

التحقق السابق أظهر أن Gradle يصل إلى `compileDebugKotlin` ثم يفشل قبل تشغيل الاختبارات بسبب أخطاء ترجمة موجودة في عدة مسارات. لذلك ستكون أول مرحلة هي تثبيت خط البناء، قبل الحكم على اكتمال trace.

## 2.1 حالة دمج P1 الحالية (2026-12-01)

تم دمج تحسينات P1 الخاصة بطبقتي Gen UI وسجل التتبع في `main` ضمن commit `d9287f0d`. يشمل ذلك تشديد عقد Gen UI، تنظيف النصوص وحماية الإدخال الحساس وروابط الصور، وتحسين عرض سجل التتبع للتوكنات والتكلفة والحالة. كما أصبحت ألوان حالة شاشة التشغيل مشتقة من الثيم (`traceSuccessColor` و`traceFailureColor` و`traceWarningColor`) بدلاً من ثوابت ألوان ثابتة.

لا يُعد هذا القسم إقراراً باكتمال مراحل العقد المستقل أو إعادة البناء أو دورة حياة الأدوات أو التحقق على جهاز؛ تبقى تلك البنود `not verified` إلى حين اجتياز بوابات البناء والاختبارات والتشغيل المذكورة أدناه.

## 3. بوابات الجودة الإلزامية

لن يُعلن اكتمال الميزة إلا بعد اجتياز البوابات التالية:

1. `git diff --check` وعدم وجود ملفات generated أو أسرار أو بيانات محادثات في commit.
2. نجاح `:app:compileDebugKotlin` و`:app:testDebugUnitTest`.
3. نجاح اختبارات trace وmodel-turn وredaction وretention وaudit على الأقل.
4. اختبار Android runtime على emulator أو جهاز حقيقي، مع حفظ trace فعلي بعد تشغيل Chat.
5. اختبار provider/native runtime بمزود حقيقي أو adapter integration test موثق، مع إثبات usage الحقيقي عند توفره.
6. تحقق replay مستقل يقارن الأحداث المصدرية، الترتيب، الهوية، والنتائج دون الاعتماد على projection الخطوات وحده.
7. مراجعة أمنية تثبت عدم تسريب prompt أو arguments أو secrets أو tokens إلى trace أو Logcat.
8. تقرير نهائي يميز بوضوح بين `source-verified` و`runtime-verified` و`not verified`.

## 4. المرحلة صفر: تثبيت البناء ونظافة خط الأساس

### الأعمال

- إصلاح أخطاء الترجمة الحالية التي تمنع بدء الاختبارات، مع فصل الأخطاء السابقة عن أخطاء trace الجديدة.
- إصلاح مراجع `executionClock` في `AgentLoop` بطريقة موحدة، مع إبقاء clock قابلاً للحقن في الاختبارات.
- إصلاح أخطاء `DurableTaskManager` و`TaskContinuityCommand` و`PromptMediaGenerationProviders` و`ModelCapabilityEngine` و`CloudAdapterProvider` و`ChatViewModel` و`GenerationResponsePolicy` و`ArtifactManager`.
- إضافة فحص compile مستقل بعد كل مجموعة إصلاحات، وعدم جمع تغييرات غير مرتبطة في commit واحد.
- تنظيف `.gradle` و`.kotlin` وRoom/KSP generated artifacts قبل كل commit.

### معيار القبول

يصل `compileDebugKotlin` إلى النهاية، وتبدأ الاختبارات فعلياً. تُحفظ قائمة الأخطاء قبل وبعد الإصلاح في تقرير خط أساس.

## 5. المرحلة الأولى: عقد trace مستقل وقابل لإعادة البناء

### الأعمال

- تثبيت schema version واضح لـ`AgentTrace` مع migration/default behavior للبيانات القديمة.
- تثبيت الحقول: `traceId`, `executionId`, `sessionId`, `messageId`, `correlationKey`, `agentId`, `agentVersion`, `timeline`, `timelineTruncated`, `isReconstructable`, `terminalEventId`.
- جعل `timeline` المصدر الأساسي لإعادة البناء، وليس projection من `AgentStep`.
- تعريف sequence monotonic ومفتاح event فريد، مع كشف gap وduplicate وout-of-order.
- توثيق parent/child execution والعلاقة بين `ExecutionStatusBus` و`UniversalRuntimeTraceRecorder` و`AgentTraceStore`.
- ضمان أن `finalizeTrace` لا يمحو correlation fields أو الهوية عند غياب قيم جزئية.
- إضافة اختبارات round-trip وmigration وgap وduplicate وtruncated timeline وإعادة بناء terminal state.

### معيار القبول

يمكن تحميل trace مخزن وإعادة بناء تسلسل تشغيله بالكامل أو إعلان عدم قابليته لإعادة البناء بسبب سبب محدد قابل للتدقيق. لا تعتمد النتيجة على ترتيب projection في الواجهة.

## 6. المرحلة الثانية: هوية الوكيل وإصداره ومسارات التشغيل

### الأعمال

- جعل `agentId` و`agentVersion` إلزاميين في كل trace جديد.
- توحيد هوية Chat AgentLoop (`chat_agent`) وفصلها عن CodingAgentRuntime وExecutionGraphRuntime وVoice وScheduled وSub-agent.
- إضافة مصدر الهوية والنسخة إلى trace metadata دون إدخال prompt أو secrets.
- اختبار أن كل مسار فعلي ينشئ الهوية الصحيحة، وأن trace القديم يعرض حالة `unknown/legacy` بوضوح.

### معيار القبول

كل trace جديد قابل للبحث حسب agent ID/version، ولا توجد traces جديدة بهوية فارغة، وتظهر اختلافات المسارات في الاختبارات وفي trace فعلي.

## 7. المرحلة الثالثة: تسجيل النموذج لكل استدعاء فعلي

### الأعمال

- تسجيل كل request يصل فعلياً إلى backend/provider، بما في ذلك single-pass وloop وcontinuation وretry وfallback.
- عدم تسجيل queued tool call أو synthetic replay كأنها model call.
- منح كل call رقم turn مستقل عن `stepsUsed`.
- حفظ `requestedProvider`, `requestedModel`, `resolvedProvider`, `resolvedModel`, tool choice، finish reason، duration، fallback reason.
- ربط التسجيل مباشرة بعقد `CompletionMetadata` و`ModelTurnRecord` و`ModelTurnSteps`.
- اختبار retry malformed tool call كـturn منفصل، واختبار fallback والcontinuation كطلبات منفصلة.

### usage والتكلفة

- حفظ `promptTokens` و`completionTokens` لكل طلب فعلي.
- وسم usage المزود بـ`exact_provider` فقط إذا جاء من provider response وبنفس request.
- وسم تقدير LocalLlama بـ`estimated_local`، وترك `unavailable` عند عدم وجود أساس موثوق.
- عدم استبدال exact provider usage بتقدير محلي.
- إضافة cost breakdown لكل model turn، مع provider/model/currency/rate version وtotal execution cost. لا يكفي وجود TokenAccountant إجمالي بلا سجل per-call.
- اختبار أن مجموع turns يساوي إجمالي execution عند توفر البيانات، وأن عدم توفر السعر لا ينتج تكلفة مضللة.

### معيار القبول

لكل call فعلي record واحد بالضبط، ولا يوجد record لاستدعاء غير فعلي. تثبت الاختبارات الفرق بين exact وestimated وunavailable، وتظهر التكلفة لكل execution أو حالة عدم توفرها صراحة.

## 8. المرحلة الرابعة: دورة حياة الأدوات والنتائج

### الأعمال

- توحيد الأحداث: `tool_call_requested`, `tool_dispatched`, `tool_started`, `tool_finished`, `tool_failed`, `result_returned`, `next_model_request`.
- ربط كل حدث بـ`eventId`, `sequence`, `executionId`, `sessionId`, `runId`, `stepId`, `actionId`, tool name redacted، duration، status، error code.
- ضمان أن dispatch وresult-returned والطلب النموذجي التالي تظهر في الترتيب الصحيح.
- معالجة parallel tools وqueued tools وretry وcancellation وtimeout دون فقد أو تكرار.
- إضافة invariants في `ExecutionStatusBus` وlisteners بعد rotation وprocess restart.

### معيار القبول

لكل tool call حقيقي lifecycle مكتمل أو terminal failure موثق. لا يوجد result بلا dispatch، ولا dispatch بلا terminal state إلا إذا كان trace معلماً بأنه truncated/in-flight.

## 9. المرحلة الخامسة: telemetry redacted والخصوصية

### الأعمال

- تعريف schema typed للـtelemetry redacted ومنع تخزين raw prompt/raw reply/raw tool arguments في trace الدائم.
- توحيد `RuntimeTraceRedaction` و`PrivacyGuard` مع قواعد allow-list للحقول المسموح بها.
- حفظ hash/HMAC أو fingerprint فقط عند الحاجة لإثبات التطابق، مع version للخوارزمية وsalt/key خارج trace.
- تطبيق redaction عند كل call site، لا في طبقة التخزين فقط؛ لأن طبقة التخزين المتأخرة لا تمنع التسريب إلى Logcat أو StateFlow.
- فحص originInput وoutputSummary وfallbackReason وerror messages وprovider payloads.
- اختبارات fuzz وgolden cases للـPII والملفات وURLs وAPI keys وprompt injection.

### معيار القبول

يفشل الاختبار إذا ظهر نص المستخدم أو secret أو tool argument حساس في أي trace serialized أو event bridge أو Logcat المخصص للتدقيق. كل field له classification واضح: public, redacted, hashed, forbidden.

## 10. المرحلة السادسة: قرارات السياسات والموافقات البشرية

### الأعمال

- تسجيل allow/deny عبر `ExecutionTraceGateway` و`ExecutionFirewall` و`PermissionGovernanceLayer` في event موحد.
- حفظ decision، policy version، actor/user identity، reason، timestamp، scope، expiry، وactionId بشكل redacted.
- ربط human approval بحالة طلب واضحة: requested, waiting, approved, rejected, expired, executed.
- ضمان أن trace لا يسمح بإعادة تنفيذ side effect، بل يعيد بناء القرار فقط.
- اختبار device approval وper-action approval وrotation وprocess restart ورفض المستخدم.

### معيار القبول

كل قرار allow/deny أو approval قابل للتدقيق ومعه سببه ونطاقه، ولا يمكن للـreplay أن ينفذ الإجراء مرة أخرى.

## 11. المرحلة السابعة: التخزين، retention، append-only ومقاومة العبث

### الأعمال

- فصل audit log المستقل عن قاعدة بيانات المحادثة منطقياً وتشغيلياً، حتى لو كان التنفيذ الأول داخل Room منفصل أو جدول مستقل.
- جعل الكتابة append-only في API العامة؛ إزالة `clear`, `deleteSession`, `deleteMessage`, `deleteAll` من مسار audit أو تقييدها بسياسة retention موثقة ومراقبة.
- إضافة retention policy قابلة للضبط تعتمد على age/size/classification مع pruning موثق، دون حذف انتقائي صامت.
- إضافة hash chain لكل event أو batch، مع sequence وpreviousHash وkey/version، واكتشاف التعديل والحذف وإعادة الترتيب.
- تحديد سلوك fail-open/fail-closed: فشل audit يسجل failure event أو يرفع metric ولا يوقف تشغيل الوكيل، مع عدم الادعاء بأن الحدث محفوظ إذا لم يُحفظ.
- اختبار restart وconcurrent writers وRoom migration وstorage full وcorrupt record.

### معيار القبول

يمكن إثبات append-only وtamper detection، وتظهر حالات retention بوضوح، ولا يمكن للتطبيق العادي تعديل سجل سابق دون أن يُكتشف.

## 12. المرحلة الثامنة: تكلفة مالية وتشغيلية

### الأعمال

- إضافة `CostRecord` مرتبط بـmodel turn وexecution.
- حساب التكلفة من usage الفعلي ومعدل provider/model/version المعروف، وتسجيل currency وrate source وrate version.
- التفريق بين provider billed usage والتقدير المحلي وعدم عرض التقدير كفاتورة.
- تسجيل التكلفة عند continuation/fallback/retry لكل طلب، مع total execution derived value.

### معيار القبول

كل execution يعرض التكلفة أو `cost_unavailable` مع السبب. لا توجد قيمة صفرية توحي بعدم وجود تكلفة عندما تكون البيانات ناقصة.

## 13. المرحلة التاسعة: التصدير والتكامل الخارجي

### الأعمال

- تحديد عقد OpenTelemetry أو exporter آخر قبل التنفيذ: trace/span IDs، propagation، semantic conventions، sampling، privacy.
- عدم الادعاء بدعم OpenTelemetry بمجرد وجود typed internal telemetry.
- تنفيذ exporter اختياري لا يغير correctness الداخلي، مع backpressure وretry وredaction قبل الإرسال.
- اختبار export disabled، exporter failure، sampling، وcorrelation مع local trace.

### معيار القبول

إما exporter يعمل بعقد موثق ومختبر، أو يعلن المنتج صراحة أن التصدير غير مدعوم بعد. لا توجد منطقة رمادية بين internal telemetry وOpenTelemetry.

## 14. المرحلة العاشرة: الاختبارات والتحقق الواقعي

### اختبارات الوحدة

- AgentTrace serialization/migration/reconstruction.
- ModelTurnRecord وusageSource وretry/continuation/fallback.
- lifecycle ordering والـsequence gap والـduplicate.
- redaction وhash chain وretention.
- policy decisions والـhuman approvals.
- cost accounting.

### اختبارات التكامل

- `AgentLoop -> AgentOrchestrator -> HybridOrchestrator -> RuntimeBackend -> Cloud/Local backend`.
- `ToolDispatcher -> ExecutionStatusBus -> UniversalRuntimeTraceRecorder -> AgentTraceStore`.
- Room persistence وprocess restart وStateFlow/listeners بعد rotation.
- parallel tool dispatch وqueued tool behavior.

### اختبارات Android runtime/device

- تشغيل Chat حقيقي على emulator أو جهاز.
- تنفيذ model call حقيقي وtool call حقيقي ورفض/approval حقيقي.
- التحقق من trace المخزن بعد force-stop/restart.
- التقاط Logcat وفحص عدم وجود raw sensitive data.

### اختبارات provider/native runtime

- اختبار Cloud adapter واحد على الأقل مع response usage فعلي.
- اختبار LocalLlama/native أو fallback موثق يثبت `estimated_local`.
- إثبات resolved model/provider عند fallback.
- اختبار continuation/retry وعدم مضاعفة المحاسبة.

### معيار القبول

لا يكفي نجاح compile أو unit tests وحدها. يلزم تقرير يذكر لكل بند مصدر الإثبات: `unit-verified`, `integration-verified`, `runtime-verified`, أو `not verified`.

## 15. ترتيب التنفيذ والـcommits

1. `build: restore compile and test baseline`
2. `trace: stabilize independent reconstructable timeline`
3. `trace: enforce agent identity and route separation`
4. `trace: record every real model request and usage provenance`
5. `trace: complete tool lifecycle and decision events`
6. `security: enforce redaction and privacy classifications`
7. `audit: add append-only retention and tamper evidence`
8. `audit: add per-turn cost provenance`
9. `test: add Android/provider runtime verification`
10. `docs: publish source and runtime verification report`

كل commit يجب أن يكون قابلاً للبناء قدر الإمكان، ولا تُدمج إصلاحات baseline غير المرتبطة في commits trace دون توضيح.

## 16. تعريف الإنجاز النهائي

تُعتبر الميزة مكتملة فقط عندما:

- يكون كل trace جديد مستقلاً وقابلاً لإعادة البناء أو معلماً بسبب عدم القابلية.
- تكون هوية الوكيل وإصداره ومسار التشغيل موجودة وثابتة.
- يسجل كل model call فعلي وكل tool lifecycle مع correlation كامل.
- تكون token usage والتكلفة موثقة provenance، مع فصل exact عن estimated.
- تكون redaction وretention وappend-only وtamper evidence مثبتة باختبارات.
- تكون قرارات السياسات والموافقات البشرية قابلة للتدقيق وغير قابلة لإعادة التنفيذ عبر replay.
- تنجح unit/integration tests، ويثبت runtime على Android، ويثبت provider/native usage فعلياً.
- يصدر تقرير نهائي واحد يفرق بين source-verified وruntime-verified، ولا يستخدم كلمة "مكتمل" لأي بند غير مثبت.
