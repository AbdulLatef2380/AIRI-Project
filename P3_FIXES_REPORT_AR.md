# تقرير جولة P3 (إكمال بنود الخطة المتبقية)

**مهم:** لم يُبنَ المشروع ولم تُشغَّل اختبارات (لا Android SDK ولا مترجم Kotlin في بيئتي). فحصتُ توازن الأقواس فقط. ابنِ وشغّل الاختبارات قبل الدمج.

## نُفِّذ
| البند | التغيير | الملفات |
|---|---|---|
| 5.9 / 8.1 | استبدال `runBlocking + withContext(IO)` بمساعد `ioBlocking`: المستدعي خارج Main ينفّذ مباشرة، ومستدعي Main يُسجَّل بخطأ واضح (ويعمل عبر القفز إلى IO حتى لا تُحجب الكتابة عند الإقلاع). لم أحوّل الدوال إلى `suspend` ولم أستبدل `@Synchronized` بـMutex (تغيير واسع بلا بناء). | `agent/durable/DurableTaskRoomStore.kt` |
| 5.8 | عدم لمس `ServiceLocator.artifactManager` لرسائل لا تحوي `airi://artifact/` | `ui/screens/ChatScreen.kt` |
| 5.7 | طيّ الرد الأطول من 12000 حرف إلى ~8000 مع زر «عرض المزيد»، والقص عند حد فقرة وخارج أي code fence + اختبار وحدة | `ui/text/LongResponseCollapsePolicy.kt`، `ChatScreen.kt`، `test/.../LongResponseCollapsePolicyTest.kt` |
| 8.6 | قواعد: قائمة سماح وأحجام لوثيقة preferences؛ الحذف الناعم للذاكرة لا يقبل `content`/`provenance`؛ `provenance` اختياري. والعميل يحذف الحقلين فعلاً (`FieldValue.delete()`) لأن `merge` كان يُبقي النص القديم. | `firestore.rules`، `sync/CloudSyncCoordinator.kt` |
| 5.11 (جزئي) | JankStats في debug فقط (فئة في `src/debug` تُستدعى بالانعكاس) | `app/src/debug/.../JankMonitor.kt`، `app/build.gradle.kts`، `MainActivity.kt` |

## تصحيحات لتدقيقي السابق
- **1.10:** كشف الدورات موجود في `SkillRegistry.detectCircularDependencies` (يُستدعى عند التثبيت). لا عمل مطلوب.
- **2.3 (جزئي):** رابط `airi://agent/run/{id}` يبحث في سجلات التشغيل المحلية فقط ويرجع لقائمة السجلات إن لم يجد المعرّف، فلا مشكلة ملكية محلياً. بقي App Links وهو يحتاج `assetlinks.json` من جهة الخادم.

## لم يُنفَّذ (وسبب كل بند)
- ترحيل `SecureStorage` إلى Tink: خطر فقدان توكنات المستخدمين دون اختبار على جهاز، يحتاج خطة ترحيل مع قراءة مزدوجة.
- 3.4 الخوادم المحلية في release، 1.9 فرز المهارات في الواجهة، 5.10 تفكيك الأصناف، 4.5 عملية استدلال منفصلة، 10.5 قائمة سماح للتطبيقات: تغييرات تصميمية/واجهة واسعة لا يصح إجراؤها بلا بناء.
- Macrobenchmark في CI.

## ملاحظة اكتشفتها في firestore.rules (لم أعدّلها)
قاعدة `accountDeletionRequests` تشترط `hasOnly(['uid','kind','status','createdAt'])` ثم تفحص `request.resource.data.purchaseToken.size()`. الحقل غير مسموح فالإنشاء سيُرفض على الأرجح. راجعها مع ما يرسله العميل.

## إضافة (الجولة الثانية)
- **1.9 (جزئي):** المهارات الرسمية المبنية على `DefensiveEngineeringSkill` تحمل الوسم `analysis-template`، وشاشة إدارة المهارات تعرض شارة «قالب تحليل» (4 لغات) بجانب محلية/سحابية. لم أدمج المهارات المتشابهة.

