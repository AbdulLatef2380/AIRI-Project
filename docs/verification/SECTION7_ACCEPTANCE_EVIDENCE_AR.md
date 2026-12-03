# تقرير أدلة قبول القسم السابع — AIRI Unified Integration Broker

**الحالة:** قيد التنفيذ؛ هذا سجل baseline على `main` قبل تغييرات القسم السابع، وليس إغلاقًا نهائيًا.

## نطاق القبول

وفق تقرير المتبقي، القسم السابع هو «الاختبارات والقبول النهائي»، ويطلب تشغيل `npm test`، واختبارات مباشرة لـ`functions/connections.js`، وFirestore Emulator، وcallable auth/App Check وerror mapping، وHPKE interop بين Android/Tink وNode، ومصفوفة lifecycle للموصلات، واختبارات الصلاحيات الثلاث بما فيها `airi_only`، والتحقق من CI والتوقيع والـartifacts، وحفظ الأدلة. المصدر المحلي: `/home/ubuntu/upload/pasted_content_2.txt`، البنود 112–123.

## Baseline قبل التغييرات

- المستودع: `https://github.com/AbdulLatef2380/AIRI-Project.git`
- الفرع والرأس: `main`, `73f7344894ba1257d9e820a87e27eff8fab3fd5f` (`fix: complete connector access translations`).
- أمر الاختبار: `cd functions && npm ci && npm test`.
- النتيجة المحلية: نجاح، **139 اختبارًا، 139 PASS، 0 FAIL، 0 SKIP**. نسخة Node المحلية `v22.13.0`؛ الحزمة وCI يستهدفان Node 20، لذلك يعاد التحقق على Node 20 في GitHub Actions.
- بيئة Sandbox المحلية: لا يوجد Android SDK/ADB ولا Firebase CLI عند الفحص؛ لا يُعد ذلك إثباتًا لاختبارات الجهاز أو Emulator.

## GitHub Actions على HEAD baseline

النتائج التالية تخص SHA `73f7344894ba1257d9e820a87e27eff8fab3fd5f` فقط:

- Architecture Audit — run `47173999851`, `success`: https://github.com/AbdulLatef2380/AIRI-Project/actions/runs/47173999851
- Oracle — run `47173999879`, `success`, artifact `oracle-report`: https://github.com/AbdulLatef2380/AIRI-Project/actions/runs/47173999879
- Deep Audit — run `47173999872`, `success`, artifact `airi-color-inventory`: https://github.com/AbdulLatef2380/AIRI-Project/actions/runs/47173999872
- Android CI — run `47173999902` اكتمل الآن بحالة `failure`: فشلت `Main CI and Release Verification` في `Run unit tests and Android lint`، ونجحت وظائف Extended API 29 (en-US/ar-SA) وAPI 34 (en-US/ar-SA). لم تصل الوظيفة الرئيسية إلى signing أو `apksigner` بسبب فشل الاختبارات. الرابط: https://github.com/AbdulLatef2380/AIRI-Project/actions/runs/47173999902

## أخطاء Android التي كشفها سجل baseline

خطأ `:app:compileDebugUnitTestKotlin` منع استمرار الوظيفة الأساسية إلى مراحل بناء release والتوقيع. الرسائل المسجلة:

- `BrokerCanonicalTest.kt`: لا يمرّر `serverProjectId`، كما تغيب `fingerprint` عن استدعاءات الاختبار السلبية.
- `BrokerTokenServiceTest.kt`: callbacks/المنشئ لا يطابقان التوقيع الحالي، مع `fingerprint` مفقود في vectors.
- `WorkspaceMigrationCoordinatorTest.kt`: `kotlinx.coroutines.test.runTest` غير متاح ضمن test dependencies، و`LocalMigrationStore` يتطلب وسيطَي المشروع ومعرّف الهجرة.

هذه أعطال موجودة على baseline قبل تغييرات المهمة؛ إصلاحها مطلوب كي يمكن تشغيل بوابة Android على الكود الجديد.

## دليل Android المتاح من baseline

- artifact `AIRI-Instrumentation-API29-en-US` في run `47173999902` يحتوي JUnit XML عند `/tmp/airi-instrumentation-api29-en-us/androidTest-results/connected/debug/TEST-emulator-5554 - 10-_app-.xml`: **97 اختبارًا، 0 فشل، 0 أخطاء، 2 متخطّيان** (95 غير متخطٍّ). الرابط: https://github.com/AbdulLatef2380/AIRI-Project/actions/runs/47173999902
- انتهت جميع وظائف Extended في التشغيل نفسه بالنجاح: API 29 en-US وar-SA وAPI 34 en-US وar-SA. عدّاد API 29/en-US محفوظ أعلاه؛ لم يُستخرج عدّاد بقية الوظائف من artifacts في هذه المرحلة.
- artifact `AIRI-Android-Instrumentation-Evidence` من الوظيفة الأساسية احتوى `logcat.txt` فارغًا؛ لا يُستخدم وحده دليلاً على نجاح instrumentation.
- تقرير Phase 7 runtime artifact سجّل 11 من 12 risk كـ`NOT_VERIFIED`، وتقرير coverage كان `BLOCKED` لعدم وجود JaCoCo XML. هذه حالة مصفوفة Android الأوسع وليست بديلاً عن مصفوفة قبول الـBroker في هذا التقرير.
- بوابة release signing و`apksigner` لم تصل إليها الوظيفة الأساسية بسبب خطأ تجميع الاختبارات؛ لا يوجد دليل signing/release artifact على هذا الـrun.

