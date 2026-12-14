# AIRI — Post-Commit Validation and Remaining Defect Closure

التاريخ: 2026-12-14
الخط الأساس: `0b1af6bc3d273181ab38ccfbf45bef609a597569`

## ما تم تنفيذه

- إصلاح تنسيق `handleAgentLoopStep` في `ChatViewModel.kt` لإزالة `SuspiciousIndentation` مع الحفاظ على مسار dispatch والـqueue والإلغاء.
- تغيير `PromptBuilderHandoffEffect` بحيث لا يستهلك الطلب إلا بعد قبول dispatch. الطلب المرفوض أو الذي يرمي استثناء يبقى مسودة قابلة للتعديل، ولا يعاد إرساله تلقائيًا.
- توسيع `ConversationExecutionCoordinator` ليعطي نتيجة dispatch، ويستدعي callback القبول أو الرفض مرة واحدة لكل محاولة، ويستدعي الرفض عند الاستثناء ثم يعيد تمرير الاستثناء.
- إضافة اختبارات JVM للقبول والرفض والاستثناء والإلغاء وcallback مرة واحدة.
- إضافة اختبار Android instrumentation لتهيئة `PromptDraftComposer` واستبدال tokens على Android Runtime.
- فصل إشارات `LOW_DISK` و`LOW_MEMORY` وضغط الذاكرة وفشل فحص الصحة وcoroutines/agents العالقة إلى `reportHealthSignal`. بقي `reportManual` لمسار فشل coroutine غير المتوقع فقط.
- لم تُعد كتابة إصلاحات baseline الخاصة بـ R8/JNI أو regex؛ تم اختبار/توثيق حدودها فقط حسب طلب المرفق.

## نتائج التحقق

| المجال | النتيجة | الدليل |
|---|---|---|
| whitespace | ناجح | `git diff --check` |
| static core audit | 102/103 | `tools/verify_core_changes.py`؛ الفشل الوحيد هو `Native calendar handoff, approval, identity and evidence` وهو مسار قائم خارج نطاق إصلاح handoff/health الحالي |
| GEN-UI release gate | ناجح | `scripts/gen_ui_release_gate.py` — source-verified |
| privacy policy gate | ناجح | `scripts/privacy_policy_gate.py` — 27 scopes |
| phase 10 gate | لم يكتمل قبل commit | رفضه بسبب working tree غير نظيف؛ يعاد بعد commit على شجرة نظيفة |
| JVM/Android Gradle | غير متحقق | Gradle بدأ لكنه توقف قبل configuration/compilation بسبب `SDK location not found`، ولا يوجد `ANDROID_HOME` أو `local.properties` صالح |
| Android instrumentation | غير متحقق | لا يوجد Android SDK/emulator/ADB في البيئة |
| minified Release/R8 | غير متحقق | لا يوجد Android SDK لبناء variant الفعلي |
| native JNI progress | source-only | توجد `ProgressCallback.onProgress(Int)` وقواعد keep في المصدر، لكن لم يُشغّل APK release أو تحميل native فعليًا |
| VerifyError mapping | غير محسوم | APK و`mapping.txt` الأصليان للتثبيت المتأثر غير متاحين؛ لا يجوز ادعاء تحديد السبب أو حلّه |
| dependency verification | source-verified | `gradle/verification-metadata.xml` يحتوي SHA-256 لـ Compose 1.8.2 artifacts؛ لم يتم تعطيل verification أو توليد metadata جديدة |
| Fast PR / Deep Audit / Android CI | غير متحقق هنا | لا أملك نتيجة تشغيل CI مكتملة في هذه البيئة؛ الدفع يشغل workflows الخاصة بالمستودع، لكن لم تتم مراقبتها أو اعتبارها ناجحة دون artifacts |

## قيود متبقية قبل production-ready

1. يلزم Android SDK وemulator/device لإثبات lint وdebug compilation وinstrumentation وrelease/R8 وnative callback.
2. يلزم APK وmapping المطابقان للتثبيت الذي ظهر فيه `T6.D1.invokeSuspend` لتصنيف VerifyError؛ بدون ذلك يبقى السبب الداخلي `unresolved`.
3. يلزم استكمال/إصلاح فحص calendar handoff الذي ظهر كالفشل الوحيد في `verify_core_changes.py`، وهو غير مرتبط بتعديل المسودة أو telemetry.
4. يلزم قراءة نتائج CI الفعلية وartifacts الخاصة بـ Fast PR وDeep Audit وAndroid CI قبل إعلان الجاهزية الإنتاجية.

لا يستخدم هذا التقرير كلمة "مكتمل" لأي تحقق لم يُنفذ فعليًا.
