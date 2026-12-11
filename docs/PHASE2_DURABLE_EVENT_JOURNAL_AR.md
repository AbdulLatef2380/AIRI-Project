# المرحلة الثانية: سجل الأحداث الدائم وتوحيد الإسقاطات

## مصدر الحقيقة

يُستخدم جدول `durable_task_events` داخل `AiriDatabase` كسجل canonical append-only. تمت إضافة أعمدة العقد `eventId`, `taskId`, `taskRunId`, `sequence`, `eventType`, `schemaVersion`, `occurredAt`, `recordedAt`, `parentId`, `actionId`, `payloadRef`, و`payloadPreview` عبر migration `20→21`. الأعمدة القديمة مثل `type`, `summary`, `detail`, و`recordedAtMs` بقيت لتوافق واجهات timeline والاستيرادات السابقة، ولا تُحذف أي بيانات قديمة.

يفرض Room فهارس حسب المهمة والتشغيل والتسلسل ونوع الحدث، وفهرسًا فريدًا عالميًا لـ`eventId` بالإضافة إلى مفتاح التوافق القديم. يخصص `TaskEventRepository` التسلسل داخل معاملة SQLite باستخدام `MAX(sequence)+1`، ويعيد `Inserted` أو `Duplicate` أو `Conflict` عند إعادة callback أو اختلاف payload تحت نفس المعرّف.

## حد الكتابة

`TaskEventWriter` هو الحد الوحيد للأحداث task-scoped القادمة من `AgentEventBus`. يتحقق من `CanonicalTaskEvent`, ينقح preview وidentifiers، يرفض المهمة المجهولة، ويكتب الصف canonical. إذا كان الحدث انتقال حالة، يحدّث `durable_tasks` في المعاملة نفسها؛ الانتقالات المتأخرة بعد الحالة النهائية تُحفظ في التاريخ ولا تعيد فتح المهمة.

الأحداث التي تعرّف دورة المهمة أو التشغيل أو الخطوة أو الأداة أو الموافقة أو النتيجة النهائية تعامل كـ`GOVERNING` ولا يسمح مسار الكتابة بإسقاطها. أنواع العرض المتكررة تبقى قابلة للتصنيف `DISPLAY` عبر `CanonicalEventType.durability`; ويمكن لاحقًا إضافة دمج/snapshot لهذه الأنواع دون المساس بالأحداث الحاكمة.

## الإسقاطات

المسار المعتمد هو:

```text
ExecutionStatusBus / Agent runtime
        -> AgentEventBus (live bounded delivery)
        -> TaskEventWriter
        -> durable_task_events (AiriDatabase)
        -> TaskEventProjector
        -> AgentRunStore (derived read model)
```

يبقى `ExecutionStatusBus` قناة حية، ويبقى `ExecutionAuditLog` sink تدقيق مستقلًا. لا يكتب أي منهما إلى سجل canonical مباشرة. يحتفظ `AgentRunStore` بمسار توافق للأحداث القديمة غير المرتبطة بـ`taskId`، بينما أحداث المهمة لا تصل إلى الإسقاط إلا بعد قبولها أو اكتشاف أنها duplicate في الكاتب canonical.
