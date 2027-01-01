# دليل ربط الموصلات بدون بطاقة دفع

> لم يُختبر أي اتصال حي بعد. خطوات لوحات المزودين قد تتغير.

## 0. قبل البدء
- ارفع التعديلات الثلاثة إلى GitHub: `firebase.json` و`android_build.yml` و`deploy_app_links.yml`.
- اختبر OAuth بنسخة **release.apk** لأن توقيعها ثابت. تحتاج أسرار `KEYSTORE_BASE64` و`STORE_PASSWORD` و`KEY_ALIAS` و`KEY_PASSWORD`. لا ترسل هذه القيم لأحد.
- نسخة debug من CI لا يظهر لها مفتاح ثابت في المشروع، فاستخدمها فقط لتجربة لصق التوكن.

## 1. رابط الرجوع (App Link)
1. من Firebase Console: Project settings ثم Service accounts ثم Generate new private key.
2. في GitHub: Settings ثم Secrets and variables ثم Actions. أضف السر `FIREBASE_SERVICE_ACCOUNT` وفيه محتوى الملف كاملاً، ثم احذف الملف من جهازك.
3. أضف المتغير (Variable) `OAUTH_APP_LINK_HOST` = `fir-96852.web.app`
4. خذ بصمة SHA-256 لمفتاح release (من سجل خطوة التحقق في CI، أو `keytool -list -v -keystore <ملفك>`).
5. شغّل Actions ثم **Deploy App Links** وألصق البصمة.
6. تأكد أن `https://fir-96852.web.app/.well-known/assetlinks.json` يفتح.

ملاحظة: إذا وزعت عبر Google Play فاستخدم بصمة Play App Signing.

## 2. تسجيل المزودين
أضف **Client ID فقط** كمتغير في GitHub. لا تضع أي Client Secret.

`HTTPS` = `https://fir-96852.web.app/oauth/callback`

### Slack — `SLACK_CLIENT_ID`
1. api.slack.com/apps ثم Create New App.
2. OAuth & Permissions: فعّل PKCE (**لا يمكن التراجع عنه**).
3. Redirect URL: `airi://oauth/callback`
4. User Token Scopes: `channels:read` و`users:read`
5. رموز التجديد تنتهي بعد 30 يوماً.

### GitLab — `GITLAB_CLIENT_ID`
1. Edit profile ثم Applications ثم Add new application.
2. Redirect URI: `HTTPS`
3. **ألغِ** خيار Confidential.
4. Scopes: `read_api` و`read_user`

### Dropbox — `DROPBOX_CLIENT_ID`
1. dropbox.com/developers ثم Create app ثم Scoped access.
2. Redirect URI: `airi://oauth/callback` (موصل Dropbox يستخدم هذا الرابط وليس HTTPS).
3. Permissions: `account_info.read` و`files.metadata.read` و`files.content.read` ثم Submit.
4. انسخ App key فقط. تجديد الرمز لا يحتاج secret.

### Discord — `DISCORD_CLIENT_ID`
1. discord.com/developers/applications ثم New Application.
2. OAuth2: فعّل **Public Client**.
3. Redirect: `HTTPS`
4. انسخ Client ID. الصلاحيات المطلوبة: `identify` و`guilds` (قراءة الحساب وقائمة الخوادم فقط).

### Airtable — `AIRTABLE_CLIENT_ID`
airtable.com/create/oauth. Redirect: `HTTPS`، والصلاحية `schema.bases:read`.

### Zoom — `ZOOM_CLIENT_ID`
أنشئ تطبيقاً في marketplace.zoom.us بصلاحيات قراءة فقط و Redirect: `HTTPS`. **اجعله آخر واحد**: قبول Zoom لعميل بلا secret لم أتحقق منه.

## 3. البناء والاختبار
شغّل **AIRI Android CI** على `main`، ثبّت `release.apk`، ثم لكل موصل: اربط، نفّذ قراءة واحدة، افصل، اربط من جديد. جرّب أيضاً رفض الموافقة.
