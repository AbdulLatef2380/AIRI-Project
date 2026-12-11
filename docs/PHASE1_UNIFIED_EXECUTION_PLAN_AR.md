### خطة AIRI التنفيذية الموحدة: سجل الوكيل، الاستمرارية، GenUI، والتنفيذ المحلي والسحابي

الحالة: خطة تنفيذ هندسية تدريجية — سبع مراحل الهدف: بناء دورة حياة موحدة للوكيل، تجعل AIRI نظامًا متكاملًا يجمع بين المساعد الحواري، والوكيل القادر على التخطيط والتنفيذ، وسجل التشغيل القابل للاستعادة، والواجهة التوليدية، ومحركات الذكاء الاصطناعي المحلية والسحابية.

### القرار المعماري النهائي

لن يُعاد بناء نظام التتبع من الصفر، ولن تُضاف قاعدة بيانات رابعة. سيحتفظ AIRI بمكوّناته الحالية، وتُربط تدريجيًا خلف عقد تنفيذ موحد وسجل أحداث canonical. وتكون قاعدة مهام AIRI الحالية مصدر الحقيقة لدورة حياة المهمة، بينما تبقى قاعدة `AgentRunDatabase` إسقاطًا للقراءة والعرض.

تُنفّذ الخطة وفق هذه القرارات الملزمة:

* فصل هويات التشغيل: لا يُستخدم `runId` بمعانٍ مختلفة. يجب التمييز بين `taskId` و`taskRunId` و`traceId` و`executionId` و`stepId` و`messageId`. يُحافظ على أسماء الحقول القديمة عبر adapters إلى حين اكتمال الترحيل.

* فصل سجل المهمة عن التتبع التشغيلي: سجل المهمة هو التاريخ الدائم للأحداث والقرارات؛ أما OpenTelemetry/W3C Trace Context فيُستخدم لربط الطلبات والاستدعاءات بين التطبيق والمزودات والخدمات، وليس بديلًا عن سجل المهمة.

* معاملة واحدة للمعلومات الحاكمة: تُحفظ حالة المهمة والحدث الحاكم وأمر الـoutbox في معاملة Room واحدة داخل قاعدة المهام. لا يمكن ضمان معاملة ذرية بين قاعدتي Room منفصلتين؛ لذلك يُحدّث `AgentRunDatabase` لاحقًا بإسقاط idempotent قابل لإعادة البناء.

* عدم التضحية بالأحداث الحاكمة لصالح الأداء: أحداث تغيير الحالة، وقرارات الموافقة، وبدء الأثر الخارجي، ونتائجه، والأحداث النهائية يجب تثبيتها قبل تأكيد الانتقال الذي تعتمد عليه. أما تحديثات البث المتكررة وقطع النص الجزئية فيمكن دمجها أو إسقاطها تحت الضغط.

* WorkManager وسيلة جدولة وليس مصدر الحقيقة: لا يُعد وجود Worker دليلًا على استمرار المهمة. الـoutbox هو سجل أوامر الجدولة، والـWorker يعيد قراءة الحالة من قاعدة البيانات قبل التنفيذ، مع دعم إعادة المصالحة بعد فشل الجدولة.

* النتيجة المجهولة ليست فشلًا ولا نجاحًا: لا يُعاد تنفيذ الأثر الخارجي عند `UNKNOWN` أو `CLAIMED` دون reconciliation موثوق أو قرار صريح من المستخدم.

* GenUI جزء من دورة حياة الوكيل: إنشاء واجهة أو Artifact توليدي يجب أن يظهر كحدث مرتبط بالمهمة والتشغيل والرسالة، مع عقد بيانات وإصدار ومصدر وملكية وحالة تحقق؛ لا يُعامل على أنه نص عادي منفصل عن السجل.

* المحلي والسحابي محركا تنفيذ تحت عقد واحد: لا يملك كل مزود أو نموذج دورة حياة مستقلة. يختار AIRI backend بناءً على القدرات والتوفر والسياسات، مع حفظ هوية التنفيذ وسبب الاختيار والتحويل بين المزودات.

* لا تشغيل تلقائي لقدرات غير متاحة أو غير مصرح بها: يجب الفصل بين `registered` و`available` و`enabled` و`authorized` و`approved`؛ فوجود الأداة في السجل لا يعني أن استخدامها مسموح أو ممكن في اللحظة الحالية.

* التغيير تدريجي وقابل للرجوع: كل دمج كبير خلف Feature Flag، مع migrations إضافية واختبارات ترحيل، ومنع حذف أي سجل قديم قبل إثبات التكافؤ وإمكانية الاسترجاع.

تستند قرارات المصدر الواحد للبيانات والعمل دون اتصال إلى إرشادات Android الرسمية، ومعاملات Room وترحيلاته، وجدولة WorkManager، ومعايير OpenTelemetry وW3C Trace Context، ومتطلبات حماية السجلات الحساسة في OWASP. developer.android.com +7

### خريطة المراحل السبع

| المرحلة                             | النتيجة التي يجب إثباتها                                        | ما لا يبدأ قبل اجتيازها  |
| ----------------------------------- | --------------------------------------------------------------- | ------------------------ |
| 1. العقد والهوية                    | تعريف موحد ومُرقّم الإصدارات لهويات المهمة والأحداث             | الكتابة إلى السجل الموحد |
| 2. سجل الأحداث                      | أحداث دائمة مع إسقاطات متوافقة مع الأنظمة القديمة               | ربط جميع مسارات التنفيذ  |
| 3. ربط الوكيل والمحركات             | دورة موحدة للمحادثة والأدوات وGenUI والمحركات المحلية والسحابية | استعادة المهام تلقائيًا  |
| 4. الاستعادة والتنفيذ الخلفي        | Outbox ومصالحة وعمليات آمنة بعد توقف العملية                    | إظهار Continue للمستخدم  |
| 5. الأدلة والخصوصية والمهام الفرعية | تاريخ غني وآمن للمهام والنتائج والواجهات التوليدية              | اعتماد السجل كمنتج مكتمل |
| 6. واجهة الوكيل                     | تجربة موحدة للمحادثة والسجل والمهام وGenUI                      | التفعيل العام            |
| 7. الاختبارات والإطلاق              | إثبات الاستمرارية والأمان والأداء والترحيل                      | إعلان اكتمال النظام      |

### المرحلة الأولى: تثبيت عقد التنفيذ والهوية والجرد

الهدف: بناء أساس موحد لدورة حياة الوكيل قبل تغيير التخزين أو سلوك التنفيذ. يجب إزالة الالتباس بين هوية المهمة وهوية التشغيل وهوية التتبع.

### الملفات الأساسية

* `core/ExecutionStatusBus.kt`

* `core/TraceEventContract.kt`

* `core/ExecutionTraceArchive.kt`

* `core/AgentEvent.kt`

* `data/run/AgentRunEntities.kt`

* `agent/durable/DurableTask.kt`

* `agent/durable/DurableTaskRoomStore.kt`

* `agent/durable/TaskContinuitySnapshot.kt`

* `agent/durable/ChatTaskCommandBoundary.kt`

* `app/AIRIApplication.kt`

* اختبارات `core/`, `data/run/`, `agent/durable/`

### 1.1 جرد مسارات التنفيذ قبل تعديلها

يُنشأ جرد فعلي من `main` الحالي، ولا يعتمد على أسماء الملفات وحدها. يجب توثيق:

* مصدر إنشاء كل مهمة، وكل `TaskRun`، وكل `ExecutionStep`.

* جميع المنتجين الذين يرسلون إلى `ExecutionStatusBus` و`AgentEventBus`.

* جميع المستهلكين الذين يحفظون الأحداث أو يحولونها إلى Trace.

* كل مكان ينشئ `DurableOperationEntity` أو يغيّر حالتها.

* جميع نقاط إنشاء الموافقات وإرسال الأدوات والعمليات الخارجية.

* التسجيل الفعلي للـWorkers والـPollers، وليس مجرد وجود تعريفاتها.

* جميع مسارات إنشاء GenUI وعرضها وتنفيذ تفاعلاتها.

* مسارات اختيار النموذج المحلي والسحابي والتحويل بينهما.

شرط مهم: يجب توثيق السلوك الحالي لـ`ChatViewModel` قبل تغيير admission. إذا كان إصدار `main` ينشئ `DurableTask` لكل رسالة بالفعل، فلا يُفترض أن المحادثة عادية وغير دائمة؛ يجب إثبات ذلك من call sites والاختبارات، ثم وضع خطة انتقال تدريجية دون حذف السلوك أو إفساد السجلات السابقة.

