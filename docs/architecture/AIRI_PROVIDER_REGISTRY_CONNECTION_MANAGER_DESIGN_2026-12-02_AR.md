# التصميم التقني لـ Provider Adapter Registry و Connection Manager في AIRI

**الإصدار:** 1.0  
**التاريخ:** 2026-12-02  
**النطاق:** تصميم العقود والحدود ومسارات دورة الحياة فقط؛ لا يتضمن هذا المستند تعديل كود الإنتاج.

## 1. الهدف والحدود

يضيف هذا التصميم طبقتين مشتركتين فوق Generic OAuth Broker الحالي:

- `Provider Adapter Registry`: مصدر الحقيقة لعقد كل مزود، بما في ذلك OAuth، scopes، health، refresh، revoke، error mapping، وحالة الأدلة.
- `Connection Manager`: مالك دورة حياة كل اتصال، وحدود عزله، ونموذج تخزينه، وربطه مع Android runtime وBroker.

لا يعيد التصميم كتابة `functions/broker/core.js`. النواة الحالية تبقى طبقة آمنة لتنفيذ exchange/refresh/revoke/ack. كما لا يحوّل كل الاتصالات إلى Server-side Vault تلقائيًا؛ يختار نموذج تخزين credential حسب نوع الموصل ومتطلبات التشغيل.

## 2. الشكل العام

```text
                         ┌──────────────────────────────┐
                         │ ConnectorBootstrap           │
                         │ register catalog + adapter  │
                         └──────────────┬───────────────┘
                                        │
                         ┌──────────────▼───────────────┐
                         │ ProviderAdapterRegistry      │
                         │ immutable specs + evidence   │
                         └───────┬───────────┬───────────┘
                                 │           │
                 ┌───────────────▼───┐   ┌──▼────────────────┐
                 │ Authorization     │   │ ProviderRuntime   │
                 │ policy / scopes   │   │ health / errors   │
                 └───────────────┬───┘   └──┬────────────────┘
                                 │          │
                         ┌───────▼──────────▼───────┐
                         │ ConnectionManager         │
                         │ ownership + lifecycle     │
                         │ token material policy     │
                         └───────┬──────────┬────────┘
                                 │          │
                   ┌─────────────▼──┐   ┌───▼────────────────┐
                   │ Android path   │   │ Firebase Broker    │
                   │ HPKE + vault   │   │ exchange / vault   │
                   └──────┬─────────┘   └─────────┬──────────┘
                          │                       │
                 ┌────────▼────────┐    ┌────────▼─────────┐
                 │ RuntimeManager │    │ Provider Adapter  │
                 │ action policy  │    │ HTTP/provider API │
                 └─────────────────┘    └──────────────────┘
```

المبدأ الأساسي: الـRegistry يصف، والـConnection Manager يملك الحالة، والـAdapter ينفذ provider-specific behavior، و`ConnectorRuntimeManager` يقرر هل يسمح بتنفيذ action أم لا.

## 3. Provider Adapter Registry

### 3.1 مسؤوليات Registry

يقوم Registry بالآتي:

1. تسجيل Provider Adapter واحد لكل `providerId` مع نسخة contract واضحة.
2. رفض أو تعطيل أي Adapter لا يملك وثائق رسمية وhealth contract واختبارات lifecycle المطلوبة.
3. توفير authorization policy موحدة لـAndroid وFirebase دون وضع أسرار داخل Android.
4. توفير scope catalog يميز `READ` و`WRITE` و`DELETE` و`ADMIN` صراحة.
5. توفير token policy تشمل expiry وrotation وreuse window.
6. توفير error mapping ثابت، بحيث لا تصل raw provider errors إلى UI أو Agent.
7. توفير capability lookup للموصلات التي تشارك مزودًا واحدًا، مثل أسطح Google وMicrosoft.
8. توفير compatibility checks قبل بدء deployment أو تفعيل مزود في release.

لا يقوم Registry بتخزين access token أو refresh token، ولا ينفذ HTTP، ولا يقرر صلاحية مستخدم بعينه. تلك مسؤوليات Connection Manager وAdapter وRuntime Manager.

### 3.2 نموذج العقد

العقد المنطقي المقترح في TypeScript/Node هو:

