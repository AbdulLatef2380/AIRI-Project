# خطة استقرار Google وFirebase في AIRI

## النطاق

تغطي هذه الخطة تسجيل الدخول عبر Google Credential Manager، تبادل Google ID token مع Firebase Authentication، تفويض بيانات Gmail وCalendar وDrive، شهادات Android وSHA، إعدادات Gradle و`google-services.json`، Firestore وAnalytics وCrashlytics، وموصلات Google Workspace الموجودة في الكود والكتالوج والوثائق.

هذه الخطة مبنية على فحص المصدر الحالي في فرع `main` وعلى الوثائق الرسمية التالية:

- [1] يجب استخدام Web/server client ID، وتمرير سياق Activity إلى `getCredential`، وإعادة المحاولة مع `filterByAuthorizedAccounts=false` عند `NoCredentialException`.
- [2] يجب تسجيل SHA-1 للتطبيق في Firebase، تفعيل Google provider، تنزيل `google-services.json` المحدث، ثم تمرير Google ID token إلى `GoogleAuthProvider`.
- [3] تفويض الصلاحيات يتم تدريجيًا عبر `AuthorizationClient.authorize`، والنتيجة قد تحتاج `PendingIntent`، ويجب استخدام `revokeAccess` عند الإلغاء، مع مسح token cache عند بطلان token.
- [4] يجب استخدام credential مناسب للمنصة، إرسال access token في `Authorization` header، فحص scopes الفعلية، والتعامل مع انتهاء token.

## النتائج المؤكدة

### P0 — تسجيل الدخول عبر Google

1. **سياق واجهة الدخول غير مضمون في `LoginScreen`.** المسار يستدعي `googleCredentialClient.signIn()` دون تمرير `activity` التي جرى استخراجها من `LocalContext`. هذا يترك Credential Manager ليحاول إطلاق واجهة النظام من سياق Compose قد يكون wrapper أو application context، رغم أن واجهة اختيار الحساب تحتاج سياق Activity أماميًا.
2. **تبادل Firebase نفسه موجود وصحيح بنيويًا.** `AuthService.signInWithGoogleCredential` يستخدم `GoogleAuthProvider.getCredential(idToken, null)` ثم `FirebaseAuth.signInWithCredential`، وهو مطابق للمسار الرسمي. لا يمكن للمستودع وحده إثبات أن Google provider مفعّل في Firebase Console.
3. **إعداد OAuth الحالي قابل للفحص لكنه مربوط بشهادة واحدة فقط.** `google-services.json` يحتوي Android client واحدًا مع SHA-1 واحد وWeb client واحد. هذا يمنع debug أو Play App Signing من العمل إذا لم تكن شهاداتهما مسجلة في Firebase. السكربت يتحقق من وجود شهادة، لكنه لا يثبت تطابق كل variants أو شهادة Play النهائية إلا عندما يمرر CI `--expected-sha1`.
4. **التوقيع الإنتاجي خارج المستودع.** Gradle يقرأ أسرار keystore من GitHub Actions، ولا توجد شهادة محلية يمكن مطابقتها هنا. لذلك يجب أن يكون SHA-1 وSHA-256 لشهادة release/Play App Signing مسجلين في Firebase Console، وأن يعاد تنزيل `google-services.json` بعد أي تغيير.

### P1 — Google data authorization والموصلات

1. `GoogleAuthService` يستخدم `AuthorizationClient` بشكل صحيح مبدئيًا، لكنه يحتفظ بـ`pendingScopes` فقط لكل surface؛ لا يوجد request nonce/record يربط الطلب بالحساب والطلب المتزامن، ما يترك فجوة replay/race.
2. `disconnect()` يمسح الحالة المحلية وCredential Manager state لكنه لا ينفذ revoke موثقًا لمنح Google API. هذا يختلف عن تسجيل الخروج من Firebase؛ هو مساران منفصلان.
3. `GoogleConnector` يعتبر السطح متصلًا من حالة token الذاكرية، ويحول 401 و403 إلى نفس المسار، ولا يعالج 429/`Retry-After`، ولا يجدد token أو يعيد محاولة القراءة مرة واحدة بعد مسح cache.
4. Calendar لا يطبق نافذة `days` أو `timeMax` ولا pagination. Drive لا يهرب apostrophe في query ولا يضع حدودًا/استمرارية للصفحات. Gmail يقرأ `max_results` فقط بينما بعض المسارات legacy تستخدم `max`.
5. `GmailAssistantSkill` يحتاج فصلًا واضحًا بين list وread؛ listing identifiers ليس قراءة محتوى الرسالة.
6. Docs/Sheets/Contacts/Tasks/Meet تظهر في بعض العقود والكتالوج كأنها أسطح مدعومة، بينما بعضها `COMING_SOON` أو بلا adapter مستقل. يجب عدم كشف runtime أو زر Connect لمجرد وجود Google runtime مشترك.

### P1 — Firebase وGoogle Cloud

1. لا توجد داخل المستودع طريقة لإثبات تفعيل Google provider أو قواعد OAuth consent/verification أو API enablement في Firebase/Google Cloud Console.
2. Firestore وAnalytics وCrashlytics موجودة، مع consent افتراضي مغلق في المصدر، لكن إثبات rules المنشورة، project environment، DebugView، Crashlytics delivery، وعمليات account deletion يتطلب بيئة Firebase فعلية.
3. `google-services.json` يحتوي API key علنيًا، وهذا متوقع في تطبيق Android لكنه يحتاج قيودًا في Google Cloud API Credentials بحسب package/SHA وواجهات API المطلوبة؛ لا ينبغي اعتباره سرًا ولا وضع أسرار server-side في APK.
4. إعدادات plugin قديمة نسبيًا مقارنة بسلسلة dependencies الحالية (`firebase-bom 32.8.0`, `google-services 4.4.1`, `crashlytics plugin 2.9.9`) وتحتاج مصفوفة تحديث منفصلة بعد نجاح البناء، لا تحديثًا عشوائيًا أثناء إصلاح الدخول.

