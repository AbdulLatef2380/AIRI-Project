# تقرير تحقق GEN-UI في AIRI

## قرار الاعتماد

**الحالة الحالية: `NOT_READY_FOR_RELEASE` — GEN-UI ليست runtime-verified بعد.**

تم تنفيذ بوابات المصدر واختبارات JVM وإضافة اختبارات Android instrumentation المطلوبة، لكن هذا المستودع لا يحتوي Android SDK أو Emulator في بيئة العمل الحالية. لذلك لا يجوز تحويل وجود ملفات الاختبار أو نجاح المحاكاة إلى إثبات Android runtime. يصبح التصنيف `runtime-verified` فقط عندما يرفق GitHub Actions تقرير JUnit غير فارغاً وناجحاً لكل أهداف GEN-UI والـInlineExecutionTrace وprocess-death.

## نطاق schema والسياسات

- إصدار schema المدعوم: **GEN-UI schema v1** (`version: 1`).
- العناصر المدعومة تشمل: `stat`, `bar_chart`, `line_chart`, `pie_chart`, `image`, `cards`, `tabs`, `timeline`, `diagram`, `form`, `actions`, `route`, `table`, `checklist`, و`rating`.
- يتم رفض JSON غير الصالح، النسخة غير المدعومة، الحقول غير المعروفة، أنواع الكتل غير المعروفة، المعرّفات المكررة، الحدود المتجاوزة، والـJSON/النص الكبير. عند الرفض يعود العرض إلى النص العادي ولا يُعرض سطح تفاعلي جزئي.
- صور GEN-UI تقبل HTTPS العام فقط. تُرفض localhost وloopback وprivate IP وlink-local وmetadata hosts وuserinfo، ولا تُسجل prompts أو tokens أو credentials أو raw tool arguments أو response content الحساس.
- `local` action UI-only: تحدّث حالة واجهة bounded، تُسجّل observation منقّحة، ولا تستدعي connector أو tool أو network ولا تغيّر بيانات خارجية. الزر ينتقل إلى `SUCCEEDED` ويُعطّل بعد التنفيذ.
- الأفعال الخارجية لا تتجاوز preview/approval و`stageGenerativeUiAction` قبل dispatch.
- streaming لا يفعّل العناصر التفاعلية؛ لا يُعرض GEN-UI إلا بعد اكتمال الرسالة والتحقق من metadata والهوية.
- عند فشل compile أو عدم دعم structured output أو fallback cloud/local، يبقى fallback النصي هو المسار الآمن.

## تصنيف الأدلة

| المجال | التصنيف الحالي | الدليل أو الحالة |
|---|---|---|
| compiler/schema hardening وfuzz/limits | `unit-verified` | اختبارات `GenerativeUiSchemaHardeningTest` و`GenerativeUiCompilerTest` وحدود `GenerativeUiLimits` |
| local/external action separation | `unit-verified` | `GenerativeUiActionSourceGateTest`, `PendingGenerativeUiActionGateTest`, ومسار `GenerativeUiRenderer` |
| local action لا يستدعي network/tool/connector | `integration-verified` من الكود والاختبارات | callback مستقل `onLocalAction` و`ChatViewModel.recordLocalGenerativeUiAction` مع redaction؛ يلزم runtime instrumentation لتثبيت السلوك على APK |
| metadata المتأخرة والترقية من النص إلى GEN-UI | `integration-verified` | `completedMessagePromotesToGenUiWhenTraceMetadataArrivesLater` |
| streaming وعدم إظهار interactive UI قبل الاكتمال | `integration-verified` | مسار `suppressInteractiveUi` واختبارات العرض؛ يلزم Android runtime |
| RTL وجميع كتل GEN-UI | `integration-verified` / `not-verified` runtime | اختبارات Android موجودة في `GenerativeUiRendererTest`؛ لا يوجد تشغيل ناجح في هذه البيئة |
| compact/medium/expanded | `integration-verified` / `not-verified` runtime | اختبار 320/500/720dp؛ الفحص البصري على phone portrait/landscape وtablet ما زال مطلوباً |
| InlineExecutionTrace يظهر فعلياً في chat مع local activity | `not-verified` | توجد اختبارات `AgentLifecycleTrackerPanelTest` ومسار ChatScreen، لكن gate جديدة تطلب JUnit Android ناجحاً للمسار |
| cancellation/timeout/tool wait وعدم النجاح الزائف | `unit-verified` و`integration-verified` من العقود | `ExecutionStatusBus` وAgentLoop tests؛ يلزم سيناريو Android طويل فعلي أثناء streaming |
| correlation message/execution/task/run/activity | `integration-verified` من mapper والعقود | `RuntimeTraceActivityMapper` و`GenerativeUiActionSourceGate`; يلزم runtime evidence |
| عزل المحادثة ومنع الأحداث القديمة | `unit-verified` | تصفية session/execution وbounded buses؛ يلزم اختبار إعادة فتح chat على Emulator |
| rotation/state restoration/process death | `not-verified` | `rememberSaveable` وRoom/durable recovery موجودان؛ يلزم نجاح `DurableTaskProcessDeathTest` مع باقي أهداف GEN-UI على CI |
| performance: frame drops/recomposition/native memory/ANR/scroll/image loading | `not-verified` | لا توجد قياسات Android فعلية في هذه البيئة؛ لا تُستنتج من المحاكاة |
| 5000 trace event والـbuffers والـpending actions | `unit-verified` | حدود state store وAgentEventBus/trace buffers واختبارات dense trace؛ يلزم Android stress run |
| cloud/local/fallback/invalid JSON/partial GEN-UI | `integration-verified` من العقود | payload/compiler/repair tests؛ لا يوجد inference Android فعلي مثبت هنا |
| فصل model capability عن adapter transport | `unit-verified` من العقود الساكنة | `StructuredOutputTransport` مستقل عن اسم المزوّد؛ OpenAI/Anthropic/Gemini وOpenRouter-compatible transport يعلنون wire support، وadapter غير المعلن يرفض native request بأمان؛ لا يوجد تحقق Android فعلي |
| accessibility/TalkBack/contrast/font size/dark-light | `not-verified` | توجد semantics واختبارات accessibility جزئية؛ الفحص المرئي وTalkBack على Emulator مطلوب |

