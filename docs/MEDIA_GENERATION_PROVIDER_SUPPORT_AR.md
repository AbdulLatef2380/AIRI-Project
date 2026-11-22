# دعم إنشاء الموسيقى والفيديو وتوجيه المزود

**آخر تحديث:** 23 نوفمبر 2026  
**Commit الشفرة:** `61a6bea2` — `feat(media): add prompt-based music and video generation`  
**فرع التحقق:** `main`  
**الحالة:** التنفيذ البرمجي مضاف؛ لم يُثبت نجاح البناء أو التشغيل الحي بعد.

## الملخص

أضيفت إلى تطبيق Android أداتا إنشاء منفصلتان عن معالجة الملفات المرفقة: `generate_music_from_prompt` و`generate_video_from_prompt`. تستخدمان المزود المحدد حاليًا في تفضيلات نمط التنفيذ، وتقرآن مفتاحه من `SecureApiKeyStore` المشفر. لا تستخدمان مفتاحًا محفوظًا لدى مزود آخر كبديل صامت، ولا تدّعيان أن اختيار نموذج محادثة عام يتيح تلقائيًا إنشاء الموسيقى أو الفيديو.

## التوجيه المدعوم

| المزود المختار | موسيقى | فيديو | السلوك |
|---|---|---|---|
| Google Gemini | مدعوم عبر مسار Gemini/Lyria 3.5 | مدعوم عبر Gemini Omni | استخدام مفتاح Gemini المحفوظ داخل التطبيق؛ طلب الفيديو يعالج استجابة URI عند الحاجة ويتحقق من نطاق المصدر قبل التنزيل. |
| OpenRouter | غير مدعوم لهذا المسار | مدعوم إذا وجد الكتالوج نموذج فيديو يحقق متطلبات الطلب | اكتشاف النماذج والخصائص من كتالوج الفيديو الحي، ثم إنشاء مهمة غير متزامنة واستطلاعها وتنزيل الناتج بعد التحقق. |
| OpenAI، Anthropic، أو مزود مخصص آخر | غير مدعوم في التنفيذ الحالي | غير مدعوم في التنفيذ الحالي | رفض صريح برسالة مناسبة بالعربية والإنجليزية، دون تبديل المزود أو إيهام المستخدم بنجاح الإنشاء. |

تظل قائمة النماذج وقدراتها والأسعار المعلنة في OpenRouter متغيرة؛ يختار التنفيذ نموذجًا متوافقًا مع مدة الفيديو ونسبة الأبعاد ودقة 720p وفق بيانات الكتالوج التي يعيدها المزود. لا يُستنتج دعم إنشاء الموسيقى من دعم الرد الصوتي أو تحويل النص إلى كلام.

## ضوابط التنفيذ والحماية

- يُمنع الاتصال السحابي عند تعطيل الوصول السحابي، ويُرفض الطلب عند غياب مفتاح المزود المطلوب أو عدم دعم المزود لنوع الوسائط.
- يمر إنشاء الوسائط عبر بوابة الموافقة وسياق المهمة الحالي، مع مهلة أطول لمسار الفيديو غير المتزامن.
- تُفحص نسب الأبعاد وعقود التوليد قبل الإرسال. كما تُفحص MIME وتوقيعات الملفات والحجم، ويُنزّل الناتج من نطاقات المزود المسموح بها فقط.
- تحفظ المخرجات كـartifact موثق. لا تسجل مفاتيح API أو روابط التنزيل في السجلات.
- تظهر رسائل إعداد ثنائية اللغة، ويُنبه المستخدم إلى أن إنشاء الوسائط قد يسبب رسومًا لدى المزود.

## التغييرات الرئيسية

- `app/src/main/java/com/airi/assistant/attachments/PromptMediaGenerationProviders.kt`: مسارات Gemini وOpenRouter، اكتشاف النماذج والاستطلاع والتحقق والتنزيل.
- `app/src/main/java/com/airi/assistant/attachments/MediaArtifactService.kt`: اختيار المزود النشط، قراءة المفتاح المشفر، والتحقق وحفظ artifacts.
- `app/src/main/java/com/airi/assistant/execution/ModelCapabilityEngine.kt`: عقود التوليد والتحقق من نسب الأبعاد.
- `app/src/main/java/com/airi/assistant/agent/loop/tool/ToolSchema.kt` و`ToolDispatcher.kt`: تعريف الأدوات وتنفيذها.
- `app/src/main/java/com/airi/assistant/agent/loop/AgentLoopTaskRuntime.kt`: ربط التنفيذ ببوابة الموافقة وسياق المهمة.
- `app/src/main/java/com/airi/assistant/ui/screens/ModelSettingsScreen.kt` وموارد `values` و`values-ar`: حالة الجاهزية ورسائل الواجهة الإنجليزية والعربية.
- اختبارات توجيه دون اتصال واختبار عقد نسب الأبعاد ضمن `app/src/test`.

## التحقق والقيود الحالية

نجح `git diff --check` والتحقق من صحة ملفات XML. **لم ينجح التحقق من بناء Android أو تشغيل اختبارات Gradle** لأن Android SDK غير متاح في بيئة التنفيذ، ولم يُجر اختبار حي للمزود لأن مفتاح المستخدم محفوظ داخل التطبيق ولا يتاح في بيئة البناء. لذلك تسجل مصفوفة قدرات المنتج الحالة `EXTERNAL_VERIFICATION_REQUIRED`، ولا ينبغي اعتبار الميزة مثبتة التشغيل قبل تنفيذ خطوات القبول أدناه.

### خطوات القبول المتبقية

1. في بيئة تتوفر فيها Android SDK، شغّل اختبارات JVM ذات الصلة ثم بناء التطبيق وتحقق من ترجمة ملفات Kotlin.
2. على جهاز أو محاكي، اختر Gemini وأدخل مفتاحًا صالحًا من إعدادات التطبيق؛ اختبر توليد الموسيقى والفيديو، الرسائل عند غياب المفتاح، رفض الوصول السحابي، وحفظ artifacts.
3. اختر OpenRouter بمفتاح صالح واختبر اكتشاف نموذج فيديو متوافق، حالة عدم توفر نموذج مناسب، والاستطلاع والتنزيل.
4. تحقق أن OpenAI وAnthropic والمزود المخصص لا ينتجون ادعاءً زائفًا بتوليد وسائط غير مدعوم.
5. تحقق من الرسائل العربية والإنجليزية، موافقة المستخدم، حدود حجم الملف، تنقية السجلات، والتنبيه إلى التكلفة الفعلية.

## مصادر واجهات المزود

- [Google Gemini Omni](https://aistudio.google.com/docs/omni)
- [Google Lyria 3.5](https://ai.google.dev/gemini-api/docs/music-generation)
- [OpenRouter Video Generation](https://openrouter.ai/docs/guides/overview/multimodal/video-generation)
- [OpenRouter قائمة نماذج توليد الفيديو](https://openrouter.ai/docs/api/api-reference/video-generation/list-all-video-generation-models.md)
- [OpenRouter audio](https://openrouter.ai/docs/guides/overview/multimodal/audio)
- [إيقاف Sora لدى OpenAI](https://help.openai.com/en/articles/20001152-what-to-know-about-the-sora-discontinuation)
- [نماذج Anthropic](https://docs.anthropic.com/en/docs/about-claude/models/overview)
