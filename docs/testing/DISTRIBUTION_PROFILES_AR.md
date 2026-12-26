# ملفات توزيع AIRI: Play وDirect

يستخدم AIRI خاصية Gradle `airiDistribution` كحد أمني وقت البناء، وليس كإعداد قابل للتغيير أثناء التشغيل. القيمة الافتراضية هي `play`، وأي قيمة أخرى غير `play` أو `direct` تفشل أثناء تهيئة Gradle.

## Play

```bash
./gradlew -PairiDistribution=play :app:assembleDebug
./gradlew -PairiDistribution=play :app:testDebugUnitTest :app:lintDebug
./gradlew -PairiDistribution=play :app:assembleRelease :app:bundleRelease
```

في Play يولّد `BuildConfig.AIRI_DISTRIBUTION=play` و`ACCESSIBILITY_AUTOMATION_ENABLED=false`، ولا يُعلن `AiriAccessibilityService` في الـ manifest المدمج إطلاقاً (تعريفه في `app/src/accessibilityAutomation/AndroidManifest.xml` ولا يُدمج إلا في Direct مع `-PaccessibilityAutomationEnabled=true`). لا يسجل `ServiceLocator` وكيل Android، ولا يعرض `RuntimeToolCatalog` أدوات `open_app` أو `tap` أو `type_text` أو `scroll_down` أو `go_back`. وأي استدعاء دفاعي يصل إلى façade يرجع نتيجة typed فاشلة بدلاً من محاولة fallback صامتة.

## Direct

```bash
./gradlew -PairiDistribution=direct :app:assembleDebug
./gradlew -PairiDistribution=direct :app:testDebugUnitTest :app:lintDebug
./gradlew -PairiDistribution=direct :app:assembleRelease
```

الأوامر أعلاه تبني Direct **دون** خدمة Accessibility. لتضمينها أضف `-PaccessibilityAutomationEnabled=true`.

Direct هو artifact منفصل معلن للمستخدم، وتبقى Accessibility محكومة بالموافقة والصلاحيات وقرارات `DeviceActionRuntime`. وجود Direct لا يخفف approval أو policy gates.

## الفحص الثابت

```bash
python3 scripts/verify_distribution_profiles.py
```

يفشل الفحص إذا وُجد استدعاء `AccessibilityCommandBridge` خارج ملف bridge نفسه وfaçade التوزيع، أو إذا غاب الربط بين Gradle وBuildConfig وmanifest، أو إذا عُرّفت خدمة Accessibility في أي manifest غير `app/src/accessibilityAutomation/AndroidManifest.xml`.

الفحص ثابت ولا يغني عن معاينة الـ manifest المدمج بعد البناء (`app/build/intermediates/merged_manifests`): يجب ألا يظهر `AiriAccessibilityService` في Play، وأن يظهر في Direct مع العلم. أوامر CI كلها تمرر `-PairiDistribution=play` صراحةً.

## حدود الأدلة

لا يُعد artifact أو instrumentation أو performance دليلاً ناجحاً حتى يُبنى ويُشغّل فعلياً على Android SDK/emulator أو جهاز، وتُحفظ نتيجة مرتبطة بـSHA الإصدار. غياب Android SDK في Sandbox يصنّف Gradle محلياً `BLOCKED` ولا يُحوّل ذلك إلى PASS.
