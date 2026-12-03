# تقرير تدقيق ملكية المشاريع وعضوية المستخدمين في AIRI

**النطاق:** فرع `main` فقط في `/home/ubuntu/AIRI-main-audit`  
**HEAD المدقق:** `b3985dee` — `fix(ci): repair connector unit test compilation`  
**حالة الشجرة:** لا توجد تغييرات تنفيذية؛ أُنشئت فقط ملفات التقرير وملاحظات البحث الخارجي.  
**القرار:** مراجعة وتصميم فقط؛ لم تُنشأ Collections أو Rules أو APIs، ولم يُفعّل موصل أو نشر.

## القرار المعماري

لا توجد في آخر `main` بنية خادمية موثوقة وقابلة لإعادة الاستخدام تثبت ملكية مشروع أو عضوية مستخدم أو دوراً داخل مشروع. الموجود حالياً هو نموذج Workspace محلي في Android، مع عزل محلي للملفات والمعرفة والـartifacts، وعقد Broker صُمم ليطلب authorizer موثوقاً لكنه لا يملك مصدر عضوية إنتاجياً يقرأ منه.

لذلك لا يجوز ربط `ConnectionManager` بالإنتاج الآن. القرار الآمن والأقل تغييراً هو:

1. إبقاء Firebase Authentication مصدراً للهوية فقط، لا مصدراً للعضوية.
2. اعتماد مصدر عضوية خادمي واحد داخل طبقة Firebase/Firestore في مرحلة تنفيذ لاحقة، بعد الموافقة على مخطط البيانات وقواعده. لا يوجد هذا المصدر حالياً، ولا يُنشأ بموجب هذا التقرير.
3. جعل Firebase Callable Function نقطة التفويض الوحيدة لعمليات Broker. تتحقق الخادم من `request.auth.uid` وApp Check، وتقرأ العضوية من المصدر الخادمي، ثم تمرر إلى `ConnectionManager` نتيجة تفويض مشتقة من قراءة موثوقة، لا `projectId` القادم من Android وحده.
4. إبقاء `ConnectionManager` مسؤولاً عن دورة حياة الاتصال والعزل ومفاتيح التشفير، لا عن إنشاء نظام عضوية موازٍ. الـauthorizer يقرأ المصدر المعتمد، و`ConnectionManager` يرفض عند غيابه أو فشله.
5. إبقاء HPKE و`DEVICE_HPKE` و`SERVER_VAULT` كما هي من ناحية المبدأ، مع إلزامها بسياق التفويض نفسه قبل أي عملية اتصال أو فك/تخزين سر.

هذا قرار تصميمي، وليس موافقة على بدء التنفيذ.

## 1. هل توجد بنية ملكية وعضوية مشاريع قابلة لإعادة الاستخدام؟

**الإجابة: لا.** توجد primitives للعزل المحلي وللهوية ولحالة Broker، لكنها لا تشكل مصدر حقيقة للمشروع أو العضوية.

### ما وجدته في Android

- `WorkspaceRuntime.kt` ينشئ `WorkspaceSession` محلياً بمعرّف عشوائي قصير مشتق من UUID، ويستعيده ويحذفه من `SharedPreferences` باسم `airi_workspace_sessions`. هذا يجعل `sessionId` هو `projectId` في مواضع عديدة، لكنه لا يربطه بسجل Firebase أو مستخدم أو عضو.
- `ProjectFileManager.kt` يرشح الملفات ويتحقق من أن `file.projectId` يساوي المعرف المطلوب. كما يضع الملفات وسجل النسخ في مجلدات محلية scoped بالمشروع. هذا عزل داخل مساحة التطبيق على الجهاز، وليس authorization خادمي.
- `ProjectKnowledgeManager.kt` يفهرس المعرفة حسب `projectId` محلياً. لا توجد فيه عضوية أو مالك أو دور خادمي.
- `ArtifactManager` وسياق المشروع و`ProjectFileEditRuntime` يربطون الـartifact أو التعديل بالمشروع والمهمة والجلسة المحلية. فحص `workspaceOwns(projectId)` يقارن بالجلسة النشطة المحلية، ولا يثبت عضوية Firebase.
- `AuthService.kt` هو facade لـFirebase Auth. يثبت هوية المستخدم الحالي، لكنه لا يعرض نموذج مشروع أو قائمة أعضاء أو دوراً.

