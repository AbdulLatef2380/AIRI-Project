# حالة تنفيذ خطة موحّد الموصلات — 2026-12-02

هذا التقرير يصف التغييرات المثبتة على فرع `main` بعد إعادة تأسيسها على `3abcb3ed`. آخر رأس موثق في هذه النسخة هو `27217c67` (`docs(broker): reconcile roadmap with architecture audit`). لا يعني وجود ملفات أو اختبارات أن التكامل الإنتاجي أو النشر قد اكتمل.

## حالة المراحل

**M0 — تثبيت العقد:** منفذ في طبقة العقد والاختبارات المحلية، مع إبقاء التفعيل fail-closed. أضيفت سياسة حالات وأدلة المزودين، والتحقق من نطاقات الصلاحيات، ومخازن metadata آمنة، وعقود Android المتوافقة مع سجل Functions. لا يعني ذلك اعتماد مزود أو نجاح تكامل خارجي حي.

**M1 — إثبات Adapter واحد:** مراجعة وثائق Box الرسمية موثقة في `docs/verification/BOX_OAUTH_DOCS_EVIDENCE_2026-12-02_AR.md`. تشمل المراجعة دورة الرموز ونقاط النهاية الموثقة، لكنها لا تثبت اختبار بيانات اعتماد حقيقية، أو دورة حياة على جهاز، أو توافق HPKE بين Android وNode. لذلك Box بحالة `DOCS_VERIFIED` فقط ويظل محجوبًا. Asana وTodoist وبقية الموصلات غير موثقة في هذه الجولة.

**M2 — توحيد Android والخادم:** أضيف مخزن Firestore لبيانات الاتصال المؤسسية، وجلسات تفويض ذرية أحادية الاستخدام، وعمليات compare-and-set وسجل أحداث آمن، مع منع وصول العميل إلى المجموعات الجديدة وسياسة TTL للجلسات. كما يمنع Android عرض أداة تنفيذية عند ثبوت نقص نطاقها. لم يوصل ConnectionManager إلى callable إنتاجي؛ لا يتوفر حاليًا مصدر موثوق لإثبات عضوية المستخدم في المشروع. استخدام `projectId` المرسل من العميل وحده غير آمن ولا يُعد إثباتًا.

**M3 — adapters متخصصة لـGoogle/Microsoft وGitHub:** أضيفت طبقة سياسات OAuth متخصصة حتمية في `functions/broker/specialized-adapters.js`، تشمل authorization/state/PKCE/token/refresh وتصنيف الأخطاء، مع اختبارات مزود-specific حتمية. لم تُربط بالتفعيل الإنتاجي بعد؛ تظل الموصلات محجوبة إلى أن يكتمل اختبار الاعتماد والجهاز ودورة health/revoke الحية.

**M4 — Vault اختياري:** نُفذ `GcpSecretVault` في `functions/broker/secret-vault.js` باستخدام Google Secret Manager، مع أسماء أسرار مشتقة من hash لعزل `airiUserId + projectId + providerId + connectionId`، وتدوير versions وقراءة latest والحذف. يرفض `ConnectionManager` وضع `SERVER_VAULT` دون Vault محقون فعليًا. التنفيذ والاختبارات fake مثبتان محليًا، لكن اختبار Google Secret Manager الحي محجوب حاليًا لأن مشروع `fir-96852` بلا حساب فوترة.

**M5 — بوابة CI قابلة للتوسع:** منفذ محليًا. أضيف manifest لجميع الموصلات التسعة وبوابة تتحقق من تطابق الجرد والأدلة ومحاولات التفعيل، وربطت بسير عملي CI. نجحت البوابة مع 9 موصلات محجوبة و0 مفعّلة.

## مطابقة المرفق مع المصدر الحالي

المرفق كان مراجعة استطلاعية بتاريخ 2026-12-02، وذكر أن `functions/broker` لا يملك Registry غنيًا أو Connection Manager دائمًا أو Vault أو lifecycle موحدًا. هذه النقاط كانت فجوات صحيحة عند وقت المراجعة، ثم أُغلقت في commits لاحقة على `main`: أضيف Provider Adapter Registry وعقود الأدلة والنطاقات، وأضيف Connection Manager مع Firestore repository وCAS وجلسات تفويض أحادية الاستخدام، ونُفذ `GcpSecretVault`، وأضيفت سياسات Google/Microsoft/GitHub واختباراتها. لذلك لا يصح اعتبار نص المرفق لقطة الحالة الحالية، ولا يصح في الوقت نفسه اعتبار التنفيذ المحلي تكاملًا حيًا.

