import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.baselineprofile)

    id("com.google.gms.google-services")

    // Crashlytics — uploads ProGuard mapping for de-obfuscated stack traces in release
    id("com.google.firebase.crashlytics")
}

// Audit 5.5: Compose stability reports are opt-in (`-PcomposeReports=true`) so recomposition
// hot spots can be measured before changing code. Output: app/build/compose_reports.
// Strong skipping is the default with the Kotlin 2.x Compose plugin.
composeCompiler {
    if (providers.gradleProperty("composeReports").orNull == "true") {
        reportsDestination.set(layout.buildDirectory.dir("compose_reports"))
        metricsDestination.set(layout.buildDirectory.dir("compose_reports"))
    }
}

// Audit 8.10: debug ABI selection (see the debug buildType). First entry is the one
// the native-APK verification task asserts.
val airiDebugAbis: List<String> = run {
    val mode = providers.gradleProperty("abiMode").orNull
        ?: if (System.getenv("CI") == "true") "emulator" else "device"
    when (mode.lowercase()) {
        "emulator" -> listOf("x86_64")
        "device"   -> listOf("arm64-v8a")
        "all"      -> listOf("arm64-v8a", "x86_64")
        else -> error("Unknown -PabiMode='$mode' (expected emulator | device | all)")
    }
}

// On-device neural voice: compiled in only when the sherpa-onnx AAR (1.13.8+) is in app/libs.
val sherpaAars = fileTree("libs") { include("sherpa-onnx*.aar") }.files
check(sherpaAars.size <= 1) { "Keep a single sherpa-onnx AAR in app/libs, found: ${sherpaAars.map { it.name }}" }

// Distribution profile: one decision for BuildConfig and for the manifest overlay.
val airiDistribution = providers.gradleProperty("airiDistribution").orNull.orEmpty()
    .ifBlank { System.getenv("AIRI_DISTRIBUTION").orEmpty() }
    .trim()
    .lowercase()
    .ifBlank { "play" }
require(airiDistribution == "play" || airiDistribution == "direct") {
    "airiDistribution must be 'play' or 'direct'"
}
val accessibilityAutomationEnabled = (project.findProperty("accessibilityAutomationEnabled") as? String).orEmpty()
    .ifBlank { System.getenv("ACCESSIBILITY_AUTOMATION_ENABLED").orEmpty() }
    .equals("true", ignoreCase = true)
// Play can never turn automation on: both the profile and the explicit flag are needed.
val accessibilityAllowed = airiDistribution == "direct" && accessibilityAutomationEnabled

// The wake-word detector ships inside the APK, so the person downloads nothing. It is fetched once
// per build machine and checked against its hash. -Pairi.skipWakeModel=true builds without it.
abstract class FetchWakeModel : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:Input abstract val skip: Property<Boolean>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val folder = outputDir.get().asFile.resolve("wake")
        folder.deleteRecursively()
        if (skip.get()) return
        folder.mkdirs()
        val target = folder.resolve("wake-en.zip")
        URI(url.get()).toURL().openStream().use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        target.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != sha256.get()) {
            target.delete()
            throw GradleException("Wake-word detector hash mismatch: $actual")
        }
    }
}

val fetchWakeModel = tasks.register<FetchWakeModel>("fetchWakeModel") {
    url.set("https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip")
    sha256.set("30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498")
    skip.set(providers.gradleProperty("airi.skipWakeModel").map { it == "true" }.orElse(false))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchWakeModel, FetchWakeModel::outputDir)
    }
}

// The Play manifest must not declare an AccessibilityService at all, so the
// declaration lives in an overlay that only the opted-in Direct build merges.
androidComponents {
    onVariants { variant ->
        if (accessibilityAllowed) {
            variant.sources.manifests.addStaticManifestFile(
                "src/accessibilityAutomation/AndroidManifest.xml"
            )
        }
    }
}

