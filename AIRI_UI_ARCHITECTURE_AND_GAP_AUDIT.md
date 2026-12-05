# AIRI UI Architecture and Gap Audit

## نطاق التقرير

هذا التقرير يثبت نقطة العمل ويصف مسار المحادثة والمرفقات ونتائج الأدوات وGenUI قبل تنفيذ المرحلتين الأولى والثانية من خطة تجربة المحادثة. لا ينشئ التقرير نظام عرض أو نظام مرفقات موازيًا؛ مصدر الحقيقة يبقى في الطبقات الحالية.

## نقطة البداية

- المستودع: `https://github.com/AbdulLatef2380/AIRI-Project.git`
- الفرع الأساسي: `main`
- SHA الأساسي: `00075f4a394426dfbe56f20ce61608b5d7f78112`
- فرع التنفيذ: `ui/conversation-experience-polish`
- حالة الشجرة عند إنشاء الفرع: نظيفة، ومتطابقة مع `origin/main`.
- نتيجة فحص المرحلة الأولى: لا توجد تعديلات محلية سابقة غير محفوظة في هذه البيئة؛ التغييرات المتعلقة بالمرفقات وGenUI موجودة في نقطة البداية نفسها.

## خريطة المسارات ومصادر الحقيقة

| المسار | نقطة دخول البيانات | projection الحالي | callback/المالك الفعلي | الاختبار المرتبط | الفجوة وخطة المرحلة الثانية |
|---|---|---|---|---|---|
| `ChatScreen.kt` | اختيار URI/Bitmap وتغيير نص الـComposer | `ChatAttachment.toAttachmentPresentationItem()` و`pendingAttachments` | `onSend` يستدعي `ChatViewModel.sendMessageWithAttachments`; العرض يستدعي `UnifiedAttachmentCollection` | `ChatAcceptanceInstrumentedTest`, اختبارات دعم الـComposer | لا توضع حالة رفع داخل Composable؛ العرض سيعتمد على `AttachmentPresentationContext.COMPOSER` وحالة مصدرها الـViewModel/dispatch |
| `ChatViewModel.kt` | `updateComposerAttachments`, staging، admission، بناء payload | metadata المرفق و`AttachmentDeliveryTrace` | `AttachmentDispatchCoordinator` للقبول، وViewModel للـstaging والإرسال والحالة | `AttachmentDispatchCoordinatorTest`, `AttachmentDispatchPolicyTest` | إضافة إسقاط حالة موحد من نتيجة dispatch دون تغيير ملكية الملفات أو StateFlow الحالي |
| `ContentAwareMessageRenderer.kt` | رسالة Room/streaming/tool output | projections النصية وtool output | renderer الحالي يختار عرض النص والكتل المنظمة | `ContentAwareMessageRendererTest` وما يرتبط بـtext | لا يقرأ المرفقات؛ يستقبل `AttachmentPresentationItem` جاهزًا من adapter عند دمج الرسالة لاحقًا |
| `UnifiedAttachmentPresentation.kt` | `AttachmentPresentationItem` | `AttachmentPresentationItem` يحتوي النوع والحجم والمعاينة والقدرات وحالة UI قديمة | Composable يعرض media/document/audio/actions | `AttachmentPresentationAdaptersTest` | توسيع النموذج بإضافة extension، preview policy، processing state، source reference، line count، language، ثم policy نقية لا تقرأ ملفات |
| `AttachmentPresentationAdapters.kt` | `ChatAttachment`, `Artifact`, `AgentFileCard`, evidence، manifest | محولات مستقلة تمنع اختراع URI أو capability | adapter يحدد البيانات والقدرات المثبتة | `AttachmentPresentationAdaptersTest` | توحيد كل adapters على الحقول الجديدة والحالات الواقعية؛ غياب المصدر يظل `MISSING` أو `UNSUPPORTED` |
| `AttachmentDispatchCoordinator.kt` | قائمة ChatAttachment وmodel capabilities | `Decision.Accepted/Rejected` و`ImageDispatchRoute` | coordinator نقي؛ لا يملك Android أو ملفات أو StateFlow | `AttachmentDispatchCoordinatorTest` | إبقاء القرار ومصدر الحالة في coordinator؛ عدم وضع loading وهمي في Compose |
| `AttachmentDispatchPolicy.kt` | model/generation/session/attachment admission | `AttachmentDispatchFailure` | policy نقية للقبول والحجم والراوت | `AttachmentDispatchPolicyTest` | ربط failures بحالة projection فقط عبر adapter، دون تغيير سياسة القبول |
| `AttachmentSizeGuard.kt` | حجم payload وlimits | `AttachmentSizeGuard.Result` | guard مستقل قبل staging/provider | `AttachmentSizeGuardTest` | إسقاط الحجم ورسالة الحالة، وعدم فتح/مشاركة ملف لم يثبت وجوده |
| `InlineExecutionTrace.kt` | أحداث execution وattachment delivery | trace projection الحالي | trace manager/status bus | اختبارات trace وdelivery | استخدام `sourceReference` وprocessing state عند وجود evidence؛ لا كشف stack trace أو payload |
| `GenerativeUiSchema.kt` | schema الموثق من model/compiler | schema وallow-list | `GenerativeUiCompiler` و`GenerativeUiRenderer` | اختبارات GenUI schema/compiler | تمرير context فقط عند وجود attachment projection موثوق؛ لا إنشاء renderer من مخرجات النموذج |
| `GenerativeUiComponentCatalog.kt` | component definitions وcapabilities | catalog/layout decision | catalog وlayout policy | `GenerativeUiComponentCatalogTest`, layout tests | القالب يختار من policy والبيانات لا من keyword فقط |
| `GenerativeUiRenderer.kt` | compiled GenUI document | render nodes | renderer الحالي | اختبارات renderer/state | استخدام نفس attachment item مع `GENUI` context، مع fallback للحالة/النص عند غياب preview |
| `ArtifactManager.kt` | generated artifact metadata والتحقق من الملف | artifact adapter projection | ArtifactManager وArtifactPreviewScreen/Workspace | artifact وworkspace tests | `sourceReference` يثبت artifact/workspace identity؛ لا `open/download/share` دون verification |

