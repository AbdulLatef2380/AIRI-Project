# مصفوفة قبول سجل تنفيذ الوكيل — المرحلة السابعة

تربط هذه المصفوفة كل عقدة قبول بمصدرها واختبارها ودليل تشغيلها. وجود الاختبار في المستودع يثبت اكتمال المصدر فقط. حالة التشغيل لا تُرفع إلى `PASS` إلا عند إرفاق تقرير JUnit أو دليل جهاز صالح.

## عقود الأحداث

| العقدة | التنفيذ | الاختبار | حالة المصدر | دليل التشغيل |
|---|---|---|---|---|
| `eventId` ثابت وغير فارغ | `CanonicalTaskEvent` و`TaskEventRepository` | `Phase7CanonicalEventContractTest` | `SOURCE_VERIFIED` | `NOT_VERIFIED` في Sandbox |
| `schemaVersion` قابل للقراءة | `CanonicalTaskEventCodec` و`DurableTaskEventEntity` | `Phase7CanonicalEventContractTest`, `DurableTaskJsonCodecTest` | `SOURCE_VERIFIED` | `NOT_VERIFIED` |
| حدث المهمة يحمل `taskId` | `TaskEventWriter` و`CanonicalTaskEvent.validate` | `Phase7CanonicalEventContractTest` | `SOURCE_VERIFIED` | `NOT_VERIFIED` |
| حدث التشغيل يحمل `taskRunId` عند الحاجة | `CanonicalEventType.requiredScope` | `Phase7CanonicalEventContractTest` | `SOURCE_VERIFIED` | `NOT_VERIFIED` |
| sequence متزايد داخل المهمة | `TaskEventRepository.append` | `DurableTaskRoomStoreTest` | `SOURCE_VERIFIED` | يتطلب Android/Room |
| عدم تكرار idempotency key | فهرس Room فريد وإرجاع `Duplicate` | `DurableTaskRoomStoreTest`, `DurableTaskEventProjectionTest` | `SOURCE_VERIFIED` | يتطلب Android/Room |
| callback متأخر لا يعيد فتح التشغيل | انتقالات الحالة مع حماية terminal | `DurableTaskRoomStoreTest.lateNonTerminalCanonicalEventCannotReopenCompletedRun` | `SOURCE_VERIFIED` | يتطلب Android/Room |
| parentId غير الصالح لا يكسر الإسقاط، والحدث القانوني الجديد لا يقبل مرجعاً مفقوداً أو خارج النطاق | الإسقاط التاريخي يحفظه كجذر؛ الكاتب يرفض مراجع canonical المفقودة/المتقاطعة | `Phase7CanonicalEventContractTest`, `DurableTaskRoomStoreTest.canonicalParentMustExistAndBelongToSameTaskAndRun` | `SOURCE_VERIFIED` | يتطلب Android/Room |
| event قديم قابل للقراءة | migrations والـcodec | `AiriDatabaseMigrationTest`, `DurableTaskJsonCodecTest` | `SOURCE_VERIFIED` | يتطلب Android/Room |
| pagination بلا فقد أو تكرار | keyset cursor `(sequence,eventId)` | `DurableTaskRoomStoreTest.historicalTimeRangeUsesStableSequenceAndEventIdCursorWithoutDuplicates` | `SOURCE_VERIFIED` | يتطلب Android/Room |
| إعادة بناء الإسقاط من السجل القانوني | `TaskEventProjector.rebuildTask` | `DurableTaskRoomStoreTest.projectionCrashBeforeOutboxAckRetriesWithoutDuplicateAndReadModelCanBeRebuilt` | `SOURCE_VERIFIED` | يتطلب Android/Room |

## دورة الاستعادة والتفعيل

| المجال | العقد | مصدر الدليل |
|---|---|---|
| استعادة المهمة | لا تُستأنف المهمة إلا من checkpoint وrun جديد، ولا تُستأنف الحالات غير القابلة للاستكمال | `DurableTaskLifecycleContractTest`, `DurableTaskRecoveryCoordinatorTest` |
| التفعيل التدريجي | rollout محلي محدود، cohort معتم، kill switch، وعدم التوسع دون صحة معروفة | `TaskExecutionRolloutTest`, `TaskExecutionRollout` |
| الإحصاءات | أربع إشارات وخمس فئات زمنية، دون معرفات أو نصوص المستخدم | `TaskExecutionRolloutTest` |
| التهيئة | تُثبت أعلام التطبيق قبل المنتجين، وتعمل إعادة بناء الإسقاط في نطاق IO مع retry | `AIRIApplication.kt` |
| UI وGenUI | العرض projections من السجل الموحد، وGenUI يحتفظ بالمصدر والـtask/run/action | اختبارات `ui/generative` و`ui/trace` |

