# عقد artifacts والنشر في AIRI

هذا العقد يميز بين ثلاث عمليات مختلفة يجب ألا تظهر للمستخدم أو للنموذج كأنها عملية واحدة.

## إنشاء ملف محلي

أدوات `generate_document` و`generate_text_artifact` و`generate_spreadsheet` و`generate_pdf` و`generate_presentation` تنشئ ملفات داخل مساحة AIRI المحلية. ناتج العرض التقديمي الحالي هو `ODP` متعدد الشرائح، وليس `PPTX`. أداة الجداول تنشئ XLSX جدوليًا وتحافظ على الأرقام والصيغ البسيطة، لكنها ليست محرر Excel متقدمًا.

`generate_website` ينشئ ملف HTML ذاتيًا ويحفظه داخل مساحة AIRI. الناتج ليس استضافة، ولا نشرًا على الإنترنت، ولا رابط `https://` عامًا. `generate_app` ينشئ ZIP لملفات مصدر المشروع فقط؛ لا ينتج APK، ولا يثبت التطبيق، ولا ينشره.

## معالجة ملف موجود مقابل التوليد من prompt

`process_image` و`process_audio` و`process_video` تعالج ملفًا موجودًا من URI. الاسم التاريخي `generate_audio`، إن وصل من مسار توافق قديم، يعامل كـalias لمعالجة الصوت الموجود ولا يعني توليد صوت أو موسيقى.

أما التوليد من وصف نصي فهو مسار منفصل: `generate_image_from_prompt` و`generate_music_from_prompt` و`generate_video_from_prompt`. هذه المسارات تحتاج provider وmodel route وcredential صالحًا، ولا يجوز تحويل فشل المزود إلى نجاح شكلي. الموسيقى والفيديو مصنفان `EXTERNAL_VERIFICATION_REQUIRED` إلى أن ينجح بناء Android واختبار تشغيل حي مع provider صالح.

## الروابط وحالة النشر

`preview` و`download` في نتيجة الأداة روابط لمساحة AIRI المحلية. رابط التنزيل المعتاد هو `content://` أو رابط داخلي محمي، وليس رابطًا عامًا. لذلك تحمل نتائج artifacts metadata صريحًا:

- `artifactScope: local_workspace`
- `publicationState: not_published`
- `operation: processed_local` أو `generated_from_prompt` للوسائط

لا يجوز عرض زر “رابط عام” أو الادعاء بأن الموقع أو الملف منشور ما لم يُنفذ مسار نشر منفصل بموافقة المستخدم، وتخزين سحابي اختياري، وسياسة احتفاظ، ورابط موقّع منتهي الصلاحية.

## حالة الموسيقى والفيديو

وجود كود provider أو tool schema لا يساوي إثبات التشغيل. مصفوفة المنتج تسجل إنشاء الموسيقى والفيديو من prompt كـ`EXTERNAL_VERIFICATION_REQUIRED`، وتوثيق المزود يطلب Android SDK واختبارات JVM وبناء التطبيق واختبارًا حيًا بمفتاح صالح قبل رفع الحالة إلى `IMPLEMENTED`.

المصادر المرجعية:

- `docs/product/AIRI_PRODUCT_CAPABILITY_MATRIX.md`
- `docs/MEDIA_GENERATION_PROVIDER_SUPPORT_AR.md`
- `docs/AIRI_KNOWN_LIMITATIONS.md`
