# Execution Paths and Redacted Telemetry

## الغرض

هذا المستند يصف نقاط الدخول الفعلية في AIRI. وجود class أو interface وحده لا يثبت أن المسار مستخدم. لكل سطح نقطة دخول ومالك وحدود إلغاء ونتيجة نهائية موثقة.

## المسارات والملكية

| المسار | نقطة الدخول | المالك التنفيذي | الأدوات والنتيجة | الحدود |
|---|---|---|---|---|
| محادثة المستخدم | `ChatViewModel` ثم `AgentLoop.run` | `ChatExecutionGraphFactory` يبني backends وbridges و`ToolDispatcher`؛ و`AgentLoop` يملك دورة التوليد | `HybridOrchestrator`، موفّر محلي أو سحابي، `ToolDispatcher`، حالة المحادثة والتتبّع | لا يمر عبر `CodingAgentRuntime` أو `ProductionAgentOrchestrator` |
| البرمجة | `CodingAgentRuntime` و`CodingAgentOrchestrator` | `ProductionCodingRuntimeFactory` | `ToolExecutionPipeline`، الموافقات، العزل، سجلّ التنفيذ والتحقق | مسار مستقل عن محادثة المستخدم |
| الصوت | `LiveVoiceService` | دورة حياة جلسة الصوت | يعتمد `ServiceLocator.productionOrchestrator` للمهام المفوضة، مع بوابة موافقات الصوت | يملك الصوت والجلسة؛ لا يملك حالة محادثة Chat |
| المهام المجدولة | `ScheduledJobOrchestrator` ثم `ScheduledAgentWorker` | WorkManager ومدير المهام الدائمة | يعتمد `ServiceLocator.productionOrchestrator` للمهام المفوضة، مع القيود وإعادة المحاولة والحفظ | لا يشارك إلغاء الواجهة أو حالة جلسة Chat |
| الوكلاء الفرعيون | `SubAgentRegistry` و`ProductionAgentOrchestrator` | نطاق التنفيذ الخاص بالمهمة | اختيار وكيل مصرّح، أحداث typed، سياق محدد، نتيجة دائمة عند تهيئتها | لا يرث أسرار أو ذاكرة الوكيل الأب تلقائياً |
| العامل الدوري الثابت | `AgentWorker` | WorkManager | مهام محددة لـGitHub وGmail عبر `ToolExecutor`؛ لا ينشئ خطة وكيل عامة | يستخدم admission نفسه؛ لا يمر عبر `AgentLoop` |
| تنفيذ المهارة | `SkillService` | خدمة المهارات | `ToolExecutor` للتحقق والتنفيذ | غير متاح كتجاوز لموزّع أدوات المحادثة |

`UnifiedCognitiveLoop.kt` و`ExecutionGraphRuntime.kt` و`AdaptiveGraphEngine.kt` حُذفت من مصدر الإنتاج؛ ليست مسارات قابلة للاختيار أو التشغيل. تبقى مسارات Chat والبرمجة والصوت والمهام المجدولة منفصلة لأنها تملك دورات حياة مختلفة. لا يعني ذلك وجود محرك admission واحد يغطي كل المسارات؛ يجب إثبات بوابة كل نقطة دخول باختبارها.

## سلسلة Chat المثبتة

```text
Composer
  -> ChatViewModel
  -> ChatExecutionGraphFactory
       -> LocalLlamaBackend / CloudBackend
       -> SkillToolBridge / ConnectorToolBridge / ToolDispatcher
            -> ServiceLocator.executionFirewall قبل dispatch
  -> AgentLoop
  -> HybridOrchestrator وموفّر النموذج
  -> نتيجة الأداة إلى AgentLoop ثم طلب النموذج التالي
  -> persistence/UI
```

`ToolExecutor` هو بوابة التنفيذ للمسارات التي تستخدمه، ومنها `AgentWorker` و`SkillService`. وهو يستعمل `ServiceLocator.executionFirewall` قبل حلّ الأداة. لا تكتب `AgentLoop -> ToolExecutionPipeline`؛ هذا الربط غير موجود.

## Telemetry منقّح

يسجّل `UniversalRuntimeTraceRecorder` سلسلة correlation بواسطة `traceId` و`executionId` و`sessionId` مع sequence متزايد داخل التنفيذ. الترتيب المقصود لدورة الأداة هو:

```text
MODEL_REQUEST_BUILT
  -> MODEL_RESPONSE_RECEIVED
  -> TOOL_PARSE_COMPLETED / TOOL_SELECTED
  -> TOOL_DISPATCHED
  -> CONNECTOR_EXECUTION_COMPLETED (إن وُجد)
  -> RESULT_RETURNED
  -> MODEL_CONTINUATION_COMPLETED
  -> MODEL_REQUEST_BUILT (next model request)
```

حقول telemetry المسموح بها metadata محدودة: provider/model token، counts، lengths، hashes، tool names، execution path، status، error category، evidence kind وredacted preview. لا يُحفظ prompt أو tool arguments أو provider response الخام. يزيل `RuntimeTraceRedaction` bearer/token/api-key/secret/password/authorization والبريد الإلكتروني، ويحدّ preview إلى 160 حرفاً. تُحوّل identifiers وأسماء الملفات إلى token/hash عند الحاجة.

الـtrace للتشخيص ولا يمنح صلاحية أو يقرر admission ولا يستبدل التحقق من النتيجة. `TOOL_DISPATCHED` وحده لا يثبت النجاح. وبعد `MODEL_CONTINUATION_COMPLETED` كحدث نهائي، لا يجوز تسجيل طلب نموذج آخر للتوليد نفسه.

## قواعد إضافة مسار

يجب أن يحدد كل مسار جديد نقطة دخوله ومالكه وهوية التنفيذ وحدود الإلغاء والنتيجة النهائية وسياسة تنقيح البيانات. يلزم اختبار يثبت ترتيب الأحداث وعدم تسريب الأسرار أو البيانات الخام، ويثبت أي ارتباط بمسارات Chat أو البرمجة أو الصوت أو المهام المجدولة أو الوكلاء الفرعيين.
