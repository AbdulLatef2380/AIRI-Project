# توثيق monday.com OAuth — 2026-12-03

هذه المراجعة تميّز OAuth 2.1 الأحدث عن OAuth 2.0 القديم. ليست اختباراً حياً.

## التفويض والرموز

OAuth 2.1 للتطبيقات الجديدة يستخدم `GET https://auth.monday.com/oauth2/authorize` و`POST https://auth.monday.com/oauth_ms/oauth/token`، مع PKCE S256 إلزامي. `state` موصى به ويجب التحقق منه؛ redirect URI مطابق تماماً. authorization code أحادي الاستخدام وصالح 10 دقائق. تتضمن metadata المنشورة `authorization_code` و`refresh_token`. access token مثالياً 24 ساعة لكن يجب الاعتماد على `expires_in` أو `exp`. كل refresh يدوّر refresh token؛ يجب منع التجديد المتزامن وحفظ الزوج الجديد فوراً. لا تخلط ذلك مع OAuth 2.0 legacy الذي يستخدم مسار token مختلفاً ولا يدعم refresh.

## النطاقات والإبطال

النطاقات تتحدد لكل GraphQL endpoint، مثل `boards:read` و`items:read` و`users:read`. يجب ألا تتجاوز صلاحيات مستخدم monday. الإبطال OAuth 2.1 هو `POST https://auth.monday.com/oauth_ms/oauth/revoke`؛ إبطال refresh أو عدم تحديد hint يلغي التفويض كله، بينما access-token hint يبطل access tokens ويبقي refresh صالحاً. إلغاء تثبيت التطبيق يبطل الرموز بعد وقت قصير.

## Probe والأخطاء

لا يوجد health endpoint مخصص. `POST https://api.monday.com/v2` مع `query { me { id name } }` probe محدود. GraphQL قد يعيد `errors[]` وبيانات جزئية حتى مع HTTP 200؛ افحص الحقول `extensions.code` و`status_code` و`request_id`. 429 وحدود التعقيد/اليوم/التزامن/IP تتطلب اتباع `Retry-After` أو `retry_in_seconds` وقراءة `RateLimit` و`RateLimit-Policy`.

## قيود وتحقق لاحق

يلزم تثبيت إصدار OAuth في إعداد التطبيق، واختبار PKCE/state وexpiry/replay وrefresh rotation وrevoke variants وGraphQL errors وrate limits. لا يثبت ذلك وجود إعداد عميل أو credentials حية.

## المصادر الرسمية

- [OAuth 2.1](https://developer.monday.com/apps/docs/oauth-2-1)
- [OAuth 2.0 legacy](https://developer.monday.com/apps/docs/oauth-2-0)
- [OAuth](https://developer.monday.com/apps/docs/oauth)
- [Authorization server metadata](https://auth.monday.com/oauth_ms/.well-known/oauth-authorization-server)
- [Error handling](https://developer.monday.com/api-reference/docs/error-handling)
- [Rate limits](https://developer.monday.com/api-reference/docs/rate-limits)
- [Authentication](https://developer.monday.com/api-reference/docs/authentication)