### 1.2 تعريف الهوية التنفيذية canonical

يُضاف عقد موحد، مع أسماء واضحة لا تحمل أكثر من معنى:

```kotlin
data class AgentExecutionIdentity(
    val taskId: String,
    val taskRunId: String?,
    val stepId: String?,
    val executionId: String?,
    val traceId: String?,
    val messageId: Long?,
    val sessionId: String,
    val parentTaskId: String?,
    val parentTaskRunId: String?,
    val parentExecutionId: String?,
)
```

يُراعى الفرق التالي:

| الحقل        | وظيفته                                       |
| ------------ | -------------------------------------------- |
| taskId       | هوية المهمة طوال عمرها                       |
| taskRunId    | هوية تشغيل واحد للمهمة                       |
| stepId       | هوية الخطوة ضمن التشغيل                      |
| executionId  | هوية تنفيذ محدد أو عملية داخل الخطوة         |
| traceId      | ربط تتبع موزع بين التطبيق والمزودات والخدمات |
| messageId    | ربط التنفيذ برسالة المحادثة                  |
| parentTaskId | ربط المهمة الفرعية بالمهمة الأم              |
| sessionId    | ربط التنفيذ بجلسة المحادثة                   |

لا يجوز استعمال `AgentRunEntity.runId` القديم على أنه `taskRunId` دون إثبات أن معناه مطابق. يُستخدم adapter صريح لتحويل البيانات القديمة، ولا يُعاد تفسير قيمها بصمت.

### 1.3 توحيد عقد الحدث

يُعتمد عقد أساسي شبيه بالآتي:

```kotlin
data class CanonicalTaskEvent(
    val eventId: String,
    val schemaVersion: Int,
    val eventType: String,
    val taskId: String?,
    val taskRunId: String?,
    val stepId: String?,
    val executionId: String?,
    val traceId: String?,
    val messageId: Long?,
    val parentId: String?,
    val actionId: String?,
    val sequence: Long?,
    val occurredAt: Long,
    val recordedAt: Long,
    val payloadRef: String?,
    val payloadPreview: String?,
)
```

القواعد:

* لكل حدث `eventId` ثابت لا يتغير عند إعادة إرساله.

* الأحداث التابعة لمهمة تملك `taskId`.

* أحداث التشغيل تملك `taskRunId`.

* أحداث الخطوة تملك `stepId`.

* أحداث الأداة تشترك في `actionId` واحد عبر الطلب والبدء والنتيجة.

* `sequence` متزايد ويُخصص من قاعدة البيانات ضمن نطاق المهمة، وليس من عداد في الذاكرة.

* لا تُفرض هوية مهمة على أحداث تشخيص التطبيق العامة التي لا تتبع مهمة.

* لا يُسمح بإنشاء حدث ضمن نطاق مهمة بهوية تنفيذ متناقضة أو غير صالحة.

* تُستخدم `parentId` و`causationId` أو ما يعادلهما للتمييز بين علاقة الأبوة وسبب حدوث الحدث.

يُستفاد من CloudEvents في هوية الحدث ومصدره وإصداره، ومن OpenTelemetry في علاقات trace/span والسياق، دون تحويل معيار التتبع إلى بديل عن نموذج دورة حياة AIRI. GitHub +3

### 1.4 تثبيت حدود نماذج الوكيل

يُعتمد التعريف التالي:

```text
AgentTask       = الهدف طويل العمر
TaskRun         = محاولة تشغيل مستقلة للمهمة
TaskStep        = وحدة عمل قابلة للتتبع
ModelTurn       = تفاعل واحد مع نموذج
ToolOperation   = استدعاء أداة واحد وأثره
Approval        = قرار تفويض مرتبط بتنفيذ محدد
Verification    = التحقق من نتيجة خطوة أو Artifact
TaskEvent       = حدث دائم يصف ما وقع
Checkpoint      = نقطة استعادة موثقة
Artifact        = ملف أو نتيجة أو مستند ناتج
ExternalOperation = عمل ينتظر مزودًا أو نظامًا خارجيًا
```

لا تُنشأ نماذج ثانية لهذه المفاهيم إذا كانت النماذج الحالية تؤدي الوظيفة بالفعل. المطلوب توحيد الحدود والعلاقات، لا إضافة تعريفات متداخلة.

### 1.5 ترقيم الإصدارات والتوافق

* إضافة `schemaVersion` لكل عقد persisted.

* إنشاء codecs تقرأ السجلات القديمة وتحولها إلى النموذج الداخلي الجديد.

* المحافظة على القيم والحقول القديمة أثناء الترحيل.

* استخدام migrations إضافية فقط.

* منع `fallbackToDestructiveMigration` للسجل الحاكم.

* تسجيل حالات البيانات القديمة التي لا يمكن استعادة هويتها كاملة بدل اختلاق قيم لها.

### 1.6 Feature Flags

يُعتمد على الأقل:

```text
canonical_execution_identity
canonical_task_event_writer
agent_run_projection_v2
durable_chat_task_admission
task_recovery_reconciler
external_operation_reconciliation
genui_event_journal
genui_safe_renderer_v2
agent_task_detail_ui
diagnostic_trace_payloads
local_cloud_runtime_router
```

كل Flag له قيمة افتراضية محددة، وسلوك fallback موثق، واختبار يثبت أن إيقافه لا يحذف البيانات أو يترك انتقالًا نصف مكتمل.

### بوابة نجاح المرحلة الأولى

* كل حدث جديد له `eventId` وإصدار صالح.

* كل حدث تابع لمهمة له هوية مهمة صحيحة.

* لا يوجد خلط بين `taskRunId` و`traceId` و`executionId`.

* الاختبارات تثبت mapping بين `AgentEvent` و`ExecutionTraceEvent` و`AgentRunEventEntity`.

* codecs تقرأ السجلات القديمة.

* جرد جميع call sites مكتمل، بما فيها مسارات الأدوات وGenUI والمحركات.

* لا يتغير سلوك المستخدم أو استعادة المهام في هذه المرحلة.

### المرحلة الثانية: إنشاء سجل أحداث دائم وتوحيد الإسقاطات

الهدف: تحويل الأحداث إلى سجل دائم يمكن إعادة بناء التاريخ منه، مع الحفاظ على سرعة تدفق التتبع الحي، ودون حذف أي مخزن قديم.

### الملفات الأساسية

* `agent/durable/DurableTaskRoomStore.kt`

* `agent/durable/DurableTaskManager.kt`

* `core/ExecutionStatusBus.kt`

* `core/ExecutionAuditLog.kt`

* `data/run/AgentRunStore.kt`

* `data/run/AgentRunEntities.kt`

* `data/run/AgentRunRebuilder.kt`

* `app/AIRIApplication.kt`

ملفات جديدة عند الحاجة:

```text
agent/durable/TaskEventWriter.kt
agent/durable/TaskEventProjector.kt
agent/durable/TaskEventRepository.kt
```

### 2.1 جعل سجل المهمة مصدر التاريخ الدائم

يُستخدم مخزن المهام الحالي داخل `AiriDatabase` لإضافة جدول الأحداث:

```text
durable_task_events
```

ويجب أن يدعم:

* `eventId` كمفتاح idempotency.

* `taskId` و`taskRunId`.

* `sequence`.

* `eventType`.

* `schemaVersion`.

* `occurredAt` و`recordedAt`.

* `parentId` و`actionId`.

* `payloadRef` و`payloadPreview`.

* فهارس للوصول حسب المهمة والتشغيل ونوع الحدث.

* قيود تمنع تكرار الحدث نفسه.

يُنشأ `TaskEventRepository` بوصفه الحد الذي تتعامل معه طبقات التطبيق مع سجل الأحداث، ولا تستدعي DAOs مباشرة من جميع الوحدات.

### 2.2 بناء TaskEventWriter

يكون مسؤولًا عن:

* التحقق من عقد الحدث.

* تنقيح البيانات قبل التخزين.

* تخصيص `sequence` داخل معاملة قاعدة البيانات.

* حفظ الحدث باستخدام `eventId`.

* ضمان idempotency عند إعادة callback.

* تحديث حالة المهمة إذا كان الحدث يمثل انتقال حالة.

* إتاحة الحدث للإسقاطات اللاحقة.

يُصنّف الحدث إلى مستويين:

أ. أحداث حاكمة لا يجوز فقدها:

* إنشاء المهمة والتشغيل.

* بدء أو إنهاء خطوة.

* المطالبة بتنفيذ أداة.

* طلب الموافقة وقرارها.

* بدء أثر خارجي.

* نتيجة الأداة أو حالتها المجهولة.

