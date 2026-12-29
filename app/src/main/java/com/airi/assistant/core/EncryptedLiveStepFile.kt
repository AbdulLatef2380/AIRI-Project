package com.airi.assistant.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-GCM file holding the (already redacted) step details, outside of backups.
 * It never falls back to plain text: if encryption fails, nothing is written.
 */
class EncryptedLiveStepFile(context: Context) : LiveStepPersistence {
    private val file = File(context.noBackupFilesDir, "live_step_details.bin")

    override fun load(): Map<String, LiveStepDetail> {
        if (!file.exists()) return emptyMap()
        val bytes = file.readBytes()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_LENGTH))
        val array = JSONArray(String(cipher.doFinal(bytes, IV_LENGTH, bytes.size - IV_LENGTH), Charsets.UTF_8))
        val result = LinkedHashMap<String, LiveStepDetail>()
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            val inputs = item.getJSONObject("inputs")
            result[item.getString("key")] = LiveStepDetail(
                inputs = inputs.keys().asSequence().associateWith { inputs.getString(it) },
                output = item.getString("output"),
                narration = item.optionalString("narration"),
                before = item.optionalString("before"),
                after = item.optionalString("after"),
                label = item.optionalString("label"),
            )
        }
        return result
    }

    override fun save(entries: Map<String, LiveStepDetail>) {
        val array = JSONArray()
        entries.forEach { (entryKey, detail) ->
            array.put(
                JSONObject()
                    .put("key", entryKey)
                    .put("inputs", JSONObject(detail.inputs))
                    .put("output", detail.output)
                    .putOpt("narration", detail.narration)
                    .putOpt("before", detail.before)
                    .putOpt("after", detail.after)
                    .putOpt("label", detail.label),
            )
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.iv + cipher.doFinal(array.toString().toByteArray(Charsets.UTF_8))
        val temporary = File(file.path + ".tmp")
        temporary.writeBytes(encrypted)
        if (!temporary.renameTo(file)) {
            temporary.delete()
            throw java.io.IOException("Step details could not be saved")
        }
    }

    override fun delete() {
        File(file.path + ".tmp").delete()
        if (file.exists() && !file.delete()) throw java.io.IOException("Step details could not be deleted")
    }

    private fun JSONObject.optionalString(name: String): String? = if (has(name)) getString(name) else null

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "airi_live_steps_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
    }
}