```ts
type EvidenceStatus =
  | 'UNVERIFIED'
  | 'DOCS_VERIFIED'
  | 'DEVICE_VERIFIED'
  | 'ENABLED'
  | 'BLOCKED';

type AuthMode =
  | 'DIRECT_PKCE'
  | 'CONFIDENTIAL_BROKER'
  | 'PROVIDER_SPECIFIC'
  | 'API_KEY'
  | 'WEBHOOK'
  | 'MCP'
  | 'LOCAL';

type ClientAuthentication =
  | { kind: 'NONE' }
  | { kind: 'BODY' }
  | { kind: 'BASIC' }
  | { kind: 'PRIVATE_KEY_JWT'; keyRef: string }
  | { kind: 'PROVIDER_SPECIFIC'; description: string };

type PkcePolicy =
  | 'REQUIRED_S256'
  | 'OPTIONAL_S256'
  | 'UNSUPPORTED'
  | 'UNVERIFIED';

type ScopeRule = {
  id: string;
  permission: 'READ' | 'WRITE' | 'DELETE' | 'ADMIN';
  description: string;
  implies: string[];       // normally empty; never infer write -> read
  sensitive?: boolean;
  restricted?: boolean;
};

type TokenPolicy = {
  accessToken: 'SHORT_LIVED' | 'PROVIDER_DEFINED' | 'NON_EXPIRING';
  refresh: 'NONE' | 'LONG_LIVED' | 'PROVIDER_DEFINED';
  rotatesRefreshToken: boolean;
  refreshReuseWindowSeconds: number;
  preserveRefreshTokenWhenOmitted: boolean;
  refreshFailureRequiresReauth: boolean;
};

type HealthPolicy = {
  kind: 'AUTHENTICATED_PROBE' | 'PROVIDER_STATUS_ONLY' | 'COMPOSITE';
  endpoint: string;
  method: 'GET' | 'POST';
  requiredScopes: string[];
  timeoutMs: number;
  successStatuses: number[];
  revokedStatuses: number[];
  insufficientScopeStatuses: number[];
  providerStatusUrl?: string;
};

type ProviderAdapterSpec = {
  providerId: string;
  adapterVersion: number;
  providerName: string;
  authMode: AuthMode;
  authorizationEndpoint?: string;
  tokenEndpoint?: string;
  refreshEndpoint?: string;
  revocationEndpoint?: string;
  clientAuthentication: ClientAuthentication;
  pkce: PkcePolicy;
  redirectPolicy: {
    kind: 'CUSTOM_SCHEME' | 'HTTPS_APP_LINK' | 'LOOPBACK' | 'PROVIDER_CALLBACK';
    exact: boolean;
    hosts: string[];
  };
  authorizationParameters: Record<string, string>;
  scopeCatalog: ScopeRule[];
  tokenPolicy: TokenPolicy;
  health: HealthPolicy;
  revoke: {
    supported: boolean;
    accepts: 'ACCESS_TOKEN' | 'REFRESH_TOKEN' | 'EITHER' | 'NONE' | 'UNKNOWN';
    cascadesTokenFamily: boolean | 'UNKNOWN';
    localClearAlways: boolean;
  };
  errorMapVersion: number;
  officialDocs: string[];
  evidenceStatus: EvidenceStatus;
  enabledInRelease: boolean;
};
```

في Kotlin يمكن تمثيل العقد نفسه بـ`ProviderAdapterSpec` و`ScopeDefinition` و`HealthCheckSpec`، لكن يجب ألا تُنسخ endpoints السرية أو client secrets إلى APK. Android يحتاج authorization endpoint وpublic client ID والسياسات العامة فقط؛ أما token endpoint confidential وsecret references فتبقى في الخادم.

### 3.3 فصل Provider Adapter عن Connector Surface

المزود ليس بالضرورة موصلًا واحدًا. لذلك يفصل النظام بين:

```text
ProviderAdapterSpec: Google
ConnectorSurfaceSpec: google_gmail
ActionContract: gmail.messages.read
```

`ConnectorSurfaceSpec` يحدد:

```ts
type ConnectorSurfaceSpec = {
  catalogId: string;
  providerId: string;
  runtimeId: string;
  requiredScopes: string[];
  optionalScopes: string[];
  actions: ActionContract[];
};

type ActionContract = {
  id: string;
  runtimeAction: string;
  permission: 'READ' | 'WRITE' | 'DELETE' | 'ADMIN';
  requiredScopes: string[];
  requiresConfirmation: boolean;
  healthRequirement: 'CONNECTED' | 'HEALTHY' | 'HEALTHY_WITH_SCOPE';
};
```

بهذا يمكن لستة أسطح Microsoft أن تشترك في `microsoft_graph` Adapter مع scopes وفحوص مختلفة، دون أن يمنح Outlook صلاحيات SharePoint أو Teams تلقائيًا.

### 3.4 Registry API

```ts
interface ProviderAdapterRegistry {
  register(spec: ProviderAdapterSpec): RegistrationResult;
  get(providerId: string): ProviderAdapterSpec | null;
  requireEnabled(providerId: string): ProviderAdapterSpec;
  validateScopeRequest(providerId: string, scopes: string[]): ScopeValidation;
  validateGrantedScopes(
    providerId: string,
    requested: string[],
    granted: string[],
  ): ScopeCoverage;
  mapError(providerId: string, input: ProviderErrorInput): BrokerError;
  canEnable(providerId: string): EnablementDecision;
  allEnabled(): ProviderAdapterSpec[];
}
```

`register` يجب أن يطبق invariants آلية:

- `providerId` ثابت ولا يتكرر.
- `tokenEndpoint` موجود لأي OAuth mode مناسب.
- `pkce=REQUIRED_S256` لا يتوافق مع redirect policy غير مدعوم.
- كل required scope موجود في `scopeCatalog` أو موسوم `provider_defined`.
- health check موجود، إلا إذا كان mode `LOCAL` أو `WEBHOOK` وله health contract خاص.
- `enabledInRelease` لا يصبح true مع `UNVERIFIED` أو `BLOCKED`.
- لا يسمح العقد باستنتاج `WRITE` من `READ` أو العكس.
- revoke unsupported لا يُترجم إلى نجاح provider revoke؛ يعاد `unsupported` مع استمرار local cleanup.

### 3.5 Adapter interface

الـRegistry لا ينفذ العمليات. التنفيذ يكون عبر Adapter interface:

```ts
interface ProviderAdapter {
  readonly spec: ProviderAdapterSpec;

  buildAuthorizationRequest(input: AuthorizationInput): AuthorizationRequest;
  exchangeCode(input: CodeExchangeInput): Promise<TokenMaterial>;
  refresh(input: RefreshInput): Promise<TokenMaterial>;
  revoke(input: RevokeInput): Promise<RevokeResult>;
  healthCheck(input: HealthInput): Promise<HealthResult>;
  execute(input: ProviderExecutionInput): Promise<ProviderExecutionResult>;
}
```

`GenericOAuthAdapter` يغطي السلوك المشترك للـform/json/basic auth وPKCE وrefresh. Adapters المتخصصة مثل Google وMicrosoft وGitHub وAtlassian يمكنها override للـtenant discovery أو resource discovery أو token shape أو permission intersection، مع إعادة استخدام `TokenLifecycleEngine` و`ErrorMapper` و`ConnectionManager`.

## 4. Connection Manager

### 4.1 مفتاح العزل

```kotlin
data class ConnectionKey(
    val airiUserId: String,
    val projectId: String,
    val providerId: String,
    val connectionId: String,
)
```

القواعد:

- `airiUserId` يؤخذ من Firebase Auth أو جلسة المستخدم الموثقة، ولا يقبل من body كحقيقة.
- `projectId` يجب أن يكون projectًا يملكه المستخدم أو يملك صلاحية الوصول إليه.
- `providerId` يأتي من Registry ولا يقبل provider alias غير معروف.
- `connectionId` opaque، محدود الطول، لا يحتوي token أو email أو raw project ID.
- كل read/write/delete/revoke يستخدم key المركب كاملًا.
- لا يسمح بقراءة connection من user آخر حتى لو عرف `connectionId`.

### 4.2 Connection Record

لا يحتوي السجل token plaintext في وضع `DEVICE_HPKE`. وفي وضع `SERVER_VAULT` يحتوي فقط مرجعًا إلى material مشفرًا، وليس secret قابلًا للقراءة من Firestore client.

