# AIRI Unified Integration Broker — مراجعة معمارية وتصنيف الموصلات

**التاريخ:** 2026-12-02  
**الحالة:** مراجعة واستطلاع فقط؛ لم تُعدّل ملفات التنفيذ ولم تُنشأ Adapters جديدة.

## النتيجة المعمارية

يصلح `functions/broker` الحالي كنواة أمنية مشتركة لطبقة **confidential OAuth code exchange**، لكنه ليس بعدُ Unified Integration Broker مكتملًا. النواة الحالية قوية في التحقق من Firebase Auth وApp Check، وربط العملية بالمستخدم والموصل والاتصال، وidempotency، وrefresh leases، وrate limiting، وHPKE one-shot delivery، ومنع تسرب الأسرار إلى السجلات. لكنها لا تملك Registry غنيًا بعقود المزودين، ولا Connection Manager دائمًا، ولا Server-side Token Vault، ولا scope validation موحّدًا، ولا lifecycle health contract قابلًا للتنفيذ.

التوصية هي عدم إعادة كتابة Generic Broker. يجب إبقاؤه طبقة نقل آمنة، ثم إضافة طبقات مستقلة فوقه تدريجيًا:

1. **Provider Adapter Registry** يصف العقد الموثق لكل مزود.
2. **Connection Manager** يملك دورة حياة الاتصال وعزله.
3. **Token Material Policy** تفصل HPKE عن Vault وتحدد مكان كل نوع من الرموز.
4. **Health/Lifecycle Runner** لا يعلن `Connected` قبل فحص فعلي للصلاحيات.
5. **Capability/Permission Gate** يربط read وwrite وdelete بطبقة التنفيذ، لا بالواجهة وحدها.

## أرقام المصدر الحالي

المصدر الحالي في `ConnectorDefinition.kt` يحتوي **34 سطح موصل**، وليس 43. هذا هو العدد الذي يجب استخدامه في التقارير والتنفيذ حتى يتغير المصدر نفسه.

التصنيف المستهدف المبني على تعريفات AIRI الحالية ومراجعة وثائق المزودين هو:

- **8 أسطح Google خاصة بمسار Google:** Gmail وCalendar وDrive وDocs وSheets وContacts وTasks وMeet. Google ليس مجرد PKCE عام؛ يجب الحفاظ على Google Identity وGoogle Data Consent ونمذجة scopes الحساسة والمراجعة والـincremental consent.
- **6 أسطح Microsoft خاصة بمسار Microsoft Graph:** Outlook وCalendar وOneDrive وTeams وSharePoint وTo Do. مسار public-client PKCE ممكن للتفويض المفوّض، لكن Microsoft Graph وtenant/account rules وapp-only permissions تجعل Adapter Microsoft متخصصًا.
- **1 GitHub يحتاج Backend خاصًا:** يجب الفصل بين OAuth App وGitHub App وinstallation token وuser-to-server token. GitHub لا ينبغي إسقاطه على Generic OAuth Adapter بسيط.
- **6 يمكنها استخدام direct PKCE في المسار المستهدف:** GitLab وLinear وSlack وDropbox وAirtable وZoom. هذا لا يعني أن تكاملها الحالي سليم؛ فبعضها ما زال موصوفًا في الكتالوج كـAPI key أو PAT، وبعض مواصفات redirect/refresh لم تثبت على جهاز حقيقي.
- **10 تحتاج confidential broker أو Backend وسيطًا:** Box وAsana وTodoist وFigma وJira وTrello وClickUp وMonday وCanva وZapier. الأربعة الأولى لها أثر مباشر في الكود الحالي؛ الباقي ما زال catalog/contract أو محكومًا بسياسة release.
- **2 API key أو Bot/Webhook-style:** Discord وTelegram. هذه لا تحتاج OAuth Broker لمجرد أنها موصلات خارجية، لكنها تحتاج Vault/Connection Manager وفحص صلاحيات مستقل.
- **1 MCP/configuration وليس OAuth Broker:** Notion في المسار الحالي `notion_mcp` ويجب ألا يُصنّف OAuth عاديًا قبل أن يثبت مسار dynamic client registration أو مسار MCP authorization.

