# AIRI — مراجعة تصحيح معمارية M2 وعقد التفويض

**الفرع:** `main`  
**HEAD:** `b3985deeed8ea37cd0fd2c5af7d6602966185abc`  
**النطاق:** تحليل وتصميم فقط. لم تُعدّل ملفات الإنتاج، ولم تُنشأ Collections أو Rules، ولم تُنفذ Migration أو عملية نشر أو تفعيل Provider.

## القرار النهائي

أوافق على نتيجة التدقيق السابق: لا يوجد حالياً مصدر خادمي موثوق لملكية المشاريع وعضوية المستخدمين، ولا يجوز ربط `ConnectionManager` بالإنتاج. لكن التدقيق الثاني يضيف ثلاث فجوات تمنع اعتماد العقد الحالي حتى بعد إنشاء مصدر العضوية:

- `ConnectionManager._assertAccess()` يستدعي authorizer بصورة synchronous. إذا أعيدت `Promise.resolve(false)` فستكون الـPromise truthy وقد يمر التفويض خطأً.
- `BrokerApi.kt` لا يرسل `projectId` في exchange وrefresh، ولا يرسله في revoke وack. و`core.js` و`store.js` يبنيان idempotency وrefresh lease من UID/provider/connection فقط.
- عضوية المشروع ليست ملكية تلقائية لاعتماد الموصل. يجب أن يكون اتصال المستخدم شخصياً افتراضياً، ولا يتحول إلى اتصال مشترك إلا بسياسة مشاركة صريحة ومالك اعتماد معروف.

القرار المقترح هو توسيع العقد في مرحلتين منفصلتين. أولاً: تعريف هوية مشروع عالمية وعقد Wire project-aware، وتصحيح كل فحوص الوصول إلى asynchronous fail-closed. ثانياً: بعد اعتماد مصدر عضوية خادمي واحد، إضافة `AuthorizationContext` داخلي لا ينشئه Android، وربطه بـ`ConnectionManager` مع إعادة تحقق قبل كل أثر جانبي.

## 1. عقد هوية المشروع العالمي

المعرف الموجود حالياً في `WorkspaceRuntime.kt` هو:

```text
sessionId = UUID.randomUUID().toString().take(8)
```

ويُحفظ محلياً في `SharedPreferences` باسم `airi_workspace_sessions`. هذا المعرف مناسب كـ`localWorkspaceId`، لكنه ليس `serverProjectId` ولا tenant ID عالمياً.

العقد المقترح يفصل القيم التالية ولا يسمح باستبدال إحداها بالأخرى:

```text
localWorkspaceId : معرف محلي ثابت داخل تثبيت التطبيق
serverProjectId  : معرف مشروع خادمي يصدره الخادم فقط
authenticatedSubject : UID مستخرج من Firebase ID token بعد التحقق
connectionId     : معرف منطقي لاتصال داخل نطاق المشروع والمالك
providerId       : معرف الموصل
```

`localWorkspaceId` لا يثبت الملكية. و`serverProjectId` لا يثبت أن المستخدم عضو فيه. وFirebase UID يثبت subject فقط. و`connectionId` لا يثبت المشروع أو مالك الاعتماد إلا إذا تم حله خادمياً ضمن سجل الاتصال.

### تصحيح قراءة Product Kernel

يعرّف `docs/product/PRODUCT_KERNEL_CONTRACT.md` `WorkspaceRuntime.WorkspaceSession.sessionId` بأنه هوية المشروع داخل Product Kernel، ويربط `DurableTask.projectId` بهذه الجلسة، مع `ownerId` وعزل المهام والـartifacts محلياً. هذا عقد ملكية تشغيلية محلية متماسك، وليس دليلاً على ملكية خادمية أو عضوية Firebase. كما أن العقد نفسه يسمح بمهام legacy بلا `projectId` ويذكر أن التحقق الكامل على مستوى الجهاز ما زال معلقاً. لذلك يجب تفسير `projectId = sessionId` داخل هذا العقد على أنه alias محلي لـ`localWorkspaceId` إلى أن توجد عملية link موثوقة تصدر `serverProjectId`.

