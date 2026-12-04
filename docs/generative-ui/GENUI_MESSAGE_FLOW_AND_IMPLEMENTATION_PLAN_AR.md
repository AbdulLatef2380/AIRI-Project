# تدفق GenUI ورسالة المساعد وخطة استكمال التكامل

**الحالة:** وثيقة هندسية مبنية على قراءة ساكنة لفرع `main` عند `8dac3e6425e7322b37a604c56e300d7417afb388` (4 ديسمبر 2026). لا تعني هذه الوثيقة أن الأعمال أدناه نُفذت. يجب تحديث حالة كل بند بعد تنفيذه وتشغيل اختباره.

**حالة التنفيذ في جلسة 4 ديسمبر 2026:** أُنجزت خريطة P0.1. بدأ P0.2 محلياً: تُنشأ `GenUiMessagePart` فقط عند قبول schema وتوفر task/run/trace IDs، ويُربط `sourceMessageId` بمعرّف Room عبر تحديث داخل معاملة الإدراج. renderer يتحقق من تطابق message/task/run/schema عند وجود marker، ويرفض marker المكرر أو غير المطابق إلى fallback النص، مع إبقاء مسار parse القديم للصفوف التي لا تحتوي marker. أضيفت اختبارات سياسة projection واختبار DAO. اختبارات Gradle لم تصل إلى compilation لأن Android SDK غير متاح في البيئة (`ANDROID_HOME` و`ANDROID_SDK_ROOT` غير معرّفين)؛ لذلك P0.2 **غير مكتملة التحقق** حتى تشغيل الاختبارات والتأكد على Android من الحفظ الذري والاستعادة والعرض.

**تقدم قسم GenUI اللاحق (تغييرات محلية غير متحقق من بنائها):** أضيف `GenerativeUiComponentCatalog` ثابت لمكونات schema الحالية مع lane، وسياسة التفاعل والحالة، وقدرات التخطيط والـfallback؛ صار parser ومخطط structured output وعقد prompt وrenderer يرجعون إلى الكتالوج نفسه. توسع إدخال `ConversationResponseCompositionPlanner` ليشمل `StructuredTaskUnderstanding` المستخرج من الطلب الحالي، ويختار lane الشفرة من فهم المهمة typed، كما يمنع عرض مكوّن غير مسجل أو غير ملائم للـlane مع إبقاء النص fallback. أضيفت اختبارات catalog/توافق الـlane والفهم typed. أُعيدت محاولة Gradle لهذه المجموعة، لكنها توقفت في تهيئة `:app` قبل compilation لغياب Android SDK؛ هذه إضافات كودية **غير مثبتة بالاختبارات بعد** وليست إعلاناً عن اكتمال P0.2/P0.3/P1.1.

## 1. الهدف والحدود

تشرح هذه الوثيقة مسار الرسالة وGenUI كما هو موجود، ثم تحدد أعمال الاستكمال اللازمة كي ينتقل AIRI من كتلة واجهة مضمنة في نص الرد إلى تجربة عرض موثوقة ومركبة من مكونات Android معروفة. المطلوب **استكمال وربط الموجود**، لا استبداله بنظام ثانٍ.

تبقى ملكية التنفيذ والأدوات والموافقات والآثار الدائمة والمرفقات في الأنظمة الحالية. طبقة العرض تستهلك أدلة تلك الأنظمة ولا تنفذ الآثار الجانبية بنفسها. لا تغييرات في `AgentLoop` لإضافة منطق واجهة، ولا نقل لملكية `ExecutionTraceArchive` أو المرفقات أو الصلاحيات إلى GenUI.

## 2. ملخص الوضع الحالي

الموجود بالفعل:

- `AgentRequestPlanner` ينتج `RequestPlan` ويضم `StructuredTaskUnderstanding`، لكنه يخطط لقبول القدرات والأدوات، وليس خطة مكونات العرض.
- `ConversationResponseCompositionPlanner` يختار `ResponseLane` و`ResponseDensity` وأقساماً وأدلة عرض، وسياسة `AssistantResponsePresentationPolicy` تستخدم هذه النتيجة في واجهة الرد. لا حاجة إلى Planner موازٍ أو إلى استبدال `COMPACT/BALANCED/DEEP` بمستويات مرقمة مكررة.
- `ChatMessagePartsCodec` يدعم أجزاء مرتبة ومصدّرة بإصدار schema، ومنها `GenUiMessagePart`، مع fallback للنص القديم.
- `GenerativeUiCompiler` يتحقق من كتلة `airi-ui` محدودة ثم `GenerativeUiRenderer` يوجه الأنواع المعروفة إلى Compose. النص العادي هو fallback عند غياب كتلة صالحة أو عدم تحقق شروط العرض.
- `GenerativeUiStateStore` يدير حالة تفاعلية محدودة ومفاتيحها تشمل هوية الرسالة والكتلة. الحالة في الذاكرة؛ ليست استعادة دائمة لحالة النماذج/الاختيارات بعد إنهاء العملية.
- إجراءات GenUI تمر عبر بناء الإجراء من رسالة المساعد والتحقق من المصدر، ثم العرض/المراجعة والتجهيز؛ الإرسال الفعلي يعود لمسار الإرسال والتنفيذ والصلاحيات المعتاد.
- Trace والرد محفوظان في مسارين منفصلين، وتوجد إسقاطات trace inline مرتبطة بهوية التنفيذ/الرسالة. يجب إبقاء ملكية البيانات منفصلة وربط العرض فقط.

الفجوات الأساسية:

1. مسار `assistantMessageParts()` لا ينشئ `GenUiMessagePart` حتى عندما تحتوي الإجابة على كتلة صالحة؛ النتيجة تسجل في Runtime Trace ويعاد تحليلها من نص الرد عند العرض.
2. الفهم المنظم في `RequestPlan.understanding` لا يغذي حالياً خطة التركيب بوصفه إدخالاً typed؛ الاختيار يعتمد أساساً على نص الطلب/الجواب والأدلة التي تمررها واجهة العرض.
3. لا يوجد كتالوج مركزي موحد لمواصفات المكونات وقدراتها وسياسات الحالة والتفاعل والـfallback؛ التوجيه الفعلي ثابت في `when` داخل renderer.
4. لا توجد أنواع `TaskTree` و`DiffViewer` و`DataWorkspace` مستقلة في عقد GenUI الحالي. `Diagram` أو `Timeline` لا يثبتان وجود شجرة مهام ذات علاقات وحالات حقيقية. `Route` قائمة محطات وليست خريطة جغرافية.
5. حالة التفاعل العابرة للرسالة لا تُستعاد من مخزن دائم؛ يجب تقرير ما يستحق الحفظ دون تخزين الأسرار أو القيم الحساسة.

## 3. خريطة التدفق الحالي

```mermaid
flowchart TD
    U[رسالة المستخدم + المرفقات + سياق المحادثة] --> V[ChatViewModel / Request Planning]
    V --> P[AgentRequestPlanner: StructuredTaskUnderstanding + RequestPlan]
    P --> A[Admission والسياسات وAgentLoop]
    A --> E[نتائج أدوات / artifacts / أحداث التنفيذ / trace]
    A --> R[نص الرد، وقد يحتوي airi-ui]
    R --> S[assistantMessageParts: Trace + Tool + Artifact + Final]
    S --> DB[(Room: content + partsJson + task/run refs)]
    R --> C[recordUiProjection: compiler outcome]
    C --> T[(Runtime trace: projection accepted/rejected)]
    DB --> H[hydrateSessionMessages]
    T --> H
    H --> B[AiBubble]
    B --> CR[ContentAwareMessageRenderer]
    CR --> CP[PresentationPolicy + CompositionPlanner]
    CP -->|شروط GenUI مستوفاة| GC[GenerativeUiCompiler]
    CP -->|غير ذلك أو compile رفض| TXT[Markdown / code / table النصي]
    GC --> GR[GenerativeUiRenderer: Compose allow-list]
    GR --> GS[GenerativeUiStateStore في الذاكرة]
    GR --> AG[فعل تفاعلي]
    AG --> GATE[إعادة بناء الفعل + Source Gate + مراجعة وتجهيز]
    GATE --> SEND[إرسال المستخدم يطلق مسار ChatViewModel/AgentLoop والسياسات]
    E --> T
    T --> INLINE[InlineExecutionTrace منفصل عن جسم الإجابة]
    DB --> INLINE
```

المخطط اختزالي: ليس كل حدث أو أثر محفوظ داخل `partsJson`. أجزاء الرسالة مراجع/بيانات عرض مرتبة، بينما النص الأصلي والـtrace والملفات والمهام لها أعمدة/مخازن ومسارات ملكية قائمة.

## 4. تفاصيل المسار الحالي المثبتة من المصدر

### 4.1 من الطلب إلى دليل التنفيذ