```ts
type ConnectionState =
  | 'DISCONNECTED'
  | 'AUTHORIZING'
  | 'CONNECTED_UNVERIFIED'
  | 'HEALTHY'
  | 'DEGRADED'
  | 'EXPIRED'
  | 'REAUTH_REQUIRED'
  | 'REVOKED'
  | 'ERROR'
  | 'DISCONNECTING';

type TokenStorageMode = 'DEVICE_HPKE' | 'SERVER_VAULT';

type ConnectionRecord = {
  keyHash: string;
  airiUserId: string;
  projectId: string;
  providerId: string;
  connectionId: string;
  adapterVersion: number;
  authMode: AuthMode;
  tokenStorageMode: TokenStorageMode;
  state: ConnectionState;
  grantedScopes: string[];
  requestedScopes: string[];
  accessProfileId?: string;
  providerSubject?: string;       // opaque provider account identifier
  providerTenant?: string;       // only when provider returns one
  providerResourceId?: string;    // e.g. Atlassian cloudId
  health: {
    status: 'UNKNOWN' | 'HEALTHY' | 'DEGRADED' | 'FAILED';
    checkedAtMs?: number;
    expiresAtMs?: number;
    safeCode?: string;
  };
  tokenRef?: string;              // Vault reference, never a token
  createdAtMs: number;
  updatedAtMs: number;
  lastUsedAtMs?: number;
  version: number;
  explicitDisconnect: boolean;
};
```

### 4.3 Firestore collections

الاقتراح الأولي:

```text
users/{uid}/projects/{projectId}/connections/{connectionId}
users/{uid}/projects/{projectId}/connectionEvents/{eventId}
users/{uid}/projects/{projectId}/connectionOperations/{operationId}
serverTokenVault/{keyHash}                  // server-only rules
```

قواعد Firestore:

- المستخدم يستطيع قراءة projection آمنًا من connection record، ولا يكتب lifecycle state أو health أو granted scopes مباشرة.
- client writes إلى `serverTokenVault` ممنوعة بالكامل.
- التحديثات الحساسة تتم عبر callable أو Admin SDK بعد التحقق من Auth وApp Check وproject membership.
- `keyHash` يحسب من canonical encoding، مثل `sha256(uid|project|provider|connection)`، ولا يستبدل authorization checks.
- event record لا يحتوي token أو code أو raw provider error.
- connection operation يستخدم idempotency key منفصلًا عن provider operation ID.

### 4.4 واجهة Connection Manager

```kotlin
interface ConnectionManager {
    suspend fun beginAuthorization(
        key: ConnectionKey,
        requestedScopes: Set<String>,
        mode: TokenStorageMode,
    ): AuthorizationSession

    suspend fun completeAuthorization(
        key: ConnectionKey,
        sessionId: String,
        callback: OAuthCallback,
    ): ConnectionResult

    suspend fun get(key: ConnectionKey): ConnectionSnapshot?

    suspend fun requireHealthy(
        key: ConnectionKey,
        action: ActionContract,
    ): AccessHandle

    suspend fun refreshIfNeeded(key: ConnectionKey): RefreshResult

    suspend fun healthCheck(key: ConnectionKey, force: Boolean = false): HealthResult

    suspend fun revoke(key: ConnectionKey): RevokeResult

    suspend fun disconnect(key: ConnectionKey): DisconnectResult
}
```

`AccessHandle` لا يعرض token في الطبقة العامة. في `DEVICE_HPKE` يمكن أن يحتوي reference إلى Android vault token بشكل داخلي. في `SERVER_VAULT` يحتوي opaque connection reference يستخدمه server adapter فقط.

### 4.5 State machine

```text
DISCONNECTED
    │ beginAuthorization
    ▼
AUTHORIZING
    │ callback + token exchange
    ▼
CONNECTED_UNVERIFIED
    │ healthCheck + scope validation
    ├───────────────┐
    ▼               ▼
HEALTHY          REAUTH_REQUIRED
    │               │
    │ provider 401  │ reauthorize
    ▼               │
DEGRADED ──────────┘
    │ repeated failure / revoke
    ▼
EXPIRED or REVOKED
    │ disconnect
    ▼
DISCONNECTING ──► DISCONNECTED
```

الانتقالات المسموحة:

