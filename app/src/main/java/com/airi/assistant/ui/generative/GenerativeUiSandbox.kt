package com.airi.assistant.ui.generative

/** Wraps model-written HTML/JS for the offline WebView of a `sandbox` block. */
object GenerativeUiSandbox {
    const val MAX_HTML_CHARS = 16_000

    private const val POLICY = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
        "img-src data:; media-src data:; font-src data:; form-action 'none'; base-uri 'none'; webrtc 'block'"

    /**
     * The policy and the guard come before anything the model wrote. The WebView also blocks all
     * network loads; the guard removes peer connections, which neither of those covers.
     */
    fun document(html: String): String =
        "<!doctype html><html><head><meta charset=\"utf-8\">" +
            "<meta http-equiv=\"Content-Security-Policy\" content=\"$POLICY\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<script>['RTCPeerConnection','webkitRTCPeerConnection','RTCDataChannel'].forEach(function(n){" +
            "Object.defineProperty(window,n,{value:undefined,configurable:false,writable:false})})</script>" +
            "<style>html,body{margin:0;padding:8px;font-family:sans-serif}</style></head><body>" +
            html + "</body></html>"
}
