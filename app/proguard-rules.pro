# ── AIRI Production ProGuard / R8 Rules ──────────────────────────────────────
#
# IMPORTANT: The previous rule was:
#   -keep class com.airi.assistant.** { *; }
# This disabled ALL dead-code elimination for the entire app — defeating the
# purpose of R8. It has been replaced with targeted rules below.

# ── JNI bridge — must be kept or the native layer cannot call Kotlin ──────────
-keep class com.airi.assistant.ai.LlamaBridge { *; }
# Audit 8.10: the real JNI symbols are Java_com_airi_assistant_ai_LlamaNative_*; keep them
# explicitly instead of relying on proguard-android-optimize.txt's default native rule.
-keep class com.airi.assistant.ai.LlamaNative { native <methods>; }
-keep interface com.airi.assistant.ai.LlamaNative$ProgressCallback
-keepclassmembers interface com.airi.assistant.ai.LlamaNative$ProgressCallback {
    void onProgress(int);
}
-keepclassmembers class * {
    native <methods>;
}

# ── Room — entities and DAOs must survive shrinking ───────────────────────────
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep @androidx.room.Database class * { *; }
-keepclassmembers class * extends androidx.room.RoomDatabase { *; }

# ── Reflection metadata ──────────────────────────────────────────────────────
-keepattributes *Annotation*
-keepattributes Signature
-keepattributes InnerClasses
-keepattributes EnclosingMethod
-keep class kotlin.Metadata { *; }

# ── Coroutines ────────────────────────────────────────────────────────────────
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}

# Compose, Firebase, and Google Play services ship consumer rules. Keeping every
# class in these libraries prevents shrinking and substantially increases R8 memory use.

# ── WorkManager — worker classes instantiated by reflection ──────────────────
-keep class * extends androidx.work.Worker { *; }
-keep class * extends androidx.work.CoroutineWorker { *; }
-keep class * extends androidx.work.ListenableWorker { *; }

# ── Accessibility Service — must be kept for system to bind ──────────────────
-keep class com.airi.assistant.accessibility.service.AiriAccessibilityService { *; }

# ── Application entry points (Android framework reflection) ───────────────────
-keep class com.airi.assistant.app.AIRIApplication { *; }
-keep class * extends android.app.Activity { *; }
-keep class * extends android.app.Service { *; }
-keep class * extends android.content.BroadcastReceiver { *; }
-keep class * extends android.content.ContentProvider { *; }

# ── Voice / ONNX / Vosk ──────────────────────────────────────────────────────
-keep class org.vosk.** { *; }
-keep class ai.onnxruntime.** { *; }

# ── Porcupine / Picovoice ────────────────────────────────────────────────────
-keep class ai.picovoice.** { *; }
-keep class com.picovoice.** { *; }

# ── JSON parsing — field names accessed by reflection ────────────────────────
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
# Gson resolves generic arguments from the Signature attribute of anonymous
# TypeToken subclasses. R8 may otherwise remove those subclasses as unused,
# which makes Gson fail during class initialization with "TypeToken must be
# created with a type argument" in optimized builds.
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken { *; }
-keepattributes RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations
-keepattributes AnnotationDefault
-keep class com.airi.assistant.tools.ToolDefinition { *; }
# These stores deserialize concrete Kotlin data classes through Gson/TypeToken.
# Keep their JSON field names and constructors; keep the scope narrow so R8 can
# still remove unrelated application code.
-keep class com.airi.assistant.workspace.ProjectFileManager$ProjectFile { *; }
-keep class com.airi.assistant.workspace.ProjectFileEditRuntime$Proposal { *; }
-keep class com.airi.assistant.domain.customskill.** { *; }
-keep class com.airi.assistant.agent.durable.DurableTask { *; }
-keep class com.airi.assistant.knowledge.ProjectKnowledgeManager$KnowledgeChunk { *; }
-keep class com.airi.assistant.crash.CrashReportStore$CrashReport { *; }
-keep class com.airi.assistant.profile.UserPreferences { *; }
-keep class com.airi.assistant.ui.plan.PlanSnapshot { *; }

# JNA is used by Vosk's Android native bridge.  Its interfaces and callback
# signatures are discovered reflectively and must retain their members.
-keep class com.sun.jna.** { *; }
-keep class com.sun.jna.platform.** { *; }

# ── BuildConfig ───────────────────────────────────────────────────────────────
-keep class com.airi.assistant.BuildConfig { *; }

# ── Suppress noisy R8 notes for well-known libraries ─────────────────────────
-dontnote kotlinx.coroutines.**
-dontnote kotlin.reflect.**
-dontnote androidx.compose.**

# Vosk includes JNA for its native bridge. These AWT types are referenced only
# by JNA's optional desktop AWT bridge, which is unavailable and unused on Android.
-dontwarn java.awt.Component
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException
-dontwarn java.awt.Window

# Do not ship verbose diagnostic logs in production. Warning and error logs
# remain available for actionable failures, but values must still be sanitized
# at the call site (see the accessibility command bridge).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# sherpa-onnx JNI reads these classes and fields by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# Optional codecs referenced by commons-compress and not used here.
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
