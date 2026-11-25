# AIRI Core

**AIRI Core** هو مساعد ووكيل ذكاء اصطناعي لنظام **Android** يعمل وفق نهج **محلي أولاً مع ذكاء سحابي اختياري**. يجمع المشروع بين المحادثة، والذاكرة المقصودة، والمشروعات وملفاتها المُدارة، والمهارات، والمرفقات، والصوت، والنماذج المحلية عبر `llama.cpp`، ومزودي النماذج السحابية ضمن حدود صريحة للخصوصية والصلاحيات.

> AIRI ليس واجهة دردشة عامة. المهارة تصف workflow قابلاً لإعادة الاستخدام، والموصل يصرّح بالوصول إلى بيانات أو أداة خارجية، ولا يُنفّذ الوكيل أثراً خارجياً حساساً دون مسار الموافقة المخصص.

## نطاق الإصدار وحالته

هذا المستودع في **Feature Freeze** لإصدار Android محدد. الحالة الدقيقة هي **`FEATURE_FREEZE / SIGNED_RELEASE_CANDIDATE_EVIDENCED / EXTERNAL_GATE_HANDOFF`**. بوابات المصدر والبناء والاختبار الداخلية والتوقيع موثقة لحزمة محددة، لكن لا يوجد حتى الآن دليل جهاز حقيقي أو مزود حي أو متجر أو مراجعة قانونية؛ لذلك لا توجد دعوى إطلاق عام أو قبول Play.

| المجال | السلوك الحالي | مستوى الدليل |
|---|---|---|
| حدود المنتج | أسطح الدفع وStripe وسجل الفوترة والمتجر ومهارات المجتمع محجوبة fail-closed في هذا الإصدار. | **SOURCE_AND_CI_VERIFIED** |
| سياق المشروع والعزل | `ProjectContextResolver` يربط التنفيذ بالمشروع، ويمنع اختلاط الملفات أو نتائج المهام بين المشروعات. | **SOURCE_VERIFIED** |
| التعديل والموافقة والاستعادة | التعديل الخاص يمر بخطوة موافقة دقيقة، وترتبط النتيجة بـproject/task/run/step/artifact؛ اختبار Android يغطي قبول الاستعادة مرة واحدة والرفض بلا تطبيق. | **INSTRUMENTATION_VERIFIED** |
| الذاكرة وRAG | ذاكرة طويلة المدى مقصودة، رفض بيانات حساسة، واسترجاع معزول بالسياق؛ المحتوى التاريخي غير موثوق. | **SOURCE_VERIFIED** |
| المهارات والموصلات | اختصارات `/` للمهارات و`@` للمعرفة، مع فصل سجل المهارات عن الوصول إلى الأدوات أو البيانات الخارجية. | **SOURCE_VERIFIED** |
| المرفقات | صور وكاميرا وفيديو ونصوص وملفات؛ حدود حجم، تخزين خاص، كشف URI المكرر، وتنظيف الملفات عند حذف المحادثة. | **BUILD_VERIFIED** |
| الصوت | Vosk محلي للنص المنطوق وTTS وإظهار النص الجزئي أثناء الاستماع؛ إعداد wake-word الخارجي لا يدّعي التوفر دون أصل/مفتاح صحيحين. | **BUILD_VERIFIED** |
| الجدولة | وظائف WorkManager ذات معرّفات فريدة وسجل نتائج وقيود تشغيل محفوظة. | **SOURCE_VERIFIED** |
| الخصوصية وحذف البيانات | erase local data يمسح بيانات AIRI المحلية فقط ولا يدّعي حذف حساب أو بيانات مزود عن بعد. | **SOURCE_VERIFIED** |

## التحقق الحالي

