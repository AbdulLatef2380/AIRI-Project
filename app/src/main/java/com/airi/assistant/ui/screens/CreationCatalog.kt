package com.airi.assistant.ui.screens

/** The cover is drawn on the device from this choice and the palette: no bundled images. */
internal enum class CoverStyle { EDITORIAL, SPLIT, CHART, POSTER, TILES, PHONE, BOARD, SCENE, FRAME, WAVE }

/** Paper, ink and accent as ARGB. No violet or indigo anywhere. */
internal enum class CoverPalette(val paper: Long, val ink: Long, val accent: Long) {
    SAND(0xFFF3EBDD, 0xFF2B2118, 0xFFB5652A),
    NILE(0xFF0E2A35, 0xFFEAF4F4, 0xFFE0A84A),
    PALM(0xFF12301F, 0xFFEEF5EC, 0xFFE0B354),
    SLATE(0xFF1E252B, 0xFFEEF1F3, 0xFF5BB8C9),
    PAPER(0xFFF7F5F0, 0xFF16181D, 0xFFC2410C),
    BRICK(0xFF7C2D12, 0xFFFFF4EC, 0xFFF2C14E),
    SEA(0xFFE6F0EE, 0xFF10303A, 0xFF0F766E),
    ROSE(0xFFFBEFF0, 0xFF3A1620, 0xFF9F1239),
    NIGHT(0xFF121212, 0xFFF4F4F5, 0xFF30D158),
    SKY(0xFFEAF3F8, 0xFF0F2A40, 0xFF0369A1),
}

/**
 * A ready request. [mode] is a CreationMode name. [prompt] goes into the input box for the owner to
 * edit; [parts] are the slide stations, or what the result is asked to contain.
 */
internal data class CreationTemplate(
    val id: String,
    val mode: String,
    val category: String,
    val title: String,
    val summary: String,
    val prompt: String,
    val parts: List<String>,
    val palette: CoverPalette,
    val cover: CoverStyle,
    /** Slides only: a PptxGenerator.Pack id, or blank for the plain deck. */
    val pack: String = "",
)

/** The catalog: a new template is one line here. */
internal object CreationCatalog {

    /** The PptxGenerator.Pack that gives the deck the colours shown on its card. */
    private fun packFor(palette: CoverPalette): String = when (palette) {
        CoverPalette.SKY -> "cloud"
        CoverPalette.SLATE -> "night"
        else -> palette.name.lowercase()
    }

    private fun slides(
        id: String, category: String, title: String, summary: String, about: String,
        parts: String, palette: CoverPalette, cover: CoverStyle,
    ) = CreationTemplate(
        "slides_$id", "SLIDES", category, title, summary, "أنشئ عرضاً تقديمياً $about",
        parts.split('|'), palette, cover, packFor(palette),
    )

    private fun idea(
        mode: String, id: String, category: String, title: String, summary: String, prompt: String,
        parts: String, palette: CoverPalette, cover: CoverStyle,
    ) = CreationTemplate(
        "${mode.lowercase()}_$id", mode, category, title, summary, prompt, parts.split('|'), palette, cover,
    )