النتيجة لا تقلل من قيمة Product Kernel: فهو مصدر الحقيقة المحلي لدورة task/run/step/artifact، ويمنع إسقاط مهمة من مشروع محلي في مشروع محلي آخر. لكنه لا ينبغي أن يُمرر إلى Broker على أنه tenant identity، ولا ينبغي أن يتحول `ownerId` المحلي أو `sessionId` إلى claim خادمي دون تحقق مستقل.

### ربط مساحة محلية بمشروع سحابي

عند اعتماد التنفيذ لاحقاً، ينشئ callable خادمي مشروعاً جديداً ويصدر `serverProjectId` وعضوية مالك أولية من `request.auth.uid`. يحفظ Android mapping محلياً:

```text
localWorkspaceId -> serverProjectId
```

ولا يُسمح للعميل بإنشاء mapping يدعي ملكية مشروع قائم. عند فتح مساحة محلية قديمة، يمر التطبيق بعملية claim/link خادمية تتطلب Auth وتتحقق من وجود العضوية. إذا لم يوجد مشروع مقابل، تبقى المساحة محلية أو تُنشأ نسخة سحابية جديدة بعد تأكيد صريح؛ لا تُعاد تسمية `sessionId` القديم ليصبح دليلاً على مشروع خادمي.

### ترحيل الملفات والمهام والذاكرة والمعرفة والـartifacts

لا توجد Migration الآن، لكن العقد الآمن المستقبلي يجب أن يحافظ على الملكية بهذه الخطوات:

1. يجمّد snapshot محلياً مع `localWorkspaceId` وhash لكل ملف أو artifact.
2. ينشئ المشروع الخادمي أو يتحقق من عضوية المستخدم فيه عبر callable.
3. يرفع البيانات مع `serverProjectId` الذي أعاده الخادم، ولا يقبل project ID من payload المحلي كمرجع صلاحية.
4. يكتب provenance مزدوجاً مؤقتاً: `originLocalWorkspaceId` و`serverProjectId`، مع `createdBySubject` من Auth context.
5. يتحقق الخادم من hash والحجم والنوع ويجعل عملية الرفع idempotent؛ لا يحذف المحلي قبل تأكيد اكتمال النسخة الخادمية.
6. بعد التحقق، يحدد السجل حالة `migrated` ويترك local ID كمرجع تاريخي لا كهوية صلاحيات.

هذا تصميم ترحيل فقط، ولم يُنفذ ولم يغير المعرفات الحالية.

## 2. تصحيح authorizer غير المتزامن

الوضع الحالي في `functions/broker/connection-manager.js` هو تقريباً:

```js
_assertAccess(key, caller) {
  if (!this.authorize(key, caller)) throw new ConnectionManagerError(...)
}
```

وهذا غير صالح لقراءة Firestore أو أي repository asynchronous. `async authorize() { return false }` لا يعيد `false` إلى الشرط؛ بل يعيد Promise truthy.

### الخيار المفضل: async authorization داخل ConnectionManager

يجب أن يصبح العقد:

```js
async _assertAccess(key, caller) {
  const decision = await this.authorize(key, caller);
  if (decision !== true) {
    throw new ConnectionManagerError('connection_forbidden', 'Caller is not authorized for this connection');
  }
}
```

ثم يجب أن تستخدم كل العمليات `await this._assertAccess(...)` قبل القراءة الحساسة أو التغيير، بما فيها:

- `beginAuthorization`
- `completeAuthorization`
- `get`
- `healthCheck`
- `requireHealthy`
- `refreshIfNeeded`
- `revoke`
- `disconnect`

القرار لا يستخدم truthiness؛ يقبل `true` فقط. أي `false` أو `undefined` أو Promise مرفوضة أو exception في repository تصبح deny. ولا ينبغي ابتلاع exception ثم السماح بالمرور.

### خيار AuthorizationContext الداخلي

يمكن للـcallable بعد التحقق أن ينشئ كائناً داخلياً مثل:

```text
AuthorizationContext {
  subjectUid,
  serverProjectId,
  membershipRole,
  connectionOwnerUid,
  sharingPolicy,
  requestedAction,
  membershipVersion,
  expiresAt
}
```

لكن هذا السياق ليس بديلاً عن await. فائدته هي تمرير قرار خادمي منظم وتقليل إعادة parsing، وليس إعفاء `ConnectionManager` من التحقق. يجب أن ينشئه الخادم داخل الذاكرة بعد قراءة Auth وmembership وconnection records. لا يقبل Android `role` أو `ownerUid` أو `membershipVersion` كقيم موثوقة، ولا يرسل العميل كائناً يمكن cast إليه مباشرة.

