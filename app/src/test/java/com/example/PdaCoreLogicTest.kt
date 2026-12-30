package com.example

import com.example.core.ai.AssistantReplyParser
import com.example.core.dev.ControlledDevAdvisor
import com.example.core.dev.DevProposalStatus
import com.example.core.dynamic.DynamicFieldSchema
import com.example.core.dynamic.DynamicFieldType
import com.example.core.dynamic.DynamicPageSchemaDefinition
import com.example.core.dynamic.DynamicPageSchemaEngine
import com.example.core.finance.FinanceInputRules
import com.example.core.messaging.OfflineMessageQueueManager
import com.example.core.offline.OfflineCommandProcessor
import com.example.core.ai.sanitizeDiagnosticMessage
import com.example.data.local.entity.PermissionTier
import com.example.data.local.entity.QueuedMessageChannel
import com.example.data.local.entity.QueuedMessageEntity
import com.example.data.local.entity.QueuedMessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class PdaCoreLogicTest {

    @Test
    fun safeMathEvaluator_computesArithmeticAndRejectsInvalidInput() {
        assertEquals(5300.0, OfflineCommandProcessor.safeEvaluateMath("(1250 * 4) + 300") ?: 0.0, 0.001)
        assertEquals(8.0, OfflineCommandProcessor.safeEvaluateMath("2 ^ 3") ?: 0.0, 0.001)
        assertEquals(-5.5, OfflineCommandProcessor.safeEvaluateMath("-11 / 2") ?: 0.0, 0.001)
        assertNull(OfflineCommandProcessor.safeEvaluateMath("10 / 0"))
        assertNull(OfflineCommandProcessor.safeEvaluateMath("9 ^ 999"))
        assertNull(OfflineCommandProcessor.safeEvaluateMath("(-1) ^ 0.5"))
        assertNull(OfflineCommandProcessor.safeEvaluateMath("Runtime.exec()"))
        assertNull(OfflineCommandProcessor.safeEvaluateMath(""))
    }

    @Test
    fun dynamicPageSchemaEngine_validatesSchemasAndRecords() {
        val fields = DynamicPageSchemaEngine.parseShorthandFields("Item:TEXT|Amount:NUMBER|Status:SELECT:Open/Done")
        assertEquals(3, fields.size)
        assertEquals(DynamicFieldType.TEXT, fields[0].type)
        assertEquals(DynamicFieldType.NUMBER, fields[1].type)
        assertEquals(DynamicFieldType.SELECT, fields[2].type)
        assertEquals(listOf("Open", "Done"), fields[2].options)

        val schema = DynamicPageSchemaDefinition(fields = fields)
        assertTrue(DynamicPageSchemaEngine.validateSchema(schema).isSuccess)

        val encodedOk = DynamicPageSchemaEngine.validateAndEncodeRecord(
            schema,
            mapOf("item" to "Fiber Bill", "amount" to "4500", "status" to "Open")
        )
        assertTrue(encodedOk.isSuccess)
        val decoded = DynamicPageSchemaEngine.decodeRecordValues(encodedOk.getOrThrow())
        assertEquals("Fiber Bill", decoded["item"])
        assertEquals("4500", decoded["amount"])
        assertEquals("Open", decoded["status"])

        // Missing required field & bad number/choice fail cleanly
        assertTrue(
            DynamicPageSchemaEngine.validateAndEncodeRecord(
                schema,
                mapOf("item" to "", "amount" to "4500", "status" to "Open")
            ).isFailure
        )
        assertTrue(
            DynamicPageSchemaEngine.validateAndEncodeRecord(
                schema,
                mapOf("item" to "Bill", "amount" to "not_a_number", "status" to "Open")
            ).isFailure
        )
        assertTrue(
            DynamicPageSchemaEngine.validateAndEncodeRecord(
                schema,
                mapOf("item" to "Bill", "amount" to "100", "status" to "InvalidChoice")
            ).isFailure
        )

        val dateSchema = DynamicPageSchemaDefinition(
            fields = listOf(
                DynamicFieldSchema(
                    key = "due_date",
                    label = "Due Date",
                    type = DynamicFieldType.DATE,
                    required = true
                )
            )
        )
        assertTrue(
            DynamicPageSchemaEngine.validateAndEncodeRecord(
                dateSchema,
                mapOf("due_date" to "2026-12-30")
            ).isSuccess
        )
        assertTrue(
            DynamicPageSchemaEngine.validateAndEncodeRecord(
                dateSchema,
                mapOf("due_date" to "2026-02-30")
            ).isFailure
        )
        assertTrue(
            DynamicPageSchemaEngine.validateAndEncodeRecord(
                dateSchema,
                mapOf("due_date" to "30/12/2026")
            ).isFailure
        )

        // Duplicate key fails schema validation
        val badSchema = DynamicPageSchemaDefinition(
            fields = listOf(
                DynamicFieldSchema(key = "title", label = "Title"),
                DynamicFieldSchema(key = "title", label = "Duplicate")
            )
        )
        assertTrue(DynamicPageSchemaEngine.validateSchema(badSchema).isFailure)
    }

    @Test
    fun controlledDevAdvisor_enforcesSecurityRulesAndApprovesCleanPatches() {
        val clean = ControlledDevAdvisor.createAndValidateProposal(
            targetComponent = "OfflineCommandProcessor",
            objective = "Add currency helper",
            originalSnippet = "val fee = 0",
            proposedSnippet = "val feePkr = 150"
        )
        assertEquals(DevProposalStatus.VALIDATED, clean.status)
        assertTrue(clean.unifiedDiff.contains("--- a/OfflineCommandProcessor"))
        assertTrue(clean.unifiedDiff.contains("+val feePkr = 150"))

        val approved = ControlledDevAdvisor.approveProposalForExport(clean)
        assertEquals(DevProposalStatus.APPROVED_FOR_EXPORT, approved.status)

        val dclBlocked = ControlledDevAdvisor.createAndValidateProposal(
            targetComponent = "PluginLoader",
            objective = "Load external dex",
            originalSnippet = "",
            proposedSnippet = "val loader = DexClassLoader(path, out, null, classLoader)"
        )
        assertEquals(DevProposalStatus.REJECTED, dclBlocked.status)
        assertTrue(dclBlocked.rejectionReason.contains("DexClassLoader"))
        assertEquals(DevProposalStatus.REJECTED, ControlledDevAdvisor.approveProposalForExport(dclBlocked).status)

        val shellBlocked = ControlledDevAdvisor.createAndValidateProposal(
            targetComponent = "Shell",
            objective = "Run cmd",
            originalSnippet = "",
            proposedSnippet = "Runtime.getRuntime().exec(\"rm -rf\")"
        )
        assertEquals(DevProposalStatus.REJECTED, shellBlocked.status)

        val secretBlocked = ControlledDevAdvisor.createAndValidateProposal(
            targetComponent = "ApiKey",
            objective = "Hardcode key",
            originalSnippet = "",
            proposedSnippet = "const val KEY = \"sk-1234567890abcdefghijklmno\""
        )
        assertEquals(DevProposalStatus.REJECTED, secretBlocked.status)
    }

    @Test
    fun offlineMessageQueuePolicy_determinesInitialStatusCorrectly() {
        val now = 1_700_000_000_000L

        // WhatsApp always requires manual final confirmation even if preApproved=true
        assertEquals(
            QueuedMessageStatus.WAITING_FOR_APPROVAL,
            OfflineMessageQueueManager.determineInitialStatus(
                channel = QueuedMessageChannel.WHATSAPP,
                scheduledAtMillis = now,
                nowMillis = now,
                preApproved = true,
                internetAvailable = true
            )
        )

        // Unapproved drafts on any channel wait for approval
        assertEquals(
            QueuedMessageStatus.WAITING_FOR_APPROVAL,
            OfflineMessageQueueManager.determineInitialStatus(
                channel = QueuedMessageChannel.SMS,
                scheduledAtMillis = now,
                nowMillis = now,
                preApproved = false,
                internetAvailable = true
            )
        )

        // Pre-approved future message becomes SCHEDULED
        assertEquals(
            QueuedMessageStatus.SCHEDULED,
            OfflineMessageQueueManager.determineInitialStatus(
                channel = QueuedMessageChannel.TELEGRAM,
                scheduledAtMillis = now + 60_000L,
                nowMillis = now,
                preApproved = true,
                internetAvailable = false
            )
        )

        // Pre-approved immediate online channel when offline waits for internet
        assertEquals(
            QueuedMessageStatus.WAITING_FOR_INTERNET,
            OfflineMessageQueueManager.determineInitialStatus(
                channel = QueuedMessageChannel.TELEGRAM,
                scheduledAtMillis = now,
                nowMillis = now,
                preApproved = true,
                internetAvailable = false
            )
        )

        // Pre-approved SMS even without internet enters PENDING (cellular path)
        assertEquals(
            QueuedMessageStatus.PENDING,
            OfflineMessageQueueManager.determineInitialStatus(
                channel = QueuedMessageChannel.SMS,
                scheduledAtMillis = now,
                nowMillis = now,
                preApproved = true,
                internetAvailable = false
            )
        )
    }

    @Test
    fun assistantReplyParser_parsesNewQueueAndDynamicPageTools() {
        val raw = """
            I drafted that Telegram message for you.
            <tool_call>{"tool":"queue_message","summary":"Queue Telegram message to Ali","params":{"channel":"TELEGRAM","recipient":"@ali","body":"Salam!","delayMinutes":"30","preApproved":"false"}}</tool_call>
        """.trimIndent()
        val parsed = AssistantReplyParser.parse(raw)
        assertNotNull(parsed.toolProposal)
        assertEquals("queue_message", parsed.toolProposal?.tool)
        assertEquals("TELEGRAM", parsed.toolProposal?.params?.get("channel"))
        assertFalse(parsed.visibleText.contains("<tool_call>"))
    }

    @Test
    fun offlineMessageQueueRecovery_handlesCrashedProcessingAndBackoff() {
        assertEquals(15_000L, OfflineMessageQueueManager.computeBackoffMillis(0))
        assertEquals(30_000L, OfflineMessageQueueManager.computeBackoffMillis(1))
        assertEquals(480_000L, OfflineMessageQueueManager.computeBackoffMillis(9))

        // Interrupted pre-approved SMS returns to PENDING and increments retryCount
        val crashedSms = QueuedMessageEntity(
            id = 1L,
            idempotencyKey = "k-sms",
            channel = QueuedMessageChannel.SMS.name,
            recipient = "03001112222",
            subject = "",
            body = "Hello",
            scheduledAtMillis = 1000L,
            status = QueuedMessageStatus.PROCESSING.name,
            retryCount = 0,
            maxRetries = 3,
            preApproved = true,
            requiresFinalConfirmation = false
        )
        val recoveredSms = OfflineMessageQueueManager.resolveCrashedProcessingMessage(crashedSms, internetAvailable = false)
        assertEquals(QueuedMessageStatus.PENDING.name, recoveredSms.status)
        assertEquals(1, recoveredSms.retryCount)

        // Interrupted Telegram when offline moves back to WAITING_FOR_INTERNET
        val crashedTg = crashedSms.copy(channel = QueuedMessageChannel.TELEGRAM.name)
        val recoveredTg = OfflineMessageQueueManager.resolveCrashedProcessingMessage(crashedTg, internetAvailable = false)
        assertEquals(QueuedMessageStatus.WAITING_FOR_INTERNET.name, recoveredTg.status)

        // Interrupted message with an external API id reconciles as SENT instead of re-sending
        val alreadyDispatched = crashedTg.copy(externalMessageId = "tg:991")
        val reconciled = OfflineMessageQueueManager.resolveCrashedProcessingMessage(alreadyDispatched, internetAvailable = true)
        assertEquals(QueuedMessageStatus.SENT.name, reconciled.status)

        // Reaching maxRetries marks FAILED permanently
        val exhausted = crashedSms.copy(retryCount = 2, maxRetries = 3)
        val failed = OfflineMessageQueueManager.resolveCrashedProcessingMessage(exhausted, internetAvailable = true)
        assertEquals(QueuedMessageStatus.FAILED.name, failed.status)
        assertEquals(3, failed.retryCount)
    }

    @Test
    fun controlledDevAdvisor_lcsDiffBraceValidationAndInspectedModulesWork() {
        assertTrue(ControlledDevAdvisor.inspectedModules.size >= 4)
        ControlledDevAdvisor.inspectedModules.forEach { mod ->
            assertTrue(mod.assetFileName.endsWith(".kt"))
            assertTrue(mod.path.endsWith(mod.assetFileName))
        }

        // LCS diff outputs real hunk headers and unchanged context lines
        val before = """
            package com.example
            fun greet(name: String): String {
                val label = "Hi"
                val json = "{\"ok\":true}"
                return "${'$'}label ${'$'}name"
            }
        """.trimIndent()
        val after = """
            package com.example
            fun greet(name: String): String {
                val label = "Salam"
                val json = "{\"ok\":true}"
                return "${'$'}label ${'$'}name"
            }
        """.trimIndent()
        val prop = ControlledDevAdvisor.createAndValidateProposal(
            targetComponent = "Sample.kt",
            objective = "Localized greeting",
            originalSnippet = before,
            proposedSnippet = after
        )
        assertEquals(DevProposalStatus.VALIDATED, prop.status)
        assertTrue(prop.unifiedDiff.contains("@@ "))
        assertTrue(prop.unifiedDiff.contains("-    val label = \"Hi\""))
        assertTrue(prop.unifiedDiff.contains("+    val label = \"Salam\""))
        assertFalse(prop.unifiedDiff.contains("-package com.example"))

        // Unbalanced braces in .kt files must be rejected cleanly
        val unbalanced = ControlledDevAdvisor.createAndValidateProposal(
            targetComponent = "Broken.kt",
            objective = "Missing closing brace",
            originalSnippet = "fun f() { }",
            proposedSnippet = "fun f() { if (true) { "
        )
        assertEquals(DevProposalStatus.REJECTED, unbalanced.status)
        assertTrue(unbalanced.rejectionReason.contains("brace", ignoreCase = true))

        // Identical source must be rejected with zero diff
        val unchanged = ControlledDevAdvisor.createAndValidateProposal(
            targetComponent = "Sample.kt",
            objective = "No-op",
            originalSnippet = before,
            proposedSnippet = before
        )
        assertEquals(DevProposalStatus.REJECTED, unchanged.status)

        assertEquals(4, PermissionTier.LEVEL_4_HIGH_IMPACT.level)
        assertEquals(1, PermissionTier.LEVEL_1_LOCAL_ROUTINE.level)
    }

    @Test
    fun sanitizeDiagnosticMessage_redactsBearerAndEncodedApiKeys() {
        val secret = "AIzaSyPlan+Leak/Test=12345"
        val encodedSecret = URLEncoder.encode(secret, "UTF-8")
        val sanitized = sanitizeDiagnosticMessage(
            "Authorization: Bearer token123456; key=$encodedSecret; raw=$secret",
            secret
        )
        assertFalse(sanitized.contains(secret))
        assertFalse(sanitized.contains(encodedSecret))
        assertTrue(sanitized.contains("Bearer [REDACTED]"))
        assertTrue(sanitized.contains("key=[REDACTED]"))
    }
    @Test
    fun financeInputRules_rejectNonFiniteAndOutOfRangeValues() {
        assertTrue(FinanceInputRules.isValidTransaction("Internet bill", 2500.0))
        assertFalse(FinanceInputRules.isValidTransaction("Internet bill", 0.0))
        assertFalse(FinanceInputRules.isValidTransaction("Internet bill", Double.NaN))
        assertFalse(FinanceInputRules.isValidTransaction("Internet bill", Double.POSITIVE_INFINITY))
        assertFalse(FinanceInputRules.isValidTransaction("   ", 100.0))

        assertTrue(FinanceInputRules.isValidMonthlyBudget(50_000.0))
        assertFalse(FinanceInputRules.isValidMonthlyBudget(-1.0))
        assertFalse(FinanceInputRules.isValidMonthlyBudget(Double.NaN))
        assertFalse(FinanceInputRules.isValidMonthlyBudget(Double.POSITIVE_INFINITY))
        assertFalse(FinanceInputRules.isValidMonthlyBudget(Double.MAX_VALUE))

        assertTrue(FinanceInputRules.isValidCategoryBudget("Food", 12_000.0))
        assertFalse(FinanceInputRules.isValidCategoryBudget(" ", 12_000.0))
        assertFalse(FinanceInputRules.isValidCategoryBudget("Food", 0.0))
        assertFalse(FinanceInputRules.isValidCategoryBudget("Food", Double.NaN))
        assertFalse(FinanceInputRules.isValidCategoryBudget("Food", Double.POSITIVE_INFINITY))

        assertTrue(FinanceInputRules.isValidSavingsGoal("Emergency fund", 100_000.0, 5_000.0))
        assertTrue(FinanceInputRules.isValidSavingsGoal("Emergency fund", 100_000.0, 0.0))
        assertFalse(FinanceInputRules.isValidSavingsGoal("Emergency fund", 100_000.0, -1.0))
        assertFalse(FinanceInputRules.isValidSavingsGoal("Emergency fund", 100_000.0, 100_000.01))
        assertTrue(FinanceInputRules.isValidSavingsGoal("Emergency fund", 100_000.0, 100_000.0))
        assertFalse(FinanceInputRules.isValidSavingsGoal("Emergency fund", Double.NaN, 0.0))
        assertFalse(FinanceInputRules.isValidSavingsGoal("", 100_000.0, 0.0))

        assertTrue(FinanceInputRules.isValidContribution(1.0))
        assertFalse(FinanceInputRules.isValidContribution(0.0))
        assertFalse(FinanceInputRules.isValidContribution(Double.NEGATIVE_INFINITY))
    }
}