    private val slideDecks = listOf(
        slides("annual", "أعمال", "مراجعة سنوية", "النتائج مقابل الخطة وقرارات العام المقبل", "لمراجعة أداء [اسم الجهة] خلال العام: النتائج مقارنة بالخطة، وما تغيّر، وخطة العام المقبل", "الغلاف|الملخص|الأرقام|ما نجح|ما تعثّر|خطة العام|القرارات", CoverPalette.PAPER, CoverStyle.EDITORIAL),
        slides("weekly", "أعمال", "حصيلة الأسبوع", "ما أُنجز وما يعيقنا وما يلي", "لحصيلة أسبوع فريق [اسم الفريق]: المنجز والعقبات والمطلوب الأسبوع القادم", "الغلاف|المنجز|الأرقام|العقبات|القادم", CoverPalette.SLATE, CoverStyle.CHART),
        slides("pitch", "أعمال", "طرح للمستثمرين", "المشكلة والحل والسوق والمبلغ المطلوب", "لطرح مشروع [اسم المشروع] على المستثمرين", "الغلاف|المشكلة|الحل|السوق|نموذج الربح|الفريق|المطلوب", CoverPalette.NILE, CoverStyle.SPLIT),
        slides("plan", "أعمال", "خطة مشروع", "الأهداف والمراحل والمخاطر والميزانية", "لخطة مشروع [اسم المشروع]", "الغلاف|الأهداف|النطاق|المراحل|المخاطر|الميزانية|الخطوة التالية", CoverPalette.SEA, CoverStyle.TILES),
        slides("proposal", "أعمال", "عرض خدمة لعميل", "فهم الحاجة والحل والأسعار", "لتقديم خدمة [اسم الخدمة] لعميل محتمل", "الغلاف|حاجتكم|حلّنا|طريقة العمل|أعمال سابقة|الأسعار", CoverPalette.SAND, CoverStyle.EDITORIAL),
        slides("finance", "أعمال", "الوضع المالي", "الإيرادات والمصروفات والتوقعات", "للوضع المالي الربعي في [اسم الجهة]", "الغلاف|الملخص|الإيرادات|المصروفات|المقارنة|التوقعات", CoverPalette.PALM, CoverStyle.CHART),
        slides("onboard", "أعمال", "تعريف موظف جديد", "من نحن وكيف نعمل وأول أسبوع", "لتعريف الموظفين الجدد بـ[اسم الجهة]", "الغلاف|من نحن|القيم|الفريق|الأدوات|أسبوعك الأول", CoverPalette.SKY, CoverStyle.TILES),
        slides("lesson", "تعليم", "درس تفاعلي", "هدف ومفهوم ومثال وتمرين", "لدرس عن [موضوع الدرس] لطلاب [المرحلة]", "الغلاف|الهدف|المفهوم|مثال|تمرين|الخلاصة", CoverPalette.PALM, CoverStyle.POSTER),
        slides("science", "تعليم", "تجربة علمية", "السؤال والفرضية والخطوات والنتيجة", "لتجربة علمية عن [الظاهرة]", "الغلاف|السؤال|الفرضية|الأدوات|الخطوات|النتيجة", CoverPalette.SKY, CoverStyle.SCENE),
        slides("history", "تعليم", "رحلة في التاريخ", "الخلفية والأحداث والأثر", "عن حدث تاريخي هو [اسم الحدث]", "الغلاف|الخلفية|الشخصيات|التسلسل|الأثر|للنقاش", CoverPalette.SAND, CoverStyle.SCENE),
        slides("thesis", "تعليم", "مناقشة بحث", "المشكلة والمنهج والنتائج والتوصيات", "لمناقشة بحث بعنوان [عنوان البحث]", "الغلاف|المشكلة|الأهداف|المنهج|النتائج|التوصيات|المراجع", CoverPalette.PAPER, CoverStyle.EDITORIAL),
        slides("book", "تعليم", "ملخص كتاب", "الفكرة الكبرى وأهم الدروس", "يلخّص كتاب [اسم الكتاب]", "الغلاف|عن الكاتب|الفكرة|الدروس|اقتباس|ماذا أطبّق", CoverPalette.ROSE, CoverStyle.POSTER),
        slides("workshop", "تعليم", "ورشة تدريبية", "محاور وأنشطة وتطبيق", "لورشة تدريبية عن [المهارة]", "الغلاف|التعارف|المحاور|النشاط|التطبيق|التقييم", CoverPalette.SEA, CoverStyle.SPLIT),
        slides("campaign", "تسويق", "حملة إعلانية", "الجمهور والرسالة والقنوات والميزانية", "لخطة حملة [الموسم] لعلامة [اسم العلامة]", "الغلاف|الرؤية|الجمهور|الرسالة|القنوات|الجدول|الميزانية", CoverPalette.BRICK, CoverStyle.POSTER),
        slides("launch", "تسويق", "إطلاق منتج", "ما الجديد ولمن وبكم ومتى", "لإطلاق منتج [اسم المنتج]", "الغلاف|لماذا الآن|المنتج|المزايا|السعر|موعد الإطلاق", CoverPalette.NIGHT, CoverStyle.SPLIT),
        slides("social", "تسويق", "تقويم المحتوى", "أعمدة المحتوى وجدول النشر", "لخطة محتوى شهرية على وسائل التواصل لنشاط [اسم النشاط]", "الغلاف|الهدف|الأعمدة|الجدول|أمثلة|المؤشرات", CoverPalette.ROSE, CoverStyle.TILES),
        slides("market", "تسويق", "دراسة سوق", "الحجم والمنافسون والفرصة", "لدراسة سوق [المجال] في [المدينة]", "الغلاف|السوق|العملاء|المنافسون|الفرصة|التوصية", CoverPalette.SLATE, CoverStyle.CHART),
        slides("brand", "تسويق", "هوية العلامة", "القصة والصوت والألوان", "لتعريف هوية علامة [اسم العلامة]", "الغلاف|القصة|الشخصية|صوت العلامة|الألوان|أمثلة", CoverPalette.SAND, CoverStyle.SPLIT),
        slides("charity", "مجتمع", "مبادرة خيرية", "الحاجة والخطة وكيف تساهم", "للتعريف بمبادرة [اسم المبادرة]", "الغلاف|الحاجة|المستفيدون|الخطة|التكلفة|كيف تساهم", CoverPalette.PALM, CoverStyle.SCENE),
        slides("impact", "مجتمع", "أثر العام", "ما تحقق ومن استفاد", "لأثر [اسم الجهة] خلال العام", "الغلاف|بالأرقام|قصص|الشركاء|التحديات|القادم", CoverPalette.SEA, CoverStyle.CHART),
        slides("event", "مجتمع", "دليل فعالية", "الفقرات والمتحدثون والمكان", "لتقديم فعالية [اسم الفعالية]", "الغلاف|عن الفعالية|الفقرات|المتحدثون|المكان|التسجيل", CoverPalette.BRICK, CoverStyle.TILES),
        slides("committee", "مجتمع", "اجتماع لجنة الحي", "البنود والقرارات والمهام", "لاجتماع لجنة [اسم الحي]", "الغلاف|المحضر السابق|البنود|المقترحات|القرارات|المهام", CoverPalette.PAPER, CoverStyle.TILES),
        slides("safety", "مجتمع", "توعية وسلامة", "المخاطر وما نفعل ومن نتصل", "للتوعية حول [موضوع السلامة]", "الغلاف|لماذا يهم|المخاطر|افعل|لا تفعل|للتواصل", CoverPalette.NILE, CoverStyle.POSTER),
        slides("story", "مجتمع", "قصة نجاح", "البداية والتحول والدرس", "يروي قصة نجاح [اسم الشخص أو المشروع]", "الغلاف|البداية|التحدي|التحول|النتيجة|الدرس", CoverPalette.ROSE, CoverStyle.SCENE),
    )