## بوابات الإصدار

أضيفت `scripts/gen_ui_release_gate.py` إلى CI. في source mode تتحقق من أن GEN-UI مربوطة بالـChatScreen خلف rollout مغلق، وأن أهداف Android الأربعة موجودة. في runtime mode لا تمر البوابة إلا بوجود JUnit evidence غير فارغ وناجح لكل:

1. `GenerativeUiRendererTest` لعرض GEN-UI، local action، preview، RTL وbreakpoints.
2. `ContentAwareMessageRendererTest` للـmetadata المتأخرة وfallback/streaming.
3. `AgentLifecycleTrackerPanelTest` لـInlineExecutionTrace والتتبع المرئي.
4. `DurableTaskProcessDeathTest` لاستعادة الحالة بعد إعادة إنشاء مالك المهمة/process boundary.

كما أضيفت regression tests للبوابة نفسها ولـ`airi_scheduler_health.py` و`static_chat_runtime_audit.py` بعد مواءمتهما مع الثوابت والتوقيعات الحالية. أي فشل في Unit أو Integration أو instrumentation أو lint/static analysis أو `git diff --check` يبقى مانعاً للدمج عبر workflow.

## rollout وmetrics

`ExperimentManager.GEN_UI_ROLLOUT` مربوط حالياً بمسار ChatScreen ومفعّل افتراضياً وفق بوابة المصدر الحالية. هذا لا يساوي اعتماداً runtime؛ يجب قبل التوسع التجاري جمع metrics bounded ومنقّحة لـcrash وANR وrejection وtimeout وcancellation وrenderer outcome وtrace-correlation، ثم التوسع على دفعات. لا توجد في telemetry أي prompts أو tokens أو credentials أو محتوى إجابات حساس.

## حالة التنفيذ المحلي

الفحوص التي سبق نجاحها تشمل contracts والمحاكاة واختبارات JVM وprivacy/security scans، كما نجحت بوابة المصدر واختبارات Python الخاصة بها. محاولة `./gradlew test --no-daemon --stacktrace` في هذه البيئة فشلت قبل compilation لأن Android SDK/`ANDROID_HOME`/`ANDROID_SDK_ROOT` غير متاحة؛ لذلك لا يُنسب أي نجاح Android محلي. يبقى التصنيف النهائي المحلي `not-verified`، وليس `runtime-verified`، ولا يوجد commit اعتماد باسم `release: certify gen-ui runtime readiness` قبل نجاح CI الفعلي.

## الأدلة المطلوبة بعد الدفع

- رابط GitHub Actions run الناجح.
- `AIRI-Android-Instrumentation-Evidence` مع JUnit XML وUI dump/logcat.
- `gen-ui-runtime-gate.json` بحالة `PASS` و`classification: runtime-verified`.
- إثبات process-death وrotation/state restoration وعدم وجود crash/ANR.
- نتائج visual/accessibility على portrait/landscape/tablet وRTL وdark/light وfont كبير.
