package com.airi.assistant.ai.agent.trace

import com.airi.assistant.core.ExecutionTraceStatus
import java.security.MessageDigest

/**
 * One run as OTLP/JSON spans. Only names, timing and status leave the app: the request, the answer,
 * arguments, outputs and error text are deliberately not exported.
 */
fun AgentTrace.toOtlpJson(): String {
    val otelTraceId = hex(traceId, 32)
    val rootId = hex("$traceId|root", 16)
    fun stepKey(step: AgentStep) = step.eventId.ifBlank { "step:${step.stepIndex}" }
    fun spanId(step: AgentStep) = hex("$traceId|${stepKey(step)}", 16)
    val owners = HashMap<String, AgentStep>()
    steps.forEach { step ->
        step.actionId?.takeIf(String::isNotBlank)?.let { owners[it] = step }
        owners[stepKey(step)] = step
    }
    val runEnd = steps.maxOfOrNull { it.timestampMs + it.durationMs }?.coerceAtLeast(timestamp) ?: timestamp
    val runCode = when {
        inProgress -> 0
        success -> 1
        else -> 2
    }
    val spans = mutableListOf(
        span(otelTraceId, rootId, null, "agent.run", timestamp, runEnd, runCode, listOf("airi.agent.id" to agentId)),
    )
    steps.forEach { step ->
        val parent = step.parentId?.let { owners[it] }?.takeIf { it !== step }
        val start = if (step.timestampMs > 0L) step.timestampMs else timestamp
        val code = when {
            step.traceStatus == ExecutionTraceStatus.FAILED || step.error != null -> 2
            step.traceStatus == ExecutionTraceStatus.COMPLETED && step.success -> 1
            else -> 0
        }
        spans += span(
            otelTraceId, spanId(step), parent?.let(::spanId) ?: rootId, step.name, start,
            start + step.durationMs.coerceAtLeast(0L), code,
            listOfNotNull("airi.step.type" to step.type.name, step.errorCode?.let { "error.type" to it }),
        )
    }
    return "{\"resourceSpans\":[{\"resource\":{\"attributes\":[${attribute("service.name", "airi")}]}," +
        "\"scopeSpans\":[{\"scope\":{\"name\":\"airi.agent\"},\"spans\":[${spans.joinToString(",")}]}]}]}"
}

private fun span(
    traceId: String, spanId: String, parentId: String?, name: String,
    startMs: Long, endMs: Long, statusCode: Int, attributes: List<Pair<String, String>>,
): String = buildString {
    append("{\"traceId\":\"").append(traceId).append("\",\"spanId\":\"").append(spanId).append('"')
    if (parentId != null) append(",\"parentSpanId\":\"").append(parentId).append('"')
    append(",\"name\":").append(quote(name)).append(",\"kind\":1")
    append(",\"startTimeUnixNano\":\"").append(startMs * 1_000_000).append('"')
    append(",\"endTimeUnixNano\":\"").append(endMs * 1_000_000).append('"')
    append(",\"attributes\":[").append(attributes.joinToString(",") { attribute(it.first, it.second) }).append(']')
    append(",\"status\":{\"code\":").append(statusCode).append("}}")
}

private fun attribute(key: String, value: String) = "{\"key\":${quote(key)},\"value\":{\"stringValue\":${quote(value)}}}"

private fun quote(value: String): String = buildString {
    append('"')
    value.forEach { c ->
        when {
            c == '"' || c == '\\' -> append('\\').append(c)
            c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> append(c)
        }
    }
    append('"')
}

private fun hex(seed: String, length: Int): String =
    MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        .take(length)
