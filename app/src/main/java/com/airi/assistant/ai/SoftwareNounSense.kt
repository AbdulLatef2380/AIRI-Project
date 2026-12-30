package com.airi.assistant.ai

/**
 * Decides when "برنامج" / "program" / "app" does not ask for software.
 *
 *  1. It is the topic of another deliverable: "أنشئ عرضاً عن برنامج الولاء".
 *  2. It means a schedule or a course: "برنامج الفعالية", "training program".
 *
 * Such words are replaced with a neutral one before intent detection. The input must already be
 * [CapabilityIntentDetector.normalize]d. The user's message itself is never changed.
 */
internal object SoftwareNounSense {
    private fun terms(vararg values: String): Set<String> =
        values.map { CapabilityIntentDetector.normalize(it) }.toSet()

    private val arabicSoftware = terms("برنامج", "برنامجا", "برامج", "تطبيق", "تطبيقا", "تطبيقات")
    private val latinSoftware = terms("program", "programs", "app", "apps", "application", "applications")
    private val programNouns = terms("برنامج", "برنامجا", "برامج", "program", "programs")

    private val verbs = terms(
        "انشئ", "انشاء", "انشي", "ولد", "توليد", "اصنع", "ارسم", "صمم", "تصميم", "طور", "تطوير",
        "اعمل", "سوي", "جهز", "اكتب", "كتابة", "صدر", "تصدير", "احتاج",
        "generate", "create", "make", "draw", "design", "produce", "render", "compose", "paint",
        "write", "export", "prepare", "build",
    )
    private val deliverables = terms(
        "صورة", "صوره", "صور", "رسمة", "رسمه", "لوحة", "شعار", "بوستر", "ملصق", "خلفية",
        "فيديو", "فديو", "موسيقى", "اغنية", "اغنيه", "لحن", "مستند", "وثيقة", "تقرير", "تقريرا",
        "عرض", "عرضا", "عروض", "شرائح", "بوربوينت", "موقع", "موقعا", "صفحة", "لعبة",
        "image", "images", "picture", "photo", "illustration", "logo", "poster", "wallpaper",
        "video", "music", "song", "document", "report", "presentation", "slides", "deck",
        "website", "webpage", "page", "game",
    )

    /** "and/with" keeps both as deliverables: "موقع مع تطبيق", "a website and an app". */
    private val joiners = terms("و", "مع", "and", "with", "plus")
    private val latinTopicLinks = terms("for", "about", "of", "on")

    private val scheduleQualifiers = terms(
        "تدريبي", "تدريب", "غذائي", "رياضي", "تمارين", "تلفزيوني", "تلفزيون", "اذاعي", "فعالية",
        "فعاليه", "فعاليات", "حفل", "الحفل", "رحلة", "رحله", "سياحي", "دراسي", "اسبوعي", "يومي",
        "زيارة", "مؤتمر", "ندوة", "ورشة", "رمضاني", "رمضان",
    )
    private val scheduleModifiers = terms(
        "training", "fitness", "workout", "exercise", "diet", "study", "loyalty", "tv", "event",
        "conference", "mentorship", "internship",
    )
    private val softwareCues = terms(
        "بلغة", "بلغه", "كمبيوتر", "الكمبيوتر", "حاسوب", "الحاسوب", "اندرويد", "الاندرويد",
        "android", "desktop",
    )

    private val tokenRegex = Regex("[\\p{L}\\p{N}+#]+")
    private val prefixes = listOf("ال", "و", "ف", "ب", "ل", "ك")
    private const val WINDOW = 5

    private fun forms(token: String): Set<String> {
        val out = linkedSetOf(token)
        repeat(2) {
            out.toList().forEach { form ->
                prefixes.forEach { prefix ->
                    if (form.startsWith(prefix) && form.length - prefix.length >= 2) out += form.removePrefix(prefix)
                }
            }
        }
        // "للبرنامج" is written without the alef of "ال".
        if (token.startsWith("لل") && token.length > 4) out += token.removePrefix("لل")
        return out
    }

    fun mask(normalized: String): String {
        val matches = tokenRegex.findAll(normalized).toList()
        val tokens = matches.map { forms(it.value) }
        fun has(index: Int, set: Set<String>) = tokens.getOrNull(index)?.any { it in set } == true
        val namesSoftware = tokens.indices.any { has(it, softwareCues) }

        fun isTopic(index: Int): Boolean {
            val raw = matches[index].value
            val latin = has(index, latinSoftware)
            if (raw.startsWith("و")) return false
            return (maxOf(0, index - WINDOW) until index).any { noun ->
                has(noun, deliverables) &&
                    (maxOf(0, noun - WINDOW) until noun).any { has(it, verbs) } &&
                    (noun + 1 until index).none { matches[it].value in joiners } &&
                    (!latin || (noun + 1 until index).any { matches[it].value in latinTopicLinks })
            }
        }

        fun isSchedule(index: Int): Boolean =
            !namesSoftware && has(index, programNouns) &&
                (has(index + 1, scheduleQualifiers) || has(index - 1, scheduleModifiers))

        val result = StringBuilder(normalized)
        // Right to left, so earlier ranges stay valid.
        for (index in matches.indices.reversed()) {
            val software = has(index, arabicSoftware) || has(index, latinSoftware)
            if (software && (isTopic(index) || isSchedule(index))) {
                val neutral = if (has(index, latinSoftware)) "topic" else "موضوع"
                result.replace(matches[index].range.first, matches[index].range.last + 1, neutral)
            }
        }
        return result.toString()
    }
}
