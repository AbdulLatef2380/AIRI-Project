# مراجعة مراقبة وثائق المزودين — 2026-12-03

تم تشغيل `scripts/check_provider_docs.py` على نسخة `main` الحالية، ونجح جلب **52 رابطاً معلناً** من سجل المزودين التسعة، من دون فشل شبكة أو مهلة (`failures: []`) ومن دون مزود غير مراقب.

أظهر الفحص السابق تغيّر بصمات تسع صفحات Box. تمت مراجعة الصفحات الرسمية المتأثرة، وبقي العقد الذي يعتمد عليه AIRI ثابتاً: OAuth authorization-code مع redirect URI مسجل، تبادل خادمي للرموز، refresh token صالح للاستخدام مرة واحدة ويُستبدل برمز جديد، وواجهة revoke الموثقة تقبل access token. لذلك لم يتغير adapter أو الصلاحيات أو سياسة الإبطال، وبقي Box محجوباً خلف بوابة الأدلة لغياب بيانات اعتماد وجهاز حقيقي.

كانت صفحة Canva التي سُجلت لها مهلة في متابعة سابقة قابلة للجلب في هذه الجولة. أكدت الصفحة الرسمية استمرار فصل public/private apps عن service apps، واشتراط PKCE لتدفق المستخدم، وإصدار refresh token جديد عند كل refresh؛ لم يتغير أي تفعيل أو حالة release بسبب ذلك.

بعد المراجعة، حُدّث `config/provider_docs_baseline.json` إلى البصمات الدلالية الحالية لجميع الروابط الـ52. كما عُدّل الفاحص ليزيل script/style/JSON hydration ووسوم HTML قبل حساب البصمة؛ وبذلك لا تتحول تغييرات build أو analytics إلى drift زائف. أُعيد الفحص مرتين متتاليتين ونجح في المرتين بلا تغيّر أو فشل. هذا التحديث لا يرفع أي مزود إلى `READY` ولا يعد دليلاً على اختبار حي؛ أي تغير دلالي لاحق سيعيد فتح مراجعة العقد عبر workflow `Provider Documentation Monitor`.

## المصادر الرسمية التي تمت مراجعتها

- [Box OAuth 2.0](https://developer.box.com/guides/authentication/oauth2)
- [Box refresh token](https://developer.box.com/guides/authentication/tokens/refresh/)
- [Box revoke access token](https://developer.box.com/reference/post-oauth2-revoke)
- [Canva authentication](https://www.canva.dev/docs/apps/rest-apis/authentication/)
