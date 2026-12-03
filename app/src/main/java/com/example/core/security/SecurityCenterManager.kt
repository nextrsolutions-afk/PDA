package com.example.core.security

import android.content.Context
import android.os.Build
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

enum class SecurityScope(val title: String, val description: String) {
    CODE_A(
        title = "Code A — Personal Identity & Personality Access",
        description = "Protects your personal profile, persona/memories access, and identity records."
    ),
    CODE_B(
        title = "Code B — Sensitive Operations Access",
        description = "Protects AI API management, Keystore keys, security settings, and sensitive operations."
    )
}

data class SecurityCenterSnapshot(
    val codeAConfigured: Boolean = false,
    val codeBConfigured: Boolean = false,
    val recoveryCodeConfigured: Boolean = false,
    val biometricEnabled: Boolean = false,
    val biometricHardwareAvailable: Boolean = false,
    val codeALockedUntilMillis: Long = 0L,
    val codeBLockedUntilMillis: Long = 0L,
    val ordinaryAuthValidUntilMillis: Long = 0L,
    val codeBSessionUnlocked: Boolean = false,
    val codeASessionUnlocked: Boolean = false
)

sealed interface SecurityVerifyOutcome {
    data object Verified : SecurityVerifyOutcome
    data class InvalidCode(val attemptsRemaining: Int) : SecurityVerifyOutcome
    data class LockedOut(val remainingSeconds: Long) : SecurityVerifyOutcome
    data class Error(val message: String) : SecurityVerifyOutcome
}

data class SecuritySetupResult(
    val success: Boolean,
    val message: String,
    val generatedRecoveryCodeOnce: String? = null
)

/**
 * Centralized Owner Authority & Security Center.
 *
 * Security invariants:
 * - Code A, Code B, and the one-time offline recovery code are NEVER stored in plaintext, DataStore, Room, or JSON backups.
 * - All verification secrets are stored solely as salted PBKDF2-HMAC-SHA256 digests (120,000 iterations) inside
 *   KeystoreCryptoManager's private encrypted store.
 * - Provides escalating rate-limited lockouts, offline one-time recovery rotation, and FragmentActivity BiometricPrompt support.
 */
