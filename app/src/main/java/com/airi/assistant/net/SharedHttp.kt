package com.airi.assistant.net

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * One connection pool and one dispatcher for every connector HTTP client (audit 10.8).
 *
 * Each connector used to build its own [OkHttpClient], which meant its own idle-connection pool and its
 * own thread pool. Clients derived with [newBuilder] share both but keep their own timeouts,
 * interceptors, redirect policy and DNS, so a connector's behaviour does not change: it only stops
 * paying for a second pool.
 *
 * The base client sets nothing else on purpose: OkHttp's defaults (timeouts, redirects, retry) are what
 * the connectors started from. Clients with a security-specific setup (custom-skill DNS pinning,
 * certificate pins, large model downloads) intentionally stay outside this class.
 */
object SharedHttp {
    private val dispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 10
    }
    private val pool = ConnectionPool(
        maxIdleConnections = 8,
        keepAliveDuration = 5,
        timeUnit = TimeUnit.MINUTES,
    )

    /** The shared base. Never configure it directly; derive with [newBuilder]. */
    val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(pool)
            .addNetworkInterceptor(CredentialRedirectGuard)
            .build()
    }

    /** A builder that shares the pool and dispatcher; override timeouts and policies as needed. */
    fun newBuilder(): OkHttpClient.Builder = base.newBuilder()
}
