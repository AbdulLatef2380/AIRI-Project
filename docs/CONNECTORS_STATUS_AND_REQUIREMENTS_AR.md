# الموصلات: الجاهز والمتبقي

> الكود لم يُترجم ولم يُختبر مع أي مزود بعد. "جاهز" تعني أن المسار موجود في الكود.

## أ. تعمل دون أي تسجيل منك
أدوات الجهاز (بأذونات Android)، والصوت. Telegram يحتاج توكن بوت لأنه لا يملك تسجيل دخول للمستخدم.
لا يُطلب من المستخدم لصق توكن في بقية الموصلات بنسخة الإصدار.

## ب. تسجيل مجاني منك مرة واحدة (بلا خادم)
| الموصل | المطلوب |
|---|---|
| Google (الخدمات) | مشروع Google، شاشة الموافقة، SHA-1 لمفتاح release. Gmail وDrive ينتظران مراجعة Google |
| Dropbox | `DROPBOX_CLIENT_ID` |
| Zoom | `ZOOM_CLIENT_ID` (لم أتحقق من قبوله عميلاً بلا secret) |
| Microsoft (الخدمات) | `MICROSOFT_CLIENT_ID` و`MICROSOFT_OAUTH_ENABLED=true`. إنشاء دليل Entra قد يطلب بطاقة |
| Slack وGitLab وLinear وAirtable وDiscord | `CLIENT_ID` لكل منها، ثم يسجل المستخدم دخوله بضغطة |

التفاصيل في `CONNECTOR_SETUP_GUIDE_AR.md`.

## ج. مؤجل: يحتاج خادماً (الوسيط)
| الموصل | المطلوب بعد توفر الخادم |
|---|---|
| GitHub | GitHub App: معرّف التطبيق، Client ID، المفتاح الخاص، سر الـwebhook |
| Box | `BOX_CLIENT_ID` + secret على الخادم |
| Asana وTodoist (تسجيل دخول OAuth) | Client ID + secret |
| Figma (OAuth) | يحتاج أيضاً كوداً |
| Zapier | وسيط، وهو معطّل في هذا الإصدار |

**خياران للخادم**
1. Firebase Blaze: يعمل الكود الحالي كما هو، ويحتاج وسيلة دفع. ثم `BROKER_BASE_URL` وأسرار `BROKER_<PROVIDER>_CLIENT_SECRET`.
2. Cloudflare Workers المجاني: يحتاج نقل الكود. شغّل أولاً تجربة `Deploy Broker Probe`.

لا تضع أي secret داخل التطبيق أو في المحادثة.

## د. لا يوجد كود بعد
Jira وTrello وClickUp وMonday وCanva وGoogle Meet وBitbucket وWhatsApp Business.
IFTTT وn8n وZapier معطّلة في إعدادات هذا الإصدار.