* تغيير حالة المهمة.

* النتيجة النهائية.

* إنشاء أو اعتماد Artifact.

* أحداث استعادة المهمة.

تُحفظ هذه الأحداث في معاملة قاعدة البيانات قبل تأكيد الانتقال المعتمد عليها. لا يُسمح بإسقاطها بسبب امتلاء queue.

ب. أحداث عرض متكررة:

* أجزاء النص المتدفقة.

* تحديثات progress المتكررة.

* تغيرات واجهة لا تمثل انتقالًا مهمًا.

* تحديثات زمنية عالية التردد.

يمكن تجميعها أو دمجها أو تخزين snapshot منها وفق سياسة معلنة، بحيث لا تتحول إلى عبء على قاعدة البيانات.

### 2.3 تحديد مصدر الكتابة ومنع ازدواجية التسجيل

يُمنع أن يكتب `AgentEventBus` و`ExecutionStatusBus` الحدث نفسه بصورة مستقلة إلى مخازن مختلفة.

المسار المعتمد:

```text
Agent Runtime / Tool / Model / GenUI
                 |
                 v
       Canonical Event Boundary
                 |
                 v
          TaskEventWriter
                 |
                 v
     durable_task_events (Room)
                 |
       +---------+----------+
       |         |          |
       v         v          v
   Live UI   AgentRun    Historical
   updates   projection  queries
```

يبقى `ExecutionStatusBus` قناة البث الحي، لكنه لا يصبح مصدر الحقيقة الدائم.

### 2.4 حدود المعاملات بين قواعد البيانات

لا تُستخدم معاملة وهمية تجمع `AiriDatabase` و`AgentRunDatabase`؛ فهما مخزنان منفصلان.

التنفيذ الصحيح:

```text
AiriDatabase transaction:
    update AgentTask
    append Canonical TaskEvent
    append Outbox command
COMMIT

Asynchronous projection:
    read canonical event
    project into AgentRunDatabase
    mark projection cursor
```

كل إسقاط قابل لإعادة التنفيذ باستخدام `eventId` و`sequence`، ولا يستطيع إسقاط متأخر أن يكتب فوق حالة أحدث.

هذا يتوافق مع توجيه Android بأن يكون لكل Repository مصدر حقيقة واضح، وأن تُستخدم البيانات المحلية في التطبيقات التي تتطلب سلوكًا offline-first. developer.android.com +1

### 2.5 جعل AgentRunStore إسقاطًا دائمًا

يبقى `AgentRunStore` و`AgentRunDatabase` في مكانهما، لكن تتحول وظيفتهما تدريجيًا إلى read model:

* تلخيص التشغيل.

* عرض timeline سريع.

* فهرسة السجلات.

* الوصول إلى بيانات الواجهة.

* البحث والتصفية.

* pagination.

يجب أن يمكن حذف الإسقاط وإعادة بنائه من الأحداث canonical دون فقد بيانات المهمة.

يُضاف projection cursor لكل task أو partition، مع سجل لحالات الفشل وإعادة المحاولة.

### 2.6 الاحتفاظ بالمخازن القديمة

تبقى هذه المكونات خلال هذه المرحلة:

* `ExecutionTraceArchive`

* `AgentTraceManager`

* `AgentTraceStore`

* `LiveTraceBridge`

* `AgentRunStore`

* `ExecutionAuditLog`

لكن لكل واحد مسؤولية محددة:

| المكوّن               | المسؤولية                    |
| --------------------- | ---------------------------- |
| TaskEventWriter       | سجل الأحداث الدائم           |
| ExecutionStatusBus    | التحديثات الحية              |
| AgentRunStore         | read model للواجهة           |
| ExecutionTraceArchive | التوافق مع الرسائل القديمة   |
| AgentTraceManager     | التوافق وإسقاط التتبع القديم |
| ExecutionAuditLog     | سجل تدقيق أمني محدود         |

لا يُستخدم `ExecutionAuditLog` كبديل عن timeline. يحتفظ بالأحداث الأمنية المطلوبة فقط، مع سلامة السجل وسلسلة التحقق الموجودة.

### 2.7 Pagination وقراءة التاريخ

يُضاف استعلام حسب:

```text
taskId + sequence
taskRunId + sequence
taskId + eventType + sequence
taskId + time range
```

تكون الصفحات مستقرة، ولا تعتمد على `OFFSET` كبير عند آلاف الأحداث. يُفضّل cursor مبني على `sequence` مع مفتاح ترتيب ثابت.

### بوابة نجاح المرحلة الثانية

* كل حدث حاكم يبقى بعد إغلاق العملية.

* callback المكرر لا ينتج حدثًا مكررًا.

* يستطيع `AgentRunStore` إعادة بناء إسقاطه.

* لا تختلف شاشة المحادثة وشاشة السجل في الأحداث المسجلة.

* لا يؤدي تأخر الإسقاط إلى إيقاف التتبع الحي.

* لا توجد كتابة مزدوجة مستقلة للحدث نفسه.

* اختبارات crash أثناء الكتابة تثبت سلامة آخر معاملة مكتملة.

### المرحلة الثالثة: ربط دورة حياة الوكيل بالمحادثة والأدوات والمحركات المحلية والسحابية

الهدف: جعل كل ما ينفذه AIRI امتدادًا لدورة حياة واحدة: المحادثة، التخطيط، النموذج، الأدوات، GenUI، التنفيذ المحلي والسحابي، والمهام الفرعية.

### الملفات الأساسية

* `ui/viewmodel/ChatViewModel.kt`

* `ui/viewmodel/ConversationExecutionCoordinator.kt`

* `ui/viewmodel/ChatExecutionGraphFactory.kt`

* `ui/viewmodel/RequestPlanMessageBinding.kt`

* `agent/durable/ChatTaskCommandBoundary.kt`

* `agent/durable/TaskControlCommand.kt`

* `agent/durable/TaskContinuityCommand.kt`

* `agent/loop/AgentLoop.kt`

* `agent/loop/AgentLoopTaskRuntime.kt`

* ملفات اختيار وتنفيذ النماذج المحلية والسحابية.

* ملفات Tool Dispatcher وTool Registry.

* ملفات GenUI وGenerative UI renderer.

### 3.1 الفصل بين New mission وContinue task

تُحصر أوامر بدء المهمة واستكمالها خلف `ChatTaskCommandBoundary`:

```kotlin
sealed interface TaskCommand {
    data class StartNewMission(
        val messageId: Long,
        val sessionId: String,
    ) : TaskCommand

    data class ContinueExistingTask(
        val taskId: String,
        val expectedStateVersion: Long,
        val checkpointId: String?,
    ) : TaskCommand
}
```

القواعد:

* `StartNewMission` ينشئ `AgentTask` جديدًا.

* `ContinueExistingTask` لا ينشئ مهمة جديدة.

* كل أمر استكمال يحمل `expectedStateVersion`.

* اختلاف نسخة الحالة يرفض الأمر.

* رسالة جديدة لا تستأنف مهمة قديمة تلقائيًا.

* المهمة القديمة لا تُستبدل عند بدء مهمة جديدة.

* لا يُفعّل المسار الدائم على جميع الرسائل قبل اكتمال مرحلة admission.

### 3.2 سياسة إنشاء المهام الدائمة

تُحدد فئات واضحة:

| نوع الطلب                 | نمط التنفيذ                    |
| ------------------------- | ------------------------------ |
| سؤال وجواب مباشر          | محادثة عادية                   |
| طلب بحث أو تحليل قصير     | محادثة أو مهمة وفق مدة التنفيذ |
| استدعاء أداة للقراءة      | مهمة وفق سياسة الاستمرارية     |
| كتابة أو تعديل ملف        | مهمة ذات أثر                   |
| تنفيذ أمر في الطرفية      | مهمة ذات أثر                   |
| إنشاء Artifact            | مهمة مرتبطة بالنتيجة           |
| إجراء يتطلب موافقة        | مهمة دائمة                     |
| انتظار خدمة أو مزود خارجي | مهمة دائمة                     |
| تنفيذ طويل أو بالخلفية    | مهمة دائمة                     |
| استكمال مهمة سابقة        | ContinueExistingTask           |

يُنفذ هذا التصنيف تدريجيًا خلف `durable_chat_task_admission`، مع الحفاظ على توافق الرسائل القديمة. لا يُغيّر السلوك الحالي افتراضيًا قبل إثبات سلامة الانتقال.

### 3.3 ربط الرسالة بالمهمة دون خلط النص بالبيانات

يُحفظ الربط في metadata وليس في نص الرسالة:

