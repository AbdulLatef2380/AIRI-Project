# مواصفات المرحلة الخامسة: سجل الأدلة والخصوصية والمهام الفرعية وGenUI

## الهدف

إكمال 5.4–5.6 فوق `main` الحالي بحيث تصبح نتائج التنفيذ قابلة للتحقيق مع خصوصية افتراضية، وتظهر المهام الفرعية كشجرة ملكية مستقلة، وتُحفظ GenUI كوثيقة آمنة قابلة لإعادة العرض والتحقق، مع ربط الأدوات والرسائل والمهام والـArtifacts عبر هويات ثابتة. لا يعاد تنفيذ ما دخل في `97012f4d`؛ يُستكمل ويُختبر.

## افتراضات ونطاق

1. تبقى Room v25 وواجهات الرسائل القديمة قابلة للقراءة؛ لا تُحذف بيانات أو أحداث قديمة.
2. مصدر الحقيقة للأدلة هو `CanonicalTaskEvent`، وتظل سجلات المطور منفصلة عن إسقاط المستخدم.
3. مدخلات النموذج غير موثوقة دائمًا؛ لا تنفذ GenUI أي JavaScript أو Kotlin أو أوامر، وأفعالها محصورة في عقد معلوم.
4. تنفيذ الأدوات الخارجية يظل خلف `ToolDispatcher` وسياسة الصلاحيات والموافقات الموجودة؛ لا يُستحدث مسار تنفيذ مباشر من واجهة GenUI.
5. الميزانيات تقيّد التنفيذ الفعلي لا الوصف فقط: child لا يستهلك أكثر من المخصص المتبقي، ولا يُعاد ضبط مهلة المهمة عند retry أو delegation.

## العقود المطلوبة

### 5.4 دورة دليل الأداة

`TOOL_REQUESTED → TOOL_VALIDATED → [APPROVAL_REQUESTED → APPROVAL_DECIDED] → TOOL_STARTED → TOOL_OUTPUT → TOOL_COMPLETED | TOOL_FAILED | TOOL_UNKNOWN → VERIFICATION_STARTED → VERIFICATION_COMPLETED | VERIFICATION_FAILED`.

- كل الانتقالات تحمل `actionId` ثابتًا و`toolName` ثابتًا، وتُرفض أحداث الأداة التي تخالف المالك أو الترتيب أو الأداة.
- رفض/تعذر التحقق من صلاحية الأداة لا يسجل نجاحًا؛ يُحفظ سبب آمن محدود، ولا تحفظ الحجج الخام.
- حدث موافقة الأداة يرتبط بالـ`actionId` ذاته. التحقق الفاشل يبقى منفصلًا عن فشل التنفيذ؛ نتيجة الأداة لا تُسوّى مع حكم التحقق.
- تحفظ الأدلة التشخيصية تفصيليًا ضمن حدود وصولها؛ projection المستخدم يحوي وصفًا ونتيجة منقحة فقط ولا يكشف prompts أو أسرارًا أو stack traces أو حججًا خامًا.

### 5.5 lineage وحدود subagent

- lineage غير قابل للتعديل بعد بدء الطفل، ويحتوي الحقول الستة المحددة أعلاه؛ `childTaskId` و`childTaskRunId` لا يُستنتجان من حالة الواجهة.
- الحد الأعلى للعمق 3؛ الحد الافتراضي للتزامن 4؛ حد الزمن monotonic موروث من الأب ولا يتجدد مع محاولات التشغيل؛ تقدير/احتياطي الرموز مشترك ومحدود على مستوى شجرة الأب.
- أدوات الطفل هي تقاطع `allowedTools` الخاصة بالأب مع عقد capability للطفل؛ لا توسّع runtime capabilities صلاحيات الأدوات. كل استدعاء خارجي يمر بالسياسة وموافقة الأداة نفسها.
- إلغاء الأب يلغي أبناءه وفق structured concurrency، وينتج child terminal cancelled/timeout لا نجاحًا زائفًا. تُحفظ أحداث الطفل بهويته ويمكن استرجاعها بعد انتهاء الأب؛ سجل الأب يحتوي عقدة/مرجع child واحدة بدل نسخ أحداث child كلها.

