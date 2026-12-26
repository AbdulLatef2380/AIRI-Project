package com.airi.assistant.voice.tts

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** One cancellable synthesis request. Neither the key nor the text is logged. */
class AzureSpeechClient {

    sealed class Result {
        class Audio(val bytes: ByteArray) : Result()
        class Failure(val reason: String) : Result()
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        // A redirect must never carry the key to another host.
        .followRedirects(false)
        .build()

    suspend fun synthesize(region: String, apiKey: String, ssml: String): Result {
        val request = try {
            Request.Builder()
                .url(AzureSpeechRequest.endpoint(region))
                .header("Ocp-Apim-Subscription-Key", apiKey)
                .header("X-Microsoft-OutputFormat", AzureSpeechRequest.OUTPUT_FORMAT)
                .header("User-Agent", "AIRI-Android")
                .post(ssml.toRequestBody("application/ssml+xml".toMediaType()))
                .build()
        } catch (_: IllegalArgumentException) {
            return Result.Failure("invalid_config")
        }
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resume(Result.Failure("network"))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = response.use {
                        try {
                            val bytes = if (it.isSuccessful) it.body?.bytes() else null
                            if (bytes != null && bytes.isNotEmpty()) Result.Audio(bytes)
                            else Result.Failure("http_${it.code}")
                        } catch (_: IOException) {
                            Result.Failure("network")
                        }
                    }
                    if (continuation.isActive) continuation.resume(result)
                }
            })
        }
    }
}
