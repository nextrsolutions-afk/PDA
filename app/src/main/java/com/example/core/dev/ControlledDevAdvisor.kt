package com.example.core.dev

import kotlinx.serialization.Serializable

enum class DevProposalStatus(val label: String) {
    DRAFTED("Drafted"),
    VALIDATED("Rule Check Passed"),
    REJECTED("Blocked by Policy"),
    APPROVED_FOR_EXPORT("Approved for Repo Patch"),
    APPLIED_SIMULATED("Approved & Ready to Apply in Dev Tooling")
}

@Serializable
data class ControlledDevProposal(
    val id: String,
    val targetComponent: String,
    val objective: String,
    val originalSnippet: String,
    val proposedSnippet: String,
    val unifiedDiff: String,
    val ruleChecks: List<String>,
    val status: DevProposalStatus,
    val rejectionReason: String = "",
    val createdAtMillis: Long = System.currentTimeMillis()
)

/**
 * Level B Controlled Self-Development Engine.
 * Inspects declared/whitelisted specifications or user-provided Kotlin/JSON snippets,
 * validates strict security & architecture rules, produces an auditable unified diff,
 * and requires explicit user confirmation.
 *
 * Android APKs are signed and read-only on device; no runtime eval or dynamic bytecode
 * loading (.dex/.jar/.so) is ever permitted or performed.
 */
object ControlledDevAdvisor {

    private val forbiddenPatterns = listOf(
        Regex("\\bDexClassLoader\\b") to "Dynamic code loading (DexClassLoader) is prohibited.",
        Regex("\\bPathClassLoader\\b") to "Dynamic bytecode loading (PathClassLoader) is prohibited.",
        Regex("\\bRuntime\\.getRuntime\\(\\)\\.exec\\b") to "Arbitrary shell execution is prohibited.",
        Regex("android\\.permission\\.READ_EXTERNAL_STORAGE") to "Deprecated broad storage permission violates policy.",
        Regex("sk-[A-Za-z0-9]{20,}") to "Hardcoded API secret pattern detected.",
        Regex("AIza[0-9A-Za-z\\-_]{20,}") to "Hardcoded Google API key detected."
    )

    fun createAndValidateProposal(
        targetComponent: String,
        objective: String,
        originalSnippet: String,
        proposedSnippet: String
    ): ControlledDevProposal {
        val cleanTarget = targetComponent.trim().ifBlank { "CustomModule" }
        val cleanObj = objective.trim().ifBlank { "Controlled enhancement" }
        val checks = mutableListOf<String>()

        if (proposedSnippet.isBlank()) {
            return ControlledDevProposal(
                id = "dev_${System.currentTimeMillis()}",
                targetComponent = cleanTarget,
                objective = cleanObj,
                originalSnippet = originalSnippet,
                proposedSnippet = proposedSnippet,
                unifiedDiff = "",
                ruleChecks = listOf("FAIL: Proposed snippet is empty."),
                status = DevProposalStatus.REJECTED,
                rejectionReason = "Proposed patch cannot be blank."
            )
        }

        val violations = forbiddenPatterns.mapNotNull { (regex, reason) ->
            if (regex.containsMatchIn(proposedSnippet)) reason else null
        }
        if (violations.isNotEmpty()) {
            return ControlledDevProposal(
                id = "dev_${System.currentTimeMillis()}",
                targetComponent = cleanTarget,
                objective = cleanObj,
                originalSnippet = originalSnippet,
                proposedSnippet = proposedSnippet,
                unifiedDiff = buildUnifiedDiff(cleanTarget, originalSnippet, proposedSnippet),
                ruleChecks = violations.map { "FAIL: $it" },
                status = DevProposalStatus.REJECTED,
                rejectionReason = violations.joinToString(" ")
            )
        }

        checks += "PASS: No dynamic code loading (.dex/.jar) or shell exec patterns."
        checks += "PASS: No hardcoded API secrets detected."
        checks += "PASS: Android APK runtime remains immutable; patch is review-gated."

        return ControlledDevProposal(
            id = "dev_${System.currentTimeMillis()}",
            targetComponent = cleanTarget,
            objective = cleanObj,
            originalSnippet = originalSnippet,
            proposedSnippet = proposedSnippet,
            unifiedDiff = buildUnifiedDiff(cleanTarget, originalSnippet, proposedSnippet),
            ruleChecks = checks,
            status = DevProposalStatus.VALIDATED
        )
    }

    fun approveProposalForExport(proposal: ControlledDevProposal): ControlledDevProposal {
        if (proposal.status == DevProposalStatus.REJECTED) return proposal
        return proposal.copy(status = DevProposalStatus.APPROVED_FOR_EXPORT)
    }

    fun buildUnifiedDiff(
        targetName: String,
        beforeText: String,
        afterText: String
    ): String = buildString {
        appendLine("--- a/$targetName")
        appendLine("+++ b/$targetName")
        appendLine("@@ -1,${beforeText.lines().size} +1,${afterText.lines().size} @@")
        beforeText.lines().forEach { appendLine("-$it") }
        afterText.lines().forEach { appendLine("+$it") }
    }.trimEnd()

    val inspectedModules: List<DevModuleSpec> = listOf(
        DevModuleSpec(
            name = "OfflineCommandProcessor",
            path = "app/src/main/java/com/example/core/offline/OfflineCommandProcessor.kt",
            summary = "Deterministic offline English/Urdu/Roman Urdu command engine and safe math parser.",
            sampleBefore = "val tier = \"Basic\"",
            sampleAfter = "val tier = \"Basic (Offline Engine Ready)\""
        ),
        DevModuleSpec(
            name = "OfflineMessageQueueManager",
            path = "app/src/main/java/com/example/core/messaging/OfflineMessageQueueManager.kt",
            summary = "Atomic Room queue claims, crash recovery, SMS sent/delivered callbacks, and connectivity replay.",
            sampleBefore = "private const val MAX_ATTEMPTS = 5",
            sampleAfter = "private const val MAX_ATTEMPTS = 6"
        ),
        DevModuleSpec(
            name = "ExternalConnectorService",
            path = "app/src/main/java/com/example/core/integrations/ExternalConnectorService.kt",
            summary = "Keystore-encrypted API connectors with OAuth 2.0 refresh flow and privacy gate.",
            sampleBefore = "val timeoutMs = 15_000",
            sampleAfter = "val timeoutMs = 20_000"
        ),
        DevModuleSpec(
            name = "DynamicPageSchema",
            path = "app/src/main/java/com/example/core/dynamic/DynamicPageSchema.kt",
            summary = "Level A schema validator and typed Compose record serializer (no runtime eval).",
            sampleBefore = "val enableStatusFilter: Boolean = true",
            sampleAfter = "val enableStatusFilter: Boolean = true"
        )
    )
}

@Serializable
data class DevModuleSpec(
    val name: String,
    val path: String,
    val summary: String,
    val sampleBefore: String,
    val sampleAfter: String
)