```text
taskId
taskRunId
traceId
executionId
executionMode
taskStateVersion
checkpointId
```

تُحفظ العلاقة بين:

```text
ConversationMessage
    |
    v
AgentTask
    |
    v
TaskRun
    |
    v
TaskEvent Journal
```

ويعمل `Open message in chat` على `messageId`، مع fallback للسجلات القديمة.

### 3.4 توحيد ModelTurn بين النماذج المحلية والسحابية

يجب أن يتحول كل استدعاء نموذج إلى `ModelTurn` واضح مرتبط بالمهمة والتشغيل والخطوة.

البيانات التي تُسجل:

```text
modelTurnId
taskId
taskRunId
stepId
providerId
modelId
runtimeType: LOCAL | CLOUD
requestStartedAt
responseStartedAt
completedAt
finishReason
attempt
fallbackReason
inputTokenCount
outputTokenCount
latency
errorCode
```

لا تُسجل المطالبات الكاملة أو مفاتيح المزود أو بيانات اعتماد الاتصال.

يجب أن يكون من الممكن معرفة:

* هل نفذ AIRI محليًا أم سحابيًا؟

* أي backend استُخدم؟

* لماذا اختير؟

* هل حدث fallback؟

* لماذا حدث؟

* هل اكتمل ModelTurn أم انقطع؟

* هل انتقل الوكيل إلى أداة بعد الاستجابة؟

* هل أعاد النموذج استجابة غير صالحة؟

### 3.5 بناء Runtime Capability Inventory

يُعتمد سجل موحد للقدرات، أو يُوسّع الموجود بدل إنشاء نظام موازٍ:

```text
RuntimeCapabilityInventory
```

يشمل:

* النماذج المحلية والسحابية.

* مزودات النماذج.

* أدوات الوكيل.

* Skills.

* Connectors.

* خدمات الملفات والـArtifacts.

* مولدات الصور والصوت.

* قدرات GenUI.

* وظائف التنفيذ بالخلفية.

* إمكانات الاستكمال وcheckpoint.

* ميزات البث والـstructured output.

* قيود السياق والموارد.

ويُفصل بين حالة التسجيل والتفعيل والتوفر والتفويض:

```text
registered
available
enabled
authorized
approved
```

لا يُسمح للـRouter باعتبار capability متاحة لمجرد أنها مسجلة. كما يجب أن يكون لكل قدرة وصف تنفيذي يحدد نوعها، وشروط تشغيلها، وخطرها، والمدخلات، والمخرجات، ومتطلبات الموافقة.

### 3.6 توحيد سياسة اختيار Local/Cloud Backend

يُضاف أو يُوسّع `BackendSelectionPolicy` ليختار التنفيذ بناءً على:

* اختيار المستخدم.

* توفر النموذج فعليًا.

* القدرة المطلوبة، مثل tool calling أو vision أو structured output.

* مستوى الخصوصية المطلوب.

* حجم السياق.

* حدود الذاكرة والموارد المحلية.

* اتصال الشبكة.

* زمن الاستجابة المتوقع.

* حدود الميزانية أو الحصة.

* إمكانية استكمال المهمة عند انقطاع التنفيذ.

قواعد التحويل بين المحركات:

* fallback قبل تنفيذ أثر خارجي أسهل وأقل مخاطرة.

* لا يعاد إرسال أمر أداة لمجرد أن استجابة النموذج انقطعت.

* لا يُعتبر فشل مزود النموذج إذنًا بإعادة تنفيذ الأدوات.

* يجب أن يُسجل سبب التحويل كحدث.

* يحتفظ AIRI بهوية المهمة والخطوة والسياق المسموح به عند الانتقال بين المحلي والسحابي.

* لا تُنقل بيانات حساسة إلى مزود سحابي إذا كانت سياسة المهمة تمنع ذلك.

* يُمنع تبديل backend في منتصف عملية خارجية غير محسومة.

### 3.7 توحيد تنفيذ الأدوات

كل أداة تمر بالمسار نفسه:

```text
Tool Requested
      |
      v
Capability Check
      |
      v
Policy / Risk Check
      |
      v
Approval Check (when required)
      |
      v
Argument Validation
      |
      v
Operation Preparation
      |
      v
Tool Dispatch
      |
      v
Result / Error
      |
      v
Verification
```

تستخدم الهوية نفسها في جميع مراحل الاستدعاء:

```text
taskId
taskRunId
stepId
executionId
actionId
messageId
```

وتُصنف الأدوات حسب الأثر:

* قراءة.

* كتابة.

* تعديل أو حذف.

* اتصال خارجي.

* إجراء على الجهاز.

* إجراء حساس أو غير قابل للعكس.

تكون الموافقات مرتبطة بالعملية المحددة، وليس بالمهمة عمومًا، بحيث لا يُعاد استخدام موافقة قديمة على إجراء مختلف.

### 3.8 إدخال GenUI داخل دورة التنفيذ

لا يُنشأ نظام GenUI منفصل عن الوكيل. يجب تسجيل أحداثه ضمن السجل نفسه، ومن أمثلتها:

```text
GENUI_REQUESTED
GENUI_SPEC_PROPOSED
GENUI_SPEC_VALIDATED
GENUI_RENDERED
GENUI_ACTION_REQUESTED
GENUI_ACTION_APPROVED
GENUI_ACTION_EXECUTED
GENUI_ACTION_FAILED
GENUI_ARTIFACT_CREATED
```

يرتبط كل عنصر GenUI بـ:

```text
taskId
taskRunId
stepId
messageId
genUiDocumentId
schemaVersion
artifactRefs
```

تُنفذ المرحلة هنا على مستوى ربط الهوية والأحداث فقط. أما تفاصيل نموذج بيانات GenUI والتحقق الأمني وحفظ artifacts فتُستكمل في المرحلة الخامسة.

### بوابة نجاح المرحلة الثالثة

* يمكن بدء مهمة جديدة واستكمال مهمة قديمة بصورة منفصلة.

* لا ينشئ Continue مهمة جديدة.

* كل استدعاء نموذج محلي أو سحابي يظهر كـ`ModelTurn`.

* يمكن معرفة سبب اختيار backend وأي fallback حدث.

* كل أداة مرتبطة بالمهمة والخطوة والرسالة.

* لا يحدث fallback يؤدي إلى تكرار أثر خارجي.

* كل تفاعل GenUI يمكن ربطه بالمهمة والتشغيل.

* حالة capability لا تختزل إلى boolean واحد.

* المحادثة العادية لا تتحول إلى مهمة دائمة إلا وفق سياسة admission المعتمدة.

### المرحلة الرابعة: الاستعادة والـOutbox والعمليات الخارجية

الهدف: حماية المهام من توقف العملية أو إعادة التشغيل أو تأخر المزود، مع ضمان عدم تكرار الآثار الجانبية غير المحسومة.

### الملفات الأساسية

* `agent/durable/DurableTaskRecoveryCoordinator.kt`

* `agent/durable/DurableTaskManager.kt`

* `agent/durable/DurableTaskRoomStore.kt`

* `agent/durable/DurableTaskExecutionBoundary.kt`

* `agent/durable/DurableTaskWorkPolicy.kt`

* `agent/durable/ExternalOperationPolling.kt`

* `agent/durable/ExternalOperationRecoveryCoordinator.kt`

* `app/AIRIApplication.kt`

* Workers وWorkManager adapters.

ملفات جديدة عند الحاجة:

```text
agent/durable/DurableTaskReconciler.kt
agent/durable/ExternalOperationReconciler.kt
agent/durable/TaskLease.kt
agent/durable/OutboxDispatcher.kt
```

### 4.1 الاستعادة عند إقلاع التطبيق

تُنفذ عملية reconciliation بعد تهيئة قاعدة البيانات وقبل فتح بوابة تنفيذ المهام الجديدة.

الترتيب:

```text
Application startup
      |
      v
Initialize Room
      |
      v
Load Task State
      |
      v
Inspect Active Runs
      |
      v
Inspect Claimed Operations
      |
      v
Reconcile Outbox
      |
      v
Reconcile External Operations
      |
      v
Publish Recovered State
      |
      v
Allow New Work
```

لا يُسمح لتشغيل مهمة جديدة بأن يسبق المصالحة مع السجلات غير المكتملة.

### 4.2 تفعيل Outbox بصورة فعلية

يُعتمد المسار:

```text
Room transaction:
    update task state
    append task event
    insert outbox command
COMMIT

OutboxDispatcher:
    read pending command
    enqueue unique WorkManager work
    record dispatch status
```

