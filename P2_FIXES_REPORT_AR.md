# تقرير تنفيذ المرحلة P2 — AIRI

**الحالة:** منفَّذ في الشيفرة، غير مُجمَّع وغير مُشغَّل (لا Gradle/SDK/شبكة). فُحصت الأقواس ورُوجعت الشيفرة يدويًا؛ الاختبارات الجديدة لم تُنفَّذ.

| البند | ما كان | ما صار | الملفات |
|---|---|---|---|
| F4 فقد الأحداث | `AgentEventBus` بـ`DROP_OLDEST` يغذّي كاتب Room التسلسلي؛ كاتب بطيء ⇒ أحداث تضيع | قناة `durableEvents` مرتبة بلا إسقاط للكاتب؛ التدفق الحي المحدود للواجهة فقط؛ حدّ ذاكرة 200,000 مع عدّاد `droppedDurableCount`؛ `clear()` لا يمس المنتظر | `core/AgentEvent.kt`، `app/AIRIApplication.kt` |
| F17/F18 الرفض الصامت | `WriteResult.Rejected` يُهمل | عدّادات `rejected_<reason>` + سجل بالسبب دون حمولة؛ أحداث بلا `taskId` لا تُرسل للكاتب لتُرفض | `TaskEventWriteMetrics.kt`، `TaskEventWriter.kt`، `AIRIApplication.kt` |
| F3 الاعتماد | اعتماد يُستهلك ولا يُسترد عند عدم وجود نموذج أو فشل بلا رد | إيصال `receiptId`+`meterDate`، `refund()` مرة واحدة وفي اليوم نفسه، يُستدعى في: النموذج غير جاهز، `abortBeforeModel`، timeout/failure/empty/exception | `CreditMeteringEngine.kt`، `CreditBudgetPolicy.kt`، `ChatViewModel.kt` |
| F5 الهوية | `ownerId="anonymous"` دائمًا | معرّف المستخدم الحقيقي عند تسجيل الدخول؛ أدوات الكتابة/الأثر كانت أصلًا مرفوضة بلا سياق مهمة (تحققتُ ولم أغيّر) | `ChatViewModel.kt` |
| F6 خادم CUSTOM | المحوّل يقرأ السجل العام في كل طلب | `CustomEndpointPin` يثبّت الخادم عند الإرسال، ويفشل بوضوح إن أُزيل | `CustomEndpointPin.kt`، `CloudAdapterFactory.kt`، `ChatViewModel.kt` |
| F7 ربط المحلي | `requestedModelId` فارغ يتجاوز الفحص | رفض الفارغ لمساري `agent_loop` و`genui_repair` | `LocalModelBinding.kt`، `LocalLlamaBackend.kt` |
| F8/R-3 النسبة | الرد يُنسب للنموذج المختار | يُنسب للمنفذ الفعلي بعد fallback (المطلوب/المنفَّذ/السبب كانت مسجَّلة أصلًا) | `ChatViewModel.kt` |

## لم يُنجز
- شارة ظاهرة في فقاعة الدردشة عند fallback سحابي→محلي (التتبع يعرضه، الفقاعة لا).
- اختبارات تحتاج جهازًا أو Room: قتل العملية أثناء أداة، 2000 حدث/100ms مع `beforeCommit` بطيء.
- تثبيت `serverUrl` داخل `ExecutionRequest` نفسه: التثبيت الحالي عام للعملية لدور المحادثة الواحد، فطلب CUSTOM خلفي متزامن بنفس معرّف النموذج سيشاركه.

## أمر التحقق
```
./gradlew :app:testDebugUnitTest --tests "*AgentEventBusDurableQueueTest" --tests "*TaskEventWriteMetricsTest" --tests "*LocalModelBindingTest" --tests "*CreditBudgetPolicyTest"
```
