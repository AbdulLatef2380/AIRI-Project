# Capability Map: AIRI Response Stability

| Module id | Responsibility | Depends on |
|---|---|---|
| `build-unblock` | إزالة enum reference غير صالح وإصلاح strict localization | — |
| `terminal-callback-gate` | رفض late token/terminal callbacks عند انتهاء الجيل أو إلغائه | `build-unblock` |
| `typed-failure-pipeline` | حمل failure classification وretry/recovery metadata عبر backend وorchestrator وAgentLoop وUI | `terminal-callback-gate` |
| `tool-failure-integrity` | حفظ سياق الخطأ الحقيقي من الأداة ومنع synthesis/replay الآلي غير الآمن | `typed-failure-pipeline` |
| `request-result-projection` | نتيجة UI terminal واحدة متصلة بهوية طلب المستخدم | `typed-failure-pipeline`, `tool-failure-integrity` |
| `regression-validation` | اختبار cancellation/timeout/coordinator/recovery/projection ثم build/CI | جميع الوحدات |

Build order: `build-unblock` → `terminal-callback-gate` → `typed-failure-pipeline` → `tool-failure-integrity` → `request-result-projection` → `regression-validation`.