إذا فشل إدراج العمل في WorkManager، يبقى الأمر `PENDING` ويُعاد فحصه. ولا يُحذف من outbox لمجرد محاولة الإرسال.

يكون مفتاح العمل فريدًا:

```text
taskId + taskRunId + stepId + operationType
```

يجب اختيار `ExistingWorkPolicy` بعناية، وعدم استخدام `REPLACE` بطريقة قد تلغي عملًا صحيحًا ما زال قيد التنفيذ.

يدعم WorkManager العمل المستمر وجدولة العمل الفريد وإعادة المحاولة، لكنه لا يحل محل سجل المهمة أو ضمانات الأثر الخارجي. developer.android.com +3

### 4.3 استخدام Lease ومنع التنفيذ المتزامن

يُضاف `TaskLease` أو يُوسّع الموجود، ويشمل:

```text
leaseId
taskId
taskRunId
stepId
ownerId
leaseEpoch
claimedAt
expiresAt
heartbeatAt
stateVersion
```

القواعد:

* لا يعمل Workerان على الخطوة ذاتها بصورة متزامنة.

* لا يكفي انتهاء lease لإعادة تشغيل أداة مجهولة النتيجة.

* كل انتقال حالة يتحقق من `stateVersion` و`leaseEpoch`.

* أي callback قديم لا يستطيع إحياء تشغيل انتهى.

* يتعامل Worker مع الحالة الحقيقية من Room، لا مع البيانات القديمة التي مررت إليه عند الجدولة.

### 4.4 إدارة الأثر الخارجي

يجب توحيد دورة حياة `DurableOperationEntity`:

```text
PREPARED
   |
   v
CLAIMED
   |
   v
DISPATCHED
   |
   +----> SUCCEEDED
   |
   +----> FAILED
   |
   +----> UNKNOWN
```

المعاني:

* `PREPARED`: جرى حفظ نية تنفيذ العملية ومدخلاتها المنقحة.

* `CLAIMED`: جرى تخصيص التنفيذ لمالك محدد.

* `DISPATCHED`: أُرسل الطلب إلى الجهة الخارجية.

* `SUCCEEDED`: حُفظت نتيجة نجاح مؤكدة.

* `FAILED`: ثبت الفشل.

* `UNKNOWN`: لا يمكن تأكيد النتيجة بعد الانقطاع.

قبل إرسال أي أثر خارجي يجب حفظ العملية وهويتها وidempotency key. وبعد الإرسال يجب حفظ النتيجة أو انتقال الحالة إلى `UNKNOWN`.

قاعدة حاسمة: لا توجد معاملة ذرية عامة تجمع قاعدة بيانات الهاتف وأثرًا خارجيًا على الإنترنت. لذلك لا تُدّعى ضمانة exactly-once ما لم يقدمها المزود بعقد idempotency موثق. إذا لم يدعم المزود الاستعلام عن النتيجة أو idempotency، تكون المصالحة اليدوية هي المسار الآمن عند الغموض.

### 4.5 استعادة المهمة دون replay عشوائي

عند توقف العملية:

```text
RUNNING → PAUSED_SYSTEM
```

ثم يقرر `DurableTaskReconciler` ما إذا كانت الخطوة:

* قابلة للاستكمال من checkpoint.

* تحتاج إعادة محاولة آمنة.

* تنتظر عملية خارجية.

* تحتاج موافقة المستخدم.

* تحتوي أداة مجهولة النتيجة.

* تحتاج تدخلًا يدويًا.

لا يُعاد إنشاء المهمة من prompt الأصلي، ولا يُعاد تشغيل كامل `TaskRun` إذا كانت هناك خطوات مكتملة أو عمليات سبق إرسالها.

عند استكمال المهمة:

```text
Existing Task
      |
      v
Validate State Version
      |
      v
Validate Checkpoint
      |
      v
Reconcile Operations
      |
      v
Create New TaskRun
      |
      v
Continue From Safe Step
```

يُنشأ تشغيل جديد عند الحاجة، مع الاحتفاظ بتاريخ التشغيل السابق.

### 4.6 العمليات الخارجية والانتظار

يُربط `ExternalOperation` فعليًا بمصادره، وليس فقط بوجود Worker أو Registry.

لكل مزود:

* `providerOperationId`.

* `taskId` و`taskRunId`.

* idempotency key إن كان مدعومًا.

* حالة العملية الخارجية.

* آخر وقت تحقق.

* `nextPollAt`.

* `deadline`.

* عدد المحاولات.

* نتيجة المصالحة.

* سياسة backoff.

* webhook reference عند توفره.

يكون الانتظار:

```text
WAITING_EXTERNAL
      |
      v
Webhook or Bounded Polling
      |
      v
External Result Verified
      |
      v
Append Completion Event
      |
      v
WAITING_EXTERNAL → QUEUED
      |
      v
Create New TaskRun
      |
      v
Analyze External Result
```

لا يبقى Worker نشطًا طوال فترة انتظار طويلة. ولا يعاد تشغيل التشغيل القديم من البداية عند وصول النتيجة.

### 4.7 الموافقات أثناء توقف التطبيق

يجب أن تكون الموافقة:

* مرتبطة بـ`taskId` و`taskRunId` و`stepId` و`actionId`.

* ذات مدة صلاحية.

* ذات قرار محفوظ في السجل.

* غير قابلة لإعادة الاستخدام في عملية مختلفة.

* قابلة للمصالحة عند إقلاع التطبيق.

* مرتبطة بـ`stateVersion` لمنع الموافقة على حالة تغيرت.

لا يُنفذ الإجراء عند وصول موافقة متأخرة إذا لم تعد المهمة في الحالة المتوقعة.

### بوابة نجاح المرحلة الرابعة

* لا يُشغّل Worker قبل حفظ أمر الـoutbox.

* تكرار callback لا ينفذ الأداة مرتين.

* `UNKNOWN` لا يتحول إلى نجاح أو فشل بالتخمين.

* تُستعاد المهام المقطوعة إلى حالة مفهومة.

* لا يعاد تشغيل أثر خارجي غير محسوم.

* يمكن استكمال مهمة من checkpoint موثق.

* لا تعيد الموافقة المتأخرة فتح عملية قديمة.

* كل مزود خارجي له reconciliation contract واختبارات فعلية.

### المرحلة الخامسة: السجل التشخيصي، الخصوصية، المهام الفرعية، وGenUI وArtifacts

الهدف: تحويل السجل من Timeline للأحداث إلى سجل أدلة ونتائج قابل للفهم والتحقيق، وربط GenUI وArtifacts والمهام الفرعية دون تسريب معلومات حساسة.

### الملفات الأساسية

* `ai/agent/trace/AgentTrace.kt`

* `ai/agent/trace/ChatExecutionTraceMapper.kt`

* `ai/agent/trace/AgentTraceManager.kt`

* `core/ExecutionTraceGateway.kt`

* `execution/privacy/PrivacyGuard.kt`

* `agent/subagent/SubAgentTraceAdapter.kt`

* `agent/multiagent/SharedCognitiveBus.kt`

* `agent/observability/AgentObservabilityHub.kt`

* `workspace/ArtifactManager.kt`

* `agent/loop/tool/AgentFileHistory.kt`

* ملفات GenUI renderer وعقود البيانات.

### 5.1 مستويان للسجل

سجل المستخدم:

* الهدف.

* الخطة المعتمدة.

* الخطوات.

* اسم الأداة.

* حالة الأداة.

* النتيجة.

* المدة.

* سبب التوقف.

* حالة الموافقة.

* الملفات الناتجة.

* واجهات GenUI الناتجة.

* سبب الفشل بصورة مفهومة.

سجل المطور التشخيصي:

* provider وmodel.

* runtime type: local/cloud.

* سبب اختيار المحرك.

* fallback reason.

* retries.

* timeout.

* token usage إن توفر.

* وقت بدء واستجابة كل ModelTurn.

* checkpoint ID.

* lease owner وepoch.

* event sequence.

* operation status.

* error code.

* payload hash.

* version الخاصة بالـschema والـrenderer.

لا يظهر السجل التشخيصي للمستخدم العادي افتراضيًا، ولا يحفظ prompt كاملًا أو token أو كلمة مرور أو cookie أو access token أو بيانات اعتماد.

### 5.2 حماية المعلومات قبل التخزين

يتم redaction قبل كتابة الحدث أو Artifact، لا بعد إنشاء الملف.

يجب تغطية:

* مفاتيح API.

* access tokens.

* refresh tokens.

* كلمات المرور.

* بيانات ملفات المصادقة.

* cookies.

* بيانات المستخدم الخاصة.