## خطة الإصلاح الواحدة

### المرحلة 1 — إغلاق P0 للدخول

- تمرير `Activity` صراحةً إلى `GoogleCredentialManagerClient.signIn` من `LoginScreen`، ورفض المسار برسالة واضحة إذا لم تتوفر Activity.
- إبقاء `serverClientId` من Web OAuth client المولّد بواسطة `google-services` وعدم استخدام Android client ID.
- إبقاء فحص SHA كتشخيص مبكر، لكن توثيق variants المطلوبة: debug، CI release، وPlay App Signing. إضافة فحص CI يطبع SHA من artifact الموقّع ويقارنه بملف Firebase.
- إضافة اختبارات policy تمنع استدعاء Google sign-in من application context، وتتحقق من رسائل `CLIENT_ID_MISSING`, `SIGNING_CERTIFICATE_NOT_REGISTERED`, و`FIREBASE_CONFIGURATION`.
- تحقق خارجي مطلوب من مالك Firebase: تفعيل Google provider، تسجيل SHA-1 وSHA-256 لكل شهادة مستخدمة، تنزيل `google-services.json` الجديد، ومطابقة package `com.airi.assistant` وWeb client ID.

### المرحلة 2 — دورة الهوية والصلاحيات

- إنشاء request record ذري يحتوي surface، scopes، email/account identity، nonce محلي، ووقت انتهاء؛ يستهلك مرة واحدة عند نتيجة Activity.
- فصل identity sign-in عن Google API data authorization كما هو الآن، وعدم اعتبار Firebase login دليلًا على Gmail/Calendar/Drive grant.
- تنفيذ مسار revoke واضح عند disconnect surface/global، مع نتيجة نجاح/فشل مرئية، ثم مسح Credential Manager/token cache والتخزين المشفر.
- عند 401: clear token cache ثم authorize/refresh مرة واحدة فقط. عند 403: إبقاء grant لكن إظهار missing permission. عند 429: `rate_limited` مع احترام `Retry-After` وحدود backoff. عدم تحويل `CancellationException` إلى network failure.

### المرحلة 3 — موصلات Google read-only

- حقن transport قابل للاختبار بدل OkHttp client ثابت.
- توحيد schema إلى `max_results`, `days`, `query`, وIDs typed مع URI path encoding.
- إضافة bounded pagination وbyte limits وresponse parsing لكل Gmail/Calendar/Drive.
- إضافة tests لحالات 200/401/403/429/5xx، malformed JSON، cancellation، expired token، query escaping، pagination، وscope mismatch.
- إبقاء Docs/Sheets/Contacts/Tasks/Meet catalog-only حتى يملك كل سطح adapter مستقلًا، health probe آمنًا، scopes دقيقة، lifecycle/revoke، واختبارات خاصة.

### المرحلة 4 — Firebase/Google Cloud وrelease evidence

- توفير بيئات Firebase منفصلة على الأقل للاختبار والإنتاج، وعدم استخدام production من CI العام.
- التحقق من Firestore rules المنشورة عبر Emulator ثم مشروع اختبار، وتوثيق owner isolation وdeletion flow.
- إثبات consent opt-in/opt-out لـAnalytics وCrashlytics على جهاز، مع عدم تسجيل ID tokens أو access tokens أو raw provider errors.
- ربط release signing وPlay App Signing fingerprints وتحديث `google-services.json` بعد كل تدوير شهادة.
- تحديث dependencies بعد تثبيت baseline، مع تشغيل Android build وunit/lint/instrumentation وauth smoke test على جهاز/محاكي بمستخدم اختبار مصرح.

## حالة التنفيذ في هذه الجولة

- تم إصلاح مسار localization/Android CI السابق في commit `20fa8690` ورفعه إلى `main`.
- تم إصلاح عيب Activity-context في مسار Google login في commit `280475a8` عبر تمرير Activity صراحةً إلى Credential Manager.
- تم التحقق ساكنًا من `google-services.json`: package صحيح، Android OAuth client موجود، SHA-1 موجود، وWeb client موجود.
- لا توجد شهادات keystore محلية في Sandbox، ولا يمكن إثبات SHA النهائي أو تفعيل provider أو نجاح login الحي دون أسرار/Console وجهاز Android.

## بوابات القبول

لا يعتبر دعم Google مستقرًا قبل نجاح كل ما يلي: `verify_google_oauth_config.py`، تطابق SHA من artifact الموقّع، Android unit tests، instrumentation على Activity حقيقية، اختبار Google login مع Firebase test account، authorization لكل surface، 401/403/429/expiry/revoke/cancel، Firestore emulator/rules، وCI Android/Deep Audit.

## المراجع

[1]: https://developer.android.com/identity/sign-in/credential-manager-siwg-implementation "Credential Manager Sign in with Google implementation"
[2]: https://firebase.google.com/docs/auth/android/google-signin "Firebase Google sign-in for Android"
[3]: https://developers.google.com/identity/sign-in/android/authorize-access "Google authorization for user data on Android"
[4]: https://developers.google.com/identity/protocols/oauth2 "Google OAuth 2.0 overview"
