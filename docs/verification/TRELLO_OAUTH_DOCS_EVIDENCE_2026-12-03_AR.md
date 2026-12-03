# توثيق Trello OAuth 2.0 — 2026-12-03

هذه مراجعة لوثائق Atlassian/Trello الرسمية فقط. لا تثبت اختباراً حياً.

## التفويض والرموز

صفحات OAuth 2.0 confidential client توثق authorization-code مع PKCE S256 و`state` و`prompt=consent` وredirect URI مطابق. في الوثيقة نفسها يظهر token endpoint في الوصف كـ`https://auth.atlassian.com/oauth/token`، بينما أمثلة الطلب المباشر تستخدم `https://auth.atlassian.com/authorize/oauth/token`. هذا تعارض رسمي لم يحسم، لذلك لا تُثبّت نقطة التبادل أو تفعّل الموصل حتى حسمه باختبار رسمي/تأكيد من المصدر. refresh token افتراضيه 90 يوماً ويستخدم مرة واحدة؛ التحديث الناجح يصدر زوجاً جديداً يجب حفظه ذرياً.

## النطاقات والإبطال

النطاقات OAuth 2 granular وتشمل `read:member:trello` و`read:board:trello` و`write:board:trello` و`read:enterprise:trello` و`offline_access`، مع قيود على مستوى workspace. لا تخلطها بنظام OAuth 1 القديم. الوثائق تشرح إمكان حذف/إبطال token التقليدي من `/1/tokens` أو واجهة المستخدم، لكنها لا تثبت OAuth 2 revoke endpoint؛ لا تستدع endpoint غير موثق.

## Probe والأخطاء

لا يوجد health endpoint مستقل. يمكن استعمال `GET /1/members/me` كـprobe وظيفي بعد تفويض مناسب. توثق Trello 400/401/403/404/409/429/449/500/503/504، وحدوداً مستقلة لكل API key وtoken، مع رؤوس `x-rate-limit-*`. لم تثبت الصفحات `Retry-After`؛ لا تفترضه.

## قيود وتحقق لاحق

يجب حسم اختلاف token URL أولاً. اختبر confidential/public flow على حدة، PKCE S256، refresh أحادي الاستخدام، scopes وصلاحيات workspace، rate limits وغياب OAuth 2 revoke. يبقى release محجوباً.

## المصادر الرسمية

- [OAuth 2 confidential client](https://developer.atlassian.com/cloud/trello/guides/rest-api/oauth-2-confidential-client-usage/)
- [OAuth 2 configuration](https://developer.atlassian.com/cloud/trello/guides/rest-api/oauth-2-client-configuration/)
- [OAuth 2 getting started](https://developer.atlassian.com/cloud/trello/guides/rest-api/oauth-2-getting-started/)
- [Authorization](https://developer.atlassian.com/cloud/trello/guides/rest-api/authorization/)
- [Rate limits](https://developer.atlassian.com/cloud/trello/guides/rest-api/rate-limits/)
- [Status codes](https://developer.atlassian.com/cloud/trello/guides/rest-api/status-codes/)