1. يبدأ التخطيط من نص الطلب ودعم النموذج والأدوات المتاحة في `AgentRequestPlanner.plan()`. ينتج `RequestPlan` يتضمن `understanding`, `capabilities`, `exposedTools`, `requiredTools` وأسباب المنع.
2. تنفذ دورة الوكيل في المسار القائم. لا ينبغي أن تجعل الواجهة مصدراً لحالة تنفيذ أو نجاح؛ النتائج الفعلية تأتي من الأدوات/التنفيذ، وملكية trace تبقى في Runtime/Archive.
3. عند إنتاج الإجابة، يمكن أن تتضمن النصوص كتلة `airi-ui`، كما توجد آلية إصلاح واحدة محدودة لبعض حالات رفض الكتلة. لا تُعامل كتلة النموذج كدليل على نجاح فعل أو مهمة.

### 4.2 بناء رسالة المساعد وحفظها

في `ChatViewModel.kt` داخل `assistantMessageParts(messageKey, content)`، ترتيب الأنواع الحالي هو:

1. `TraceMessagePart` إذا كان `traceExecutionId` معروفاً.
2. `ToolMessagePart` لكل مخرج أداة.
3. `ArtifactMessagePart` لكل بطاقة ملف.
4. `FinalMessagePart` بنص الرد.

لا يوجد إنشاء `GenUiMessagePart` في هذا المسار. يُنشأ كائن الرسالة المرئية عبر `assistantChatMessage()` ويحتفظ بالنص القديم وبالأجزاء المشفرة في `partsJson`. يستخدم مسار الرد النهائي ومسارات حفظ الرد الجزئي الدالة المشتركة، ويستدعيان حفظ `content` و`partsJson` في Room. `MemoryManager.recordChatMessage()` يتحقق من codec قبل قبول `partsJson`.

عند قراءة الجلسة، `hydrateSessionMessages()`:

- يقرأ صفوف الرسائل ومراجع المرفقات؛
- يسترجع trace المؤرشف للرسائل المساعدة من `ExecutionTraceArchive`؛
- يعيد فك `partsJson` عبر `decodeOrLegacy()`، ويرجع إلى جزء نصي إذا كان العمود غائباً أو غير صالح؛
- يعيد حالة إجراءات GenUI الدائمة الخاصة بالمهام من `durableTaskManager` إلى مخزن حالة الواجهة عند توفرها.

النص هو العقد المتوافق مع النسخ السابقة والنسخ/المشاركة: `textForRenderer()` لا يستبدل النص القديم إلا إذا تطابق إسقاط الأجزاء النصية معه. الأجزاء غير النصية لا تُدمج تلقائياً في نص الرد.

### 4.3 اكتشاف GenUI وعرضها

1. `recordUiProjection()` يشغل `GenerativeUiCompiler.compileDetailed(content)` بعد حفظ الرد. عند وجود مرشح airi-ui يسجل نتيجة القبول/الرفض typed في Runtime Trace، ومع القبول يتضمن عدد الكتل ومعرّف الرسالة. هذا التسجيل لا يحول كتلة GenUI إلى `ChatMessagePart`.
2. `ContentAwareMessageRenderer` يأخذ النص المعروض، وهوية الرسالة، وسياق المحادثة، ومعرّفات التنفيذ/المهمة/run، ويفحص `AssistantResponsePresentationPolicy`/`ResponseComposition`.
3. تُعرض GenUI فقط إذا كانت مفعلة، والكتلة صالحة، ولم يُطلب كبت الواجهة التفاعلية، وكانت هويات الرسالة والتنفيذ والمهمة وrun المطلوبة متوفرة. خلاف ذلك يستخدم renderer العادي لوحدات prose/code/structured data/table؛ لا تنهار المحادثة عند رفض المخطط.
4. عند القبول، يحول `GenerativeUiRenderer` الأنواع المعروفة إلى Composables محددة مسبقاً. أثناء البث لا يظهر تحكم تخميني من كتلة غير مكتملة؛ يتطلب العرض كتلة مكتملة صالحة.
5. `GenerativeUiStateStore` يحتفظ بحالة عرض bounded، ويستخدم مفتاحاً يتضمن message ID وblock ID كي لا تختلط كتل تحمل المعرّف نفسه في رسائل مختلفة. هذا التخزين غير دائم، باستثناء إعادة تركيب حالات الأفعال من السجل الدائم للمهام حيث يتوفر ذلك.

### 4.4 الإجراءات

