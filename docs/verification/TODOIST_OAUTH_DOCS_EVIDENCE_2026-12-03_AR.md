# توثيق Todoist OAuth — 2026-12-03

هذه مراجعة للمصادر الرسمية وليست اختباراً حياً للمزود.

## التفويض والرموز

يبدأ authorization-code flow عبر `https://app.todoist.com/oauth/authorize` مع `client_id` و`scope` مفصول بفواصل و`state`. يستخدم `redirect_uri` عند تسجيل عدة عناوين. توثق صفحة التفويض PKCE S256 للـpublic/metadata-document clients؛ ولا تثبت أن PKCE إلزامي لكل تطبيقات App Management Console. تبادل الرمز والتجديد كلاهما `POST https://api.todoist.com/oauth/access_token`. التطبيقات الجديدة تعيد access token مدته ساعة وrefresh token دواراً. كل refresh ناجح يستبدل refresh token القديم؛ إعادة المحاولة خلال 60 ثانية قد تعيد الزوج نفسه وقد لا تعيد refresh token، لذلك لا تستبدل الرمز المخزن عند غياب الرمز البديل. إعادة استعمال الرمز القديم بعد النافذة قد تُعامل كـreplay وتلغي الرموز جميعها. التطبيقات القديمة التي لا تملك refresh token قد تصدر access token طويلاً توافقياً.

## النطاقات والإبطال

النطاقات الموثقة تشمل `task:add` و`data:read` و`data:read_write` و`data:delete` و`project:delete` و`backups:read`. يمكن أن يكون الممنوح أضيق من المطلوب؛ يجب حفظ النطاق المعاد. الإبطال الموثق لـaccess token هو `POST https://api.todoist.com/api/v1/revoke` مع `token` وHTTP Basic client authentication. لا تثبت الصفحة أن الإبطال يسحب refresh token.

## Probe والأخطاء

لا يوجد health endpoint مخصص. `GET https://api.todoist.com/api/v1/user` موثق كـUser Info ويحتاج `user:read` أو `data:read`. التوكن المنتهي/غير الصالح قد يعطي 401 و`UNAUTHORIZED`/`invalid_token`، وscope غير كافٍ يعطي insufficient-scope. `Retry-After` و`retry_after` إن ظهرا بيانات backoff. حدود Sync المنشورة تخص تلك الواجهة ولا تثبت حدّاً عاماً لكل REST API؛ لا نخترع سياسة 429 عامة.

## قيود وتحقق لاحق

يلزم اختبار state وPKCE حسب فئة العميل، تنسيق scopes، refresh ذرياً مع نافذة 60 ثانية وreplay، revoke محدود الأثر، وإجابات 401 وscope وrate-limit. لم تُختبر بيانات اعتماد فعلية أو دورة حياة جهاز.

## المصادر الرسمية

- [Authorization](https://developer.todoist.com/api/v1/authorization.md)
- [Request limits](https://developer.todoist.com/api/v1/request-limits.md)
- [User info](https://developer.todoist.com/api/v1/user.md)
- [API introduction](https://developer.todoist.com/api/v1/introduction.md)
