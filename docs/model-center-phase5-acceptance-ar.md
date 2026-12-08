# تحقق المرحلة الخامسة — مركز المزوّدين والنماذج

## العقود الرسمية المعتمدة للاكتشاف

هذه العقود هي أساس اختبارات HTTP والـpagination. لا تفترض الاختبارات ترتيبًا ثابتًا للنماذج أو قائمة نماذج بعينها، لأن الكتالوجات تتغير.

- **OpenAI:** `GET /v1/models` يستخدم Bearer token عبر HTTPS. مرجع List Models لا يوثق `after` أو `limit` أو أي آلية pagination لهذا endpoint؛ لذلك يجب ألا يضيف العميل cursor غير موثق. الاستجابة الموثقة `object: "list"` و`data` من نماذج تحتوي `id` وحقولًا وصفية أساسية. [1] [2]
- **Anthropic:** `GET /v1/models` يستخدم `x-api-key` أو Bearer token، مع `anthropic-version` مطلوب وفق النظرة العامة للـAPI. الصفحة تسمح `limit` وتوثق `after_id` اعتمادًا على `last_id` عندما تكون `has_more=true`. [3] [4]
- **Gemini:** `GET /v1beta/models` يستخدم مفتاح API، ويوثق `pageSize` و`pageToken`؛ يجب تمرير `nextPageToken` التالي كما هو بوصفه `pageToken`. [5] [6]
- **OpenRouter:** كتالوج `GET /api/v1/models` عام ولا يتطلب مصادقة، ويتيح `offset` و`limit` ويعيد `links.next` كرابط الصفحة التالية. [7] [8]
- **Groq:** `GET /openai/v1/models` يستخدم `Authorization: Bearer`، ولا توثق صفحة النماذج pagination أو cursor لهذا endpoint. [9]
- **Moonshot/Kimi:** `GET https://api.moonshot.ai/v1/models` يستخدم Bearer token؛ المرجع لا يوثق pagination. [10]

عقود الأخطاء المستخدمة للاختبار عامة وليست ضمانًا لقائمة شاملة لكل endpoint: يجري التحقق من status codes وفئات الفشل، لا من نصوص الرسائل التي قد تتغير. أخطاء OpenAI العامة تشمل 401 و403 و429، وAnthropic يوثق 401 و403 و429 وأخطاء 5xx، كما تعرض وثائق Groq فئات المصادقة والتفويض وتحديد المعدل وأخطاء الخادم. [2] [4] [9]

## تحديث الاعتماديات المحمية

ظهرت أثناء تشغيل Gradle ملفات Google Maven جديدة بلا SHA-256 مثبت في `gradle/verification-metadata.xml`. لن يُعطّل فحص التبعيات؛ ستُضاف فقط بصمات artifacts التي جرى جلبها من Google Maven بعد مراجعة diff والتحقق من استمرار الفحص. يوضح Gradle أن `--write-verification-metadata` وسيلة لتوليد بيانات التحقق وأن المراجعة اليدوية لنتائجها مطلوبة. [11]

## المراجع

[1]: https://developers.openai.com/api/reference/resources/models/methods/list/ "OpenAI List Models API"
[2]: https://developers.openai.com/api/docs/guides/error-codes "OpenAI API errors and authentication"
[3]: https://platform.claude.com/docs/en/api/beta/models/list "Anthropic List Models API"
[4]: https://platform.claude.com/docs/en/api/overview "Anthropic API overview and authentication"
[5]: https://ai.google.dev/api/models/list-models "Gemini List Models API"
[6]: https://ai.google.dev/gemini-api/docs/api-key "Gemini API key guidance"
[7]: https://openrouter.ai/docs/api_reference/models "OpenRouter models API reference"
[8]: https://openrouter.ai/docs/guides/overview/models "OpenRouter models guide and pagination"
[9]: https://console.groq.com/docs/models "Groq supported models API"
[10]: https://platform.kimi.ai/docs/api/list-models "Moonshot/Kimi List Models API"
[11]: https://docs.gradle.org/8.11.1/userguide/dependency_verification.html "Gradle dependency verification"