إجمالي التصنيف: **8 + 6 + 1 + 6 + 10 + 2 + 1 = 34**. عدد الموصلات التي تحتاج Broker فعليًا في الخطة الحالية هو **10 أسطح**، مع ملاحظة أن GitHub يحتاج Backend متخصصًا فوق أو بجانب طبقة Broker، وGoogle/Microsoft يحتاجان Adapters متخصصة لا Generic Provider Entry فقط. عدد direct PKCE العام هو **6**، مع بقاء Google وMicrosoft في فئة provider-specific.

## تقييم `functions/broker`

### ما هو صالح كنواة مشتركة

`core.js` يحقق أساسًا جيدًا: لا يحتفظ بالـaccess أوrefresh tokens، يتحقق من provider allow-list، يثبت `uid` من Firebase Auth، يتطلب App Check، يتحقق من `connectionId` و`operationId` وdevice public key، يطبق rate limits، ويستخدم idempotency وrefresh lease. كما أن `canonical.js` يربط HPKE بالـuser/provider/connection/operation/fingerprint، وهذا يمنع إعادة استخدام النتيجة في سياق آخر.

`store.js` يحتفظ فقط بحالة مؤقتة ونتيجة HPKE مغلقة وleases وrate counters مع TTL. `callables.js` يفصل exchange وrefresh وrevoke وack ويحقن الأسرار من Firebase Secret Manager بدل APK أو BuildConfig. هذه أجزاء مشتركة قابلة لإعادة الاستخدام ولا ينبغي نسخها إلى Broker مستقل لكل مزود.

اختبارات Node الحالية تثبت عددًا مهمًا من خصائص النواة: HPKE round trip ورفض العبث والمفتاح أو info الخاطئ، منع replay بين المستخدمين، idempotent replay، refresh lease، الفشل المؤقت، رفض invalid grant، وسلامة السجلات. لكنها لا تثبت interop بين Node وTink على جهاز Android، ولا دورة lifecycle حقيقية لأي مزود.

### ما يمنع اعتبارها Unified Broker مكتملًا

- تعريف `PROVIDERS` حاليًا يحتوي endpoints وclientAuth وPKCE وبعض rotation flags، لكنه لا يحتوي authorization endpoint أو scope schema أو validator أو health contract أو error map لكل مزود.
- كل entries الحالية تقريبًا `docsChecked: false`. لذلك لا يجوز تفعيلها في الإنتاج باعتبارها موثقة.
- `core.js` يرسل طلبات token عامة ويحوّل الأخطاء إلى vocabulary محدودة. هذا جيد كحد أمني، لكنه غير كافٍ لتمييز حالات مثل `reauthorization_required` و`scope_insufficient` و`tenant_not_supported` و`provider_outage` و`refresh_token_rotated`.
- revoke عام ويفترض contract قريبًا من RFC 7009، بينما Figma وAtlassian لا يقدمان في الوثائق التي راجعناها endpoint client-callable موثقًا، وBox يوثق revoke للـaccess token دون ضمان واضح لعائلة refresh tokens، وMicrosoft يوثق logout لا revocation token.
- لا توجد Connection Records دائمة تثبت owner/user/project/provider/connection، ولا unique constraint تمنع ربط سجل مستخدم بآخر، ولا record مستقل للـgranted scopes وhealth state وlast error وreauth state.
- لا يوجد Vault server-side. هذا مقصود حاليًا، لكنه يعني أن Broker لا يستطيع تنفيذ server-side opaque connection ID أو background jobs أو webhooks من دون إعادة تصميم إضافية.
- فحص الصحة موجود في طبقات Android لبعض الموصلات، لكنه ليس عقدًا موحدًا في Registry ولا شرطًا خادميًا عامًا قبل إعلان Connected.

## Provider Adapter Registry المقترح

لا يكفي تسجيل اسم المزود. كل Entry يجب أن يطبّق عقدًا versioned مشابهًا للآتي:

```text
ProviderAdapterSpec {
  providerId
  adapterVersion
  authorizationEndpoint
  tokenEndpoint
  refreshEndpoint?
  revocationEndpoint?
  clientAuthentication: NONE | BODY | BASIC | PRIVATE_KEY_JWT | PROVIDER_SPECIFIC
  pkce: REQUIRED_S256 | OPTIONAL_S256 | UNSUPPORTED | UNVERIFIED
  redirectPolicy
  authorizationParameters
  scopeCatalog: scopes with read/write/delete/admin classification
  scopeValidator(requested, granted, action)
  tokenPolicy: accessExpiry, refreshExpiry, rotation, reuseWindow
  errorMapper(status, providerError)
  healthCheck: authenticated probe + required minimum scope
  revokeSemantics
  rateLimitPolicy
  officialDocs[]
  evidenceStatus: VERIFIED | DEVICE_VERIFIED | UNVERIFIED | BLOCKED
}
```

