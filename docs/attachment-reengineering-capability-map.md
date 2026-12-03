# خريطة قدرات إعادة هندسة المرفقات — 2026-12-04

| الوحدة | المسؤولية | تعتمد على |
|---|---|---|
| `attachment-projection` | توصيل نواتج الأدوات/الموصلات/Artifacts/GenUI/Trace بعرض موحد دون اختلاق URI أو صلاحيات | — |
| `video-preview` | استخراج poster آمن خارج composition، وعرضه مع fallback وفتح التشغيل بطلب المستخدم فقط | `attachment-projection` |
| `attachment-data-integrity` | تدقيق وإصلاح import/export وRoom metadata وserialization وtransport/staging والاختبارات | — |

**ترتيب التنفيذ:** `attachment-projection` و`attachment-data-integrity` بترتيب مستقل، ثم `video-preview`، ثم مراجعة شاملة واختبار نهائي.

## الحدود
- لا اعتماديات أو تغييرات Gradle/Workflow جديدة.
- لا تُسجل البايتات أو بيانات الموصلات الحساسة في Trace.
- لا تمنح open/play/download/share إلا إذا كانت هناك آلية تنفيذ حقيقية ومصرح بها.
- التصدير الحالي يحفظ transcript وmetadata فقط؛ لا يدّعي تضمين ملفات staged الثنائية.