الإجراء ليس استدعاء أداة مباشراً من المكوّن. المصدر المعروض يمرر هوية المصدر، ثم يعاد بناء الإجراء من محتوى رسالة المساعد ويتحقق `GenerativeUiActionSourceGate` من أن الرسالة مساعدة وأن message/task/run/execution تطابق الأصل. يراجع المستخدم الإجراء، ثم يجهزه النظام؛ ولا يبدأ تنفيذ جديد إلا عبر إرسال النص الموافق من المستخدم إلى مسار الإرسال العادي، الذي يطبق قيود الأدوات والموافقات والصلاحيات. يجب أن تبقى هذه الحدود قائمة لكل مكوّن جديد.

### 4.5 trace والـapproval

`InlineExecutionTrace` يسقط أحداث التنفيذ في timeline للمحادثة، وقد يظهر أثناء العمل أو مع الرسالة. حالة trace ليست مملوكة لكتلة GenUI ولا ينبغي تخزينها داخل `GenUiMessagePart`. النوع `ApprovalMessagePart` موجود في codec، لكن وجود النوع وحده لا يثبت أن مسار المساعد الحالي ينشئ جزء موافقة؛ أحدث `main` يتضمن أيضاً عرض طلبات الموافقة inline في trace. خريطة التنفيذ يجب أن تحافظ على المسارين الحاليين وتتحقق من الربط بالهوية، لا أن تنشئ نسخة موافقات ثانية.

## 5. المعمارية المستهدفة

### 5.1 مبدأ فصل القرارات

- `AgentRequestPlanner` يبقى مسؤولاً عن فهم المهمة وقبول الأدوات/القدرات.
- محرك التركيب القائم يبقى مصدر قرار Lane/Density/Sections، ويُوسّع بمدخل typed اختياري من `RequestPlan.understanding` وأدلة تنفيذ فعلية، بدلاً من استحداث Presentation Planner ثانٍ.
- `PresentationPlan` التنفيذية المقترحة يجب أن تحدد قائمة عروض/مكونات مسموحة وحالاتها ومراجع المصدر وfallback، وتصدرها طبقة العرض بعد توفر evidence. لا تغيّر خطة العرض قرارات تنفيذ الأدوات.
- registry مقيد في Kotlin يصف المكونات، ولا يسمح للموديل بتعريف Compose أو layout أو كود تنفيذي.
- النص الأصلي هو fallback والعقد الدائم المتوافق؛ ينبغي أن يكون إسقاط GenUI متحققاً وقابلاً لإعادة البناء من مصدر موثوق أو مرجع مستقر، لا نسخة خام غير مضبوطة من JSON داخل trace.

### 5.2 Component Catalog/Registry

لكل تعريف مكوّن ثابت:

- `ComponentId` ونسخة مخطط مدعومة.
- أنواع lanes التي يلائمها.
- قيود الحجم/البيانات وآلية التحقق.
- سياسات التفاعل: محلي فقط أو فعل يُراجع ويذهب إلى مسار الإرسال العادي.
- سياسة الحالة: عابرة، قابلة للاستعادة، أو ممنوع حفظها.
- قدرات التخطيط: compact/expanded/workspace وقيود الأجهزة/RTL.
- استراتيجية fallback نصية/مبسطة إذا تعذر العرض.
- معرّف renderer/validator الداخلي أو dispatch typed ثابت؛ يظل `when` ممكناً للتوجيه النهائي، لكن بيانات المواصفات تصبح مركزية ومختبرة.

يجب أن يستخدم compiler والـplanner والـrenderer والاختبارات الكتالوج نفسه، وألا تؤدي إضافة مكوّن إلى تسجيل مستقل غير قابل للتحقق.

### 5.3 Presentation Plan وربط المهمة

وسّع مدخلات `ConversationResponseCompositionPlanner` بعقد عرض مستقل أو parameter typed يحمل:

- intent/task type/goal/outcome/confidence من `RequestPlan.understanding`؛
- عدد الخطوات/المراحل فقط إذا كان مستنداً إلى خطة موثوقة أو أحداث تنفيذ؛
- نتائج الأدوات والملفات والوسائط ومراجع trace من مصادرها الموثوقة؛
- capabilities المكونات المتاحة من registry؛
- حالة الرسالة (streaming/final) وهوية الرسالة/التنفيذ.

حوّل الناتج إلى `PresentationPlan` حتمي ومحدود. كلمات في رد النموذج مثل «اكتملت» لا ترفع حالة التنفيذ؛ حالات COMPLETED تُشتق من أحداث التنفيذ أو سجل المهام فقط. لا تُنشأ TaskTree إذا لم يوجد مصدر خطوات حقيقي؛ عند غيابه استخدم عرضاً نصياً/مبسّطاً.

### 5.4 دورة حياة مكوّن موحدة

استخدم حالات typed ذات مالك واضح:

`Created → Validated → Presented → Interacted → Staged → Executed → Completed | Failed`

- Created/Validated: ناتج النص/compiler؛ لا دليل تنفيذ.
- Presented: renderer ينجح في إسقاط مكوّن معروف.
- Interacted: حدث UI محلي من المستخدم.
- Staged: إجراء معروض/مراجع لكنه لم يرسل بعد.
- Executed: يبدأ فقط من مسار التنفيذ المصرح به ويرتبط بـactionId/runId.
- Completed/Failed: مصدرهما نتيجة التنفيذ الدائمة، لا payload النموذج ولا تخمين renderer.
- حالات التوسعة والطي المحلية تبقى UI-only؛ لا تُسجل كنجاح تنفيذ.

## 6. خطة التنفيذ المرحلية

### P0.1 — خريطة التدفق والحدود

**المطلوب:** اعتماد هذه الوثيقة بعد مراجعة المالك، وتصحيح أي اختلاف عن المصدر. إضافة مخطط تبعيات الملفات/المسؤوليات عند بدء التنفيذ، وتسجيل مصادر الحقيقة لكل حالة.

**بوابة الخروج:** كل انتقال يحدد المنتج والمستهلك ومخزن الحقيقة، وتكون حدود `AgentLoop`/trace/approvals/attachments صريحة. هذه الوثيقة لا تدعي نجاح بناء أو تشغيل.

### P0.2 — دورة حياة `ChatMessagePart` وإدخال GenUI الفعلي

**المطلوب:**

1. تحديد تمثيل آمن ومستقر لجزء GenUI في `ChatMessageParts.kt`: هل يخزن `schemaVersion` ومراجع source/message/task/run و`documentReference` فقط، أم يُحفظ canonical document محدود في حقل/جدول مناسب؟ القرار يجب ألا يخزن كتلة غير موثوقة أو يكرر مصدر حقيقة النص.
2. حل ترتيب إنشاء `messageId`: السجل الحالي يُنشأ في Room قبل معرفة ID المستخدم في GenUiMessagePart. اختر أحد حلول متوافقة مع التخزين الحالي (مثلاً إنشاء الصف ثم تحديث partsJson بمعاملة، أو مصدر معرّف client-generated ثابت إذا دعمه نموذج البيانات). لا تحفظ placeholder ID ثم تعرضه كمصدر موثوق.
3. عند الرد النهائي والجزئي، compile مرة ضمن مسار واضح، ثم ابنِ الأجزاء من النتيجة الموثقة؛ حافظ على `FinalMessagePart` والنص القديم كما هما. لا تكرر parsing بلا حاجة ولا تحول rejection إلى فشل إرسال.
4. على الاستعادة، تحقّق من version والرسالة/المهمة/run قبل إعادة إسقاط GenUI؛ أعد fallback للنص إذا المرجع غير موجود أو stale أو المخطط غير مدعوم.
5. أضف migration/codec compatibility عند الحاجة؛ لا تفترض أن تغيير نوع JSON لا يحتاج migration.

**اختبارات:** قبول GenUI ينتج part مطابقاً لمعرّف الرسالة ومصدر التنفيذ؛ نص عادي لا ينتج part؛ malformed/unsupported schema fallback؛ partial response وتحديثها النهائية بلا تكرار parts؛ legacy rows مستمرة؛ حذف الرسالة يزيل حالتها المرتبطة.

### P0.3 — ربط `RequestPlan.understanding` بمحرك العرض

**المطلوب:** تمرير فهم المهمة typed إلى مدخل محرك التركيب القائم عند الحدود المناسبة، مع evidence التنفيذ/الـartifacts. لا تربط واجهة العرض بقراءة حالة داخلية غير مستقرة من AgentLoop؛ استعمل projection/DTO مستقل قابل للاختبار.

**اختبارات:** طلب بسيط لا يفرض GenUI؛ مهمة متعددة المراحل لا تحصل على TaskTree إلا إذا توفر مصدر خطوات فعلي؛ كلمات الرد لا تستطيع اختلاق إنجاز أو نتيجة؛ فقدان evidence يختار fallback؛ ثبات lane عند تغير JSON داخل كتلة GenUI.

### P1.1 — Registry موحد للمكونات

**المطلوب:** تعريف catalog ثابت للأنواع الموجودة أولاً ومطابقة IDs/versions/constraints/actions/state/layout/fallback مع schema والrenderer. لا تغيّر سلوك الأمان أو تضف ديناميكية تنفيذية. أزل مصادر metadata المكررة تدريجياً.

