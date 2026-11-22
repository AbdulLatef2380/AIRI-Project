package com.airi.assistant.execution

/** Provider output validation is deliberately pure so JVM contract tests cover it before persistence. */
object GenerationContractValidator {
    fun outputErrors(
        route: GenerationRoute,
        payload: GeneratedMediaPayload,
        requestedMaxOutputBytes: Long? = null,
    ): List<String> = buildList {
        if (payload.bytes.isEmpty()) add("Provider returned an empty output.")
        val effectiveMaxBytes = requestedMaxOutputBytes?.coerceAtMost(route.input.maxOutputBytes)
            ?: route.input.maxOutputBytes
        if (payload.bytes.size.toLong() > effectiveMaxBytes) {
            add("Provider output exceeds the route's maximum byte size.")
        }
        val mime = payload.mimeType.trim().lowercase().substringBefore(';')
        if (route.output.mimeTypes.none { it.trim().lowercase().substringBefore(';') == mime }) {
            add("Provider output MIME type does not match the route contract.")
        }
        if (route.output.codecs.isNotEmpty() && payload.codec.isNullOrBlank()) {
            add("Provider output omitted the codec required by the route contract.")
        }
        payload.codec?.let { codec ->
            if (route.output.codecs.isEmpty() || route.output.codecs.none { it.equals(codec, ignoreCase = true) }) {
                add("Provider output codec does not match the route contract.")
            }
        }
    }

    fun requireValidOutput(route: GenerationRoute, payload: GeneratedMediaPayload, requestedMaxOutputBytes: Long? = null) {
        val errors = outputErrors(route, payload, requestedMaxOutputBytes)
        require(errors.isEmpty()) { errors.joinToString(" ") }
    }
}
