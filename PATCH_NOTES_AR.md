# حزمة إصلاح AIRI — تراكمية (الدفعة 1 + الدفعة 2)

تحلّ محل `AIRI-patch-batch1.zip`: انسخ كل الملفات فوق المشروع بنفس المسارات.
**لم يُبنَ المشروع ولم تُشغَّل الاختبارات** (لا Gradle هنا). فُحصت البنية النحوية لكل ملف Kotlin فقط، فأي خطأ في الأنواع سيظهر عند أول بناء.

## الدفعة 1
- `ChatViewModel`: `abortBeforeModel` — كل خروج مبكر يحرّر حالة التوليد ويحفظ الإشعار بفحص الجلسة ويُغلق المهمة المستدامة.
- `AgentRequestPlanner` + `ChatViewModel`: أسئلة "ما أدواتك/موصلاتك" لا تُرفض عند غياب موصل.
- Gemini (`GeminiAdapter`, `GeminiSseParser`, `NativeToolCallWire`, `ToolCallHistoryCodec`): `thoughtSignature`، دمج الاستدعاءات المتوازية، قبول استدعاء بلا `args`، تجاهل نص التفكير، سقف إخراج 8192 كحدّ أدنى، عدم إرسال `responseSchema` مع الأدوات.
- `GenerativeUiIntent`: طلبات الكود لا تفعّل Gen UI؛ "gen ui" و"لوحة معلومات" تفعّله صراحةً.
- `ProviderFailureDiagnostics` + `ChatScreen`: بطاقة الخطأ تعرض سبب Google الحقيقي (منقّحاً).

## الدفعة 2
1. **عزل التوليد بين المحادثات** (`ChatViewModel.stopGenerationOwnedByOtherSession`): فتح محادثة أخرى أو إنشاء محادثة جديدة أثناء توليد جارٍ يوقف ذلك التوليد كما يفعل زر الإيقاف وينتظره (حتى 3 ثوانٍ). قرار منتج: التوليد لم يعد يستمر في الخلفية، لأن حالة التوليد عامة وكانت تقفل المحادثة الأخرى وتعرض نشاط المحادثة القديمة فيها. إن أردت الاستمرار في الخلفية فالبديل إعادة هيكلة الحالة لكل جلسة.
2. **التاريخ المرسل للنموذج** (`PriorConversationProjection`): الرسائل التي فشلت بلا رد تُوسَم بأنها لم تُجَب، والمرفقات السابقة تُذكر نصاً ("كان للرسالة مرفق: image… لم يُرسل مع هذا الطلب") بدل أن يقول النموذج إنك لم ترفق شيئاً. لا تُعاد بايتات المرفق.
3. **توليد الصور/الفيديو/الموسيقى/المستندات**: كاشف النية يتعرف الآن على فعل إنشاء + اسم الناتج (`IMAGE_GENERATE`, `VIDEO_GENERATE`, `MUSIC_GENERATE`, `DOCUMENT_GENERATE`)، ويربطها `AgentRequestPlanner` و`RuntimeToolCatalog` و`ActionCompletionGuard` بأدواتها الموجودة أصلاً. لا يُفعَّل مع الأسئلة ("هل يمكنك…") ولا مع التحليل ("حلل الصورة") ولا مع طلبات الكود. **العروض التقديمية لا أداة لها بعد.**
4. **حلقات المراقبة** (`ThermalProfiler`, `LeakInspectionRuntime`, `SessionIntegrityMonitor`, `SystemHealthCoordinator`): استثناء غير ممسوك فيها كان يصل لمعالج الاستثناءات على مستوى الخيط ويُسقط التطبيق (لا مجرد إيقاف الحلقة). صارت محصّنة.
5. **`GeminiProvider` (موصل Gemini الثاني)**: النموذج الافتراضي `gemini-1.5-flash` أوقفته Google (إشعار 24 سبتمبر 2025). صار `gemini-flash-latest` مع حدّ أدنى 4096 للإخراج.

## اختبارات مضافة
AgentRequestPlannerTest، AiriIdentityProfileTest، CapabilityIntentDetectorTest، GeminiThoughtSignatureTest، ProviderFailureDiagnosticsTest، PriorConversationProjectionTest.

## ما لم يُنفَّذ / مخاطر معروفة
- أدوات الفيديو والموسيقى تتطلب موافقة صريحة ومزوّداً يدعمها؛ لم أتتبع مزوّد الفيديو، فقد تعيد خطأً صادقاً إن لم يكن مهيّأ.
- لم أتتبع `ToolExposurePipeline` (فلتر الأذونات) بعد الكتالوج؛ قد تُحجب أدوات التوليد هناك لسبب صلاحيات.
- سجل تتبع الوكيل لم يُفحص.
- `AgentWorkspace.dataFlowEdges` بلا سقف (ملاحظة من التقرير المرفق؛ لم أتحقق منها).
