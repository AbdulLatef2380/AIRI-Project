package com.airi.assistant.execution.modelcenter

import android.content.Context

/** Remembers catalog models the user picked, so the chat model sheet can offer them again. */
object PickedModelHistory {
    private const val PREFS = "airi_picked_models"
    private const val KEY = "identities"
    private const val LIMIT = 8

    fun read(context: Context): List<String> = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY, "").orEmpty().split('\n').filter { it.isNotBlank() }

    fun record(context: Context, identity: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, push(read(context), identity).joinToString("\n"))
            .apply()
    }

    /** Newest first, no duplicates, bounded. */
    internal fun push(current: List<String>, identity: String): List<String> =
        (listOf(identity) + current.filterNot { it == identity }).take(LIMIT)
}
