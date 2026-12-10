package com.airi.assistant.agent.loop.tool

/**
 * Truthful, request-scoped explanation for a required tool that did not reach the model.
 * This is deliberately presentation-independent: the same facts can be rendered for the
 * user, the model snapshot, and execution traces without inventing an execution result.
 */
data class ToolAdmissionDiagnostic(
    val toolName: String,
    val registered: Boolean,
    val ready: Boolean,
    val exposed: Boolean,
    val blockedReason: String,
    val nextAction: String,
) {
    fun machineLine(): String =
        "$toolName: registered=$registered; ready=$ready; exposed=$exposed; " +
            "blocked_reason=${blockedReason.replace(';', ',')}; next_action=$nextAction"

    /**
     * User-facing explanation that does not expose admission internals or machine-only keys.
     * The full state remains available through [machineLine] for logs and execution traces.
     */
    fun userSafeLine(arabic: Boolean): String = if (arabic) {
        val reason = when {
            !registered -> "الميزة غير مفعلة في هذه الجلسة"
            blockedReason.contains("context budget", ignoreCase = true) ->
                "تعذر تجهيزها ضمن سعة السياق الحالية"
            blockedReason.contains("durable", ignoreCase = true) ->
                "تحتاج إلى سياق تنفيذ محفوظ قبل المتابعة"
            !ready -> "غير جاهزة بسبب حالة التشغيل أو الصلاحيات"
            else -> "لم يتم تجهيزها لهذه الجلسة"
        }
        "الأداة المطلوبة «$toolName» $reason. يمكنك المحاولة مرة أخرى بعد تفعيلها أو بدء التنفيذ المحفوظ."
    } else {
        val reason = when {
            !registered -> "is not enabled for this session"
            blockedReason.contains("context budget", ignoreCase = true) ->
                "could not fit within the current context budget"
            blockedReason.contains("durable", ignoreCase = true) ->
                "requires a durable execution context before continuing"
            !ready -> "is not ready because of runtime state or permissions"
            else -> "was not prepared for this session"
        }
        "The required tool \"$toolName\" $reason. Try again after enabling it or starting durable execution."
    }

    fun humanLine(arabic: Boolean): String = if (arabic) {
        val registration = if (registered) "مسجلة" else "غير مسجلة"
        val readiness = if (ready) "جاهزة" else "غير جاهزة"
        val exposure = if (exposed) "معروضة" else "غير معروضة"
        "الأداة $toolName: $registration، $readiness، $exposure؛ السبب: $blockedReason؛ الإجراء التالي: $nextAction."
    } else {
        "Tool $toolName is ${if (registered) "registered" else "not registered"}, " +
            "${if (ready) "ready" else "not ready"}, and ${if (exposed) "exposed" else "not exposed"}; " +
            "reason: $blockedReason; next action: $nextAction."
    }
}