الأفضل هو الجمع بين الخيارين: callable يتحقق أولاً ويصدر context داخلياً، ثم `ConnectionManager` يستدعي async authorizer أو policy verifier قبل كل عملية حساسة. ويمكن استخدام `membershipVersion` أو generation لملاحظة التغيير، لكن لا يجوز اعتبار context قديم صالحاً بعد الإلغاء دون سياسة expiry وإعادة تحقق.

### الاختبار الإلزامي

يجب إضافة اختبار صريح قبل أي تغيير إنتاجي:

```js
const manager = setup({ authorize: async () => false });
await assert.rejects(
  () => manager.get({ key, caller: trustedLookingCaller }),
  error => error.code === 'connection_forbidden'
);
```

ويجب أن يستخدم الاختبار `Promise.resolve(false)` تحديداً، إضافة إلى authorizer يرفض، وauthorizer يرمي exception، وauthorizer يتأخر ثم يعود false. الهدف إثبات أن Promise truthiness لا تفتح المسار.

## 3. هل Broker الحالي project-aware؟

**ConnectionManager project-aware على مستوى مفتاح الاتصال، لكن Generic Broker wire contract ليس project-aware كاملاً.** هذه نقطة مهمة.

`ConnectionManager` يتحقق من وجود `airiUserId` و`projectId` و`providerId` و`connectionId` ويحسب hash مركباً منها. لكن ذلك لا ينتقل إلى Generic Broker الحالي:

- `BrokerApi.exchange` يرسل `provider`, `operationId`, `connectionId`, code وdevice key، بلا `projectId`.
- `BrokerApi.refresh` يرسل provider/operation/connection/token/device key، بلا `projectId`.
- `revoke` يرسل provider/token/tokenTypeHint فقط، بلا connection أو project.
- `ack` يرسل operationId فقط.
- `core.js` يبني `sealInfo` من kind وUID وprovider وconnectionId وoperationId وfingerprint، ولا يضم projectId.
- `store.js` يبني operation identity من UID/provider/connectionId/operationId، وrefresh lease من hash UID/provider/connectionId.

لذلك لا يمكن الادعاء أن `connectionId` وحده يثبت المشروع. قد يقلل UID من cross-user collision، لكنه لا يمنع cross-project ambiguity إذا لم يكن project جزءاً من lookup وbinding.

### العقد المقترح لكل مرحلة

يجب أن يحمل السياق الخادمي أو request envelope، بعد اعتماد التنفيذ، هذه العلاقة:

```text
authenticatedSubject + serverProjectId + providerId + connectionId
```

ويُربط بها `operationId` و`devicePublicKey` وaction:

- **authorization begin:** يتحقق membership وconnection policy، ثم ينشئ record بالمفتاح الرباعي ويعيد session لا يحتوي أسراراً.
- **OAuth exchange:** يرسل client `serverProjectId` وconnectionId؛ الخادم لا يثق بهما قبل resolve، ويستخدم الرباعي في idempotency وHPKE binding.
- **refresh:** يكرر الرباعي نفسه ويستخدم lease hash يتضمن projectId، مع فحص ownership والسياسة قبل أخذ lease.
- **health:** لا يكتفي بـconnectionId؛ يحل record بالـcomposite key ويعيد التحقق من membership وconnection state.
- **execution:** يتطلب authorization handle مرتبطاً بالـkey hash وبالعملية وبالنطاق، مع check جديد قبل side effect.
- **revoke/disconnect:** يحمل connection reference أو operation context، ويعيد التحقق من المالك/سياسة المشاركة قبل remote revoke وlocal clear.
- **acknowledgement:** يحل operation record الذي يتضمن UID/project/provider/connection، ولا يقبل operationId وحده إلا إذا كان lookup الخادمي يعيد هذه المكونات ويتحقق منها.

يمكن أن يبقى `operationId` opaque للمستخدم، لكن يجب أن يكون record الخادمي مرتبطاً بالمفتاح الرباعي، وأن يرفض الخادم أي تعارض بين الحقول المقدمة والسجل.

