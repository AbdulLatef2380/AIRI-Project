package com.airi.assistant.execution.cloud

import java.net.HttpURLConnection
import java.net.URL

/**
 * Small HTTP boundary owned by cloud adapters. Keeping connection creation here
 * makes HTTP/SSE fault injection deterministic without exposing credentials or
 * requiring a live provider in JVM tests.
 */
fun interface CloudHttpTransport {
    fun open(url: String): HttpURLConnection
}

object DefaultCloudHttpTransport : CloudHttpTransport {
    override fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            // Provider APIs do not redirect, and a redirect would carry the key header with it.
            instanceFollowRedirects = false
        }
}
