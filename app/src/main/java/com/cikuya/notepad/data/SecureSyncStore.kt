package com.cikuya.notepad.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SyncCredentials(
    val workerUrl: String,
    val syncKey: String,
    val autoSync: Boolean
)

/**
 * Stores Cloudflare Worker URL & Sync Key encrypted via Android Keystore (AES-256-GCM).
 * Works cleanly on Android 9+ including Amazon Fire OS (no Play Services dependency).
 * Excluded from Android auto-backup via backup_rules.xml and data_extraction_rules.xml.
 */
class SecureSyncStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    @Volatile
    private var cachedLoaded = false
    @Volatile
    private var cachedCredentials: SyncCredentials? = null

    val isConfigured: Boolean
        get() = getCredentials() != null

    var autoSync: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SYNC, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_SYNC, value).apply()
            cachedCredentials = cachedCredentials?.copy(autoSync = value)
        }

    fun saveCredentials(workerUrl: String, syncKey: String, autoSync: Boolean) {
        val cleanUrl = workerUrl.trim().trimEnd('/')
        val encryptedKey = encrypt(syncKey)
        prefs.edit()
            .putString(KEY_WORKER_URL, cleanUrl)
            .putString(KEY_SYNC_KEY_ENC, encryptedKey)
            .putBoolean(KEY_AUTO_SYNC, autoSync)
            .apply()
        cachedCredentials = SyncCredentials(cleanUrl, syncKey, autoSync)
        cachedLoaded = true
    }

    fun getCredentials(): SyncCredentials? {
        if (cachedLoaded) return cachedCredentials
        val url = prefs.getString(KEY_WORKER_URL, null)?.trim()?.trimEnd('/')
        val encKey = prefs.getString(KEY_SYNC_KEY_ENC, null)
        val result = if (url.isNullOrEmpty() || encKey.isNullOrEmpty()) {
            null
        } else {
            decrypt(encKey)?.takeIf { it.isNotEmpty() }?.let { key ->
                SyncCredentials(
                    workerUrl = url,
                    syncKey = key,
                    autoSync = prefs.getBoolean(KEY_AUTO_SYNC, true)
                )
            }
        }
        cachedCredentials = result
        cachedLoaded = true
        return result
    }

    fun clear() {
        prefs.edit()
            .remove(KEY_WORKER_URL)
            .remove(KEY_SYNC_KEY_ENC)
            .apply()
        cachedCredentials = null
        cachedLoaded = true
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val dataB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        return "$ivB64:$dataB64"
    }

    private fun decrypt(encoded: String): String? {
        return runCatching {
            val parts = encoded.split(':', limit = 2)
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "cikuya_notepad_sync_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val PREFS_NAME = "cikuya_notepad_sync_secure"
        private const val KEY_WORKER_URL = "worker_url"
        private const val KEY_SYNC_KEY_ENC = "sync_key_enc"
        private const val KEY_AUTO_SYNC = "auto_sync"
    }
}
