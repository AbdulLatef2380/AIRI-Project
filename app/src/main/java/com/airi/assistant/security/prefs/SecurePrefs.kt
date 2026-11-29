package com.airi.assistant.security.prefs

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.crypto.tink.Aead
import com.google.crypto.tink.DeterministicAead
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.daead.DeterministicAeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager

/**
 * Audit 2.2: single entry point for encrypted preference files.
 *
 * Each logical store `name` lives in `<name>_tink`. First open per store runs a one-time,
 * crash-safe migration from the legacy androidx.security-crypto file `<name>`:
 *   1. open the legacy file (read only) and decrypt every entry;
 *   2. write them all into the Tink file in one commit, together with a marker entry;
 *   3. only after the marker is committed, delete the legacy file.
 * If the process dies between 2 and 3 the marker already exists, so the next start just retries
 * step 3. If the legacy file cannot be read (corrupt/invalidated key) nothing can be recovered
 * anyway; the store starts empty and [Result.legacyUnreadable] is true.
 */
object SecurePrefs {
    private const val TAG = "SecurePrefs"
    private const val KEYSET_FILE = "airi_tink_keysets"
    private const val MASTER_URI = "android-keystore://airi_tink_master_v1"
    private const val MIGRATED_MARKER = "__airi_migrated_from_esp_v1"

    data class Result(val prefs: SharedPreferences, val migratedEntries: Int, val legacyUnreadable: Boolean)

    @Synchronized
    fun open(
        context: Context,
        name: String,
        openLegacy: (() -> SharedPreferences)? = null,
        isUnrecoverable: (Exception) -> Boolean = { false },
    ): Result {
        AeadConfig.register()
        DeterministicAeadConfig.register()
        val app = context.applicationContext
        val aead = keyset(app, "airi_aead_$name", com.google.crypto.tink.aead.AesGcmKeyManager.aes256GcmTemplate())
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        val daead = keyset(app, "airi_daead_$name", com.google.crypto.tink.daead.AesSivKeyManager.aes256SivTemplate())
            .getPrimitive(RegistryConfiguration.get(), DeterministicAead::class.java)
        val codec = TinkPrefsCodec(daead, aead, name)
        val store = TinkSharedPreferences(app.getSharedPreferences("${name}_tink", Context.MODE_PRIVATE), codec)

        var migrated = 0
        var unreadable = false
        val legacyExists = java.io.File(app.applicationInfo.dataDir, "shared_prefs/$name.xml").exists()
        if (legacyExists && openLegacy != null) {
            if (!store.getBoolean(MIGRATED_MARKER, false)) {
                try {
                    val legacy = openLegacy()
                    val entries = legacy.all
                    val ed = store.edit()
                    for ((k, v) in entries) {
                        when (v) {
                            is String -> ed.putString(k, v)
                            is Int -> ed.putInt(k, v)
                            is Long -> ed.putLong(k, v)
                            is Float -> ed.putFloat(k, v)
                            is Boolean -> ed.putBoolean(k, v)
                            is Set<*> -> ed.putStringSet(k, v.filterIsInstance<String>().toMutableSet())
                        }
                    }
                    ed.putBoolean(MIGRATED_MARKER, true)
                    check(ed.commit()) { "migration commit failed" }
                    migrated = entries.size
                    Log.i(TAG, "migrated $migrated entries for store '$name'")
                } catch (t: Exception) {
                    if (!isUnrecoverable(t)) {
                        // Transient (e.g. locked device): keep the legacy file, retry next start.
                        Log.e(TAG, "legacy open/migrate failed for '$name': ${t.javaClass.simpleName}")
                        throw t
                    }
                    // Corrupt file / permanently invalidated key: nothing is recoverable.
                    Log.e(TAG, "legacy store '$name' unreadable (${t.javaClass.simpleName}); starting empty")
                    unreadable = true
                    store.edit().putBoolean(MIGRATED_MARKER, true).commit()
                }
            }
            // Marker is durable here; removing the legacy file is now safe (and idempotent).
            app.deleteSharedPreferences(name)
        }
        return Result(store, migrated, unreadable)
    }

    private fun keyset(context: Context, keysetName: String, template: com.google.crypto.tink.KeyTemplate) =
        AndroidKeysetManager.Builder()
            .withSharedPref(context, keysetName, KEYSET_FILE)
            .withKeyTemplate(template)
            .withMasterKeyUri(MASTER_URI)
            .build()
            .keysetHandle

    private val UNRECOVERABLE = setOf(
        "AEADBadTagException", "BadPaddingException", "InvalidKeyException",
        "KeyPermanentlyInvalidatedException", "UnrecoverableKeyException", "InvalidProtocolBufferException",
    )

    /** True when [error] (or a cause) means stored ciphertext can never be decrypted again. */
    fun isUnrecoverable(error: Throwable): Boolean {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth++ < 8) {
            if (cur.javaClass.simpleName in UNRECOVERABLE) return true
            cur = cur.cause
        }
        return false
    }

    /**
     * Opens store [name], migrating from the legacy EncryptedSharedPreferences file of the same
     * name if one exists. This is the ONLY place that still touches androidx.security-crypto;
     * once every install has run the migration the dependency can be removed.
     */
    fun openMigrating(context: Context, name: String): Result = open(
        context = context,
        name = name,
        openLegacy = {
            val masterKey = androidx.security.crypto.MasterKey.Builder(context)
                .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                .build()
            androidx.security.crypto.EncryptedSharedPreferences.create(
                context,
                name,
                masterKey,
                androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        },
        isUnrecoverable = { isUnrecoverable(it) },
    )

    /** Deletes one store (its file and its keysets) so it can be rebuilt empty. Keeps the master key. */
    fun reset(context: Context, name: String) {
        val app = context.applicationContext
        app.deleteSharedPreferences("${name}_tink")
        app.getSharedPreferences(KEYSET_FILE, Context.MODE_PRIVATE).edit()
            .remove("airi_aead_$name").remove("airi_daead_$name").commit()
    }
}