* المحتوى الذي يحدده المستخدم باعتباره سريًا.

* تفاصيل أوامر النظام الحساسة.

تُضاف اختبارات تمنع تسرب الأسرار من tool arguments وmodel requests وprovider responses وstack traces.

تُراجع سياسة التخزين وفق OWASP MASVS، وبالأخص منع إدخال البيانات الحساسة إلى logs. OWASP Mobile Application Security +2

### 5.3 Artifacts وسجل الأدلة

لا يُخزن full tool output داخل صف الحدث.

يُحفظ المحتوى الكبير كـArtifact محلي أو مرجع تخزين مناسب، مع:

```text
artifactId
ownerUserId
taskId
taskRunId
sourceExecutionId
sha256
contentType
byteCount
createdAt
retentionPolicy
redactionStatus
storageLocation
```

القواعد:

* التحقق من نوع المحتوى الفعلي.

* فحص الحجم قبل الحفظ.

* منع الوصول خارج ملكية المهمة والمستخدم.

* التحقق من hash عند فتح Artifact.

* استخدام تخزين التطبيق الخاص للبيانات الحساسة.

* عدم نشر المسارات الداخلية أو مفاتيح التخزين في الواجهة.

* تنفيذ الحذف وفق الملكية والسياسة، مع عدم حذف المحادثة المرتبطة دون طلب صريح.

إذا احتاج Artifact إلى تشفير، تُدار مفاتيحه باستخدام آليات Android Keystore المناسبة. لا يُفترض أن وضع الملف داخل مساحة التطبيق يغني عن مراجعة سياسات النسخ الاحتياطي والمشاركة والتسريب.

### 5.4 جعل دورة الأداة قابلة للتحقيق

يجب أن تكون علاقة أحداث الأداة واضحة:

```text
TOOL_REQUESTED
      |
      v
TOOL_VALIDATED
      |
      v
APPROVAL_REQUESTED (if required)
      |
      v
APPROVAL_DECIDED (if required)
      |
      v
TOOL_STARTED
      |
      v
TOOL_OUTPUT
      |
      v
TOOL_COMPLETED / TOOL_FAILED / TOOL_UNKNOWN
      |
      v
VERIFICATION_STARTED
      |
      v
VERIFICATION_COMPLETED / VERIFICATION_FAILED
```

كل تلك الأحداث تشترك في `actionId` وهوية الأداة ذاتها، وتختلف فقط في نوع الحدث والوقت والحالة والنتيجة.

### 5.5 المهام الفرعية والـSubagents

يُربط كل Subagent بالمهمة الأم:

```text
parentTaskId
parentTaskRunId
parentStepId
spawnedByExecutionId
childTaskId
childTaskRunId
```

تُضاف ضوابط:

* حد أقصى لعمق المهام الفرعية.

* حد للمهام الفرعية المتزامنة.

* ميزانية زمنية.

* حد موارد أو token budget.

* سياسات تفويض للأدوات.

* إلغاء مترابط مع المهمة الأم وفق السياسة.

* منع الطفل من اكتساب صلاحيات لا تملكها المهمة الأم.

* الاحتفاظ بتاريخ المهمة الفرعية حتى بعد انتهاء المهمة الأم.

يجب أن تظهر المهام الفرعية في timeline كشجرة، مع إمكانية فتح سجل كل واحدة دون نسخ أحداثها في السجل الأم بصورة تسبب التكرار.

### 5.6 GenUI: عقد بيانات دائم وآمن

هذه نقطة أساسية لتميّز AIRI. يجب ألا تقتصر GenUI على كونها واجهة تظهر داخل رسالة؛ بل تصبح مخرجًا قابلًا للحفظ وإعادة العرض والتحقق.

يُعتمد عقد إصدار مستقل مثل:

```text
GenUiDocument
 ├── documentId
 ├── schemaVersion
 ├── rendererVersion
 ├── taskId
 ├── taskRunId
 ├── messageId
 ├── componentTree
 ├── dataReferences
 ├── actionDefinitions
 ├── artifactReferences
 ├── validationStatus
 └── createdAt
```

قواعد العقد:

* بيانات الواجهة منفصلة عن نص المحادثة.

* كل وثيقة لها `schemaVersion`.

* كل عنصر يتبع قائمة أنواع ومكونات معروفة للـrenderer.

* التحقق من المدخلات قبل العرض.

* تقييد حجم وعمق الشجرة.

* عدم تنفيذ JavaScript أو Kotlin أو أوامر خام يرسلها النموذج.

* لا يستطيع النموذج إنشاء callback اعتباطي أو فتح capability غير مسجلة.

* كل تفاعل يمر عبر Action Contract معروف.

* إذا احتاج التفاعل إلى أداة أو إجراء خارجي، يُحوّل إلى ToolOperation ويخضع لنفس السياسة والموافقة.

* كل نتيجة تفاعل تُسجل كحدث مرتبط بالعنصر والـ`actionId`.

* تُحفظ المراجع إلى Artifacts بدل تضمين الملفات الكبيرة داخل GenUI document.

### 5.7 دورة حياة GenUI

```text
Model / Agent
     |
     v
GenUI Spec Generated
     |
     v
Schema Validation
     |
     v
Capability and Permission Validation
     |
     v
Persist GenUI Document
     |
     v
Render with Allowlisted Components
     |
     v
User Interaction
     |
     v
Action Contract Validation
     |
     v
Tool / Local / Cloud Execution
     |
     v
Persist Action Result
     |
     v
Update GenUI State
```

يجب دعم:

* حفظ وثيقة GenUI مع المهمة والرسالة.

* إعادة عرضها بعد فتح السجل.

* التحقق من توافق إصدار الوثيقة مع renderer الحالي.

* fallback آمن عند عدم دعم renderer لعنصر قديم.

* تحديث حالة العناصر التفاعلية من نتائج الأدوات.

* ربط الصورة أو المستند أو Artifact بالعنصر الذي أنشأه.

* منع فقدان حالة الواجهة عند إعادة فتح المحادثة.

### 5.8 توحيد Observability

يبقى `AgentObservabilityHub` طبقة قياس وتشخيص، وليس مصدرًا ثانيًا لدورة حياة المهمة.

تُستمد metrics من الأحداث canonical:

```text
task_duration
run_duration
model_latency
first_token_latency
tool_duration
tool_failure_rate
fallback_rate
recovery_count
unknown_operation_count
approval_wait_duration
external_wait_duration
genui_validation_failures
artifact_creation_count
local_runtime_memory_usage
```

تُفصل القياسات عن بيانات المحتوى، ولا تتحول metrics إلى مخزن رسائل أو prompts.

### 5.9 retention وexport

سياسة منفصلة لكل نوع:

```text
live events        → قصيرة
user task history  → حسب إعداد المستخدم
diagnostic data    → مدة محدودة
security audit     → وفق سياسة الأمان
artifacts          → حسب الملكية وسياسة الاحتفاظ
GenUI documents    → مع المهمة أو وفق سياسة حذفها
```

يُضاف export تشخيصي JSON أو نصي، مع redaction قبل تكوين الملف، ويتضمن metadata وهوية الإصدارات والعلاقات والتسلسل وhash دون أسرار.

### بوابة نجاح المرحلة الخامسة

* يمكن معرفة سبب الفشل دون الحاجة إلى Logcat.

* لا يظهر prompt أو secret في سجل المستخدم.

* يمكن التحقق من Artifact وملكيته وhash.

* تظهر المهام الفرعية تحت المهمة الأم.

* يمكن إعادة عرض GenUI بعد إعادة فتح المحادثة.

* تتعامل الواجهة مع الإصدارات القديمة دون crash.

* كل تفاعل GenUI يمر عبر Action Contract.

* لا يستطيع مخرج النموذج تنفيذ كود اعتباطي.

* لا يصبح حجم السجل أو الملفات غير محدود.

### المرحلة السادسة: واجهة Manus-grade موحدة للمحادثة وسجل الوكيل وGenUI

الهدف: عرض نفس دورة حياة الوكيل في واجهة واحدة مفهومة. لا تُعاد كتابة Compose، بل تُطوّر الشاشات الحالية لتكون projections للسجل الموحد.

### الملفات الأساسية

* `ui/screens/AgentLogsScreen.kt`

* `ui/screens/AgentTraceDetailScreen.kt`

* `ui/trace/UnifiedExecutionTrace.kt`

* `ui/trace/InlineExecutionTrace.kt`

* `ui/activity/AgentLifecycleTrackerPanel.kt`

* `ui/activity/TaskInfoPanel.kt`

* `ui/run/AgentRunViewModel.kt`

