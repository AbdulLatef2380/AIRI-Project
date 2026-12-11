# تدقيق المرحلة الخامسة — سجل الأدلة والخصوصية والمهام الفرعية وGenUI وArtifacts

## النطاق

تم تدقيق مسارات `ExecutionTraceGateway` و`AgentTraceManager` و`ChatExecutionTraceMapper`، والسجل canonical عبر `TaskEventWriter` و`TaskEventRepository` و`TaskEventProjector`، ومسار المهام الفرعية، و`SharedCognitiveBus`، و`AgentObservabilityHub`، و`AgentFileHistory`، و`ArtifactManager` وعقود Room وGenUI.

## الحالة الحالية

### user evidence projection

يوجد عرض نشاط قابل للعرض للمستخدم عبر `ActivityEvent`، ويوجد تحويل chat إلى `AgentTrace`، لكنهما ليسا عقداً واحداً لسجل أدلة ونتائج. `ChatExecutionTraceMapper` يطوي مراحل الأداة إلى خطوة، ويخفي payloads، لكنه لا يحتفظ صراحةً بكل حقول الهدف والخطة والنتيجة والملفات وواجهات GenUI في نموذج واحد. `TaskEventProjector` يعيد بناء read model لكنه يترك تفاصيل العرض في طبقة أخرى. يلزم تثبيت projection آمن ومحدد الحقول، مع اعتبار `ActivityVisibility` حد العرض لا مجرد metadata.

### developer diagnostic projection

البيانات التشخيصية موجودة جزئياً في `AgentTrace` و`AgentObservabilityHub` و`ExecutionStatusBus`: model/provider/fallback/model turns وبعض العدادات. لا يوجد حد persistence موحد يضمن أن التشخيص منفصل عن user projection، كما أن بعض producers القديمة ترسل prose مباشرة إلى `ExecutionTraceGateway`.

### redaction boundaries

- `AgentTraceManager` و`ChatExecutionTraceMapper` ينقحان بعض الحقول، لكن redaction موزع ومكرر.
- `TaskEventWriter` ينقح `payloadPreview` بنمط محدود بعد `validate`؛ لا يغطي بشكل موحد stack traces وtool arguments وprovider responses وcookies وrefresh tokens وuser-secret markers.
- `SharedCognitiveBus.publish` يرسل summary غير منقح إلى activity، و`payload` يبقى كائناً حراً داخل الذاكرة.
- `AgentFileHistory` يحفظ before/after الخام على القرص، رغم أن التعليق نفسه يقر بأنه خارج `PrivacyGuard`. هذا يخالف شرط redaction قبل التخزين.
- `ArtifactManager` يكتب المحتوى النصي إلى الملف قبل وجود حد حجم، وpreview/description/provenance لا تمر كلها عبر boundary موحد.

### Artifact metadata and storage gaps

`Artifact` و`ArtifactEntity` يملكان project/session/task/run/step/hash/mime/size/timestamps، لكنهما يفتقدان أو لا يسمّيان صراحةً:

- `ownerUserId`.
- `taskRunId` canonical بدلاً من الاعتماد على `runId` legacy.
- `sourceExecutionId`.
- `retentionPolicy`.
- `redactionStatus`.
- `storageLocation` كقيمة مقيدة لا كمسار داخلي معروض.

كما لا يوجد تحقق فعلي من magic bytes/content type للثنائيات؛ التحقق الحالي يثبت الحجم والhash والمسار فقط. مسارات القراءة العامة `readContent` و`readContentForProject` لا تنفذ دائماً `verifyArtifact` قبل القراءة.

### GenUI linkage gaps

GenUI يحمل `sourceExecutionId/sourceMessageId/sourceTaskId/sourceRunId/schemaVersion` في action ويمر عبر source gate، و`GenUiArtifactWorkspace` يفرض project ownership وhash/path checks. لا يوجد حتى الآن سجل canonical صريح يثبت علاقة `artifactId` و`renderer/schema version` و`sourceMessageId` داخل user evidence projection، ولا تحقق مركزي من أن artifact المشار إليه ينتمي إلى نفس task/run/execution عند كل presentation path.

### subagent correlation gaps

`SubAgentTraceAdapter` ينسخ `executionId` و`parentId` ويولد action ids، لكنه لا يفرض parent execution/task/run/message identity في `SubAgentContext`، ولا يمرر `sourceMessageId` أو `parentExecutionId` كعقد مستقل إلى كل event. `AgentMessage.correlationId` اختياري ولا يُفرض على request/result/error، كما أن `SharedCognitiveBus` لا يحمل task/run/execution ownership.

### retention and deletion gaps

هناك retention محدود في `AgentTraceManager` و`AgentFileHistory`، وحذف artifacts للجلسة/الحساب، لكن Artifact metadata لا يحمل retention policy، ولا توجد عملية عامة تتحقق من ownership قبل `deleteArtifact(id)`، ولا مسار موحد يحذف derived evidence وfile history وGenUI references مع بقاء المحادثة ما لم يطلب المستخدم حذفها.

## خطة الإصلاح المنفذة/المطلوبة

1. توحيد redaction النصي قبل كل persistence boundary، بما في ذلك maps وstack traces وsummaries وfile snapshots.
2. إضافة Artifact metadata additive مع migration Room صريحة، وتحديد owner/task-run/source-execution/retention/redaction/storage location.
3. رفض artifact النصي قبل الكتابة إذا تجاوز الحد، والتحقق من UTF-8 وMIME/magic bytes للثنائيات المدعومة، وإعادة التحقق من hash قبل القراءة.
4. فرض ownership على القراءة والحذف، مع إبقاء `internalLink` وFileProvider دون نشر المسار الداخلي.
5. تثبيت user-safe evidence projection منفصل عن developer diagnostics، مع عدم عرض developer projection افتراضياً.
6. ربط GenUI وArtifacts بالأدلة عبر identity ثابتة وrenderer/schema versions.
7. فرض correlation للمهام الفرعية والـbus وعدم بث payload أو secret summary إلى activity.
8. إضافة regression tests لتسريب الأسرار من tool args/model requests/provider responses/stack traces/artifact preview/metadata/file history، واختبارات migration والملكية/hash/MIME/الحذف.

## بوابات التحقق

- `git diff --check`.
- اختبارات JVM الموجهة للمسارات المعدلة.
- Gradle unit tests/lint/assemble المتاحة في البيئة.
- فحص الأسرار والملفات المولدة.
- مقارنة `HEAD` المحلي مع `origin/main` بعد الدفع، مع توثيق أي gate غير قابل للتشغيل بسبب البيئة بدقة.
