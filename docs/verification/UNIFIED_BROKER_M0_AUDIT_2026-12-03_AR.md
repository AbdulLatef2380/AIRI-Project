# تدقيق M0 — AIRI Unified Integration Broker

**التاريخ:** 2026-12-03 15:51 (+02:00)
**الفرع:** `fix/unified-broker-m1-m2a-delete-access`
**الأساس:** `main` و`origin/main` عند `2f647347031cd82b2ac5317873a9fb798a555be4`

## نتيجة بوابة الأساس

- working tree نظيف قبل إنشاء فرع الإصلاح.
- اختبارات `functions`: **88/88 ناجحة** عبر `node --test test/*.test.js`.
- لا يوجد اختبار حي لموفر OAuth أو Secret Manager؛ الاختبارات الحالية fake/in-memory ولا تثبت اتصالاً خارجياً.

## المطابقة مع الخطة

### مثبت وموجود في HEAD

- Registry وrelease evidence gates وProvider adapters التعريفية.
- HPKE و`sealInfo` الإصدار 2 الذي يضم UID والمشروع والمزود والاتصال والعملية.
- CAS/idempotency وrefresh lease مع عزل المستخدم/المشروع/الاتصال منطقياً.
- `_assertAccess` في Connection Manager أصبح async ويقبل `true` الحرفية فقط.
- مصدر عضوية خادمي يقرأ من Admin SDK، وFirestore Rules تمنع كتابة `projects/*` وBroker state من العميل.
- BrokerApi على Android يحمل `serverProjectId` في exchange/refresh/revoke/ack.

### فجوات مؤكدة ستُغلق في هذا الفرع

1. الخادم يستخدم اسم `projectId` داخلياً في core/store/manager، مع أن عقد M2a يطلب `serverProjectId` صراحةً في كل مفتاح idempotency/lease. سيُضاف الاسم الصريح مع توافق انتقالي للطلبات القديمة في الاختبارات، بينما callables تتطلب الاسم الجديد.
2. callables كانت تنقل القيمة الجديدة إلى `data.projectId` فقط؛ ستحتفظ بـ`serverProjectId` وتطبع alias داخلياً دون فقدان قيمة العقد.
3. عقد canonical سيقبل الاسم الصريح `serverProjectId` ويُبقي `projectId` كـalias انتقالـي.
4. Android كان يربط `DESTRUCTIVE` ضمنياً بـ`FULL_ACCESS`; لا يوجد grant مستقل للحذف. سيُضاف `deleteGranted` افتراضيه false إلى مخزن الصلاحيات، ويُمرر إلى تقييم Runtime وToolBridge مع اختبارات مستقلة.
5. Todoist ما زال بلا endpoint revoke في snapshot الحالي، لذلك لا يُعلن جاهزاً؛ اختبار revoke الحالي يثبت السلوك الصادق unsupported.

## الحدود

- لا يُعلن أي Provider جاهزاً تجارياً أو متصلاً حياً دون credentials وبيئة المزود الفعلية.
- M2b/M3/M5/M6 تحتاج عقوداً وبيئة إضافية؛ سيبقى تفعيل الإنتاج مغلقاً حتى اجتياز بواباتها.

## نتائج التنفيذ على فرع الإصلاح

- تم إدخال `serverProjectId` صراحةً في canonical/HPKE، idempotency، leases، rate limits، ack وrevoke، مع aliases متوافقة لاختبارات/بيانات الترحيل القديمة.
- تم توسيع مفتاح Connection Manager/Vault إلى `subjectUid + serverProjectId + providerId + connectionId` مع إبقاء أسماء السجلات القديمة للتحويل الآمن.
- تم فصل `deleteGranted` عن `FULL_ACCESS` في Android: التخزين، RuntimeManager، ToolBridge، حوار الموافقة وشاشتا Integrations/Details.
- اختبارات Node النهائية: **90/90 ناجحة**.
- `connector_lifecycle_static_scan.py`: **13/13 ناجحة**.
- `check_connector_drift.py`: مرّ، مع `catalog=34`, `docs=35`, `live=26`, و`known_drift=2` كما يعلن السكربت.
- Firestore rules gate: ناجحة.
- Provider evidence gate: ناجحة، **9 مزودين محجوبين و0 مفعّلين**؛ لا يوجد ادعاء اتصال حي.
- Gradle Android المحلي: **غير قابل للتشغيل** لأن Android SDK غير موجود في Sandbox (`ANDROID_SDK_UNAVAILABLE`). يلزم إثبات `:app:testDebugUnitTest` وinstrumentation من CI قبل إعلان Android مترجماً.
