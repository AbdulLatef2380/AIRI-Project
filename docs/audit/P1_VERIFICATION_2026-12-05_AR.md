# تدقيق P1 على `main` — 2026-12-05

## النطاق

تمت مراجعة أحدث نسخة مستوردة من الفرع `main` والالتزام `ff190d0386fe146202d35f0a08619c22bc1e9679`، مع التركيز على بنود P1. شملت المراجعة الكود الفعلي، عقود الحماية الساكنة، اختبارات codec، ومسارات الحفظ والعرض، ولم تعتمد على تقارير الحالة وحدها.

## الإصلاحات المنفذة في هذه الجولة

### P1.3 — استمرارية سياق التنفيذ

أضيفت الحقول nullable التالية إلى `ChatTurnMetadata`:

- `sessionId`
- `taskId`
- `runId`

تم رفع `CURRENT_SCHEMA_VERSION` إلى `2`. يقوم `ChatTurnMetadataCodec.encode` بتقليم هذه المعرّفات وحدّها إلى 120 حرفًا، ولا يزال `decode` يقبل schema v1؛ وبذلك لا تتطلب الإضافة migration لـRoom لأنها داخل JSON metadata.

تم ربط القيم الفعلية داخل `ChatViewModel.turnMetadataJson()`:

- `sessionId` من جلسة المحادثة الحالية.
- `taskId` من المهمة durable النشطة.
- `runId` من `currentRunId` للمهمة عند توفرها.

أضيفت اختبارات round-trip، والحدود، وقراءة JSON قديم من schema v1.

### P0.1/P1 boundary — نتيجة رفض side-effect

تم فصل النص model-facing عن السبب الداخلي المستخدم في سياسة admission. رسالة `blockedMessage` أصبحت قصيرة وآمنة ولا تحتوي على:

- `Tell the user`
- `Do not quote`
- `task-owned execution context`
- أسماء سياسة أو تفاصيل تنفيذية داخلية

ظل السبب الداخلي typed ومتاحًا لمسار العرض الآمن، ولم تُخفّف أي بوابة ownership أو approval أو fail-closed.

## أدلة التحقق

نجحت الفحوص التالية بعد التعديلات:

- `python3 tools/final_runtime_integration_audit.py`: **15/15 PASS**.
- `python3 tools/verify_capability_report.py`: **11/11 PASS**.
- `python3 scripts/static_chat_runtime_audit.py`: **35/35 PASS**.
- `python3 scripts/terminal_security_audit.py`: **12/12 PASS**.
- `python3 scripts/airi_attachment_security_scan.py`: **SOURCE_VERIFIED**.
- `python3 -m unittest scripts.test_legacy_static_audits -v`: **2/2 PASS**.
- فحص عدم وجود markers تعليمات داخل الجزء model-facing من `blockedMessage`: **PASS**.
- `git diff --check`: **PASS**.

## حدود الإثبات

محاولة تشغيل:

```text
./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest --stacktrace
```

لم تصل إلى compilation أو unit tests؛ توقفت أثناء تهيئة `:app` لأن بيئة Sandbox لا تحتوي Android SDK، والرسالة كانت:

```text
SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable
```

لذلك لا يُدّعى هنا نجاح Android unit tests أو build أو instrumentation. يجب اعتماد نتيجة CI/جهاز Android لإثبات هذه الطبقات. كما لا يُعتبر وجود ملفات الاختبار أو نجاح الفحوص الساكنة بديلاً عن runtime evidence.

## حالة P1

- **P1.1 capability snapshot:** العقود الساكنة ومسار inventory/snapshot موجودان وناجحان في الفحوص المتاحة؛ runtime device evidence مطلوب لإثبات السلوك النهائي.
- **P1.2 AgentLoop/Runtime/Sandbox/Terminal:** الربط والبوابات والعقود الساكنة ناجحة، مع بقاء إثبات Android/terminal runtime الفعلي مسؤولية CI أو الجهاز.
- **P1.3 RAG/ذاكرة/استمرارية:** أُغلقت فجوة معرّفات session/task/run، مع round-trip وschema v1 compatibility وbounds tests.
- **P1.4 capability answer وPrivacyGuard:** لم تُعثر فجوة جديدة في المسارات المفحوصة؛ الفحوص الحالية تؤكد استمرار privacy/runtime contracts، دون تجاوز PrivacyGuard.

لا يوجد commit أو push في هذه الجولة؛ التغييرات المحلية مقصودة وتحتاج مراجعة المستخدم قبل النشر.