## 7.2 حالات Lifecycle

| الحالة | الاختبار أو المسار | نتيجة المصدر |
|---|---|---|
| New mission | `TaskCommandTest`, `DurableChatTaskAdmissionPolicyTest` | `SOURCE_VERIFIED` |
| Continue existing task | `TaskContinuityCommandTest.executorResumesSameTaskWithFreshRunAndInstruction` | `SOURCE_VERIFIED` |
| Pause / Resume | `TaskControlCommandTest`, `DurableTaskLifecycleContractTest` | `SOURCE_VERIFIED` |
| User cancellation | `P0C5C7ContractTest`, `AgentLoopVerticalIntegrationTest` | `SOURCE_VERIFIED` |
| Approval requested / granted | `ApprovalLifecycleContractTest`, `GenerativeUiApprovalComponentTest` | `SOURCE_VERIFIED` |
| Approval denied / expired | `ApprovalResultContractTest`, `ExternalContentContinuationContractTest` | `SOURCE_VERIFIED` |
| Network pause | `RecoveryFaultHarnessTest.corruptionNetworkAndProviderFaultsPreserveCorrectTypedSemantics` | `SOURCE_VERIFIED` |
| Provider unavailable | `DurableTaskProviderPauseTest`, `CapabilityAdmissionEvaluatorTest` | `SOURCE_VERIFIED` |
| Budget pause | `DurableTaskLifecycleContractTest.budgetPauseIsTypedNonTerminal` و`P0BCOperationBudgetContractTest` | `SOURCE_VERIFIED` |
| External operation wait / completion | `DurableTaskLifecycleContractTest`, `ExternalOperationRecoveryCoordinatorTest` | `SOURCE_VERIFIED` |
| Terminal success / failure | `AgentLoopVerticalIntegrationTest`, `DurableTaskProductKernelTest` | `SOURCE_VERIFIED` |
| Subagent creation / completion | `SubAgentExecutionPolicyTest` و`TaskExecutionRolloutTest` | `SOURCE_VERIFIED` |
| GenUI generation | `GenUiDocumentStoreTest`, `GenerativeUiCompilerTest` | `SOURCE_VERIFIED` |
| GenUI validation failure | `GenerativeUiNormalizationTest`, `GenUiDocumentStoreTest.invalidStatusAndUnknownActionElementAreRejected` | `SOURCE_VERIFIED` |
| GenUI action execution | `PendingGenerativeUiActionGateTest`, `GenerativeUiRendererTest` | `SOURCE_VERIFIED` |
| Artifact creation | `ProjectFileApprovalRecoveryTest`, `MediaArtifactGenerationE2ETest` | `SOURCE_VERIFIED` |
| Artifact verification | `GenUiArtifactWorkspaceTest`, `ArtifactProvenanceTest` | `SOURCE_VERIFIED` |

هذه الحالات تغطي الانتقالات القانونية والـfail-closed behavior في المصدر. تشغيل JVM وAndroid وعمليات الجهاز لا يزال يحتاج تقارير بيئية مرفقة.

## 7.3 اختبارات توقف العملية

يعرّف `CrashRecoveryContract` عقدًا ثابتًا لنقاط التوقف القابلة للتمثيل. كل نقطة تنتج حالة قابلة للتفسير وإجراء استعادة محددًا، ولا تسمح بإعادة تشغيل الوكيل أو استدعاء الأداة بشكل أعمى. كتابة المهمة وoutbox ذرّية في معاملة Room واحدة؛ لذلك «بعد commit المهمة وقبل outbox» ليست حالة تخزين قابلة للوصول، ويظل الاسم في الاختبار لإثبات هذا الحد الذري لا لوصف مسار استرداد.