## 4. ملكية الاتصال الشخصي مقابل الاتصال المشترك

الوضع الافتراضي المقترح هو:

```text
PERSONAL_USER_CONNECTION
ownerSubject = authenticatedSubject
sharingPolicy = PRIVATE
```

عضوية المستخدم في مشروع لا تمنحه تلقائياً استخدام OAuth credentials لشخص آخر. وإلا تحولت membership إلى قدرة على انتحال صاحب الحساب لدى GitHub أو Google أو أي provider.

أما الوضع الثاني فهو:

```text
PROJECT_SHARED_CONNECTION
ownerSubject = subject الذي أتم OAuth أو أنشأ الاتصال
sharingPolicy = صريحة ومحددة بالنطاق والدور
```

في هذا الوضع، يمكن لأعضاء محددين استخدام connection capability دون كشف token، بشرط أن يسجل المالك سياسة المشاركة وأن يسمح دور العضو والـconnector capability والـprovider scope بالعملية. يبقى OAuth provider subject وcredential owner منفصلين عن project owner.

يجب حفظ هذه العلاقات في سجل الاتصال الخادمي المستقبلي، لا في Android:

```text
serverProjectId
connectionId
ownerSubject
mode: PERSONAL_USER_CONNECTION | PROJECT_SHARED_CONNECTION
sharingPolicy
providerGrantedScopes
connectorCapability
state
membershipVersionAtGrant
```

### حالات التغيير

- تغيير عضوية المشروع لا يغير ownerSubject تلقائياً.
- إزالة عضو تمنع العمليات الجديدة لذلك العضو فور إعادة التحقق، حتى لو ظل الاتصال قائماً.
- إزالة المالك أو حذفه تتطلب سياسة صريحة: نقل ملكية بعد موافقة، أو revoke/clear؛ لا يجوز جعل الاتصال مجهول المالك.
- إلغاء الاتصال يوقف الاستخدام المحلي ويزيل/يعزل credential حسب storage mode، ثم يحاول provider revoke إن كان مدعوماً. الفشل في remote revoke لا يبرر إبقاء الاستخدام المحلي.
- الأجهزة المتعددة لا تنشئ مالكين متعددين. كل جهاز يستخدم subject والـconnection policy نفسيهما، مع DEVICE_HPKE موجه إلى مفتاح الجهاز المصرح به.
- `DEVICE_HPKE` يعني أن الخادم لا يحتفظ بالمفتاح السري الدائم ويُسلّم نتيجة مغلفة لجهاز مصرح؛ لا يعني أن الجهاز يملك صلاحية مشروع تلقائياً.
- `SERVER_VAULT` يعني أن الخادم يحتفظ بالسر داخل Secret Manager؛ لا يعني أن كل عضو يستطيع قراءته. كل استعمال يمر عبر membership وownership/sharing policy.

## 5. التفويض النهائي كتقاطع سياسات

الصلاحية الفعلية ليست `membership == true`. يجب أن تكون نتيجة تقاطع الشروط التالية:

```text
allow =
  active project membership role
  AND active connection ownership/sharing policy
  AND provider granted scopes cover requested action
  AND connector capability permits requested action
  AND approval requirement is satisfied
  AND connection state is usable
  AND authenticated subject matches the server-derived context
```

ويجب إعادة التحقق قبل كل side effect، خصوصاً قبل provider API mutation، إرسال رسالة، تعديل repository، refresh، أو إنشاء secret جديد. فحص بداية المهمة لا يكفي لمهمة طويلة.

إذا أزيلت العضوية أثناء تنفيذ مهمة، فهناك سباق. يجب أن تتحقق العملية من generation/version أو membership state مرة ثانية قبل الأثر الجانبي. إذا وقع الإلغاء أثناء provider call ولا يمكن إيقافه، تُسجل العملية ambiguous، ويمنع retry التلقائي غير الآمن، وتُجرى reconciliation لاحقة. لا يُعتبر نجاح request القديم تفويضاً للطلب التالي.

## 6. HPKE وVault

يجب توسيع `sealInfo` ليشمل `serverProjectId`، إضافة إلى UID/provider/connection/operation/fingerprint، في العقد المستقبلي. وبذلك يفشل فك النتيجة إذا استُخدمت نتيجة صحيحة لمشروع آخر.