هذه الفحوص مفيدة لمنع أخطاء خلط السياق داخل الجهاز، لكنها لا تمنع مستخدماً مصادقاً عليه من إرسال `projectId` لمشروع آخر إلى خادم ما لم يتحقق الخادم من العضوية.

### ما وجدته في الخادم

- `functions/broker/connection-manager.js` يفرض حقن دالة `trusted project-membership authorizer`. هذا تصميم fail-closed جيد، لكنه يثبت الحاجة إلى المصدر ولا يوفر المصدر نفسه.
- مفتاح الاتصال مركب من `airiUserId + projectId + providerId + connectionId`. التركيب يعزل السجلات إذا كانت المكونات موثوقة، لكنه لا يحول `projectId` إلى دليل ملكية.
- اختبارات `connection-manager.test.js` تستخدم authorizer تجريبياً يعتمد على بيانات caller الاختبارية مثل `caller.projectIds.includes(key.projectId)`. هذا يثبت خصائص العزل، ولا يثبت وجود implementation إنتاجي يملأ هذه البيانات من نظام عضوية موثوق.
- `functions/broker/callables.js` يتحقق من `request.auth.uid` ومن App Check بحسب callable، ثم يمرر `{ uid }` إلى Broker مع بيانات الطلب. لا توجد قراءة عضوية مشروع ولا تحقق خادمي من `projectId` قبل استدعاء ConnectionManager.
- `connection-store.js` و`store.js` يحفظان حالة Broker وعملياته وجلساته ومعلوماتها، لا ملكية المشروع أو عضوية المستخدم.
- `secret-vault.js` يحتوي `GcpSecretVault` لـ`SERVER_VAULT`، لكنه مخزن أسرار لا مخزن عضوية.

### ما تقوله قواعد Firestore والوثائق

`firestore.rules` تحمي مسارات المستخدم والأجهزة والذاكرة والاستمرارية وبعض حالات Broker، وتمنع وصول العميل المباشر إلى Broker collections. لا توجد مسارات فعلية للمشاريع أو أعضاء المشاريع أو الأدوار أو الدعوات. كذلك لا توجد فهارس أو repository أو data model خادمي يعالج دورة عضوية.

تؤكد وثيقة `docs/p5/UNIFIED_BROKER_ROADMAP_STATUS_2026-12-02_AR.md` صراحةً أن M2 أضاف metadata وحالات CAS، لكنه لم يوصل `ConnectionManager` بـcallable إنتاجي ولم يجد مصدراً موثوقاً للعضوية. وتؤكد `docs/product/AIRI_PRODUCT_GAP_MATRIX.md` أن Team workspace، بما فيه members وroles وprojects وpolicies وaudit، مصنف `MISSING`، بينما تصنف خارطة الطريق التجارية enterprise/teams/roles كمسار `EXTERNAL`.

## 2. دورة حياة المشروع الحالية

### الإنشاء والتخزين

الإنشاء الذي يمكن إثباته من المصدر هو إنشاء جلسة Workspace محلية في `WorkspaceRuntime`. تُحفظ بيانات الاسم والوصف والمعرف والتوقيت والحالة في `SharedPreferences`. لا يوجد إنشاء خادمي لمشروع.

### الربط بالمستخدم

الربط الحالي غير خادمي. الجلسة موجودة في مساحة تخزين التطبيق، وقد يستخدم التطبيق Firebase Auth في وظائف أخرى، لكن لا يوجد سجل يثبت أن `uid` مالك لـ`sessionId` أو أن هذا المعرف مشروع عالمي. لذلك لا يجوز استخدام UID وحده لإثبات العضوية.

