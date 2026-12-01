package com.airi.assistant.ui.generative

import android.content.Context
import coil.ImageLoader
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient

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

    private fun build(context: Context): ImageLoader {
        val client = OkHttpClient.Builder()
            .dns(GuardedDns)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .addNetworkInterceptor(
                Interceptor { chain ->
                    val url = chain.request().url
                    if (!url.isHttps || url.port != 443) throw IOException("Blocked image request")
                    val response = chain.proceed(chain.request())
                    val length = response.body?.contentLength() ?: -1L
                    if (length > MAX_IMAGE_BYTES) {
                        response.close()
                        throw IOException("Image is too large")
                    }
                    response
                },
            )
            .build()
        return ImageLoader.Builder(context)
            .okHttpClient(client)
            .crossfade(true)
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
