# مواصفات استكمال تكامل المرفقات — 2026-12-04

## الهدف
إكمال التكامل الوظيفي للعرض الموحد للمرفقات ومراجعة دورة البيانات الحالية، مع الحفاظ على حدود الصلاحيات وخصوصية الأدلة وعدم إضافة dependency.

## التقنية والمواضع
Android/Kotlin، Compose، Room، Coil الموجودة، `MediaMetadataRetriever` المدمجة عند الحاجة. نقاط الدخول: `ui/components/UnifiedAttachmentPresentation.kt`, `AttachmentPresentationAdapters.kt`, `ui/trace/InlineExecutionTrace.kt`, `ui/viewmodel/ChatViewModel.kt`, `memory/dao/MemoryDao.kt`, `memory/repository/MemoryManager.kt`, `util/ChatExporter.kt`, `util/ChatImporter.kt`.

## العقود
- كل عنصر عرض يحتفظ بهويته ومصدره الفعلي؛ لا تحويل إلى `ChatAttachment` اصطناعي.
- نواتج `write_file` وArtifacts تستخدم الإسقاط الموحد مع الحفاظ على Open/Save/Share الحالي.
- لا تُعرض بيانات الموصل النصية كملف قابل للفتح. الموصلات الحالية ترجع نصًا وحقول بيانات عامة؛ لا توجد قدرة تنزيل محلية ضمن العقد.
- الفيديو يعرض thumbnail مصغّرًا عند إمكان فك إطار من URI/مسار خارج Main؛ الفشل يعود لأيقونة واضحة. زر التشغيل يفتح مشغل Android `VideoView` مع `MediaController` ولا يبدأ التشغيل إلا بإجراء صريح من المستخدم.
- JSON export/import يحافظ على `attachmentJson` و`partsJson`؛ الرسالة ذات النص الفارغ لا تُرفض إذا حملت أجزاءً أو metadata صالحة. عند الاستيراد يعاد بناء projection للرسائل فورًا من البيانات المحفوظة.
- Room schema/migrations والـtransport لا تتغير بلا ضرورة؛ prune والحذف ينظفان الملفات staged مع الحفاظ على الملفات المشتركة والتحقق من traversal وsymlink.

## أوامر التحقق
- `git diff --check`
- `./gradlew :app:testDebugUnitTest --no-daemon`
- `./gradlew :app:assembleDebug --no-daemon`
- إن تعذر Android SDK محليًا: توثيق العائق وتشغيل CI الموجود بعد push؛ لا تعديل Gradle/Workflow لهذا الغرض.

## أسلوب واختبار
اتباع Kotlin/Compose patterns القائمة، اختبار adapters والسياسات JVM أولًا، واختبارات Android/Compose/Room حيث تتطلب framework. لا تُعلن نجاح اختبارات لم تعمل.

## الحدود
- دائمًا: الحفاظ على أفعال البطاقات القائمة، metadata-only trace، والمفتاح المستقر لكل عنصر.
- الرجوع قبل إضافة dependency أو تغيير CI/schema غير قابل للتوافق.
- ممنوع: تحويل metadata إلى payload/URI وهمي، أو ضمّن ملفات ثنائية في JSON من غير عقد واضح.

## معايير الإنجاز
1. فيديو بمصدر URI أو ملف يعرض إطارًا مصغرًا غير حاجب مع fallback، بلا autoplay، وبدون تشغيل capability غير مربوط.
2. كل موضع من output/Artifact/GenUI/Trace الموجود أصلًا يستخدم projection أو تُوثق حدود القدرة الحقيقية للموصل.
3. اختبارات تثبت تصدير/استيراد حقول metadata والأجزاء والرسائل ذات الأجزاء فقط، وRoom/transport contracts الحرجة.
4. لا dependency/Workflow تغييرات غير مبررة؛ بناء واختبارات محلية أو CI موثق بدقة.
5. تغييرات ملتزمة ومدفوعة إلى `main` والتحقق من حالة remote/CI.