يجب أن يكون hash المفتاح المركب في `ConnectionManager` وVault وoperation store متوافقاً مع:

```text
subjectUid + serverProjectId + providerId + connectionId
```

وتضاف `operationId` حيث يكون binding خاصاً بالعملية. لا يكفي تعديل Firestore membership مع ترك HPKE وleases على المفاتيح القديمة.

`DEVICE_HPKE` و`SERVER_VAULT` مساران تخزينيان مختلفان، ولا يجوز دمجهما أو استخدام أحدهما لتجاوز الآخر. في الأول، recipient device key جزء من authorization context؛ في الثاني، Vault IAM وrecord policy جزءان مستقلان من التفويض. لا توضع أسرار OAuth في Android أو في logs أو في membership document.

## 7. منع أنواع العزل المطلوبة

- **Cross-user:** اشتق UID من Firebase token فقط، وقارن UID بالسجل والـconnection owner/sharing policy. تجاهل أي UID في data payload.
- **Cross-project:** اجعل `serverProjectId` جزءاً من composite lookup وoperation/lease/HPKE/Vault binding، ولا تستخدم localWorkspaceId أو connectionId وحدهما.
- **Cross-connection:** احل connection record بالرباعي، وتحقق من provider والمشروع والمالك قبل كل operation.
- **IDOR:** لا تعيد record بمجرد document ID أو operationId؛ استخدم Auth subject وmembership وserver-side policy.
- **App Check confusion:** App Check يثبت أن الطلب جاء من تطبيق تابع لمشروع Firebase عند نجاح التحقق؛ لا يثبت عضوية المستخدم أو ملكية المشروع. التوثيق الرسمي يوصي بإلزام backend بالتحقق من App Check، ويمكن استعمال limited-use replay protection للنقاط الحساسة [1] [2].
- **Token confusion:** Firebase ID token يثبت subject بعد تحقق التوقيع والجمهور والمصدر والانتهاء، لكنه لا يثبت membership. عند Worker مخصص يجب تنفيذ تحقق JWT كاملاً وتدوير مفاتيح Firebase حسب Cache-Control [3].

## 8. تصميمان مستقلان للاستضافة بميزانية صفر

### A. Firebase Backend — التصميم المفضل لـM2

يبقى Firebase Auth للهوية، وFirestore لمصدر العضوية والاتصال metadata، وCallable Functions Gen 2 لطبقة التفويض وBroker. يستخدم Android callable SDK الذي يرفق Auth وApp Check عند توفرهما، وتتحقق الدالة من `request.auth` ثم تقرأ membership والconnection records قبل استدعاء manager [4].

التطوير والاختبارات يمكن أن تبقى على Emulator Suite وSpark حيثما كانت الخدمة متاحة. لكن نشر Cloud Functions يتطلب Blaze وفق التوثيق الرسمي [5]. Spark لا يحقق مساراً حياً لـcallable production أو Secret Manager. Blaze pay-as-you-go يضم حصصاً مجانية، لكن وجود حد مجاني لا يساوي ضمان فاتورة صفرية؛ يجب إضافة budget alerts، وحصر instances، ومراقبة egress وSecret Manager وCloud Build.

هذا التصميم يحتاج تغييرات أقل لأنه يعيد استخدام Firebase Auth وAdmin SDK وFirestore repository الموجودين، ويترك HPKE وVault وConnectionManager في Node. عيبه الرئيسي هو الحاجة إلى billing للنشر واختبارات Secret Manager الحية.

### B. Cloudflare Backend مع إبقاء Firebase Auth

يمكن نظرياً إبقاء Firebase Auth وإرسال ID token إلى Worker. يجب على Worker التحقق من RS256 و`kid` و`aud` و`iss` و`sub` و`exp` و`iat` والتوقيع، مع caching صحيح للمفاتيح [3]. ويمكن التحقق من App Check أيضاً، لكن ذلك يتطلب تنفيذ JWKS والتحقق من issuer/audience/expiry، أو استخدام verifier متوافق؛ نجاح App Check لا يضيف membership [2].