    private fun app(
        id: String, category: String, title: String, summary: String, about: String,
        parts: String, palette: CoverPalette,
    ) = idea("APP", id, category, title, summary, "أنشئ تطبيق Android $about", parts, palette, CoverStyle.PHONE)

    private val apps = listOf(
        app("habits", "إنتاجية", "متتبع العادات", "علامة يومية وسلسلة التزام", "لمتابعة العادات اليومية", "قائمة العادات|علامة يومية|عدد الأيام المتتالية", CoverPalette.SEA),
        app("focus", "إنتاجية", "مؤقت التركيز", "جلسات عمل وراحة", "لمؤقت تركيز بجلسات عمل وراحة", "مؤقت|مدة قابلة للتغيير|عدّاد الجلسات", CoverPalette.NIGHT),
        app("meeting", "إنتاجية", "مفكرة الاجتماعات", "محضر ومهام لكل اجتماع", "لتدوين محاضر الاجتماعات", "قائمة الاجتماعات|البنود|المهام المطلوبة", CoverPalette.SLATE),
        app("shopping", "إنتاجية", "قائمة المشتريات", "أصناف وكميات ومجموع", "لقائمة المشتريات", "الأصناف|الكمية|شطب ما اشتُري", CoverPalette.PAPER),
        app("debts", "أعمال صغيرة", "دفتر الديون", "لك وعليك لكل زبون", "لدفتر ديون المحل", "الزبائن|المبالغ|السداد الجزئي", CoverPalette.SAND),
        app("stock", "أعمال صغيرة", "مخزون المحل", "الكميات وتنبيه النفاد", "لجرد مخزون محل صغير", "الأصناف|الكمية|تنبيه عند النقص", CoverPalette.NILE),
        app("invoice", "أعمال صغيرة", "فاتورة سريعة", "أصناف ومجموع ومشاركة نصية", "لإصدار فاتورة سريعة للزبون", "بنود الفاتورة|المجموع|مشاركة كنص", CoverPalette.SKY),
        app("bookings", "أعمال صغيرة", "حجز المواعيد", "مواعيد اليوم وحالتها", "لحجز مواعيد الزبائن", "الاسم|الوقت|حالة الموعد", CoverPalette.ROSE),
        app("orders", "أعمال صغيرة", "طلبات المطعم", "طلبات مفتوحة ومكتملة", "لتسجيل طلبات مطعم صغير", "الطلب|الطاولة|الحالة", CoverPalette.BRICK),
        app("flashcards", "تعليم", "بطاقات الحفظ", "سؤال وجواب ومراجعة", "لبطاقات الحفظ والمراجعة", "إضافة بطاقة|قلب البطاقة|ما أحتاج مراجعته", CoverPalette.PALM),
        app("grades", "تعليم", "سجل الدرجات", "طلاب ودرجات ومتوسط", "لسجل درجات الطلاب", "الطلاب|الدرجات|المتوسط", CoverPalette.PAPER),
        app("quran", "تعليم", "ورد الحفظ", "ما حُفظ وما يُراجع", "لمتابعة ورد الحفظ والمراجعة", "السور|حالة الحفظ|موعد المراجعة", CoverPalette.PALM),
        app("words", "تعليم", "دفتر المفردات", "كلمة ومعنى واختبار قصير", "لدفتر مفردات لغة جديدة", "الكلمة|المعنى|اختبار قصير", CoverPalette.SKY),
        app("water", "حياة يومية", "شرب الماء", "عدّاد أكواب يومي", "لعدّ أكواب الماء يومياً", "زر إضافة كوب|عداد اليوم|سجل الأسبوع", CoverPalette.SEA),
        app("bills", "حياة يومية", "مواعيد الفواتير", "ما يستحق قريباً", "لتذكّر مواعيد الفواتير", "الفاتورة|المبلغ|تاريخ الاستحقاق", CoverPalette.NILE),
        app("trip", "حياة يومية", "حقيبة السفر", "قائمة تجهيز لا تنسى شيئاً", "لقائمة تجهيز السفر", "الأقسام|علامة التجهيز|قوائم محفوظة", CoverPalette.SAND),
    )

