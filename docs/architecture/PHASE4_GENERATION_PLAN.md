# خطة إكمال المرحلة الرابعة: توافق المدخلات والمخرجات وقدرات التوليد

## الجزء المنفذ في هذه الدفعة

تمت إضافة عقد typed لمسارات التوليد في `ModelCapabilityEngine` عبر `GenerationRoute` و`GenerationRouteCatalog`. لم يعد إعلان capability وحده كافياً للسماح بالتنفيذ؛ يجب أن يكون route مسجلاً، قابلاً للتنفيذ، ومطابقاً لنوع المخرج المطلوب. يوجد حالياً route مسجل واحد فقط: `image.pollinations.v1`. تبقى مسارات الصوت والموسيقى والفيديو محجوبة حتى تسجيل provider حقيقي وربطه بالتنفيذ.

هذا الجزء لا يدّعي أن توليد audio/music/video مكتمل. السجل هو admission boundary فقط، وليس بديلاً عن backend.

## الهدف النهائي

لكل نوع مخرج يجب أن يتوافر عقد provider حقيقي، وتحقق من capability، والتحقق من المدخلات، وتخزين artifact، واختبار contract أو end-to-end. الأنواع المطلوبة هي:

- الصورة: prompt إلى bytes صورة قابلة للفك ثم artifact موثق.
- الصوت: prompt إلى audio bytes مع MIME وcodec معروفين ثم artifact.
- الموسيقى: prompt إلى music bytes مع مدة وحدود حجم واضحة ثم artifact.
- الفيديو: prompt إلى video bytes أو job polling من provider ثم artifact، مع حدود زمنية وحجمية.

## ترتيب التنفيذ المقترح

### 1. توحيد عقود provider

الملفات:

- `app/src/main/java/com/airi/assistant/attachments/MediaArtifactService.kt`
- ملف جديد مقترح: `app/src/main/java/com/airi/assistant/attachments/GenerationProvider.kt`
- `app/src/main/java/com/airi/assistant/execution/ModelCapabilityEngine.kt`

المطلوب:

- تحويل provider contracts إلى أنواع typed منفصلة للصورة والصوت والموسيقى والفيديو.
- إضافة `providerId`, `routeId`, `input contract`, `output MIME`, و`execution mode`.
- فصل synchronous generation عن asynchronous job/polling.
- عدم السماح لمسار معلن في profile إذا لم يكن له binding فعلي في `GenerationRouteCatalog`.

### 2. ربط route بالـ provider الفعلي

الملفات:

- `ModelCapabilityEngine.kt`
- `MediaArtifactService.kt`
- ملف جديد لكل provider فعلي، مثلاً:
  - `PollinationsImageGenerationProvider.kt`
  - `AudioGenerationProvider.kt`
  - `MusicGenerationProvider.kt`
  - `VideoGenerationProvider.kt`
- `app/src/main/java/com/airi/assistant/config/` أو موضع إعدادات connectors المعتمد في المشروع.

المطلوب:

- تسجيل route فقط بعد وجود implementation قابل للاستدعاء.
- أخذ endpoint وcredentials من connector/secret policy، وعدم وضع مفاتيح داخل source.
- تحديد timeout، retry policy، maximum response bytes، وredaction policy.
- رفض provider response إذا كان MIME أو bytes أو codec مخالفاً للعقد.

### 3. ربط القدرات بالمسار التنفيذي

الملفات:

- `ModelCapabilityEngine.kt`
- `app/src/main/java/com/airi/assistant/agent/loop/tool/ToolDispatcher.kt`
- `app/src/main/java/com/airi/assistant/agent/loop/tool/ToolSchema.kt`
- `app/src/main/java/com/airi/assistant/agent/subagent/impl/MediaGenerationAgent.kt`

المطلوب:

- استدعاء `checkGeneration()` قبل أي network/provider call.
- تمرير descriptor الخاص بالنموذج النشط بدلاً من الاعتماد على capability معلنة فقط.
- منع تنفيذ `generate_audio`, `generate_music`, و`generate_video` إذا لم يوجد route وprovider binding.
- إبقاء URI processing منفصلاً عن prompt generation؛ `processAudio()` و`processVideo()` ليسا توليداً.
- توحيد أخطاء admission وprovider إلى نتائج typed لا تحتوي response bodies أو أسراراً.

### 4. artifacts وprovenance

الملفات:

- `app/src/main/java/com/airi/assistant/workspace/ArtifactManager.kt`
- `app/src/main/java/com/airi/assistant/attachments/GeneratedArtifactService.kt`
- `app/src/main/java/com/airi/assistant/memory/entity/ArtifactEntity.kt`
- `app/src/main/java/com/airi/assistant/memory/AiriDatabase.kt`

المطلوب:

- تخزين MIME والامتداد والـ codec/metadata الضروري لكل نوع.
- التحقق من hash بعد الكتابة وبعد استعادة Room.
- حفظ provider/route/model/run/trace في provenance المسموح به فقط.
- منع إدخال bytes أو provider response الخام في السجلات أو واجهة المستخدم.

### 5. الاختبارات المطلوبة

اختبارات JVM:

- `ModelCapabilityEngineTest.kt`: unknown route، route غير مطابق، route غير executable، capability unsupported، route صالح.
- اختبار contract لكل provider باستخدام fake provider.
- اختبار حدود prompt والـ dimensions والـ duration والحجم وMIME.

اختبارات Android instrumentation:

- `MediaArtifactGenerationE2ETest.kt`: provider → validation → artifact → Room metadata → hash verification.
- اختبار فشل provider وعدم إنشاء artifact جزئي.
- اختبار MIME غير صحيح وbytes غير قابلة للفك.
- اختبار الخصوصية: maximum privacy يمنع cloud provider قبل أي network call.
- اختبار استعادة artifact ثم `verifyArtifact()`.

### 6. تشغيل CI قبل إعلان الاكتمال

- توفير Android SDK و`local.properties` أو runner Android فعلي.
- تشغيل JVM unit tests.
- تشغيل connected Android tests.
- تشغيل `python3 tools/verify_core_changes.py` ومعالجة كل فشل مرتبط بالتغييرات الجديدة قبل الدفع.
- مراقبة GitHub Actions بعد كل push.

## معيار الإعلان عن اكتمال المرحلة الرابعة

لا تُعلن capability `SUPPORTED` إلا إذا تحقق الشرطان معاً:

1. يوجد provider backend حقيقي قابل للاستدعاء ومربوط بـ route مسجل.
2. يمر provider contract وend-to-end test لمسار tool/agent إلى artifact الموثق.

إذا لم يتوافر backend لنوع معين، يجب أن يبقى `UNKNOWN` أو `UNSUPPORTED` وأن يرفض `checkGeneration()` التنفيذ برسالة واضحة.