| نقطة التوقف | الحالة الصادقة | إجراء الاستعادة | الاختبار |
|---|---|---|---|
| قبل commit المهمة | `UNKNOWN` | إسقاط العمل غير الملتزم | `CrashRecoveryContractTest.preCommitCrashDoesNotInventACommittedTask` |
| حد «بعد commit المهمة وقبل outbox» غير القابل للوصول ذرياً | `UNREACHABLE_ATOMIC_BOUNDARY` ولا صف ملتزم | لا replay؛ الحدث/outbox إما يثبتان معاً أو لا يثبتان | `CrashRecoveryContractTest.commitAndDispatchWindowsRetryOnlyDurableOutbox` |
| بعد commit المهمة وoutbox معاً وقبل WorkManager، وبعد enqueue وقبل dispatch mark | `PAUSED_SYSTEM` | إعادة outbox فقط | `CrashRecoveryContractTest.commitAndDispatchWindowsRetryOnlyDurableOutbox` |
| بعد claim التشغيل/الخطوة وقبل dispatch الأداة | `PAUSED_SYSTEM` | reconciliation للـclaim | `CrashRecoveryContractTest.claimedAndInFlightToolWindowsRequireReconciliation` |
| بعد dispatch الأداة وقبل response، وبعد response وقبل result commit | `MANUAL_RECONCILIATION_REQUIRED` | reconciliation للأثر قبل أي retry | `CrashRecoveryContractTest.claimedAndInFlightToolWindowsRequireReconciliation` |
| بعد result commit وقبل الخطوة التالية | `PAUSED_SYSTEM` | الاستئناف من النتيجة الملتزمة | `CrashRecoveryContractTest` |
| أثناء انتظار الموافقة | `PAUSED` مع `APPROVAL` | لا replay | `CrashRecoveryContractTest.waitsAndTerminalEventsRemainTruthfulAfterProcessDeath` |
| أثناء polling الخارجي | `WAITING_EXTERNAL` | استئناف polling المراقب | `CrashRecoveryContractTest.waitsAndTerminalEventsRemainTruthfulAfterProcessDeath` |
| بعد callback الخارجي وقبل تحديث الحالة | `MANUAL_RECONCILIATION_REQUIRED` | reconciliation للـcallback | `CrashRecoveryContractTest.waitsAndTerminalEventsRemainTruthfulAfterProcessDeath` |
| بعد terminal success event | `COMPLETED` / `SUCCEEDED` | لا replay | `CrashRecoveryContractTest.waitsAndTerminalEventsRemainTruthfulAfterProcessDeath` |
| بعد terminal failure event | `FAILED` | لا replay | `CrashRecoveryContractTest.waitsAndTerminalEventsRemainTruthfulAfterProcessDeath` |
| أثناء GenUI persistence | `PAUSED` / `MANUAL_RECONCILIATION_REQUIRED` | التحقق من مستند GenUI واستكمال اتساقه؛ لا يُعامل كـArtifact | `CrashRecoveryContractTest.uncommittedGenUiDocumentAndArtifactsAreVerifiedBeforeAnyContinuation` |
| أثناء Artifact creation أو بعد إنشائه وقبل verification | `PAUSED` / `MANUAL_RECONCILIATION_REQUIRED` | التحقق من Artifact قبل المتابعة | `CrashRecoveryContractTest.uncommittedGenUiDocumentAndArtifactsAreVerifiedBeforeAnyContinuation` |

تثبت اختبارات JVM عقد القرار وسياسات recovery، واختبار Room يغطي المعاملات وoutbox والإسقاط وcursor. لكنها لا تثبت قتل عملية Android فعلياً عند كل حد؛ اختبار `DurableTaskProcessDeathTest` يعيد إنشاء المدير داخل عملية instrumentation نفسها. تبقى إعادة تشغيل process/WorkManager على جهاز أو emulator ودليل JUnit مرفق شرطاً قبل أي claim تشغيل شامل، ولذلك تظل الحالة `NOT_VERIFIED` هنا.

## 7.4 توجيه local/cloud

