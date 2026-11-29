# تقرير تنفيذ P2 (من التدقيق)

الحالة: **لم يُبنَ المشروع ولم تُشغَّل الاختبارات** (لا Android SDK ولا شبكة في بيئة التنفيذ). فحصت فقط توازن الأقواس يدوياً. شغّل `./gradlew :app:testDebugUnitTest` قبل الاعتماد.

## ما نُفِّذ
| البند | التغيير | الملفات |
|---|---|---|
| 8.3 | `allows()` لا يستهلك ميزانية المعدل (يفحص وجود رصيد فقط)؛ حذف reflection من `rateLimitSnapshot()` واستبداله بـ`remaining()`؛ إخلاء buckets الخاملة (10 دقائق) | `security/ExecutionFirewall.kt` |
| 8.3 | صلاحيات جديدة `READ_EMAIL` و`READ_DRIVE` و`INVOKE_SKILL`: Gmail/Drive لم يعودا يعتمدان على `READ_FILES`، واستدعاء المهارات لم يعد يعتمد على `MANAGE_SKILLS` | `ScopedPermissionRegistry.kt`، `ToolPermissionPolicy.kt` + اختبارات |
| 8.8 | نقل Referral/Paywall/Retention خارج خيط Main في `onCreate` (Onboarding وExperiment وRemoteModelRegistry تبقى متزامنة عمداً) | `app/AIRIApplication.kt` |
| 8.10 | ABI للـdebug قابل للاختيار `-PabiMode=emulator\|device\|all`؛ الافتراضي arm64 محلياً وx86_64 في CI (`CI=true`)؛ قاعدة proguard صريحة لـ`LlamaNative` | `app/build.gradle.kts`، `proguard-rules.pro` |
| 10.5 | قائمة موحدة `SensitiveApps` بمطابقة على حدود المقاطع (لا `com.sab` ← `com.sabah`) + كشف مقاطع bank/wallet؛ حذف اشتراكات VIEW_CLICKED/FOCUSED/TEXT_CHANGED من الكود والـXML؛ حذف تسجيل نص الحقل المركَّز | `accessibility/security/SensitiveApps.kt` وغيرها |
| 10.6 | `typeText`: يستهدف الحقل المركَّز أولاً، يرفض حقول كلمات المرور، يطلب موافقة للحقول الحساسة (مستلم/مبلغ/حساب/بطاقة… بأربع لغات)، ولا يعيد النص المكتوب في النتيجة ولا في السجل | `AccessibilityCommandBridge.kt`، `SensitiveFieldPolicy.kt`، `NodeActionExecutor.kt` |
| 5.10 (جزئي) | استخراج مساعدات المرفقات من `ChatViewModel` إلى `ChatAttachmentSupport.kt` (−100 سطر). **وجدت وأصلحت خللاً**: كشف WebP وHEIC لم يكن يعمل أبداً (`String(bytes, 8, 12)` تعني offset+length)، وكان يرمي استثناء لملفات 12–19 بايت | `ui/viewmodel/*` + اختبار |
| 4.5 (جزئي) | `NativeInferenceGuard`: علامة ملف قبل نداء llama.cpp الأصلي؛ إن مات التطبيق أثناء **تحميل** نموذج لا يُعاد تحميله تلقائياً عند الإقلاع (يكسر حلقة انهيار)، والتحميل اليدوي يرفع المنع. + إصلاح `if (DEBUG) if (DEBUG)` المكررة (4.6) | `ai/NativeInferenceGuard.kt`، `LlamaManager.kt` + اختبارات |

## لم يُنفَّذ عمداً
- **4.5 الكامل (عملية `:llama` منفصلة)**: يحتاج خدمة مرتبطة وAIDL وتمرير callbacks للبث ومعرّفات الجلسة؛ بلا بناء وجهاز حقيقي هو أخطر تغيير ممكن على المسار الأساسي. الحارس أعلاه خطوة وسيطة.
- **5.10 الكامل**: تقسيم `ChatViewModel` إلى GenerationController/StreamPublisher/SessionLoader بلا مترجم مخاطرة عالية؛ استُخرجت وحدة واحدة نقية فقط. `ChatViewModel` ما زال ~7160 سطراً.
- **10.5 قائمة السماح التي يديرها المستخدم**: قرار منتج وواجهة، لم أبدأ به. بدلاً منه وُسِّعت القائمة السوداء بالكشف على مقاطع الحزمة.
- بنود P2 الأخرى المذكورة في جدول الخطة (5.7–5.9، 1.9–1.10، ترحيل SecureStorage) لم تُمسّ.

## ملاحظات للمراجعة
- تغيير صلاحيات الأدوات: أي مبدأ (agent) غير `agent_loop` كان يستدعي مهارات عبر `MANAGE_SKILLS` يحتاج الآن `INVOKE_SKILL`. لم أجد أحداً غيره.
- تقليص أحداث الوصول يعني أن `ScreenState.eventType` لن يكون `VIEW_*` بعد الآن؛ بحثت ولم أجد مستهلكاً لها خارج `AccessibilityStressRuntime` (يحقنها يدوياً).
- فحص `bank`/`wallet` قد يحجب تطبيقات غير مالية باسم مشابه؛ هذا الاتجاه الآمن، وقائمة السماح للمستخدم هي الحل الدائم.
