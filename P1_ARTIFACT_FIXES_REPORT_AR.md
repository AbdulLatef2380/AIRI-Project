# تقرير تنفيذ المرحلة P1 — AIRI

**الحالة:** منفَّذ في الشيفرة، **غير مُجمَّع وغير مُشغَّل**. لا Gradle ولا Android SDK ولا شبكة في بيئة التنفيذ، ولا `.git` في الأرشيف (لا يوجد HEAD SHA). كل ما يلي في خانة "منفّذ" يعني: كُتب وروجع. وما في خانة "مُتحقَّق منه" يعني: جُرّب فعليًا بأداة خارجية.

## ما تغيّر

| البند | الإصلاح | الملفات |
|---|---|---|
| F1/F2، D-1..D-3 | مسار `pptx` يخزّن البايتات بنوع `PPTX`؛ الاسم الافتراضي `airi-presentation.pptx`؛ لا `deck.pptx.odp`؛ `.odp` يبقى مدعومًا صراحةً | `GeneratedArtifactService`، `ArtifactGenerationRuntime`، `ToolDispatcher`، `ToolSchema` |
| سجل PPTX | إعادة كتابة المولّد: الماستر مرتبط بالثيم (كان غير مرتبط)، ثيم كامل، placeholders، `presProps/viewProps/tableStyles/app.xml`، RTL للعربية، شرائح استكمال بدل القص، رفض >100 شريحة | `PptxGenerator` |
| بوابة الصيغ | `ArtifactFormatVerifier` يفحص التوقيع وCRC ومركز ZIP وأنواع المحتوى والعلاقات وأجزاء الحزمة وMIME/الامتداد وxref وPDF وJSON/CSV/XML صارمًا؛ تُشغَّل على البايتات المقروءة من القرص بعد التنقيح؛ تفشل ⇒ يُحذف الأثر | `ArtifactFormatVerifier`، `GeneratedArtifactService`، `ArtifactManager` |
| `verified` | لم يعد ثابتًا: `result.verified && فحص القرص`؛ حقل `verification` جديد؛ `semanticVerified` في دليل الأداة يتبعه | `GeneratedArtifactService`، `ArtifactGenerationRuntime`، `ToolDispatcher` |
| ZIP | `compress_files` و`generate_app` تمران بالبوابة نفسها؛ أسماء مكررة تُرقَّم بدل فشل ZIP | `GeneratedArtifactService` |
| F11 PDF | صفحات A4 متعددة، لا قص صامت (رفض >500 صفحة)، عربية عبر `PdfDocument`+`StaticLayout` على الجهاز، الواجهة المحمولة ترفض غير اللاتينية بخطأ صريح، `Locale.ROOT` | `PdfWriter`، `AndroidPdfBackend`، `DocumentGenerator` |

إضافات خارج P1 لأن البوابة تعتمد عليها: ODS/ODP/EPUB 3/DOCX/XLSX (F12–F15، R-2)، `XmlText` لحذف المحارف غير الصالحة في XML، إبقاء امتداد الاسم غير اللاتيني في `safeArtifactName`، `shareState=local_share_available`، وتجميع محلل CSV متعدد الأسطر.

## ما جُرّب فعليًا (بأدوات خارجية، على نماذج Python مطابقة للخوارزمية)
- بنية PPTX: تفتح في python-pptx، وتُرسم في LibreOffice (عربية متصلة RTL، إنجليزية LTR، الهروب `& < >` سليم).
- ODS: تُقرأ خلاياها الحقيقية (42 رقمًا) عبر pandas/odfpy. ODP: تُحوَّل إلى PDF. EPUB: يقرؤها pandoc. DOCX: أنماط العناوين وRTL في python-docx وLibreOffice.
- PDF المحمول: 10 صفحات، كل الأسطر محفوظة، المحارف المميزة تظهر، الأقواس والشرطة العكسية سليمة، xref يتحقق، وقاعدة المحقق تقبل ملف reportlab حقيقيًا.
- قواعد OPC في المحقق تقبل ملفات python-docx وopenpyxl وpython-pptx الحقيقية وترفض الحزمة التي ينقصها الثيم.

## ما **لم** يُجرَّب
- ترجمة Kotlin، وتشغيل أي اختبار JUnit (الجديدة: `ArtifactFormatVerifierTest`، `P1ArtifactFixesTest`؛ المعدّلة: `DocumentGeneratorTest`).
- `AndroidPdfBackend` على جهاز: شكل العربية، الخط الاحتياطي، تضمين الخطوط، أداء مستند طويل.
- فتح PPTX في PowerPoint أو Keynote نفسيهما (جُرّب python-pptx وLibreOffice فقط).
- تغيّر سلوك `contentTypeMatches`+البوابة في `ArtifactManager` مع كل المستدعين على جهاز.

## تعارضات عولجت
- اختبار قديم كان يشترط `/Identity-H` بلا خط مضمّن (أي يثبّت العيب) — استُبدل.
- إعلان `pptx` في `DocumentFormatRegistry` كان بلا مسار فعلي؛ صار صحيحًا بعد الإصلاح فلم تُزَل الصيغة.
- `safeArtifactName` كان يحوّل العنوان العربي إلى اسم `pdf` بلا امتداد فتفشل البوابة؛ أُصلح.
- `.gradle` في الأرشيف لم يُمسّ.

## أوامر القبول المطلوبة منك
```
./gradlew :app:testDebugUnitTest --tests "*ArtifactFormatVerifierTest" --tests "*P1ArtifactFixesTest" --tests "*DocumentGeneratorTest" --tests "*UnifiedArtifactContractTest" --tests "*ArtifactGenerationRuntimeContractTest"
```
ثم على جهاز: `generate_presentation` باسم `deck.pptx` وافتحه في PowerPoint؛ `generate_pdf` بنص عربي طويل (أكثر من صفحة) وراجع الاتجاه والصفحات؛ `compress_files` على أثرين بنفس الاسم.

## المتبقي من الخطة
P2 (إسقاط أحداث السجل `AgentEventBus`، `WriteResult.Rejected`، `refund` للاعتماد، هوية المالك، ثبات `serverUrl`/النموذج، fallback الظاهر)، P3 (اختبارات الموافقات والاستئناف، توحيد `ToolDispatcher` مع `ArtifactGenerationRuntime` وقوائم الأدوات)، P4 (ترتيب التنقيح لحالات JSON حدّية)، والمرحلة 6 (استكمال التدقيق).