### الاسترجاع

يستعيد Android جلساته المحلية من `airi_workspace_sessions`. يستعيد `ProjectFileManager` و`ProjectKnowledgeManager` و`ArtifactManager` بيانات scoped بالمعرف المحلي. هذا استرجاع محلي، وليس استعلاماً خادمياً مقيداً بعضوية.

### المشاركة والأدوار

لم أجد مساراً إنتاجياً لإنشاء دعوة أو قبولها أو مشاركة مشروع أو تعيين مالك أو عضو أو دور. ميزات التعاون/المشاركة في gap matrix مفقودة أو خارجية، وليست مصدراً قابلاً لإعادة الاستخدام.

### الحذف وإلغاء العضوية

`closeSession` يحذف/يغلق الجلسة المحلية، كما توجد مسارات حذف بيانات الحساب وطلبات حذف Cloud Data مرتبطة بهوية المستخدم. هذا لا يساوي حذف مشروع خادمي أو إلغاء عضوية أو إبطال جلسات Broker مرتبطة بالمشروع. لا توجد عملية خادمية مثبتة لـowner removal أو member revoke أو project disabled.

### تصنيف الثقة

- **حد ثقة محلي:** الجلسة النشطة، الملفات المحلية، المعرفة المحلية، artifacts، وفحوص ربط المهمة بالمشروع.
- **هوية خادمية:** Firebase Auth UID؛ يجيب عن «من المتصل؟» فقط.
- **حالة Broker خادمية:** operation/lease/authorization/session/connection metadata؛ تحمي دورة Broker ولا تثبت عضوية المشروع.
- **معلومة غير موثوقة حتى يتحقق الخادم منها:** أي `projectId` أو `providerId` أو `connectionId` قادم من Android. يمكن استعماله كمفتاح طلب، لا كدليل صلاحية.
- **غير موجود:** مصدر حقيقة للمالك والأعضاء والأدوار وحالة المشروع.

## 3. التصميم الأقل تغييراً والأكثر أماناً

التصميم المقترح هو إضافة **مصدر عضوية واحد خادمي** داخل Firebase/Firestore في مرحلة لاحقة. أسماء المسارات التالية تصميم مقترح وليست Collections موجودة أو منشأة في هذه المراجعة.

يمكن اختيار نموذج parent project مع membership records تابعة له، أو نموذج membership keyed by `(projectId, uid)`. المهم أن يكون هناك سجل خادمي محمي لا يستطيع العميل إنشاؤه أو تعديل owner/role فيه مباشرة. يضم السجل، بالحد الأدنى، `projectId`، `uid`، `role`، `state`، وحقول التدقيق والتواريخ. ويضم سجل المشروع حالة `active/disabled/deleted` ومالكاً خادمياً.

صلاحيات الحد الأدنى المقترحة:

- `owner`: إنشاء المشروع، إدارة الأعضاء، تغيير الأدوار، تعطيل/حذف المشروع، وإلغاء العضوية وفق سياسة واضحة.
- `member`: الوصول فقط إلى العمليات التي يسمح بها الدور؛ لا يستطيع ترقية نفسه أو تعديل سجل العضوية.
- أي حالة غير موجودة أو `revoked` أو مشروع `disabled/deleted`: رفض fail-closed.
- إنشاء العضوية وتغيير owner والدور والحذف يتم عبر callable خادمي أو مسار إداري موثوق، وليس بكتابة عميل مباشرة.
- لا يُوثق قرار العضوية في `ConnectionManager` نفسه. يحقن الـcallable authorizer الذي يقرأ المصدر الوحيد ويعيد قراراً من نوع `allow/deny` مع الدور والنسخة/التوقيت اللازمين للتدقيق.

### مسار callable الآمن المقترح

