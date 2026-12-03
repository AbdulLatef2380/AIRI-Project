# توثيق Figma OAuth — 2026-12-03

هذه مراجعة لوثائق Figma الرسمية؛ لا تثبت اتصالاً حياً أو جاهزية تشغيلية.

## التفويض والرموز

يستخدم Figma OAuth 2 authorization-code عبر متصفح النظام (لا WebView) و`GET https://www.figma.com/oauth` مع `client_id` و`redirect_uri` المسجل و`scope` و`state` و`response_type=code`. يدعم PKCE S256 ويوصى به، لكنه اختياري وفق الوثيقة. يجب استبدال code خلال 30 ثانية عبر `POST https://api.figma.com/v1/oauth/token` مع Basic Auth وform encoding. refresh هو `POST https://api.figma.com/v1/oauth/refresh` بالطريقة نفسها. access token الافتراضي 90 يوماً قابل للتغيير. Figma توثق refresh token قابلاً لإعادة الاستخدام، مع رمز وصول نشط واحد لكل مستخدم/تطبيق؛ بعد refresh يجب تبديل access token السابق بأحدث قيمة. لا تحدد الوثائق مدة refresh token ولا تدويره.

## النطاقات والإبطال

قائمة النطاقات تشمل `current_user:read` و`file_content:read` و`file_metadata:read` وعمليات التعليق/المجلد/المتغيرات، مع قيود خطة ودور وملكية. scope لا يتجاوز أذونات المستخدم الفعلية. لم أعثر في الصفحات الرسمية المفحوصة على OAuth revoke endpoint؛ لا تعلن الإبطال البعيد كميزة مثبتة. يجب أن يظل قطع الاتصال المحلي ممكناً ويمسح بيانات الاعتماد حتى حين لا يدعم المزود revoke.

## Probe والأخطاء

لا يوجد health endpoint مخصص موثق. يمكن استخدام endpoint قراءة محدد النطاق كـprobe تكاملي مع تسمية واضحة. الأخطاء الموثقة تشمل 400 و403 و404 و429 و500؛ توصي صفحات المعدلات بقراءة `Retry-After` وحقول `X-Figma-*` والانتظار قبل إعادة المحاولة. حدود المعدل تتفاوت حسب الخطة والمقعد والعملية؛ لا تثبت المصادر خريطة موحدة لأخطاء token/refresh.

## قيود وتحقق لاحق

يلزم اختبار state وPKCE الاختياري وتبادل code ضمن المهلة، حفظ أحدث access token عند refresh، غياب revoke، wrong scope، 429، والانقطاع. لا يثبت المصدر نجاحاً حياً.

## المصادر الرسمية

- [OAuth apps](https://developers.figma.com/docs/rest-api/oauth-apps/)
- [Authentication](https://developers.figma.com/docs/rest-api/authentication/)
- [Scopes](https://developers.figma.com/docs/rest-api/scopes/)
- [Errors](https://developers.figma.com/docs/rest-api/errors/)
- [Rate limits](https://developers.figma.com/docs/rest-api/rate-limits/)
