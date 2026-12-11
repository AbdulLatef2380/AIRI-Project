# قياسات الأداء والتفعيل التدريجي للمرحلة السابعة

## قرار القياس

لا يضع AIRI أرقام قبول نظرية. يبدأ كل baseline بتقرير مرتبط بالجهاز، وإصدار Android، وABI، ونوع البناء، وcommit المصدر. تبقى النتيجة `NOT_VERIFIED` حتى تُرفق نتائج Android instrumentation أو Macrobenchmark قابلة لإعادة التشغيل.

تولد الأداة `tools/phase7_performance_baseline.py` قالباً صريحاً بهذه الحالة. ترفض الأداة تحويل القالب إلى `MEASURED` إذا غاب أي حقل من metadata أو غطت القياسات جزءاً من القائمة فقط.

```bash
python3 tools/phase7_performance_baseline.py \
  --output build/phase7-performance-baseline.json \
  --commit "$(git rev-parse HEAD)"
python3 tools/phase7_performance_baseline.py \
  --validate build/phase7-performance-baseline.json
```

القالب الناتج ليس نتيجة أداء. تُملأ حقول القياس من تقرير جهاز أو emulator فقط، ثم يحفظ التقرير بجانب JSON.

## مصفوفة 7.7

| القياس | بيانات القياس المطلوبة | الحالة الحالية |
|---|---|---|
| فتح سجل الوكيل لـ200 تشغيل | p50/p95 لفتح السجل، الجهاز، API، ABI | `NOT_VERIFIED` |
| تحميل سجل طويل لـ10,000 حدث عبر pagination | p50/p95 للتحميل، عدد الصفحات، حجم الصفحة | `NOT_VERIFIED` |
| ضغط أحداث الأدوات | معدل الأحداث، p50/p95 للكتابة، duplicate/conflict/lost counters | `NOT_VERIFIED` |
| أثر writer على أول token | TTFT مع writer وبدونه، نفس الجهاز والبناء | `NOT_VERIFIED` |
| استهلاك الذاكرة في مهمة محلية حية | peak RSS/native heap، مدة المهمة، النموذج والكمية | `NOT_VERIFIED` |
| زمن projection لـ`AgentRunDatabase` | p50/p95 لإعادة الإسقاط وعدد الأحداث | `NOT_VERIFIED` |
| زمن recovery بعد إقلاع التطبيق | p50/p95 من startup إلى persistence-ready | `NOT_VERIFIED` |
| تحقق وعرض GenUI | p50/p95 للتحقق والعرض، schema والrenderer | `NOT_VERIFIED` |
| الملفات الكبيرة والتحقق من hash | حجم الملف، p50/p95، peak memory، نتيجة integrity | `NOT_VERIFIED` |
| retention والتنظيف | p50/p95، عدد العناصر قبل/بعد، المساحة المسترجعة | `NOT_VERIFIED` |

لا توجد أهداف رقمية قبل جمع baseline لكل فئة جهاز مستهدفة. لا تُخلط نتائج المصدر أو اختبارات JVM مع نتائج الجهاز.

## ترتيب التفعيل 7.8

يطبق `Phase7ActivationPlan` ترتيباً fail-closed. لا يمكن تسجيل خطوة لاحقة قبل إثبات السابقة، ولا يمكن إزالة compatibility writers قبل اكتمال كل الخطوات.

1. `CANONICAL_IDENTITY`: تفعيل عقد الهوية دون تغيير السلوك.
2. `INTERNAL_EVENT_WRITER`: تفعيل `TaskEventWriter` للأحداث الداخلية ضمن نطاق محدود.
3. `PROJECTION_SHADOW`: تشغيل projection الجديد في وضع المقارنة مع القديم.
4. `TRACE_INTEGRITY_CHECK`: إثبات عدم فقد أو تكرار السجلات.
5. `SAFE_TOOL_LOGGING`: تفعيل تسجيل الأدوات الآمنة.
6. `MODEL_TURN_LOGGING`: تفعيل `ModelTurn` للمحركات المحلية والسحابية.
7. `GENUI_EVENT_JOURNAL`: تفعيل سجل أحداث GenUI.
8. `SIDE_EFFECT_ADMISSION`: تفعيل admission للمهام ذات الأثر.
9. `OUTBOX_RECONCILIATION`: تفعيل reconciliation للـoutbox.
10. `DURABLE_RECOVERY`: تفعيل recovery للمهام `QUEUED` و`PAUSED_SYSTEM` القابلة للاستكمال.
11. `EXTERNAL_RECONCILIATION`: تفعيل reconciliation الخارجي عند وجود عقد موثق للمزود.
12. `CONTINUE_TASK`: تفعيل Continue task بعد نجاح process-death evidence.
13. `DETAIL_SURFACE`: تفعيل واجهة التفاصيل الموسعة.
14. `REMOVE_COMPATIBILITY_WRITERS`: إزالة writers القديمة بعد إصدارات مستقرة وإثبات الترحيل.

