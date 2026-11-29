# تنفيذ بنود P0 من تدقيق AIRI

**ما لم يُفعل:** لم أبنِ المشروع ولم أشغّل اختبارات Gradle ولا أي اختبار على جهاز (لا Android SDK ولا kotlinc في البيئة). الشيء الوحيد الذي شُغّل فعلاً هو اختبار C++ للمساعد `utf8_stream.h` على الجهاز المضيف (g++)، وتحقق بايثون من منطق مطابقة العربية. شغّل `./gradlew :app:testDebugUnitTest` قبل الدمج.

| البند | الحالة | الملفات |
|---|---|---|
| 5.3 `conversationContext` لكل رسالة | منجز | `ui/screens/ChatScreen.kt` |
| 5.1 بث تربيعي | منجز (نشر كل ~48ms مع flush ختامي) | `ui/viewmodel/ChatViewModel.kt` |
| 5.2 وضع البث الأخف | منجز (كتل مكتملة تُحلَّل مرة واحدة + ذيل) | `ui/text/ContentAwareMessageRenderer.kt`، `StreamingTextSplitter.kt` |
| 4.1 JSON في `RemoteModelExecutor` | منجز (org.json: `\uXXXX`، Tab، `\\n`) | `ai/remote/RemoteJson.kt`، `RemoteModelExecutor.kt` |
| 4.2 مهلة 90 ث كلية | منجز (مهلة أول بايت 90 ث + خمول 60 ث) | `RemoteModelExecutor.kt` |
| 1.1 checksum | منجز (هاش على المانيفست القانوني) + Ed25519 جاهز | `ai/skills/SkillPackageVerifier.kt` |
| 10.1 تجمّد UTF-8 | منجز (أطول بادئة صالحة، U+FFFD، `NewString`) | `cpp/LlamaBridge.cpp`، `cpp/utf8_stream.h` |
| 10.2 تأكيد العربية | منجز (تطبيع + عربي/إسباني/صيني) | `accessibility/security/ConfirmationTermMatcher.kt` |
| 8.1 كتابة DB على Main | منجز للمسار المذكور؛ StrictMode في debug | `ChatViewModel.kt`، `app/AIRIApplication.kt` |
| 8.4 App Check | لا تغيير: موجود أصلاً في هذه النسخة (انظر أدناه) | — |

## ملاحظات يجب قراءتها

- **1.1:** لا يوجد مفتاح ناشر في المشروع، فـ`TrustedPublisherKeys.keys` فارغة عمداً. المانيفست الموقَّع يظهر الآن كـ«ناشر غير مُتحقَّق منه» (تحذير) وليس موثوقاً. ثبّت مفتاح Ed25519 العام (32 بايت) هناك لتفعيل الرفض عند فشل التوقيع. صيغة الهاش: SHA-256 لـJSON بعد حذف `checksum` و`signature`، مفاتيح مرتبة تعاقبياً، بلا مسافات.
- **8.4:** النسخة المرسلة فيها `firebase-appcheck-playintegrity` و`installAppCheck()` في `AIRIApplication`، فنتيجة التدقيق (لا appcheck في المستودع) لا تنطبق عليها. لا يوجد في المستودع كود عميل يستدعي `createRemoteSession`، فلم أستطع التحقق من مسار الاقتران. ولم أضف provider للـdebug لأنه يحتاج تقسيم source sets.
- **8.1:** نقل الاستدعاء من `handleGenerativeUiAction` إلى IO. الدالة تعيد الآن `true` بعد التحقق، وفشل الكتابة يُبلَّغ لاحقاً (حالة FAILED + إشعار). بقية `runBlocking` و`@Synchronized` في `DurableTaskManager` لم تُحوَّل إلى suspend/Mutex (إصلاح أوسع، P1/P2).
- **10.1:** لم أغيّر تواقيع JNI إلى `jbyteArray`؛ استبدلت `NewStringUTF` بـ`NewString` من UTF-16 وهو يعالج مشكلة Modified UTF-8. مدخل الـprompt (`GetStringUTFChars`) لم يُمس.
- **5.2:** الكود المفتوح (fence غير مغلق) يُعرض أثناء البث كنص عبر المُصيِّر العادي بدون زر نسخ حتى يُغلق.
- **4.2:** عند انقطاع مفاجئ بعد وصول نص يُعاد `Failure` (والنص الجزئي وصل للواجهة عبر `onToken`)؛ لم أضف حالة «مقطوع» جديدة حتى لا أكسر أي `when` على `RemoteResult`.

## اختبارات أُضيفت
`RemoteJsonTest`، `StreamingTextSplitterTest`، `ConfirmationTermMatcherTest`، `SkillPackageVerifierTest`، و`app/src/main/cpp/tests/utf8_stream_test.cpp`.