    private fun game(
        id: String, category: String, title: String, summary: String, about: String,
        parts: String, palette: CoverPalette,
    ) = idea("GAME", id, category, title, summary, "أنشئ لعبة $about", parts, palette, CoverStyle.BOARD)

    private val games = listOf(
        game("2048", "ألغاز", "دمج الأرقام", "اسحب لتضاعف", "دمج الأرقام بالسحب حتى 2048", "سحب باللمس|نقاط|أفضل نتيجة", CoverPalette.SAND),
        game("memory", "ألغاز", "لعبة الذاكرة", "اقلب وطابق", "ذاكرة بمطابقة البطاقات", "مستويات|عداد المحاولات|إعادة اللعب", CoverPalette.SEA),
        game("sudoku", "ألغاز", "سودوكو", "منطق وهدوء", "سودوكو بثلاثة مستويات", "لوحة 9×9|تنبيه الخطأ|مؤقت", CoverPalette.PAPER),
        game("slide", "ألغاز", "البلاط المنزلق", "رتّب القطع", "ترتيب البلاط المنزلق", "لوحة 4×4|عدد الحركات|خلط جديد", CoverPalette.SLATE),
        game("snake", "حركة", "الثعبان", "كُل وتمدّد", "الثعبان بأزرار وسحب", "سرعة متدرجة|نقاط|إيقاف مؤقت", CoverPalette.NIGHT),
        game("bricks", "حركة", "كسر الطوب", "كرة ومضرب", "كسر الطوب بالكرة", "تحريك باللمس|مراحل|أرواح", CoverPalette.BRICK),
        game("catch", "حركة", "التقط التمر", "سلة تحت النخلة", "التقاط التمر المتساقط في سلة", "تحريك السلة|سرعة متزايدة|نقاط", CoverPalette.PALM),
        game("reflex", "حركة", "سرعة البديهة", "اضغط عند الإشارة", "لقياس سرعة رد الفعل", "إشارة مفاجئة|الزمن بالمللي ثانية|أفضل زمن", CoverPalette.NILE),
        game("math", "تعليمية", "سباق الحساب", "أسئلة قبل انتهاء الوقت", "سباق حساب للأطفال", "جمع وطرح وضرب|مؤقت|تشجيع", CoverPalette.SKY),
        game("quiz", "تعليمية", "أسئلة عامة", "أربعة خيارات ونتيجة", "أسئلة وأجوبة عامة", "أسئلة متنوعة|أربعة خيارات|مراجعة الأخطاء", CoverPalette.ROSE),
        game("capitals", "تعليمية", "عواصم العالم", "اختر العاصمة الصحيحة", "لمعرفة عواصم الدول", "قارات|نقاط متتالية|شرح قصير", CoverPalette.SEA),
        game("wordsearch", "كلمات", "البحث عن الكلمات", "ابحث في شبكة الحروف", "البحث عن كلمات عربية في شبكة حروف", "فئات|تحديد بالسحب|مؤقت", CoverPalette.SAND),
        game("hangman", "كلمات", "خمّن الكلمة", "حرفاً بعد حرف", "تخمين الكلمة العربية حرفاً حرفاً", "لوحة حروف|تلميح|عدد المحاولات", CoverPalette.PAPER),
        game("anagram", "كلمات", "رتّب الحروف", "كوّن الكلمة", "ترتيب الحروف لتكوين كلمة", "مستويات|تلميح|نقاط", CoverPalette.SLATE),
    )

