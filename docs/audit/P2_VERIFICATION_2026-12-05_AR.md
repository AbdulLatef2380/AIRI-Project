# تقرير تحقق وإغلاق P2 — AIRI

**التاريخ:** 2026-12-05  
**الفرع:** `main`  
**النطاق:** P2.1 GenUI، P2.2 artifacts/delivery evidence، P2.3 attachment UX، P2.4 camera.

## النتيجة التنفيذية

أُغلق ما يمكن إثباته بالكود والاختبارات المحلية من بنود P2 دون تجاوز `PrivacyGuard` أو ownership/approval أو fail-closed. أُصلحت ثلاث فجوات مؤكدة:

1. `GenerativeUiComplianceMetrics.snapshot()` كان يستخدم مفتاح provider مختلفاً عن `record()` في حالات المسافات/القيم الفارغة، فكان يعرض أصفاراً رغم وجود metric. أصبح التطبيع موحداً، مع حد أقصى لعدد provider keys وتجميع الزائد في `__other__`.
2. رفض صلاحية الكاميرا كان يعرض Snackbar بلا إجراء تالٍ. أصبح الرفض القابل لإعادة الطلب يعرض `Try again`/ترجمته، والرفض الدائم يعرض `Open App Settings`، مع إبقاء طلب Android الرسمي كما هو.
3. `ArtifactReferenceCards` و`WorkspaceScreen` كانا يفرضان `open=true` بعد projection حتى عندما تكون سلامة الملف غير مثبتة. أزيل الفرض، فأصبحت الأزرار مشتقة من حالة artifact/evidence، ولا تظهر عملية فتح/تنزيل/مشاركة كنجاح وهمي.

## P2.1 — GenUI end-to-end

**الحالة: مكتمل على مستوى العقد والمسارات القابلة للاختبار؛ Android end-to-end يحتاج CI/device evidence.**

- `recordUiProjection()` يسجل قبول projection ورفضها مع `reason`، ويمرر `sourceMessageId` و`executionId` و`sessionId` إلى `UniversalRuntimeTrace`.
- `GenerativeUiMessageProjectionPolicy` يطابق schema/message/task/run/execution، ويستخدم IDs نصية، كما أصبح `DurableUiActionState.sourceMessageId` نصياً؛ لذلك لا يعتمد عقد projection أو سجل الإجراء الدائم على تحويل message ID إلى `Long`.
- `GenUiMessagePart` يحفظ `sourceMessageId`, `sourceTaskId`, `sourceRunId`, `sourceExecutionId`، وتوجد اختبارات persistence/reload وUUID correlation وduplicate projection وschema mismatch.
- compiler يميز fence صالحاً، fence غير صالح، schema invalid، ورفض local/provider/correlation؛ الرفض يتحول إلى مسار نصي ولا يُعرض كـGenUI مقبول.
- تمت إضافة regression لاختبار normalization وbounded cardinality في metrics حتى لا تختفي rejection statistics بسبب اختلاف مفتاح provider.

**الأدلة:** `GenerativeUiMessageProjectionPolicy.kt`, `ChatViewModel.kt`, `ChatMessageParts.kt`, اختبارات `GenerativeUiMessageProjectionPolicyTest`, `GenerativeUiCompilerTest`, `GenerativeUiStatePersistenceTest`, `GenerativeUiComplianceMetricsTest`.

## P2.2 — Artifacts وdelivery evidence

**الحالة: مكتمل على مستوى المصدر والاختبارات المحلية.**

- artifact projection يمر عبر `AttachmentPresentationItem` الموحد.
- `ToolDispatcher` لا يعيد نجاح artifact قبل `verifyArtifact()` والتحقق من workspace/ownership/hash/size/MIME.
- `AttachmentDeliveryEvidence` لا يتحول إلى READY إلا بعد مراحل delivery المطلوبة حسب transport؛ الحالات prepared/rejected/missing تبقى ERROR/MISSING بلا actions.
- manifest المستورد يعرض metadata فقط ولا يخترع open/download/share.
- أزيلت نقطتا override كانتا تفرضان `open=true` في واجهة artifact رغم أن projection قد تكون ERROR.
- الاختبارات تغطي evidence المرفوض، evidence المحضر دون delivery، metadata، missing file، وactions.

**الحد المتبقي:** نجاح provider خارجي فعلي يحتاج credentials وCI/device/provider fixture؛ لا يُدّعى من sandbox.

## P2.3 — Attachment UX

**الحالة: مكتمل في primitive الحالي مع تحقق static/unit.**

- `UnifiedAttachmentPresentation` هو primitive المشترك للـchat attachments وtool outputs وartifacts وdelivery evidence.
- geometry responsive، cards صغيرة، poster للفيديو، metadata للملفات، zip/document icons، وsafe display names موجودة.
- `Contain` هو الافتراضي للمحتوى المعلوماتي، و`Crop` قابل للاختيار فقط عند الحاجة للصور الزخرفية؛ الصور/الشاشات لا تُجبر على crop في adapter.
- RTL يعتمد Compose layout direction، والأسماء الطويلة تُعرض بحدود/ellipsis، وتبقى MIME/size/status منفصلة عن الاسم.
- actions لا تُعرض إلا عندما تكون capabilities مثبتة، ولا يُسمح لـtool output النصي بادعاء open/download/share.

**الأدلة:** `UnifiedAttachmentPresentation.kt`, `AttachmentPresentationAdapters.kt`, `AttachmentPresentationAdaptersTest.kt`, `ArtifactProvenanceTest.kt`, `AttachmentDispatchCoordinatorTest.kt`.

## P2.4 — Camera

**الحالة: كود المسار مكتمل، واختبار الجهاز غير متاح في sandbox.**

- Camera2 controller يطبق permission check، generation guards، open/capture failures، timeout، rotation، busy/lifecycle cleanup، وforeground/background release.
- بعد رفض permission توجد الآن next action آمنة: إعادة الطلب عندما يسمح Android، أو فتح إعدادات التطبيق عند الرفض الدائم.
- لا يتم تجاوز permission ولا فتح الكاميرا بدون grant.
- capture يمر إلى `ChatAttachment.Kind.CAMERA` ثم مسار attachment dispatch/evidence الموجود؛ لا يُعلن delivery قبل evidence.

**اختبارات الجهاز المطلوبة في CI/device:** first denial، grant retry، permanent denial/settings، camera busy، rotation، background/foreground، capture ثم attach/send. لم تُنفذ هنا لأن sandbox لا يملك Android SDK أو جهازاً.

## التحقق المنفذ

- `final_runtime_integration_audit.py`: **15/15 PASS**.
- `verify_capability_report.py`: **11/11 PASS**.
- `static_chat_runtime_audit.py`: **35/35 PASS**.
- `terminal_security_audit.py`: **12/12 PASS**.
- `airi_attachment_security_scan.py`: **SOURCE_VERIFIED**.
- XML resources: **XML_STRINGS_OK**.
- `git diff --check`: **PASS**.
- Gradle unit tests: لم تبدأ مرحلة compilation بسبب غياب Android SDK و`ANDROID_HOME`/`local.properties`؛ الفشل بيئي وليس دليلاً على Kotlin/Android test pass.

## حدود الادعاء

هذا التقرير لا يدعي نجاح Android build أو instrumentation أو اختبار Camera2 على جهاز فعلي. يجب اعتبار CI/device evidence هو البوابة النهائية لمسارات Compose/Camera2/provider الحقيقي. لا توجد تغييرات لتخفيف security gates أو تحويل metadata غير المتحقق إلى delivery success.
