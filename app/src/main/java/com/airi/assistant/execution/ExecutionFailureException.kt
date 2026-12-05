package com.airi.assistant.execution

/** Internal control-flow carrier; its message is a safe code, never provider prose. */
class ExecutionFailureException(
    val failure: ExecutionFailure,
) : RuntimeException(failure.code ?: failure.type.name.lowercase())
