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
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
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

@Serializable
data class SecurityAuditEntry(
    val timestampMillis: Long,
    val eventType: String,
    val scopeLabel: String,
    val detail: String
)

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
    val codeASessionUnlocked: Boolean = false,
    val codeAUnlockedAtMillis: Long = 0L,
    val codeBUnlockedAtMillis: Long = 0L,
    val sessionTtlMinutes: Int = (SecurityCenterManager.DEFAULT_SESSION_TTL_MS / 60_000L).toInt(),
    val auditEvents: List<SecurityAuditEntry> = emptyList()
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
 * - Fail-closed: if Code A or Code B is not configured yet, its session is NEVER considered unlocked
 *   and verifyCode() never auto-succeeds.
 * - Code A, Code B, and the one-time offline recovery code are NEVER stored in plaintext, DataStore, Room, or JSON backups.
 * - All verification secrets are stored solely as salted PBKDF2-HMAC-SHA256 digests (120,000 iterations) inside
 *   KeystoreCryptoManager's private encrypted store with immediate write+readback verification.
 * - Session unlocks automatically expire after [DEFAULT_SESSION_TTL_MS] inactivity/elapsed time or when the app
 *   moves to the background (except while Android's BiometricPrompt overlay is active).
 */
class SecurityCenterManager(
    context: Context,
    private val keystoreCrypto: KeystoreCryptoManager
) {
    private val appContext = context.applicationContext
    private val random = SecureRandom()
    private val auditJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Volatile
    private var biometricPromptInFlight: Boolean = false

    private val _snapshot = MutableStateFlow(SecurityCenterSnapshot())
    val snapshot: StateFlow<SecurityCenterSnapshot> = _snapshot.asStateFlow()

    init {
        refreshSnapshot()
    }

    fun isBiometricPromptInFlight(): Boolean = biometricPromptInFlight

    fun refreshSnapshot(nowMillis: Long = System.currentTimeMillis()) {
        val biometricAvail = isBiometricHardwareReady()
        val bioEnabled = keystoreCrypto.readSecret(SLOT_BIOMETRIC_ENABLED) == "true"
        val codeALock = keystoreCrypto.readSecret(SLOT_CODE_A_LOCK_UNTIL)?.toLongOrNull() ?: 0L
        val codeBLock = keystoreCrypto.readSecret(SLOT_CODE_B_LOCK_UNTIL)?.toLongOrNull() ?: 0L
        val rawOrdinaryUntil = keystoreCrypto.readSecret(SLOT_ORDINARY_AUTH_UNTIL)?.toLongOrNull() ?: 0L
        val ordinaryUntil = if (rawOrdinaryUntil > nowMillis) rawOrdinaryUntil else {
            if (rawOrdinaryUntil > 0L) keystoreCrypto.clearSecret(SLOT_ORDINARY_AUTH_UNTIL)
            0L
        }
        val codeAConf = keystoreCrypto.hasSecret(SLOT_CODE_A_HASH)
        val codeBConf = keystoreCrypto.hasSecret(SLOT_CODE_B_HASH)
        val cur = _snapshot.value

        val expiredA = cur.codeASessionUnlocked && (!codeAConf || isSessionExpired(cur.codeAUnlockedAtMillis, nowMillis))
        val expiredB = cur.codeBSessionUnlocked && (!codeBConf || isSessionExpired(cur.codeBUnlockedAtMillis, nowMillis))
        if (expiredA) {
            recordAuditEvent("SESSION_EXPIRED", SecurityScope.CODE_A.name, "Code A session expired after timeout.", nowMillis)
        }
        if (expiredB) {
            recordAuditEvent("SESSION_EXPIRED", SecurityScope.CODE_B.name, "Code B session expired after timeout.", nowMillis)
        }

        val auditList = loadAuditEvents()
        _snapshot.update { state ->
            val keepA = codeAConf && state.codeASessionUnlocked && !expiredA
            val keepB = codeBConf && state.codeBSessionUnlocked && !expiredB
            state.copy(
                codeAConfigured = codeAConf,
                codeBConfigured = codeBConf,
                recoveryCodeConfigured = keystoreCrypto.hasSecret(SLOT_RECOVERY_HASH),
                biometricEnabled = bioEnabled && biometricAvail,
                biometricHardwareAvailable = biometricAvail,
                codeALockedUntilMillis = codeALock,
                codeBLockedUntilMillis = codeBLock,
                ordinaryAuthValidUntilMillis = ordinaryUntil,
                codeASessionUnlocked = keepA,
                codeBSessionUnlocked = keepB,
                codeAUnlockedAtMillis = if (keepA) state.codeAUnlockedAtMillis else 0L,
                codeBUnlockedAtMillis = if (keepB) state.codeBUnlockedAtMillis else 0L,
                auditEvents = auditList
            )
        }
    }

    fun isScopeConfigured(scope: SecurityScope): Boolean = when (scope) {
        SecurityScope.CODE_A -> keystoreCrypto.hasSecret(SLOT_CODE_A_HASH)
        SecurityScope.CODE_B -> keystoreCrypto.hasSecret(SLOT_CODE_B_HASH)
    }

    fun isScopeUnlockedInSession(scope: SecurityScope, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (!isScopeConfigured(scope)) return false
        expireStaleSessionsIfNeeded(nowMillis)
        val snap = _snapshot.value
        return when (scope) {
            SecurityScope.CODE_A -> snap.codeASessionUnlocked && !isSessionExpired(snap.codeAUnlockedAtMillis, nowMillis)
            SecurityScope.CODE_B -> snap.codeBSessionUnlocked && !isSessionExpired(snap.codeBUnlockedAtMillis, nowMillis)
        }
    }

    fun touchSessionActivity(scope: SecurityScope, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (!isScopeUnlockedInSession(scope, nowMillis)) return false
        _snapshot.update { cur ->
            when (scope) {
                SecurityScope.CODE_A -> cur.copy(codeAUnlockedAtMillis = nowMillis)
                SecurityScope.CODE_B -> cur.copy(codeBUnlockedAtMillis = nowMillis)
            }
        }
        return true
    }

    fun touchActiveSessions(nowMillis: Long = System.currentTimeMillis()) {
        expireStaleSessionsIfNeeded(nowMillis)
        _snapshot.update { cur ->
            val keepA = cur.codeASessionUnlocked && isScopeConfigured(SecurityScope.CODE_A)
            val keepB = cur.codeBSessionUnlocked && isScopeConfigured(SecurityScope.CODE_B)
            cur.copy(
                codeAUnlockedAtMillis = if (keepA) nowMillis else cur.codeAUnlockedAtMillis,
                codeBUnlockedAtMillis = if (keepB) nowMillis else cur.codeBUnlockedAtMillis
            )
        }
    }

    fun isOrdinarySettingsAuthorizedNow(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val until = keystoreCrypto.readSecret(SLOT_ORDINARY_AUTH_UNTIL)?.toLongOrNull() ?: 0L
        return until > nowMillis
    }

    fun markOrdinarySettingsAuthorized(
        durationMillis: Long = DEFAULT_SESSION_TTL_MS,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val until = nowMillis + durationMillis
        keystoreCrypto.saveSecret(SLOT_ORDINARY_AUTH_UNTIL, until.toString())
        refreshSnapshot(nowMillis)
    }

    fun onAppBackgrounded(nowMillis: Long = System.currentTimeMillis()) {
        if (biometricPromptInFlight) return
        val cur = _snapshot.value
        val hadActiveSession = cur.codeASessionUnlocked ||
            cur.codeBSessionUnlocked ||
            cur.ordinaryAuthValidUntilMillis > nowMillis
        if (hadActiveSession) {
            lockAllSessions(
                auditEventType = "BACKGROUND_LOCK",
                auditDetail = "Locked all active security sessions when PDA moved to background.",
                nowMillis = nowMillis
            )
        }
    }

    fun lockAllSessions(
        auditEventType: String = "EMERGENCY_LOCK",
        auditDetail: String = "Locked all active Code A, Code B, and settings authorizations.",
        nowMillis: Long = System.currentTimeMillis()
    ) {
        keystoreCrypto.clearSecret(SLOT_ORDINARY_AUTH_UNTIL)
        _snapshot.update {
            it.copy(
                codeASessionUnlocked = false,
                codeBSessionUnlocked = false,
                codeAUnlockedAtMillis = 0L,
                codeBUnlockedAtMillis = 0L,
                ordinaryAuthValidUntilMillis = 0L
            )
        }
        recordAuditEvent(auditEventType, "ALL", auditDetail, nowMillis)
        refreshSnapshot(nowMillis)
    }

    fun setBiometricEnabled(enabled: Boolean): Result<Boolean> {
        if (enabled && !isBiometricHardwareReady()) {
            return Result.failure(IllegalStateException("No enrolled biometric credential or hardware is available on this device."))
        }
        val ok = saveAndVerifySecret(SLOT_BIOMETRIC_ENABLED, if (enabled) "true" else "false")
        if (!ok) {
            return Result.failure(IllegalStateException("Unable to persist biometric preference in Keystore."))
        }
        recordAuditEvent(
            if (enabled) "BIOMETRIC_ENABLED" else "BIOMETRIC_DISABLED",
            "BIOMETRIC",
            if (enabled) "Owner enabled biometric unlock for configured gates." else "Owner disabled biometric unlock."
        )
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
     * Verifies Keystore write + immediate readback before returning success.
     */
    fun setOrChangeCode(
        scope: SecurityScope,
        newCode: String,
        currentCode: String = "",
        nowMillis: Long = System.currentTimeMillis()
    ): SecuritySetupResult {
        val cleanNew = newCode.trim()
        if (cleanNew.length < MIN_CODE_LENGTH) {
            return SecuritySetupResult(false, "Security code must be at least $MIN_CODE_LENGTH characters.")
        }
        if (cleanNew.length > MAX_CODE_LENGTH) {
            return SecuritySetupResult(false, "Security code must be $MAX_CODE_LENGTH characters or fewer.")
        }

        val wasConfigured = isScopeConfigured(scope)
        if (wasConfigured) {
            when (val check = verifyCode(scope, currentCode, nowMillis)) {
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
        if (!saveAndVerifySecret(slotHashFor(scope), encoded) || !verifyHash(slotHashFor(scope), cleanNew)) {
            return SecuritySetupResult(false, "Unable to store and verify encrypted hash in Android Keystore.")
        }
        clearFailures(scope)

        var recoveryOnce: String? = null
        if (!keystoreCrypto.hasSecret(SLOT_RECOVERY_HASH)) {
            val freshRecovery = generateOfflineRecoveryCode()
            val normalizedRec = normalizeRecoveryCode(freshRecovery)
            val recHash = hashSecretWithRandomSalt(normalizedRec)
            if (saveAndVerifySecret(SLOT_RECOVERY_HASH, recHash) && verifyHash(SLOT_RECOVERY_HASH, normalizedRec)) {
                recoveryOnce = freshRecovery
                recordAuditEvent("RECOVERY_GENERATED", "RECOVERY", "Generated initial one-time offline recovery code.", nowMillis)
            } else {
                keystoreCrypto.clearSecret(SLOT_RECOVERY_HASH)
                return SecuritySetupResult(false, "Security code saved, but recovery code Keystore verification failed. Retry setup.")
            }
        }

        _snapshot.update { cur ->
            when (scope) {
                SecurityScope.CODE_A -> cur.copy(codeASessionUnlocked = true, codeAUnlockedAtMillis = nowMillis)
                SecurityScope.CODE_B -> cur.copy(codeBSessionUnlocked = true, codeBUnlockedAtMillis = nowMillis)
            }
        }
        recordAuditEvent(
            if (wasConfigured) "CODE_CHANGED" else "CODE_CREATED",
            scope.name,
            if (wasConfigured) "Updated ${scope.name} PBKDF2 hash in Keystore." else "Created ${scope.name} PBKDF2 hash in Keystore.",
            nowMillis
        )
        refreshSnapshot(nowMillis)
        return SecuritySetupResult(
            success = true,
            message = "${scope.title} updated successfully.",
            generatedRecoveryCodeOnce = recoveryOnce
        )
    }

    fun removeCode(scope: SecurityScope, currentCode: String, nowMillis: Long = System.currentTimeMillis()): SecuritySetupResult {
        if (!isScopeConfigured(scope)) {
            return SecuritySetupResult(false, "${scope.title} is not configured.")
        }
        return when (val check = verifyCode(scope, currentCode, nowMillis)) {
            is SecurityVerifyOutcome.Verified -> {
                keystoreCrypto.clearSecret(slotHashFor(scope))
                clearFailures(scope)
                _snapshot.update { cur ->
                    when (scope) {
                        SecurityScope.CODE_A -> cur.copy(codeASessionUnlocked = false, codeAUnlockedAtMillis = 0L)
                        SecurityScope.CODE_B -> cur.copy(codeBSessionUnlocked = false, codeBUnlockedAtMillis = 0L)
                    }
                }
                recordAuditEvent("CODE_REMOVED", scope.name, "Owner removed ${scope.name} protection.", nowMillis)
                refreshSnapshot(nowMillis)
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

    fun regenerateRecoveryCode(currentCodeBOrA: String, nowMillis: Long = System.currentTimeMillis()): SecuritySetupResult {
        val verifyScope = when {
            isScopeConfigured(SecurityScope.CODE_B) -> SecurityScope.CODE_B
            isScopeConfigured(SecurityScope.CODE_A) -> SecurityScope.CODE_A
            else -> return SecuritySetupResult(false, "Configure Code A or Code B before generating a recovery code.")
        }
        when (val check = verifyCode(verifyScope, currentCodeBOrA, nowMillis)) {
            is SecurityVerifyOutcome.Verified -> Unit
            is SecurityVerifyOutcome.InvalidCode ->
                return SecuritySetupResult(false, "Verification failed (${check.attemptsRemaining} attempts left).")
            is SecurityVerifyOutcome.LockedOut ->
                return SecuritySetupResult(false, "Locked out for ${check.remainingSeconds}s.")
            is SecurityVerifyOutcome.Error ->
                return SecuritySetupResult(false, check.message)
        }
        val freshRecovery = generateOfflineRecoveryCode()
        val normalizedRec = normalizeRecoveryCode(freshRecovery)
        val recHash = hashSecretWithRandomSalt(normalizedRec)
        if (!saveAndVerifySecret(SLOT_RECOVERY_HASH, recHash) || !verifyHash(SLOT_RECOVERY_HASH, normalizedRec)) {
            return SecuritySetupResult(false, "Failed to persist & verify rotated recovery code in Keystore.")
        }
        recordAuditEvent("RECOVERY_ROTATED", verifyScope.name, "Rotated one-time offline recovery code.", nowMillis)
        refreshSnapshot(nowMillis)
        return SecuritySetupResult(
            success = true,
            message = "Generated new one-time offline recovery code. Store it safely offline.",
            generatedRecoveryCodeOnce = freshRecovery
        )
    }

    /**
     * Offline recovery using the one-time recovery code. Consumes the old recovery code,
     * sets the replacement code for [scope] with Keystore readback verification, and rotates a fresh one-time recovery code.
     */
    fun recoverAndResetCode(
        recoveryCodeInput: String,
        scope: SecurityScope,
        newCode: String,
        nowMillis: Long = System.currentTimeMillis()
    ): SecuritySetupResult {
        if (!keystoreCrypto.hasSecret(SLOT_RECOVERY_HASH)) {
            return SecuritySetupResult(false, "No offline recovery code is registered.")
        }
        val lockUntil = keystoreCrypto.readSecret(SLOT_RECOVERY_LOCK_UNTIL)?.toLongOrNull() ?: 0L
        if (lockUntil > nowMillis) {
            val secs = ((lockUntil - nowMillis) / 1000L).coerceAtLeast(1L)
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
                keystoreCrypto.saveSecret(SLOT_RECOVERY_LOCK_UNTIL, (nowMillis + backoffMs).toString())
                recordAuditEvent("RECOVERY_LOCKOUT", "RECOVERY", "Offline recovery locked after $fails failed attempts.", nowMillis)
            } else {
                recordAuditEvent("RECOVERY_FAILED", "RECOVERY", "Invalid recovery code attempt.", nowMillis)
            }
            refreshSnapshot(nowMillis)
            return SecuritySetupResult(false, "Invalid offline recovery code.")
        }

        val otherScope = if (scope == SecurityScope.CODE_A) SecurityScope.CODE_B else SecurityScope.CODE_A
        if (isScopeConfigured(otherScope) && verifyHash(slotHashFor(otherScope), cleanNew)) {
            return SecuritySetupResult(false, "Recovered code must remain distinct from the other security code.")
        }

        val newCodeHash = hashSecretWithRandomSalt(cleanNew)
        if (!saveAndVerifySecret(slotHashFor(scope), newCodeHash) || !verifyHash(slotHashFor(scope), cleanNew)) {
            return SecuritySetupResult(false, "Unable to store and verify recovered ${scope.name} in Keystore.")
        }

        val nextRecovery = generateOfflineRecoveryCode()
        val nextNormalized = normalizeRecoveryCode(nextRecovery)
        val nextRecoveryHash = hashSecretWithRandomSalt(nextNormalized)
        if (!saveAndVerifySecret(SLOT_RECOVERY_HASH, nextRecoveryHash) || !verifyHash(SLOT_RECOVERY_HASH, nextNormalized)) {
            return SecuritySetupResult(false, "Code updated, but rotating next recovery code failed Keystore verification.")
        }

        clearFailures(scope)
        keystoreCrypto.clearSecret(SLOT_RECOVERY_FAILS)
        keystoreCrypto.clearSecret(SLOT_RECOVERY_LOCK_UNTIL)

        _snapshot.update { cur ->
            when (scope) {
                SecurityScope.CODE_A -> cur.copy(codeASessionUnlocked = true, codeAUnlockedAtMillis = nowMillis)
                SecurityScope.CODE_B -> cur.copy(codeBSessionUnlocked = true, codeBUnlockedAtMillis = nowMillis)
            }
        }
        recordAuditEvent("RECOVERY_USED", scope.name, "Reset ${scope.name} via one-time offline recovery and rotated recovery code.", nowMillis)
        refreshSnapshot(nowMillis)
        return SecuritySetupResult(
            success = true,
            message = "${scope.title} reset via offline recovery. Save your rotated one-time recovery code.",
            generatedRecoveryCodeOnce = nextRecovery
        )
    }

    fun verifyCode(scope: SecurityScope, input: String, nowMillis: Long = System.currentTimeMillis()): SecurityVerifyOutcome {
        if (!isScopeConfigured(scope)) {
            recordAuditEvent("VERIFY_UNCONFIGURED", scope.name, "Blocked unlock attempt: ${scope.name} is not configured.", nowMillis)
            return SecurityVerifyOutcome.Error("${scope.name} is not configured yet. Create it first in Security Center.")
        }
        val lockSlot = if (scope == SecurityScope.CODE_A) SLOT_CODE_A_LOCK_UNTIL else SLOT_CODE_B_LOCK_UNTIL
        val failSlot = if (scope == SecurityScope.CODE_A) SLOT_CODE_A_FAILS else SLOT_CODE_B_FAILS

        val lockedUntil = keystoreCrypto.readSecret(lockSlot)?.toLongOrNull() ?: 0L
        if (lockedUntil > nowMillis) {
            val remSec = ((lockedUntil - nowMillis) / 1000L).coerceAtLeast(1L)
            refreshSnapshot(nowMillis)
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
                    SecurityScope.CODE_A -> cur.copy(codeASessionUnlocked = true, codeAUnlockedAtMillis = nowMillis)
                    SecurityScope.CODE_B -> cur.copy(codeBSessionUnlocked = true, codeBUnlockedAtMillis = nowMillis)
                }
            }
            recordAuditEvent("VERIFY_SUCCESS", scope.name, "Unlocked ${scope.name} session.", nowMillis)
            refreshSnapshot(nowMillis)
            SecurityVerifyOutcome.Verified
        } else {
            val fails = (keystoreCrypto.readSecret(failSlot)?.toIntOrNull() ?: 0) + 1
            keystoreCrypto.saveSecret(failSlot, fails.toString())
            if (fails >= MAX_ATTEMPTS_BEFORE_LOCKOUT) {
                val backoffMs = computeBackoffMillis(fails)
                keystoreCrypto.saveSecret(lockSlot, (nowMillis + backoffMs).toString())
                recordAuditEvent("LOCKOUT_TRIGGERED", scope.name, "Locked out ${scope.name} for ${backoffMs / 1000L}s after $fails failures.", nowMillis)
                refreshSnapshot(nowMillis)
                SecurityVerifyOutcome.LockedOut((backoffMs / 1000L).coerceAtLeast(1L))
            } else {
                recordAuditEvent("VERIFY_FAILED", scope.name, "Invalid ${scope.name} attempt (${MAX_ATTEMPTS_BEFORE_LOCKOUT - fails} left).", nowMillis)
                refreshSnapshot(nowMillis)
                SecurityVerifyOutcome.InvalidCode((MAX_ATTEMPTS_BEFORE_LOCKOUT - fails).coerceAtLeast(0))
            }
        }
    }

    fun markScopeUnlockedByBiometric(
        scope: SecurityScope,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isScopeConfigured(scope)) {
            recordAuditEvent("BIOMETRIC_REJECTED", scope.name, "Biometric unlock rejected: ${scope.name} not configured.", nowMillis)
            return false
        }
        val snap = _snapshot.value
        if (!snap.biometricEnabled || !isBiometricHardwareReady()) {
            recordAuditEvent("BIOMETRIC_REJECTED", scope.name, "Biometric unlock rejected: biometric setting or hardware unavailable.", nowMillis)
            return false
        }
        val lockSlot = if (scope == SecurityScope.CODE_A) SLOT_CODE_A_LOCK_UNTIL else SLOT_CODE_B_LOCK_UNTIL
        val lockedUntil = keystoreCrypto.readSecret(lockSlot)?.toLongOrNull() ?: 0L
        if (lockedUntil > nowMillis) {
            recordAuditEvent("BIOMETRIC_REJECTED", scope.name, "Biometric unlock rejected while ${scope.name} lockout is active.", nowMillis)
            return false
        }
        clearFailures(scope)
        _snapshot.update { cur ->
            when (scope) {
                SecurityScope.CODE_A -> cur.copy(codeASessionUnlocked = true, codeAUnlockedAtMillis = nowMillis)
                SecurityScope.CODE_B -> cur.copy(codeBSessionUnlocked = true, codeBUnlockedAtMillis = nowMillis)
            }
        }
        recordAuditEvent("BIOMETRIC_UNLOCK", scope.name, "Unlocked ${scope.name} via BiometricPrompt.", nowMillis)
        refreshSnapshot(nowMillis)
        return true
    }

    fun promptBiometric(
        activity: FragmentActivity,
        scope: SecurityScope,
        onVerified: () -> Unit,
        onErrorOrFallback: (String) -> Unit
    ) {
        if (!isScopeConfigured(scope)) {
            onErrorOrFallback("${scope.name} is not configured yet. Create it first.")
            return
        }
        val lockSlot = if (scope == SecurityScope.CODE_A) SLOT_CODE_A_LOCK_UNTIL else SLOT_CODE_B_LOCK_UNTIL
        val lockedUntil = keystoreCrypto.readSecret(lockSlot)?.toLongOrNull() ?: 0L
        if (lockedUntil > System.currentTimeMillis()) {
            onErrorOrFallback("${scope.name} is temporarily locked out due to failed attempts.")
            return
        }
        if (!isBiometricHardwareReady() || !_snapshot.value.biometricEnabled) {
            onErrorOrFallback("Use ${scope.title} PIN/passphrase.")
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                biometricPromptInFlight = false
                if (markScopeUnlockedByBiometric(scope)) {
                    onVerified()
                } else {
                    onErrorOrFallback("Biometric verification could not unlock ${scope.name}.")
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                biometricPromptInFlight = false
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
        biometricPromptInFlight = true
        runCatching {
            BiometricPrompt(activity, executor, callback).authenticate(promptInfo)
        }.onFailure { err ->
            biometricPromptInFlight = false
            onErrorOrFallback(err.localizedMessage ?: "Biometric prompt unavailable.")
        }
    }

    private fun expireStaleSessionsIfNeeded(nowMillis: Long) {
        val cur = _snapshot.value
        val aExpired = cur.codeASessionUnlocked && isSessionExpired(cur.codeAUnlockedAtMillis, nowMillis)
        val bExpired = cur.codeBSessionUnlocked && isSessionExpired(cur.codeBUnlockedAtMillis, nowMillis)
        if (aExpired || bExpired) {
            refreshSnapshot(nowMillis)
        }
    }

    private fun isSessionExpired(unlockedAtMillis: Long, nowMillis: Long): Boolean {
        if (unlockedAtMillis <= 0L) return true
        return (nowMillis - unlockedAtMillis) >= DEFAULT_SESSION_TTL_MS
    }

    private fun saveAndVerifySecret(slot: String, value: String): Boolean {
        if (!keystoreCrypto.saveSecret(slot, value)) return false
        val readBack = keystoreCrypto.readSecret(slot)
        return readBack == value
    }

    private fun loadAuditEvents(): List<SecurityAuditEntry> {
        val raw = keystoreCrypto.readSecret(SLOT_SECURITY_AUDIT_LOG) ?: return emptyList()
        return runCatching { auditJson.decodeFromString<List<SecurityAuditEntry>>(raw) }
            .getOrDefault(emptyList())
    }

    private fun recordAuditEvent(
        eventType: String,
        scopeLabel: String,
        detail: String,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val safeDetail = if (containsSensitiveSecurityMaterial(detail)) {
            "[redacted security detail]"
        } else {
            detail.take(160)
        }
        val current = loadAuditEvents()
        val updated = (listOf(
            SecurityAuditEntry(
                timestampMillis = nowMillis,
                eventType = eventType,
                scopeLabel = scopeLabel,
                detail = safeDetail
            )
        ) + current).take(MAX_AUDIT_EVENTS)
        runCatching {
            keystoreCrypto.saveSecret(SLOT_SECURITY_AUDIT_LOG, auditJson.encodeToString(updated))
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
        val (prefix, algo) = selectPbkdf2Algorithm()
        val derived = derivePbkdf2(secret, salt, PBKDF2_ITERATIONS, algo)
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val hashB64 = Base64.encodeToString(derived, Base64.NO_WRAP)
        return "$prefix:$PBKDF2_ITERATIONS:$saltB64:$hashB64"
    }

    private fun verifyHash(slot: String, candidate: String): Boolean {
        val stored = keystoreCrypto.readSecret(slot) ?: return false
        val parts = stored.split(':')
        if (parts.size != 4) return false
        val algo = when (parts[0]) {
            HASH_PREFIX_SHA256 -> PBKDF2_SHA256_ALGO
            HASH_PREFIX_SHA1 -> PBKDF2_SHA1_ALGO
            else -> return false
        }
        val iterations = parts[1].toIntOrNull() ?: return false
        val salt = runCatching { Base64.decode(parts[2], Base64.NO_WRAP) }.getOrNull() ?: return false
        val expected = runCatching { Base64.decode(parts[3], Base64.NO_WRAP) }.getOrNull() ?: return false
        val actual = runCatching { derivePbkdf2(candidate, salt, iterations, algo) }.getOrNull() ?: return false
        return MessageDigest.isEqual(expected, actual)
    }

    private fun selectPbkdf2Algorithm(): Pair<String, String> {
        return try {
            SecretKeyFactory.getInstance(PBKDF2_SHA256_ALGO)
            HASH_PREFIX_SHA256 to PBKDF2_SHA256_ALGO
        } catch (_: NoSuchAlgorithmException) {
            HASH_PREFIX_SHA1 to PBKDF2_SHA1_ALGO
        }
    }

    private fun derivePbkdf2(secret: String, salt: ByteArray, iterations: Int, algo: String): ByteArray {
        val chars = secret.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(algo)
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    private fun generateOfflineRecoveryCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        fun group(len: Int): String = (1..len).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
        return "PDA-${group(4)}-${group(4)}-${group(4)}"
    }

    private fun normalizeRecoveryCode(raw: String): String =
        raw.trim().uppercase().replace(" ", "").replace("-", "")

    companion object {
        const val DEFAULT_SESSION_TTL_MS = 10 * 60 * 1000L
        private const val MAX_AUDIT_EVENTS = 40
        private const val PBKDF2_ITERATIONS = 120_000
        private const val KEY_BITS = 256
        private const val MIN_CODE_LENGTH = 4
        private const val MAX_CODE_LENGTH = 64
        private const val MAX_ATTEMPTS_BEFORE_LOCKOUT = 5

        private const val HASH_PREFIX_SHA256 = "v1"
        private const val HASH_PREFIX_SHA1 = "v1s1"
        private const val PBKDF2_SHA256_ALGO = "PBKDF2WithHmacSHA256"
        private const val PBKDF2_SHA1_ALGO = "PBKDF2WithHmacSHA1"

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
        private const val SLOT_SECURITY_AUDIT_LOG = "pda_sec_audit_log_json"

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
                "v1:120000:",
                "v1s1:120000:"
            ).any { lower.contains(it) }
        }
    }
}
