package com.airi.assistant.connector.oauth.engine

import java.io.IOException

/** Scripted fake OAuth server: each call to a URL pops the next scripted reply. */
class FakeOAuthTransport : OAuthHttpTransport {
    sealed interface Reply {
        data class Http(val status: Int, val body: String) : Reply
        data object Offline : Reply
    }

    val calls = mutableListOf<Pair<String, Map<String, String>>>()
    private val scripts = mutableMapOf<String, ArrayDeque<Reply>>()

    fun script(url: String, vararg replies: Reply) {
        scripts.getOrPut(url) { ArrayDeque() }.addAll(replies)
    }

    override suspend fun postForm(url: String, form: Map<String, String>): OAuthHttpResponse {
        calls += url to form
        val reply = scripts[url]?.removeFirstOrNull() ?: error("unscripted call to $url")
        return when (reply) {
            is Reply.Http -> OAuthHttpResponse(reply.status, reply.body)
            Reply.Offline -> throw IOException("offline")
        }
    }
}