المصدر الحالي يعرّف **34 سطح موصل** في `ConnectorDefinition.kt`، وليس 43. هذا هو العدد المعتمد في التقرير والبوابة. التصنيف إلى Google/Microsoft/GitHub وdirect PKCE وconfidential broker وAPI-key/MCP بقي تصنيفًا معماريًا، وليس دليل تفعيل. بوابة الإصدار الحالية تمنع تفعيل جميع الموصلات التسعة الموجودة في manifest حتى تكتمل أدلة الوثائق والاعتماد والجهاز.

أُغلقت محليًا البنود المشتركة التالية: عزل المفتاح المركب `airiUserId + projectId + providerId + connectionId`، التحقق المنفصل للصلاحيات المطلوبة والممنوحة، الحالات `CONNECTED_UNVERIFIED` و`HEALTHY` و`DEGRADED` و`REAUTH_REQUIRED`، تنظيف الاتصال حتى عند فشل revoke الخارجي، منع تسرب الأسرار والأخطاء الخام، وتدوير أسرار Vault مع اختبارات fake. كما أثبتت اختبارات Node خصائص HPKE وreplay وidempotency وrefresh lease وscope gate وVault.

لم يُغلق بعد: callable إنتاجي يربط ConnectionManager بمصدر عضوية مشروع موثوق، اختبار HPKE بين Android/Tink وNode على جهاز، دورة OAuth حية لأي مزود، health/revoke حي، اختبار Firebase/App Check/Auth بعد النشر، واختبار Secret Manager الحقيقي. السبب ليس نقص عقد برمجي فقط؛ لا يوجد في المصدر مسار موثوق لعضوية المشروع، ومشروع Firebase لا يملك حساب فوترة، ولا توجد بيانات اعتماد اختبار أو جهاز فعلي.

## الحماية وحدود التفعيل

متغير `BROKER_ENABLED_PROVIDERS` أصبح طلبًا لا تفويضًا: يرفض runtime إدراج أي موصل لا يحقق حقول سياسة الإصدار، وتظل كل الموصلات الحالية محجوبة. كذلك يشترط ConnectionManager authorizer موثوقًا، ويمنع التشغيل الإنتاجي دون مخزن دائم، ويرفض التخزين الخادمي غير المنفذ. يمكن تنظيف الاتصال محليًا حتى إذا كان موصله معطلًا، ولا تُكشف تفاصيل أخطاء المزود في metadata أو سجل الأحداث.

## الاختبارات والقيود

نجحت اختبارات `npm test` داخل `functions`: **87 اختبارًا، 0 فشل**، بما فيها اختبارات adapters Google/Microsoft/GitHub وSecret Vault وConnectionManager. نجحت بوابة الأدلة `node scripts/provider_evidence_gate.js --json` مع **9 محجوبة و0 مفعّلة**، ونجحت اختبارات البوابة المنفصلة ضمن المجموعة. ملفات JSON الخاصة بالmanifest وفهارس Firestore و`functions/package.json` صالحة، وكذلك فحص `git diff --check`.

تعذر تشغيل اختبار Android/Gradle لعدم وجود Android SDK في بيئة التنفيذ (`SDK location not found`). هذا ليس فشل compilation، ولا يدل على نجاح اختبار Android. لا تتوفر أيضًا بيانات اعتماد Box، أو جهاز فعلي، أو Firebase موصول لاختبار العضوية أو النشر. لذا لم يُجر اختبار حي للمزود أو نشر، ولم تُفعّل أي موصلات.

## فحص Firebase/GCP الحي في 2026-12-03

تم تسجيل الدخول إلى Cloud Shell بالحساب `xwenbrr@gmail.com`، وتحقق Cloud Shell من أن المشروع هو `fir-96852`، رقم المشروع `93237507759`، وحالته `ACTIVE`. أظهر اكتشاف حسابات الخدمة الحساب الموجود `firebase-adminsdk-fbsvc@fir-96852.iam.gserviceaccount.com`؛ لم تُمنح له صلاحيات جديدة.

فشل أول تفعيل لـ`secretmanager.googleapis.com` قبل أي تغيير بسبب `UREQ_PROJECT_BILLING_NOT_FOUND`: لا يوجد حساب فوترة مرتبط بالمشروع. وبذلك لم تُفعّل Secret Manager أو Cloud Functions/Build/Artifact Registry في هذه الجولة، ولم تُنشأ أسرار، ولم تُمنح أدوار IAM، ولم يُنفذ `firebase deploy`. هذا مانع خارجي قابل للتحقق، وليس فشلًا في كود Vault.