class SecurityCenterManager(
    context: Context,
    private val keystoreCrypto: KeystoreCryptoManager
) {
    private val appContext = context.applicationContext
    private val random = SecureRandom()

    private val _snapshot = MutableStateFlow(SecurityCenterSnapshot())
    val snapshot: StateFlow<SecurityCenterSnapshot> = _snapshot.asStateFlow()

    init {
        refreshSnapshot()
    }

    fun refreshSnapshot() {
        val biometricAvail = isBiometricHardwareReady()
        val bioEnabled = keystoreCrypto.readSecret(SLOT_BIOMETRIC_ENABLED) == "true"
        val codeALock = keystoreCrypto.readSecret(SLOT_CODE_A_LOCK_UNTIL)?.toLongOrNull() ?: 0L
        val codeBLock = keystoreCrypto.readSecret(SLOT_CODE_B_LOCK_UNTIL)?.toLongOrNull() ?: 0L
        val ordinaryUntil = keystoreCrypto.readSecret(SLOT_ORDINARY_AUTH_UNTIL)?.toLongOrNull() ?: 0L
        _snapshot.update { cur ->
            cur.copy(
                codeAConfigured = keystoreCrypto.hasSecret(SLOT_CODE_A_HASH),
                codeBConfigured = keystoreCrypto.hasSecret(SLOT_CODE_B_HASH),
                recoveryCodeConfigured = keystoreCrypto.hasSecret(SLOT_RECOVERY_HASH),
                biometricEnabled = bioEnabled && biometricAvail,
                biometricHardwareAvailable = biometricAvail,
                codeALockedUntilMillis = codeALock,
                codeBLockedUntilMillis = codeBLock,
                ordinaryAuthValidUntilMillis = ordinaryUntil
            )
        }
    }

    fun isScopeConfigured(scope: SecurityScope): Boolean = when (scope) {
        SecurityScope.CODE_A -> keystoreCrypto.hasSecret(SLOT_CODE_A_HASH)
        SecurityScope.CODE_B -> keystoreCrypto.hasSecret(SLOT_CODE_B_HASH)
    }

    fun isScopeUnlockedInSession(scope: SecurityScope): Boolean {
        if (!isScopeConfigured(scope)) return true
        return when (scope) {
            SecurityScope.CODE_A -> _snapshot.value.codeASessionUnlocked
            SecurityScope.CODE_B -> _snapshot.value.codeBSessionUnlocked
        }
    }

    fun isOrdinarySettingsAuthorizedNow(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val until = keystoreCrypto.readSecret(SLOT_ORDINARY_AUTH_UNTIL)?.toLongOrNull() ?: 0L
        return until > nowMillis
    }

    fun markOrdinarySettingsAuthorized(durationMillis: Long = 10 * 60 * 1000L) {
        val until = System.currentTimeMillis() + durationMillis
        keystoreCrypto.saveSecret(SLOT_ORDINARY_AUTH_UNTIL, until.toString())
        refreshSnapshot()
    }

    fun lockAllSessions() {
        keystoreCrypto.clearSecret(SLOT_ORDINARY_AUTH_UNTIL)
        _snapshot.update {
            it.copy(
                codeASessionUnlocked = false,
                codeBSessionUnlocked = false,
                ordinaryAuthValidUntilMillis = 0L
            )
        }
    }

    fun setBiometricEnabled(enabled: Boolean): Result<Boolean> {
        if (enabled && !isBiometricHardwareReady()) {
            return Result.failure(IllegalStateException("No enrolled biometric credential or hardware is available on this device."))
        }
        keystoreCrypto.saveSecret(SLOT_BIOMETRIC_ENABLED, if (enabled) "true" else "false")
        refreshSnapshot()
        return Result.success(enabled)
    }

    fun isBiometricHardwareReady(): Boolean {
        return runCatching {
            val bm = BiometricManager.from(appContext)
            val res = bm.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
            )
            res == BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
    }

    /**
     * Configure or change Code A / Code B manually.
     * If a code already exists for [scope], [currentCode] MUST verify first.
     * Generates a one-time offline recovery code on initial setup if none exists yet.
     */
    fun setOrChangeCode(
        scope: SecurityScope,
        newCode: String,
        currentCode: String = ""
    ): SecuritySetupResult {
        val cleanNew = newCode.trim()
        if (cleanNew.length < MIN_CODE_LENGTH) {
            return SecuritySetupResult(false, "Security code must be at least $MIN_CODE_LENGTH characters.")
        }
        if (cleanNew.length > MAX_CODE_LENGTH) {
            return SecuritySetupResult(false, "Security code must be $MAX_CODE_LENGTH characters or fewer.")
        }

        if (isScopeConfigured(scope)) {
            when (val check = verifyCode(scope, currentCode)) {
                is SecurityVerifyOutcome.Verified -> Unit
                is SecurityVerifyOutcome.InvalidCode ->
                    return SecuritySetupResult(false, "Current ${scope.name} code is incorrect (${check.attemptsRemaining} attempts left).")
                is SecurityVerifyOutcome.LockedOut ->
                    return SecuritySetupResult(false, "Locked out. Try again in ${check.remainingSeconds}s.")
                is SecurityVerifyOutcome.Error ->
                    return SecuritySetupResult(false, check.message)
            }
        }

        val otherScope = if (scope == SecurityScope.CODE_A) SecurityScope.CODE_B else SecurityScope.CODE_A
        if (isScopeConfigured(otherScope) && verifyHash(slotHashFor(otherScope), cleanNew)) {
            return SecuritySetupResult(
                false,
                "Code A and Code B must be independent and distinct from each other."
            )
        }

        val encoded = hashSecretWithRandomSalt(cleanNew)
        val saved = keystoreCrypto.saveSecret(slotHashFor(scope), encoded)
        if (!saved) {
            return SecuritySetupResult(false, "Unable to store encrypted hash in Android Keystore.")
        }
        clearFailures(scope)

        var recoveryOnce: String? = null
        if (!keystoreCrypto.hasSecret(SLOT_RECOVERY_HASH)) {
            val freshRecovery = generateOfflineRecoveryCode()
            val recHash = hashSecretWithRandomSalt(normalizeRecoveryCode(freshRecovery))
            if (keystoreCrypto.saveSecret(SLOT_RECOVERY_HASH, recHash)) {
                recoveryOnce = freshRecovery
            }
        }

        _snapshot.update { cur ->
            when (scope) {
                SecurityScope.CODE_A -> cur.copy(codeASessionUnlocked = true)
                SecurityScope.CODE_B -> cur.copy(codeBSessionUnlocked = true)
            }
        }
        refreshSnapshot()
        return SecuritySetupResult(
            success = true,
            message = "${scope.title} updated successfully.",
            generatedRecoveryCodeOnce = recoveryOnce
        )
    }

    fun removeCode(scope: SecurityScope, currentCode: String): SecuritySetupResult {
        if (!isScopeConfigured(scope)) {
            return SecuritySetupResult(true, "${scope.title} is not configured.")
        }
        return when (val check = verifyCode(scope, currentCode)) {
            is SecurityVerifyOutcome.Verified -> {
                keystoreCrypto.clearSecret(slotHashFor(scope))
                clearFailures(scope)
                _snapshot.update { cur ->
                    when (scope) {
                        SecurityScope.CODE_A -> cur.copy(codeASessionUnlocked = false)
                        SecurityScope.CODE_B -> cur.copy(codeBSessionUnlocked = false)
                    }
                }
                refreshSnapshot()
                SecuritySetupResult(true, "${scope.title} removed.")
            }
            is SecurityVerifyOutcome.InvalidCode ->
                SecuritySetupResult(false, "Incorrect code (${check.attemptsRemaining} attempts left).")
            is SecurityVerifyOutcome.LockedOut ->
                SecuritySetupResult(false, "Locked out. Try again in ${check.remainingSeconds}s.")
            is SecurityVerifyOutcome.Error ->
                SecuritySetupResult(false, check.message)
        }
    }

    fun regenerateRecoveryCode(currentCodeBOrA: String): SecuritySetupResult {
        val verifyScope = when {
            isScopeConfigured(SecurityScope.CODE_B) -> SecurityScope.CODE_B
            isScopeConfigured(SecurityScope.CODE_A) -> SecurityScope.CODE_A
            else -> return SecuritySetupResult(false, "Configure Code A or Code B before generating a recovery code.")
        }
        when (val check = verifyCode(verifyScope, currentCodeBOrA)) {
            is SecurityVerifyOutcome.Verified -> Unit
            is SecurityVerifyOutcome.InvalidCode ->
                return SecuritySetupResult(false, "Verification failed (${check.attemptsRemaining} attempts left).")
            is SecurityVerifyOutcome.LockedOut ->
                return SecuritySetupResult(false, "Locked out for ${check.remainingSeconds}s.")
            is SecurityVerifyOutcome.Error ->
                return SecuritySetupResult(false, check.message)
        }
        val freshRecovery = generateOfflineRecoveryCode()
        keystoreCrypto.saveSecret(SLOT_RECOVERY_HASH, hashSecretWithRandomSalt(normalizeRecoveryCode(freshRecovery)))
        refreshSnapshot()
        return SecuritySetupResult(
            success = true,
            message = "Generated new one-time offline recovery code. Store it safely offline.",
            generatedRecoveryCodeOnce = freshRecovery
        )
    }

    /**
     * Offline recovery using the one-time recovery code. Consumes the old recovery code,
     * sets the replacement code for [scope], and rotates a fresh one-time recovery code.
     */
    fun recoverAndResetCode(
        recoveryCodeInput: String,
        scope: SecurityScope,
        newCode: String
    ): SecuritySetupResult {
        if (!keystoreCrypto.hasSecret(SLOT_RECOVERY_HASH)) {
            return SecuritySetupResult(false, "No offline recovery code is registered.")
        }
        val lockUntil = keystoreCrypto.readSecret(SLOT_RECOVERY_LOCK_UNTIL)?.toLongOrNull() ?: 0L
        val now = System.currentTimeMillis()
        if (lockUntil > now) {
            val secs = ((lockUntil - now) / 1000L).coerceAtLeast(1L)
            return SecuritySetupResult(false, "Recovery temporarily locked for ${secs}s due to repeated failures.")
        }

        val cleanNew = newCode.trim()
        if (cleanNew.length < MIN_CODE_LENGTH || cleanNew.length > MAX_CODE_LENGTH) {
            return SecuritySetupResult(false, "New code must be $MIN_CODE_LENGTH–$MAX_CODE_LENGTH characters.")
        }
        val normalizedRecovery = normalizeRecoveryCode(recoveryCodeInput)
        if (!verifyHash(SLOT_RECOVERY_HASH, normalizedRecovery)) {
            val fails = (keystoreCrypto.readSecret(SLOT_RECOVERY_FAILS)?.toIntOrNull() ?: 0) + 1
            keystoreCrypto.saveSecret(SLOT_RECOVERY_FAILS, fails.toString())
            if (fails >= MAX_ATTEMPTS_BEFORE_LOCKOUT) {
                val backoffMs = computeBackoffMillis(fails)
                keystoreCrypto.saveSecret(SLOT_RECOVERY_LOCK_UNTIL, (now + backoffMs).toString())
            }
            return SecuritySetupResult(false, "Invalid offline recovery code.")
        }

        val otherScope = if (scope == SecurityScope.CODE_A) SecurityScope.CODE_B else SecurityScope.CODE_A
        if (isScopeConfigured(otherScope) && verifyHash(slotHashFor(otherScope), cleanNew)) {
            return SecuritySetupResult(false, "Recovered code must remain distinct from the other security code.")
        }

        keystoreCrypto.saveSecret(slotHashFor(scope), hashSecretWithRandomSalt(cleanNew))
        clearFailures(scope)
        keystoreCrypto.clearSecret(SLOT_RECOVERY_FAILS)
        keystoreCrypto.clearSecret(SLOT_RECOVERY_LOCK_UNTIL)

        // One-time recovery code consumed -> rotate immediately so the old code cannot be reused.
        val nextRecovery = generateOfflineRecoveryCode()
        keystoreCrypto.saveSecret(SLOT_RECOVERY_HASH, hashSecretWithRandomSalt(normalizeRecoveryCode(nextRecovery)))
        _snapshot.update { cur ->
            when (scope) {
                SecurityScope.CODE_A -> cur.copy(codeASessionUnlocked = true)
                SecurityScope.CODE_B -> cur.copy(codeBSessionUnlocked = true)
            }
        }
        refreshSnapshot()
        return SecuritySetupResult(
            success = true,
            message = "${scope.title} reset via offline recovery. Save your rotated one-time recovery code.",
            generatedRecoveryCodeOnce = nextRecovery
        )
    }

    fun verifyCode(scope: SecurityScope, input: String, nowMillis: Long = System.currentTimeMillis()): SecurityVerifyOutcome {
        if (!isScopeConfigured(scope)) {
            return SecurityVerifyOutcome.Verified
        }
        val lockSlot = if (scope == SecurityScope.CODE_A) SLOT_CODE_A_LOCK_UNTIL else SLOT_CODE_B_LOCK_UNTIL
        val failSlot = if (scope == SecurityScope.CODE_A) SLOT_CODE_A_FAILS else SLOT_CODE_B_FAILS

        val lockedUntil = keystoreCrypto.readSecret(lockSlot)?.toLongOrNull() ?: 0L
        if (lockedUntil > nowMillis) {
            val remSec = ((lockedUntil - nowMillis) / 1000L).coerceAtLeast(1L)
            refreshSnapshot()
            return SecurityVerifyOutcome.LockedOut(remSec)
        }

        val clean = input.trim()
        if (clean.isEmpty()) {
            return SecurityVerifyOutcome.Error("Enter your ${scope.title}.")
        }
        return if (verifyHash(slotHashFor(scope), clean)) {
            clearFailures(scope)
            _snapshot.update { cur ->
                when (scope) {
                    SecurityScope.CODE_A -> cur.copy(codeASessionUnlocked = true)
                    SecurityScope.CODE_B -> cur.copy(codeBSessionUnlocked = true)
                }
            }
            refreshSnapshot()
            SecurityVerifyOutcome.Verified
        } else {
            val fails = (keystoreCrypto.readSecret(failSlot)?.toIntOrNull() ?: 0) + 1
            keystoreCrypto.saveSecret(failSlot, fails.toString())
            if (fails >= MAX_ATTEMPTS_BEFORE_LOCKOUT) {
                val backoffMs = computeBackoffMillis(fails)
                keystoreCrypto.saveSecret(lockSlot, (nowMillis + backoffMs).toString())
                refreshSnapshot()
                SecurityVerifyOutcome.LockedOut((backoffMs / 1000L).coerceAtLeast(1L))
            } else {
                refreshSnapshot()
                SecurityVerifyOutcome.InvalidCode((MAX_ATTEMPTS_BEFORE_LOCKOUT - fails).coerceAtLeast(0))
            }
        }
    }

    fun markScopeUnlockedByBiometric(scope: SecurityScope) {
        clearFailures(scope)
        _snapshot.update { cur ->
            when (scope) {
                SecurityScope.CODE_A -> cur.copy(codeASessionUnlocked = true)
                SecurityScope.CODE_B -> cur.copy(codeBSessionUnlocked = true)
            }
        }
        refreshSnapshot()
    }

    fun promptBiometric(
        activity: FragmentActivity,
        scope: SecurityScope,
        onVerified: () -> Unit,
        onErrorOrFallback: (String) -> Unit
    ) {
        if (!isBiometricHardwareReady() || !_snapshot.value.biometricEnabled) {
            onErrorOrFallback("Use ${scope.title} PIN/passphrase.")
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                markScopeUnlockedByBiometric(scope)
                onVerified()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                onErrorOrFallback(errString.toString())
            }
        }
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Verify Owner Authority")
            .setSubtitle(scope.title)
            .setNegativeButtonText("Use Security Code")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
            )
            .build()
        runCatching {
            BiometricPrompt(activity, executor, callback).authenticate(promptInfo)
        }.onFailure { err ->
            onErrorOrFallback(err.localizedMessage ?: "Biometric prompt unavailable.")
        }
    }

    private fun clearFailures(scope: SecurityScope) {
        val lockSlot = if (scope == SecurityScope.CODE_A) SLOT_CODE_A_LOCK_UNTIL else SLOT_CODE_B_LOCK_UNTIL
        val failSlot = if (scope == SecurityScope.CODE_A) SLOT_CODE_A_FAILS else SLOT_CODE_B_FAILS
        keystoreCrypto.clearSecret(lockSlot)
        keystoreCrypto.clearSecret(failSlot)
    }

    private fun computeBackoffMillis(failures: Int): Long {
        val tier = (failures - MAX_ATTEMPTS_BEFORE_LOCKOUT).coerceIn(0, 4)
        return (30_000L shl tier).coerceAtMost(600_000L)
    }

    private fun slotHashFor(scope: SecurityScope): String = when (scope) {
        SecurityScope.CODE_A -> SLOT_CODE_A_HASH
        SecurityScope.CODE_B -> SLOT_CODE_B_HASH
    }

    private fun hashSecretWithRandomSalt(secret: String): String {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val derived = derivePbkdf2(secret, salt, PBKDF2_ITERATIONS)
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val hashB64 = Base64.encodeToString(derived, Base64.NO_WRAP)
        return "v1:$PBKDF2_ITERATIONS:$saltB64:$hashB64"
    }

    private fun verifyHash(slot: String, candidate: String): Boolean {
        val stored = keystoreCrypto.readSecret(slot) ?: return false
        val parts = stored.split(':')
        if (parts.size != 4 || parts[0] != "v1") return false
        val iterations = parts[1].toIntOrNull() ?: return false
        val salt = runCatching { Base64.decode(parts[2], Base64.NO_WRAP) }.getOrNull() ?: return false
        val expected = runCatching { Base64.decode(parts[3], Base64.NO_WRAP) }.getOrNull() ?: return false
        val actual = derivePbkdf2(candidate, salt, iterations)
        return MessageDigest.isEqual(expected, actual)
    }

    private fun derivePbkdf2(secret: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, iterations, KEY_BITS)
        val algo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O || !Build.FINGERPRINT.equals("robolectric", true)) {
            "PBKDF2WithHmacSHA256"
        } else {
            "PBKDF2WithHmacSHA256"
        }
        val factory = SecretKeyFactory.getInstance(algo)
        return factory.generateSecret(spec).encoded
    }

    private fun generateOfflineRecoveryCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        fun group(len: Int): String = (1..len).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
        return "PDA-${group(4)}-${group(4)}-${group(4)}"
    }

    private fun normalizeRecoveryCode(raw: String): String =
        raw.trim().uppercase().replace(" ", "").replace("-", "")

    companion object {
        private const val PBKDF2_ITERATIONS = 120_000
        private const val KEY_BITS = 256
        private const val MIN_CODE_LENGTH = 4
        private const val MAX_CODE_LENGTH = 64
        private const val MAX_ATTEMPTS_BEFORE_LOCKOUT = 5

        private const val SLOT_CODE_A_HASH = "pda_sec_code_a_pbkdf2"
        private const val SLOT_CODE_B_HASH = "pda_sec_code_b_pbkdf2"
        private const val SLOT_RECOVERY_HASH = "pda_sec_recovery_pbkdf2"
        private const val SLOT_BIOMETRIC_ENABLED = "pda_sec_biometric_enabled"
        private const val SLOT_CODE_A_FAILS = "pda_sec_code_a_fails"
        private const val SLOT_CODE_B_FAILS = "pda_sec_code_b_fails"
        private const val SLOT_RECOVERY_FAILS = "pda_sec_recovery_fails"
        private const val SLOT_CODE_A_LOCK_UNTIL = "pda_sec_code_a_lock_until"
        private const val SLOT_CODE_B_LOCK_UNTIL = "pda_sec_code_b_lock_until"
        private const val SLOT_RECOVERY_LOCK_UNTIL = "pda_sec_recovery_lock_until"
        private const val SLOT_ORDINARY_AUTH_UNTIL = "pda_sec_ordinary_auth_until"

        val FORBIDDEN_SECURITY_SETTING_KEYS = setOf(
            "code_a", "code a", "code_b", "code b", "pin", "passcode", "security_code",
            "recovery_code", "recovery code", "api_key", "api key", "secret", "password"
        )

        fun isRestrictedSecurityKey(settingName: String): Boolean {
            val lower = settingName.trim().lowercase()
            return FORBIDDEN_SECURITY_SETTING_KEYS.any { lower.contains(it) }
        }

        fun containsSensitiveSecurityMaterial(text: String): Boolean {
            val lower = text.lowercase()
            return listOf(
                "pda_sec_code_",
                "pda_sec_recovery_",
                "ai_provider_secret_",
                "image_studio_api_key",
                "v1:120000:"
            ).any { lower.contains(it) }
        }
    }
}