`evidenceStatus` شرط تشغيل، وليس معلومات وصفية. لا يمكن أن ينتقل Adapter إلى `ENABLED` إلا إذا كانت endpoints وscopes وrefresh/revoke/error/health موثقة، ونجحت اختبارات lifecycle، ونجح فحص credential حقيقي في sandbox أو جهاز اختبار.

يجب أن يكون scope model مستقلًا عن النصوص المعروضة في UI. مثلًا Asana يفرق صراحة بين `read` و`write` و`delete`؛ وجود write لا يمنح read تلقائيًا. Microsoft يفرق delegated permissions عن application permissions. GitHub App يفرق app permissions عن installation repository selection وعن صلاحيات المستخدم. Google يفرق scopes حساسة ومقيدة ويتطلب incremental authorization. هذه الفروق يجب أن تصل إلى `ConnectorAgentAction.requiredOAuthScopes` وإلى `ConnectorRuntimeManager`.

## Connection Manager والعزل متعدد المستأجرين

المفتاح المنطقي الموحد يجب أن يكون:

```text
ConnectionKey {
  airiUserId
  projectId
  providerId
  connectionId
}
```

ولا يجوز الاكتفاء بـ`uid + provider`؛ GitHub يثبت بالفعل أن المشروع جزء من حدود العزل، كما يظهر في `GithubSessionStore` الذي hashes project ID ويعيد فحصه عند القراءة. يجب تعميم المبدأ على جميع المزودين.

Connection Record المقترح لا يحتوي token plaintext إذا كان الاتصال HPKE-only. يحتوي على owner binding، provider، project، connection ID، auth mode، granted scopes، requested profile، lifecycle state، health state، timestamps، token storage mode، last safe error، وversion. أي قراءة أو تحديث أو revoke يجب أن يستخدم شرطًا مركبًا على كل الحقول الأربعة، مع transaction وaudit-safe event.

حالات دورة الحياة المقترحة هي: `DISCONNECTED`, `AUTHORIZING`, `CONNECTED_UNVERIFIED`, `HEALTHY`, `DEGRADED`, `EXPIRED`, `REAUTH_REQUIRED`, `REVOKED`, `ERROR`, `DISCONNECTING`. لا يجوز اعتبار OAuth callback ناجحًا مساويًا لـ`HEALTHY`.

## HPKE مقابل Server-side Token Vault

### HPKE one-shot delivery

النموذج الحالي مناسب عندما يكون الهدف أن ينفذ Android الاتصال باسم المستخدم، وأن لا يحتفظ الخادم credential دائمًا. الخادم يستبدل code أو refresh token ثم يغلق النتيجة إلى device public key لمرة واحدة. ميزته تقليل أثر اختراق Firestore أو الخادم؛ عيبه أن crash بين استجابة المزود و`store.complete` قد يفقد token الدوار، وأن الخادم لا يستطيع تنفيذ jobs أو webhooks لاحقة.

يستخدم HPKE في direct client flows أو عندما يكون token ownership على الجهاز مقصودًا. يجب إكمال RFC 9180/Tink interop على جهاز حقيقي قبل تفعيل أي مزود.

### Server-side opaque connection/token vault

يستخدم عندما يحتاج AIRI إلى background execution أو webhooks أو durable agent tasks أو تنفيذ من أكثر من جهاز. التطبيق لا يستلم token؛ يحصل على opaque `connectionId`، والخادم يفك token داخل adapter ثم ينفذ API call. هذا يتطلب تشفيرًا خادميًا قويًا، KMS/Secret Manager أو envelope encryption، access policy داخلية، audit، rotation، deletion، وtransaction-safe refresh.

لا ينبغي تحويل كل الموصلات إلى Vault دفعة واحدة. ابدأ بمسار اختياري `tokenStorageMode = DEVICE_HPKE | SERVER_VAULT` داخل Connection Manager، مع منع خلط token من اتصال أو user أو project آخر. GitHub App installation credentials وwebhook secrets غالبًا مرشحان لـVault؛ personal user token الذي يجب أن يبقى على الجهاز يمكن أن يظل HPKE.