## البناء والتوقيع التجاري

ملف `.github/workflows/android_build.yml` يفرض على فرع `main` وجود الأسرار الأربعة `KEYSTORE_BASE64` و`STORE_PASSWORD` و`KEY_ALIAS` و`KEY_PASSWORD`، ثم يتحقق من APK الموقع عبر `apksigner` وينشر release artifacts فقط عند نجاح ذلك. لا توجد هذه القيم في بيئة Sandbox ولا يجوز طلبها أو كشفها في المحادثة. لذلك لا يمكن إعلان نجاح التوقيع من البناء المحلي، ولا يُعد APK غير موقع مرشحًا تجاريًا. الحل هو أن يضيف مالك المستودع الأسرار عبر GitHub Actions Secrets، ثم يعاد تشغيل Android CI على `main` ويُتحقق من خطوة `apksigner` وartifact وSHA256 دون كشف keystore أو كلمات المرور.

## حالة CI للرأس `27217c67` وقت تحديث التقرير

نجح `AIRI Oracle` تشغيل `#903`، ونجح `AIRI Architecture Audit`/`semgrep` تشغيل `#1656`. بقي `AIRI Deep Audit` تشغيل `#1639` و`AIRI Android CI` تشغيل `#2614` قيد التنفيذ وقت الفحص. لم يصل Android CI إلى خطوة `Require release signing on main` أو `apksigner`، ولم يظهر release APK/AAB موقّع؛ لذلك لا يُسجل البناء أو التوقيع التجاري كنجاح.

## طريقة إغلاق البنود المتبقية

1. ربط حساب فوترة بالمشروع `fir-96852` من Google Cloud Billing، ثم إعادة تفعيل `secretmanager.googleapis.com` و`cloudfunctions.googleapis.com` و`cloudbuild.googleapis.com` و`artifactregistry.googleapis.com`.
2. بعد النشر الأول، اكتشاف runtime service account من إعداد Function المنشورة، ومنحه `roles/secretmanager.secretAccessor` على الأسرار المطلوبة فقط، وعدم استخدام `firebase-adminsdk` إلا إذا أثبتت إعدادات Function أنه الحساب الفعلي.
3. تحديد مصدر عضوية المشروع في Firestore أو خدمة موثوقة موجودة في المصدر. إذا لم يوجد، يبقى callable محجوبًا fail-closed؛ لا يجوز اختراع collection أو اعتبار `projectId` القادم من العميل إثباتًا.
4. نشر Functions بعد نجاح الاختبارات، ثم اختبار 401/403 وAuth وApp Check وTTL وreplay وhealth/revoke وسجل الأحداث، مع اختبار Secret Manager create/version/access/delete بقيمة اختبار غير حساسة وعدم تسجيلها.
5. توفير جهاز Android وبيانات اعتماد sandbox للمزود المراد إثباته، ثم اختبار exchange وrefresh rotation وexpired/revoked/wrong-scope/outage/crash recovery وHPKE interop. لا يُفعّل الموصل في manifest قبل نجاح بوابة الأدلة.
6. إضافة أسرار توقيع Android الأربعة إلى GitHub Actions Secrets من مالك المستودع، ثم انتظار Android CI حتى ينجح build الموقع و`apksigner verify` ونشر artifacts. لا يمكن إتمام هذه الخطوة من Sandbox ولا ينبغي إنشاء keystore تجريبي لتمثيل توقيع تجاري.

إصلاحات checksum السابقة موجودة في `main` ابتداءً من `3abcb3ed`؛ لم تُكرر ضمن تغييرات هذا التقرير.

**النتيجة:** دفعة الأساس الآمنة وVault البرمجي والعقود المحلية مثبتة، لكن M1 وM2 الحي وM3 وM4 الحي ما زالت محجوبة أو مؤجلة لأسباب موثقة، بينما M5 يعمل كحاجز إصدار. لا يجوز إعلان جاهزية النشر أو تفعيل موصل اعتمادًا على هذه الاختبارات وحدها. يلزم أولًا ربط حساب فوترة بالمشروع، ثم تفعيل APIs ومنح أقل صلاحية لحساب runtime الفعلي، مع توفير مصدر عضوية/ملكية مشروع موثوق وبيانات اعتماد وجهاز اختبار لإكمال الربط الحي والتحقق الخارجي.
