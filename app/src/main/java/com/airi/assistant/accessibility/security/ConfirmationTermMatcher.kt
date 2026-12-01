package com.airi.assistant.accessibility.security

import java.text.Normalizer

/**
 * Multilingual detector for UI labels / requests that name a consequential action
 * (send, delete, pay, publish, ...). Pure Kotlin, no Android dependency.
 *
 * Audit 10.2: the previous Arabic list held imperative verbs ("ارسل") and used String.contains,
 * so real button labels in the masdar form ("إرسال", "حذف", "دفع") never matched and an agent
 * could tap them without approval. The matcher now:
 *  - normalises text (NFD + strip combining marks, so tashkeel / hamza marks / Latin accents go;
 *    alef variants -> ا, ى -> ي, ة -> ه, tatweel removed),
 *  - matches whole tokens (Arabic/Latin) or whole phrases, tolerating Arabic prefixes
 *    (ال، و، ب، ل، ف، ك) so "الحذف" / "وإرسال" are caught,
 *  - matches CJK terms as substrings (no word boundaries in Chinese),
 *  - covers Arabic, Spanish and Chinese in both imperative and noun forms.
 * English remains covered by [AccessibilityPolicyGuard.requiresConfirmation].
 * A false positive only costs one extra confirmation; a miss skips a safety prompt, so the lists
 * deliberately lean broad.
 */
object ConfirmationTermMatcher {

    private val ARABIC_PREFIXES = listOf("وبال", "وال", "بال", "كال", "فال", "لل", "ال", "و", "ب", "ل", "ف", "ك")

    // Single-token terms (already in normalised form).
    private val TOKEN_TERMS: Set<String> = buildSet {
        // Arabic: imperative + noun/masdar forms
        addAll(listOf(
            "ارسل", "ارسال", "احذف", "حذف", "انشر", "نشر", "ادفع", "دفع", "اشتر", "شراء", "اشتري",
            // "حول" is also the ordinary Arabic UI label meaning "About". Keep the
            // unambiguous transfer noun instead of treating that harmless label as an action.
            "تحويل", "امسح", "مسح", "اكد", "تاكيد", "اشترك", "اشتراك", "ازل", "ازاله", "ازالة",
            "تثبيت", "اتمام", "ادفعي", "اطلب", "ارفع", "رفع", "شارك", "مشاركه", "مشاركة", "قدم", "تقديم",
            "ابلاغ", "بلغ", "ارسله", "حذفه", "تسديد", "سدد",
        ))
        // Spanish (accents stripped)
        addAll(listOf(
            "enviar", "envia", "enviad", "enviado", "eliminar", "elimina", "borrar", "borra", "publicar", "publica",
            "pagar", "paga", "pago", "comprar", "compra", "transferir", "transfiere", "transferencia",
            "confirmar", "confirma", "suscribir", "suscribirse", "suscribete", "restablecer", "desinstalar",
            "responder", "pedir", "ordenar", "subir", "compartir", "denunciar",
        ))
    }

    // Multi-word phrases (normalised, single-space separated).
    private val PHRASES: List<String> = listOf(
        "الغاء الاشتراك", "اعاده ضبط", "اعادة ضبط", "تسجيل الخروج", "تسجيل خروج", "حذف الحساب", "اتمام الطلب",
        "اتمام الشراء", "تاكيد الطلب", "ادفع الان",
        "cerrar sesion", "cancelar suscripcion", "realizar pedido", "finalizar compra", "eliminar cuenta",
    )

    // CJK terms matched as substrings.
    private val CJK_TERMS: List<String> = listOf(
        "发送", "發送", "删除", "刪除", "支付", "付款", "购买", "購買", "转账", "轉賬", "转帐", "发布", "發布", "提交",
        "确认", "確認", "订阅", "訂閱", "取消订阅", "退出登录", "退出登錄", "重置", "卸载", "卸載", "回复", "回覆",
        "下单", "下單", "清除", "汇款", "匯款", "立即购买", "上传", "上傳", "分享", "举报", "舉報",
    )

    /** NFD, drop combining marks, unify Arabic letter variants, lowercase. */
    fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            when {
                Character.getType(ch) == Character.NON_SPACING_MARK.toInt() -> Unit
                ch == '\u0640' -> Unit // tatweel
                ch == '\u0623' || ch == '\u0625' || ch == '\u0622' || ch == '\u0671' -> sb.append('\u0627') // أ إ آ ٱ -> ا
                ch == '\u0649' -> sb.append('\u064A') // ى -> ي
                ch == '\u0629' -> sb.append('\u0647') // ة -> ه
                else -> sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }

    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

    /** True when [text] names a consequential action in any supported language. */
    fun matches(text: String): Boolean {
        if (text.isBlank()) return false
        val norm = normalize(text)
        if (CJK_TERMS.any { norm.contains(it) }) return true
        val tokens = norm.split(SPLIT).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        val padded = " " + tokens.joinToString(" ") + " "
        if (PHRASES.any { padded.contains(" $it ") }) return true
        // Phrase whose first word carries an Arabic prefix (e.g. "والغاء الاشتراك").
        for (token in tokens) {
            if (token in TOKEN_TERMS) return true
            for (prefix in ARABIC_PREFIXES) {
                if (token.length > prefix.length + 1 && token.startsWith(prefix) &&
                    token.substring(prefix.length) in TOKEN_TERMS
                ) return true
            }
        }
        return false
    }
}