1. يستقبل callable `projectId` وبيانات العملية المطلوبة، ويعاملها كمدخلات غير موثوقة.
2. يتحقق من وجود `request.auth`، ويأخذ UID من token context فقط؛ لا يقبل `uid` يرسله العميل.
3. يفرض App Check حيث تنطبق سياسة المنتج، مع الاحتفاظ بأن App Check يثبت سلامة التطبيق/الطلب وليس عضوية المشروع.
4. يتحقق من شكل المعرفات والعملية والنطاق المطلوب، ويرفض الحقول الزائدة أو المتعارضة.
5. يقرأ حالة المشروع وعضوية `(projectId, request.auth.uid)` عبر Admin SDK/Repository الخادمي. لا يعتمد على Security Rules وحدها لأن Admin SDK يتجاوز قواعد العميل، ولا يعتمد على `projectId` وحده.
6. يتحقق من أن المشروع نشط، وأن العضوية فعالة، وأن الدور يجيز العملية والنطاق المطلوب. عند غياب السجل أو فشل القراءة: `permission-denied` أو `failed-precondition` مع عدم كشف تفاصيل داخلية.
7. يبني caller داخلياً من القيم الموثوقة: UID من Auth، project ID الذي تم التحقق من سجله، الدور، والعملية. ثم يستدعي `ConnectionManager` مع authorizer نفسه أو نتيجة تفويض لا يمكن للعميل تزويرها.
8. يمرر إلى Broker فقط provider/connection/scopes التي جرى التحقق منها. لا يسمح بتمرير authorization context خام من Android.
9. يسجل audit آمن دون tokens أو secrets، ويجعل عمليات exchange/refresh/revoke idempotent حيث يلزم.
10. عند إزالة العضوية أو تعطيل المشروع، يمنع العمليات الجديدة، ويلغي/يعلم الاتصالات ذات الصلة وفق سياسة revoke، مع عدم اعتبار حذف الجلسة المحلية إلغاءً خادمياً.

قواعد Firestore المستقبلية يجب أن تمنع client-written membership وowner escalation، وتتحقق من الحقول الثابتة في `request.resource`، وتحد استعلامات العميل بنطاق يسمح بإثبات العضوية. توثيق Firebase يوضح أن `request.auth` يحمل هوية Auth وأن القواعد تستطيع استخدام `get/exists` لفحص مستندات التفويض، لكنها ليست filters، ولها حدود لعدد document access calls؛ لذلك يجب تصميم الاستعلامات والقواعد بحذر [1].

## 4. أثر القرار على التشفير والموصلات

### HPKE وDEVICE_HPKE

لا يحتاج التصميم إلى تغيير primitive التشفير. يجب أن يسبق إنشاء أو استخدام envelope تحقق عضوية المشروع. يجب أن يبقى `sealInfo` مرتبطاً بـUID الموثق، وproject، وprovider، وconnection، وoperation، وfingerprint. أي mismatch في مستخدم أو مشروع أو عملية يجب أن يفشل حتى لو امتلك المهاجم ciphertext صحيحاً.

يجب إكمال اختبار interop حقيقي بين Node وAndroid/Tink قبل إعلان الجاهزية. اختبارات Node الحالية للـbinding وreplay وidempotency لا تثبت التوافق على جهاز Android.

### SERVER_VAULT

`SERVER_VAULT` يجب ألا يصبح طريقاً لتجاوز التفويض. لا يُقرأ أو يُكتب secret إلا بعد تحقق العضوية، وبمفتاح مركب يظل مرتبطاً بـ`airiUserId + projectId + providerId + connectionId`. تنفيذ `GcpSecretVault` موجود محلياً مع fake tests، لكن الاختبار الحي والنشر محجوبان بسبب غياب حساب فوترة موثق في تقارير المشروع. يجب تطبيق أقل صلاحية على حساب runtime، لا منح صلاحية عامة للعميل أو لحساب غير مثبت.

### GitHub App وباقي الموصلات

