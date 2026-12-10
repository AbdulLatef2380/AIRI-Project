# Capability, Approval, and Artifact Closure Implementation Plan

> **For agentic workers:** تنفيذ الخطة مباشرة على أحدث `main` مع اختبار كل مهمة قبل الانتقال إلى التالية.

**Goal:** إغلاق المسار الفعلي من اكتشاف الأداة وإتاحتها إلى الموافقة والتنفيذ وتسليم artifact دون نجاح وهمي أو spinner معلّق.

**Architecture:** سيبقى `RuntimeToolCatalog` مصدر inventory، و`ToolExposurePipeline`/`CapabilityExecutionGateway` مصدر admission، و`ApprovalLifecycle` مصدر القرار النهائي. ستُنشأ/تُصلح حدوداً typed بين هذه الطبقات وبين `ToolDispatcher` وخدمات artifacts، مع إبقاء الأدوات ذات الأثر الجانبي fail-closed.

**Tech Stack:** Kotlin/Android unit tests، Firebase Functions/Node tests، AgentLoop، RuntimeToolCatalog، CapabilityExecutionGateway، ApprovalLifecycle، GeneratedArtifactService، MediaArtifactService.

**Spec:** طلب المستخدم بتاريخ 2026-12-11، مع التقرير `/home/ubuntu/upload/pasted_content.txt`.

## Global Constraints

- لا تعرض أداة artifact/write للنموذج دون readiness وowner وapproval contract صالح.
- لا تعتبر `registered` أو `enabled` أو `exposed` دليلاً على `authorized` أو `executed`.
- كل رفض/فشل/إلغاء/انتهاء موافقة terminal وidempotent ومربوط بـ execution/action.
- لا توجد رسائل نجاح دون receipt/evidence فعلي.
- لا تتجاوز Android SDK أو provider credentials؛ صنّفها كقيود تحقق خارجية.

## Review Focus

- أداة موجودة في catalog لكنها تُستبعد بسبب intent/budget: يثبت الاختبار سبب الحالة لا مجرد وجود الاسم.
- فشل إنشاء approval: ينتهي بـ blocked/failed واضح ولا يبدأ dispatcher.
- approval continuation بعد allow/deny/expired/unavailable: لا duplicate ولا orphan.
- artifact service غير متوفر أو receipt مفقود: لا success message ولا attachment وهمي.
- local/cloud/model adapter differences: يثبت الاختبار capability/admission لكل مسار.

### Task 1: Phase 1/2 inventory and admission

- [ ] تدقيق `RuntimeToolCatalog`, `ToolExposurePipeline`, `CapabilityExecutionGateway`, `AgentLoopToolAdmission` و`ToolDispatcher`.
- [ ] تحديد الفجوة الفعلية في registered/enabled/available/authorized/exposed.
- [ ] إضافة regression tests للأدوات التي يستبعدها intent أو budget ولحالات readiness.

### Task 2: Unified approval

- [ ] تدقيق `ApprovalLifecycle`, `ExecutionStatusBus`, device/file/terminal approval وTrust Center.
- [ ] إصلاح DENIED الزائف وفشل الإنشاء، وربط كل نتيجة بـ terminal event وcontinuation.
- [ ] اختبار allow/deny/expired/unavailable وإظهار الطلب داخل المحادثة.

### Task 3: Artifact execution and delivery

- [ ] تدقيق artifact workspace/owner و`GeneratedArtifactService` و`MediaArtifactService` وPPTX/PDF/DOCX/XLSX/ODP وFirebase callable.
- [ ] إصلاح أي boundary يمنح success بلا receipt أو وجود ملف.
- [ ] إضافة اختبارات contract للمخرجات وGEN-UI المحلي.

### Verification gate

- [ ] تشغيل اختبارات Kotlin/Gradle المتاحة و`cd functions && npm test` إذا تأثر backend.
- [ ] تشغيل `git diff --check` و`git status`.
- [ ] تصنيف Android build/instrumentation/provider verification حسب توفر البيئة.
