# توثيق Canva OAuth — 2026-12-03

هذه مراجعة لوثائق Canva الرسمية؛ لا تثبت اتصالاً حياً أو جاهزية إنتاج.

## التفويض والرموز

تستخدم تطبيقات المستخدم authorization-code مع PKCE S256 عبر `https://www.canva.com/api/oauth/authorize`؛ state اختياري لكنه موصى به ويجب التحقق منه، وredirect URI يجب أن يطابق الإعداد. تبادل الرمز يتم خادمياً عبر `POST https://api.canva.com/rest/v1/oauth/token` مع client authentication وcode verifier. service-app يستخدم `client_credentials` ولا يملك refresh token، فلا يخلط مع user OAuth. access token مدته بحسب `expires_in` (المثال 4 ساعات وقابل للتغيير). كل refresh token صالح مرة واحدة ويصدر رمزاً جديداً؛ احفظ البديل ذرياً.

## النطاقات والإبطال

النطاقات دقيقة؛ `write` لا يمنح `read` تلقائياً. من الأمثلة `profile:read` و`design:content:read` و`design:meta:read` و`folder:read`. يجب تهيئتها مسبقاً. الإبطال الموثق هو `POST https://api.canva.com/rest/v1/oauth/revoke` مع client authentication وtoken. إبطال refresh token يبطل السلالة ويستلزم OAuth جديداً. لا يوجد توثيق مستقل لواجهة disconnect.

## Probe والأخطاء

لا يوجد health endpoint عام. `POST https://api.canva.com/rest/v1/oauth/introspect` يفحص صلاحية token وscope وحقول exp/iat؛ هو probe للتوكن لا لتوافر API كله. الأخطاء منظمة بـHTTP و`code` و`message`، ومن أمثلتها `invalid_access_token` و`revoked_access_token` و`invalid_grant` و`invalid_client` و`invalid_scope` و`missing_scope` و`permission_denied` و`too_many_requests` و`internal_error`. اتبع backoff الأسي عند 429؛ لا يوجد رقم عام واحد لمعدل كل العمليات.

## قيود وتحقق لاحق

يلزم اختبار PKCE/state، refresh أحادي الاستخدام وحفظ البديل، revoke، introspection، wrong scope وأخطاء 429. لا يثبت فحص الوثائق تكاملاً حياً.

## المصادر الرسمية

- [Authentication](https://www.canva.dev/docs/apps/rest-apis/authentication/)
- [Generate access token](https://www.canva.dev/docs/apps/rest-apis/reference/authentication/generate-access-token/)
- [Introspect access token](https://www.canva.dev/docs/apps/rest-apis/reference/authentication/introspect-access-token/)
- [Revoke token](https://www.canva.dev/docs/apps/rest-apis/reference/authentication/revoke-token/)
- [Scopes](https://www.canva.dev/docs/apps/rest-apis/scopes/)
- [Error responses](https://www.canva.dev/docs/apps/rest-apis/error-responses/)
- [Requests and responses](https://www.canva.dev/docs/apps/rest-apis/requests-responses/)