| الحالة | مصدر واختبار المصدر | حالة التغطية | دليل التشغيل |
|---|---|---|---|
| نموذج محلي غير متاح، وقدرات النموذج/الرؤية/tool calling غير كافية | `RoutingPolicyTest`, `ModelCapabilityEngineTest`, `CapabilityProfileStabilityTest` | سياسات الاختيار والقدرات موجودة؛ اختبار المزود الفعلي غير موجود | `NOT_VERIFIED` |
| ضغط ذاكرة محلي / انقطاع stream / timeout / quota سحابية | `MemoryPressurePolicyTest`, `CloudRequestBudgetTest`, `CloudErrorMapperTest`, `OpenAISseParserTest` | سياسات وخطأ transport مغطاة على مستوى الوحدات؛ لا تجربة end-to-end لكل backend | `NOT_VERIFIED` |
| structured output غير صالح أو اختلاف capabilities | `StructuredOutputJsonTest`, `NativeToolCallParserTest`, `ModelCapabilityEngineTest` | تحويلات وعقود parser موجودة؛ استجابة مزود حية غير مثبتة | `NOT_VERIFIED` |
| تخطيط local→cloud وcloud→local، أو حذف fallback غير المتاح | `RoutingPolicyTest.hybridDefaultKeepsLocalPrimaryAndCloudFallbackInOrder`, `cloudPrimaryKeepsLocalFallbackForTransientBackendFailure`, `unavailableFallbackIsOmittedRatherThanRetried` | تحقق من ترتيب سياسة التوجيه فقط؛ fallback بعد إخفاق backend غير مثبت باختبار orchestration | `NOT_VERIFIED` |
| عملية خارجية غير محسومة أو output جزئي | `RoutingPolicyTest.unresolvedExternalOperationPinsTheAdmittedBackend`, `ExecutionIntegrityTest` | يحظر التوجيه البديل/تكرار البصمة داخل ledger المحلي؛ ربط ledger الدائم مع `AgentLoop` وتبديل backend غير مثبت باختبار متكامل | `NOT_VERIFIED` |

لا توثق هذه الحالات نجاح runtime. خصوصاً لا يُسمح بتحويل فشل backend إلى replay عندما بقي side effect أو tool call بلا نتيجة حاسمة. قياسات latency وOOM على جهاز، واختبارات provider حقيقية، ما زالت خارج الدليل المتاح.

## 7.5 وثائق وإجراءات GenUI

| الحالة | مصدر واختبار المصدر | حالة التغطية | دليل التشغيل |
|---|---|---|---|
| مستند صحيح، schema/renderer غير مدعوم، عنصر أو مكون خارج allowlist، payload أو عمق غير صالح | `GenerativeUiCompilerTest`, `GenerativeUiSchemaHardeningTest`, `GenUiRendererCompatibilityTest`, `GenUiDocumentStoreTest` | عقود schema والتوافق والحفظ موجودة | `NOT_VERIFIED` |
| إجراء غير مسجل/محظور، source غير موثوق، طلب موافقة | `PendingGenerativeUiActionGateTest`, `GenerativeUiRendererTest`, `Phase75GenUiVerificationTest` | حواجز source/contract واختبار رفض العقود موجودة؛ دورة موافقة UI فعلية غير مثبتة هنا | `NOT_VERIFIED` |
| stateVersion قديم | `Phase75GenUiVerificationTest.continuationRejectsStaleStateVersion`, عقود `TaskContinuityCommandGate` | يغطي رفض continuation ذات نسخة قديمة؛ لا يوجد بعد اختبار تفاعل renderer/action يحمل نسخة قديمة | `NOT_VERIFIED` |
| reopen واستعادة مستند محفوظ أو فشل artifact | `GenUiDocumentStoreTest`, `Phase75GenUiVerificationTest`, `GenUiArtifactWorkspaceTest` (Android) | اختبار store جديد والتحقق fail-closed لمعرف artifact مفقود؛ Android test يغطي hash mismatch والملكية؛ لا يغطي UI restoration بعد قتل OS process | `NOT_VERIFIED` |

اختبار الاستعادة على ملف store لا يثبت إعادة فتح المحادثة من قاعدة الرسائل أو تفاعل renderer. يلزم Android instrumentation لاختبار دورة واجهة كاملة، واختبار artifact حقيقي للتحقق من hash وMIME والملكية.

## 7.6 الأمان والخصوصية

