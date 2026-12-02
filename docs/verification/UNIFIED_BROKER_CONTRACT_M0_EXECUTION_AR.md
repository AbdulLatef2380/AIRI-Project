# إغلاق M0 — عقد Provider Registry وConnection Manager

**الحالة:** مكتمل على مستوى المصدر واختبارات JVM/Node في هذه الدفعة.

## ما تم إغلاقه

- أصبح عقد `ProviderAdapterRegistry` versioned عبر `contractVersion = 1`، مع `adapterVersion` و`errorMapVersion` إلزاميين.
- أصبح كل عقد OAuth يصرّح صراحةً بـ authorization/token/refresh endpoints، وكل endpoint المصرّح به يجب أن يكون HTTPS. عقود legacy لا تُقبل إلا كعلامة `legacy-unverified:*` وتبقى غير مفعلة.
- بقي `clientAuthentication` وPKCE policy وredirect policy وtoken rotation policy جزءًا من العقد نفسه.
- بقي scope catalog مصدر صلاحيات typed (`READ`, `WRITE`, `DELETE`, `ADMIN`)؛ الطلبات غير المعلنة أو المنح الناقصة تُرفض ولا يحصل read على write ضمنيًا.
- أصبح revoke المدعوم يتطلب endpoint معلنًا، مع إبقاء `localClearAlways` وحقيقة أن فشل revoke عند المزود لا يمنع التنظيف المحلي.
- بقي `evidenceStatus` شرط التفعيل: `UNVERIFIED` و`DOCS_VERIFIED` لا يمكنهما الوصول إلى `enabledInRelease`.
- أصبح فشل health provider/network انتقالًا typed إلى `FAILED`/`ERROR` مع `safeCode=provider_unavailable`، دون تمرير raw provider error أو URL إلى snapshot.
- حُوّل عقد Android إلى projection توافقية versioned؛ لا يمكنها تفعيل adapter وحدها، ولا تحتوي token material ولا تنفذ HTTP. تبقى `isExecutable=false` حتى تأتي evidence من المسار المركزي.

## الربط المحفوظ

لم يتم إدخال `ConnectionManager` داخل `Generic Broker core`. يظل الـBroker مسؤولًا عن exchange/refresh/HPKE/idempotency، بينما يظل `ConnectionManager` مسؤولًا عن metadata lifecycle والعزل الكامل بمفتاح:

`airiUserId + projectId + providerId + connectionId`

ويظل `ConnectorRuntimeManager` و`ConnectorToolBridge` هما حاجز التنفيذ والإعلان: لا health فعلي = لا access handle ولا tool executable.

## الأدلة المحلية

- `node --test functions/test/*.test.js`: **53/53 PASS**.
- اختبار outage جديد يثبت أن exception المزود لا يظهر في lifecycle snapshot.
- `git diff --check`: PASS.
- `node --check` لملفات broker المعدلة: PASS.
- اختبار Android المضاف يثبت version/evidence gate للـprojection؛ بناء Android الكامل يحتاج Android SDK/CI كما هو موثق في خطة المشروع.

## حدود متعمدة

لم يتم تفعيل أي provider جديد، ولم تُخمن endpoints أو scopes لموصل غير موثق. لا يُعتبر أي provider `LIVE` بسبب وجود catalog entry أو token فقط؛ يلزم adapter فعلي وhealth evidence واختبار device/CI مستقل.