android {
    namespace = "com.airi.assistant"
    compileSdk = 36
    ndkVersion = "25.2.9519653"

    defaultConfig {
        applicationId = "com.airi.assistant"
        minSdk = 26
        targetSdk = 36
        // Firebase emits Android OAuth client certificate fingerprints in
        // google-services.json. Embed only these public SHA-1 fingerprints so
        // Credential Manager can fail early with a precise signing diagnosis.
        val googleServicesFile = file("google-services.json")
        val googleAndroidOAuthSha1s = runCatching {
            val root = groovy.json.JsonSlurper().parse(googleServicesFile) as? Map<*, *>
            val clients = root?.get("client") as? List<*>
            clients.orEmpty().flatMap { clientValue ->
                val client = clientValue as? Map<*, *> ?: return@flatMap emptyList()
                val clientInfo = client["client_info"] as? Map<*, *> ?: return@flatMap emptyList()
                val androidInfo = clientInfo["android_client_info"] as? Map<*, *>
                if (androidInfo?.get("package_name") != applicationId) return@flatMap emptyList()
                val oauthClients = client["oauth_client"] as? List<*> ?: return@flatMap emptyList()
                oauthClients.mapNotNull { oauthValue ->
                    val oauth = oauthValue as? Map<*, *> ?: return@mapNotNull null
                    if (oauth["client_type"].toString() != "1") return@mapNotNull null
                    val oauthAndroidInfo = oauth["android_info"] as? Map<*, *> ?: return@mapNotNull null
                    if (oauthAndroidInfo["package_name"] != applicationId) return@mapNotNull null
                    oauthAndroidInfo["certificate_hash"]?.toString()
                        ?.filter(Char::isLetterOrDigit)
                        ?.lowercase()
                        ?.takeIf { it.length == 40 }
                }
            }.distinct()
        }.getOrDefault(emptyList())
        buildConfigField(
            "String",
            "GOOGLE_ANDROID_OAUTH_CERT_SHA1S",
            "\"${googleAndroidOAuthSha1s.joinToString(",")}\"",
        )
        buildConfigField("String", "AIRI_DISTRIBUTION", "\"$airiDistribution\"")
        buildConfigField("boolean", "ACCESSIBILITY_AUTOMATION_ENABLED", accessibilityAllowed.toString())
        // Native user-handoff actions stay closed unless the builder opts in.
        val deviceActionRuntime = providers.gradleProperty("deviceActionRuntime").orNull
            .equals("true", ignoreCase = true)
        buildConfigField("boolean", "DEVICE_ACTION_RUNTIME_ENABLED", deviceActionRuntime.toString())
        // Never derive or guess this value. An empty value keeps the feature
        // explicitly unavailable until Play Console supplies the real number.
        val playIntegrityCloudProjectNumber =
            (project.findProperty("playIntegrityCloudProjectNumber") as? String).orEmpty()
                .ifBlank { System.getenv("PLAY_INTEGRITY_CLOUD_PROJECT_NUMBER").orEmpty() }
                .takeIf { it.matches(Regex("[0-9]+")) }
                .orEmpty()
        buildConfigField(
            "String",
            "PLAY_INTEGRITY_CLOUD_PROJECT_NUMBER",
            "\"${playIntegrityCloudProjectNumber}\"",
        )
        // CI supplies a monotonic run number for distributable artifacts;
        // local builds remain reproducible when the variable is absent.
        versionCode = System.getenv("AIRI_VERSION_CODE")
            ?.toIntOrNull()
            ?.takeIf { it > 0 }
            ?: 1
        versionName = System.getenv("AIRI_VERSION_NAME")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        vectorDrawables {
            useSupportLibrary = true
        }

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        // Microsoft is a public OAuth client: client id is not a secret, while
        // the flow remains disabled until a real Entra app registration and
        // exact redirect URI are supplied by the build environment.
        val microsoftClientId = (project.findProperty("microsoftClientId") as? String).orEmpty()
            .ifBlank { System.getenv("MICROSOFT_CLIENT_ID").orEmpty() }
        val microsoftTenant = (project.findProperty("microsoftTenant") as? String).orEmpty()
            .ifBlank { System.getenv("MICROSOFT_TENANT").orEmpty() }
            .ifBlank { "common" }
        val microsoftOAuthEnabled = (project.findProperty("microsoftOAuthEnabled") as? String).orEmpty()
            .ifBlank { System.getenv("MICROSOFT_OAUTH_ENABLED").orEmpty() }
            .equals("true", ignoreCase = true)
        buildConfigField("String", "MICROSOFT_CLIENT_ID", "\"" + microsoftClientId.replace("\"", "\\\"") + "\"")
        buildConfigField("String", "MICROSOFT_TENANT", "\"" + microsoftTenant.replace("\"", "\\\"") + "\"")
        buildConfigField("boolean", "MICROSOFT_OAUTH_ENABLED", microsoftOAuthEnabled.toString())

        // Dropbox is a public mobile OAuth client. PKCE replaces the client
        // secret; only the public app key is supplied by the build environment.
        val dropboxClientId = (project.findProperty("dropboxClientId") as? String).orEmpty()
            .ifBlank { System.getenv("DROPBOX_CLIENT_ID").orEmpty() }
        buildConfigField("String", "DROPBOX_CLIENT_ID", "\"" + dropboxClientId.replace("\"", "\\\"") + "\"")

        // Box OAuth is confidential: the client secret stays in AIRI's
        // server-side broker and is never shipped in the Android artifact.
        val boxClientId = (project.findProperty("boxClientId") as? String).orEmpty()
            .ifBlank { System.getenv("BOX_CLIENT_ID").orEmpty() }
        val boxOAuthBrokerUrl = (project.findProperty("boxOAuthBrokerUrl") as? String).orEmpty()
            .ifBlank { System.getenv("BOX_OAUTH_BROKER_URL").orEmpty() }
        buildConfigField("String", "BOX_CLIENT_ID", "\"" + boxClientId.replace("\"", "\\\"") + "\"")
        buildConfigField("String", "BOX_OAUTH_BROKER_URL", "\"" + boxOAuthBrokerUrl.replace("\"", "\\\"") + "\"")

        // P2 shared OAuth engine: public identifiers only, supplied by CI. Blank means
        // "not configured": the connector reports that honestly and never asks the user.
        fun oauthPublicValue(property: String, env: String): String =
            ((project.findProperty(property) as? String).orEmpty().ifBlank { System.getenv(env).orEmpty() })
                .replace("\"", "")
        listOf(
            "GITHUB_APP_CLIENT_ID" to ("githubAppClientId" to "GITHUB_APP_CLIENT_ID"),
            "LINEAR_CLIENT_ID" to ("linearClientId" to "LINEAR_CLIENT_ID"),

            "SLACK_CLIENT_ID" to ("slackClientId" to "SLACK_CLIENT_ID"),
            "GITLAB_CLIENT_ID" to ("gitlabClientId" to "GITLAB_CLIENT_ID"),
            "AIRTABLE_CLIENT_ID" to ("airtableClientId" to "AIRTABLE_CLIENT_ID"),
            "ZOOM_CLIENT_ID" to ("zoomClientId" to "ZOOM_CLIENT_ID"),
            "DISCORD_CLIENT_ID" to ("discordClientId" to "DISCORD_CLIENT_ID"),
            // P3 Broker (strategy D): public client ids + the Broker's HTTPS base URL, e.g.
            // https://us-central1-<project>.cloudfunctions.net . No secret ever ships in the APK.
            "ASANA_CLIENT_ID" to ("asanaClientId" to "ASANA_CLIENT_ID"),
            "TODOIST_CLIENT_ID" to ("todoistClientId" to "TODOIST_CLIENT_ID"),
            "BROKER_BASE_URL" to ("brokerBaseUrl" to "BROKER_BASE_URL"),
            // Verified App Link host for https OAuth redirects (e.g. a Firebase Hosting domain).
            "MCP_CLIENT_METADATA_URL" to ("mcpClientMetadataUrl" to "MCP_CLIENT_METADATA_URL"),
            // Pre-registered public Client IDs for hosted MCP servers that do not offer CIMD or DCR.
            "NOTION_MCP_CLIENT_ID" to ("notionMcpClientId" to "NOTION_MCP_CLIENT_ID"),
            "LINEAR_MCP_CLIENT_ID" to ("linearMcpClientId" to "LINEAR_MCP_CLIENT_ID"),
            "OAUTH_APP_LINK_HOST" to ("oauthAppLinkHost" to "OAUTH_APP_LINK_HOST"),
        ).forEach { (field, source) ->
            buildConfigField("String", field, "\"" + oauthPublicValue(source.first, source.second) + "\"")
        }
        // Manifest needs a syntactically valid host even when none is configured; the reserved
        // ".invalid" TLD can never match a real link.
        manifestPlaceholders["oauthAppLinkHost"] =
            oauthPublicValue("oauthAppLinkHost", "OAUTH_APP_LINK_HOST").ifBlank { "airi-oauth.invalid" }


        // Native (llama.cpp + JNI bridge) is built from source — see
        // app/src/main/cpp/CMakeLists.txt. No prebuilt .so is shipped; if
        // libairi_native.so ever appears in jniLibs/ it would shadow the
        // freshly compiled one, so the directory MUST stay empty of that name.
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += listOf(
                    "-DANDROID_TOOLCHAIN=clang",
                    "-DANDROID_STL=c++_shared",
                    "-DCMAKE_BUILD_TYPE=Release"
                )
            }
        }
    }

    // ── Release signing config ────────────────────────────────────────────────
    // Reads from environment variables injected by CI (GitHub Actions secrets)
    // or a local ~/.gradle/gradle.properties override. When the vars are absent
    // (e.g. a dev machine without the keystore) the signing block is skipped and
    // Gradle produces an unsigned APK — suitable for local debug use only.
    //
    // Required CI secrets:
    //   KEYSTORE_BASE64  — base64 of release.jks  (keytool RSA-4096, 10000-day)
    //   STORE_PASSWORD   — keystore store password
    //   KEY_ALIAS        — key alias (e.g. "airi")
    //   KEY_PASSWORD     — key password
    signingConfigs {
        val keystoreB64    = System.getenv("KEYSTORE_BASE64").orEmpty()
        val storePassword  = System.getenv("STORE_PASSWORD").orEmpty()
        val keyAlias       = System.getenv("KEY_ALIAS").orEmpty()
        val keyPassword    = System.getenv("KEY_PASSWORD").orEmpty()

        if (keystoreB64.isNotBlank() && storePassword.isNotBlank()
                && keyAlias.isNotBlank() && keyPassword.isNotBlank()) {
            create("release") {
                val ksFile = rootProject.file("release.keystore")
                ksFile.writeBytes(Base64.getDecoder().decode(keystoreB64))
                storeFile      = ksFile
                this.storePassword = storePassword
                this.keyAlias      = keyAlias
                this.keyPassword   = keyPassword
            }
        }
    }

    sourceSets.getByName("main").java.srcDir(
        if (sherpaAars.isEmpty()) "src/nosherpa/java" else "src/sherpa/java"
    )

    bundle {
        language {
            enableSplit = false
        }
    }

    buildTypes {
        release {
            // R8 full-mode: dead-code elimination, shrinking, obfuscation.
            // Cuts APK size and removes unreachable dead paths (e.g. BrainManager).
            isMinifyEnabled   = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Apply signing config when keystore env vars are present (CI / release engineer).
            // Absent → unsigned APK (local dev / fork builds with no secrets).
            signingConfigs.findByName("release")?.let { signingConfig = it }
            // Keep full native symbols for the release symbol archive. Without
            // this, llama.cpp/JNI tombstones lose file/line information.
            ndk {
                debugSymbolLevel = "FULL"
            }

            // Crashlytics mapping file upload is controlled via the
            // com.google.firebase.crashlytics Gradle plugin at task execution time.
            // The firebaseCrashlytics {} DSL block requires the plugin classpath
            // to be fully resolved at script compile time — omit it here and let
            // the plugin defaults apply (upload enabled for release, disabled for debug).
        }
        debug {
            // Keep debug builds unminified for readable stack traces.
            isMinifyEnabled = false

            // Audit 8.10: the debug ABI is selectable. Use -PabiMode=emulator
            // (x86_64), -PabiMode=device (arm64-v8a) or -PabiMode=all. Default:
            // x86_64 on CI (emulator instrumentation), arm64-v8a locally so that
            // installDebug works on a real phone. Cleared first so the artifact is
            // exactly the chosen ABI rather than an accidental fat APK.
            ndk {
                abiFilters.clear()
                abiFilters.addAll(airiDebugAbis)
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/DebugProbesKt.bin"
        }
    }

    // Build native sources from CMakeLists.txt in src/main/cpp/. Requires
    // Android NDK r25c (25.2.9519653) — declared via `ndkVersion` above.
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core-domain"))
    baselineProfile(project(":baselineprofile"))

    // Core Android
    implementation(libs.androidx.core.ktx)
    // Installs an embedded baseline profile when a release profile is present;
    // the runtime initializer is safe for debug/emulator variants.
    implementation(libs.androidx.profileinstaller)

    // Testing
    testImplementation(libs.junit)
    // Voice policy/transport tests use kotlin.test annotations and assertions.
    // Keep this explicit instead of relying on an incidental transitive classpath.
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    // Android framework org.json methods are stubs in local JVM tests.
    // Use the JVM implementation so manifest round-trip tests execute real JSON.
    testImplementation(libs.json.jvm)
    // AndroidX Test 1.7.x is the stable line for current Android releases,
    // including API 35. The older 1.5.x runner crashed before discovering
    // instrumentation tests on the API 35 emulator.
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation("androidx.room:room-testing:${libs.versions.room.get()}")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    // Keep the core Compose semantics matcher API explicit for instrumented tests.
    // ui-test-junit4 supplies the JUnit rule, while ui-test owns onAllNodes and matchers.
    androidTestImplementation("androidx.compose.ui:ui-test")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // Audit 5.11: debug-only frame-jank logging (see src/debug/.../JankMonitor.kt)
    debugImplementation("androidx.metrics:metrics-performance:1.0.0-beta01")

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.activity.compose)
    implementation("androidx.compose.ui:ui-text-google-fonts")
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Lifecycle
    implementation(libs.androidx.lifecycle.runtime.ktx)
    // lifecycle-runtime-compose provides LocalLifecycleOwner for Compose DisposableEffect.
    // Declared in the version catalog so the lifecycle version is centrally pinned.
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.paging)
    ksp(libs.androidx.room.compiler)
    // AgentRunDao exposes PagingSource and the trace UI collects PagingData.
    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)
    // CameraX is the in-app capture path used by ChatScreen; the external camera
    // intent remains the explicit fallback on devices where CameraX cannot start.
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    // Networking
    implementation(libs.okhttp)
    // Unpacks the .tar.bz2 local voice model.
    implementation(libs.commons.compress)
    if (sherpaAars.isNotEmpty()) implementation(files(sherpaAars))
    implementation(libs.gson)

    // Firebase BOM — pins all Firebase / Crashlytics library versions together.
    // Crashlytics auto-collection is DISABLED via manifest meta-data
    // (firebase_crashlytics_collection_enabled = false) and enabled at runtime
    // only after the user grants telemetry consent in OnboardingScreen.
    implementation(platform(libs.firebase.bom))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-functions")
    // P3 Broker: App Check (Play Integrity) is the app/device-authenticity layer, independent of Auth.
    implementation("com.google.firebase:firebase-appcheck-playintegrity")
    // P3 Broker: HPKE (RFC 9180) to open the server-sealed token result with a one-time device key.
    implementation(libs.tink.android)
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-analytics")

    // Crashlytics — production crash and non-fatal error reporting.
    // NDK variant adds native (C++) crash symbolication for llama.cpp crashes.
    implementation("com.google.firebase:firebase-crashlytics")
    implementation("com.google.firebase:firebase-crashlytics-ndk")

    // Play Integrity API — verifies APK authenticity and device integrity.
    // Used by PlayIntegrityVerifier.kt at startup + before high-trust actions.
    implementation(libs.play.integrity)

    // Coroutines bridge for Firebase/Play-Services Tasks (.await() extension)
    implementation(libs.kotlinx.coroutines.play.services)

    // Biometric auth (BiometricPrompt)
    implementation(libs.androidx.biometric)

    // Google Identity: Credential Manager authenticates the app identity;
    // AuthorizationClient remains separate for per-surface Workspace consent.
    implementation(libs.play.services.auth)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    // On-device Latin OCR for PDF/image attachments; no network call is required.
    implementation(libs.mlkit.text.recognition)
    // Arabic OCR fallback; language data is bundled under assets/tessdata.
    implementation(libs.tesseract4android)

    // Secure Storage (EncryptedSharedPreferences)
    implementation(libs.androidx.security.crypto)

    // WorkManager (background agent)
    implementation(libs.androidx.work.runtime.ktx)

    // Google Play Billing
    implementation(libs.billing)

    // ── Voice (fully offline, no Google APIs) ────────────────────────────
    // Vosk = on-device speech-to-text (Apache 2.0). Models are NOT shipped
    // in the APK; the in-app downloader (VoskModelManager) fetches a chosen
    // Vosk model zip into internal storage, verifies SHA-256 (when known),
    // and extracts it. See VoskModelManager.kt + VoiceSettingsScreen.kt.
    implementation(libs.voskAndroid)

    // ── Image loading (chat attachment thumbnails) ───────────────────────
    // Coil is the Compose-native image loader (Apache-2.0). Used by the
    // chat screen to render the attachment preview chip and the in-bubble
    // image thumbnail. It decodes off the main thread, has built-in
    // memory + disk caching, and degrades gracefully (no crash) when an
    // image cannot be opened. See gradle/libs.versions.toml for version.
    implementation(libs.coil.compose)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    // Accompanist permissions — runtime permission helpers for Compose (OnboardingScreen).
    // Version 0.32.0 is compatible with Compose BOM 2023.10.01 (Compose 1.5.x).
    implementation(libs.accompanist.permissions)

    // Picovoice Porcupine = on-device wake-word ("Hey AIRI"). Requires
    // (a) a Picovoice AccessKey supplied at runtime via encrypted Settings and
    // (b) a custom .ppn keyword file dropped at:
    //         app/src/main/res/raw/hey_airi.ppn      (preferred)
    //     or  app/src/main/assets/voice/hey_airi.ppn (fallback)
    // When either is missing the wake-word service exits cleanly and the
    // UI shows the user how to enable it. See PorcupineEngine.kt.
    implementation(libs.porcupineAndroid)

    // ── TensorFlow Lite (OpenWakeWord — P0-V2) ───────────────────────────
    // TFLite runtime for OpenWakeWord on-device wake-word inference.
    // OpenWakeWord is Apache 2.0 — no account or API key required.
    // The model asset (hey_airi.tflite ~6MB) is extracted from
    // app/src/main/assets/voice/hey_airi.tflite by OpenWakeWordEngine.kt.
    // When the asset is absent the engine returns ready=false and the
    // existing Porcupine path is used as a fallback. See HotwordService.kt.
    implementation(libs.tensorflow.lite)
    implementation(libs.tensorflow.lite.support)
}

