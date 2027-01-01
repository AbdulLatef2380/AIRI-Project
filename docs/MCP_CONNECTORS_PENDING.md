# موصلات MCP (1 يناير 2027)
## أضيفت في الكود، وتحتاج اختباراً حياً
Jira/Confluence (Atlassian)، monday، Sentry، Cloudflare، Supabase، Neon، Intercom، Webflow، PayPal، Stripe، Wix، PostHog.
- روابط الخوادم كُتبت من المعرفة العامة ولم تُختبر: لا شبكة في بيئة العمل.
- العميل يرفض خادم تفويض على نطاق غير نطاق خادم MCP، فقد يفشل بعضها بخطأ mcp_discovery_invalid.
- قد يرفض مزوّد التسجيل الديناميكي أو مخطط airi://.
- لم يُجمَّع الكود ولم تُشغَّل الاختبارات.
## في الانتظار (خدمة أو إعداد خارجي)
- موافقة المزوّد على العميل: Canva، Vercel، ClickUp، Figma.
- مفتاح API ومحوّل خاص: ElevenLabs، Apify، Firecrawl وما شابه.
- خادم Broker (قرار Blaze): Asana، Box، GitHub App.
- لاحقاً: Shopify، HubSpot، Zapier، Trello، WhatsApp Business، Google Meet، Telegram، وإضافة خادم MCP مخصص برابط من المستخدم، وبقية كتالوج Manus.

## دفعة ثانية
- Todoist صار عبر خادمه الرسمي (لا يحتاج Blaze)، وأضيف Miro، وحُدّث رابط Atlassian إلى v2.

## مراجعة v36
- أُصلح: رمز Todoist القديم كان يبقى بعد الفصل.
- أُصلح: أداة تغيّر البيانات وتدّعي readOnlyHint كانت تعمل دون تأكيد (مع اختبار جديد).
- أُصلح: روابط مواقع الموصلات الجديدة كانت تشير إلى خادم MCP.
## شروط الإطلاق (لم يتحقق أي منها بعد)
1. نجاح البناء واختبارات الوحدة في CI.
2. لكل موصل على حساب وجهاز حقيقيين: ربط، رفض الموافقة، فصل، إعادة ربط، قراءة، وكتابة بتأكيد.
3. إخفاء كل موصل يفشل قبل الإصدار.

## Google (v37): قراءة فقط، ظاهرة في نسخة التطوير فقط
Meet، Slides، Forms، YouTube، Analytics، Search Console، Classroom.
- المطلوب: تفعيل واجهة كل خدمة في Google Cloud، وإضافة النطاقات لشاشة الموافقة، وإكمال مراجعة Google، ثم حذفها من awaitingReview.
- مؤجلة: Chat (إعداد تطبيق Chat)، Ads (developer token)، Photos (وصول محدود للمكتبة)، Keep (لحسابات المؤسسات).
