# عقد Computer Use وتدقيق P0

**الحالة:** الكود مكتوب. منطق Kotlin الخالص مختبر على JVM. **البناء (Gradle/APK) واختبار الجهاز لم يُنفَّذا.**

## القاعدة

AIRI يرى ويقترح، والمستخدم يقرر. لا يوجد اقتراح نقر أو سحب أو كتابة داخل تطبيق آخر.

```
موافقة MediaProjection → لقطة عند الطلب → OCR محلي → حجب الأسطر الحساسة
→ اقتراح typed واحد → موافقة المستخدم (معرّف أحادي الاستخدام، دقيقتان)
→ ToolDispatcher.executeNativeDeviceAction → DeviceActionRuntime (تسليم للمستخدم)
```

## مصفوفة مسارات P0

| المسار | Play | Direct | القرار |
|---|---|---|---|
| `AccessibilityExecutionEngine` + `AndroidAgent` | معطّل | خلف العلمين | أضيف فحص التوزيع داخل المحرك |
| `read_screen` عبر Accessibility | معطّل | مسموح بموافقة | أضيف فحص التوزيع في dispatcher |
| `read_screen` عبر لقطة المستخدم | متاح | متاح | يمر عبر `ScreenReadConsent` |
| مطالبة تفعيل Accessibility (بدء، onboarding، permissions) | مخفية | ظاهرة | كانت تظهر في Play |
| `flashlight` / `set_alarm` / `create_note` | موافقة مرتبطة بالمعاملات | كذلك | كانت تُرفض دائماً في Play |
| `open_app` / `prepare_message` | تأكيد على الشاشة ثم تنفيذ مرة واحدة | كذلك | يتطلب `-PdeviceActionRuntime=true` |

## أعلام البناء

| العلم | الافتراضي | الأثر |
|---|---|---|
| `-PairiDistribution=play\|direct` | `play` | قيمة أخرى تُفشل التهيئة |
| `-PaccessibilityAutomationEnabled=true` | `false` | يعمل مع `direct` فقط |
| `-PdeviceActionRuntime=true` | `false` | يفتح تسليم الأفعال الأصلية |

## حدود معروفة

- MediaProjection لا يكشف اسم التطبيق الظاهر، فلا تنطبق قوائم حظر التطبيقات على اللقطة. الحماية: `FLAG_SECURE`، ومرشّح المحتوى، وموافقة المستخدم. المرشّح ليس ضماناً.
- أسطر العربية بلا إحداثيات، فلا تُظلَّل ولا تُطمس في المعاينة (لكنها تُحجب من النص المرسل إلى النموذج).
- التتبع أحداث حية عبر `ExecutionTraceGateway` بأسماء المراحل فقط، وليس `AgentRun` دائماً.
- أصناف Accessibility ما زالت مترجمة داخل كود نسخة Play (دون تعريف في manifest، فلا يستطيع النظام ربطها).

## قبل نشر Play

1. بناء واختبار على جهاز حقيقي (Android 10 و14 و15).
2. تصريح Foreground Service من نوع `mediaProjection` في Play Console.
3. تحديث Privacy Policy وData Safety.
4. التأكد من أن الـ manifest المدمج لنسخة Play لا يحوي `AiriAccessibilityService`.
5. مراجعة نص السياسة الحالي من مصدره الرسمي.
