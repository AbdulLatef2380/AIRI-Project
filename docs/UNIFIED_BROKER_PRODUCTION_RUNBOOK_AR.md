# Runbook تشغيل Unified Integration Broker

هذا الدليل يصف مسار تفعيل بيئة Broker منفصلة وإثباتها. وجوده لا يعني أن النشر أو الفوترة أو IAM أو Secret Manager قد نُفذت. لا تُسجّل في هذا الملف أسراراً أو قيم tokens أو مفاتيح خاصة؛ احفظ الأدلة التشغيلية في نظام الأدلة المصرح به، مع رقم التشغيل ووقت التنفيذ وSHA فقط.

## بوابة ما قبل النشر

قبل أي نشر، يجب إنشاء مشروع Firebase/GCP غير إنتاجي منفصل، ربطه بخطة Blaze، وضع ميزانية وتنبيهات، وتحديد حد `maxInstances` لكل callable. يجب أن تكون قيمة `serverProjectId` صادرة من الخادم، وأن تبقى كل الموصلات محجوبة ما لم توجد وثائق المزود واختبارات المطابقة والدليل الحي المطلوب.

نفّذ الاختبارات المحلية أولاً:

```bash
npm --prefix functions ci
npm --prefix functions test
node --check functions/connections.js
node --check functions/broker/connection-store.js
```

إذا لم يتوفر Firebase CLI أو اعتماد مشروع، فهذه الخطوات هي تحقق محلي فقط وليست دليلاً حياً.

## تهيئة APIs والفوترة

فعّل في المشروع غير الإنتاجي APIs التالية من Google Cloud: Cloud Functions، Cloud Build، Artifact Registry، Firestore، Secret Manager، وFirebase App Check حسب المزود المستخدم. سجّل في evidence record اسم المشروع، قائمة APIs، رقم التشغيل، ونتيجة كل أمر. لا تضع project ID أو أرقام التشغيل في التطبيق.

قبل النشر، أنشئ budget alert وحداً تشغيلياً واضحاً. ميزانية Google Cloud ليست quota hard cap؛ لذلك يجب الجمع بينها وبين `maxInstances` وحدود التطبيق ومراقبة Firestore reads/writes وSecret Manager accesses.

## الأسرار وIAM

أنشئ أسرار `BROKER_<PROVIDER>_CLIENT_SECRET` فقط من خلال Secret Manager. ضع Client IDs العامة في إعدادات Functions المناسبة، ولا تضع Client Secret أو `GITHUB_APP_PRIVATE_KEY` في Git أو APK أو BuildConfig أو callable response. اختبر Secret Manager بقيمة اختبار غير حساسة فقط، ثم نفّذ create/version/read-latest/rotation/clear وسجّل metadata غير السري للعملية.

بعد أول نشر، اكتشف حساب الخدمة الذي يعمل به كل Function من إعدادات النشر، ثم امنحه `Secret Manager Secret Accessor` على الأسرار المطلوبة فقط. لا تمنح الدور على المشروع كله إذا كان الوصول إلى أسرار محددة كافياً. راجع Cloud Audit Logs للتأكد من أن القراءة صدرت من الحساب الصحيح.

## النشر المنفصل

استخدم مشروعاً غير إنتاجي وملف إعداد اعتماد خارج المستودع:

```bash
firebase use <non-production-project>
firebase deploy --only firestore:rules,firestore:indexes,functions
```

لا تنفذ الأمر السابق قبل مراجعة `git diff` ونجاح الاختبارات. لا تستخدم `--force` لتجاوز تحذير قواعد أو فشل نشر. عند الحاجة إلى rollback، أوقف تفعيل الموصل من Registry أولاً، ثم أعد إصدار Functions إلى آخر release معروف، وبعدها افحص أن عمليات التنظيف المحلية لا تزال ممكنة وأن Vault لا يُقرأ من نسخة غير متوافقة.

## App Check وAuth

كل callable في Broker يستخدم App Check وFirebase Auth. بعد النشر، نفّذ مصفوفة منفصلة تسجّل status/code فقط:

1. لا Auth: يجب أن تكون النتيجة `unauthenticated`.
2. Auth صالح بلا App Check: يجب أن تكون النتيجة رفضاً بسبب App Check.
3. App Check صالح بلا عضوية المشروع: يجب أن تكون النتيجة `permission-denied` أو `failed-precondition` حسب callable.
4. Auth منتهي أو مزور: يجب ألا تنفذ العملية.
5. مستخدم صالح ومشروع آخر: يجب ألا يقرأ أو يكتب أو يسرد أي اتصال.

لا تحفظ headers أو JWT أو body في evidence. احفظ فقط request case، timestamp، HTTP/callable code، وrun ID.

## TTL والتحقق من التسرب

يجب أن يحتوي كل مستند مؤقت على حقل Firestore `expiresAt`: العمليات والـleases والـrate counters والجلسات وأحداث Connection Manager. الكود يتعامل مع expiry محلياً حتى لو تأخر حذف Firestore، و`firestore.indexes.json` يعلن TTL لكل مجموعة. بعد النشر، أنشئ بيانات اختبار غير حساسة، انتظر نافذة TTL، ثم تحقق من اختفائها من خلال Admin SDK أو Cloud Console دون استخراج قيمة سرية.

الرموز لا تظهر في metadata أو الأحداث أو logs. `DEVICE_HPKE` يعيد ciphertext فقط، و`SERVER_VAULT` لا يعيد refresh token. أي إخفاق في هذه القاعدة يمنع فتح الموصل ويستوجب rollback.

## المراقبة والإنذار

راقب معدل أخطاء callable، `provider_unavailable`، `reauth_required`، فشل health، زمن الاستجابة، Vault reads/writes، Firestore reads/writes، App Check rejects، و429/5xx. اربط كل تنبيه بمالك وعتبة ومدة احتفاظ. لا تسجل request bodies أو authorization codes أو verifiers أو access/refresh tokens.

## سجل الدليل المطلوب للإغلاق

لكل بيئة، احفظ: commit SHA، Firebase project ID، وقت النشر، Cloud Build run ID، أرقام تشغيل الاختبارات، حالة App Check/Auth matrix، نتيجة Secret Manager lifecycle، نتيجة TTL، ولقطة إعدادات IAM المنزوعة منها الأسرار. إذا غاب أي عنصر، تبقى بوابة القسم الثالث `EXTERNAL_REQUIRED` ولا تُعلن Production Release.

## التراجع

عند ارتفاع الأخطاء أو كشف وصول غير صحيح:

1. أوقف provider من Registry أو أوقف المسار المتأثر، دون حذف metadata.
2. امنع refresh/accessToken للمسار المتأثر، واترك revoke/disconnect والتنظيف المحلي متاحين.
3. أعد Functions إلى آخر نسخة معروفة، ثم تحقق من توافق schema وTTL.
4. دوّر السر المتأثر من Secret Manager، ولا تعِد استخدام القيمة المكشوفة.
5. راجع Audit Logs وApp Check rejects وmembership changes.
6. لا تعِد التفعيل حتى تنجح مصفوفة العزل وhealth وrevoke في البيئة غير الإنتاجية ثم تُحفظ أدلة جديدة.
