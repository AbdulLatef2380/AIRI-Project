package com.airi.assistant.ui.generative

import android.content.Context
import coil.ImageLoader
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer

/**
 * The only image loader a model-provided image URL ever reaches.
 *
 * [GenerativeUiImageSourcePolicy] checks what a URL *says*; this loader checks what
 * it *does*: every DNS answer (including the one for each redirect hop) is refused if
 * it is not a public unicast address, so a public-looking name that resolves to a
 * private, loopback or cloud-metadata address can never be fetched. Redirects may not
 * leave HTTPS or the default port, and the response size is bounded.
 */
internal object GenerativeUiImageLoader {
    private const val MAX_IMAGE_BYTES = 8L * 1024 * 1024

    @Volatile
    private var instance: ImageLoader? = null

    fun get(context: Context): ImageLoader =
        instance ?: synchronized(this) {
            instance ?: build(context.applicationContext).also { instance = it }
        }

    /** Looks up [query] with the same guarded client. Blocking; call off the main thread. */
    fun search(query: String): FoundImage? = runCatching {
        val request = Request.Builder()
            .url(GenerativeUiImageSearch.requestUrl(query))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()?.let(GenerativeUiImageSearch::parse)
        }
    }.getOrNull()

    private val client: OkHttpClient by lazy { httpClient() }

    private fun build(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .okHttpClient(client)
            .crossfade(true)
            .build()

    private fun httpClient(): OkHttpClient =
        OkHttpClient.Builder()
            // Wikimedia rejects generic clients, for the pictures as much as for the search.
            .addInterceptor(Interceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", "AIRI-Android/1.0 (in-app image lookup)").build())
            })
            .dns(GuardedDns)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .addNetworkInterceptor(
                Interceptor { chain ->
                    // Runs for every redirect hop. OkHttp skips Dns for IP literals, so the
                    // static URL policy has to be applied here as well as at compile time.
                    if (!isAllowedHop(chain.request().url)) throw IOException("Blocked image request")
                    chain.proceed(chain.request())
                },
            )
            // Application interceptor: counts the decoded bytes, including chunked
            // responses that declare no Content-Length.
            .addInterceptor(Interceptor { chain -> limitBody(chain.proceed(chain.request()), MAX_IMAGE_BYTES) })
            .build()

    internal fun isAllowedHop(url: HttpUrl): Boolean =
        GenerativeUiImageSourcePolicy.isAllowed(url.toUri())

    internal fun limitBody(response: Response, maxBytes: Long): Response {
        val body = response.body ?: return response
        if (body.contentLength() > maxBytes) {
            response.close()
            throw IOException("Image is too large")
        }
        val bounded = object : ForwardingSource(body.source()) {
            private var total = 0L
            override fun read(sink: Buffer, byteCount: Long): Long {
                val read = super.read(sink, byteCount)
                if (read > 0L) {
                    total += read
                    if (total > maxBytes) throw IOException("Image is too large")
                }
                return read
            }
        }
        return response.newBuilder()
            .body(bounded.buffer().asResponseBody(body.contentType(), body.contentLength()))
            .build()
    }

    private object GuardedDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = Dns.SYSTEM.lookup(hostname)
            if (addresses.isEmpty() || addresses.any { GenerativeUiImageNetworkPolicy.isBlockedAddress(it.address) }) {
                throw UnknownHostException("Blocked address for $hostname")
            }
            return addresses
        }
    }
}
