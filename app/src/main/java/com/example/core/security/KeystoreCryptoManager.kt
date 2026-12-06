package com.example.core.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.net.URI
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM manager for locally stored user API keys.
 *
 * Security disclosure: Encrypting secrets with Android Keystore protects credentials at rest
 * against casual file extraction, but no secret embedded or stored on an end-user mobile device
 * is completely immune on a rooted or compromised device. Server-side credentials should stay
 * behind a user-controlled backend proxy in production.
 */
class KeystoreCryptoManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            if (existing != null) return existing.secretKey

            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            keyGenerator.generateKey()
        } catch (e: Exception) {
            val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true) ||
                Build.HARDWARE.equals("robolectric", ignoreCase = true)
            if (!isRobolectric) throw e
            robolectricFallbackKeys.getOrPut(KEY_ALIAS) {
                KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            }
        }
    }

    fun saveSecret(slot: String, plaintext: String): Boolean {
        if (slot.isBlank()) return false
        if (plaintext.isBlank()) {
            clearSecret(slot)
            return true
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            cipher.updateAAD(slot.toByteArray(Charsets.UTF_8))
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val combined = "$FORMAT_V2_PREFIX${Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)}"
            prefs.edit().putString(slot, combined).commit()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to encrypt secret for slot=$slot", e)
            false
        }
    }

    fun readSecret(slot: String): String? {
        if (slot.isBlank()) return null
        val encoded = prefs.getString(slot, null) ?: return null
        return try {
            val isV2 = encoded.startsWith(FORMAT_V2_PREFIX)
            val payload = if (isV2) encoded.removePrefix(FORMAT_V2_PREFIX) else encoded
            val bytes = Base64.decode(payload, Base64.NO_WRAP)
            if (bytes.size <= GCM_IV_LENGTH) return null
            val iv = bytes.copyOfRange(0, GCM_IV_LENGTH)
            val cipherText = bytes.copyOfRange(GCM_IV_LENGTH, bytes.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            if (isV2) {
                cipher.updateAAD(slot.toByteArray(Charsets.UTF_8))
            }
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt secret for slot=$slot", e)
            null
        }
    }

    fun hasSecret(slot: String): Boolean =
        slot.isNotBlank() && !prefs.getString(slot, null).isNullOrBlank()

    fun getMaskedPreview(slot: String): String {
        val raw = readSecret(slot) ?: return "Not configured"
        return maskSecret(raw)
    }

    fun clearSecret(slot: String) {
        if (slot.isBlank()) return
        prefs.edit().remove(slot).commit()
    }

    companion object {
        private const val TAG = "KeystoreCrypto"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "pda_local_secrets_aes_key"
        private const val PREFS_NAME = "pda_encrypted_secrets"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_V2_PREFIX = "v2:"
        private const val GCM_IV_LENGTH = 12
        private val robolectricFallbackKeys = ConcurrentHashMap<String, SecretKey>()

        const val SLOT_TAVILY_API_KEY = "tavily_api_key"
        const val SLOT_GOOGLE_CSE_KEY = "google_cse_api_key"
        const val SLOT_GOOGLE_CSE_CX = "google_cse_cx"
        const val SLOT_HUGGINGFACE_TOKEN = "huggingface_download_token"

        fun providerSlot(providerId: Long): String = "ai_provider_secret_$providerId"
        fun integrationSlot(integrationId: Long): String = "external_integration_secret_$integrationId"
        fun googleAccountSlot(accountKey: String): String =
            "google_ws_acct_${accountKey.trim().lowercase().replace(Regex("[^a-z0-9_@.-]"), "_")}"
        fun backupPassphraseSlot(): String = "pda_scheduled_backup_passphrase"

        fun maskSecret(secret: String): String {
            val trimmed = secret.trim()
            if (trimmed.isEmpty()) return "Not configured"
            if (trimmed.length <= 6) return "••••••"
            return "••••••${trimmed.takeLast(4)}"
        }

        fun validateHttpsEndpoint(rawUrl: String): Result<String> {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Endpoint URL cannot be empty."))
            val uri = runCatching { URI(trimmed) }.getOrNull()
                ?: return Result.failure(IllegalArgumentException("Malformed URL."))
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host?.lowercase().orEmpty()
            if (host.isBlank()) {
                return Result.failure(IllegalArgumentException("URL must include a valid host."))
            }
            val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
            if (scheme != "https" && !(scheme == "http" && isLoopback)) {
                return Result.failure(
                    IllegalArgumentException("Remote endpoints must use HTTPS for transport security.")
                )
            }
            return Result.success(trimmed.trimEnd('/'))
        }
    }
}
