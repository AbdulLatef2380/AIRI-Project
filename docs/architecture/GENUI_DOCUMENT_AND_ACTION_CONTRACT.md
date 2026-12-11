# GenUI document and action contract

## مصدر المستند

GenUI مستند عرض مرتبط برسالة ومهمة وتشغيل وإجراء. لا يصبح JSON القادم من النموذج تفويضًا للتنفيذ. يمر المستند عبر compiler وnormalizer وadmission policy قبل العرض.

يحتفظ المستند بمعرف ثابت، schema version، مصدره، وحالة التوافق. المستند غير المعروف أو غير المتوافق يعرض fallback آمنًا ولا يرسل action إلى runtime.

## ربط دورة التنفيذ

كل إجراء قابل للتنفيذ يحمل `taskId` و`taskRunId` و`stepId` أو `actionId` عندما يكون ذلك مطلوبًا. تعرض المحادثة وسجل الوكيل وGenUI نفس الحالة القانونية: pending، running، waiting، completed، failed أو cancelled. لا تُنشئ GenUI تشغيلًا موازيًا خارج السجل.

## الأفعال والموافقة

يصف GenUI الإجراء والـarguments المنقحة، لكنه لا يقرر الصلاحية. يمر التنفيذ عبر policy وconnector أو tool runtime. تستخدم العملية `idempotencyKey` ثابتًا، وتظهر موافقة Trust Center عند الحاجة. الرفض يثبت في السجل ولا يؤدي إلى apply أو resume.

## المستندات والملفات

يرتبط artifact بمعرف ملف خاص، المهمة، التشغيل، الخطوة والإجراء. تُفتح الملفات من resolver داخلي مصرح به. لا يعرض renderer أسرارًا أو payload خامًا. الروابط الخارجية تمر برسالة تحذير، والروابط الداخلية والمراسي تستخدم resolver مختلفًا.

## التحقق

يجب أن تغطي الاختبارات schema hardening، normalization، source gate، execution graph، state persistence، action admission، وإعادة الفتح بعد process recreation. لا يُسجل نجاح UI اعتمادًا على وجود renderer فقط؛ يلزم دليل Android عند ادعاء سلوك اللمس أو TalkBack.

قبل dispatch، يجب أن يكون معرف الإجراء مسجلاً للمكوّن الحالي ومسموحًا في قائمة العقود. الإجراء الذي يحتاج موافقة يظل طلبًا للعرض، ولا يمنح renderer أو المستند نفسه سلطة تنفيذ. تُرفض الموافقة أو action المبنية على `stateVersion` قديم عند boundary الدائم، ويعاد تحميل الحالة قبل إظهار action قابلة للتنفيذ.

إعادة فتح مستند GenUI تبدأ بالتحقق من schema وrenderer والمصدر وعلاقات action/artifact من جديد؛ لا يعاد استخدام نتيجة compile سابقة. فشل تحميل artifact أو hash أو MIME أو owner يقدّم حالة unavailable ويمنع الفتح. حفظ المستند واستعادته في JVM لا يثبت إعادة فتح محادثة بعد قتل عملية Android؛ يلزم اختبار instrumentation يشمل قاعدة الرسائل والrenderer والartifact resolver.