`GithubBrokerClient.kt` ما زال typed contract، و`NotConfiguredGithubBrokerClient` يفشل مغلقاً، ووثيقة wire contract حالتها `NOT_APPROVED / NOT_IMPLEMENTED`. لا يغير مصدر العضوية هذا الوضع ولا يبرر تفعيل GitHub. عند التنفيذ لاحقاً يجب أن يمر GitHub وكل provider آخر من نفس membership authorizer، وأن يكون repository grant محدوداً بالمشروع/المهمة والنطاق، مع رفض grant لمستودع خارج المشروع. لا ينبغي أن يملك كل موصل نظام أعضاء خاصاً به.

## 5. اختبارات العزل المطلوبة قبل أي ربط إنتاجي

يجب تنفيذها أولاً في Emulator Suite وباختبارات callable، ثم اختبار خارجي محدود عند توفر بيئة مدفوعة وبيانات اعتماد مصرح بها:

- مستخدم A يطلب مشروع B: رفض قبل exchange أو refresh أو revoke.
- عضو مشروع بدور محدود يحاول owner action أو scope أعلى: رفض.
- عضو يُزال أو يصبح `revoked`: رفض العمليات الجديدة، وفحص سياسة إبطال الاتصالات القائمة.
- مشروع `disabled` أو `deleted`: رفض كل عمليات Broker الجديدة.
- `projectId` مزور أو مشروع صحيح مع `uid` مختلف: رفض؛ لا يعتمد الاختبار على client-provided UID.
- اختلاف `airiUserId` أو project/provider/connection في مفتاح الاتصال: رفض cross-user وcross-project.
- محاولة repository grant لمستودع خارج project: رفض.
- callable بلا Auth أو بلا App Check أو بتوقيع/بيانات malformed: رفض مناسب دون تسريب.
- قواعد Firestore تمنع قراءة/كتابة membership من العميل، وتمنع owner escalation، وتمنع query قد يعيد مشاريع غير مصرح بها.
- إنشاء/قبول/إلغاء دعوة وحالات السباق: اختبار CAS وidempotency وعدم double ownership.
- OAuth replay وauthorization session expired وwrong operation: رفض.
- HPKE wrong-user، wrong-project، wrong-provider، wrong-connection، wrong-operation، وreplay: رفض.
- `SERVER_VAULT` بدون Vault أو مع secret name غير مطابق: رفض، مع اختبار صلاحيات runtime الحقيقية لاحقاً.
- حذف الحساب مقابل حذف المشروع: التأكد من عدم بقاء عضوية أو اتصال قابل للاستخدام، وعدم حذف موارد لا يملكها المستخدم.

## 6. عوائق ربط ConnectionManager بالإنتاج

العوائق الحالية حاسمة وليست تحسينات اختيارية:

1. لا يوجد مصدر عضوية/ملكية خادمي.
2. callable لا يربط `projectId` بعضوية أو دور، ويمرر UID فقط.
3. لا توجد قواعد أو repositories أو models لمشروع/عضو/دور/دعوة/إلغاء عضوية.
4. `projectId` في Android محلي غالباً، ولا يمكن ترقيته إلى tenant ID موثوق دون ترحيل وتصميم هوية عالمي.
5. لا يوجد اختبار حي لـFirebase Auth/App Check/Callable بعد النشر.
6. `SERVER_VAULT` يحتاج Secret Manager وفوترة واختبار runtime IAM حقيقي؛ التقرير السابق سجل `UREQ_PROJECT_BILLING_NOT_FOUND` للمشروع `fir-96852`.
7. HPKE Android/Tink ↔ Node interop غير مثبت على جهاز.
8. لا توجد دورة OAuth حية مع provider production ولا health/revoke حي موثق.
9. عقد GitHub Broker غير معتمد ولا منفذ إنتاجياً.

إذن نجاح اختبارات العزل المحلية لا يكفي لإعلان M2 حي أو تفعيل موصل.

## 7. Firebase أم Cloudflare للميزانية الحالية؟

### Firebase Spark وBlaze

