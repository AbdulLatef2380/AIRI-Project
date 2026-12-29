package com.airi.assistant.agent.browser

/** Decides what the agent may do on a page. Anything with a side effect stays with the user. */
object BrowserActionGuard {
    data class Element(
        val tag: String, val type: String, val label: String,
        val inForm: Boolean, val formMethod: String, val autocomplete: String,
    )

    private val SENSITIVE = Regex(
        "\\b(buy|pay|checkout|purchase|order|send|submit|publish|post|delete|remove|confirm|subscribe|unsubscribe|transfer|sign ?in|log ?in|sign ?up|register|book)\\b|" +
            "شراء|اشتر|ادفع|الدفع|إرسال|ارسال|أرسل|ارسل|نشر|انشر|حذف|احذف|تأكيد|تاكيد|أكد|اشتراك|اشترك|تحويل|دخول|تسجيل|احجز|حجز|اطلب",
        RegexOption.IGNORE_CASE,
    )

    fun canClick(e: Element): Boolean {
        if (SENSITIVE.containsMatchIn(e.label)) return false
        if (e.tag == "a") return true
        if (e.inForm) return e.formMethod == "get"
        // An unlabeled control cannot be judged, so the user presses it.
        return e.tag == "button" && e.label.isNotBlank()
    }

    fun canType(e: Element): Boolean {
        if (e.tag != "input" && e.tag != "textarea") return false
        if (e.type in setOf("password", "file", "hidden", "submit", "button")) return false
        val auto = e.autocomplete.lowercase()
        return !auto.startsWith("cc-") && "password" !in auto && "one-time-code" !in auto &&
            !Regex("password|otp|cvv|card|كلمة (المرور|السر)|رمز التحقق|البطاقة", RegexOption.IGNORE_CASE)
                .containsMatchIn(e.label)
    }
}