* `ui/viewmodel/AgentViewModel.kt`

* `ui/screens/ChatScreen.kt`

* ملفات GenUI renderer.

* ملفات الترجمة:

    * `values/strings.xml`

    * `values-ar/strings.xml`

    * `values-es/strings.xml`

    * `values-zh/strings.xml`

### 6.1 واجهة سجل المهام

تتضمن شاشة Agent Logs:

* قائمة المهام.

* حالة المهمة الحالية.

* نوع التنفيذ local/cloud.

* آخر حدث.

* وقت البدء والانتهاء.

* رسالة المحادثة المرتبطة.

* حالة الموافقات.

* وجود عمليات خارجية قيد الانتظار.

* عدد المهام الفرعية.

* حالة وجود Artifact أو GenUI.

* سبب التوقف عند حدوثه.

يجب ألا تعرض شاشة السجل عمليات مجهولة وكأنها لم تحدث؛ بل تميزها بوضوح وتوضح أن المصالحة مطلوبة.

### 6.2 واجهة تفاصيل المهمة

تُقسم إلى:

```text
Task Details
 ├── Header
 │    ├── task status
 │    ├── active run
 │    ├── execution mode
 │    ├── backend / provider
 │    ├── elapsed time
 │    └── available controls
 │
 ├── Timeline
 │    ├── intent
 │    ├── plan
 │    ├── model turns
 │    ├── tool operations
 │    ├── approvals
 │    ├── verification
 │    ├── recovery
 │    ├── external operations
 │    ├── subagents
 │    └── final result
 │
 ├── Generated UI
 │    ├── GenUI preview
 │    ├── interaction history
 │    └── related artifacts
 │
 ├── Evidence
 │    ├── input preview
 │    ├── output preview
 │    ├── artifact references
 │    ├── error details
 │    └── diagnostic metadata
 │
 └── Runs
      ├── previous runs
      ├── interrupted runs
      └── current run
```

### 6.3 واجهة Continue وNew mission

يجب الفصل بصريًا ووظيفيًا بين:

```text
Continue task
Start new mission
Pause
Cancel
Open message
```

قواعد العرض:

* لا يظهر `Continue task` لمهمة terminal.

* لا يظهر عند وجود عملية `UNKNOWN` غير مصالحة.

* لا يظهر إذا لم يكن هناك checkpoint صالح.

* إذا كانت الموافقة مطلوبة، يظهر سبب الانتظار والإجراء المحدد.

* `Start new mission` ينشئ مهمة مستقلة ولا يكتب فوق القديمة.

* استكمال المهمة يرسل `taskId` و`expectedStateVersion` و`checkpointId` عند توفره.

### 6.4 Timeline والفلاتر

الفلاتر:

```text
All
Planning
Model
Tools
Files
Approvals
GenUI
Artifacts
Errors
Recovery
External Operations
Subagents
```

يُعرض لكل حدث:

* وصف مفهوم.

* وقت الحدوث.

* الحالة.

* المدة عند توفرها.

* ارتباطه بالخطوة والأداة.

* النتيجة المنقحة.

* إمكانية فتح التفاصيل.

يُضاف `Show raw steps` للسجلات القديمة أو عندما لا تكون الأحداث canonical متوفرة.

### 6.5 التتبع داخل فقاعة المحادثة

تُضاف واجهة Trace مصغرة:

* خطة مختصرة.

* خطوات التنفيذ.

* حالة الأدوات.

* الموافقات المعلقة.

* مخرجات GenUI.

* حالة المهمة النهائية.

تحتوي على زر فتح تفاصيل المهمة الكاملة. لا تُحمّل كل أحداث المهمة داخل فقاعة المحادثة.

### 6.6 عرض المحلي والسحابي

يُعرض مصدر التنفيذ بوضوح:

```text
Local model
Cloud model
Hybrid execution
Fallback occurred
Provider unavailable
Waiting for network
```

ولا يُكتفى بعرض اسم النموذج؛ يجب أن يكون ممكنًا معرفة ما إذا كانت الأداة نفسها قد نفذت محليًا أو عبر خدمة خارجية.

### 6.7 واجهة GenUI

يجب أن تدعم:

* عرض الوثيقة التوليدية داخل المحادثة.

* فتحها في مساحة موسعة.

* إعادة عرضها من سجل المهمة.

* توضيح حالة تحميل البيانات أو فشلها.

* عرض Artifacts المرتبطة.

* التمييز بين عنصر تفاعلي وعنصر ثابت.

* عرض حالة الإجراء الذي نفذه المستخدم.

* الرجوع إلى المهمة أو الخطوة التي أنشأت العنصر.

لا تُعرض وثيقة GenUI على أنها موثوقة قبل انتهاء التحقق من schema والقدرات المسموحة.

### 6.8 الأداء وإمكانية الوصول

* استخدام Paging 3 مع Compose للبيانات الكبيرة.

* lazy loading للأحداث.

* عدم تحميل سجل 10,000 حدث دفعة واحدة.

* دعم البحث بمعرف المهمة أو الرسالة أو الأداة أو الخطأ.

* عدم إعادة بناء الشاشة بالكامل مع كل event متدفق.

* فصل حالة live عن التاريخ المحفوظ.

* دعم RTL والنصوص الطويلة.

* توفير semantic labels للأزرار والعناصر التفاعلية.

* اختبار TalkBack والتفاعل باللمس.

توصي وثائق Android باستخدام Paging لعرض مجموعات البيانات الكبيرة داخل Compose، كما توضح أهمية Semantics لإمكانية الوصول والاختبارات. developer.android.com +2

### 6.9 الإشعارات

تُستخدم `AgentRunNotifier` لإشعارات:

* توقف مهمة بانتظار موافقة.

* توقف بسبب مشكلة تتطلب تدخلًا.

* اكتمال مهمة في الخلفية.

* فشل عملية خارجية.

* اكتمال Artifact مهم.

لا يُرسل إشعار لكل حدث صغير أو كل تحديث streaming.

### بوابة نجاح المرحلة السادسة

* لا تعرض الواجهة Trace فارغًا إذا كانت هناك أحداث محفوظة.

* لا يختلط تشغيل قديم مع تشغيل جديد.

* تعمل pagination والبحث مع سجل كبير.

* لا تتجمد واجهة المحادثة عند تدفق أحداث كثيرة.

* يعمل RTL والشجرة المتداخلة.

* لا يظهر Continue في الحالات غير القابلة للاستكمال.

* يمكن فتح الرسالة والمهمة والـArtifact والـGenUI المرتبطة.

* لا تكشف تفاصيل السجل التشخيصي للمستخدم دون صلاحية.

### المرحلة السابعة: التحقق الشامل والأداء والترحيل والتفعيل التدريجي

الهدف: إثبات أن المنظومة تعمل كوكيل مستمر وآمن، وليس مجرد واجهة تعرض أحداث تنفيذ.

### الملفات الأساسية

```text
app/src/test/java/com/airi/assistant/agent/durable/
app/src/test/java/com/airi/assistant/ai/agent/trace/
app/src/test/java/com/airi/assistant/data/run/
app/src/test/java/com/airi/assistant/ui/
app/src/androidTest/java/com/airi/assistant/
app/src/main/java/com/airi/assistant/app/AIRIApplication.kt
docs/product/AIRI_RELEASE_CLOSURE.md
```

وثائق جديدة:

```text
docs/product/AIRI_AGENT_TRACE_ACCEPTANCE_MATRIX_AR.md
docs/architecture/AGENT_EXECUTION_CANONICAL_MODEL.md
docs/architecture/AGENT_TASK_RECOVERY_CONTRACT.md
docs/architecture/GENUI_DOCUMENT_AND_ACTION_CONTRACT.md
docs/architecture/LOCAL_CLOUD_RUNTIME_ROUTING.md
```

### 7.1 اختبارات عقد الأحداث

يجب إثبات:

* كل حدث له `eventId`.

* كل حدث لديه `schemaVersion` صالح.

* كل حدث تابع لمهمة لديه `taskId`.

* كل حدث تشغيل لديه `taskRunId`.

* sequence متزايد داخل المهمة.

* لا يوجد تكرار لنفس idempotency key.

* late callback لا يعيد فتح run مكتمل.

* `parentId` غير الصالح لا يكسر projection.

* event قديم قابل للقراءة بعد migration.

* pagination لا تكرر ولا تفقد الأحداث.

* projection قابل لإعادة البناء من canonical journal.

### 7.2 اختبارات Lifecycle

