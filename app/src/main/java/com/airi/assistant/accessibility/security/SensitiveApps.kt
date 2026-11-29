package com.airi.assistant.accessibility.security

/**
 * Single source of truth for sensitive packages (audit 10.5).
 *
 * Before this file existed two diverging lists lived in AccessibilityActionGateway (read deny list)
 * and AccessibilityPolicyGuard (action deny list). They are merged here and both callers delegate.
 *
 * Matching rules (pure Kotlin, JVM-testable):
 *  - exact package, or any package under it at a dot boundary ("com.sab" matches "com.sab.app",
 *    NOT "com.sabah.news" — the old raw startsWith over-blocked such packages);
 *  - [RAW_PREFIXES] keep plain prefix semantics for vendors whose package roots are not dotted
 *    (e.g. "keepass2android.keepass2android");
 *  - [SENSITIVE_SEGMENT_TERMS]: any dot-separated segment containing one of these terms
 *    ("bank", "wallet", ...) is treated as financial. This covers regional banks and wallets
 *    that no fixed list can enumerate; a false positive only means AIRI declines to automate
 *    that app, which is the safe direction.
 */
object SensitiveApps {

    /** Apps AIRI must neither read nor operate (banking, payments, credentials, 2FA, health, gov). */
    private val SENSITIVE_ROOTS: Set<String> = setOf(
        // Banking — global
        "com.chase", "com.bankofamerica", "com.wellsfargo", "com.citibank", "com.usbank", "com.usaa",
        "com.capitalone", "com.tdbank", "com.pnc", "com.regions", "com.truist", "com.ally",
        "com.schwab", "com.fidelity", "com.coinbase", "com.binance", "com.kraken", "com.cashapp",
        // UK / EU
        "com.barclays", "uk.co.hsbc", "com.hsbc", "com.lloydsbank", "com.natwest", "com.santander",
        "com.revolut", "com.monzo", "com.starlingbank", "com.n26", "com.bunq",
        // Saudi / Gulf
        "com.sab", "com.alrajhibank", "com.ncb", "com.riyadbank", "sa.gov.nic.myid", "sa.gov.absher",
        // India
        "com.sbi", "com.boi", "com.hdfcbank", "com.icicibank", "com.axisbank",
        // Generic
        "com.mobilebanking", "net.mobilebanking", "com.android.bankapp",
        // Password managers / 2FA
        "com.lastpass", "com.onepassword", "com.agilebits", "com.dashlane", "com.keepassdroid",
        "com.bitwarden", "com.x8bit.bitwarden", "org.keepassj", "net.tjado.passwds",
        "com.google.android.apps.authenticator2", "com.authy.authy", "com.twilio.authy2",
        "com.microsoft.authenticator", "org.fedorahosted.freeotp", "com.yubico.yubioath",
        "com.duo.mobile", "me.dm7.barcodescanner.zxing",
        // Payment
        "com.paypal", "com.venmo", "com.squareup.cash", "com.zellepay",
        "com.google.android.apps.walletnfcrel", "com.samsung.android.spay", "com.apple.mobile.apple_pay",
        // Health / government
        "com.epic.mychart", "com.cerner", "com.healtheon", "com.apple.healthkit", "gov.irs", "gov.ssa.pressroom",
    )

    private val RAW_PREFIXES: Set<String> = setOf("keepass", "com.keepass")

    private val SENSITIVE_SEGMENT_TERMS: Set<String> = setOf(
        "bank", "banking", "wallet", "mobilebanking", "fintech",
        // Regional spellings and generic payment names (audit 10.5)
        "banque", "banco", "banka", "payment", "payments",
    )

    /** Extra packages that must never have their screen CONTENT read (system / IME / credential UIs). */
    private val READ_ONLY_DENIED_EXACT: Set<String> = setOf(
        "com.android.systemui", "com.android.launcher3", "com.google.android.apps.nexuslauncher",
        "com.sec.android.app.launcher", "com.miui.home", "com.huawei.android.launcher",
        "com.google.android.inputmethod.latin", "com.swiftkey.swiftkeyapp", "com.touchtype.swiftkey",
        "com.grammarly.android.keyboard", "com.nuance.swype.swype", "com.microsoft.swiftkey",
        "org.keepass2android.app", "keepass2android.keepass2android",
        "com.google.android.gms", "com.google.android.gsf", "com.google.android.gsf.login",
        "com.android.settings", "com.android.packageinstaller", "com.android.permissioncontroller",
    )

    /** Exact packages whose UI AIRI may read but must not automate. */
    private val ACTION_ONLY_DENIED_EXACT: Set<String> = setOf("com.android.settings.intelligence")

    private fun matchesSensitive(pkg: String): Boolean {
        if (SENSITIVE_ROOTS.any { pkg == it || pkg.startsWith("$it.") }) return true
        if (RAW_PREFIXES.any { pkg.startsWith(it) }) return true
        // A segment such as "stcpay" or "gpay" is a payment app; "display" is not (suffix, not substring).
        return pkg.split('.').any { seg ->
            seg.endsWith("pay") || SENSITIVE_SEGMENT_TERMS.any { seg.contains(it) }
        }
    }

    /** True when AIRI must not read screen content or operate inside [packageName]. */
    fun isReadDenied(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase()
        return matchesSensitive(pkg) || pkg in READ_ONLY_DENIED_EXACT
    }

    /** True when AIRI must not perform UI actions inside [packageName]. */
    fun isActionDenied(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase()
        return matchesSensitive(pkg) || pkg in ACTION_ONLY_DENIED_EXACT
    }
}