| بوابة أو دليل | النتيجة المثبتة | الحد الصريح |
|---|---|---|
| [Android CI — signed candidate](https://github.com/AbdulLatef2380/AIRI-Project/actions/runs/32783660291) | `main` و`cp-foundation` عند `ca881a1b` اجتازا contracts 80/80 والتوطين وshared core وdebug وJVM/lint وrelease compile وsigned APK/AAB و`apksigner` وAPI 29 instrumentation وفحص JNI/native. | يثبت artifact محدداً فقط؛ لا يثبت Play أو device runtime أو مزوداً حياً أو قانوناً. |
| الحزمة الموقعة | APK SHA-256 `2faf1ec9d269d58eb93c98379bf93a2fc25b4a449c6f1a6bd2c36275e32b4b98`؛ AAB `f8816b28d7751ab974fe9a0a064baf18e9558a6a94415098e784f720b40eb30a`؛ R8 mapping `c988f131c9f44200a0b7be7419696d1ebadccce667ec019a7b72b8384b987b1c`. | hashes تخص evidence المرفوع في CI ولا تعني rollout أو نشر عام. |
| تحقيق وهوية التوقيع | لم يظهر مفتاح سابق قابل للاستعادة؛ أنشئت هوية production جديدة مع recovery مشفرة خارج GitHub. `apksigner` يثبت شهادة V2 fingerprint `EE:B5:1E:58:A3:71:85:F8:EC:1A:48:77:64:8F:9A:59:69:61:49:E7:0D:39:56:64:DF:F5:91:9C:82:C2:1A:F8`. | لا يكشف README مفتاحاً خاصاً أو كلمة مرور أو alias أو passphrase. |
| الجهاز والمزود والمتجر والقانون | مصفوفة التحقق وخطوات الحوكمة موجودة. | لا يوجد دليل API 26 وAPI 35/36 على جهاز arm64 حقيقي، أو Firebase/OAuth/Calendar/GitHub حي، أو سياسة خصوصية/Data Safety/Play. |

يحتوي [handoff النشر](docs/product/RELEASE_PUBLICATION_HANDOFF.md) على الأدلة الموقعة للمرشح الحالي، وقائمة الحواجز الخارجية التالية. يحتفظ [سجل التدقيق](docs/product/RELEASE_AUDIT_REGISTER.md) بالنتائج والحدود دون تخزين أسرار أو مفاتيح.

## البنية

```text
Compose UI / ViewModels
        │
        ├── Agent loop, planning and execution state
        ├── Project context, managed files, approvals and recovery
        ├── Model routing: local llama.cpp or cloud provider
        ├── Skills, tools and connector permissions
        ├── Memory admission, Room, embeddings and scoped RAG
        └── Voice, attachments, scheduled work and Android services
```

توجد خريطة أكثر تفصيلاً للحدود وملكية الحالة وتدفقات البيانات في [حزمة الهندسة](docs/architecture/OVERVIEW.md).

## البناء محلياً

| المتطلب | القيمة |
|---|---|
| JDK | 17 |
| Android SDK | API 36 |
| Gradle | 8.11.1 عبر الـwrapper |
| Android Gradle Plugin | 8.10.1 |
| Android NDK | 25.2.9519653 |
| CMake | 3.22.1 |

أنشئ `local.properties` محلياً فقط ويتضمن `sdk.dir=<Android SDK path>`؛ لا تضعه في Git. ثم شغّل:

```bash
JAVA_HOME=/path/to/jdk-17 ANDROID_HOME=/path/to/android-sdk \
  ./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

JAVA_HOME=/path/to/jdk-17 ANDROID_HOME=/path/to/android-sdk \
  ./gradlew --no-daemon --max-workers=1 :app:assembleRelease :app:bundleRelease :app:assembleDebugAndroidTest

python3 tools/verify_core_changes.py
python3 tools/security_scan.py
python3 scripts/airi_core_health.py
```

ينتج `release` المحلي مخرجات **غير موقعة فقط** ولا تستخدم للتوزيع. التوقيع المرجعي الحالي نفذ في CI المحمي على `main` بعد إعداد الأسرار الأربع عبر قناة آمنة. لا تضع قيمة من هذه القيم أو keystore في المستودع أو issue أو سجل بناء؛ تدوير الهوية أو إعادة التوقيع يتطلب evidence جديداً وحفظ recovery مشفر خارج GitHub.

## الوثائق

| المسار | الغرض |
|---|---|
| [الهندسة](docs/architecture/OVERVIEW.md) | حدود المنصة، تدفقات التشغيل، ملكية الحالة، وقاعدة البيانات. |
| [الأمان](docs/security/THREAT_MODEL.md) | تهديدات Android والوكيل وحدود البيانات ومسارات الاستجابة. |
| [كتالوج المهارات](docs/skills/SKILL_CATALOG_PIPELINE.md) | مسار اكتشاف المهارات والتنفيذ والموافقة، بما فيه منشئ المهارات المحلية وحدودها. |
| [إغلاق الإصدار](docs/product/AIRI_RELEASE_CLOSURE.md) | مصدر الحقيقة لـFeature Freeze وblocker ledger. |
| [حالة الإغلاق](docs/product/AIRI_FINAL_CLOSURE_STATUS.md) | خريطة الحالة المختصرة والدليل الداخلي والحواجز الخارجية. |
| [handoff النشر](docs/product/RELEASE_PUBLICATION_HANDOFF.md) | مسار التوقيع والجهاز والمزود والقانون والمتجر، دون ادعاء أنها مكتملة. |
| [سجل التدقيق](docs/product/RELEASE_AUDIT_REGISTER.md) | أدلة build/privacy/runtime ونتيجة تحقيق هوية التوقيع. |
| [جاهزية المرحلة 8](docs/product/AIRI_PHASE8_RELEASE_READINESS.md) | عقود حذف البيانات، التحديث/الرجوع، الأداء، ومصفوفة بوابات الجهاز. |
| [Manifest lineage](docs/REPOSITORY_DOCUMENT_LINEAGE.md) | المسارات canonical، مصدر الوثيقة، آخر commit، hashes التكرار، وقرار الاحتفاظ. |
| [فهرس التقارير](docs/REPORTS_INDEX.md) | فهرس مستقل لعشرة تقارير مع lineage ونتيجة الفحص أو النطاق. |
| [مراجعة نظافة المرحلة 9](docs/audit/PHASE9_REPOSITORY_CLEANUP_REVIEW_2026-11-13.md) | قرارات الاحتفاظ للتكرارات وJAR/ZIP/BIN وملف pyc المتتبع. |
| [Archive registry](docs/archive/PHASE9_RETENTION_REGISTRY.md) | سجل canonical/retained للوثائق التاريخية والتكرارات دون حذف تلقائي. |
| [بوابة الإصدار — المرحلة 10](docs/product/AIRI_PHASE10_RELEASE_GATE_REPORT_2026-11-13.md) | فصل الأدلة المثبتة للـcandidate الحالي عن بوابات CI والتوقيع والجهاز والمزود والقانون. |
| [التشغيل](docs/deployment/BUILD_AND_RELEASE.md) | إعادة إنتاج البنية والإصدارات وCI. |
| [التجاري](docs/commercial/OVERVIEW.md) | تموضع المنتج، الترخيص، white-label، والعناية الواجبة. |

## التموضع

التموضع الأساسي لـAIRI هو **وكيل ذكاء اصطناعي محلي أولاً للهواتف**: ذاكرة مقصودة، نموذج محلي قابل للتشغيل دون اتصال، وسحابة اختيارية، مع مهارات وموصلات قابلة للتوسعة. هذه البنية تدعم تطبيقاً مباشراً، وتكاملاً تقنياً، وترخيصاً، ومساراً مستقبلياً للـwhite-label من دون فرض paywall أو ادعاءات حول بيع بيانات المستخدم.

## المساهمة والمسؤولية

لا تُرسل مفاتيح مزودين أو ملفات مفاتيح التوقيع إلى المستودع. راجع [حدود الأمان](docs/security/SECURITY_BOUNDARIES.md) قبل إضافة موصل أو مهارة أو مسار مرفق جديد، وشغّل البوابات المحلية المذكورة أعلاه قبل فتح طلب دمج. لا تعِد فتح مسارات تجارية أو موصلات حية ضمن Feature Freeze إلا ضمن برنامج إصدار مستقل يملك دليلاً تقنياً وقانونياً وموافقات النشر المطلوبة.
