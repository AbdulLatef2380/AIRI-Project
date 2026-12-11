# Local and cloud runtime routing

## قاعدة الاختيار

يختار AIRI مسار التنفيذ من capability وpolicy وحالة النموذج، لا من نص حر أو fallback صامت. المسار المحلي مناسب للاستدلال المحلي والعمليات المملوكة للجهاز. المسار السحابي يحتاج connector أو provider معلنًا، secret مملوكًا للمشروع، وحالة authorization صالحة.

## الملكية والعزل

قبل الاستدعاء، يثبت runtime هوية المشروع والمهمة والتشغيل والخطوة. يمنع SecretVault استخدام secret عام عند وجود workspace نشط. يمنع project isolation تسريب الملفات أو الذاكرة بين A وB. لا يكتب المسار السحابي أسرارًا في trace أو GenUI preview.

## الفشل والتحويل

فشل local inference لا يتحول تلقائيًا إلى provider خارجي إذا لم تسمح policy بذلك. وفشل provider لا يعيد العملية الجانبية. يسجل runtime نتيجة typed، ويحتفظ بـ idempotency context، ويحدد هل الحالة قابلة لإعادة المحاولة أو تحتاج تدخلًا.

## التفعيل التدريجي

تستخدم المهام durable `TaskExecutionRollout` مع cohort محلي غير قابل للتعريف، مراحل `OFF` و`CANARY` و`LIMITED` و`BROAD` و`GENERAL`، وkill switch. لا يوسع المشغل النطاق دون error rate وrecovery p95 وفشل gates ضمن الحدود. التراجع يوقف البدايات الجديدة ولا يقطع المهمة الجارية دون مسار إيقاف آمن.

## الأدلة المطلوبة

تحتاج ادعاءات local/cloud runtime إلى اختبارات JVM للعقود، Android instrumentation لمسارات Room وprocess death، ودليل مزود حقيقي عند إعلان connector. وجود adapter أو mock لا يثبت اتصالًا خارجيًا.

## حواجز fallback

ترتيب backends في `RoutingPolicy` يثبت أهلية المرشحين فقط. لا يثبت بذاته أن backend احتياطي نجح بعد فشل الأساسي. لا ينتقل `HybridOrchestrator` إلى backend آخر بعد تسليم أي token، أو عند `externalOperationInFlight`، أو عندما تكون سياسة الطلب قد عطّلت fallback.

إذا كانت نتيجة side effect أو tool call مجهولة، يبقى backend الذي بدأ العملية هو المسار الوحيد المسموح، إلى أن تنتهي reconciliation. يمنع `ToolCallLedger` التكرار داخل دورة التنفيذ الواحدة، لكن هذا السجل المحلي وحده لا يثبت idempotency بعد process death؛ يلزم إثبات الربط مع سجل العملية الدائم قبل إعلان replay safety.

## الأداء والتفعيل

قياسات OOM وstreaming وtimeout وquota على adapters تجريبية تثبت تصنيف السياسة فقط. تثبت قياسات p95 والذاكرة على جهاز مستهدف فقط؛ ويثبت مزود حي أن connector يعمل وفق authorization وconsent الفعليين. تبقى هذه النتائج منفصلة عن مخزون source tests وعن قرار rollout.
