# تقرير تحقق GEN-UI في AIRI

## النطاق

يغطي هذا التقرير تكامل GEN-UI مع مسار الدردشة، سجل التنفيذ، سجل الوكيل، الحالات التكيفية وRTL، المهام الطويلة، الأخطاء والإلغاء، والأفعال المحلية. لا تُستخدم عبارة «جاهز للنشر» لأي بند لم يُختبر على Android runtime فعلي.

## النتائج

| المجال | النتيجة | الدليل |
|---|---|---|
| ربط الرسالة بـ GEN-UI عند وصول metadata متأخر | تم إثباته على مستوى الاختبار المصدر/التكامل | `ContentAwareMessageRenderer` يعيد حساب `compiledUi` عند تغير message/execution/task/run/suppression، واختبار `completedMessagePromotesToGenUiWhenTraceMetadataArrivesLater` يغطي الانتقال |
| منع GEN-UI أثناء streaming | مصدر-متحقق | مسار streaming يستدعي renderer مع `suppressInteractiveUi=true`، وتظل الهوية تمرر دون تفعيل السطح التفاعلي |
| correlation مع ExecutionStatusBus | متحقق من الكود واختبارات JVM الموجودة | `onGraphStarted` يحفظ task/run/step/message identity؛ اختبارات `ExecutionStatusBusTest` تثبت عزل التنفيذ والتسلسل والإلغاء والمهل |
| correlation مع AgentTraceManager | متحقق من الكود واختبارات mapper/lifecycle الموجودة | `ChatExecutionTraceMapper` يبني trace من snapshot، و`AgentTraceManager` يحتفظ بـ executionId/messageId/sessionId وtimeline؛ اختبارات `ChatExecutionTraceHierarchyTest` و`AgentTraceManagerLifecycleTest` تغطي ذلك |
| semantics والتتبع البصري | جزئيًا متحقق | توجد semantics مخصصة للرسوم والمخططات والعناصر التفاعلية، واختبارات RTL/حالات trace/الخط الكبير في `AgentLifecycleTrackerPanelTest`؛ يلزم تشغيل Android للتحقق البصري على المقاسات الفعلية |
| التخطيط التكيفي compact/medium/expanded | غير مكتمل التحقق runtime | توجد scrollable surfaces وقيود عرض، لكن لا يوجد في هذه الدفعة اختبار snapshot أو اختبار عرض فعلي لكل breakpoint لـ GEN-UI |
| RTL | متحقق جزئيًا | `ChatScreen` وواجهات التتبع تستخدم `LocalLayoutDirection`، واختبارات RTL موجودة لسجل الوكيل؛ يلزم إضافة/تشغيل اختبار RTL مباشر لجميع كتل GEN-UI |
| المهام الطويلة | متحقق من حدود وتصميم trace، غير متحقق runtime | حدود schema وstate store وExecutionTraceBuffer وTaskTrackingCard bounded/lazy؛ توجد اختبارات 5,000 event، لكن لا يوجد تشغيل Android طويل فعلي في هذه البيئة |
| الأخطاء والإلغاء | متحقق من كود واختبارات JVM | `ExecutionStatusBus` يميز `FAILED`, `CANCELLED`, `TIMED_OUT` ويرفض الأحداث المتأخرة؛ الاختبارات تغطي cancellation gate وtimeout وtool cancellation |
| local actions | تم إصلاح التكامل | تبقى UI-only، تتحول إلى `SUCCEEDED` وتُعطّل الزر، ثم ترسل callback مستقلًا إلى ChatViewModel لتسجيل redacted `uiInteraction` مع execution/message/task/run correlation دون staging أو إرسال prompt |
| صور GEN-UI | تم إصلاح سياسة المصدر | HTTPS العام مدعوم، والمضيفات المحلية والخاصة وlink-local وmetadata مرفوضة عند compile؛ اختبارات الوحدة أضيفت لذلك |

## local actions: السلوك المقصود

الفعل المحلي لا يمر عبر `handleGenerativeUiAction` ولا يدخل composer ولا يُنفذ كموصل أو أداة. `GenerativeUiRenderer` يطبّق فقط انتقال حالة bounded داخل `GenerativeUiStateStore`، ثم يستدعي callback مراقبة مستقلًا. `ChatViewModel.recordLocalGenerativeUiAction` يسجل اسم الفعل وأسماء الحقول فقط عبر runtime trace redaction، ويرفض التسجيل إذا لم توجد هوية execution. الأفعال الخارجية بقيت خلف preview والمراجعة و`stageGenerativeUiAction`.

## حالة الاختبارات

تم تنفيذ `git diff --check` بنجاح. توجد اختبارات وحدة وAndroid جديدة/قائمة تغطي compiler، renderer، late metadata، source gate، cancellation، trace lifecycle، RTL، semantics، وTaskTrackingCard. محاولة تشغيل Gradle توقفت قبل configuration لأن الساندبوكس لا يحتوي Android SDK ولا يعرّف `ANDROID_HOME` أو `sdk.dir`. لذلك التصنيف الصحيح حاليًا هو `not runtime-verified` لهذه الدفعة، وليس `passed`.

## القيود المتبقية قبل إعلان الجاهزية

يجب تشغيل unit tests وinstrumentation على بيئة Android صحيحة، ثم إضافة اختبار RTL مباشر لـ GEN-UI واختبار breakpoint compact/medium/expanded، وتشغيل سيناريو طويل حقيقي مع إلغاء أثناء streaming وبعد tool wait. كما يجب فحص أن حدث local action يظهر في واجهة سجل النشاط المرتبطة بالـexecution، لا في السطح التفاعلي فقط. إلى أن يتم ذلك لا يُعلن GEN-UI جاهزة للنشر.

## المصادر الرسمية

- Compose state و`remember`: https://developer.android.com/develop/ui/compose/state
- Compose performance: https://developer.android.com/develop/ui/compose/performance/bestpractices
- Material 3 adaptive design: https://m3.material.io/foundations/adaptive-design/overview
- Gemini structured output والتحقق الدلالي: https://ai.google.dev/gemini-api/docs/structured-output
- Compose semantics: https://developer.android.com/develop/ui/compose/accessibility/semantics