    private fun picture(
        id: String, category: String, title: String, summary: String, about: String,
        parts: String, palette: CoverPalette,
    ) = idea("IMAGE", id, category, title, summary, "أنشئ صورة $about", parts, palette, CoverStyle.SCENE)

    private val images = listOf(
        picture("product", "تسويق", "تصوير منتج", "خلفية نظيفة وإضاءة ناعمة", "لمنتج [اسم المنتج] على خلفية نظيفة بإضاءة ناعمة", "زاوية أمامية|ظل خفيف|مساحة للنص", CoverPalette.PAPER),
        picture("sale", "تسويق", "إعلان تخفيضات", "ملصق جريء للعرض", "لملصق تخفيضات لمتجر [اسم المتجر]", "عنوان كبير|ألوان جريئة|مساحة للأسعار", CoverPalette.BRICK),
        picture("food", "تسويق", "طبق شهي", "لقطة قريبة للقائمة", "لطبق [اسم الطبق] بلقطة قريبة شهية", "إضاءة دافئة|خلفية خشبية|عمق ضحل", CoverPalette.SAND),
        picture("cover", "تسويق", "غلاف صفحة", "لصفحة التواصل", "غلاف أفقي لصفحة [اسم النشاط]", "أبعاد أفقية|هوية متسقة|مساحة للشعار", CoverPalette.SKY),
        picture("logo", "هوية", "شعار بسيط", "رمز نظيف قابل للتصغير", "لشعار بسيط لنشاط [اسم النشاط]", "شكل مسطح|لونان|خلفية بيضاء", CoverPalette.SEA),
        picture("mascot", "هوية", "شخصية العلامة", "شخصية ودودة أصلية", "لشخصية كرتونية أصلية تمثل [اسم النشاط]", "تعبير ودود|ألوان العلامة|خلفية شفافة المظهر", CoverPalette.ROSE),
        picture("icons", "هوية", "أيقونات خطية", "مجموعة متناسقة", "لمجموعة أيقونات خطية عن [المجال]", "سماكة موحدة|ستة رموز|خلفية فاتحة", CoverPalette.SLATE),
        picture("card", "هوية", "بطاقة عمل", "وجه أنيق للبطاقة", "لتصور بطاقة عمل باسم [الاسم]", "تنسيق أفقي|نص قليل|لون واحد مميز", CoverPalette.PAPER),
        picture("eid", "مناسبات", "بطاقة تهنئة", "عيد أو مناسبة سعيدة", "لبطاقة تهنئة بمناسبة [المناسبة]", "زخرفة هادئة|مساحة للاسم|ألوان دافئة", CoverPalette.PALM),
        picture("wedding", "مناسبات", "دعوة زفاف", "إطار راقٍ للدعوة", "لدعوة زفاف بإطار راقٍ", "زخرفة رقيقة|مساحة للتفاصيل|تنسيق طولي", CoverPalette.ROSE),
        picture("graduation", "مناسبات", "تخرّج", "احتفاء بالإنجاز", "لتهنئة تخرّج [الاسم]", "قبعة التخرج|أجواء احتفالية|مساحة للاسم", CoverPalette.NILE),
        picture("nile", "فن", "مشهد النيل", "غروب وقوارب", "لغروب فوق النيل مع قوارب ونخيل", "ألوان دافئة|انعكاس على الماء|أفق واسع", CoverPalette.NILE),
        picture("desert", "فن", "صحراء وقافلة", "كثبان وضوء ذهبي", "لقافلة تعبر كثبان الصحراء وقت الغروب", "ظلال طويلة|ضوء ذهبي|منظر واسع", CoverPalette.SAND),
        picture("watercolor", "فن", "لوحة مائية", "ألوان شفافة ناعمة", "بأسلوب الألوان المائية لـ[المشهد]", "حواف ناعمة|خلفية ورقية|ألوان هادئة", CoverPalette.SEA),
        picture("isometric", "فن", "غرفة ثلاثية الأبعاد", "منظور متساوي القياس", "ثلاثية الأبعاد بمنظور متساوي القياس لـ[المكان]", "تفاصيل صغيرة|إضاءة ناعمة|خلفية بلون واحد", CoverPalette.SKY),
        picture("kids", "فن", "رسم للأطفال", "صفحة قصة ملونة", "لصفحة قصة أطفال عن [الموضوع]", "ألوان زاهية|شخصيات لطيفة|خلفية بسيطة", CoverPalette.BRICK),
    )

