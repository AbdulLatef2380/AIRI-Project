# AIRI UI Architecture and Gap Audit

## نطاق التدقيق

هذا التدقيق يغطي مسارات المحادثة والمرفقات وTool Output وTrace وArtifacts وGenUI المطلوبة في المرحلتين الخامسة والسادسة، مع تسجيل حدود التحقق المتاحة في بيئة العمل الحالية. الهدف هو توحيد العرض من دون إنشاء مصدر حقيقة موازٍ أو منح البطاقة صلاحيات لا يثبتها المصدر.

## خريطة مصادر الحقيقة

| المسار | مصدر الحقيقة | projection الموحد | التفاعل المسموح | التحقق/الاختبار |
|---|---|---|---|---|
| Composer | `AiriChatInputBar` و`ChatAttachment` داخل `ChatScreen.kt` | `ChatAttachment.toAttachmentPresentationItem(context = COMPOSER)` عبر `UnifiedAttachmentCollection` | إزالة/فتح/إرسال حسب callbacks و`AttachmentDispatchCoordinator` | اختبارات adapters، مراجعة callback، previews |
| رسالة المستخدم | `UserBubble` و`ChatAttachment` وmanifest المستعاد | `toAttachmentPresentationItem(context = MESSAGE)` + `attachmentManifestPresentationItems` + dedupe | فتح فقط إذا كان `ChatAttachment` الحقيقي قابلاً للفتح | اختبارات projection، preview RTL و320/393dp |
| AIRI response | `AiBubble` و`AgentFileCard` وartifact references | `AgentFileCard.toAttachmentPresentationItem` وArtifact adapter | Open/Save/Share حسب الملف المنتج فعلياً | اختبارات adapter، source references |
| Tool Output | `ContentAwareMessageRenderer.plan.toolOutputs` | `AssistantToolOutput.toAttachmentPresentationItem(context = TOOL_OUTPUT)` | لا Open/Download/Share من metadata فقط؛ النص يبقى في `ToolOutputCard` | `distinctAssistantToolOutputs` يحافظ على آخر evidence، اختبارات JVM |
| Execution Trace | `InlineExecutionTrace` و`AttachmentDeliveryEvidence` | `toAttachmentPresentationItem(context = TRACE)` | عرض evidence فقط بحسب delivery status | اختبارات evidence status، لا اختراع URI |
| GenUI | schema/compiler/correlation policy و`GenerativeUiRenderer` | `genUiMediaAttachmentPresentation(context = GENUI)` | فتح/تشغيل فقط إذا أثبتت policy والمصدر القدرة | اختبارات correlation وadapter، fallback آمن |
| Workspace/Artifacts | `ArtifactManager` و`ArtifactPreviewScreen` | artifact projection مع `sourceReference = artifact:<id>` | preview من artifact ID الحقيقي فقط | Artifact preview callback، unresolved state |

## قرارات المرحلة الخامسة

1. `UnifiedAttachmentPresentation.kt` هو sink واحد للقوالب (`MEDIA`, `DOCUMENT`, `TEXT_CODE`, `AUDIO`, `GENERIC`, `LARGE_FILE_PROGRESS`) والحالات (`READY`, `LOADING`, `ERROR`, `UNSUPPORTED`, `MISSING`).
2. السياق (`AttachmentPresentationContext`) وصف ملكية العرض وليس منحة صلاحية.
3. `sourceReference` يحفظ provenance حتى لا يتحول اسم الملف إلى هوية.
4. deduplication يعتمد فقط على source reference أو projection ID المثبت؛ تشابه الاسم والحجم وMIME لا يكفي لدمج ملفين من تشغيلين مختلفين.
5. Tool Output يحتفظ ببطاقة النص الأصلية، والمرفق الموحد يعرض metadata فقط.
6. الفيديو لا يعمل تلقائياً؛ استخراج poster يتم خارج Main، والتشغيل يحتاج قدرة مثبتة وموافقة صريحة.

## قرارات المرحلة السادسة

- العرض الأفقي يستخدم `LazyRow` مع stable key؛ العرض الرأسي يستخدم `Column` عندما تكون مجموعة الملفات متعددة وغير compact لتقليل قص أسماء الملفات في الشاشات الضيقة.
- البطاقات تحدد أحجاماً دنيا، وأزرار الإجراءات لا تقل عن 48dp، مع content descriptions وstate descriptions من موارد Android.
- مسارات RTL/LTR لا تغيّر provenance أو callback؛ اتجاه النص يحدد محلياً.
- توجد previews للأحجام 320dp و360dp و393dp، RTL/LTR، تكبير الخط، dark/light، streaming، loading، missing، mixed attachments.
- لا تتم إضافة Android types إلى عقود domain؛ `Uri` و`Bitmap` و`Context` تبقى في طبقة Android presentation/adapters.

## الفجوات والقيود الحالية

1. لا يمكن تشغيل Gradle في هذه البيئة ما لم يتوفر Android SDK و`local.properties` صالح؛ لذلك لا يجوز اعتبار اختبارات JVM أو lint أو assemble ناجحة قبل تشغيلها فعلياً.
2. Compose screenshot/device tests ليست جزءاً من التحقق المنفذ هنا؛ الـpreviews توفر تغطية تصميمية قابلة للمراجعة لكنها لا تعادل اختباراً آلياً على جهاز.
3. بعض رسائل provenance التقنية قد تحتاج موارد إضافية إذا ظهرت للمستخدم النهائي؛ الحالات الرئيسية (`loading`, `missing`, `unsupported`, `preview failed`) تمر عبر resources الحالية.
4. دمج AgentFileCard وArtifact لا يعتمد على الاسم وحده. لا يحدث الدمج إلا عندما يشارك المصدر هوية مثبتة؛ الربط المستقبلي يحتاج artifact ID صريحاً في عقد AgentFileCard إذا أريد دمج المصدرين آلياً.
5. يجب تشغيل بوابات release وsecurity scripts في CI أو بيئة Android مكتملة قبل الدمج إلى `main`.

## معيار الإغلاق

الإغلاق الفعلي يتطلب `git diff --check` بلا مخرجات، نجاح scripts الخاصة بالمشروع، ثم نجاح كل بوابات Gradle المحددة في الخطة. غياب SDK عائق بيئي مسجل وليس نجاحاً ضمنياً.