```text
New mission
Continue existing task
Pause
Resume
User cancellation
Approval requested
Approval granted
Approval denied
Approval expired
Network pause
Provider unavailable
Budget pause
External operation wait
External operation completion
Terminal success
Terminal failure
Subagent creation
Subagent completion
GenUI generation
GenUI validation failure
GenUI action execution
Artifact creation
Artifact verification
```

### 7.3 اختبارات توقف العملية

يجب اختبار crash عند كل نقطة:

```text
before task commit
after task commit / before outbox
after outbox / before WorkManager
after WorkManager enqueue / before dispatch mark
after run claim
after step claim
before tool dispatch
after tool dispatch / before response
after response / before result commit
after result commit / before next step
during approval wait
during external polling
after external callback / before state update
after terminal event
during GenUI persistence
during Artifact creation
```

يجب تحديد حالة صحيحة لكل نقطة، مثل:

```text
PAUSED_SYSTEM
PAUSED_NETWORK
WAITING_EXTERNAL
UNKNOWN
MANUAL_RECONCILIATION_REQUIRED
SUCCEEDED
FAILED
```

ليس شرطًا أن تستأنف المهمة تلقائيًا. المطلوب أن تكون الحالة صادقة، قابلة للتفسير، ولا ينتج عنها replay غير آمن.

### 7.4 اختبارات local/cloud runtime

* نموذج محلي غير متاح عند بدء المهمة.

* نفاد ذاكرة النموذج المحلي.

* انقطاع streaming.

* انتهاء quota سحابية.

* timeout من المزود.

* fallback من local إلى cloud.

* fallback من cloud إلى local.

* نموذج لا يدعم tool calling.

* نموذج لا يدعم vision.

* استجابة structured output غير صالحة.

* اختلاف capabilities بين المزودات.

* التأكد من عدم تنفيذ الأداة مرتين عند تبديل النموذج.

لا يُسمح بالـfallback إذا كان سيؤدي إلى تكرار أداة سبق إرسالها ولم تُحسم نتيجتها.

### 7.5 اختبارات GenUI

* وثيقة صحيحة.

* schema version قديم.

* عنصر غير معروف.

* مكون خارج allowlist.

* شجرة متداخلة أكبر من الحد.

* payload أكبر من الحد.

* Action غير مسجل.

* Action يحتاج موافقة.

* Action ممنوع.

* renderer غير متوافق.

* إعادة فتح المحادثة.

* استعادة وثيقة بعد إغلاق التطبيق.

* فشل تحميل Artifact.

* تفاعل المستخدم مع عنصر بعد تغير stateVersion.

### 7.6 اختبارات الأمان والخصوصية

* اكتشاف مفاتيح API في الأحداث.

* منع حفظ access tokens.

* منع تسريب كلمات المرور إلى previews.

* منع عرض ملفات ليست ملك المهمة.

* فشل hash verification.

* Artifact بنوع محتوى غير متوقع.

* محاولة استدعاء capability غير مصرح بها.

* محاولة استخدام موافقة قديمة.

* محاولة إرسال GenUI Action غير مسجل.

* محاولة تنفيذ كود خام داخل GenUI.

* export يحتوي بيانات حساسة.

### 7.7 اختبارات الأداء

| القياس          | الاختبار                        |
| --------------- | ------------------------------- |
| فتح سجل الوكيل  | 200 تشغيل                       |
| تحميل سجل طويل  | 10,000 حدث عبر pagination       |
| ضغط الأحداث     | تدفق كثيف لأحداث الأدوات        |
| زمن الاستجابة   | أثر writer على أول token        |
| استهلاك الذاكرة | تشغيل مهام محلية مع سجل حي      |
| projection      | زمن تحديث AgentRunDatabase      |
| recovery        | زمن المصالحة بعد إقلاع التطبيق  |
| GenUI           | زمن التحقق والعرض               |
| Artifacts       | الملفات الكبيرة والتحقق من hash |
| التخزين         | أثر retention والتنظيف          |

توضع أهداف أداء فعلية بعد قياس baseline على أجهزة Android المستهدفة، ولا توضع أرقام نظرية غير مختبرة كمعيار نجاح.

### 7.8 التفعيل التدريجي

الترتيب الملزم:

* تفعيل عقد الهوية canonical واختباره دون تغيير السلوك.

* تفعيل `TaskEventWriter` للأحداث الداخلية ضمن نطاق محدود.

* تفعيل projection الجديد في وضع المقارنة مع القديم.

* التأكد من عدم وجود فقد أو تكرار في السجلات.

* تفعيل تسجيل الأدوات الآمنة.

* تفعيل ModelTurn للمحركات المحلية والسحابية.

* تفعيل GenUI event journal.

* تفعيل admission للمهام ذات الأثر.

* تفعيل outbox reconciliation.

* تفعيل recovery للمهام `QUEUED` و`PAUSED_SYSTEM` القابلة للاستكمال.

* تفعيل external reconciliation للمزودات التي تملك عقدًا موثقًا.

* تفعيل `Continue task` للمستخدم بعد نجاح اختبارات process-death.

* تفعيل واجهة التفاصيل الموسعة.

* إزالة compatibility writers بعد إثبات الترحيل وإصدارات مستقرة.

### 7.9 بوابة الإطلاق النهائي

لا يُفعّل النظام لجميع المستخدمين قبل:

* نجاح اختبارات JVM.

* نجاح اختبارات Android المطلوبة.

* نجاح compile وlint.

* نجاح migrations من قواعد البيانات القديمة.

* نجاح fault injection.

* نجاح اختبارات الأمان.

* ثبات projection.

* عدم وجود فقد أو تكرار في journal.

* نجاح استعادة العمليات المجهولة دون replay.

* نجاح GenUI renderer مع بيانات محفوظة قديمة.

* نجاح local/cloud routing وفق السياسات.

* عمل feature flags والعودة إلى السلوك السابق عند تعطيلها.

### نموذج التشغيل النهائي المستهدف

بعد تنفيذ المراحل السبع، يصبح تسلسل AIRI كالتالي:

```text
                         USER
                           |
                           v
                    Conversation UI
                           |
                           v
                 Intent / Request Resolver
                           |
                           v
                Capability & Policy Check
                           |
                           v
                Task Command Boundary
                  /               \
                 /                 \
          New Mission          Continue Task
                \                 /
                 \               /
                  v             v
                    AgentTask
                        |
                        v
                    TaskRun
                        |
                        v
                 Planner / AgentLoop
                        |
          +-------------+--------------+
          |             |              |
          v             v              v
      ModelTurn      ToolOperation   GenUI
          |             |              |
       +--+--+          |              |
       |     |          v              v
       v     v       Approval      Schema Validation
     Local  Cloud        |              |
       |     |           v              v
       +--+--+         Dispatch       Renderer
          |             |              |
          v             v              v
       Response       Result       UI Actions
          |             |              |
          +-------------+--------------+
                        |
                        v
               Canonical TaskEvent
                        |
                        v
               Durable Event Journal
                        |
           +------------+------------+
           |            |            |
           v            v            v
        Live UI    AgentRun       Audit Log
                   Projection
           |
           v
    Unified Timeline
           |
    +------+------+-------+
    |      |      |       |
    v      v      v       v
 History Artifacts GenUI  Diagnostics
           |
           v
     Checkpoint / Recovery
           |
           v
       Continue Task
```

### النموذج الذي يجب أن يراه المستخدم

```text
AgentTask
 ├── ConversationMessage
 ├── TaskRun 1
 │    ├── Intent
 │    ├── Plan
 │    ├── ModelTurns
 │    │    ├── Local Model
 │    │    └── Cloud Model
 │    ├── ExecutionSteps
 │    │    ├── ToolOperations
 │    │    ├── Approvals
 │    │    ├── Verifications
 │    │    └── GenUI Documents
 │    ├── Artifacts
 │    ├── Checkpoints
 │    ├── ExternalOperations
 │    ├── ChildTasks
 │    └── Final Result
 │
 ├── TaskRun 2 (continued)
 │    ├── Recovery Events
 │    ├── Resumed Steps
 │    └── Final Result
 │
 └── Canonical TaskEvent Journal
```

### ترتيب الملفات حسب نوع العمل

| نوع التغيير                | الملفات الأساسية                                                                                                       |
| -------------------------- | ---------------------------------------------------------------------------------------------------------------------- |
| الهوية والعقود             | ExecutionStatusBus.kt, TraceEventContract.kt, ExecutionTraceEvent, AgentEvent.kt, DurableTask.kt                       |
| الحدث الدائم               | DurableTaskRoomStore.kt, DurableTaskManager.kt, TaskEventWriter.kt, AgentRunEntities.kt              