**اختبارات:** لكل component ID validator وrenderer وfallback؛ رفض مكوّن غير مسجل؛ versions unsupported؛ حدود البيانات؛ عدم تباعد قائمة compiler وrenderer والـprompt contract.

### P1.2 — Presentation Mode مرتبط بـLane/Density

**المطلوب:** إضافة قرار presentation mode typed داخل التركيب الحالي: inline أو expanded/workspace عند وجود مكوّن وevidence ملائمين، وإلا النص. لا تضف سلماً رقمياً 0–3 يكرر density الحالية. يظل العرض inline افتراضياً، ويُختار workspace فقط عند دليل على محتوى كبير/مستقل ومكوّن يدعمه.

**اختبارات:** lane/density/mode متسقة؛ إجابة قصيرة نصية تبقى بسيطة؛ مخرجات verified فقط تنتج بطاقة artifact ناجحة؛ لا workspace فارغ أو مضلل.

### P1.3 — تكامل بصري Trace + GenUI دون دمج الملكية

**المطلوب:** ترتيب عرض موحد في المحادثة باستخدام `messageId`, `executionId`, `taskId`, `runId`؛ إبقاء InlineExecutionTrace/ExecutionTraceArchive أصحاب trace، وGenUI صاحبة component projection. اربط trace بالمكوّن عبر مراجع فقط. لا تنشئ Approval UI ثانية؛ أعد استخدام عرض الموافقة inline الحالي وسياسات approval القائمة.

**اختبارات:** trace يبقى مستقلاً عند غياب GenUI؛ GenUI لا تعرض trace مفقوداً؛ طلب الموافقة يُعرض مرة واحدة بحالته الصحيحة؛ رسائل مختلفة لا تتشارك المصدر.

### P1.4 — TaskTree وFlowDiagram

**المطلوب:** TaskTree يعرض علاقات parent/child وحالة/عمق وتوسيع/طي من task plan أو events موثوقة. FlowDiagram يستهلك workflow nodes/edges/results من مصادر معلومة، ويبقي ترتيب العقد الحالي حيث ينطبق. لا يحول نموذج الإجابة الحرة إلى تقدم تنفيذي.

**اختبارات:** tree structure valid؛ عقد يتيمة/دائرية/مكررة مرفوضة؛ التقدم يتغير فقط عند أحداث فعلية؛ RTL والوصولية؛ أحجام كبيرة bounded؛ fallback عند فقدان المصدر.

### P2.1 — DiffViewer وDataWorkspace

**المطلوب:** DiffViewer يعرض قبل/بعد أو unified hunks من artifacts موثقة، ولا يطبق patch. DataWorkspace يقدم تفصيلاً/تصفية على بيانات محدودة من evidence مع renderer أصلي، وليس تنفيذ JavaScript أو HTML من النموذج.

**اختبارات:** escaping للبيانات؛ ملفات/أسطر كبيرة bounded؛ لا side effect؛ تطابق عرض diff مع المصدر؛ empty/invalid dataset fallback.

### P2.2 — استعادة الحالة وفق سياسة آمنة

**المطلوب:** جرد الحالات التي تستحق الاستعادة. يسمح فقط ببيانات UI غير حساسة ومحدودة (مثل توسعة/طي الشجرة وربما مدخلات معلنة غير حساسة). تبقى كلمات المرور، tokens، أسرار المستخدم وpayloads الحساسة خارج التخزين. اربط كل حالة بـmessage/block/schema version مع TTL/حدود وحذف عند حذف الرسالة/الجلسة. لا تحفظ state عشوائية من model output.

**اختبارات:** استعادة بعد process recreation؛ migrations؛ حذف/TTL؛ حدود الحجم؛ عدم تسرب الحقول الحساسة؛ عزل الرسائل والكتل.

### P2.3 — Full Workspace وImage Workspace

**المطلوب:** اختيار التنقل/مساحة كاملة فقط حين توجد artifact/media حقيقية أو مهمة طويلة تحتاج مساحة. المرجع الدائم هو artifact manager/attachment store، لا نسخة من bytes داخل GenUI. يدعم الرجوع إلى المحادثة وRTL والشاشات الصغيرة.

**اختبارات:** فتح/إغلاق واستعادة المصدر؛ missing artifact؛ عدم الادعاء بإكمال الإنشاء قبل دليل؛ استخدام الذاكرة محدود.

## 7. مصفوفة تغييرات الملفات المتوقعة