### 5.6 وثيقة GenUI

`GenUiDocument` مستقل ذو `documentId`, `schemaVersion`, `rendererVersion`, `taskId`, `taskRunId`, `messageId`, `componentTree`, `dataReferences`, `actionDefinitions`, `artifactReferences`, `validationStatus`, `createdAt`.

- يحفظ المستند منفصلًا عن نص الرسالة ويعاد تحميله من persistent message/task projection؛ `documentReference` يشير إلى `documentId` ثابت.
- المكونات محصورة في allowlist الحالية؛ تحقق الإصدار والملكية، وحد أقصى 64 KiB وحجم/عمق الشجرة قبل التخزين وقبل العرض. لا تفسير لشيفرات أو callbacks model-supplied.
- لكل فعل نوع معروف ومُسجل، وسياق owner؛ إجراءات الموافقة تمر عبر approval contract، وأي أداة/إجراء خارجي يمر عبر ToolOperation والسياسات نفسها. لا يملك النموذج تعريف capability جديدة.
- كل تفاعل/نتيجة يحمل `documentId`, `componentId`, `actionId`, message/task/run owner في evidence. لا تضمّن ملفات كبيرة؛ المراجع فقط، مع تحقق من ملكية الـArtifact ومحتواه قبل القراءة/العرض.

## التقنية والبنية

Android/Kotlin، Jetpack Compose، Coroutines، Room وGson. تلتزم التغييرات بأنماط `CanonicalTaskEvent`, `ExecutionStatusBus`, `DurableTaskManager`, `ChatMessagePartsCodec`, `GenerativeUiCompiler` و`ArtifactManager`. توضع اختبارات JVM تحت `app/src/test/java/com/airi/assistant/...`.

## التحقق

- اختبارات JVM موجهة لكل عقود الانتقال/redaction/lineage/حدود الميزانية والإلغاء/وثيقة GenUI واستعادتها ومراجع Artifact.
- `./gradlew :app:testDebugUnitTest` ثم `./gradlew :app:assembleDebug` متى توفرت بيئة Android SDK/NDK المطلوبة.
- `git diff --check`، فحص الملفات المولدة والأسرار، مراجعة جميع call sites المتأثرة.
- تحقق من SHA وحالة `origin/main` بعد الدفع العادي؛ لا يُدّعى نجاح CI أو اختبار جهاز ما لم يُنفّذ بالفعل.

## الحدود

- **دائمًا:** fail-closed للهوية والإصدار والملكية والميزانيات؛ توافق رجعي؛ redaction قبل أي persistence؛ اختبارات regression.
- **مسموح ضمن التفويض الصريح:** تعديل عقود Room/serialization إضافةً عند الضرورة، وإضافة migration واختبارها.
- **ممنوع:** force-push، إزالة سجلات قديمة، تمرير نص/مرفقات/أسرار إلى projection المستخدم، تنفيذ شيفرة من GenUI، أو منح الطفل قدرات أكثر من الأب.

## معايير القبول

1. اختبار يثبت تسلسل دورة أداة صحيحًا وتشارك جميع الأحداث `actionId` و`toolName`، ورفض التكرار/الهوية المتضاربة/نجاح بعد إلغاء أو تحقق فاشل.
2. اختبارات تنقية تثبت عدم تسرب قيم secrets من الأحداث والملخصات وسجل الملفات وArtifact descriptions/previews إلى التخزين أو projection المستخدم.
3. اختبارات lineage تُثبت جميع الحقول، حد العمق والتزامن والزمن/الرموز، عدم تصعيد الأدوات، وإلغاء الطفل مع حفظه دون duplicate events بالأب.
4. اختبار serialize→reload→validate→render لوثيقة GenUI بإصدارها ومراجعها وownership؛ رفض unknown component/action، overflow/deep tree، شيفرة ومراجع Artifact غير المملوكة.
5. كل المسارات تكون موصولة بالمشغلات/الرسائل/المخازن الفعلية، ولا يبقى adapter أو document model يتيمًا.
6. نجاح الاختبارات الممكنة وبناء JVM/Android، توثيق صريح لأي gate غير متاح، commit مقصود واحد أو أكثر، دفع `main` عادي وتحقق من SHA البعيد.