## المسار الكامل: من الاختيار إلى العرض أو الفشل

1. يختار المستخدم URI/Bitmap داخل `ChatScreen`.
2. يُنشأ `ChatAttachment` ويُحفظ مؤقتًا في draft المرتبط بالجلسة.
3. عند الإرسال يستدعي `ChatViewModel.sendMessageWithAttachments`.
4. `AttachmentDispatchCoordinator` يتحقق من session، الحجم، capability، vision route، وcloud consent.
5. ينسخ ViewModel المصدر إلى app-private staging آمنًا ويولد metadata لا تحتوي URI الخام في Room.
6. يُحدد النقل عبر `AttachmentTransportResolver`: native inline، local vision، extracted text، sampled media، أو unsupported.
7. يُبنى `ExecutionRequest` ويُرسل عبر backend/provider؛ `AttachmentDeliveryTrace` يسجل evidence الفعلي.
8. adapters تحول الكيانات إلى `AttachmentPresentationItem`، وتحدد الحالة والقدرات فقط من المصدر/evidence المثبت.
9. `UnifiedAttachmentPresentation` يعرض projection وفق context وtemplate policy.
10. عند غياب المصدر أو فشل التحقق يظهر `MISSING`/`UNSUPPORTED`/`FAILED` ولا يظهر فعل فتح أو مشاركة وهمي.

## ملفات التغيير المبررة في المرحلتين الأولى والثانية

- `AIRI_UI_ARCHITECTURE_AND_GAP_AUDIT.md`: خريطة التنفيذ ونقطة البداية.
- `UnifiedAttachmentPresentation.kt`: نموذج projection الموحد، الحالات، context/template، وpolicy النقية المرتبطة بالعرض.
- `AttachmentPresentationAdapters.kt`: ملء projection من المصادر الموجودة فعليًا فقط.
- `AttachmentPresentationPolicyTest.kt`: اختبارات نقية لاختيار القوالب والحالات والقدرات.
- `AttachmentPresentationAdaptersTest.kt`: regression للصور والفيديو والصوت وPDF والمستند والكود والملف العام والمصدر المفقود.

لا يُنشأ `ChatScreen` جديد، ولا `AttachmentManager` أو `TraceSystem` بديل، ولا تُقرأ الملفات داخل Composable كجزء من هذه المرحلتين.