## ترحيل SecureStorage إلى Tink (2.2) — المرحلة 1
- **ملفات جديدة** في `security/prefs/`: `TinkPrefsCodec` (تشفير المفاتيح AES-SIV والقيم AES-GCM مع ربط القيمة بمفتاحها والمفتاح باسم الملف)، `TinkSharedPreferences` (واجهة SharedPreferences كاملة)، `SecurePrefs` (المصنع + الترحيل).
- **الترحيل لكل مخزن عند أول فتح:** يُقرأ الملف القديم (`EncryptedSharedPreferences`) ← تُكتب كل الإدخالات + علامة `__airi_migrated_from_esp_v1` في commit واحد إلى ملف `<الاسم>_tink` ← بعد نجاح الـcommit فقط يُحذف الملف القديم. إن مات التطبيق بينهما يُعاد حذف القديم فقط. فشل عابر (مثل جهاز مقفل) يُبقي القديم ويُعاد المحاولة؛ فشل غير قابل للاسترجاع يبدأ فارغاً (`recoveredFromCorruption`).
- **المواقع المحوّلة:** `SecureStorage` (`airi_secure_integrations`)، `ConnectorAuthManager` (`connector_auth_vault`)، `ReferralManager` (`airi_referrals_secure`)، `ExecModePreferences` (`airi_exec_prefs_secure`). `SecurePrefs.openMigrating` هو المكان الوحيد الذي ما زال يستورد `security-crypto`.
- **لم يُحذف** `androidx.security:security-crypto` من `build.gradle.kts` عمداً: يلزم إصدار واحد على الأقل يُشغَّل فيه الترحيل على أجهزة المستخدمين قبل الإزالة (المرحلة 2).
- مفتاح Keystore الرئيسي القديم لا يُحذف (مفتاح Tink الرئيسي `airi_tink_master_v1` مستقل عنه).
- **اختبارات:** `TinkPrefsCodecTest` (JVM): جميع الأنواع، عربي/إيموجي، حتمية المفاتيح، ربط القيمة بمفتاحها والمفتاح بملفه، رفض التلاعب. **غير مجرَّب:** `TinkSharedPreferences` و`SecurePrefs` على جهاز؛ اختبر يدوياً ترقية من نسخة قديمة فيها توكنات (يجب أن تبقى الاتصالات) وتثبيتاً جديداً.

## 3.4 الخوادم المحلية في release (Ollama / LM Studio)
- `LocalEndpointPolicy`: في release يُسمح بـHTTP إلى `localhost` و`*.local` فقط بعد تفعيل المستخدم مفتاح «السماح بـHTTP على شبكتي المحلية» في حوار ربط الخادم (يُحفظ في `airi_local_server_prefs` ويُحمَّل في `AIRIApplication.onCreate`). debug يسمح دائماً كما قبل.
- `network_security_config.xml`: `domain-config` للنص الصريح لـ`localhost` و`local` (مع النطاقات الفرعية) فقط؛ الباقي ما زال HTTPS.
- الواجهة: مفتاح + تحذير صريح بأن الاتصال غير مشفّر (4 لغات)، وتحديث نصَّي المساعدة والخطأ.
- **قيد معروف:** إعدادات الشبكة في Android لا تستهدف نطاقات IP، فعناوين مثل `192.168.x.x` تبقى HTTPS فقط. الحل للمستخدم: اسم `.local` (mDNS) أو HTTPS. لم أضف تثبيت شهادة يدخلها المستخدم لأنه يتطلب TrustManager مخصصاً وقرار أمان منفصل.
- **غير مجرَّب:** لم يُبنَ ولم يُشغَّل؛ اختبر ربط خادم `http://<اسم>.local:11434/v1` على نسخة release مع المفتاح مفعّلاً وغير مفعّل.