## الربط مع طبقات Android الحالية

- `ConnectorAuthorizationManager` يجب أن يبقى boundary واحدًا لبدء authorization، state، callback، scope snapshot، ثم يستدعي `ConnectionManager.completeAuthorization` بدل توزيع lifecycle على فروع Google/Dropbox/Box/Broker.
- `ConnectorRuntimeManager` يطبق enforcement الحالي بشكل جيد: action declaration، access profile، provider scope coverage، approval gate، durable ledger للكتابة، health check قبل التنفيذ، ومنع retry العشوائي للعمليات ذات side effects. يجب أن يقرأ connection state من مدير موحد لا من flags متفرقة.
- `ConnectorBootstrap` يظل مكان التسجيل، لكن التسجيل يجب أن يجمع `ConnectorDefinition + ProviderAdapterSpec + runtime adapter + health contract`، وأن يرفض registration إذا كانت الأدلة ناقصة بدل تسجيل connector phantom.
- `ConnectorToolBridge` يملك projection مناسبًا لإخفاء الأدوات غير الصحية وغير الممنوحة. يجب الحفاظ على ذلك، مع جعل projection يعرض سببًا ثابتًا مثل `scope_missing` أو `reauth_required` دون كشف token أو raw provider error.
- `ConnectorAuthorizationManager` حاليًا يفرض PKCE مركزيًا مع exemptions لـBox وبعض Broker providers. هذا يجب أن يتحول إلى capability موثقة في Registry، لا إلى قائمة استثناءات يدوية.

## ملاحظات موثقة على المزودين

- **Google:** authorization هو `https://accounts.google.com/o/oauth2/v2/auth`، وtoken هو `https://oauth2.googleapis.com/token`، وrevoke هو `https://oauth2.googleapis.com/revoke`. Native/desktop يستخدم PKCE، بينما web server يحتاج confidential credentials. refresh token قد يبطل بسبب revocation أو عدم الاستخدام أو testing-mode expiry أو policy، وscopes المقيّدة مثل Gmail/Drive قد تتطلب verification/security assessment. [1] [2] [3]
- **Microsoft:** authorize وtoken هما `https://login.microsoftonline.com/{tenant}/oauth2/v2.0/authorize` و`/token`. public native clients تستخدم PKCE ولا يجوز وضع secret فيها؛ confidential clients تستخدم secret أو certificate. delegated وapplication permissions نموذجان مختلفان، و`logout` ليس revocation موثقًا للرمز. [4] [5] [6]
- **GitHub:** OAuth Apps وGitHub Apps مختلفان. GitHub App installation token مدته الموثقة ساعة تقريبًا، وuser access/refresh tokens قد تكون short-lived مع refresh rotation حسب الإعداد. يجب فصل app permissions وinstallation repositories وuser permissions، وعدم اختزال GitHub إلى PAT أو Generic OAuth. [7] [8] [9]
- **Box:** التبادل والتجديد الموثقان يحتاجان client secret، وaccess token مدته 60 دقيقة تقريبًا، وrefresh token single-use مع استبدال. PKCE غير موثق في صفحات Box التي راجعناها، ولذلك Box confidential broker وليس direct PKCE. [10] [11] [12]
- **Asana:** token exchange موثق مع client secret، وPKCE مطلوب لتدفقات native/localhost لكنه لا يلغي متطلب السر في الوثائق الحالية. scopes مستقلة للـread/write/delete، وrevoke يقبل refresh token، وtoken introspection متاح عبر `/token_info`. [13] [14]
- **Figma:** يدعم PKCE كطبقة موصى بها، لكن token exchange وrefresh موثقان مع HTTP Basic client authentication. access token افتراضيًا طويل نسبيًا، والـrefresh يجعل access token السابق غير صالح، ولا يوجد revoke endpoint موثق في الصفحات التي راجعناها. [15] [16]
- **Atlassian/Jira:** 3LO موثق عبر `auth.atlassian.com` مع client secret وrefresh rotation و`accessible-resources` لاكتشاف cloudId. PKCE وclient revocation endpoint غير موثقين في صفحات 3LO التي راجعناها، لذلك Jira confidential adapter متخصص. [17] [18] [19]
- **Dropbox:** يدعم public clients مع PKCE S256، و`token_access_type=offline`، وrefresh token، وrevoke موثق عبر `/2/auth/token/revoke`. يجب عدم hard-code مدة access أو refresh token؛ استخدم response وprovider errors. [20] [21]

