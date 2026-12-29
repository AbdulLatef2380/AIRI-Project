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
) {
    /** What the model is told, so the result matches what the card showed. */
    val brief: String
        get() = "$name، بأقسام: " + sections.joinToString("، ") { it.first } +
            "، وقسمه الأول ${layout.hint}، ولونه الأساسي $color"

    fun briefWith(phone: String): String = if (phone.isEmpty()) brief else "$brief، ورقم واتساب +$phone"

    /** The owner's choices; blank fields keep the template's own values. */
    fun customised(siteName: String, siteColor: String): WebTemplate = copy(
        name = siteName.replace(Regex("\\s+"), " ").trim().take(SITE_NAME_LIMIT).ifBlank { name },
        color = siteColor.takeIf { it in WebTemplates.colors } ?: color,
    )

    /** One self-contained RTL page: no scripts, no external requests. [phone] is digits only. */
    fun html(phone: String = ""): String {
        val title = escape(name)
        val line = escape(tagline)
        val body = sections.mapIndexed { index, (heading, items) ->
            val content = if (index == 0) mainSection(items) else infoSection(items)
            "<section id=s$index><h2>$heading</h2>$content</section>"
        }.joinToString("")
        val whatsapp = "https://wa.me/$phone"
        val phoneNote = if (phone.isEmpty()) "<!-- ضع رقمك بعد wa.me/ بالصيغة الدولية -->\n" else ""
        return """<!doctype html>
<html lang="ar" dir="rtl"><head><meta charset="utf-8">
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
.steps li{position:relative;padding:0 26px 22px 0;border-right:2px solid var(--edge);margin-right:7px}
.steps li:before{content:"";position:absolute;right:-8px;top:6px;width:14px;height:14px;background:var(--c);border-radius:5px}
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
$phoneNote<a class=wa href="$whatsapp">تواصل عبر واتساب</a>
</body></html>"""
    }

    private fun mainSection(items: List<String>): String = when (layout) {
        TemplateLayout.MENU -> "<ul class=menu>" + items.joinToString("") {
            "<li><b>$it</b><span></span><em>السعر</em></li>"
        } + "</ul>"
        TemplateLayout.TILES -> "<ul class=tiles>" + items.joinToString("") {
            "<li class=card><i></i><div><b>$it</b><p>وصف قصير</p></div></li>"
        } + "</ul>"
        TemplateLayout.ROWS -> "<ol class=rows>" + items.mapIndexed { index, item ->
            "<li class=card><i>${index + 1}</i><div><b>$item</b><p>اشرح الخدمة في سطر واحد</p></div></li>"
        }.joinToString("") + "</ol>"
        TemplateLayout.STEPS -> "<ol class=steps>" + items.joinToString("") {
            "<li><b>$it</b><p>ماذا يحدث في هذه الخطوة</p></li>"
        } + "</ol>"
    }

    private fun infoSection(items: List<String>): String = "<ul class=info>" + items.joinToString("") {
        "<li class=card><b>$it</b><p>اكتب التفاصيل هنا</p></li>"
    } + "</ul>"

    private fun escape(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}

internal const val SITE_NAME_LIMIT = 40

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
    )
}