يمكن استخدام D1 لمخزن membership العلائقي، وSQLite-backed Durable Object لكل مشروع أو اتصال لتنسيق refresh locks وCAS وidempotency. Durable Objects متاحة فعلاً على Workers Free، خلاف الانطباع السابق: توثق Cloudflare حدوداً مجانية قدرها 100,000 request/day و13,000 GB-s/day و5M rows read/day و100K rows written/day و5GB storage، ومع تجاوز حد من هذه الحدود تفشل العمليات من نوعه [6]. كما تعرض limits المجانية 100 classes و8MB للـkey/value و30 ثانية CPU افتراضية و6 outgoing connections/request [7].

لكن هذا الخيار يتطلب بناء verifier وApp Check boundary وD1 schema وDO routing وsecret storage وrotation وrefresh locks وaudit وrate limiting، إضافة إلى نقل منطق callable protocol أو استبداله. KV غير مناسب لمصدر عضوية يتطلب immediate consistency لأنه eventually consistent؛ ويمكن استعمال DO أو D1 بدلاً منه. كما يجب حل حماية OAuth secrets: لا توضع في D1 غير المشفر أو Worker source، ويحتاج التصميم إلى Workers Secrets أو Vault خارجي مع سياسة تدوير واختبار استعادة.

### المقارنة

| المعيار | Firebase Backend | Cloudflare Backend مع Firebase Auth |
|---|---|---|
| الأمان في AIRI الحالي | أعلى عملياً لأن Auth/Admin/Firestore وcallables موجودة | قابل للتنفيذ لكن يتطلب بناء verifier وApp Check وmembership boundary من الصفر |
| مقدار التغيير | محدود: membership repository، callable authorization، wire contract، async manager | كبير: Worker gateway، token/App Check verification، D1/DO schema، secret lifecycle، بروتوكول جديد |
| التعقيد التشغيلي | متوسط، مع اعتماد Blaze وIAM/Secret Manager | مرتفع، مع نظامين للهوية والبيانات والأسرار |
| المسار المجاني | Emulator/Spark للاختبار؛ production functions تحتاج Blaze | Workers Free وD1/SQLite DO متاحون بحدود، لكن الأسرار والمراقبة والتكامل ليست مجانية بالضرورة |
| التوسع | Firestore وFunctions مناسبين لنمو تدريجي مع قواعد وفوترة | DO ممتاز للـCAS والـlocks لكل tenant، وD1 مناسب للاستعلامات العلائقية |
| مخاطر التشغيل | billing blocker وIAM وقراءة Rules/queries | token/App Check verifier، consistency، secret rotation، dual-platform drift |

**الاختيار:** Firebase Backend هو الخيار الأفضل والأقل خطراً لـM2. Cloudflare Durable Objects لم تعد مستبعدة بسبب عدم توفرها مجاناً، لكنها تظل خياراً مستقبلياً لا مساراً أقل تغييراً.

## 9. مجموعة التغييرات الدنيا بعد اعتماد التصميم

هذه ليست تغييرات منفذة؛ هي ترتيب تنفيذي مقترح:

1. اعتماد عقد identifiers الأربعة وسياسة project lifecycle وconnection ownership.
2. اعتماد مصدر عضوية خادمي واحد ومخطط connection metadata؛ عدم إنشاء أي منه قبل اعتماد المخطط.
3. تصحيح `ConnectionManager` إلى async fail-closed، وإضافة اختبار `Promise.resolve(false)`.
4. توسيع `BrokerApi` والـcallable payloads والـoperation store والـrefresh lease وHPKE binding ليشمل `serverProjectId` وconnection reference حيث يلزم.
5. تنفيذ membership/connection repository وRules وcallables الإدارة في تغيير مستقل، مع عدم قبول client-written owner/role.
6. تنفيذ callable Broker الذي يبني AuthorizationContext داخلياً ويتحقق من العضوية والملكية والنطاق والـcapability والapproval والhealth.
7. إضافة اختبارات cross-user/cross-project/cross-connection، إزالة العضوية أثناء مهمة، personal/shared connection، multi-device، DEVICE_HPKE وSERVER_VAULT، وApp Check/Auth failures.
8. تشغيل كل ذلك على Emulator؛ ثم فقط بعد توفير Blaze وIAM وبيانات اختبار مصرح بها إجراء اختبار حي محدود.
9. إبقاء GitHub والموصلات مغلقة حتى اعتماد wire contract واختبار provider lifecycle.

## 10. حالات الاختبار الحاسمة