## فجوات يجب إغلاقها قبل التوسع

1. تصحيح تضارب المصدر: Android يعلن Asana وTodoist وFigma في مواضع كـPAT/API، بينما المسار المستهدف Broker. يجب أن يكون `ConnectorAuthStrategy` مشتقًا من Registry لا من قوائم متفرقة.
2. استكمال `ProviderAdapterSpec` بعقود authorize وscope وhealth وerror وrevoke، وتعيين `docsChecked` من الأدلة لا من الذاكرة.
3. إضافة Connection Manager دائم بعزل user/project/provider/connection.
4. إضافة server-side Vault اختياري مع envelope encryption وعدم إعادة token إلى العميل في وضع Vault.
5. تعريف health check لكل Adapter، مع minimum safe read، ونتيجة `HEALTHY/DEGRADED/REAUTH_REQUIRED`.
6. إضافة lifecycle tests لكل مزود: exchange، refresh، rotated refresh، expired، revoked، wrong scope، provider outage، timeout، crash recovery، revoke، وdisconnect.
7. اختبار HPKE interop بين Node وAndroid Tink فعليًا، ثم اختبار App Check/Auth/callable headers على deployment.
8. نقل permission enforcement إلى action contract موحد، مع read/write/delete منفصلة، وعدم اعتبار UI visibility authorization.
9. إضافة tests تثبت أن tool bridge لا يكشف action إلا عند اتصال صحي ومجموعة scopes مناسبة أو approval continuation صحيح.
10. توحيد رسائل الفشل للمستخدم بالعربية والإنجليزية مع stable reason codes، وعدم عرض raw provider errors أو URLs أو descriptions.

## صفر ميزانية: Firebase أم Cloudflare Workers؟

البنية الحالية تعتمد Firebase callable functions وFirestore وApp Check وSecret Manager. Firebase يعرض Spark كخطة no-cost لبعض المنتجات، لكن صفحة التسعير الحالية تضع Cloud Functions ضمن Blaze مع حصص no-cost على الخطة المدفوعة، وتضع Firestore على حصص يومية محددة مثل 20 ألف write و50 ألف read و20 ألف delete يوميًا في Standard edition. لذلك يجب اعتبار “صفر تكلفة” مشروطًا بحجم الاستخدام وبمتطلبات الحساب والفوترة، وليس وعدًا بأن كل مسار Functions يعمل دائمًا على Spark. [22]

Cloudflare Workers مناسب تقنيًا لطبقة token exchange stateless ولـedge health probes. الخطة المجانية الحالية تتضمن حدًا يوميًا للطلبات، بينما الخطة المدفوعة تبدأ برسوم حساب شهرية وتضيف Durable Objects/KV حسب الاستعمال. لكنه لا يزيل الحاجة إلى مخزن أسرار دائم وقاعدة connection records وموثوقية refresh locking. نقل AIRI إلى Workers الآن سيضيف migration risk في App Check وFirebase Auth وFirestore rules وHPKE/callback contracts، لذلك لا أوصي به قبل إكمال العقود والاختبارات في Firebase. [23]

الخيار العملي الأقل مخاطرة هو إبقاء Firebase Broker، استخدام Secret Manager، تقليل Firestore إلى operation state وconnection metadata المشفرة، وعدم إضافة Vault إلا عند وجود use case واضح مثل background jobs أو webhooks. يجب قياس invocations وFirestore reads/writes وegress قبل تقدير تكلفة شهرية فعلية.

## خطة توسع حتى 100+ موصل

**المرحلة 0 — تثبيت العقد:** تجميد `ProviderAdapterSpec` و`ConnectionKey` وlifecycle states وerror vocabulary وscope model. لا تفعيل جديد.

**المرحلة 1 — إثبات Adapter واحد:** إكمال Box أو Asana من docs إلى device test، مع exchange/refresh rotation/revoke/health/scope/error/lost-response tests. لا يمر Adapter آخر قبل نجاح بوابة الأدلة.

