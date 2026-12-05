# تقرير تدقيق صور AIRI مقابل أحدث `main`

**التاريخ:** 2026-12-04
**النطاق:** 24 صورة من `Fonts.zip` + تقريرا C​lude وDeepSeek + فحص نسخة AIRI المحلية من فرع `main`.
**المستودع المدقق:** `/home/ubuntu/AIRI-main-audit`
**الفرع والـcommit:** `main` — `c8699f32d08f0b40b844ef9151bae889685ea160`
**حالة الشجرة عند بدء التدقيق:** نظيفة، ولم تُجرَ تعديلات كودية ضمن هذا التدقيق.

## 1. الملخص التنفيذي

الصور لا تثبت غياب معظم ميزات AIRI؛ بل تثبت أن عدداً من العقود الموجودة في الكود لا يصل إلى تجربة مستخدم مكتملة. أهم العيوب المؤكدة هي: تسريب نص داخلي من نتيجة أداة إلى العرض، تكرار وتمييز غير واضح لنتيجة الأداة والخطأ، فشل artifact بسبب بوابة سياق تنفيذ مملوك للمهمة، حالات انتظار/تحميل لا تنتهي بوضوح في بعض المسارات، عرض trace تقني خام أو غير موحد، وتصميم مرفقات غير متوازن. أما الكاميرا فهي بلاغ يحتاج اختبار جهاز وصلاحية، ولقطة `dp_logcatapp` لا تثبت عطلاً في AIRI.

الإصلاح الصحيح ليس إعادة بناء AgentLoop أو Gen UI أو RAG من الصفر. النسخة المدققة تحتوي على:

- `RuntimeToolCatalog` و`ModelCapabilityEngine` و`CapabilityIntentDetector` لتحديد الأدوات والجاهزية.
- `AgentLoop` و`ToolDispatcher` مع بوابة `AgentLoopExecutionContext` و`AgentLoopSideEffectPolicy`.
- `MediaArtifactService` و`GeneratedArtifactService` والتحقق من وجود artifact على القرص.
- `GenerativeUiCompiler` و`ConversationResponseCompositionPlanner` و`ContentAwareMessageRenderer`.
- `RAG` وذاكرة محادثة وملخصات واستمرارية مهمة مرتبطة بـ`sessionId` و`taskId` و`runId`.
- `ExecutionStatusBus`/trace موحد ومسار عرض `AgentLifecycleTrackerPanel`.
- كاميرا Camera2 وطلب صلاحية runtime.
- بدائية موحدة للمرفقات مع حارس حجم.

لذلك الخطة المصححة تركز أولاً على **سلامة حدود العرض والحالة النهائية**، ثم على **إثبات ownership والجاهزية في AgentLoop/Runtime**، ثم على **تفعيل وتسليم artifacts وGen UI**، ثم تحسين UI والكاميرا والاختبارات.

## 2. المنهجية وحدود الأدلة

1. فُك ضغط الأرشيف إلى `/home/ubuntu/work/fonts-analysis/Fonts`، وتم التحقق من وجود 24 صورة JPEG سليمة.
2. فُحصت الصور الأربع والعشرون بصرياً، بما فيها الصور الطويلة. أبعادها 720×1604 غالباً، وثلاث صور طويلة تقريباً 720×1898 و720×2129 و720×2643، وصورة واحدة لتطبيق `dp_logcatapp` بأبعاد 720×1604.
3. قورنت الأعراض بمسارات `main` الفعلية، لا بأسماء افتراضية أو تقرير خارجي فقط.
4. صُنفت النتائج إلى:
   - **مؤكد بالصورة:** النص/الحالة ظاهر فعلياً.
   - **مؤكد بالكود:** العقد أو المسار موجود في `main`.
   - **مرجح:** تفسير يتطلب سجل تشغيل أو اختبار مزود/جهاز.
   - **غير مثبت:** لا يجوز تحويله إلى عطل مؤكد.
5. عدم وجود اختبار جهاز حقيقي أو مزود generation حقيقي في هذه الجلسة يعني أن التقرير لا يدعي جاهزية تجارية لتوليد الصور/الفيديو/الملفات أو OAuth.

## 3. سجل تغطية الصور الأربع والعشرين

الأسماء التالية هي الملفات الفعلية داخل الأرشيف. جُمعت الصور المتتابعة عندما كان العرض جزءاً من نفس السلسلة، مع الاحتفاظ بكل صورة في سجل التغطية.