Spark هو المسار الأقرب لميزانية صفر لاختبار Auth/Firestore محلياً أو باستخدام الحصص المجانية، ولا يتطلب وسيلة دفع. لكن نشر Cloud Functions يتطلب Blaze وفق التوثيق الرسمي [2]. صفحة الأسعار تذكر أن Blaze يضم استخدام Spark المجاني مع دفع حسب الاستخدام، وتعرض حصص Firestore المجانية مثل 1 GiB تخزين و50 ألف قراءة و20 ألف كتابة يومياً، كما تعرض حصصاً مجانية لـCloud Functions على Blaze؛ هذه الحصص ليست بديلاً عن وجود حساب فوترة أو ضمان فاتورة صفرية [3]. كما أن TTL وPITR والنسخ الاحتياطي والاستعادة وعمليات clone في Firestore تتطلب billing وفق صفحة الحصص [4].

بناءً على ذلك، الخيار الواقعي الأقل تغييراً هو البقاء على Firebase، واستخدام Emulator Suite للتطوير والاختبارات، وعدم إعلان Broker إنتاجي أو `SERVER_VAULT` حي قبل توفير Blaze مع ميزانية وحدود وتنبيهات. يمكن أن تكون التكلفة الفعلية صفراً أو قريبة منه عند البقاء تحت الحصص، لكن لا يجوز ضمان ذلك مسبقاً لأن Blaze pay-as-you-go وقد توجد خدمات Google أخرى وتكاليف شبكة/بناء/أسرار.

### Cloudflare Workers وD1/KV/R2/Durable Objects

Cloudflare Workers Free يذكر 100,000 طلب يومياً و10ms CPU لكل invocation. D1 على الخطة المجانية يذكر 5 ملايين صف مقروء يومياً و100 ألف صف مكتوب يومياً و5GB و10 قواعد بيانات. الخطة المدفوعة لها حد أدنى 5 دولارات شهرياً للحساب، قبل أي تجاوزات [5]. R2 يتيح 10GB-month مجاناً، ومليون Class A و10 ملايين Class B شهرياً، مع egress مجاني؛ لكنه ليس بديلاً تلقائياً عن مخزن membership أو secret vault [6]. توصي Cloudflare بـKV للبيانات التي لا تتطلب consistency فورية، وR2 للملفات، وDurable Objects للتنسيق القوي لكل tenant/resource، وD1 للبيانات العلائقية [7].

يمكن نظرياً إبقاء Firebase Auth والتحقق من Firebase ID token في Worker مخصص، لكن ذلك سيضيف حدوداً جديدة: verifier للرموز، تخزين عضوية جديد، إدارة أسرار ومفاتيح، سياسة consistency، تكامل App Check أو بديله، وترحيل/ازدواجية بيانات بين Firebase وCloudflare. لا يوجد في `main` أي من هذه المكونات. لذلك Cloudflare ليس إصلاحاً أقل تغييراً، ولا ينبغي نقل Broker أو Auth إليه قبل تصميم وتنفيذ واختبار كاملين. يصلح كخيار مستقبلي إذا أصبحت كلفة/قيود Google غير مقبولة، وليس كحل لهذه المراجعة.

## 8. مقارنة آخر HEAD مع التقارير السابقة

التقرير السابق في `27217c67` كان أقدم من HEAD الحالي. بعده أضافت السلسلة توثيقاً لحالة billing، و`GcpSecretVault`، ووضحت حالة التسليم والـCI، ثم أصلحت آخر commit مشكلة compilation لاختبار connector في `b3985dee`. لم أجد في سجل `main` الحالي commit يضيف مشروعاً خادمياً أو membership repository أو roles/Rules أو callable authorization. لذلك النتيجة السابقة ما زالت صحيحة، مع تحديث مهم: آخر HEAD يثبت إصلاح CI المذكور، لكنه لا يغير قرار العضوية أو جاهزية الإنتاج.

## 9. الخطوة التنفيذية التالية بعد التدقيق

