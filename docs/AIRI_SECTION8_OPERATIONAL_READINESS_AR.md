# القسم الثامن — الجاهزية التشغيلية والتوسع والاستضافة

هذه الوثيقة تصف الحواجز المطبقة في الكود، ولا تدعي نشر Firebase/GCP أو اختبار جهاز أو مزود حي.

## الحواجز المطبقة

- كتالوج المزودين يبقى مصدر الحقيقة في `functions/broker/providers.js`. لا تُحوّل الوثائق أو الأرقام النظرية إلى دليل تشغيل. بوابة الجاهزية (`broker/readiness.js`) تطلب وثائق مؤرخة، عقدًا، scopes وصلاحيات، health، خريطة أخطاء، اختبارات، evidence وowner، وتمنع deprecation المنتهية دون قرار.
- `broker/operational.js` يسجل أحداثًا آمنة bounded labels فقط: `reauth_required` وhealth failures وlatency وrate limits وVault writes وFirestore-cost samples. لا يمرر token أو secret أو response خام.
- `broker/quotas.js` يفرض حدود subject/project/provider ونشاطًا متزامنًا ويعيد backpressure fail-closed. القيم افتراضية قابلة للضبط ولا تُعرض كحصة مزود حقيقية.
- `broker/recovery.js` يصدر metadata ومراجع Vault وhash فقط، ويرفض plaintext secrets ويمنع خلط tenants. لا توجد عملية restore للأسرار نفسها.
- `broker/cost-limits.js` يتحقق محليًا من حدود payload/batch/document/timeout/memory. `deploymentEvidence: NOT_RUN` مقصودة حتى يتم تشغيل Firebase Emulator ثم deployment موثق.
- مراقب الوثائق ينتج report وissue payload آمنًا، وGitHub Actions يفتح issue مراجعة عند drift. فتح issue لا يفعّل adapter تلقائيًا.

## الاستضافة والتكلفة

بيئة التطوير تستخدم Firebase Emulator حيث يتوفر، والإنتاج يتطلب Firebase Blaze مع budget alerts وquotas وinstance limits وSecret Manager. لا يحتوي هذا commit على دليل deployment حي أو billing configuration أو credentialed provider run. قبل التوسعة إلى 100+ يجب تشغيل اختبارات Emulator، قياس reads/writes، التحقق من TTL/indexes، اختبار الضغط وحدود Functions، ثم اعتماد budget وrollback.

## الاستعادة

يجب حفظ export metadata في تخزين محمي ومجزأ tenant-wise مع hash/checksum. عند الاستعادة يُعاد إنشاء metadata وVault references فقط؛ تبقى plaintext credentials داخل Secret Manager/Vault ولا تدخل export أو logs أو artifacts.
