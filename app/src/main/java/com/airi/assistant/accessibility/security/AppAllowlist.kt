package com.airi.assistant.accessibility.security

/**
 * User-managed allowlist of apps AIRI may read and operate (audit 10.5).
 *
 * Layering, from strongest to weakest:
 *  1. [SensitiveApps] — hard deny (banking, wallets, password managers, 2FA, health, gov).
 *     The user can NOT override it; it is evaluated before this class by the gateway.
 *  2. The user's explicit BLOCK list — always wins over defaults and over the user's allow list.
 *  3. The user's explicit ALLOW list plus [DEFAULT_ALLOWED_ROOTS] (low-risk, non-messaging apps).
 *  4. Anything else is UNKNOWN: refused in [Mode.ASK_FIRST] (the default), allowed in [Mode.OPEN].
 *
 * Pure Kotlin (JVM-testable). The Android-backed [Store] is installed at app start; while no store
 * is installed (unit tests) this layer is inactive and every package is [Verdict.ALLOWED].
 */
object AppAllowlist {

    enum class Mode {
        /** Unknown apps are refused until the user approves them (recommended). */
        ASK_FIRST,

        /** Unknown apps are allowed; only protected apps and the user's block list apply. */
        OPEN,
    }

    enum class Verdict { ALLOWED, BLOCKED, UNKNOWN }

    interface Store {
        val mode: Mode
        fun isUserAllowed(packageName: String): Boolean
        fun isUserBlocked(packageName: String): Boolean

        /** Persistently allow [packageName] (and lift a previous block). */
        fun allow(packageName: String)

        /** Persistently block [packageName] (and lift a previous allow), even if it is a default. */
        fun block(packageName: String)
    }

    @Volatile
    var store: Store? = null

    /** Low-risk apps that work out of the box. Messaging, email, photos and cloud drives are NOT here. */
    val DEFAULT_ALLOWED_ROOTS: Set<String> = setOf(
        "com.airi.assistant",
        // Browsers
        "com.android.chrome", "org.mozilla.firefox", "org.mozilla.fenix", "com.brave.browser",
        "com.microsoft.emmx", "com.opera.browser", "com.sec.android.app.sbrowser",
        "com.duckduckgo.mobile.android",
        // Maps
        "com.google.android.apps.maps",
        // Calendar and clock
        "com.google.android.calendar", "com.samsung.android.calendar", "com.android.calendar",
        "com.google.android.deskclock", "com.sec.android.app.clockpackage", "com.android.deskclock",
        // Notes and calculators
        "com.google.android.keep", "com.samsung.android.app.notes", "com.microsoft.office.onenote",
        "com.google.android.calculator", "com.android.calculator2", "com.sec.android.app.popupcalculator",
        // Media and files
        "com.google.android.youtube", "com.google.android.apps.youtube.music", "com.spotify.music",
        "com.google.android.apps.nbu.files", "com.android.documentsui",
        // Camera
        "com.android.camera", "com.google.android.googlecamera", "com.sec.android.app.camera",
    )

    private fun normalize(packageName: String): String = packageName.trim().lowercase()

    private fun underRoot(pkg: String, root: String): Boolean = pkg == root || pkg.startsWith("$root.")

    fun isDefaultAllowed(packageName: String): Boolean {
        val pkg = normalize(packageName)
        return pkg.isNotEmpty() && DEFAULT_ALLOWED_ROOTS.any { underRoot(pkg, it) }
    }

    fun verdictFor(packageName: String): Verdict {
        val pkg = normalize(packageName)
        val current = store ?: return Verdict.ALLOWED
        return when {
            pkg.isEmpty() -> Verdict.UNKNOWN
            current.isUserBlocked(pkg) -> Verdict.BLOCKED
            current.isUserAllowed(pkg) || isDefaultAllowed(pkg) -> Verdict.ALLOWED
            current.mode == Mode.OPEN -> Verdict.ALLOWED
            else -> Verdict.UNKNOWN
        }
    }

    fun denialReason(packageName: String, verdict: Verdict): String = when (verdict) {
        Verdict.BLOCKED ->
            "You blocked AIRI from using $packageName. You can change this under Settings > Apps AIRI can use."
        else ->
            "$packageName is not in AIRI's allowed apps. Allow it under Settings > Apps AIRI can use."
    }
}