## نتائج التنفيذ المتاحة بعد baseline

اختبارات callable استدعت معالجات Firebase `.run` الفعلية وتغطي auth وApp Check والمدخلات والتوجيه ورفض العضوية وتحويل أخطاء `ConnectionManagerError` دون تسريب نص المزوّد أو stack. كشفت الاختبارات أن `HttpsError` كان يتحول خطأً إلى `internal`؛ أضيف فحص `instanceof HttpsError`. في التشغيل النهائي المحلي عند 2026-12-03 19:10 UTC نجح `cd functions && npm test`: **255 PASS، 0 FAIL، 0 SKIP**، بما فيها المصفوفات واختبارات Figma/Trello المباشرة. تحقق `git diff --check` دون أخطاء.

أُعيد التحقق بالتثبيت النظيف المطابق لـCI: `corepack prepare pnpm@9.15.9 --activate && cd remote-control-tests && pnpm install --frozen-lockfile && pnpm run test:rules`. اكتمل `pnpm install` النظيف على lockfile دون تغييره، وشُغّل Firestore Emulator فعليًا وانتهى exit 0 مع **29 تحققًا ناجحًا** تشمل منع الكتابة/التصعيد وتسريب استعلامات المشاريع والعضويات. أزيل ملف `pnpm-workspace.yaml` غير المتعقب الذي كان يحوي placeholders غير صالحة، وأزيل `firestore-debug.log` المولّد؛ لم يتغير `firestore.rules`.

اختبارات Node HPKE تتحقق من السبعة حقول السياق وترفض السياق و`operationId` المختلفين. أضيف أيضًا `NodeTinkHpkeInteropTest.kt` لاختبار ciphertext الإنتاجي بين Node وTink الحقيقي، مع رفض project وoperationId المختلفين؛ لم يُشغّل هذا الاختبار بعد، لذلك يبقى `NOT_VERIFIED` إلى أن ينجح Gradle CI. أضيفت `kotlinx-coroutines-test` وصُححت callbacks وتواقيع اختبارات Android التي سببت فشل baseline. لا يتوفر Android SDK محليًا.

فُحصت وثائق المزوّدين الرسمية بعد كشف مصفوفة lifecycle خللَي توجيه. توثق Figma endpoint مستقلًا للـrefresh هو `https://api.figma.com/v1/oauth/refresh` مع HTTP Basic وform-urlencoded، منفصلًا عن token exchange؛ لذلك عُدّل التنفيذ لاستخدام `refreshEndpoint` [1]. في دليل Trello OAuth2 يظهر `https://auth.atlassian.com/oauth/token` في قائمة endpoints وعينات الكود، لكن نص الخطوات يذكر `https://auth.atlassian.com/authorize/oauth/token`؛ كما تصف صفحة authorization مسار إصدار user token منفصلًا وتشرح OAuth 1.0 [2] [3]. لم يُختر عنوان لتجاوز هذا التعارض، وأُصلح التنفيذ ليرفض endpoint الغائب قبل أي اتصال شبكي.

محاولة استعراض أسماء GitHub Actions Secrets بـ`gh secret list` رُفضت بـHTTP 403. لكن سجل تشغيل Android baseline نفسه أظهر `RELEASE_SIGNING_READY: true` (قيمة منطقية فقط، بلا كشف للأسرار)، ما يثبت أن مجموعة أسرار التوقيع كانت مكتملة لذلك التشغيل. لم تُنفذ خطوة signing أو `apksigner` لأن Gradle unit tests فشلت قبلها؛ لذا لا يوجد دليل قبول للتوقيع حتى نجاح التشغيل الجديد.

## المخرجات النهائية

يُستكمل هذا التقرير بعد الاختبارات والتعديلات، ويجب أن يسجل لكل بند: الأمر كما نُفّذ، النتيجة وعداد PASS/FAIL/SKIP، الفرع والـSHA الكامل، روابط ورموز GitHub Actions، والـartifacts/قيود البيئة. لا يُسجل النجاح اعتمادًا على وجود ملفات الاختبار أو على تشغيل من SHA مختلف. البنود التي تتطلب Firebase Emulator أو Tink/Android runtime أو OAuth/secrets تبقى `NOT_VERIFIED` أو `EXTERNAL_PENDING` حتى يظهر دليل تشغيل مطابق.


## References

[1]: https://developers.figma.com/docs/rest-api/oauth-apps/ "Figma OAuth Apps"
[2]: https://developer.atlassian.com/cloud/trello/guides/rest-api/oauth-2-confidential-client-usage/ "Trello OAuth 2 confidential client usage"
[3]: https://developer.atlassian.com/cloud/trello/guides/rest-api/authorization/ "Trello REST API authorization"