- لا ينتقل `AUTHORIZING -> HEALTHY` مباشرة.
- لا ينتقل `CONNECTED_UNVERIFIED -> HEALTHY` دون health probe ناجح وscope coverage للعملية المطلوبة.
- `401 invalid token` ينتقل إلى `EXPIRED` أو `REAUTH_REQUIRED` حسب token policy.
- `403 insufficient scope` ينتقل إلى `DEGRADED` مع `scope_missing` ولا يمسح token الصحيح.
- `revoke` provider success أو local disconnect يزيل material المحلي دائمًا.
- timeout لا يعلن `REVOKED`; يسجل `UNKNOWN` أو `DEGRADED` ويستخدم operation idempotency.
- refresh rotation لا ينجح إلا بعد atomic commit للمجموعة الجديدة.

## 5. Token Material Policy

### 5.1 DEVICE_HPKE

مناسب للـdirect PKCE وللاتصالات التي يجب أن تملك Android credential فيها. التسلسل:

```text
Android creates state/verifier/device key
        │
        ▼
Broker exchange with uid + connection key + operation id
        │
        ▼
Provider token response
        │
        ▼
HPKE seal to one-time device public key
        │
        ▼
Android opens → encrypted local vault write → ack
```

لا يعاد token إلى UI أو Agent أو logs. يبقى `ConnectionRecord` metadata فقط.

### 5.2 SERVER_VAULT

مناسب للـbackground execution وwebhooks وmulti-device durable tasks وGitHub App installation credentials. التسلسل:

```text
Callback/code
   │
   ▼
Broker exchange
   │
   ▼
Envelope-encrypted token material in server vault
   │
   ▼
Opaque connectionId returned to client
```

شروطه:

- تشفير envelope بمفتاح KMS/Secret Manager.
- فصل مفاتيح التشفير عن Firestore.
- refresh lock موزع لكل `ConnectionKey`.
- عدم إرجاع access أو refresh token إلى Android.
- audit event آمن لكل exchange/refresh/revoke.
- حذف material عند disconnect حتى لو فشل provider revoke.
- لا يقرأ vault إلا function identity محددة وبـleast privilege.

### 5.3 قرار التخزين

```text
if backgroundJobs || webhooks || multiDevice || serverExecution:
    SERVER_VAULT
else if native user-scoped execution:
    DEVICE_HPKE
else:
    BLOCK until explicit policy exists
```

## 6. مسارات التشغيل الرئيسية

### 6.1 Direct PKCE

1. `ConnectorAuthorizationManager.begin` يطلب spec من Registry.
2. Registry يتحقق من `REQUIRED_S256` وredirect policy وscope allow-list.
3. Android يحفظ state/verifier ويفتح browser خارجي.
4. callback يستهلك state مرة واحدة.
5. token exchange يتم عبر provider adapter المباشر أو مسار مناسب للـpublic client.
6. Connection Manager ينشئ `CONNECTED_UNVERIFIED`.
7. health check يختبر endpoint موثقًا بأقل scope.
8. scope coverage يحسب لكل action.
9. الحالة تصبح `HEALTHY` فقط إذا نجح الفحص.

### 6.2 Confidential Broker + HPKE

1. Android يبدأ authorization URL من `BrokerProviderSpec` المتوافق مع Registry.
2. callback يرسل code إلى `BrokerTokenService` مع connection key.
3. Firebase callable يتحقق Auth/App Check والـallow-list.
4. Generic Broker ينفذ adapter exchange ويغلق النتيجة بـHPKE.
5. Android يكتب token set إلى encrypted vault ثم يرسل ack.
6. Connection Manager يسجل metadata وscope/health state.

### 6.3 Confidential Broker + Server Vault

1. callback يصل إلى backend authenticated flow.
2. adapter ينفذ exchange.
3. `VaultRepository` يكتب token material مشفرًا مع conditional version.
4. Connection Manager ينشئ connection record دون secret.
5. runtime يطلب `AccessHandle` opaque.
6. server adapter يقرأ token داخليًا ويجدد عند الحاجة.

### 6.4 Refresh