| الملف/المسار | دور التغيير المتوقع | حدود التغيير |
|---|---|---|
| `memory/entity/ChatMessageParts.kt` | تمثيل/codec typed للجزء بعد حسم نموذج المرجع | إبقاء schema version وfallback والتوافق؛ لا raw traces ولا payload تنفيذي |
| `memory/repository/MemoryManager.kt` وDAO/`AiriDatabase.kt` | معاملة إنشاء/تحديث الأجزاء إذا لزم ترتيب ID | لا تغيير ملكية trace أو مرفقات |
| `ui/viewmodel/ChatViewModel.kt` | استخراج projection صالح، بناؤه وحفظه وربط source IDs | لا منطق UI داخل AgentLoop ولا تغيير dispatch |
| `ui/text/ConversationResponseComposition.kt` | توسيع مدخل التركيب بالأدلة/فهم المهمة وعقد PresentationPlan | الحفاظ على Lane/Density الموجودة ومنع اختلاق النتائج |
| `ui/text/AssistantResponsePresentationPolicy.kt` و`ContentAwareMessageRenderer.kt` | استهلاك الخطة واختيار surface/fallback | عرض فقط، side-effect free |
| `ui/generative/GenerativeUiSchema.kt` | ربط compiler بمواصفات الـcatalog والأنواع الجديدة بالتدرج | schema bounded/versioned؛ رفض آمن |
| `ui/generative/GenerativeUiRenderer.kt` | توجيه components المسجلة إلى Compose | renderer allow-list؛ لا كود ديناميكي |
| `ui/generative/GenerativeUiStateStore.kt` | تطبيق سياسة الحالة والاستعادة الآمنة | تبقى الحالات الحساسة/التنفيذية خارج التخزين |
| `ui/screens/ChatScreen.kt`, `ui/trace/InlineExecutionTrace.kt` | تنسيق المساحة المرئية مع الرسالة/trace | لا دمج مصادر الحقيقة ولا تكرار واجهة approval |
| `app/src/test/...` | اختبارات وحدة/تكامل لكل بوابة | لا اعتماد على نجاح compile وحده |
| `docs/generative-ui/` | تحديث العقد والخريطة بعد كل مرحلة | توثيق الواقع لا النوايا فقط |

هذه قائمة حدود ملكية، وليست إذناً لتعديل كل الملفات دفعة واحدة. يجب أن يتبع كل تغيير أصغر حزمة منطقية مع اختبارها قبل المرحلة التالية.

## 8. متطلبات الأمان والخصوصية والتوافق

- كل ID في projection يُستمد من الرسالة/المهمة/التنفيذ الموثوق، لا من callback قابل للتلاعب.
- لا يُقبل فعل إلا بعد إعادة بنائه من الرسالة والتحقق من `GenerativeUiActionSourceGate` ثم تطبيق مسار المستخدم والموافقات القائم.
- لا تخزن في trace أو parts: prompt خام، قيم حقول حساسة، arguments، أو provider payloads. احفظ أسماء الحقول/metadata المسموح بها فقط وفق سياسة redaction القائمة.
- لا يستطيع النموذج إصدار `COMPLETED` أو حالة execution موثقة؛ مصدر الحالة durable task/execution.
- المكوّن المجهول أو schema غير المدعوم أو المرجع القديم يؤدي إلى نص محفوظ، لا crash ولا إسقاط الرسالة.
- التوافق مع Room/الرسائل القديمة والنسخ/المشاركة شرط قبول لكل تغيير في الأجزاء.
- قيود أحجام المخطط والـstate مستمرة، مع اختبار Android محدود الذاكرة وRTL وإمكانية الوصول.

## 9. خطة الاختبارات والتحقق

### اختبارات وحدة موجودة يجب تمديدها لا تكرارها

- `ChatMessagePartsCodecTest`
- `GenerativeUiCompilerTest`, `GenerativeUiSchemaHardeningTest`, `GenerativeUiSecurityHardeningTest`
- `GenerativeUiStateStoreTest`
- `GenerativeUiActionSourceGateTest`, `PendingGenerativeUiActionGateTest`
- `ConversationResponseCompositionTest`, `AssistantResponsePresentationPolicyTest`
- `AgentRequestPlannerTest`, `GenerativeUiRepairPolicyTest`

### اختبارات تكامل مطلوبة

