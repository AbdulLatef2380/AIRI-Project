package com.airi.assistant.execution

/** Android names some video formats differently from the provider APIs, which refuse the Android names. */
object VideoMimeAliases {
    fun canonical(mime: String): String = when (mime) {
        "video/quicktime" -> "video/mov"
        "video/x-msvideo" -> "video/avi"
        "video/x-ms-wmv" -> "video/wmv"
        else -> mime
    }
}