1. `ConnectionManager.requireHealthy` يقرأ metadata.
2. إذا كان access token صالحًا، يعاد handle دون refresh.
3. إذا اقترب expiry، يمسك distributed lease على ConnectionKey.
4. adapter ينفذ refresh.
5. إذا كان refresh rotating، يكتب access/refresh الجديدين atomically.
6. health state لا يعود Healthy تلقائيًا إذا كانت refresh response غير كافية؛ يجب أن يبقى `DEGRADED` حتى probe ناجح.
7. `invalid_grant` أو revoked signal ينتقل إلى `REAUTH_REQUIRED` ويمسح token فقط حسب policy.

### 6.5 Revoke/Disconnect

1. يتحقق manager من ownership والproject membership.
2. يحاول provider revoke فقط إذا كان موثقًا.
3. unsupported أو provider outage لا يمنع local clear.
4. يمسح Vault أو Android vault وpending operations.
5. يكتب `DISCONNECTED` مع safe reason.
6. يمنع runtime/tool bridge من كشف action الصحي حتى إعادة authorization وhealth check.

## 7. الربط مع AIRI الحالي

### ConnectorBootstrap

يصبح التسجيل منطقيًا:

```kotlin
registry.register(
    connector = GoogleConnector(...),
    providerSpec = providerRegistry.require("google"),
    surfaces = GoogleSurfaceSpecs.all,
)
```

لكن التغيير الأول يجب أن يكون additive: الاحتفاظ بـ`registry.register(connector)` الحالي وإضافة validation/reporting، ثم نقل التسجيل تدريجيًا. لا يُسمح بتسجيل `COMING_SOON` كـruntime adapter.

### ConnectorAuthorizationManager

يحتفظ بدور orchestration العام، لكن provider-specific branches يجب أن تنخفض تدريجيًا إلى adapters. دوره النهائي:

```text
resolve catalog id
→ resolve runtime/provider
→ resolve access profile
→ Registry.validateAuthorization
→ ConnectionManager.begin/complete
→ health + scope projection
```

ويجب إزالة قوائم الاستثناء اليدوية مثل `pkceExempt` عندما تصبح `PkcePolicy` جزءًا من Registry.

### ConnectorRuntimeManager

يبقى enforcement النهائي. قبل `connector.execute`:

```text
resolve ConnectionKey
→ requireHealthy(key, action)
→ validate granted scopes for action
→ validate access profile
→ validate confirmation / durable ledger
→ execute adapter
```

هذا يحافظ على استقلال read/write/delete عن واجهة المستخدم.

### ConnectorToolBridge

لا يعلن الأدوات بناءً على وجود connector فقط. يستخدم projection:

```text
REGISTERED + CONNECTED + HEALTHY + PROFILE_ALLOWED + SCOPE_COVERED
```

عند غياب شرط، يبقى tool binding معروفًا في inventory mode، لكن لا يظهر كأداة قابلة للتنفيذ، وتستخدم حالة ثابتة مثل:

- `not_connected`
- `health_check_required`
- `reauth_required`
- `scope_missing`
- `approval_required`
- `provider_unavailable`

## 8. تخطيط الملفات المقترح

### Firebase/Node

```text
functions/broker/
  registry.js                 // immutable registry + validation
  provider-spec.js            // shared types/helpers
  adapters/
    generic-oauth.js
    google.js
    microsoft.js
    github.js
    atlassian.js
  connection-manager.js       // ownership + state transitions
  connection-store.js         // Firestore metadata transactions
  token-vault.js              // server-only optional vault
  health-runner.js
  errors.js
  core.js                     // existing exchange/refresh/revoke/ack core
  callables.js                // existing boundary, extended gradually
```

### Android/Kotlin

```text
connector/
  registry/
    ProviderAdapterSpec.kt
    ProviderAdapterRegistry.kt
    ConnectorSurfaceSpec.kt
    ScopeDefinition.kt
  connection/
    ConnectionKey.kt
    ConnectionState.kt
    ConnectionSnapshot.kt
    ConnectionManager.kt
    ConnectionRepository.kt
    ConnectionHealth.kt
  oauth/
    engine/                   // existing generic PKCE engine
    broker/                   // existing HPKE broker client
  runtime/
    ConnectorAuthorizationManager.kt
    ConnectorRuntimeManager.kt
    ConnectorToolBridge.kt
```

الأسماء قابلة للتغيير، لكن الحدود لا ينبغي خلطها: Registry ليس Vault، وConnection Manager ليس HTTP adapter، وRuntime Manager ليس UI gate.

