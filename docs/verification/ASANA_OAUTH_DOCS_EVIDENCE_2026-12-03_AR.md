# توثيق Asana OAuth — 2026-12-03

هذه مراجعة للمصادر الرسمية المنشورة، وليست اختبار اتصال حياً أو دليلاً على تشغيل Adapter.

## التفويض والرموز

تدفق التفويض هو authorization-code. يستخدم `GET https://app.asana.com/-/oauth_authorize` مع `client_id` و`redirect_uri` المسجل و`response_type=code` و`state`. يجب ربط `state` بجلسة البدء والتحقق منه عند العودة. يدعم Asana PKCE مع S256؛ وهو إلزامي لروابط localhost و127.0.0.1 وnative URN بحسب الصفحة، ولا تثبت الوثائق أنه إلزامي لكل أنماط redirect. التبادل والتجديد كلاهما `POST https://app.asana.com/-/oauth_token` بترميز `application/x-www-form-urlencoded`. access token مدته المعتادة ساعة، ويعاد `refresh_token` طويل العمر؛ لا تحدد الوثائق المدققة مدة انتهاء refresh أو تدويره أو هل يعيده refresh.

## النطاقات وقطع الاتصال

تُطلب scopes مسجلة مسبقاً بصيغة مورد:صلاحية، مثل `users:read` و`tasks:read`. النطاقات لا تتضمن بعضها تلقائياً؛ صلاحية المستخدم وعضوية مساحة العمل تبقيان قيداً مستقلاً. الإبطال الموثق هو `POST https://app.asana.com/-/oauth_revoke` مع `client_id` و`client_secret` و`token`، ويجب أن يكون `token` هو refresh token؛ إبطاله يبطل bearer tokens المرتبطة به. لا تستخدم access token للإبطال.

## Probe والأخطاء

لا يوجد health endpoint مخصص موثق. `GET https://app.asana.com/api/1.0/users/me` موثق كقراءة للمستخدم الحالي ويتطلب `users:read`؛ هو probe وظيفي لا إثبات توافر شامل. الأخطاء قد تتضمن `errors[]` و`message`: 401 مصادقة غير صالحة أو تطبيق معطل، 403 رفض صلاحية، 400 مدخل غير صحيح، 404 مورد غير موجود، 402 ميزات مدفوعة، 429 حد معدل، و500 خطأ خدمة. عند 429 يجب احترام `Retry-After` وعدم تكرار كتابة غير idempotent تلقائياً.

## قيود وتحقق لاحق

لا تثبت هذه المراجعة عمر refresh token أو سلوكه عند refresh، ولا تعني نجاح OAuth حياً. يجب اختبار state وPKCE والـscope الممنوح وأخطاء التبادل وتجديد الرمز وإبطال refresh token و429/Retry-After قبل أي تفعيل.

## المصادر الرسمية

- [OAuth](https://developers.asana.com/docs/oauth)
- [OAuth scopes](https://developers.asana.com/docs/oauth-scopes)
- [Authentication](https://developers.asana.com/docs/authentication)
- [Errors](https://developers.asana.com/docs/errors)
- [Rate limits](https://developers.asana.com/docs/rate-limits)
- [Get a user](https://developers.asana.com/reference/getuser)