**المرحلة 2 — توحيد المسارات الحالية:** ربط `ConnectorAuthorizationManager` و`ConnectorRuntimeManager` و`ConnectorBootstrap` و`ConnectorToolBridge` بRegistry وConnection Manager، مع الإبقاء على adapters الحالية وعدم إعادة كتابتها إلا عند تعارض العقد.

**المرحلة 3 — مجموعات مزودين:** Microsoft Graph وGoogle في adapters متخصصة تشترك في lifecycle engine لكن لا تشترك في scope assumptions. GitHub يبقى Backend خاصًا مع نفس Connection Manager.

**المرحلة 4 — Vault اختياري:** إضافة server-side opaque connections للـbackground/webhook use cases فقط، مع KMS/Secret Manager وrotation locks وaudit.

**المرحلة 5 — التوسع:** لكل موصل ملف evidence وcontract واختبارات lifecycle وhealth probe وcapability matrix. اجعل إضافة موصل جديد data-plus-adapter، لا تعديلًا في core. عند تجاوز 100 موصل، يجب أن تكون CI gate آلية: missing docs، scope mismatch، health absent، revoke unknown، أو tests missing تمنع التسجيل في release.

## **References**

[1]: https://developers.google.com/identity/protocols/oauth2 "Google OAuth 2.0 overview"
[2]: https://developers.google.com/identity/protocols/oauth2/native-app "Google OAuth for installed applications"
[3]: https://developers.google.com/identity/protocols/oauth2/web-server "Google OAuth web-server applications"
[4]: https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-auth-code-flow "Microsoft identity platform authorization code flow"
[5]: https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-client-creds-grant-flow "Microsoft identity platform client credentials flow"
[6]: https://learn.microsoft.com/en-us/graph/permissions-overview "Microsoft Graph permissions overview"
[7]: https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps "GitHub OAuth Apps authorization"
[8]: https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/authenticating-as-a-github-app-installation "GitHub App installation authentication"
[9]: https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/refreshing-user-access-tokens "GitHub App user token refresh"
[10]: https://developer.box.com/guides/authentication/oauth2/ "Box OAuth 2.0 guide"
[11]: https://developer.box.com/guides/authentication/tokens/refresh/ "Box token refresh"
[12]: https://developer.box.com/reference/post-oauth2-revoke/ "Box token revoke reference"
[13]: https://developers.asana.com/docs/oauth "Asana OAuth"
[14]: https://developers.asana.com/docs/oauth-scopes "Asana OAuth scopes"
[15]: https://developers.figma.com/docs/rest-api/oauth-apps/ "Figma OAuth apps"
[16]: https://developers.figma.com/docs/rest-api/scopes/ "Figma OAuth scopes"
[17]: https://developer.atlassian.com/cloud/oauth/getting-started/implementing-oauth-3lo/ "Atlassian OAuth 3LO implementation"
[18]: https://developer.atlassian.com/cloud/oauth/getting-started/refresh-tokens/ "Atlassian OAuth refresh tokens"
[19]: https://developer.atlassian.com/cloud/jira/platform/oauth-2-3lo-apps/ "Jira Cloud OAuth 2.0 3LO"
[20]: https://developers.dropbox.com/oauth-guide "Dropbox OAuth guide"
[21]: https://www.dropbox.com/developers/documentation/http/documentation#auth-token-revoke "Dropbox token revoke"
[22]: https://firebase.google.com/pricing "Firebase pricing"
[23]: https://developers.cloudflare.com/workers/platform/pricing/ "Cloudflare Workers pricing"

**مصادر الأدلة المحلية:** `functions/broker/core.js`، `functions/broker/providers.js`، `functions/broker/store.js`، `functions/broker/callables.js`، `functions/index.js`، `ConnectorDefinition.kt`، `ConnectorAuthStrategy.kt`، `ConnectorRolloutRegistry.kt`، `ProviderAdapterContract.kt`، `BrokerProviderSpec.kt`، `BrokerTokenService.kt`، `ConnectorAuthorizationManager.kt`، `ConnectorRuntimeManager.kt`، `ConnectorBootstrap.kt`، `ConnectorToolBridge.kt`، و`docs/P2_OAUTH_ENGINE_STATUS.md` و`docs/P3_BROKER_STATUS.md`.
