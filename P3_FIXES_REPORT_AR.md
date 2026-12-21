# تقرير تنفيذ المرحلة P3 (جزئي) — AIRI

**الحالة:** منفَّذ في الشيفرة، غير مُجمَّع وغير مُشغَّل. لا Gradle/SDK/شبكة.

## ما أُنجز
- **سجل موحّد لأدوات الأثر:** `ArtifactToolRegistry` هو التعريف الوحيد. استُبدلت القوائم اليدوية في: `AgentLoopTaskRuntime`، `ArtifactToolFailurePolicy`، `GeneratedArtifactReceiptParser`، `ActionCompletionGuard`، `AgentRequestPlanner`، `RuntimeToolCatalog`، وإدخالات `WRITE_FILES` في `ToolPermissionPolicy`. القوائم كانت متطابقة (17 اسمًا) فلا تغيير في السلوك، لكن أي أداة جديدة تُضاف الآن في مكان واحد.
- **توحيد مسار التوليد:** فرع الأثر في `ToolDispatcher` يفوّض إلى `DefaultArtifactGenerationRuntime` بدل نسخته المكررة من جدول التوجيه. صار JSON الخاص بالـ runtime شاملًا (`shareState`، `verification`، `notice`) فيبقى قارئ الإيصالات سليمًا. دليل `semanticVerified` يتبع `output.verified`.
- **اختبار منع الانحراف:** `ArtifactToolRegistryTest` يتحقق أن كل اسم له مخطط (عدا ثلاثة أسماء بديلة قديمة)، ومحمي بإذن `WRITE_FILES`، وله فرع في موجّه الـ runtime، وأن الموزّع لا يحتفظ بجدول خاص.

## ما لم يُنجز
- موافقات CONNECTOR/SKILL/CALENDAR_CREATE الدائمة بحجز لمرة واحدة: قرار تصميم يحتاج اختبار جهاز.
- وسم `synthetic` للحدث النهائي المركّب: لم أصل إلى موضع إنشائه.
- توثيق سياسة الاحتفاظ بأرشيف التتبع (200 رسالة / 100 لكل جلسة).
- اختيار مخزن التتبع الكنسي من بين ستة مخازن (P2 جعل القناة الدائمة بلا فقد ولم يدمج المخازن).
- اختبارات idempotency لكتابات الموصلات.

## أمر التحقق
```
./gradlew :app:testDebugUnitTest --tests "*ArtifactToolRegistryTest" --tests "*ArtifactGenerationRuntimeContractTest" --tests "*ScopedPermissionRegistryTest"
```
