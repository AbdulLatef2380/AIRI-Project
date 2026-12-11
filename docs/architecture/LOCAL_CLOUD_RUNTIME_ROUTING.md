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