1. **حفظ ثم إعادة تحميل:** رسالة فيها نص + GenUI accepted + trace/artifact refs، ثم إغلاق/فتح الجلسة، مع تطابق message/task/run والمخطط.
2. **رفض مخطط:** يحفظ النص ويرسمه كنص، ويسجل سبب رفض typed، دون انهيار أو تكرار repair غير المسموح.
3. **بث جزئي:** لا يعرض كتلة ناقصة؛ عند اكتمال fence تظهر مرة واحدة، وتحديث partial إلى final لا يكرر parts أو الأحداث.
4. **التفاعل:** stale/mismatched callback مرفوض؛ الإجراء يعاد بناؤه من الرسالة؛ يلزم إرسال يدوي؛ التنفيذ لا يتجاوز gates.
5. **الحالة:** Block IDs متطابقة عبر رسالتين تبقى معزولة؛ state المحدد فقط يعاد حفظه؛ لا تسرّب secrets.
6. **التقدم:** TaskTree/Flow يعكسان durable events فقط، ولا يصدقان status مولدة من النموذج.
7. **الواجهة:** العربية RTL، TalkBack semantics، أحجام compact/expanded، scroll، ومحددات أداء/ذاكرة.
8. **التوافق:** رسائل قديمة بلا partsJson، JSON تالف، schema version مستقبلية، أجزاء مجهولة، حذف الرسالة/الجلسة.

شغّل الاختبارات المستهدفة ثم مجموعة Android المناسبة حسب gradle/CI. سجّل بدقة ما شُغّل فعلياً؛ لا يُستنتج نجاح البناء من فحص المصدر.

## 10. معايير الخروج العامة

- لا Planner مكرر ولا مكوّن غير مسجل.
- كل سطح مرئي له مصدر بيانات وحالة وfallback معروف.
- GenUI accepted تمثل كجزء رسالة قابل للاستعادة/إعادة البناء وفق العقد المختار، لا مجرد إعادة parse عرض غير مرتبطة بالأجزاء.
- الرسالة النصية القديمة تبقى صالحة للعرض والنسخ والمشاركة.
- كل تقدم/نجاح مصدره تنفيذ موثوق.
- الإجراءات تبقى خلف بوابات الأمان والمراجعة والإرسال المعتمدة.
- trace والـapprovals والمرفقات لا تتغير ملكيتها.
- اختبارات القبول المذكورة تمر؛ يسجل commit/نتيجة build والاختبارات عند توفرها.

## 11. المراجع الأساسية في الشجرة

- `app/src/main/java/com/airi/assistant/agent/request/AgentRequestPlanner.kt`
- `app/src/main/java/com/airi/assistant/memory/entity/ChatMessageParts.kt`
- `app/src/main/java/com/airi/assistant/memory/entity/MemoryEntities.kt`
- `app/src/main/java/com/airi/assistant/memory/repository/MemoryManager.kt`
- `app/src/main/java/com/airi/assistant/ui/viewmodel/ChatViewModel.kt`
- `app/src/main/java/com/airi/assistant/ui/text/ConversationResponseComposition.kt`
- `app/src/main/java/com/airi/assistant/ui/text/AssistantResponsePresentationPolicy.kt`
- `app/src/main/java/com/airi/assistant/ui/text/ContentAwareMessageRenderer.kt`
- `app/src/main/java/com/airi/assistant/ui/generative/GenerativeUiSchema.kt`
- `app/src/main/java/com/airi/assistant/ui/generative/GenerativeUiRenderer.kt`
- `app/src/main/java/com/airi/assistant/ui/generative/GenerativeUiStateStore.kt`
- `app/src/main/java/com/airi/assistant/ui/generative/GenerativeUiActionSourceGate.kt`
- `app/src/main/java/com/airi/assistant/ui/screens/ChatScreen.kt`
- `app/src/main/java/com/airi/assistant/ui/trace/InlineExecutionTrace.kt`
- `docs/generative-ui/GENERATIVE_UI.md`
- `docs/generative-ui/RESPONSE_PRESENTATION_CONTEXT.md`

## 12. سجل التحقق الحالي

- المصدر الذي تمت مراجعته: `main` عند `8dac3e6425e7322b37a604c56e300d7417afb388`.
- Git عند بدء هذه الوثيقة: `main...origin/main` وشجرة العمل نظيفة.
- أُجريت مراجعة source، وحاولت تشغيل اختبارات Gradle المستهدفة؛ توقفت أثناء تهيئة المشروع قبل compilation لغياب Android SDK (`ANDROID_HOME`/`ANDROID_SDK_ROOT` و`local.properties`). لا توجد نتيجة build/test ناجحة بعد.
- وثيقة `GENERATIVE_UI.md` الحالية تصف عقد GenUI والحدود والاختبارات القائمة؛ هذه الوثيقة تكملها بخريطة مسار رسالة المساعد وفجوات التكامل وخطة التنفيذ.
