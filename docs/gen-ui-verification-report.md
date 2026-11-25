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
| semantics والتتبع البصري | متحقق مصدر/اختبار Android مضاف، غير متحقق runtime في هذه البيئة | أضيفت أوصاف صريحة لـ stat/pie/timeline/table/checklist وحالة tabs، مع الحفاظ على semantics الرسوم والأفعال؛ اختبار `allGenerativeUiBlocksRemainReadableInRtl` و`remainingGenerativeUiBlocksRemainReadableInRtl` يغطيان جميع أنواع الكتل عبر payloadين |
| التخطيط التكيفي compact/medium/expanded | متحقق منطقياً واختبار Android مضاف، غير متحقق runtime في هذه البيئة | `GenerativeUiRenderer` يحدد breakpoint من قيود العرض، يقيد السطح الموسع إلى 840dp، ويحافظ على horizontal scrolling للجداول/tabs/diagram؛ اختبار `breakpointSemanticsAreReportedForCompactMediumAndExpanded` يغطي 320/500/720dp |
| RTL | متحقق باختبار Android مضاف، غير متحقق runtime في هذه البيئة | الاختباران المباشران يقدمان كل كتل GEN-UI تحت `LocalLayoutDirection.Rtl` ويتحققان من ظهور labels والمحتوى؛ يلزم تشغيل instrumentation فعلي |
| المهام الطويلة | متحقق من حدود وتصميم trace، غير متحقق runtime | حدود schema وstate store وExecutionTraceBuffer وTaskTrackingCard bounded/lazy؛ توجد اختبارات 5,000 event، لكن لا يوجد تشغيل Android طويل فعلي في هذه البيئة |
| الأخطاء والإلغاء | متحقق من كود واختبارات JVM | `ExecutionStatusBus` يميز `FAILED`, `CANCELLED`, `TIMED_OUT` ويرفض الأحداث المتأخرة؛ الاختبارات تغطي cancellation gate وtimeout وtool cancellation |
| local actions | تم إصلاح التكامل وممر النشاط | تبقى UI-only، تتحول إلى `SUCCEEDED` وتُعطّل الزر، ثم ترسل callback مستقلًا إلى ChatViewModel لتسجيل redacted `uiInteraction`؛ اختبار `acceptedLocalGenUiActionIsVisibleInActivityBusWithCorrelation` يثبت mapper ثم `AgentActivityBus.recentEvents` مع execution/action/parent correlation |
| صور GEN-UI | تم إصلاح سياسة المصدر | HTTPS العام مدعوم، والمضيفات المحلية والخاصة وlink-local وmetadata مرفوضة عند compile؛ اختبارات الوحدة أضيفت لذلك |

## local actions: السلوك المقصود

الفعل المحلي لا يمر عبر `handleGenerativeUiAction` ولا يدخل composer ولا يُنفذ كموصل أو أداة. `GenerativeUiRenderer` يطبّق فقط انتقال حالة bounded داخل `GenerativeUiStateStore`، ثم يستدعي callback مراقبة مستقلًا. `ChatViewModel.recordLocalGenerativeUiAction` يسجل اسم الفعل وأسماء الحقول فقط عبر runtime trace redaction، ويرفض التسجيل إذا لم توجد هوية execution. الأفعال الخارجية بقيت خلف preview والمراجعة و`stageGenerativeUiAction`.

## حالة الاختبارات

تم تنفيذ `git diff --check` بنجاح. أضيفت اختبارات JVM لمسار mapper → `AgentActivityBus`، واختبارات Android مباشرة للـRTL وجميع كتل GEN-UI ومقاسات 320/500/720dp. محاولة `./gradlew :app:testDebugUnitTest --no-daemon` توقفت قبل configuration لأن الساندبوكس لا يحتوي Android SDK ولا يعرّف `ANDROID_HOME` أو `sdk.dir`. لذلك التصنيف الصحيح حاليًا هو `source/test-added` مع `not runtime-verified`، وليس `passed`.

## القيود المتبقية قبل إعلان الجاهزية

يجب تشغيل unit tests وinstrumentation على بيئة Android صحيحة، ثم فحص assertions بصرياً على emulator، وتشغيل سيناريو طويل حقيقي مع إلغاء أثناء streaming وبعد tool wait. كما يجب اختبار `InlineExecutionTrace` نفسه على شاشة الدردشة في runtime، وليس الاكتفاء بإثبات وصول الحدث إلى `AgentActivityBus`. إلى أن يتم ذلك لا يُعلن GEN-UI جاهزة للنشر.

## المصادر الرسمية

- Compose state و`remember`: https://developer.android.com/develop/ui/compose/state
- Compose performance: https://developer.android.com/develop/ui/compose/performance/bestpractices
- Material 3 adaptive design: https://m3.material.io/foundations/adaptive-design/overview
- Gemini structured output والتحقق الدلالي: https://ai.google.dev/gemini-api/docs/structured-output
- Compose semantics: https://developer.android.com/develop/ui/compose/accessibility/semantics