    private fun clip(
        id: String, category: String, title: String, summary: String, about: String,
        parts: String, palette: CoverPalette,
    ) = idea("VIDEO", id, category, title, summary, "أنشئ فيديو $about", parts, palette, CoverStyle.FRAME)

    private val videos = listOf(
        clip("product", "إعلانات", "إعلان منتج", "دوران هادئ حول المنتج", "قصير يعرض منتج [اسم المنتج] بدوران هادئ", "لقطة قريبة|حركة دائرية|خلفية نظيفة", CoverPalette.NIGHT),
        clip("food", "إعلانات", "إعلان مطعم", "بخار وتفاصيل شهية", "قصير لطبق [اسم الطبق] وهو يُقدَّم ساخناً", "لقطة علوية|بخار|ألوان دافئة", CoverPalette.BRICK),
        clip("shop", "إعلانات", "افتتاح محل", "واجهة وأجواء ترحيب", "لافتتاح محل [اسم المحل]", "دخول من الباب|رفوف|زحمة خفيفة", CoverPalette.SAND),
        clip("reveal", "إعلانات", "كشف تشويقي", "ضوء يظهر المنتج تدريجياً", "تشويقي يكشف [اسم المنتج] من الظلام", "إضاءة متدرجة|إيقاع بطيء|لقطة ختامية", CoverPalette.SLATE),
        clip("sea", "طبيعة", "أمواج البحر", "حلقة هادئة", "لأمواج البحر وقت الفجر", "حركة بطيئة|أفق ثابت|ألوان باردة", CoverPalette.SEA),
        clip("nile", "طبيعة", "على ضفة النيل", "نخيل وماء وقارب", "لقارب يعبر النيل بين أشجار النخيل", "لقطة واسعة|انعكاس|ضوء الغروب", CoverPalette.NILE),
        clip("rain", "طبيعة", "أول المطر", "قطرات على الأرض", "لأول قطرات المطر على أرض جافة", "لقطة قريبة|حركة بطيئة|صوت الأجواء", CoverPalette.SKY),
        clip("farm", "طبيعة", "حصاد المزرعة", "عمل وضوء صباح", "لحصاد في مزرعة صباحاً", "أيدٍ تعمل|محصول|ضوء ناعم", CoverPalette.PALM),
        clip("city", "سرد", "مدينة ليلاً", "أضواء وحركة", "لمدينة ليلاً وأضواء الشوارع", "لقطة جوية|خطوط الضوء|إيقاع هادئ", CoverPalette.NIGHT),
        clip("study", "سرد", "ركن المذاكرة", "حلقة مريحة للتركيز", "لركن مذاكرة هادئ بضوء مصباح", "حلقة متصلة|تفاصيل دافئة|كاميرا ثابتة", CoverPalette.SAND),
        clip("journey", "سرد", "رحلة طريق", "مشاهد من نافذة", "لرحلة طريق كما تُرى من نافذة السيارة", "مناظر متتابعة|حركة جانبية|غروب", CoverPalette.PAPER),
        clip("invite", "سرد", "دعوة متحركة", "زخرفة تتفتح", "لدعوة متحركة بمناسبة [المناسبة]", "زخرفة تتفتح|مساحة للاسم|ختام ثابت", CoverPalette.ROSE),
    )

