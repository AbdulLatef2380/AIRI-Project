# تقرير تحسين تجربة AIRI — المراحل 5 و6 و7

## الملخص التنفيذي

تم تنفيذ طبقة عرض موحدة للمرفقات عبر Composer ورسائل المستخدم ونتائج الأدوات وTrace وArtifacts وGenUI، مع الحفاظ على مصادر الحقيقة الحالية وعدم إنشاء نظام موازٍ. أضيفت provenance صريحة وسياقات عرض وقوالب للحالات الإعلامية والمستندية والصوتية والكود والملفات العامة والتحميل الكبير، مع منع منح Open/Save/Share/Play من البطاقة وحدها. كما تم ضبط إزالة التكرار لتستخدم الهوية المثبتة فقط، وإبقاء Tool Output النصي وevidence الكامل داخل `ToolOutputCard`.

تم تنفيذ تحسينات responsive وRTL والوصولية والـpreviews، وإضافة سياسة pure لمخرجات الأدوات واختبارات JVM للمسارات الأساسية. فحوص Python وأمن المشروع و`git diff --check` أعطت نتائج ناجحة فعلية. أما بوابات Gradle فلم تبدأ مهام الاختبار أو البناء بعد تهيئة المشروع لأن بيئة التنفيذ لا تحتوي Android SDK ولا `local.properties` صالحاً؛ لذلك لا يسجل هذا التقرير نجاحاً وهمياً لبوابات Android.

## المرحلة الخامسة — توحيد المرفقات وGenUI

### المنفذ

- إضافة `AttachmentPresentationContext` للسياقات: Composer، Message، Tool Output، Trace، Artifact، GenUI، Workspace.
- إضافة `AttachmentPresentationTemplate`: Media، Document، Text/Code، Audio، Generic، Large File Progress.
- إضافة `sourceReference` للحفاظ على provenance والربط بمصدر الحقيقة.
- ربط adapters الخاصة بـ`ChatAttachment` و`AgentFileCard` و`ArtifactManager.Artifact` و`AssistantToolOutput` و`AttachmentDeliveryEvidence` وGenUI media.
- دمج legacy image وattachments وmanifest في projection واحد داخل `UserBubble` وإزالة العرض القديم المنفصل.
- توحيد Artifact cards مع projection واستخدام artifact ID الحقيقي في `onPreview`.
- الحفاظ على `ToolOutputCard` والنص/evidence وعدم منح tool metadata قدرات فتح أو حفظ أو مشاركة غير مثبتة.
- dedupe يعتمد على source reference أو projection ID فقط؛ تشابه الاسم أو MIME أو الحجم لا يدمج ملفين من تشغيلين مختلفين.
- GenUI media يحتفظ بالـcorrelation والقدرة المثبتة ولا يخترع URI أو Open capability.

### الملفات الرئيسية

- `app/src/main/java/com/airi/assistant/ui/components/UnifiedAttachmentPresentation.kt`
- `app/src/main/java/com/airi/assistant/ui/components/AttachmentPresentationAdapters.kt`
- `app/src/main/java/com/airi/assistant/ui/components/ArtifactReferenceCardView.kt`
- `app/src/main/java/com/airi/assistant/ui/screens/ChatScreen.kt`
- `app/src/main/java/com/airi/assistant/ui/text/ContentAwareMessageRenderer.kt`
- `app/src/main/java/com/airi/assistant/ui/text/AssistantOutputPresentation.kt`

## المرحلة السادسة — الأداء والوصولية وresponsive

- اختيار `LazyRow` للعرض الأفقي و`Column` للعرض الرأسي للملفات المتعددة غير compact.
- الإبقاء على stable keys في القوائم؛ وتحسين AgentFileCards ليستخدم الاسم والحجم والنوع بدلاً من الاسم وحده.
- الحفاظ على minimum touch target بحجم 48dp للأزرار التفاعلية.
- إضافة `contentDescription` و`stateDescription` للحالات، مع موارد Android الحالية للحالات loading/error/unsupported/missing.
- عدم تشغيل الفيديو تلقائياً؛ تشغيله يتم من زر صريح، واستخراج poster خارج Main باستخدام `Dispatchers.IO`.
- إضافة previews للحالات mixed/missing/loading، وRTL/LTR، وfont scale، وأحجام 320dp و360dp و393dp، إضافة إلى dark/light وstreaming.
- إبقاء `Uri` و`Bitmap` و`Context` في طبقة Android presentation وعدم نقلها إلى domain contracts.
- إضافة `AIRI_UI_ARCHITECTURE_AND_GAP_AUDIT.md` بخريطة مصدر الحقيقة والـprojection والـcallback واختبار كل مسار.

## المرحلة السابعة — بوابة الإصدار والتقرير

### نتائج تحقق فعلية

| البوابة | النتيجة |
|---|---|
| `python3 tools/verify_core_changes.py` | PASS — 101/101 checks |
| `python3 tools/security_scan.py` | PASS — لا توجد secret findings |
| `python3 scripts/airi_core_health.py` | PASS للفحوص الأساسية؛ سجّل REVIEW لمؤشرات بنيوية موجودة مسبقاً: 7 ملفات Kotlin كبيرة، marker candidates وempty callbacks |
| `git diff --check` | PASS بلا مخرجات |
| `:app:testDebugUnitTest` | لم تبدأ: Android SDK غير موجود |
| `:app:lintDebug` | لم تبدأ: Android SDK غير موجود |
| `:app:assembleDebug` | لم تبدأ: Android SDK غير موجود |
| `:app:assembleRelease` | لم تبدأ: Android SDK غير موجود |
| `:app:bundleRelease` | لم تبدأ: Android SDK غير موجود |
| `:app:assembleDebugAndroidTest` | لم تبدأ: Android SDK غير موجود |

رسالة Gradle الفعلية المتكررة: `SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable or by setting the sdk.dir path in .../local.properties`.

### الاختبارات المضافة

- context/template projection للرسائل والميديا.
- missing projection بدون capabilities.
- GenUI projection لا يخترع Open.
- dedupe عند تطابق source reference.
- عدم دمج ملفين متشابهين بلا identity مشتركة.
- Tool Output dedupe يحتفظ بآخر evidence كامل لنفس ID ويُبقي IDs المستقلة.

## الالتزام

- Commit: `11845201` — `Unify conversation attachment presentation`
- الفرع: `ui/conversation-experience-polish`
- تم استبعاد ملف الخطة المحلي غير المتعقب عمداً من commit للحفاظ عليه دون تغيير:
  `docs/superpowers/plans/2026-12-03-attachment-presentation-redesign.md`

## القيود والخطوة التشغيلية التالية

لا يمكن إعلان اكتمال بوابة Android أو دفع نتيجة مبنية إلى `main` قبل توفير Android SDK/`local.properties` أو تشغيل CI الذي يملك SDK. بعد توفر البيئة، يجب إعادة تشغيل البوابات الستة كاملة، ثم مراجعة diff، ثم دمج fast-forward أو Pull Request دون force push. الـpreviews الحالية دليل تصميمي قابل للمراجعة وليست بديلاً عن Compose/device screenshot tests.
