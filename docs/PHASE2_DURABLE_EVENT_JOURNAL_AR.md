# المرحلة الثانية: سجل الأحداث الدائم وتوحيد الإسقاطات

## مصدر الحقيقة وحد المعاملة

جدول `durable_task_events` في `AiriDatabase` هو السجل canonical للأحداث المرتبطة بالمهمة. تحفظ أعمدة العقد `eventId`, `taskId`, `taskRunId`, `sequence`, `eventType`, `schemaVersion`, `occurredAt`, `recordedAt`, `parentId`, `actionId`, `payloadRef`, `payloadPreview`, وهوية التنفيذ والرسالة ومصدر الترتيب. بقيت الأعمدة القديمة لدعم استيراد timeline السابق وقراءته.

تضيف ترقية Room من الإصدار 21 إلى 22 حقول `executionId`, `traceId`, `messageId`, `causationId`, `sourceSequence` إلى الحدث، وحقول retry إلى `durable_task_outbox`. وتضيف فهارس القراءة حسب نوع الحدث والزمن والتسلسل.

`TaskEventRepository.append` ينفذ ضمن معاملة واحدة في `AiriDatabase`: التحقق من callback المكرر أو المتعارض، وإلحاق الحدث، وتحديث حالة المهمة ونسخة JSON و`stateVersion` باستخدام CAS عند وجود انتقال حالة صالح، وإضافة أمر `PROJECT_CANONICAL_EVENT` إلى outbox. أي فشل قبل commit يتراجع عن هذه الكتابات كلها. لا توجد معاملة مشتركة بين `AiriDatabase` و`AgentRunDatabase`.

ضغط نافذة `TaskTimelineEvent` القديمة يحذف صفوف `TASK_TIMELINE` وحدها؛ ولا يحذف أو يعيد ترقيم صفوف `CANONICAL`، وقد أضيف اختبار يثبت بقاء الحدث canonical بعد تجاوز نافذة الـ400 حدث وإعادة حفظ المهمة.

يعيد callback المطابق الحدث المحفوظ بتسلسله نفسه ولا يكرر الصف. ويُرفض استخدام `eventId` نفسه مع محتوى مختلف. تحمي قيود الحالة النهائية والتوقيت و`currentRunId` المهمة من تحديث حالة أحدث بحدث متأخر. بعد commit يزامن التطبيق cache مدير المهام إذا كان المدير مهيأً، كي لا يستخدم `stateVersion` قديماً في CAS لاحق.

## الإسقاط القابل لإعادة البناء

المسار هو:

```text
AgentEventBus
    -> TaskEventWriter
    -> AiriDatabase transaction:
         AgentTask + Canonical TaskEvent + projection outbox
    -> asynchronous TaskEventProjector
    -> AgentRunDatabase / AgentRunStore
```

يقرأ `TaskEventProjector` الأحداث canonical بصفحات مرتبة حسب `(sequence, eventId)`. ثم يكتب صف الحدث وملخص التشغيل وprojection cursor داخل معاملة واحدة في `AgentRunDatabase`. عند تعطل العملية بعد حفظ الإسقاط وقبل تأكيد outbox، يعيد التشغيل الحدث بمفتاح `eventId`، ويتحقق من cursor، ثم يؤكد الأمر دون صف مكرر.

يبدأ التطبيق replay للسجل عند التشغيل، ويعيد بناء الإسقاط لكل مهمة من `AiriDatabase`. كما يعالج أوامر outbox المستحقة دورياً. تسجل الإخفاقات برمز آمن وعدّاد محاولات وموعد retry بتأخير أسي محدود. يبقى بث `AgentEventBus` ومسار trace الحي منفصلين عن عمل الإسقاط؛ تعثر `AgentRunDatabase` لا يوقف البث.

أحداث `AgentEvent` ذات `taskId` لا تُكتب مباشرة إلى `AgentRunStore`. ويُمنع إدراج trace ختامي task-scoped كمسار قراءة موازٍ. تبقى الأرشيفات القديمة للتوافق، ولا تصبح مصدراً canonical للأحداث الجديدة.

## مسؤوليات المخازن

| المكوّن | المسؤولية في هذه المرحلة |
| --- | --- |
| `TaskEventWriter` و`TaskEventRepository` | التحقق والإلحاق الدائم داخل `AiriDatabase` وإدارة outbox الإسقاط |
| `ExecutionStatusBus` | التحديثات الحية فقط؛ لا يكتب مباشرة في السجل canonical |
| `AgentRunStore` و`AgentRunDatabase` | read model قابل للحذف وإعادة البناء، مع تلخيص وتشغيل وtimeline وقراءات مرقمة |
| `ExecutionTraceArchive` | توافق واستعادة traces القديمة المرتبطة بالرسائل |
| `AgentTraceManager` و`AgentTraceStore` | إدارة سجل التتبع القديم وعمليات التوافق والحذف |
| `LiveTraceBridge` | وصل أحداث runtime الحية بواجهة trace القديمة، دون امتلاك السجل الدائم |
| `ExecutionAuditLog` | أحداث تدقيق أمنية محدودة وسلامة السجل؛ ليس timeline للمهمة |

## Pagination وقراءة التاريخ

يوفر `TaskEventRepository` صفحات canonical حسب `taskId`, أو `taskId + taskRunId`, أو `taskId + eventType`, أو `taskId + [fromInclusive, toExclusive)`. ترتيب الصفحات ثابت باستخدام `(sequence, eventId)` ومؤشر آخر صف. لا تستخدم هذه الاستعلامات `OFFSET`، وتحدّ أحجام الصفحة بين 1 و500.

يوفر `AgentRunStore` قراءات keyset مقابلة من read model حسب المهمة والتشغيل والنوع والزمن. ويُحذف cursor عند مسح الإسقاط، كي لا يتجاوز replay أحداثاً حُذفت من قاعدة القراءة.

## الاختبارات وبوابة التحقق

أضيفت اختبارات Room instrumentation للتحقق من:

- rollback لصف المهمة والحدث وأمر الإسقاط عند حقن فشل قبل commit.
- تطابق callback وإعادة استعمال `eventId` مع payload مختلف.
- بقاء outbox قابلاً لإعادة المحاولة بعد فشل بين commit الإسقاط وإقرار الأمر.
- إعادة بناء `AgentRunStore` من الحدث canonical دون تكرار.
- عدم إعادة فتح run مكتمل عند إسقاط حدث غير نهائي متأخر.
- التصفح عبر صفحات زمنية متتابعة دون فقد أو تكرار.
- بقاء الحدث canonical بعد ضغط نافذة timeline القديمة وإعادة حفظ المهمة.

حالة التنفيذ على فرع العمل المبني على `main` عند `374bc250`: تغييرات التطبيق والترحيلات والاختبارات والتوثيق موجودة محلياً. لم تنفذ اختبارات Gradle في هذه البيئة؛ فشل إعداد المشروع لأن Android SDK غير موجود (`SDK location not found`). لذلك تبقى بوابة الاختبار وCI مطلوبة قبل إعلان إغلاق المرحلة. كما أن `app/schemas/com.airi.assistant.memory.AiriDatabase` في المستودع لا يحتوي حالياً schema مصدّراً للإصدار 21 أو 22؛ لم يُنشأ مخطط مصطنع دون أداة Room المولدة.