`TaskExecutionRollout` يبقى صاحب cohort والـkill switch والنسب. يؤثر rollback على بدايات المهام الجديدة فقط، ولا يقطع مهمة جارية ولا يعيد side effect غير محسوم.

## بوابات الانتقال

| البوابة | الدليل المطلوب | قرار الفشل |
|---|---|---|
| الهوية والكاتب | JVM وRoom evidence مع event identity وidempotency | إبقاء الخطوة مغلقة |
| projection shadow | مقارنة old/new على نفس الأحداث دون فقد أو تكرار | عدم تفعيل projection الجديد |
| الأدوات وModelTurn | trace redaction وcorrelation وterminal uniqueness | تعطيل التسجيل الجديد |
| GenUI وside effects | allowlist، hash، stateVersion، approval وownership | fail-closed |
| outbox وrecovery | process-death وrestart وreconciliation على Android | عدم تفعيل Continue |
| external reconciliation | عقد مزود موثق وcredentialed evidence | إبقاء المزود خارج rollout |
| إزالة compatibility writers | migration evidence وإصدارات مستقرة متتالية | الإبقاء على writers القديمة |

الحالة الحالية للكود هي `SOURCE_VERIFIED` للحارس والاختبارات التي شُغلت محلياً. لا توجد نتيجة جهاز أو process-death فعلية في هذه البيئة، لذلك تبقى بوابات Android والأداء والتفعيل التشغيلي `NOT_VERIFIED`.

## بوابة الإطلاق النهائي 7.9

لا يغيّر AIRI حالة الإطلاق إلى `PASS` ولا يفعّل التوزيع العام إلا إذا كانت كل بوابات `scripts/phase7_final_release_gate.py` بحالة `PASS` على نفس commit. يتطلب كل دليل تشغيلي تصنيف `RUNTIME_VERIFIED`. لا يكفي وجود مصدر الاختبار أو نتيجة `SOURCE_VERIFIED`.

تشمل البوابة:

- اختبارات JVM.
- اختبارات Android المطلوبة.
- compile وlint.
- migrations من قواعد البيانات القديمة.
- fault injection.
- اختبارات الأمان والخصوصية.
- ثبات projection.
- عدم فقد أو تكرار journal.
- استعادة العمليات المجهولة دون replay.
- GenUI renderer مع بيانات محفوظة قديمة.
- local/cloud routing وفق السياسات.
- feature flags والعودة إلى السلوك السابق عند تعطيلها.

ينشئ الأمر التالي تقريراً مغلقاً افتراضياً:

```bash
python3 scripts/phase7_final_release_gate.py \
  --template build/phase7-final-release-gate.json \
  --commit "$(git rev-parse HEAD)"
python3 scripts/phase7_final_release_gate.py \
  --validate build/phase7-final-release-gate.json
```

يفشل التحقق ما لم تُرفق تقارير كل البوابات من نفس commit. يبقى التوزيع العام مغلقاً عند غياب Android، fault-injection، process-death، provider، أو performance evidence.

## نموذج التشغيل النهائي المستهدف

يبدأ التطبيق بقراءة feature flags ونسخة العقود قبل إنشاء أي تنفيذ. يمر الطلب عبر الهوية canonical، admission، planner، runtime routing، writer، projection، journal، وrecovery ضمن نفس correlation contract. تحفظ الأحداث القانونية قبل عرضها، ويظل العرض قابلاً لإعادة البناء من السجل.

المسار المحلي لا يتحول إلى السحابي إلا بقرار policy معلن ومع عدم وجود tool أو side effect غير محسوم. والمسار السحابي لا يعيد التنفيذ بعد timeout أو process death قبل reconciliation. النتيجة المجهولة تبقى `UNKNOWN` ولا تتحول إلى replay تلقائي.

يحافظ GenUI على الوثيقة والـhash وschema والrenderer version وstateVersion. عند فشل التحقق أو تغير الإصدار، يعود العرض إلى fallback النصي ولا ينفذ action غير مسجل. يملك المستخدم قرار الاستمرار بعد إثبات process-death وrecovery على Android.

تسمح feature flags بالتراجع إلى السلوك السابق للمسارات الجديدة. لا تزال إزالة compatibility writers خطوة أخيرة بعد إثبات migration والتشغيل المستقر.
