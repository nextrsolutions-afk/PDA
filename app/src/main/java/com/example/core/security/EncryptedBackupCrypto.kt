package com.example.core.security

import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class PdaEncryptedBackupEnvelope(
    val format: String = FORMAT_ID,
    val envelopeVersion: Int = ENVELOPE_VERSION,
    val schemaVersion: Int,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val kdf: String = KDF_ALGORITHM,
    val kdfIterations: Int = KDF_ITERATIONS,
    val saltBase64: String,
    val ivBase64: String,
    val cipherTextBase64: String,
    val payloadSha256Hex: String,
    val categoriesCsv: String = "",
    val plaintextBytes: Long = 0L
) {
    companion object {
        const val FORMAT_ID = "PDA_E2EE_BACKUP"
        const val ENVELOPE_VERSION = 1
        const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
        const val KDF_ITERATIONS = 120_000
    }
}

/**
 * Portable end-to-end backup encryption using user recovery passphrase -> PBKDF2-HMAC-SHA256 -> AES-256-GCM.
 * Recovery passphrase and derived AES keys are NEVER uploaded to Google Drive.
 */
object EncryptedBackupCrypto {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128

    fun encryptJsonPayload(
        plaintextJson: String,
        passphrase: String,
        schemaVersion: Int,
        categoriesCsv: String
    ): Result<String> = runCatching {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "Recovery passphrase must be at least $MIN_PASSPHRASE_LENGTH characters."
        }
        val plainBytes = plaintextJson.toByteArray(Charsets.UTF_8)
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val payloadSha = sha256Hex(plainBytes)

        val key = deriveAesKey(passphrase.toCharArray(), salt, PdaEncryptedBackupEnvelope.KDF_ITERATIONS)
        val aad = buildAad(
            envelopeVersion = PdaEncryptedBackupEnvelope.ENVELOPE_VERSION,
            schemaVersion = schemaVersion,
            payloadSha256Hex = payloadSha,
            categoriesCsv = categoriesCsv
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        val cipherBytes = cipher.doFinal(plainBytes)

        val envelope = PdaEncryptedBackupEnvelope(
            schemaVersion = schemaVersion,
            createdAtMillis = System.currentTimeMillis(),
            saltBase64 = Base64.encodeToString(salt, Base64.NO_WRAP),
            ivBase64 = Base64.encodeToString(iv, Base64.NO_WRAP),
            cipherTextBase64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP),
            payloadSha256Hex = payloadSha,
            categoriesCsv = categoriesCsv,
            plaintextBytes = plainBytes.size.toLong()
        )
        json.encodeToString(envelope)
    }

    fun inspectEnvelope(rawEnvelopeJson: String): Result<PdaEncryptedBackupEnvelope> = runCatching {
        require(rawEnvelopeJson.isNotBlank()) { "Backup envelope is empty." }
        val env = json.decodeFromString<PdaEncryptedBackupEnvelope>(rawEnvelopeJson)
        require(env.format == PdaEncryptedBackupEnvelope.FORMAT_ID) { "Not a valid PDA encrypted backup file." }
        require(env.envelopeVersion in 1..PdaEncryptedBackupEnvelope.ENVELOPE_VERSION) {
            "Unsupported encrypted backup envelope version ${env.envelopeVersion}."
        }
        require(env.kdfIterations in 10_000..1_000_000) { "Invalid backup KDF iteration count." }
        env
    }

    fun decryptJsonPayload(
        rawEnvelopeJson: String,
        passphrase: String
    ): Result<Pair<String, PdaEncryptedBackupEnvelope>> = runCatching {
        require(passphrase.isNotEmpty()) { "Recovery passphrase is required to decrypt this backup." }
        val env = inspectEnvelope(rawEnvelopeJson).getOrThrow()
        val salt = Base64.decode(env.saltBase64, Base64.DEFAULT)
        val iv = Base64.decode(env.ivBase64, Base64.DEFAULT)
        val cipherBytes = Base64.decode(env.cipherTextBase64, Base64.DEFAULT)
        require(salt.size == SALT_BYTES && iv.size == IV_BYTES && cipherBytes.isNotEmpty()) {
            "Encrypted backup header or ciphertext is corrupted."
        }

        val key = deriveAesKey(passphrase.toCharArray(), salt, env.kdfIterations)
        val aad = buildAad(
            envelopeVersion = env.envelopeVersion,
            schemaVersion = env.schemaVersion,
            payloadSha256Hex = env.payloadSha256Hex,
            categoriesCsv = env.categoriesCsv
        )
        val plainBytes = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(cipherBytes)
        } catch (_: AEADBadTagException) {
            throw SecurityException("Incorrect recovery passphrase or corrupted/tampered backup file.")
        }
        val actualSha = sha256Hex(plainBytes)
        if (!actualSha.equals(env.payloadSha256Hex, ignoreCase = true)) {
            throw SecurityException("Backup SHA-256 integrity verification failed; file may be tampered.")
        }
        String(plainBytes, Charsets.UTF_8) to env
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun deriveAesKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance(PdaEncryptedBackupEnvelope.KDF_ALGORITHM)
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            val keyBytes = factory.generateSecret(spec).encoded
            SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun buildAad(
        envelopeVersion: Int,
        schemaVersion: Int,
        payloadSha256Hex: String,
        categoriesCsv: String
    ): ByteArray =
        "PDA_E2EE_V$envelopeVersion|schema=$schemaVersion|sha=$payloadSha256Hex|cat=$categoriesCsv"
            .toByteArray(Charsets.UTF_8)

    const val MIN_PASSPHRASE_LENGTH = 8
}
