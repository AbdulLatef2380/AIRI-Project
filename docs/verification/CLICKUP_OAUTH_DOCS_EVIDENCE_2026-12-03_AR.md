# توثيق ClickUp OAuth — 2026-12-03

هذه مراجعة وثائق ClickUp الرسمية وليست اختبار اتصال حياً.

## التفويض والرموز

يوثق ClickUp authorization-code عبر `https://app.clickup.com/api`، مع `client_id` و`redirect_uri` مسجل و`state` اختياري يجب استخدامه للربط ومكافحة CSRF. التبادل عبر `https://api.clickup.com/api/v2/oauth/token` باستخدام `client_id` و`client_secret` وcode. المستخدم يحدد Workspaces المصرح بها. الوثائق المفحوصة لا تثبت PKCE ولا تنفيه صراحة. النص يقول إن access token حالياً لا تنتهي صلاحيته، لكن يمكن أن يتغير؛ لا توجد أدلة موثقة على refresh token أو refresh flow.

## الصلاحيات والإبطال

الوثائق المفحوصة لا تقدم قائمة OAuth scopes؛ نموذج التفويض الموصوف هو Workspace selection. لا نخترع scope names. لم أعثر على revoke endpoint؛ أخطاء `OAUTH_019`, `OAUTH_021`, `OAUTH_025`, `OAUTH_077` تشير إلى رمز غير موجود أو تفويض ألغاه المستخدم. يظل disconnect المحلي واجباً، دون ادعاء إبطال بعيد.

## Probe والأخطاء

لا يوجد health endpoint مخصص. `GET https://api.clickup.com/api/v2/user` موثق لبيانات المستخدم المصادق، وهو probe وظيفي محدود. عند الخطأ يرجع HTTP غير 200 ورسالة/رمز JSON. 429 يضم `X-RateLimit-Limit` و`X-RateLimit-Remaining` و`X-RateLimit-Reset`; الحصة تعتمد خطة Workspace. لا توجد سياسة عامة موحدة لإعادة المحاولة في الصفحات المفحوصة.

## قيود وتحقق لاحق

يلزم اختبار state وWorkspace authorization وtoken exchange و401/403/429 وأخطاء OAUTH. لا تفترض scope أو refresh أو PKCE أو revoke غير موثق. الموصل محجوب.

## المصادر الرسمية

- [Authentication](https://developer.clickup.com/docs/authentication)
- [Get access token](https://developer.clickup.com/reference/getaccesstoken)
- [Rate limits](https://developer.clickup.com/docs/rate-limits)
- [Common errors](https://developer.clickup.com/docs/common_errors)
- [Get authorized user](https://developer.clickup.com/docs/getauthorizeduser)
