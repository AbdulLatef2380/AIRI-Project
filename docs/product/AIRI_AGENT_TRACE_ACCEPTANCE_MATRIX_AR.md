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
| parentId غير الصالح لا يكسر الإسقاط | الإسقاط يحفظ الحدث ويعرضه كعنصر جذر | `Phase7CanonicalEventContractTest` | `SOURCE_VERIFIED` | `NOT_VERIFIED` |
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

## أوامر التحقق

```bash
python3 scripts/phase7_test_matrix.py
python3 -m compileall scripts
./gradlew :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
```

في بيئة لا تحتوي Android SDK، تبقى اختبارات Gradle وRoom وTalkBack مصنفة `NOT_VERIFIED`. لا تُحوّل هذه الحالة إلى نجاح مصدرّي أو نجاح جهاز.
