# توثيق Jira Cloud OAuth 2.0 — 2026-12-03

هذه مراجعة لوثائق Atlassian الرسمية وليست اختباراً حياً.

## التفويض والرموز

الموثق هو 3LO authorization-code flow، وليس implicit. التفويض `GET https://auth.atlassian.com/authorize` يضم `audience=api.atlassian.com` و`client_id` و`scope` وredirect URI المسجل و`state` و`response_type=code` و`prompt=consent`. التبادل والتجديد عبر `POST https://auth.atlassian.com/oauth/token`. يجب طلب `offline_access` للحصول على refresh token. كل تجديد ناجح يصدر refresh token جديداً ويبطل السابق؛ مهلة عدم النشاط الافتراضية 90 يوماً ونافذة إعادة الاستخدام الافتراضية 10 دقائق. لا تفترض مدة access ثابتة؛ استخدم `expires_in`. المصادر المفتوحة لا تثبت PKCE، لذا لا يُدّعى دعمه أو اشتراطه.

## النطاقات والإبطال

توجد classic وgranular scopes، مثل `read:jira-work` و`write:jira-work` و`read:jira-user` و`offline_access`. scope لا يتجاوز صلاحيات Jira الخاصة بالمستخدم. تسمح واجهة `GET https://api.atlassian.com/oauth/token/accessible-resources` بسرد المواقع المتاحة والنطاقات و`cloudId`. لم أجد endpoint موثقاً في المصادر المفحوصة لإبطال grant من جهة العميل؛ الإلغاء من Connected apps لدى المستخدم منفصل عن تدوير refresh token.

## Probe والأخطاء

لا يوجد health endpoint مستقل. `accessible-resources` هو probe تفويض موثق، ويمكن اختبار Jira API عبر عنوان cloudId ومرجع عملية يتطلب scope مناسباً. أخطاء REST قد تتضمن `errorMessages` و`errors` و`status`. حد المعدل قد يرجع 429 أو 503 مع `Retry-After` وحقول `X-RateLimit-*`؛ يجب احترامها وإعادة الطلبات الآمنة فقط.

## قيود وتحقق لاحق

يجب اختبار state، تدوير refresh وتخزينه ذرياً، invalid_grant، scopes وصلاحيات المنتج المنفصلة، 401/403/404 و429/503. لا توثق الوثائق المفحوصة PKCE ولا revoke endpoint؛ يبقى الموصل محجوباً حتى استكمال اختبار حي وجهاز.

## المصادر الرسمية

- [OAuth 2.0 3LO](https://developer.atlassian.com/cloud/jira/platform/oauth-2-3lo-apps/)
- [OAuth scopes](https://developer.atlassian.com/cloud/jira/platform/scopes-for-oauth-2-3LO-and-forge-apps/)
- [REST API v3](https://developer.atlassian.com/cloud/jira/platform/rest/v3/intro/)
- [Accessible resources](https://developer.atlassian.com/cloud/jira/platform/rest/v3/api-group-myself/)
- [Rate limiting](https://developer.atlassian.com/cloud/jira/platform/rate-limiting/)
