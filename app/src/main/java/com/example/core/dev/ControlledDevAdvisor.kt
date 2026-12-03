package com.example.core.dev

import android.content.Context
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

@Serializable
data class DevModuleSpec(
    val name: String,
    val path: String,
    val assetFileName: String,
    val summary: String
)

/**
 * Level B Controlled Self-Development Engine.
 * Inspects real bundled PDA module source files, validates strict security & structural
 * rules, generates line-based LCS unified diffs (.patch), and requires explicit confirmation.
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

    fun loadRealModuleSource(context: Context, spec: DevModuleSpec): Result<String> = runCatching {
        context.assets.open("dev_sources/${spec.assetFileName}").bufferedReader().use { it.readText() }
    }

    fun createAndValidateProposal(
        targetComponent: String,
        objective: String,
        originalSnippet: String,
        proposedSnippet: String
    ): ControlledDevProposal {
        val cleanTarget = targetComponent.trim().ifBlank { "CustomModule.kt" }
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

        if (originalSnippet == proposedSnippet) {
            return ControlledDevProposal(
                id = "dev_${System.currentTimeMillis()}",
                targetComponent = cleanTarget,
                objective = cleanObj,
                originalSnippet = originalSnippet,
                proposedSnippet = proposedSnippet,
                unifiedDiff = buildUnifiedDiff(cleanTarget, originalSnippet, proposedSnippet),
                ruleChecks = listOf("FAIL: Proposed code matches the baseline source with zero diff lines."),
                status = DevProposalStatus.REJECTED,
                rejectionReason = "Edit the proposed source before generating a patch."
            )
        }

        val violations = forbiddenPatterns.mapNotNull { (regex, reason) ->
            if (regex.containsMatchIn(proposedSnippet)) reason else null
        }.toMutableList()

        if (cleanTarget.endsWith(".kt", ignoreCase = true)) {
            checkKotlinBraceBalance(proposedSnippet)?.let { braceErr ->
                violations += braceErr
            }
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
        if (cleanTarget.endsWith(".kt", ignoreCase = true)) {
            checks += "PASS: Kotlin structural brace balance verified."
        }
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

    fun checkKotlinBraceBalance(source: String): String? {
        var depth = 0
        var i = 0
        var inLineComment = false
        var inBlockComment = false
        var inString = false
        var inChar = false
        while (i < source.length) {
            val c = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else '\u0000'
            when {
                inLineComment -> {
                    if (c == '\n') inLineComment = false
                }
                inBlockComment -> {
                    if (c == '*' && next == '/') {
                        inBlockComment = false
                        i++
                    }
                }
                inString -> {
                    if (c == '\\') i++
                    else if (c == '"') inString = false
                }
                inChar -> {
                    if (c == '\\') i++
                    else if (c == '\'') inChar = false
                }
                else -> {
                    when {
                        c == '/' && next == '/' -> {
                            inLineComment = true
                            i++
                        }
                        c == '/' && next == '*' -> {
                            inBlockComment = true
                            i++
                        }
                        c == '"' -> inString = true
                        c == '\'' -> inChar = true
                        c == '{' -> depth++
                        c == '}' -> {
                            depth--
                            if (depth < 0) return "Unmatched closing '}' brace detected."
                        }
                    }
                }
            }
            i++
        }
        return if (depth != 0) "Unbalanced Kotlin braces: $depth unclosed '{' block(s)." else null
    }

    fun approveProposalForExport(proposal: ControlledDevProposal): ControlledDevProposal {
        if (proposal.status == DevProposalStatus.REJECTED) return proposal
        return proposal.copy(status = DevProposalStatus.APPROVED_FOR_EXPORT)
    }

    private enum class DiffOpKind { KEEP, DELETE, INSERT }
    private data class DiffLine(val kind: DiffOpKind, val oldIdx: Int, val newIdx: Int, val text: String)

    /**
     * Generates a real line-by-line LCS unified diff with context hunks (@@ -a,b +c,d @@).
     */
    fun buildUnifiedDiff(
        targetName: String,
        beforeText: String,
        afterText: String,
        contextLines: Int = 3
    ): String {
        val oldLines = beforeText.replace("\r\n", "\n").split('\n')
        val newLines = afterText.replace("\r\n", "\n").split('\n')
        if (oldLines == newLines) {
            return "--- a/$targetName\n+++ b/$targetName\n(No changes)"
        }

        // Trim common prefix and suffix to keep DP matrix minimal on full Kotlin files
        var prefix = 0
        while (prefix < oldLines.size && prefix < newLines.size && oldLines[prefix] == newLines[prefix]) {
            prefix++
        }
        var oldEnd = oldLines.size - 1
        var newEnd = newLines.size - 1
        while (oldEnd >= prefix && newEnd >= prefix && oldLines[oldEnd] == newLines[newEnd]) {
            oldEnd--
            newEnd--
        }

        val midOld = oldLines.subList(prefix, oldEnd + 1)
        val midNew = newLines.subList(prefix, newEnd + 1)
        val m = midOld.size
        val n = midNew.size

        val ops = mutableListOf<DiffLine>()
        for (k in 0 until prefix) {
            ops += DiffLine(DiffOpKind.KEEP, k + 1, k + 1, oldLines[k])
        }

        if (m * n <= 250_000) {
            val lcs = Array(m + 1) { IntArray(n + 1) }
            for (i in m - 1 downTo 0) {
                for (j in n - 1 downTo 0) {
                    lcs[i][j] = if (midOld[i] == midNew[j]) {
                        1 + lcs[i + 1][j + 1]
                    } else {
                        maxOf(lcs[i + 1][j], lcs[i][j + 1])
                    }
                }
            }
            var i = 0
            var j = 0
            while (i < m && j < n) {
                when {
                    midOld[i] == midNew[j] -> {
                        ops += DiffLine(DiffOpKind.KEEP, prefix + i + 1, prefix + j + 1, midOld[i])
                        i++
                        j++
                    }
                    lcs[i + 1][j] >= lcs[i][j + 1] -> {
                        ops += DiffLine(DiffOpKind.DELETE, prefix + i + 1, prefix + j + 1, midOld[i])
                        i++
                    }
                    else -> {
                        ops += DiffLine(DiffOpKind.INSERT, prefix + i + 1, prefix + j + 1, midNew[j])
                        j++
                    }
                }
            }
            while (i < m) {
                ops += DiffLine(DiffOpKind.DELETE, prefix + i + 1, prefix + j + 1, midOld[i])
                i++
            }
            while (j < n) {
                ops += DiffLine(DiffOpKind.INSERT, prefix + i + 1, prefix + j + 1, midNew[j])
                j++
            }
        } else {
            for (i in 0 until m) {
                ops += DiffLine(DiffOpKind.DELETE, prefix + i + 1, prefix + 1, midOld[i])
            }
            for (j in 0 until n) {
                ops += DiffLine(DiffOpKind.INSERT, prefix + m + 1, prefix + j + 1, midNew[j])
            }
        }

        val suffixStartOld = oldEnd + 1
        val suffixStartNew = newEnd + 1
        for (s in 0 until (oldLines.size - suffixStartOld)) {
            ops += DiffLine(DiffOpKind.KEEP, suffixStartOld + s + 1, suffixStartNew + s + 1, oldLines[suffixStartOld + s])
        }

        val changeIndices = ops.indices.filter { ops[it].kind != DiffOpKind.KEEP }
        if (changeIndices.isEmpty()) {
            return "--- a/$targetName\n+++ b/$targetName\n(No changes)"
        }

        // Build unified hunks merging gaps <= 2 * contextLines
        val hunks = mutableListOf<IntRange>()
        var hunkStart = (changeIndices.first() - contextLines).coerceAtLeast(0)
        var hunkEnd = (changeIndices.first() + contextLines).coerceAtMost(ops.lastIndex)
        for (idx in changeIndices.drop(1)) {
            val nextStart = (idx - contextLines).coerceAtLeast(0)
            val nextEnd = (idx + contextLines).coerceAtMost(ops.lastIndex)
            if (nextStart <= hunkEnd + 1) {
                hunkEnd = maxOf(hunkEnd, nextEnd)
            } else {
                hunks += (hunkStart..hunkEnd)
                hunkStart = nextStart
                hunkEnd = nextEnd
            }
        }
        hunks += (hunkStart..hunkEnd)

        return buildString {
            appendLine("--- a/$targetName")
            appendLine("+++ b/$targetName")
            for (range in hunks) {
                val slice = ops.subList(range.first, range.last + 1)
                val oldStart = slice.firstOrNull { it.kind != DiffOpKind.INSERT }?.oldIdx ?: slice.first().oldIdx
                val newStart = slice.firstOrNull { it.kind != DiffOpKind.DELETE }?.newIdx ?: slice.first().newIdx
                val oldCount = slice.count { it.kind != DiffOpKind.INSERT }
                val newCount = slice.count { it.kind != DiffOpKind.DELETE }
                appendLine("@@ -$oldStart,$oldCount +$newStart,$newCount @@")
                slice.forEach { line ->
                    val prefixChar = when (line.kind) {
                        DiffOpKind.KEEP -> ' '
                        DiffOpKind.DELETE -> '-'
                        DiffOpKind.INSERT -> '+'
                    }
                    append(prefixChar).appendLine(line.text)
                }
            }
        }.trimEnd()
    }

    val inspectedModules: List<DevModuleSpec> = listOf(
        DevModuleSpec(
            name = "OfflineCommandProcessor",
            path = "app/src/main/java/com/example/core/offline/OfflineCommandProcessor.kt",
            assetFileName = "OfflineCommandProcessor.kt",
            summary = "Deterministic offline English/Urdu/Roman Urdu command engine and safe math parser."
        ),
        DevModuleSpec(
            name = "OfflineMessageQueueManager",
            path = "app/src/main/java/com/example/core/messaging/OfflineMessageQueueManager.kt",
            assetFileName = "OfflineMessageQueueManager.kt",
            summary = "Atomic Room queue claims, crash recovery, SMS sent/delivered callbacks, and connectivity replay."
        ),
        DevModuleSpec(
            name = "ExternalConnectorService",
            path = "app/src/main/java/com/example/core/integrations/ExternalConnectorService.kt",
            assetFileName = "ExternalConnectorService.kt",
            summary = "Keystore-encrypted API connectors with OAuth 2.0 PKCE, refresh/revoke, and privacy gate."
        ),
        DevModuleSpec(
            name = "DynamicPageSchema",
            path = "app/src/main/java/com/example/core/dynamic/DynamicPageSchema.kt",
            assetFileName = "DynamicPageSchema.kt",
            summary = "Level A schema validator and typed Compose record serializer (no runtime eval)."
        )
    )
}
