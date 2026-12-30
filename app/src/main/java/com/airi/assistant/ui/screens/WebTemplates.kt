package com.airi.assistant.ui.screens

internal enum class TemplateCategory { SHOPS, SERVICES, WORK, COMMUNITY }

/** How the main section of a page is laid out; the gallery miniature follows the same choice. */
internal enum class TemplateLayout(val hint: String) {
    MENU("قائمة بأسعار"), TILES("شبكة بطاقات"), ROWS("خدمات مرقمة"), STEPS("خطوات متتابعة")
}

/** Original offline starting points. Content is placeholder text the owner replaces. */
internal data class WebTemplate(
    val name: String,
    val tagline: String,
    val sections: List<Pair<String, List<String>>>,
    val color: String,
    val hero: Int,
    val category: TemplateCategory,
    val layout: TemplateLayout,
    /** Language of the text above: decides the page direction and its fixed words. */
    val language: String = "ar",
    /** Stays the same when the text is translated or the site is renamed. */
    val id: String = name,
) {
    private val words get() = WebTemplateTranslations.words(language, layout)
    /** What the model is told, so the result matches what the card showed. */
    val brief: String
        get() = words.brief.format(name, sections.joinToString(words.comma) { it.first }, words.hint, color)

    fun briefWith(phone: String): String = if (phone.isEmpty()) brief else brief + words.phone.format(phone)

    /** The owner's choices; blank fields keep the template's own values. */
    fun customised(siteName: String, siteColor: String, headline: String = ""): WebTemplate = copy(
        name = siteName.replace(Regex("\\s+"), " ").trim().take(SITE_NAME_LIMIT).ifBlank { name },
        color = siteColor.takeIf { it in WebTemplates.colors } ?: color,
        tagline = headline.replace(Regex("\\s+"), " ").trim().take(HEADLINE_LIMIT).ifBlank { tagline },
    )

    /** One self-contained page: no scripts, no external requests. [phone] is digits only. */
    fun html(phone: String = ""): String {
        val title = escape(name)
        val line = escape(tagline)
        val body = sections.mapIndexed { index, (heading, items) ->
            val content = if (index == 0) mainSection(items) else infoSection(items)
            "<section id=s$index><h2>$heading</h2>$content</section>"
        }.joinToString("")
        val whatsapp = "https://wa.me/$phone"
        val phoneNote = if (phone.isEmpty()) "<!-- ${words.phoneNote} -->\n" else ""
        return """<!doctype html>
<html lang="$language" dir="${if (language == "ar") "rtl" else "ltr"}"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>$title</title><meta name="description" content="$line">
<style>
:root{--c:$color;--ink:#16181d;--mute:#5f6673;--paper:#fbfaf8;--card:#fff;--edge:#e8e5df}
*{box-sizing:border-box}
body{margin:0;font-family:system-ui,sans-serif;line-height:1.7;background:var(--paper);color:var(--ink);padding-bottom:92px}
nav{display:flex;align-items:center;gap:10px;padding:14px 20px;max-width:900px;margin:auto}
.mark{width:34px;height:34px;display:grid;place-items:center;background:var(--c);color:#fff;font-weight:700;border-radius:12px;border-end-start-radius:4px}
nav b{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
header{margin:0 12px;padding:44px 22px;border-radius:28px;border-end-start-radius:8px;position:relative;overflow:hidden}
h1{margin:0 0 20px;font-size:clamp(1.9rem,8vw,3rem);line-height:1.35;position:relative}
.h0{background:var(--c);color:#fff;text-align:center}
.h1{background:linear-gradient(150deg,var(--c) 35%,#101114);color:#fff}
.h1:after{content:"";position:absolute;width:190px;height:190px;left:-50px;bottom:-70px;background:rgba(255,255,255,.12);border-radius:64px;border-end-start-radius:12px}
.h2{background:var(--card);border:1px solid var(--edge);border-top:8px solid var(--c)}
.go{display:inline-block;position:relative;padding:11px 22px;border-radius:16px;border-end-start-radius:4px;background:#fff;color:var(--c);font-weight:700;text-decoration:none}
.h2 .go{background:var(--c);color:#fff}
section{padding:32px 20px 0;max-width:900px;margin:auto}
h2{margin:0 0 14px;font-size:1.25rem}
h2:before{content:"";display:inline-block;width:12px;height:12px;margin-inline-end:10px;background:var(--c);border-radius:5px;border-end-start-radius:1px}
p{margin:0;color:var(--mute);font-size:.92rem}
ul,ol{list-style:none;margin:0;padding:0}
.card{background:var(--card);border:1px solid var(--edge);border-radius:18px;border-end-start-radius:5px}
.menu li{display:flex;align-items:baseline;gap:10px;padding:14px 0;border-bottom:1px solid var(--edge)}
.menu li span{flex:1;border-bottom:2px dotted var(--edge)}
.menu li em{font-style:normal;font-weight:700;color:var(--c)}
.tiles{display:grid;gap:12px;grid-template-columns:repeat(auto-fill,minmax(150px,1fr))}
.tiles li{overflow:hidden}
.tiles i{display:block;height:104px;background:var(--c);opacity:.14}
.tiles li:nth-child(2) i{opacity:.26}
.tiles li:nth-child(3) i{opacity:.4}
.tiles div{padding:12px 14px}
@media(max-width:500px){.tiles li:last-child:nth-child(odd){grid-column:1/-1}}
.rows li{display:flex;gap:14px;padding:16px;margin-bottom:10px}
.rows i{font-style:normal;font-weight:800;font-size:1.5rem;color:var(--c);min-width:28px}
.steps li{position:relative;padding-block:0 22px;padding-inline:26px 0;border-inline-start:2px solid var(--edge);margin-inline-start:7px}
.steps li:before{content:"";position:absolute;inset-inline-start:-8px;top:6px;width:14px;height:14px;background:var(--c);border-radius:5px}
.steps li:last-child{border-color:transparent}
.info{display:grid;gap:10px;grid-template-columns:repeat(auto-fit,minmax(140px,1fr))}
.info li{padding:16px}
footer{padding:36px 20px 0;text-align:center}
.wa{position:fixed;bottom:16px;left:16px;right:16px;max-width:420px;margin:auto;padding:15px;border-radius:18px;border-end-start-radius:5px;background:var(--c);color:#fff;font-weight:700;text-align:center;text-decoration:none;box-shadow:0 8px 24px rgba(0,0,0,.22)}
</style></head><body>
<nav><span class=mark>${escape(name.take(1))}</span><b>$title</b></nav>
<header class=h$hero><h1>$line</h1><a class=go href="#s0">${sections.first().first}</a></header>
$body
<footer><p>© $title</p></footer>
$phoneNote<a class=wa href="$whatsapp">${words.contact}</a>
</body></html>"""
    }

    private fun mainSection(items: List<String>): String = when (layout) {
        TemplateLayout.MENU -> "<ul class=menu>" + items.joinToString("") {
            "<li><b>$it</b><span></span><em>${words.price}</em></li>"
        } + "</ul>"
        TemplateLayout.TILES -> "<ul class=tiles>" + items.joinToString("") {
            "<li class=card><i></i><div><b>$it</b><p>${words.short}</p></div></li>"
        } + "</ul>"
        TemplateLayout.ROWS -> "<ol class=rows>" + items.mapIndexed { index, item ->
            "<li class=card><i>${index + 1}</i><div><b>$item</b><p>${words.service}</p></div></li>"
        }.joinToString("") + "</ol>"
        TemplateLayout.STEPS -> "<ol class=steps>" + items.joinToString("") {
            "<li><b>$it</b><p>${words.step}</p></li>"
        } + "</ol>"
    }

    private fun infoSection(items: List<String>): String = "<ul class=info>" + items.joinToString("") {
        "<li class=card><b>$it</b><p>${words.details}</p></li>"
    } + "</ul>"

    private fun escape(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}

internal const val SITE_NAME_LIMIT = 40
internal const val HEADLINE_LIMIT = 80

/** WhatsApp links need the international number as bare digits. */
internal object SitePhone {
    /** Blank stays blank; null means the number cannot work in a link. */
    fun normalize(raw: String): String? {
        if (raw.isBlank()) return ""
        if (raw.any { !it.isDigit() && it !in " +-()" }) return null
        val digits = raw.filter { it.isDigit() }.map { Character.digit(it, 10) }.joinToString("")
        val international = digits.removePrefix("00")
        // A leading zero is a local number, which wa.me cannot dial.
        return international.takeIf { it.length in 8..15 && !it.startsWith("0") }
    }
}

internal object WebTemplates {
    /** Accents the owner may pick. All dark enough for white text. */
    val colors = listOf("#0F766E", "#1D4ED8", "#0369A1", "#15803D", "#B91C1C", "#9F1239", "#7C4A21", "#111827")

    /** Every template with its text in [language]. */
    fun of(language: String): List<WebTemplate> = all.map { WebTemplateTranslations.localize(it, language) }

    fun byId(id: String, language: String): WebTemplate? =
        all.firstOrNull { it.id == id }?.let { WebTemplateTranslations.localize(it, language) }

    val all = listOf(
        WebTemplate("متجر صغير", "اطلب ما تحب ويصلك", listOf("المنتجات" to listOf("منتج أول", "منتج ثانٍ", "منتج ثالث"), "طريقة الطلب" to listOf("اختر", "راسلنا", "استلم")), "#0F766E", 1, TemplateCategory.SHOPS, TemplateLayout.TILES),
        WebTemplate("مقهى", "قهوة تُحضّر على مهل", listOf("القائمة" to listOf("قهوة عربية", "لاتيه", "حلى اليوم"), "زورونا" to listOf("العنوان", "ساعات العمل")), "#7C4A21", 0, TemplateCategory.SHOPS, TemplateLayout.MENU),
        WebTemplate("مطعم", "أطباق بيتية طازجة", listOf("الأطباق" to listOf("طبق اليوم", "المشاوي", "المقبلات"), "الحجز" to listOf("عدد الأشخاص", "الموعد")), "#B91C1C", 0, TemplateCategory.SHOPS, TemplateLayout.MENU),
        WebTemplate("عيادة", "رعاية هادئة بمواعيد واضحة", listOf("الخدمات" to listOf("الكشف", "المتابعة", "الفحوصات"), "المواعيد" to listOf("أيام العمل", "الحجز")), "#0369A1", 2, TemplateCategory.SERVICES, TemplateLayout.ROWS),
        WebTemplate("معرض أعمال", "أعمال تتحدث عني", listOf("المشاريع" to listOf("مشروع أول", "مشروع ثانٍ", "مشروع ثالث"), "نبذة" to listOf("خبرتي", "أدواتي")), "#111827", 2, TemplateCategory.WORK, TemplateLayout.TILES),
        WebTemplate("دورة تدريبية", "تعلّم خطوة بخطوة", listOf("المحاور" to listOf("الأساسيات", "التطبيق", "المشروع"), "التسجيل" to listOf("المدة", "الرسوم")), "#1D4ED8", 1, TemplateCategory.WORK, TemplateLayout.STEPS),
        WebTemplate("صفحة هبوط", "منتج واحد ورسالة واضحة", listOf("المزايا" to listOf("سريع", "بسيط", "موثوق"), "أسئلة شائعة" to listOf("كيف أبدأ", "كم السعر")), "#BE185D", 1, TemplateCategory.WORK, TemplateLayout.ROWS),
        WebTemplate("صالون", "إطلالتك بموعد يناسبك", listOf("الخدمات" to listOf("قص", "عناية", "تجهيز المناسبات"), "الحجز" to listOf("اختر الخدمة", "اختر الوقت")), "#9F1239", 0, TemplateCategory.SERVICES, TemplateLayout.MENU),
        WebTemplate("مكتب محاماة", "استشارة واضحة وسرية", listOf("مجالات العمل" to listOf("العقود", "الشركات", "الأحوال الشخصية"), "التواصل" to listOf("طلب استشارة")), "#1E3A5F", 2, TemplateCategory.SERVICES, TemplateLayout.ROWS),
        WebTemplate("فعالية", "موعد يجمعنا", listOf("الفقرات" to listOf("الافتتاح", "الجلسات", "الختام"), "الحضور" to listOf("المكان", "التسجيل")), "#C2410C", 1, TemplateCategory.COMMUNITY, TemplateLayout.STEPS),
        WebTemplate("جمعية خيرية", "أثر صغير يكبر بكم", listOf("مبادراتنا" to listOf("التعليم", "الصحة", "الإغاثة"), "شاركنا" to listOf("التطوع", "الدعم")), "#15803D", 1, TemplateCategory.COMMUNITY, TemplateLayout.TILES),
        WebTemplate("عقارات", "اعثر على مكانك", listOf("العروض" to listOf("شقة", "منزل", "مكتب"), "المعاينة" to listOf("المنطقة", "الميزانية")), "#334155", 2, TemplateCategory.SERVICES, TemplateLayout.TILES),
        WebTemplate("مخبز", "خبز طازج كل صباح", listOf("المخبوزات" to listOf("خبز", "فطائر", "معجنات"), "طلبيات" to listOf("المناسبات", "التوصيل")), "#92400E", 0, TemplateCategory.SHOPS, TemplateLayout.MENU),
        WebTemplate("متجر عطور", "عطر يشبهك", listOf("المجموعة" to listOf("شرقي", "زهري", "خشبي"), "طريقة الطلب" to listOf("اختر", "راسلنا", "استلم")), "#111827", 1, TemplateCategory.SHOPS, TemplateLayout.TILES),
        WebTemplate("أزياء", "قطع تليق بك", listOf("الجديد" to listOf("رجالي", "نسائي", "أطفال"), "المقاسات" to listOf("دليل المقاس", "الاستبدال")), "#831843", 2, TemplateCategory.SHOPS, TemplateLayout.TILES),
        WebTemplate("إلكترونيات", "أجهزة أصلية بضمان", listOf("المعروض" to listOf("هواتف", "ملحقات", "شواحن"), "الضمان" to listOf("المدة", "الشروط")), "#1D4ED8", 1, TemplateCategory.SHOPS, TemplateLayout.TILES),
        WebTemplate("حلويات", "حلاوة لكل مناسبة", listOf("الأصناف" to listOf("بسبوسة", "كنافة", "كعك"), "المناسبات" to listOf("الحجز المسبق")), "#9F1239", 0, TemplateCategory.SHOPS, TemplateLayout.MENU),
        WebTemplate("محل زهور", "باقة تقول ما تريد", listOf("الباقات" to listOf("تهنئة", "شكر", "زفاف"), "التوصيل" to listOf("المناطق", "المواعيد")), "#15803D", 2, TemplateCategory.SHOPS, TemplateLayout.TILES),
        WebTemplate("أسرة منتجة", "من مطبخنا إلى بيتكم", listOf("منتجاتنا" to listOf("بهارات", "مربى", "مخللات"), "الطلب" to listOf("الكمية", "الاستلام")), "#B45309", 0, TemplateCategory.SHOPS, TemplateLayout.MENU),
        WebTemplate("صيدلية", "دواؤك ونصيحة صادقة", listOf("خدماتنا" to listOf("صرف الوصفة", "الاستشارة", "التوصيل"), "الدوام" to listOf("العنوان", "ساعات العمل")), "#0F766E", 2, TemplateCategory.SERVICES, TemplateLayout.ROWS),
        WebTemplate("صيانة منزلية", "فني يصلك في موعده", listOf("الخدمات" to listOf("كهرباء", "سباكة", "تكييف"), "كيف نعمل" to listOf("اتصال", "معاينة")), "#0369A1", 1, TemplateCategory.SERVICES, TemplateLayout.ROWS),
        WebTemplate("ورشة سيارات", "فحص واضح قبل الإصلاح", listOf("الخدمات" to listOf("ميكانيكا", "كهرباء", "سمكرة"), "الحجز" to listOf("نوع السيارة", "الموعد")), "#334155", 0, TemplateCategory.SERVICES, TemplateLayout.ROWS),
        WebTemplate("نقل وترحيل", "ننقل أغراضك بأمان", listOf("مراحل النقل" to listOf("معاينة", "تغليف", "توصيل"), "التغطية" to listOf("المدن", "الأسعار")), "#C2410C", 1, TemplateCategory.SERVICES, TemplateLayout.STEPS),
        WebTemplate("خدمة تنظيف", "نظافة تريح البال", listOf("الباقات" to listOf("منزل", "مكتب", "سجاد"), "الحجز" to listOf("المساحة", "الموعد")), "#0E7490", 2, TemplateCategory.SERVICES, TemplateLayout.MENU),
        WebTemplate("مكتب هندسي", "من الفكرة إلى الرخصة", listOf("خدماتنا" to listOf("التصميم", "الإشراف", "التصاريح"), "المشاريع" to listOf("سكني", "تجاري")), "#1F2937", 2, TemplateCategory.SERVICES, TemplateLayout.ROWS),
        WebTemplate("خياطة وتفصيل", "مقاس مضبوط من أول مرة", listOf("التفصيل" to listOf("جلابية", "فستان", "زي مدرسي"), "المواعيد" to listOf("أخذ المقاس", "التسليم")), "#7C2D12", 0, TemplateCategory.SERVICES, TemplateLayout.MENU),
        WebTemplate("سيرة ذاتية", "خبرتي باختصار", listOf("الخبرات" to listOf("أحدث وظيفة", "السابقة", "التطوع"), "المهارات" to listOf("تقنية", "لغات")), "#1E3A5F", 2, TemplateCategory.WORK, TemplateLayout.STEPS),
        WebTemplate("معلم خصوصي", "شرح يناسب كل طالب", listOf("المواد" to listOf("رياضيات", "علوم", "لغة"), "الحصص" to listOf("المراحل", "الأوقات")), "#15803D", 1, TemplateCategory.WORK, TemplateLayout.TILES),
        WebTemplate("شركة ناشئة", "فكرة تحل مشكلة حقيقية", listOf("ما نقدمه" to listOf("المشكلة", "الحل", "النتيجة"), "الفريق" to listOf("المؤسسون", "انضم إلينا")), "#111827", 1, TemplateCategory.WORK, TemplateLayout.ROWS),
        WebTemplate("مكتب محاسبة", "أرقامك مرتبة", listOf("الخدمات" to listOf("مسك الدفاتر", "الإقرارات", "المراجعة"), "التواصل" to listOf("طلب عرض سعر")), "#065F46", 2, TemplateCategory.WORK, TemplateLayout.ROWS),
        WebTemplate("مدونة", "أكتب عما أعرفه", listOf("المقالات" to listOf("أحدث مقال", "الأكثر قراءة", "سلسلة"), "عني" to listOf("من أنا")), "#9A3412", 2, TemplateCategory.WORK, TemplateLayout.TILES),
        WebTemplate("دعوة زفاف", "بحضوركم تكتمل فرحتنا", listOf("الفقرات" to listOf("الاستقبال", "العقد", "الوليمة"), "المكان" to listOf("العنوان", "الموعد")), "#9F1239", 0, TemplateCategory.COMMUNITY, TemplateLayout.STEPS),
        WebTemplate("روضة أطفال", "نتعلم ونلعب", listOf("المراحل" to listOf("التمهيدي", "الفنون", "الأنشطة"), "التسجيل" to listOf("الأعمار", "الرسوم")), "#B45309", 1, TemplateCategory.COMMUNITY, TemplateLayout.TILES),
        WebTemplate("نادي رياضي", "لياقتك تبدأ بخطوة", listOf("التمارين" to listOf("لياقة", "سباحة", "كرة قدم"), "الاشتراك" to listOf("شهري", "سنوي")), "#B91C1C", 1, TemplateCategory.COMMUNITY, TemplateLayout.TILES),
        WebTemplate("مركز تحفيظ", "حلقات منظمة لكل الأعمار", listOf("الحلقات" to listOf("صباحية", "مسائية", "عن بعد"), "التسجيل" to listOf("المستوى", "المواعيد")), "#14532D", 0, TemplateCategory.COMMUNITY, TemplateLayout.MENU),
        WebTemplate("لجنة الحي", "خدمة الجيران أولاً", listOf("المبادرات" to listOf("النظافة", "المياه", "الأمن"), "شاركنا" to listOf("الاجتماعات", "المساهمة")), "#155E75", 2, TemplateCategory.COMMUNITY, TemplateLayout.ROWS),
    )
}