## 9. Migration plan بدون كسر المسارات الحالية

### M0 — عقد فقط

- إضافة نماذج spec وstate وConnectionKey.
- تحويل `ProviderAdapterContract` الحالي إلى projection توافقية من العقد الجديد.
- عدم تغيير exchange أو refresh.
- إضافة tests للعزل والتحقق من التسجيل.

### M1 — Registry read-only

- بناء Registry من `providers.js` و`PkceProviderSpecs` و`BrokerProviderSpecs` دون تغيير runtime behavior.
- إصدار تقرير تضارب بين Android وNode، خصوصًا Asana/Todoist/Figma.
- منع `enabledInRelease` للـ`UNVERIFIED`.

### M2 — Connection Manager metadata

- تخزين connection records وحالات lifecycle دون نقل token.
- جعل `ConnectorAuthorizationManager` يكتب `CONNECTED_UNVERIFIED` ثم health.
- جعل ToolBridge يقرأ projection من manager.

### M3 — أول Adapter مثبت

اختيار Box أو Asana. لا ينتقل Adapter إلى Enabled قبل:

- docs evidence.
- exchange/refresh/revoke tests.
- rotation/lost-response tests.
- health probe حقيقي.
- HPKE Android interop.
- device test.

### M4 — توحيد بقية Broker providers

إضافة Todoist/Figma ثم Jira/Canva وغيرها فقط بعد اكتمال specs. لا تنقل Google/Microsoft/GitHub إلى Generic Adapter؛ اربطها بـspecialized adapters تشترك في lifecycle engine.

### M5 — Vault اختياري

إضافة Vault لمسار server execution فقط. لا تغيّر DEVICE_HPKE إلى SERVER_VAULT تلقائيًا للمستخدمين الحاليين. migration يجب أن يكون explicit ومراجعًا.

## 10. معايير القبول

لا يعتبر التصميم منفذًا حتى تتحقق هذه البوابات:

- Registry يرفض spec ناقصًا أو غير موثق.
- لا يستطيع user A قراءة أو تحديث أو revoke اتصال user B.
- لا يستطيع project A استخدام اتصال project B حتى مع نفس uid إلا بصلاحية membership صريحة.
- لا ينتقل الاتصال إلى Healthy بعد OAuth فقط.
- health check يستخدم endpoint موثقًا وscope minimum واضحًا.
- read لا يمنح write، وwrite لا يمنح delete، وUI لا يستطيع تجاوز runtime gate.
- refresh rotation يكتب الزوج الجديد atomically.
- provider revoke unsupported لا يظهر كأنه نجح.
- local cleanup يحدث حتى عند فشل provider revoke.
- لا يوجد token أو code أو secret في logs أو Firestore client-readable records.
- HPKE mode لا يعيد token إلى الخادم بعد التسليم، وVault mode لا يعيد token إلى Android.
- operation replay والـrefresh lease يعملان ضمن ConnectionKey الكامل.
- كل Adapter enabled يملك lifecycle tests وhealth evidence وofficial docs.

## 11. قرارات مؤجلة يجب ألا تُحسم ضمن Registry وحده

- اختيار KMS/Secret Manager النهائي لـServer Vault.
- هل GitHub user token سيبقى HPKE أم يصبح Vault عند إضافة background actions.
- سياسة multi-device لنفس project: اتصال واحد مشترك أم connection لكل device.
- مدة الاحتفاظ بـconnectionEvents ومتطلبات حذف الحساب.
- provider-specific webhook verification وربطه بـConnectionKey.
- rollout policy لكل Google restricted scope ولكل Microsoft admin-consent permission.

## الخلاصة

التصميم المقترح يجعل AIRI يملك Broker مركزيًا واحدًا مع Adapters متخصصة، بدل نسخ Broker لكل مزود. `ProviderAdapterRegistry` يضمن أن كل مزود موثق وقابل للتحقق قبل تفعيله، بينما `ConnectionManager` يضمن أن كل اتصال ينتمي إلى user/project/provider/connection محدد وله lifecycle حقيقي. يبقى HPKE نموذج تسليم آمن للجهاز، ويصبح Server Vault خيارًا صريحًا فقط عندما تتطلب الوظيفة تنفيذًا خلفيًا أو متعدد الأجهزة.