بالإضافة إلى اختبارات التدقيق السابق، يجب إثبات الآتي:

- `Promise.resolve(false)` و`async () => false` لا يسمحان بقراءة أو إنشاء أو refresh أو revoke.
- authorizer المتأخر لا يسمح بالمرور قبل اكتمال القرار.
- authorizer exception وrepository timeout يتحولان إلى deny، لا allow.
- تغيير `projectId` مع بقاء `connectionId` يرفض lookup وHPKE وlease.
- تغيير `connectionId` مع بقاء المشروع يرفض الوصول إلى اتصال آخر.
- operationId صحيح لمستخدم آخر أو مشروع آخر لا ينجح في ack أو replay.
- عضو مشروع لا يستخدم personal connection لعضو آخر.
- shared connection يرفض العضو بعد revoke membership أو بعد إزالة sharing policy.
- removal أثناء refresh أو provider mutation يمنع retry غير الآمن ويسجل الحالة ambiguous.
- worker أو callable يقبل Auth UID المستخرج من token فقط، ويرفض UID/role/owner المرسل في body.
- App Check صحيح مع membership مفقودة يرفض؛ membership صحيحة مع App Check مفقودة ترفض وفق سياسة endpoint.
- DEVICE_HPKE لا يفك على جهاز غير recipient، وSERVER_VAULT لا يقرأه عضو بلا sharing policy.

## الإجابات المباشرة

1. **عقد هوية المشروع العالمي:** `serverProjectId` خادمي، منفصل عن `localWorkspaceId` وUID و`connectionId`.
2. **العلاقة المحلية/السحابية:** mapping محلي لا يمنح صلاحية؛ الربط والـmigration يقررهما callable خادمي مع provenance وhash.
3. **authorizer الصحيح:** async مع `await` وقبول `true` فقط، مع context داخلي خادمي كتحسين لا كبديل عن إعادة التحقق.
4. **هل Broker project-aware؟** ConnectionManager نعم جزئياً، Generic Broker الحالي لا؛ يحتاج wire contract وتخزين leases/operations project-aware.
5. **الحفاظ على شخصية المستخدم:** personal connection افتراضي، وshared connection سياسة صريحة لا تمنح credential ownership للأعضاء تلقائياً.
6. **منع cross-access:** composite keys وAuth-derived subject وmembership/ownership/policy checks قبل كل side effect.
7. **سحب الصلاحية:** إعادة تحقق قبل الأثر الجانبي، membership generation/revocation، منع retry بعد revoke، وسياسة واضحة للاتصالات القائمة.
8. **HPKE وVault:** إضافة project binding إلى sealInfo والمفاتيح؛ إبقاء DEVICE_HPKE وSERVER_VAULT مسارين منفصلين مع authorization مشترك.
9. **أفضل Backend مجاني وآمن:** Firebase لمسار M2 بسبب أقل تغيير؛ Cloudflare Free viable تقنياً مع D1/SQLite Durable Objects لكنه أعلى تعقيداً وليس migration-free.
10. **أقل تغييرات M2:** async manager، global identity contract، project-aware wire/store/HPKE، مصدر membership واحد، callable authorization، personal/shared policy، ثم اختبارات العزل قبل أي نشر.

## المراجع الرسمية

[1]: https://firebase.google.com/docs/app-check/custom-resource-backend "Verify Firebase App Check tokens from a custom backend"
[2]: https://firebase.google.com/docs/functions/callable "Firebase callable functions and App Check"
[3]: https://firebase.google.com/docs/auth/admin/verify-id-tokens "Verify Firebase ID tokens"
[4]: https://firebase.google.com/docs/firestore/security/rules-conditions "Firestore Security Rules authorization conditions"
[5]: https://firebase.google.com/docs/functions/get-started "Deploy Cloud Functions for Firebase"
[6]: https://developers.cloudflare.com/durable-objects/platform/pricing/ "Durable Objects pricing and Free plan limits"
[7]: https://developers.cloudflare.com/durable-objects/platform/limits/ "Durable Objects platform limits"
[8]: https://developers.cloudflare.com/workers/platform/storage-options/ "Cloudflare Workers storage and database options"
[9]: https://firebase.google.com/pricing "Firebase pricing plans"
[10]: https://firebase.google.com/docs/firestore/quotas "Cloud Firestore quotas and limits"
