# تقرير تنفيذ AALI

## النطاق
تم تنفيذ طبقة Adaptive Local Inference فوق المسار الحالي لـ llama.cpp CPU-only، دون تقسيم أوزان النموذج أو نقلها أثناء التوليد، ودون إضافة ادعاء GPU/Vulkan/OpenCL/NPU.

## call graph الفعلي

- `PerformanceScreen` يقرأ `ModelConfigManager` ويستدعي `ChatViewModel.setPerformanceMode`.
- `ChatViewModel` يمرر الوضع إلى `LlamaManager.applyRuntimeMode`.
- `LlamaManager` يضع التغيير على `llamaDispatcher` أحادي التنفيذ ويحمي إعادة بناء السياق بـ`lifecycleLock`; تغيير `n_ctx`/threads يمسح KV وي invalidates الجلسة.
- `RuntimeSupervisor` هو مراقب الضغط الموجود فعلياً؛ لا تمت إضافة polling loop جديد. `ThermalProfiler` و`SystemHealthCoordinator` بقيا دون إنشاء بديل.
- `LlamaBridge.cpp` ما زال CPU-only (`n_gpu_layers = 0`) ولا توجد controls GPU وهمية.

## التغييرات

- `ai/adaptive/AdaptiveInference.kt`: `DeviceResourceSnapshot`, `InferenceMemoryBudget`, `InferenceResourceRequest`, `LocalInferencePolicy`, `InferenceProfile`, و`InferenceLifecycleGate`.
- `ai/adaptive/AndroidResourceSnapshot.kt`: أخذ snapshot واحد من RAM/thermal/battery/power-save/storage دون polling مستقل.
- `ai/adaptive/AdaptiveInferenceCoordinator.kt`: adapter لحدود lifecycle القائمة؛ لا ينفذ native call أثناء generation ولا يبدأ loop.
- `ModelConfigManager.kt`: toggle AALI افتراضياً `false` ووضع `AUTOMATIC`/`MANUAL` محفوظان.
- `PerformanceScreen.kt`: toggle ووضعان وشرح صريح باللغة الحالية.
- `LlamaManager.kt`: dedupe وcooldown 30 ثانية قبل جدولة إعادة بناء native context، مع استمرار serial dispatcher الحالي.
- `values/strings.xml` و`values-ar/strings.xml`: localization كاملة للنصوص المضافة.
- `AdaptiveInferenceTest.kt`: اختبارات الضغط الحراري/الذاكرة، unknown metadata، manual mode، الهوية، الميزانية، وcooldown lifecycle.

## ضمانات السياسة

- الهوية وquantization جزء من `InferenceResourceRequest` و`InferenceProfile` ولا يوجد مسار لاستبدالهما تلقائياً.
- `InferenceMemoryBudget` يحسب main model وKV وdraft وembedding وvision projector وruntime overhead وsafety margin؛ أي عنصر unknown يجعل الميزانية unknown ويمرر fail-safe.
- الضغط الحرج يحرر القرار إلى FAST ولا يسمح automatic upgrade؛ speculative decoding لا يصبح مؤهلاً مع draft/metadata ناقصة.
- Manual mode يحافظ على الوضع المختار، مع استمرار بوابة الاستقرار في `LlamaManager`.
- التغيير لا يحدث أثناء generation: adapter يرفضه عند `generationInFlight=true`، والمسار الأصلي يضع التطبيق على dispatcher المتسلسل بين الأدوار.

## التحقق

| الفحص | النتيجة |
|---|---|
| `git diff --check` | ناجح |
| XML parse للـstrings العربية والإنجليزية | ناجح، لا توجد أسماء مكررة |
| Gradle JVM tests | غير منفذة: Android SDK غير موجود في Sandbox (`SDK location not found`) |
| Android build/lint/device/native runtime | غير مثبتة في هذه البيئة |
| Kotlin compiler مستقل | غير متاح كأمر `kotlinc` في البيئة |

لذلك لا يتم الادعاء بنجاح Android build أو device/native verification. الاختبارات مضافة ومصممة كاختبارات JVM، لكن تشغيلها يحتاج Android SDK/Gradle environment صالحاً.

## القيود المتبقية للتحقق الواقعي

1. تشغيل `AdaptiveInferenceTest` وsuite المشروع على CI أو جهاز يحوي Android SDK.
2. ربط coordinator بمدخل model metadata الفعلي في دورة load على جهاز تجريبي، مع قياس draft release وnative memory.
3. اختبار transitions فعلية للحرارة والذاكرة، cancellation، context preservation بعد rebuild، وOOM/native failure.
4. قياس load/prefill/TTFT/decode/P50/P95/thermal/battery قبل وبعد على النموذج والـquantization نفسيهما؛ لا توجد ادعاءات تحسن أداء في هذا التغيير.