    private fun tune(
        id: String, category: String, title: String, summary: String, about: String,
        parts: String, palette: CoverPalette,
    ) = idea("MUSIC", id, category, title, summary, "أنشئ مقطع موسيقى $about", parts, palette, CoverStyle.WAVE)

    private val music = listOf(
        tune("study", "تركيز", "للمذاكرة", "هادئة دون غناء", "هادئة للمذاكرة دون غناء", "إيقاع بطيء|بيانو خفيف|تكرار مريح", CoverPalette.SEA),
        tune("work", "تركيز", "تركيز عميق", "طبقات ناعمة", "للتركيز أثناء العمل", "طبقات ممتدة|دون مفاجآت|إيقاع ثابت", CoverPalette.SLATE),
        tune("sleep", "تركيز", "استرخاء", "أصوات طبيعة ولحن", "للاسترخاء مع أصوات الطبيعة", "خرير ماء|وتريات ناعمة|خفوت تدريجي", CoverPalette.NILE),
        tune("morning", "تركيز", "صباح هادئ", "بداية يوم لطيفة", "لصباح هادئ ومتفائل", "عود|إيقاع خفيف|مزاج دافئ", CoverPalette.SAND),
        tune("ad", "إعلانات", "لحن إعلان", "قصير ويعلق بالذهن", "قصيرة لإعلان [اسم المنتج]", "خمس عشرة ثانية|لحن واضح|ختام مميز", CoverPalette.BRICK),
        tune("intro", "إعلانات", "مقدمة بودكاست", "افتتاحية قصيرة", "لمقدمة بودكاست [اسم البودكاست]", "بداية قوية|عشر ثوان|تلاشٍ للكلام", CoverPalette.NIGHT),
        tune("corporate", "إعلانات", "لحن مؤسسي", "يرافق التعريف بجهتك", "ترافق التعريف بشركة [اسم الشركة]", "إيقاع متوسط|نبرة واثقة|دون غناء", CoverPalette.SKY),
        tune("documentary", "إعلانات", "وثائقي", "عمق وحكاية", "لفيلم وثائقي عن [الموضوع]", "بناء تدريجي|وتريات|إحساس بالحكاية", CoverPalette.PAPER),
        tune("celebrate", "احتفال", "فرح ونجاح", "إيقاع مبهج", "مبهجة للاحتفال بالنجاح", "طبول|تصفيق|ذروة واضحة", CoverPalette.ROSE),
        tune("wedding", "احتفال", "زفة هادئة", "لحن للمناسبات", "هادئة لدخول العروسين", "وتريات|دفوف خفيفة|تصاعد رقيق", CoverPalette.ROSE),
        tune("eid", "احتفال", "بهجة العيد", "أجواء العيد", "بأجواء العيد المبهجة", "دفوف|لحن شرقي|روح عائلية", CoverPalette.PALM),
        tune("sport", "احتفال", "حماس رياضي", "طاقة للتمرين", "حماسية للتمرين الرياضي", "إيقاع سريع|باس قوي|تكرار محفز", CoverPalette.NIGHT),
    )

    val all: List<CreationTemplate> = slideDecks + apps + games + images + videos + music

    fun of(mode: String, language: String = "ar"): List<CreationTemplate> =
        all.filter { it.mode == mode }.map { CreationCatalogTranslations.localize(it, language) }

    fun byId(id: String, language: String = "ar"): CreationTemplate? =
        all.firstOrNull { it.id == id }?.let { CreationCatalogTranslations.localize(it, language) }

    /** Matches the title, summary or category; Arabic alef and taa variants are treated alike. */
    fun matches(query: String, vararg fields: String): Boolean {
        val wanted = fold(query)
        return wanted.isEmpty() || fields.any { wanted in fold(it) }
    }

    private fun fold(text: String): String = text.trim().lowercase()
        .replace(Regex("[أإآ]"), "ا").replace('ة', 'ه').replace('ى', 'ي')
        .replace(Regex("[\\u064B-\\u0652\\u0640]"), "")
}
