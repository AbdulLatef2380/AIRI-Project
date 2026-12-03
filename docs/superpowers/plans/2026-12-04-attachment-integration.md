# استكمال تكامل المرفقات — خطة التنفيذ

> **للتنفيذ:** تنفيذ المهام المتتابعة أدناه ببوابات اختبار محلية/CI؛ النطاق معتمد صراحة من صاحب المستودع في الطلب الحالي.

**الهدف:** إكمال معاينة الفيديو وتوصيل الإسقاط الموحد بالمخرجات الحقيقية، مع تثبيت سلامة الاستيراد والتخزين والنقل.

**المعمارية:** إبقاء `AttachmentPresentationItem` محايدًا، وإبقاء مملكية bytes في Artifact/agent/attachment store. استخراج thumbnail في coroutine IO وإرجاع bitmap صغير للواجهة؛ لا تشغيل تلقائي. معالجة البيانات باستخدام codecs/Room القائمين دون schema change ما لم يثبت الاحتياج.

**التقنيات:** Kotlin, Android Compose, Room, Coil الحالي، Android `MediaMetadataRetriever`؛ JUnit وinstrumentation الموجودة.

**المواصفات:** `docs/attachment-reengineering-spec.md` وخريطة القدرات `docs/attachment-reengineering-capability-map.md`.

## القيود العامة
- لا إضافة dependency أو تعديل Gradle/Workflows.
- الحفاظ على actions الحالية وملكية المصدر ومفاتيح الهوية المستقرة.
- عدم تحويل ConnectorOutput النصي/metadata إلى URI أو action لا يملكه.
- لا حفظ bytes/أسرار في Room JSON أو trace.

## نقاط المراجعة
- URI غير صالح أو صلاحية قراءة منتهية: fallback هادئ بلا crash.
- thumbnail كبيرة/فيديو طويل: decode خارج composition وبلا قراءة إطار على Main.
- رسالة مستوردة metadata-only: تُحفظ وتظهر، مع بيان أن JSON لا يحتوي bytes.
- فشل parsing لـpartsJson أو attachmentJson: الحفاظ على النص القديم ورفض metadata الفاسدة بأمان.
- أسماء/مسارات staged غير موثوقة: لا traversal أو حذف خارج مجلد attachments.

---

### الدفعة 1: توصيل وإثبات projection
**ملفات:** `AttachmentPresentationAdapters.kt`, `UnifiedAttachmentPresentation.kt`, `InlineExecutionTrace.kt`, مستدعي ChatScreen وملفات الاختبارات ذات الصلة.
- أضف اختبارات أولًا لعقد video adapter، وصل evidence إلى trace من مالك بيانات حي فعلي فقط، وغطّ actions الفعلية لـAgentFileCard/Artifact/GenUI الموجودة.
- افحص كل adapter: إذا كان لا يملك مصدرًا/إجراءً فعليًا فابقه metadata-only؛ لا توصل زرًا كاذبًا.
- عند مصدر أداة محفوظ فعليًا، استخدم `AgentFileCards.fromToolResult` ومسار `AgentFileExporter` الحالي بدل بطاقة مكررة.
- شغّل اختبارات JVM المعنية وراجع `git diff --check`.

### الدفعة 2: thumbnail الفيديو
**ملفات:** `UnifiedAttachmentPresentation.kt` واختبارات adapters أو androidTest مناسبة.
- أضف اختبار adapter يثبت VIDEO من URI/مسار، مع `play=false` ما دام لا يوجد مشغل داخلي.
- نفّذ استخراج poster مؤجلًا على IO عبر `MediaMetadataRetriever` وإطلاق المورد في `finally`; اعرضه في aspect-ratio box بواسطة Compose Bitmap، مع fallback عند URI منتهي الصلاحية.
- اربط زر التشغيل بمشغل Android `VideoView` و`MediaController`، مع start من أمر المستخدم فقط وإيقاف الموارد عند إغلاق الحوار؛ لا autoplay ولا dependency جديدة.
- شغّل فحوص المصدر واختبار Android إن أمكن.

### الدفعة 3: import/export وRoom/serialization/transport
**ملفات:** `ChatExporter.kt`, `ChatImporter.kt`, `ChatViewModel.kt`, وربما DAO/MemoryManager فقط عند إصلاح محدد تدعمه اختبارات.
- اختبر JSON exporter الحالي لعقد `attachmentJson`/`partsJson`، والمستورد للرسالة ذات أجزاء أو مرفقات دون نص.
- أصلح export JSON العادي؛ أبق binary bytes خارج JSON ودوّن أن export يحمل metadata لا الملفات.
- بعد الاستيراد، أعد hydrate للمرفقات/parts من الصف المحفوظ كي لا تظهر الرسالة كنص مجرد.
- افحص prune/delete ownership، migrations، codec، transport resolver، staging failure cleanup. لا تضف Room migration بلا ضرورة.
- شغّل اختبارات codec/transport/adapter الجديدة واختبارات migration/room على CI إذا تطلبت SDK.

### الدفعة 4: تحقق الإغلاق والنشر
- راجع الفروقات والاعتمادية بين الدفعات، شغّل `git diff --check` واختبارات Gradle المتاحة، ولا تستبعد فشلًا أو تحوّل تغييرات مولدة إلى commit.
- التزم بتغييرات موضوعية متتابعة، ادفع إلى `origin/main` بعد اجتياز الممكن، وتحقق من remote status ونتيجة workflow القائم.
