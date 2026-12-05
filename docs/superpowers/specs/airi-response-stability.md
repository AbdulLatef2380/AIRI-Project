# مواصفة: استقرار دورة الاستجابة في AIRI

## الهدف
إغلاق دورة كل طلب AIRI بنتيجة واحدة معروفة ومتصلة بهويته، ومنع أي callback متأخر من تغيير نتيجة انتهت، مع حفظ السبب المنظم للفشل وسياق الأداة والاستعادة عبر طبقات backend وAgentLoop وواجهة المحادثة.

## نطاق القدرات وترتيب البناء
| الوحدة | المسؤولية | الاعتماد |
|---|---|---|
| `build-unblock` | إصلاح قيمة معاينة المرفقات غير المعرفة وترجمات strict localization التي تمنع CI | — |
| `terminal-callback-gate` | حجب tokens والإنهاءات المتأخرة بعد callback نهائي أو إلغاء/استبدال الجيل | build-unblock |
| `typed-failure-pipeline` | تمرير نوع ومرحلة ومصدر الفشل وبيانات الاستعادة دون إعادة تصنيف نصية | terminal-callback-gate |
| `tool-failure-integrity` | حفظ فشل الأداة ومصدره وmetadata ومنع synthesis/replay الآلي غير الآمن بعد فشل artifact | typed-failure-pipeline |
| `request-result-projection` | إظهار نتيجة نهائية واحدة مرتبطة برسالة الطلب، تجمع النص الجزئي ونتائج الأدوات والفشل/الاستعادة | typed-failure-pipeline, tool-failure-integrity |
| `regression-validation` | إثبات الإلغاء والمهلات وتسلسل dispatch/stop/dispatch والاستعادة وربط العرض، ثم البناء والتحقق | جميع الوحدات |

## التقنية والبنية
Kotlin/Android قائم بالفعل على `RuntimeBackend` و`HybridOrchestrator` و`AgentLoop` وCompose وRoom. يضاف عقد مجال typed متوافق مع backend implementations القائمة؛ يبقى النص المعروض محليًا ومترجمًا ولا يحمل prose حساسًا من مزود النموذج. لا تضاف تبعية جديدة ولا Orchestrator موازٍ.

## العقود المطلوبة
تتضمن نتيجة الفشل المنظمة: `failureType`, `failureStage`, `providerId`, `modelId`, `retryable`, `retryAfterMs`, `partialOutputExists`, `sideEffectState`, و`recoveryAction`. تحتفظ نتيجة فشل الأداة باسم الأداة وcode وretryability وprovenance وحالة الأثر الجانبي. لا تُعاد محاولة أو تُSynthesise مخرجات نموذج بعد فشل artifact أو أثر جانبي غير محسوم. لكل طلب final projection واحدة مربوطة بـ`requestId`/رسالة المستخدم؛ لا تظهر إشعارات الإيقاف والخطأ كصفوف مستقلة متضاربة.

## الأوامر
- `python3 tools/verify_core_changes.py`
- `python3 scripts/airi_localization_health.py --strict`
- `./gradlew :app:testDebugUnitTest`
- `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest`
- `git diff --check`

## استراتيجية الاختبار
اختبارات JVM حتمية لبوابة terminal وCloud-to-UI typed failure mapping وفشل الأداة دون synthesis وحالات `LocalLlamaBackend` عند الإلغاء حتى لو لم يرسل native callback وتسلسل dispatch/cancel/dispatch والمهلة قبل أول token وربط الخطأ بطلبه. تُشغّل instrumentation المتاحة على emulator/جهاز إن توفر. لا يُدّعى اختبار جهاز فعلي دون اتصال جهاز مثبت.

## حدود التنفيذ
- دائمًا: لا تقبل callback بعد terminal أو generation mismatch؛ احفظ النص الجزئي؛ احترم CancellationToken؛ احجب إعادة تشغيل side effects؛ استعمل الموارد المترجمة؛ لا تكشف provider raw body أو الأسرار.
- دائمًا: حافظ على التوافق مع واجهات backend الحالية حيث لا تحمل typed errors، وحوّلها إلى unknown/legacy failure مع stage صريح بدل استنتاج التصنيف من النص.
- تجنب: تغيير schema أو dependency إلا إذا أثبتت الاختبارات ضرورة مباشرة.
- لا تدّعِ التحقق على جهاز حقيقي أو قتل process فعلي ما لم يحدث ذلك فعلًا.

## معايير الإنجاز
1. source contracts وstrict localization ينجحان.
2. لا يقبل المنسق أي token أو terminal callback متأخر، والنتيجة النهائية لا تتكرر.
3. structured failure يصل من Cloud/local backend إلى AgentLoop وChatViewModel دون تصنيف نصي في المسار الأساسي.
4. فشل artifact يحفظ metadata التفصيلية ولا يطلق synthesis أو replay تلقائيًا.
5. عرض نهائي واحد مرتبط بمعرّف طلبه يتضمن الإجابة/الجزء الجزئي ونتائج الأدوات والسبب والإجراء.
6. اختبارات regression والبناء المتاحان ناجحان؛ أي اختبار جهاز محجوب يذكر بوضوح.
7. التغييرات فقط ضمن هذا النطاق، committed ومدفوعة إلى `origin/main` دون force-push.
