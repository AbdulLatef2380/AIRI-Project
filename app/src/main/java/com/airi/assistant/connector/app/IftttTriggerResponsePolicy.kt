package com.airi.assistant.connector.app

internal object IftttTriggerResponsePolicy {
    fun isSuccessful(status: Int): Boolean = status in 200..299
}