| الحالة | مصدر واختبار المصدر | حالة التغطية | دليل التشغيل |
|---|---|---|---|
| API key أو access token أو password في event/preview/export | `PrivacyGuardTest`, `PrivacyGuardTraceRedactionTest`, `ChatExecutionTracePrivacyTest`, `Phase76PrivacyBoundaryRegressionTest` | حواجز التنقيح ومنع النص الخام موجودة؛ ملف الاختبارات الجديد لم يُثبت تشغيله بعد | `NOT_VERIFIED` |
| Artifact من مشروع/مهمة/تشغيل/خطوة أخرى، hash أو MIME غير صالح | `ArtifactProvenanceTest`, `ArtifactReferenceResolverTest`, `GenUiArtifactWorkspaceTest.verifiesBinaryArtifactIntegrityBeforePreviewUriCanBeUsed`, `GenUiArtifactWorkspaceTest.rejectsBinaryArtifactWithUnexpectedMimeOrContentSignature` (Android) | اختبارات المصدر تغطي المشروع غير المالك، hash tampering ورفض MIME/signature غير متوافقين عند الإدخال؛ نتائج Android لم تُشغّل | `NOT_VERIFIED` |
| capability غير مصرح بها أو approval منتهية/قديمة | `CapabilityAdmissionEvaluatorTest`, `ApprovalLifecycleContractTest`, `ApprovalResultContractTest`, `ExternalContentContinuationContractTest` | سياسات admission وlifecycle موجودة؛ إثبات المنفذ الخارجي يتطلب integration | `NOT_VERIFIED` |
| إجراء GenUI غير مسجل أو raw code / export حساس | `GenerativeUiSecurityHardeningTest`, `Phase76PrivacyBoundaryRegressionTest` | compiler وexport policy مغطاة في المصدر؛ لم يُثبت تشغيل الملفات الجديدة بعد | `NOT_VERIFIED` |

وجود policy أو test source لا يثبت سلامة التشغيل الفعلية. يجب إرفاق تقارير JVM/Android للنتائج المحلية، وإبقاء الحالات المرتبطة بملفات أو providers حية `NOT_VERIFIED` إلى حين اختبارها.

## أوامر التحقق

```bash
python3 scripts/phase7_test_matrix.py
python3 -m compileall scripts
./gradlew :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
```

في بيئة لا تحتوي Android SDK، تبقى اختبارات Gradle وRoom وTalkBack مصنفة `NOT_VERIFIED`. لا تُحوّل هذه الحالة إلى نجاح مصدرّي أو نجاح جهاز.

## حالة تحقق فرع المرحلة — 2026-12-12

| البوابة | النتيجة المثبتة | الحالة |
|---|---|---|
| استرداد الموافقة وcontinuation وGenUI والحفظ | مجموعة مركزة سابقة: 35 اختباراً ناجحاً | `PASS` محلياً قبل آخر إصلاحات التوجيه |
| دورة status/trace والتحقق | `ExecutionStatusBusTest` و`ExecutionToolTraceLifecycleTest` نجحا؛ كما نجحت اختبارات `CommandRouterTraceTest`, `SubAgentTraceAdapterTest`, `SubAgentExecutionPolicyTest`, `AgentLoopVerticalIntegrationTest`, `ProductionAgentOrchestratorReliabilityTest`, `GenerativeUiRepairPolicyTest` في تشغيل لاحق | `PASS` محلياً |
| مجموعة اختبار الوحدة كاملة | تشغيل بعد إصلاحات trace/sub-agent: 2,793 اختباراً، 10 إخفاقات، 1 متخطى. بعد إصلاحات إضافية شُغلت مجموعة مركزة من 117 اختباراً؛ بقي إخفاق واحد في `RuntimeToolCatalogTest.websiteAndAppGenerationAreExposedOnlyForTheirExplicitIntent` لأن `generate_app` يظهر عند طلب الموقع | `NOT_PASS`؛ يلزم إصلاح وإعادة التشغيل الكامل |
| Android instrumentation compile | `:app:compileDebugAndroidTestKotlin` نجح قبل آخر تعديلات التوجيه | يحتاج إعادة تشغيل بعد التغييرات النهائية؛ لا يوجد تشغيل instrumentation على جهاز |
| الجهاز / مزود حي / الأداء | لا دليل جهاز أو بيانات اعتماد مزود أو قياس فعلي | `NOT_VERIFIED` |

هذه النتائج تخص الفرع والنسخة المحلية المذكورين ولا تثبت CI أو تشغيل Android فعلياً. لا ترفع أي بند خارجي عن `NOT_VERIFIED` دون تقرير صالح.
