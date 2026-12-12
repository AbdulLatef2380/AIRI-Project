# Phase 1 — تدقيق مسارات تنفيذ الجهاز

## نطاق الدفعة

هذه الدفعة تعمل على `main` عند baseline:

```text
954a740f0b50002d54a0d36f86c28c192e008779
```

الهدف هو توثيق المسارات الحية والمستدعين الفعليين، واحتواء تنفيذ Accessibility في الخلفية، وإضافة حواجز اختبار تمنع عودة الحالة السابقة. لا تنقل هذه الدفعة أي أداة إلى `DeviceActionRuntime`، ولا تحذف الطبقات القديمة، ولا تدّعي أن Phase 2 بدأت.

## قرار الاحتواء

كان `AndroidAgent.capability.supportsBackground` يساوي `true`، مع أن الوكيل ينفذ حلقة `AccessibilityExecutionEngine` التي تقرأ الشاشة وتخطط وتنفذ أفعال UI. عُدّل الإعلان إلى `false`، ويُرفض التنفيذ عندما يكون `SubAgentContext.timeoutMs < 0`، لأن `-1` هو sentinel الموثق للمهام الدائمة أو الخلفية.

يصدر الرفض:

```text
background_device_action_blocked
```

لا يوقف هذا التغيير AgentLoop أو المهارات أو الموصلات أو المهام غير الجهازية. كما لا يحذف Accessibility؛ بل يمنع وصول AndroidAgent إلى حلقة UI من سياق خلفي إلى أن تُبنى حوكمة Phase 2.

## خريطة المسارات الفعلية

| المستدعي | المسار التالي | نوع القدرة | حالة Phase 1 |
|---|---|---|---|
| `ServiceLocator.initSubAgentSystem()` | `AndroidAgent` → `AccessibilityExecutionEngine` | LLM-driven UI automation | مسار إنتاجي مسجل، foreground-only بعد الاحتواء |
| `ChatViewModel` | `AgentLoop` → typed device approval → `DeviceApprovalContinuationRuntime` | موافقة durable | الربط الإنتاجي موجود |
| `DeviceApprovalContinuationRuntime` | `targetFingerprint` من `AccessibilityCommandBridge` ثم `ToolDispatcher` | تنفيذ جهاز بعد الموافقة | موجود، لكنه مرتبط بآلية Accessibility القديمة |
| `ToolDispatcher` | `AccessibilityCommandBridge.launchApp/click/typeText/scrollDown/performBack` | UI automation | مسار مباشر يحتاج Phase 2 |
| `CommandRouter` | aliases مباشرة إلى `AccessibilityCommandBridge` | legacy plan/command path | مسار مباشر يحتاج عزلاً لاحقاً |
| `AiriAccessibilityService` | screen state + capability grant + approval recovery | قراءة شاشة وخدمة Accessibility | متصل، ويمنح capability عند الاتصال ويسحبها عند التدمير |
| `LocalBrowserOperator` | لا يُضاف إلى قائمة `ServiceLocator` الحالية | Browser handoff | موجود في المصدر، غير مسجل كـsubagent إنتاجي |
| `BrowserUserTakeoverCoordinator` | `AiriApp` يعرض pending handoff | User Handoff | مسار UI فعلي |
| `AndroidIntentConnector` | `DeviceActionPolicy` ثم `startActivity` | Native Intent/handoff | موصل مسجل، وبعض الحالات تعود `user_takeover_required` كـFailure |
| scheduled workers / voice / skills | Tool runtimes و`ExecutionFirewall` | أدوات عامة | لا يوجد مستدعٍ مباشر مثبت لـ`AndroidAgent` في هذه الدفعة؛ تبقى مراجعة كل caller شرطاً قبل Phase 2 |

## دورة الموافقة الحالية

الربط الإنتاجي المثبت هو:

```text
AgentLoop
  → ALLOW_TYPED_DEVICE_ACTION
  → ChatViewModel.handleAgentApprovalRequest()
  → DeviceApprovalContinuationRuntime.requestApprovalResult()
  → SecurePrefs + DurableTaskManager + target fingerprint
  → explicit UI approval
  → resume(approvalId)
  → ToolDispatcher
```

توجد استعادة بعد توقف العملية من `AIRIApplication` ومن `AiriAccessibilityService`. الفجوة المسجلة ليست غياب مستدعي الموافقة، بل أن نظام الموافقة يعتمد على `AccessibilityCommandBridge.targetFingerprint()`، ثم يعيد التنفيذ إلى `ToolDispatcher` الذي يصل إلى منفذات Accessibility. فصل هذه الآلية عن Accessibility هو عمل Phase 2، وليس جزءاً مخفياً من Phase 1.

## تصنيف الطبقات

- **قراءة شاشة:** `AiriAccessibilityService` و`ScreenContextHolder` و`ToolDispatcher.read_screen`، مع `AccessibilityActionGateway` و`ScreenReadConsent` و`SensitiveScreenContentDetector`.
- **UI automation:** `AccessibilityExecutionEngine` و`AccessibilityCommandBridge` و`CommandRouter` و`ToolDispatcher`.
- **Native Intent:** `AndroidIntentConnector`، إضافة إلى `CalendarTool` و`AlarmTool` وأدوات النظام.
- **Official connectors:** `Connector` و`ConnectorToolBridge` و`ConnectorAuthorizationManager` و`ConnectorBootstrap`.
- **User Handoff:** `BrowserUserTakeoverCoordinator` وواجهة `AiriApp`، مع `LocalBrowserOperator` غير المسجل حالياً.
- **مسار غير موحد بعد:** أي أداة جهاز تدخل مباشرة إلى `AccessibilityCommandBridge` من خارج runtime مستقبلي.