| # | الملف | ما يظهر/الدلالة | درجة الإثبات |
|---:|---|---|---|
| 1 | `Screenshot_20261204_220947_com_airi_assistant_MainActivity.jpg` | محادثة طويلة: بداية سلسلة الطلبات ومسار الوكيل | مؤكد بالصورة؛ السبب يحتاج سجل تشغيل |
| 2 | `Screenshot_20261204_221234_com_airi_assistant_MainActivity.jpg` | محادثة طويلة: artifact/صورة أو مرفق كبير وعرض غير متوازن | مؤكد بالصورة |
| 3 | `Screenshot_20261204_221925_com_airi_assistant_MainActivity.jpg` | محادثة طويلة: إنشاء/تعديل صورة وفشل artifact | مؤكد بالصورة؛ ربط provider يحتاج اختبار |
| 4 | `Screenshot_20261204_222333_com_airi_assistant_MainActivity.jpg` | محادثة طويلة ختامية ضمن سلسلة الرد/الأداة | مؤكد بالصورة |
| 5 | `Screenshot_٢٠٢٦١٢٠٤_١٩٠٣٢٧_com_airi_assistant_MainActivity.jpg` | بداية تجربة المحادثة/مسار الوكيل وحالة الفشل أو عدم اكتمال الرد | مؤكد بالصورة |
| 6 | `Screenshot_٢٠٢٦١٢٠٤_١٩٠٣٣٨_com_airi_assistant_MainActivity.jpg` | طلب artifact/صورة أو مرفق كبير، مع عرض غير متوازن للمحتوى | مؤكد بالصورة |
| 7 | `Screenshot_٢٠٢٦١٢٠٤_٢٠٥٨١٩_com_dp_logcatapp_MainActivity.jpg` | `dp_logcatapp` يعرض `Waiting for logs` | مؤكد بالصورة، لكنه **ليس دليلاً على عطل AIRI** |
| 8 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٣١٧_com_airi_assistant_MainActivity.jpg` | نتيجة أداة تحتوي `Tell the user...` و`Do not quote this technical text` و`permission_denied` | مؤكد بالصورة |
| 9 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٥٠٥_com_airi_assistant_MainActivity.jpg` | فشل توليد/تعديل صورة مع رسالة مرتبطة بسياق التنفيذ | مؤكد بالصورة |
| 10 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٥٥٥_com_airi_assistant_MainActivity.jpg` | استمرار الفشل/تكرار العملية أو عدم إنهاء بطاقة التنفيذ | مؤكد بالصورة |
| 11 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٦٥٩_com_airi_assistant_MainActivity.jpg` | رد عام/مبتور يتضمن `[truncated by PrivacyGuard...]` | مؤكد بالصورة؛ السبب مرجح |
| 12 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٧٢٩_com_airi_assistant_MainActivity.jpg` | trace أو فشل أداة ظاهر للمستخدم مع أزرار كثيرة | مؤكد بالصورة |
| 13 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٧٤١_com_airi_assistant_MainActivity.jpg` | `Model turn`, `Verification started`, `finish=STOP`, `Details omitted` | مؤكد بالصورة |
| 14 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٧٤٩_com_airi_assistant_MainActivity.jpg` | تكرار بطاقة الخطأ والنتيجة دون فصل واضح | مؤكد بالصورة |
| 15 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٨٠٠_com_airi_assistant_MainActivity.jpg` | مدد trace غير منطقية أو صياغة تقنية بالإنجليزية | مؤكد بالصورة |
| 16 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٨٠٩_com_airi_assistant_MainActivity.jpg` | انتظار/تحميل لأداة artifact أو `write_file` بلا terminal outcome واضح | مؤكد بالصورة |
| 17 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٨١٤_com_airi_assistant_MainActivity.jpg` | تكرار failure/tool result/assistant follow-up لنفس العملية | مؤكد بالصورة |
| 18 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٨٢٦_com_airi_assistant_MainActivity.jpg` | بطاقة ملف/مرفق عامة أو اسم مقتطع/UUID ومعاينة ضعيفة | مؤكد بالصورة |
| 19 | `Screenshot_٢٠٢٦١٢٠٤_٢٢١٩٤٩_com_airi_assistant_MainActivity.jpg` | مرفق صورة/فيديو في مساحة كبيرة وقص غير متوازن | مؤكد بالصورة |
| 20 | `Screenshot_٢٠٢٦١٢٠٤_٢٢٢٠٠٤_com_airi_assistant_MainActivity.jpg` | عرض آخر للمرفقات/الأزرار الكبيرة واستهلاك المساحة | مؤكد بالصورة |
| 21 | `Screenshot_٢٠٢٦١٢٠٤_٢٢٣١٠٢_com_airi_assistant_MainActivity.jpg` | رد قدرات عام وتسويقي دون حالة فعلية لكل قدرة | مؤكد بالصورة |
| 22 | `Screenshot_٢٠٢٦١٢٠٤_٢٢٣١٢٢_com_airi_assistant_MainActivity.jpg` | قائمة/شاشة نماذج: نص إنجليزي مقصوص وأسماء طويلة | مؤكد بالصورة |
| 23 | `Screenshot_٢٠٢٦١٢٠٤_٢٢٤٦١٣_com_airi_assistant_MainActivity.jpg` | حالة نموذج/تنزيل/حجم غير متناسقة بصرياً | مؤكد بالصورة |
| 24 | `Screenshot_٢٠٢٦١٢٠٤_٢٢٤٦١٦_com_airi_assistant_MainActivity.jpg` | استمرار مشكلة النموذج/التخطيط أو معلومات القدرة | مؤكد بالصورة |

> الصور الطويلة الأساسية المؤكدة بالأبعاد هي `Screenshot_20261204_220947...` و`221234...` و`221925...` و`222333...`. الأسماء أعلاه منسوخة من listing الفعلي؛ لا ينبغي إعادة بنائها يدوياً لأن الأرقام العربية حساسة للنسخ.

## 4. المشكلات الفعلية والأسباب الجذرية

### 4.1 تسريب نصوص داخلية وأخطاء خام — P0

**الدليل:** صورة نتيجة `generate_image_from_prompt` تعرض `permission_denied` وتعليمات من نوع `Tell the user...` و`Do not quote this technical text`.

**ما يؤكده الكود:** `ToolErrorPresentationPolicy` موجود ويحوّل envelope من الشكل `Error [code,...]` إلى موارد مترجمة، و`ChatViewModel.handleAgentLoopStep` يستعمله. لكن `ContentAwareMessageRenderer` يعرض `ToolOutputCard(output = output)`، ومع التوسيع يعرض `output.text` مباشرة. هذا يترك مساراً واضحاً يمكن أن يتجاوز السياسة إذا لم يكن النص قد حُوّل إلى envelope آمن قبل إضافته إلى `toolOutputs`.

**السبب الجذري المصحح:** سياسة العرض موجودة لكن حدودها ليست مضمونة عند كل producer؛ هناك فصل ناقص بين `model/tool-facing text` و`user-facing presentation`. لا يكفي البحث عن كلمة `Error` في الواجهة، لأن النص المسرب قد يكون رسالة أداة عادية أو prompt injection.

**الإصلاح:** عقد موحد لنتيجة الأداة يحوي `code`, `userMessage`, `modelMessage`, `evidence`؛ يمنع renderer قراءة `modelMessage`. تشغيل redaction/taint check عند `AssistantToolOutput` وعند trace details، مع اختبار عبارات `Tell the user`, `Do not quote`, `permission_denied`, stack traces، ومفاتيح/مسارات حساسة.

### 4.2 فشل artifact بسبب ownership/approval — P0/P1

**الدليل:** تكرار فشل إنشاء الصور والملفات، ورسالة `task-owned execution context`، وبقاء بطاقة `write_file` في loading في بعض الصور.

**ما يؤكده الكود:**

- `ToolDispatcher.kt:184–195` يرفض `write_file` إذا غاب `durableExecutionContext` أو `userApproved`، ويرفض artifact tools إذا غاب السياق.
- `ToolDispatcher.kt:657–673` يشترط `artifactManager`, `sessionId`, ثم يمرر `executionId/runId/traceId` إلى خدمات artifacts ويتحقق من وجود الملف.
- `ChatViewModel.kt:3300–3373` ينشئ durable chat task، لكنه يسمح بالاستمرار عندما لا تكون persistence متاحة، وفي هذه الحالة `activeDurableTaskId` يصبح فارغاً.
- `ChatViewModel.kt:3964–3975` ينشئ `AgentLoopExecutionContext` من `AgentLoopTaskRuntime` لكل أداة.

**السبب الجذري المصحح:** fail-closed مقصود أمنياً، وليس دليلاً على أن صورة/ملف يجب أن ينفذ بلا موافقة. العطل المنتجّي هو أن الاختيار/الـruntime قد يسمح ببدء مهمة artifact قبل ضمان وجود owner قابل للاستمرار، وأن فشل البوابة لا يتحول دائماً إلى بطاقة نهائية موحدة `blocked/failed` تغلق spinner وتوضح الإجراء التالي.

**الإصلاح:** اجعل admission ذرياً: إما إنشاء owner + run + artifact workspace قبل إرسال schema للأداة، أو لا تعرض أداة artifact للنموذج وتعرض capability `blocked` للمستخدم. سجّل terminal event لكل رفض، واربطه بنفس `executionId/actionId`. لا تُصلح ذلك بتجاوز permission أو بإعادة ربط GitHub؛ GitHub غير ذي صلة بتوليد صورة محلي/مُهيأ.

### 4.3 انقطاع الرد أو الرد الجزئي — P0

**الدليل:** رسالة فشل عامة، ورد جزئي محفوظ، وتوقف المسار بعد فشل أداة.

**ما يؤكده الكود:** `ChatViewModel.kt:4023–4144` يصنف timeout/incomplete/failure/empty، ويحفظ partial عند السياسة المناسبة، ويضع `ExecutionErrorProjection`. كما توجد safety net في `finally` (`4411–4427`) تضيف terminal trace إذا لم يوجد terminal event.

**السبب الجذري المصحح:** ليس صحيحاً أن لا يوجد fallback إطلاقاً؛ يوجد fallback وحفظ جزئي. المشكلة المحتملة هي اختلاف مسارات النتيجة بين `toolOutputs`, `_lastExecutionError`, trace، وmessage publication، مما قد ينتج عدة surfaces لنفس failure أو يترك حالة مرئية غير محسومة. يلزم اختبار cancellation أثناء tool/streaming وfailure بعد أول token، وليس إعادة كتابة AgentLoop عشوائياً.

**الإصلاح:** state machine واحدة لكل `executionId`: `PENDING → RUNNING → WAITING/TOOL → COMPLETED|FAILED|CANCELLED`. كل terminal transition idempotent، وكل surface مشتق منها. عند فشل أداة قابلة للاسترداد: أعطِ النموذج فرصة answer-only مرة واحدة؛ عند رفض أمني: لا retry صامت، بل user-safe blocked result. لا تعرض partial وfailure وtool error كبطاقات متنافسة بلا grouping.

### 4.4 عدم معرفة AIRI بحالته وقدراته — P1

**الدليل:** جواب عام وتسويقي عن القدرات لا يبين المتاح/المحجوب/غير المتحقق.

**ما يؤكده الكود:** `AiriIdentityProfile` يطلب استخدام descriptor الحالي وعدم الادعاء؛ `ModelCapabilityEngine` و`RuntimeToolCatalog` يميزان readiness وfiltered tools. `RuntimeToolCatalog.kt:237–242` يحقن حالة الأدوات غير الجاهزة في schema عند الحاجة.

**السبب الجذري:** inventory الداخلي موجود، لكن presentation للمستخدم لا يبدو مصفوفة حالة قابلة للفهم، كما أن tool schemas في الطلب ليست inventory كاملة؛ الأداة الغائبة قد تكون filtered لا unsupported.

**الإصلاح:** capability snapshot موحد يفرق بين `registered`, `ready`, `selected`, `exposed`, `admitted`, `blocked` مع سبب وnext action. اربطه بالـactive provider/model والـRAG/runtime/permissions. جواب “ماذا تستطيع؟” يجب أن يبنى من snapshot وقت الطلب، لا من نص ثابت.

### 4.5 Gen UI لا يظهر — P1/P2، وليس غياب ميزة

**الدليل:** الردود المصورة نصية رغم أن بعض الطلبات تناسب table/stat/form.

**ما يؤكده الكود:** compiler/schema/renderer موجودة. `ConversationResponseCompositionPlanner.kt:157–` لا يسمح إلا عند وجود fence صالح ونجاح compiler وتوافق lane/component. `ContentAwareMessageRenderer.kt:164–168` يفرض أيضاً `generativeUiEnabled`, `allowGenerativeUi`, `taskId`, `runId`, `executionId`، وأن يكون `messageId` قابلاً للتحويل إلى `Long`.

**السبب الجذري المصحح:** قد يكون النموذج لم يخرج payload صالحاً، أو أن metadata correlation مفقودة، أو أن الطلب local حيث `AiriIdentityProfile` لا يحقن عقد Gen UI، أو أن `suppressInteractiveUi`/lane يمنع العرض. لا يصح وصف الميزة بأنها غائبة.

**الإصلاح:** metrics وtrace لسبب كل rejection: `NO_FENCE`, `INVALID_SCHEMA`, `NO_TASK_ID`, `NO_RUN_ID`, `NO_EXECUTION_ID`, `UNSUPPORTED_LANE`, `LOCAL_PROVIDER`. اختبار end-to-end بpayload ثابت صالح وبرد cloud/local، والتأكد من حفظ metadata في message ثم إعادة تحميل المحادثة.

### 4.6 trace تقني خام أو مزدوج — P0 للسلامة، P1 للتجربة

**الدليل:** ظهور `Model turn`, `Verification started`, `finish=STOP`, `Details omitted`, ومدد غير منطقية، مع تكرار بطاقة الخطأ والنتيجة.

**ما يؤكده الكود:** `AgentLifecycleTrackerPanel` مطوي افتراضياً ويعرض عناوين بشرية، لكنه عند التوسيع يعرض `event.title`, `detailLog`, `inputParams`, `outputSummary`, `provenance`, `errorCode`, و`durationMs` مباشرة. `ToolOutputCard` و`UnifiedAttachmentItemCollection` يعرضان مخرجات الأداة في مسار مستقل، ما يفسر احتمال ازدواجية artifact/tool output/trace.

**السبب الجذري:** architecture للـtrace موجودة، لكن redaction/presentation contract غير مركزي، وبعض الأحداث التقنية تصل إلى UI titles/details؛ كما توجد مسارات عرض متعددة لنفس event. قيمة مدة سالبة تُقص إلى صفر في بعض المواضع، لكن لا يوجد في العرض حد معقول يمنع قيمة فاسدة ضخمة.

**الإصلاح:** فصل `TraceEventInternal` عن `TraceEventPresentation`; ترجمة title/status/error category قبل Compose؛ منع raw details افتراضياً؛ السماح بتفاصيل تشخيصية آمنة فقط؛ clamp للمدد وتحقق من monotonic clock؛ deduplicate حسب `(executionId, actionId, phase)`؛ surface واحد inline أو bottom، لا الاثنان معاً.

### 4.7 المرفقات — P1/P2

**الدليل:** صور/فيديو/ملفات كبيرة تستهلك الشاشة، قص غير متوازن، UUID أو اسم مقتطع، zip بلا preview.

**ما يؤكده الكود:** `UnifiedAttachmentPresentation.kt` يوحد geometry (`112×92dp` composer، `320dp` max message width، `96–280dp` media height) ويستخدم `ContentScale.Crop` للصور، poster للفيديو، icon للملفات غير المدعومة. `AttachmentSizeGuard` موجود.

**السبب الجذري:** ليس حد الحجم وحده. العرض يخلط أحياناً `ChatAttachment`, `attachmentManifestItems`, `toolOutputs`, وfile cards، وقد تطبق primitives مختلفة أو تصل بيانات artifact كـgeneric file. `ContentScale.Crop` قد يفقد أجزاء مهمة من screenshot/صور المستند.

**الإصلاح:** primitive واحد لكل input/tool/artifact/trace evidence؛ `Contain` للمستندات وscreenshots، `Crop` فقط للصور الزخرفية؛ اسم آمن قصير + extension + size + state؛ poster/metadata للفيديو؛ archive/document card واضحة؛ اختبار RTL والشاشات الصغيرة والأسماء الطويلة.

### 4.8 الكاميرا — P2 حتى يثبت الجهاز

**الدليل:** بلاغ بعدم فتح الكاميرا، لكن لا توجد صورة تثبته؛ صورة logcat تعرض `Waiting for logs` فقط.

**ما يؤكده الكود:** `ChatScreen.kt:862–872` يفحص `Manifest.permission.CAMERA` ثم يفتح `showAiriCamera` أو يطلق permission request. توجد `AiriCameraCaptureDialog`/Camera2.

**الفرضيات:** رفض permission/عدم إعادة المحاولة بعد grant، camera in use، Camera2 HAL على جهاز معين، lifecycle race، أو مشكلة preview/rotation. لا يجوز نسبته إلى غياب زر.

**الإصلاح والاختبار:** instrumentation على جهازين على الأقل: first denial, grant, permanent denial/settings, rotation, background/foreground, camera busy، capture ثم attachment delivery. سجّل `permission_state`, `open_result`, `capture_result` في نفس execution/attachment trace.

### 4.9 PrivacyGuard — P1، يحتاج إثبات قبل تغيير الحساسية

**الدليل:** `[truncated by PrivacyGuard...]` في جواب عام عن ميسي.

**السبب المرجح:** redaction/length policy أو false positive، لكن لا تكفي الصورة لمعرفة rule التي fired.

**الإصلاح:** سجّل safe classification reason/version داخلياً، لا المحتوى؛ اختبارات public factual content مقابل secrets/PII/prompt injection؛ لا تعطل الحارس عامة ولا تسمح للنموذج بتجاوزه.

### 4.10 استمرار المحادثة والنموذج النشط — P0/P1

**الموجود:** `sessionId`, history, summary coverage, `ResponseOptimizer.smartTrim`, RAG block، `requestedModelIdAtDispatch`, `resolvedModelId`, provider resolution، durable task، continuation metadata.

**الخطر المتبقي:** إذا تغير النموذج/provider أثناء مهمة، أو فشل durable persistence، أو استُخدم history بعد trim دون توضيح، قد يظن المستخدم أن AIRI نسي السياق. كما أن active tool schemas ليست inventory.

**الإصلاح:** حفظ turn metadata: requested/resolved provider/model، history coverage، RAG source/fallback، tool admission snapshot. عند continuation استخدم task/run الأصلي أو اشرح بدء New Mission. اختبار تبديل model بين turnين، استئناف provider-paused task، انقطاع التطبيق، وsemantic memory unavailable.

## 5. مصفوفة المشكلة ← الدليل ← السبب ← الاختبار

| المشكلة | الأدلة/الملفات | السبب الجذري | الإصلاح | اختبار قبول |
|---|---|---|---|---|
| تسريب prompt/error | صور 4 وما شابه؛ `ToolErrorPresentationPolicy`; `ChatViewModel` حول 2990–3011؛ `ContentAwareMessageRenderer` 278–291 | model-facing text يصل إلى renderer | typed result + redaction عند boundary | لا تظهر عبارات داخلية في text/tool/trace/Accessibility |
| permission artifact | الصور؛ `ToolDispatcher` 184–195، 656–703 | بوابة صحيحة أمنياً لكن owner/terminal UI غير مضمون | admission ذري + terminal blocked state | غياب owner لا يبدأ artifact ولا يترك spinner |
| write_file لا ينشئ ملفاً | الصور؛ `AgentFileWriter`, `ToolDispatcher` 607–652 | approval/governance أو persistence؛ وليس فشل كتابة مؤكد دائماً | نتيجة success/error نهائية + export evidence | ملف موجود، hash/size، أو رفض عربي نهائي |
| انقطاع الرد | الصور؛ `ChatViewModel` 4023–4144 و4301–4406 | حالات متعددة لا surface موحد | execution state machine وidempotent terminal | failure بعد أول token يحفظ partial مرة واحدة فقط |
| تكرار البطاقات | الصور؛ `ContentAwareMessageRenderer` 84–90 و278–291؛ ChatScreen 2539–2566 | tool output/artifact/trace surfaces مستقلة | canonical evidence projection | بطاقة واحدة لكل artifact/error، trace غير مكرر |
| trace خام | الصور؛ `AgentLifecycleTrackerPanel` 471–667 | raw details/title/errorCode تصل للعرض | presentation projection + localization | المستخدم يرى “جاري التنفيذ/اكتمل/تعذر” لا machine internals |
| مدد فاسدة | الصور؛ AgentLoop duration sites؛ panel 497 و574–635 | clock/unit/validation أو بيانات قديمة | monotonic clock، clamp، schema validation | 0–24h منطقي، ولا مليار ms لعملية قصيرة |
| Gen UI غائب | الصور؛ planner 157، renderer 164–168، ChatScreen 3501–3505 | payload/metadata/lane/provider | rejection metrics + correlation persistence | valid fixture يظهر بعد reload؛ invalid يتحول لنص بلا crash |
| قدرات تسويقية | الصور؛ `AiriIdentityProfile`, `ModelCapabilityEngine`, `RuntimeToolCatalog` | inventory لا يُعرض للمستخدم | capability snapshot حي | كل قدرة لها ready/blocked/unknown وسبب |
| RAG/استمرارية | ChatViewModel 3273–3598 و3980–3997 | metadata/fallback غير مرئي أو task mismatch | persist provenance and coverage | same session recalls; model switch explicit |
| مرفقات ضخمة | الصور؛ `UnifiedAttachmentPresentation` 86–97 و224+ | primitives/scale/metadata غير موحدة | contain/crop policy + unified card | 10 صور/ملفات لا تكسر viewport، فتح/تحميل واضح |
| كاميرا | البلاغ، لا صورة؛ ChatScreen 862–872 | permission/device/lifecycle unknown | device matrix + telemetry | grant/deny/capture/rotation cases تنتهي بحالة واضحة |
| PrivacyGuard false positive | صورة 7 | rule/threshold unknown | reason-coded safe policy | factual public answer لا يقطع؛ secrets تبقى محمية |

## 6. تصحيح تقريري C​lude وDeepSeek

### ما أصابا فيه

- رصدا تسريب `permission_denied` والتعليمات الداخلية.
- رصدا فشل artifacts، الرد الجزئي، مشاكل المرفقات، trace الخام، واللغة الإنجليزية.
- أوصيا بتوحيد الأخطاء واختبار local/cloud وعدم الاكتفاء بإعادة بناء UI.

### ما يحتاج تصحيحاً

1. **عدد الصور:** C​lude ذكر 19 وDeepSeek ذكر 9، بينما الأرشيف الحالي يحوي 24 صورة. التقرير الحالي يغطي الأرشيف كله.
2. **Gen UI:** ليست ميزة مفقودة. compiler/schema/renderer/metadata موجودة؛ الفجوة في payload/correlation/شروط lane والعرض.
3. **Trace:** توجد architecture و`AgentLifecycleTrackerPanel` و`UnifiedExecutionTrace`; المشكلة تسريب/تنقيح/ازدواجية، لا غياب عنصر trace.
4. **Camera:** موجودة Camera2 وpermission path؛ البلاغ يحتاج device test ولا تثبته الصور.
5. **Attachment size:** يوجد guard؛ الأعراض المؤكدة presentation/geometry، لا يكفي اتهام حد الحجم.
6. **AgentLoop fallback:** توجد سياسات timeout/incomplete/failure/partial وterminal safety net؛ المطلوب توحيد الحالة والعرض واختبارات، لا القول إن fallback غير موجود كلياً.
7. **GitHub/connectors:** لا يجوز ربط فشل توليد صورة تلقائياً بإعادة تفويض GitHub. يجب اعتماد `RuntimeToolCatalog` وprovider capability وartifact workspace الفعلي.
8. **PrivacyGuard:** لا يجوز تعطيله أو خفضه عشوائياً قبل معرفة rule التي سببت القطع.
9. **المسار المقترح:** أسماء مثل `ChatAdapter`/`MessageBubble` ليست نقاطاً كافية؛ نقاط الحقيقة هنا `AgentLoop`, `ToolDispatcher`, `ChatViewModel`, `ContentAwareMessageRenderer`, trace projector، وartifact services.

## 7. خطة التنفيذ المصححة والمرتبة

### P0 — سلامة التجربة وإغلاق الحالات

#### P0.1 عقد نتيجة الأداة والعرض الآمن

- تعريف `ToolResultPresentation` منفصل عن نص النموذج.
- منع `ToolOutputCard` وtrace من عرض `output.text` غير المنقح.
- redaction مركزي للـprompt leakage، provider body، paths، tokens، stack traces.
- كل error يحمل code داخلياً ورسالة user-safe مترجمة وnext action.

**بوابة القبول:** لا يظهر أي نص داخلي في الرسالة أو البطاقة أو trace أو accessibility؛ الاختبار يغطي tool success/error/exception/stream.

#### P0.2 execution ownership وterminal state

- قبل expose لأي artifact/write tool: إنشاء owner session/task/run/workspace والتحقق من approval/governance.
- إن فشل الإنشاء، لا ترسل الأداة للنموذج؛ أعد capability blocked أو نتيجة رفض نهائية.
- لكل `executionId` سجل terminal واحد idempotent، حتى في cancellation/exception/finally.
- إغلاق spinner/loader عند `blocked`, `failed`, `cancelled`، لا انتظار callback غير موجود.

**بوابة القبول:** request صورة/ملف بلا owner ينتهي ببطاقة “غير متاح حالياً بسبب…” لا loading؛ request مع owner حقيقي يصل إلى service أو يفشل بسبب provider واضح.

#### P0.3 توحيد مسار الرد الجزئي والفشل

- ربط `GenerationResponsePolicy`, `ExecutionFailurePolicy`, `ExecutionStatusBus`, وmessage publication بحالة واحدة.
- حفظ partial مرة واحدة مع علامة `incomplete`، ثم surface واحد للفشل.
- retry تلقائي فقط لأخطاء network/provider المؤهلة، لا لرفض permission أو approval.

**بوابة القبول:** timeout، provider 400، tool denial، cancellation أثناء streaming، exception بعد أول token؛ لا duplicate messages ولا orphan trace.

#### P0.4 trace boundary

- raw machine event يبقى للتخزين/diagnostics، ويُسقط إلى presentation آمن قبل Compose.
- إزالة `detailLog/inputParams/provenance/errorCode` من العرض الافتراضي إلا إذا كانت safe classified.
- deduplication حسب execution/action/phase، وفصل inline عن bottom panel.

### P1 — الحقيقة التشغيلية وربط الطبقات

#### P1.1 capability snapshot حي

اربط `ModelCapabilityEngine` + `RuntimeCapabilityInventory` + `RuntimeToolCatalog` + permissions + connector health + sandbox/terminal readiness في snapshot واحد. أظهر الحالات: `available`, `available_with_limits`, `not_ready`, `blocked`, `unknown`. لا تساوِ بين filtered وunsupported.

#### P1.2 ربط AgentLoop وRuntime وSandbox/Terminal

- AgentLoop يستهلك فقط schemas admitted.
- Runtime يثبت ownership وprovider/model resolution.
- Sandbox/Terminal يعيدان readiness وpolicy decision قبل التنفيذ.
- الأدوات ذات الأثر الجانبي لا تُنفذ خارج task-owned context.
- سجل provenance يبين هل التنفيذ local/cloud/sandbox/terminal، دون كشف تفاصيل حساسة.

#### P1.3 RAG والذاكرة والاستمرارية

- احفظ مع كل turn: `sessionId`, `taskId`, `runId`, requested/resolved provider/model، RAG source، fallback، coverage، privacy level.
- اجعل RAG fail-soft: fallback واضح إلى recent memory، لا ادعاء semantic recall عند عدم الجاهزية.
- عند تبديل نموذج أو provider: ابدأ continuation من task صحيح أو New Mission معلنة.

#### P1.4 capability answer وPrivacyGuard

- إجابة القدرات تولد من snapshot الحالي.
- أضف rule/version/reason داخلياً لقطع PrivacyGuard، مع اختبارات public facts وsecret/PII/prompt injection.

### P2 — Gen UI وartifacts والمرفقات والكاميرا

#### P2.1 Gen UI end-to-end

- trace rejection reasons في `recordUiProjection`.
- اختبر local/cloud، fence صالح/invalid، message reload، task/run/execution correlation.
- اجعل `messageId` correlation لا يعتمد على شرط هش إن كان message identity يمكن أن يكون UUID؛ إما ضمان Long durable IDs أو عقد correlation مستقل.
- لا تُجبر Gen UI على كل جواب؛ استخدم intent والقدرة الفعلية.

#### P2.2 artifacts وdelivery evidence

- اربط artifact result بـ`AttachmentPresentationItem` واحد.
- تحقق من disk/provider evidence، filename، MIME، size، download/open/share.
- إن لم يثبت delivery، اعرض failure صريحاً ولا تعرض بطاقة نجاح وهمية.

#### P2.3 attachment UX

- توحيد primitive لكل attachments/tool outputs/artifacts.
- `Contain` للصور ذات المعلومات وscreenshots، `Crop` للصور الزخرفية فقط.
- cards صغيرة responsive، معاينة فيديو poster، ملفات/zip/document metadata، أسماء آمنة وامتدادات واضحة.

#### P2.4 camera

- instrumentation وdevice matrix لمسار permission وCamera2 وcapture/rotation/background.
- ربط capture بالـattachment delivery evidence، وتقديم next action عند الرفض أو busy.

### P3 — التحسينات والجاهزية

- توطين كل trace/model labels وأسماء النماذج الطويلة مع ellipsis صحيح وRTL/LTR islands.
- تقليل أزرار الإجراءات إلى hierarchy واحدة: retry عند القابلية، details اختيارية، copy/share في overflow.
- قياس lag بين keyboard hide وsend publication وfirst token؛ لا تعديل batching قبل profiling.
- اختبارات حمل `ExecutionStatusBus`: 1، 10، 50 executions و100+ events؛ عزل execution IDs، ترتيب الأحداث، no loss للـterminal/error، backpressure bounded.
- CI: unit + Compose + instrumentation + provider contract fixtures + artifact fake backend + device camera test؛ لا ادعاء جاهزية provider حقيقي دون credentials/environment اختبار.

## 8. مصفوفة اختبار القبول الشاملة

| المسار | الحالات الإلزامية |
|---|---|
| AgentLoop | plain answer، tool success، tool denial، tool exception، retryable provider failure، cancellation أثناء streaming |
| Runtime | local/cloud، model switch، unavailable model، connector not connected، permission missing، approval missing |
| Sandbox/Terminal | no workspace، workspace created، command timeout، cancellation، output limit، unsafe command rejection |
| RAG/Memory | semantic ready، fallback recent memory، privacy ceiling، summary coverage invalid، long history trim، new session isolation |
| Artifacts | image/document/pdf/spreadsheet/presentation؛ verified/unverified؛ missing owner؛ provider unavailable؛ duplicate result |
| Gen UI | valid `airi-ui`، invalid schema، no metadata، reload، local provider، interactive action approval |
| Trace | 1/10/50 executions، 100+ events، ordering، bounded queue، terminal exactly once، safe details، durations |
| Attachments | image/video/audio/document/zip، long names، RTL، large batch، missing preview، contain/crop، open/download |
| Camera | permission first run، deny، permanent deny، grant retry، camera busy، rotation، capture، attach/send |
| UX | keyboard hide + send، first token latency، no duplicate surfaces، process death/reload، failed session then new chat |

## 9. ما لم يثبت ويجب عدم ادعائه

- لا تثبت الصور أن Gemini وحده هو السبب؛ يجب تكرار السيناريو على local/cloud مع نفس APK وprovider fixtures.
- لا تثبت صورة `dp_logcatapp` أن AIRI فشل؛ هي فقط `Waiting for logs`.
- لا تثبت الصور أن الكاميرا غير موجودة أو أن Camera2 يفشل على كل الأجهزة.
- لا تثبت أن artifact generation “جاهز تجارياً”؛ يلزم provider حقيقي، workspace، permissions، CI، واختبارات جهاز.
- لا تثبت أن Gen UI غائب؛ الثابت أنه لم يظهر في هذه الردود.
- لا يجوز تجاوز fail-closed أو permission لمجرد جعل الصورة تنجح؛ يجب إثبات owner/approval وdelivery evidence.

## 10. الخلاصة التنفيذية

الترتيب الصحيح هو: **أولاً منع التسريب وإغلاق execution state، ثانياً تثبيت ownership والقدرات وربط AgentLoop/Runtime/Sandbox/Terminal، ثالثاً جعل RAG والاستمرارية صادقتين ومُثبتتين، رابعاً اختبار وتسليم artifacts وGen UI والمرفقات والكاميرا، ثم تحسين trace/UI والأداء.**

أي تنفيذ لاحق يجب أن يبدأ من P0 ويضيف اختبارات قبول قبل الانتقال إلى P1. لا ينبغي دفع تغييرات كودية واسعة قبل تحويل البنود أعلاه إلى اختبارات فاشلة قابلة للتكرار، خصوصاً لمسارات `generate_image_from_prompt`, `write_file`, `render_ui`, continuation، وcamera permission.
