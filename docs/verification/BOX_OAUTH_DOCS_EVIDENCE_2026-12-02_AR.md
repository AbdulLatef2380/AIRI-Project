# دليل مراجعة Box OAuth — 2026-12-02

**حالة الدليل:** تمت مراجعة صفحات Box الرسمية العامة؛ لم يُجرَ OAuth حي أو اختبار جهاز، ولذلك لا يعني هذا السجل أن موصل Box جاهز أو مفعّل للإصدار.

## نتائج يمكن تثبيتها من الوثائق

- يبدأ تدفق OAuth برابط الموافقة الذي يتضمن `client_id` وURI إعادة توجيه مسجل. توضح Box أن الـredirect يجب أن يطابق إعداد التطبيق، وأنه يجب إرساله عند وجود أكثر من redirect مسجل. دليل Box يصف تدفق رمز تفويض، ثم استبداله برمز وصول ورمز تجديد؛ ويتطلب التبادل `client_secret`، لذلك يظل confidential broker هو المسار المناسب لهذا العقد. [1] [2] [3]
- نقطة التبادل هي `https://api.box.com/oauth2/token`. توثق مرجعية Box طلبات `authorization_code` و`refresh_token` بنموذج `application/x-www-form-urlencoded`. [3] [4]
- مدة access token الموثقة 60 دقيقة. refresh token صالح 60 يومًا أو استخدامًا واحدًا، وكل تجديد يبطل refresh token السابق ويعيد رمزًا جديدًا. لذلك يلزم تخزين الزوج الجديد ذريًا أو إبقاء التدفق HPKE one-shot مع اختبار فقدان الاستجابة قبل أي تفعيل. [5] [6]
- نقطة الإلغاء هي `POST /oauth2/revoke`، والمرجع يصفها صراحةً بأنها إلغاء لـaccess token ويعيد جسمًا فارغًا عند النجاح. لا يثبت المرجع الذي روجع هنا إلغاء عائلة refresh كاملة؛ لذا لا ينبغي وصف الإلغاء بأنه عائلي. [7]
- صلاحيات Box تضبط على مستوى التطبيق في Developer Console. `root_readonly` و`root_readwrite` صلاحيتان مختلفتان، ويمكن تحديد scope أضيق في رابط الموافقة إذا كان التطبيق مهيأً لهما. لا يجوز استنتاج الكتابة من القراءة. [8]
- `GET https://api.box.com/2.0/users/me` يعيد المستخدم الذي صادق على التطبيق، ويصلح كمرشح health probe منخفض الأثر؛ الصفحة التي روجعت لا تحدد الحد الأدنى من scope لهذا الاستدعاء، لذا يبقى ذلك بحاجة إلى تجربة موثقة قبل تعيين scope إلزامي له. [9]

## ما لم يثبت بعد

لم تُنشأ بيانات تطبيق Box، ولم تُفحص redirect URI المسجلة لتطبيق فعلي، ولم يُختبر auth-code أو refresh rotation أو revoke أو `/users/me` بحساب مزود، ولم تُفتح استجابة HPKE بواسطة Android Tink على جهاز. تظل قيمة `DEVICE_VERIFIED` والتفعيل في الإصدار محجوبين إلى حين إرفاق هذه الأدلة على SHA محدد.

## المراجع

[1]: https://developer.box.com/guides/authentication/oauth2 "Box OAuth 2.0 guide"
[2]: https://developer.box.com/reference/get-authorize "Box authorize user reference"
[3]: https://developer.box.com/reference/post-oauth2-token "Box request access token reference"
[4]: https://developer.box.com/reference/post-oauth2-token--refresh "Box refresh access token reference"
[5]: https://developer.box.com/guides/api-calls/permissions-and-errors/expiration "Box token and URL expiration"
[6]: https://developer.box.com/guides/authentication/tokens/refresh/ "Box refresh token guide"
[7]: https://developer.box.com/reference/post-oauth2-revoke "Box revoke access token reference"
[8]: https://developer.box.com/guides/api-calls/permissions-and-errors/scopes "Box API scopes guide"
[9]: https://developer.box.com/reference/get-users-me "Box get current user reference"
