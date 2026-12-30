package com.airi.assistant.core

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow

/** Text shared from another app. It only fills the draft; the user decides whether to send it. */
object SharedTextInbox {
    val pending = MutableStateFlow<String?>(null)
    /** Set only by AIRI's own native controls, never from an intent or a web page. */
    val openConnectors = MutableStateFlow(false)

    fun capture(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (text.isNotEmpty()) pending.value = text.take(8_000)
        intent.removeExtra(Intent.EXTRA_TEXT)
    }
}