بعد اعتماد هذا التقرير فقط، تكون الخطوة التالية **تصميماً تنفيذياً منفصلاً** لا يبدأ بتعديل ConnectionManager أو تفعيل موصل:

1. اعتماد هوية المشروع العالمية وسياسة الأدوار ودورة project/member lifecycle.
2. اختيار مخطط membership واحد وrepository واحد، مع threat model وقرار من يملك عمليات الإدارة.
3. كتابة اختبارات Emulator/RPC للحالات المذكورة قبل كود الإنتاج.
4. تنفيذ طبقة membership وcallable management وRules في تغيير مستقل، مع migration design للجلسات المحلية دون اعتبارها ملكية.
5. ربط authorizer الخادمي بـ`ConnectionManager` مع fail-closed، ثم تشغيل اختبارات cross-tenant وHPKE.
6. بعد ذلك فقط: إعداد Blaze/Secret Manager بميزانية وتنبيهات، اختبار Auth/App Check وVault وOAuth الحي، ثم مراجعة اعتماد GitHub wire contract.

لا ينبغي تنفيذ الخطوة التالية على `main` قبل اعتماد المخطط والاختبارات، ولا ينبغي ملء `caller.projectIds` من Android أو إضافة bypass حتى تمر الاختبارات.

## الإجابات المباشرة المطلوبة

1. **هل توجد بنية ملكية وعضوية قابلة لإعادة الاستخدام؟** لا؛ توجد هوية Auth وعزل محلي وحالة Broker فقط.
2. **ما الملفات والمسارات المسؤولة؟** `WorkspaceRuntime.kt` وملفات المشروع/المعرفة/artifact للعزل المحلي؛ `AuthService.kt` للهوية؛ `connection-manager.js` لفرض authorizer والعزل؛ `callables.js` لنقطة الدخول الحالية؛ `firestore.rules` وindexes لحالة Firebase الحالية، ولا يحتويان نموذج عضوية.
3. **ما التصميم الأقل تغييراً والأكثر أماناً؟** مصدر عضوية خادمي واحد داخل Firebase/Firestore، callable يتحقق server-side، وauthorizer يقرأ المصدر نفسه دون عضوية مكررة في ConnectionManager.
4. **ما اختبارات العزل؟** cross-user/project، الأدوار، revoke/delete/disabled، forged IDs، Auth/App Check، Rules emulator، OAuth replay، repository grant، وHPKE/Vault binding.
5. **ما عوائق الإنتاج؟** غياب المصدر، callable غير مربوط بالعضوية، عدم وجود lifecycle خادمي، billing/Secret Manager، interop، OAuth حي، وGitHub contract غير المعتمد.
6. **ما الاستضافة الواقعية؟** Firebase مع Emulator للتطوير وBlaze عند الحاجة للنشر؛ Cloudflare خيار مستقبلي لا يقلل التغيير ولا يثبت العضوية تلقائياً.
7. **ما الخطوة التالية؟** اعتماد نموذج العضوية والتهديدات والاختبارات أولاً، ثم تنفيذ طبقة العضوية في تغيير مستقل، وبعد نجاحها فقط ربط ConnectionManager.

## المراجع

[1]: https://firebase.google.com/docs/firestore/security/rules-conditions "Firestore Security Rules conditions and authorization"
[2]: https://firebase.google.com/docs/functions/get-started "Get started with Cloud Functions for Firebase"
[3]: https://firebase.google.com/pricing "Firebase pricing plans"
[4]: https://firebase.google.com/docs/firestore/quotas "Cloud Firestore quotas and limits"
[5]: https://developers.cloudflare.com/workers/platform/pricing/ "Cloudflare Workers platform pricing"
[6]: https://developers.cloudflare.com/r2/pricing/ "Cloudflare R2 pricing"
[7]: https://developers.cloudflare.com/workers/platform/storage-options/ "Cloudflare Workers storage and database options"
[8]: https://firebase.google.com/docs/functions/callable "Firebase callable functions"
[9]: https://firebase.google.com/docs/auth "Firebase Authentication"