## Manifest والإفصاح

يعلن `AndroidManifest.xml` حالياً:

- `AiriAccessibilityService` مع `BIND_ACCESSIBILITY_SERVICE`.
- `ACTION_ASSIST` و`VOICE_COMMAND` على `MainActivity`.
- Calendar وContacts وstorage وcamera وmicrophone وفق الاستخدامات الموجودة.

ويعلن `accessibility_service_config.xml`:

- `canPerformGestures=true`.
- `canRetrieveWindowContent=true`.
- أحداث `TYPE_WINDOW_STATE_CHANGED` و`TYPE_WINDOW_CONTENT_CHANGED`.
- لا يوجد `flagRequestFilterKeyEvents`.

لا تغيّر Phase 1 هذه الإفصاحات أو تحذف الخدمة. مراجعة Play وملفات flavor تأتي في Phase 6 بعد اكتمال حد التنفيذ واختبار المسار البديل.

## الاختبارات المضافة

أضيف `DeviceExecutionPhase1ContractTest` لاختبار:

1. `AndroidAgent` لا يعلن دعم الخلفية ويرفض sentinel الخاص بالسياق الدائم.
2. ربط الموافقة والاستعادة موجود فعلياً، مع إبقاء فجوة ارتباط target fingerprint موثقة.
3. `LocalBrowserOperator` لا يُعرض كمسار إنتاجي مسجل، بينما واجهة handoff مرتبطة بـ`AiriApp`.
4. المستدعون المباشرون المعروفون لـ`AccessibilityCommandBridge` ما زالوا ظاهرين في inventory، ولا تدّعي الاختبارات أنها migrated.

هذه اختبارات عقد مصدرية JVM. لا تعتمد على جهاز Android أو حساب خارجي، ولا تستبدل اختبارات instrumentation المطلوبة لاحقاً.

## بوابة الخروج إلى Phase 2

لا تُعتبر Phase 1 مكتملة إلا إذا تحققت الشروط التالية:

- baseline وHEAD موثقين، والشجرة نظيفة قبل بدء الدفعة.
- تقرير المستدعين والمسارات محفوظ في هذا الملف.
- `AndroidAgent.supportsBackground=false`، والتنفيذ الخلفي مرفوض صراحة.
- ربط الموافقة الإنتاجي مثبت، والفجوة المرتبطة بـAccessibility موثقة.
- `ToolDispatcher` و`CommandRouter` ومسارات `AccessibilityExecutionEngine` مصنفة كمسارات legacy مباشرة، لا كـruntime موحد.
- حالة `LocalBrowserOperator` الإنتاجية لا تُفترض من وجود الصنف؛ التسجيل الفعلي موثق.
- اختبارات العقد و`git diff --check` ناجحة.
- لم يُحذف كود قديم ولم تُنقل أدوات إلى Phase 2 دون عقد.

## ما لم تنفذه Phase 1

- لا يوجد `DeviceActionRuntime` بعد.
- لم تُفصل `DeviceApprovalContinuationRuntime` عن `AccessibilityCommandBridge` بعد.
- لم تُنقل `open_app` أو الرسائل أو التقويم أو المنبه إلى Native adapters موحدة.
- لم تُنشأ Chrome extension، ولا يُفترض دعم Chrome Android لها.
- لم تُنشأ Play/Direct flavors.
- لم تُعلن نتيجة CI أو اختبار جهاز فعلي قبل تشغيلها فعلاً.

## قرار الترحيل

بعد اجتياز بوابة الخروج، تبدأ Phase 2 بعقود capability و`Capability Admission` و`Shared Execution Governance`، مع Preview وopaque permit منذ البداية. لا يجوز نقل Adapter مؤثر إلى التنفيذ قبل وجود هذه الحواجز.

## نتائج التحقق في هذه الدفعة

- فحص `git diff --check`: ناجح.
- الفحص المصدري المستقل لحواجز AndroidAgent والموافقة والتسجيل: ناجح.
- تحقق التقرير من baseline والمسارات: ناجح.
- اختبار Gradle المستهدف لـ`DeviceExecutionPhase1ContractTest`: لم يصل إلى compilation. توقّف عند تهيئة المشروع لأن Android SDK غير موجود، وGradle طلب `ANDROID_HOME` أو `sdk.dir` في `local.properties`.
- لم تُعتبر نتيجة Gradle نجاحاً، ولم تُنفذ أي محاولة لإخفاء الفشل أو إنشاء `local.properties` وهمي.
- آثار `.gradle` التي أنشأتها محاولة Gradle أُعيدت إلى حالتها الأصلية. لا توجد تغييرات غير مرتبطة في ملفات `.gradle`.

لذلك تكون حواجز المصدر والتغيير مكتملة، بينما تبقى بوابة اختبار JVM الآلي معلقة حتى تتوفر بيئة Android SDK صالحة. لا يبدأ تنفيذ Phase 2 قبل إعادة تشغيل الاختبار نفسه على البيئة الصالحة وتسجيل نتيجته على commit محدد.