// Performance verification belongs in device benchmarks and CI test reports.
// Do not synthesize performance success from fixed values in the build script.

// ─────────────────────────────────────────────────────────────────────────
// Native-library verification is bound to the APK of each assembled variant.
// This catches missing JNI output without making a Release build depend on a
// Debug artifact that is not part of that build.
// ─────────────────────────────────────────────────────────────────────────
fun registerNativeApkVerification(variant: String) {
    val taskName = "airiVerifyNativeIn${variant.replaceFirstChar { it.titlecase() }}Apk"
    tasks.register(taskName) {
        group = "verification"
        val abi = if (variant.equals("debug", ignoreCase = true)) airiDebugAbis.first() else "arm64-v8a"
        description = "Asserts lib/$abi/libairi_native.so is present in the $variant APK."
        doLast {
            val apkDir = layout.buildDirectory.dir("outputs/apk/$variant").get().asFile
            val apk = apkDir.listFiles { file -> file.extension == "apk" }
                ?.maxByOrNull { it.lastModified() }
                ?: error("AIRI_VERIFY_NATIVE: no $variant APK found at ${apkDir.absolutePath}")
            val target = "lib/$abi/libairi_native.so"
            ZipFile(apk).use { archive ->
                val entry = archive.getEntry(target)
                    ?: error("AIRI_VERIFY_NATIVE: $target is absent from ${apk.name}")
                check(entry.size >= 1_000_000) {
                    "AIRI_VERIFY_NATIVE: $target is unexpectedly small (${entry.size} bytes)"
                }
                println("AIRI_VERIFY_NATIVE: $variant APK contains $target (${entry.size} bytes)")
            }
        }
    }
}

// Localization guard: fails on new hard-coded Compose text, accessibility
// descriptions, Snackbar messages, or Toast messages in ui/ (legacy literals
// are frozen in a reviewed baseline).
tasks.register<Exec>("airiUiHardcodedTextLint") {
    group = "verification"
    description = "Fails when ui/ gains a hard-coded user-facing literal beyond its localization baseline."
    workingDir = rootProject.projectDir
    commandLine("python3", "-I", "scripts/airi_ui_hardcoded_text_lint.py")
}

registerNativeApkVerification("debug")
registerNativeApkVerification("release")

afterEvaluate {
    tasks.named("assembleDebug").configure {
        finalizedBy("airiVerifyNativeInDebugApk")
    }
    tasks.named("assembleRelease").configure {
        finalizedBy("airiVerifyNativeInReleaseApk")
    }
}
