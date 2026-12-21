# إصلاحات تقرير تدقيق Agent Trace

> **تنبيه صريح:** لم يكن في بيئة العمل Gradle ولا kotlinc ولا شبكة، لذلك **لم يُبنَ المشروع ولم يُشغَّل أي اختبار**.
> كل التعديلات كُتبت ودُقِّقت بالقراءة والمقارنة مع النسخة الأصلية فقط.
> شغّل أولًا: `./gradlew compileDebugKotlin testDebugUnitTest` وأصلح أي خطأ بناء قبل الدمج.

## منفَّذ (غير مختبر آليًا)

- **الحذف والخصوصية (T-33/34/35):** حذف النسخ `.bak` و`.tmp` و`.corrupt` مع الأرشيف والمخزن؛ `ExecutionAuditLog.wipeForAccountDeletion()`؛
  `DataDeletionCoordinator` يمسح كل مخازن الأثر (ويفشل صراحةً إن لم يُمسح سجل التدقيق)؛ `SensitiveLocalFileCleaner` يكنس الملفات المشتقة.
- **تعريف موحّد لنهاية التنفيذ (T-14):** `EXECUTION_TERMINAL_KINDS` / `isExecutionTerminal` بدل خمس نسخ متباينة.
- **مولّد RECOVERING المفقود:** `ExecutionStatusBus.onNextModelRequest` يسجّل RECOVERING بعد أداة فاشلة/مجهولة/ملغاة، فلم تعد كل جولة نجت من فشل تُسجَّل فاشلة.
- **الفشل اللاصق في المحوّل:** RESULT_RETURNED المتأخر لا يحوّل خطوة فاشلة إلى خضراء؛ حفظ `errorCode` (كود آلي فقط) و`terminalKind`.
- **ثبات الحالة:** إغلاق التنفيذ عند المصدر في `ChatViewModel`، وتسجيل الطلب المُستبدَل كملغى، وتفضيل الـ model/provider المحلولين.
- **معرّفات النماذج:** السماح بـ `vendor/model` مع رفض `..`.
- **AgentTraceManager:** حاجز مسح الحساب (wipe fence)، idempotency للإنهاء، إزالة الأقدم بحسب آخر نشاط، `deleteForMessage` يشمل اللقطة الحية، `clearTraces` يُبقي الجارية، تسجيل أخطاء الإسقاط.
- **AgentTraceStore:** تحميل متسامح لكل سجل، حجر الملف التالف إلى `.corrupt` بدل الكتابة فوقه، ميزانية 2MB لا تُسقط السجل كاملًا، حفظ governance/toolName/terminalKind.
- **الهرمية:** `AgentTrace.hierarchy` آمنة من الدورات والأب الذاتي.
- **حالة «ملغى» في الواجهة:** `AgentRunMapper.isCancelled` يعتمد `terminalKind` أولًا.
- **SubAgentTraceAdapter (T-38):** إغلاق الإجراء بنفس اسم الأداة الذي طُلب به.
- **اختبارات جديدة:** `TraceAuditFixesTest` + اختبارات في `AgentTraceStoreTest` و`ExecutionTraceArchiveTest` و`ExecutionAuditLogTest` و`SensitiveLocalFileCleanerTest`.

## الجولة الثانية (غير مختبرة آليًا أيضًا)

- **T-14د/T-27/T-43 سياسة المحتوى:** `TraceContentPolicy` — قائمة سماح لمفاتيح التحكم غير الحساسة (limit, mode, format, timeout…) بقيم رمزية قصيرة فقط؛ كل نص حر (query/path/filename…) يبقى `[OMITTED]`. تُطبَّق في الناقل والمحوّل والمدير (طبقة واحدة متسقة).
- **T-15:** اللقطات الجارية تُحفظ على القرص (مع تقييد 2 ثانية) وتُقرأ بعد إعادة التشغيل كتشغيل **مقطوع** (`terminalKind=INTERRUPTED`, FAILED) لا كـ«قيد التشغيل».
- **T-26:** تحذير في السجل عند وجود سجلات بإصدار schema أحدث؛ واختبارات لقراءة الإصدار 1 والأحدث.
- **T-08ب:** `ExecutionTraceBuffer.rejectionCounts()` + `ExecutionStatusBus.traceRejections()` + تحذير في السجل (رموز أسباب بلا محتوى) بدل الإسقاط الصامت.
- **T-41:** `TOOL_UNKNOWN/VALIDATED/DISPATCHED/RESULT_RETURNED` ضمن عائلة الأداة، والحالة الصريحة FAILED/CANCELLED تغلب على RUNNING (لا دوّار عالق).
- **T-42:** `AgentEvent.status` + تمرير `status` و`toolName` عبر `AgentEventTraceAdapter`.
- **T-38ب:** نشر آخر جزء جزئي حتى لو أقصر من الحد، وعدم تكرار النشر عند الاكتمال.
- **T-21:** تقادم الـbuilders بحسب آخر نشاط لا وقت البدء.
- **T-01:** الطلبات المرفوضة قبل التنفيذ (مزوّد موقوف / إذن الإنترنت) تترك سجلًا طرفيًا بكود السبب.
- **T-40:** `ModelCostRateRegistry` وربطه في `AgentLoop` (لا أسعار مضمّنة عمدًا كي لا تُعرض تكلفة مختلقة؛ سجّل الأسعار الحقيقية عبر `register`).
- **T-31:** مورد تسمية مستقل بدل `stringResource(..., "").substringBefore` — وكان `%1$d` مع نص فارغ يسبب **استثناء/انهيار** في شاشة التفاصيل؛ مع تسمية أنواع الخطوات في 4 لغات.
- **T-32ج:** معرّف الإشعار 31 بت بدل 16 بت (كان يتصادم).
- **T-24:** تسجيل تحذير عند إسقاط الأرشيف لأقدم الآثار بسبب الحد.
- **T-44/T-17 (جزئي):** تصفية أحداث العرض المضمّن مرة واحدة لكل تغيّر، وتجميع Regex مسبقًا.

## غير منفَّذ (ويحتاج قرارًا أو عملًا أكبر)

- T-28: إعادة بناء Room كاملة الدقة (تحتاج تغيير مخطط/هجرة Room).
- T-05، T-08ج (buffer واحد نشط)، T-29 (حد FULL_TEXT_CAP)، T-30 (تخطي مسار المهام مقصود)، T-32ب، T-40ب (attempt/أول توكن)، T-22 (توحيد الترتيب في mergeRunSources).
- T-32 (بقية النصوص الإنجليزية في النسخ/المشاركة وlastWorkerRunTimeFormatted).
