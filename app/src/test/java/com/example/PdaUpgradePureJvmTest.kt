package com.example

import com.example.core.ai.AgentActivityState
import com.example.core.ai.AgentStepLog
import com.example.core.ai.AgentStepStatus
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.AttachmentType
import com.example.core.ai.ChatAttachment
import com.example.core.ai.ChatAttachmentCodec
import com.example.core.ai.GeminiRestAdapter
import com.example.core.ai.OpenAiCompatibleAdapter
import com.example.core.knowledge.KnowledgeDocumentExtractor
import com.example.core.offline.LocalLlmManager
import com.example.core.security.SecurityCenterManager
import com.example.core.sharing.ConversationExporter
import com.example.core.voice.VoiceController
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.ChatMessageEntity
import com.example.ui.assistant.AssistantViewModel
import com.example.ui.assistant.VoiceCaptureMode
import com.example.ui.components.MarkdownBlock
import com.example.ui.components.parseMarkdownBlocks
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class PdaUpgradePureJvmTest {

    @Test
    fun markdownParser_parsesPipeTablesHeadingsListsQuotesAndCodeBlocks() {
        val md = """
            # Release Summary

            | Feature | Status | Notes |
            | :--- | :---: | ---: |
            | Tables | Ready | Fast |
            | Export | PDF | Local |

            - First bullet
            1. Step one
            > Quoted note
            ---
            ```kotlin
            println("PDA")
            ```
        """.trimIndent()

        val blocks = parseMarkdownBlocks(md)
        assertTrue(blocks.any { it is MarkdownBlock.Heading && it.level == 1 && it.text == "Release Summary" })
        val table = blocks.filterIsInstance<MarkdownBlock.TableBlock>().first()
        assertEquals(listOf("Feature", "Status", "Notes"), table.headers)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("Tables", "Ready", "Fast"), table.rows[0])
        assertTrue(blocks.any { it is MarkdownBlock.BulletItem && it.text == "First bullet" })
        assertTrue(blocks.any { it is MarkdownBlock.NumberedItem && it.number == "1" })
        assertTrue(blocks.any { it is MarkdownBlock.QuoteBlock && it.text == "Quoted note" })
        assertTrue(blocks.contains(MarkdownBlock.DividerBlock))
        assertTrue(blocks.any { it is MarkdownBlock.CodeBlock && it.language == "kotlin" && it.code.contains("PDA") })
    }

    @Test
    fun voiceTwoButtonEvaluationAndSpeechCleaner_behaveStrictlyAsDesigned() {
        val editRes = AssistantViewModel.evaluateVoiceTranscript(
            VoiceCaptureMode.RECORDING_FOR_EDIT,
            "  Draft my weekly report  "
        )
        assertEquals(VoiceCaptureMode.PENDING_REVIEW, editRes.first)
        assertEquals("Draft my weekly report", editRes.second)

        val sendRes = AssistantViewModel.evaluateVoiceTranscript(
            VoiceCaptureMode.RECORDING_FOR_DIRECT_SEND,
            "Show today's tasks"
        )
        assertEquals(VoiceCaptureMode.WAITING_SEND, sendRes.first)
        assertEquals("Show today's tasks", sendRes.second)

        val emptyRes = AssistantViewModel.evaluateVoiceTranscript(
            VoiceCaptureMode.RECORDING_FOR_DIRECT_SEND,
            "   "
        )
        assertEquals(VoiceCaptureMode.ERROR, emptyRes.first)
        assertEquals("", emptyRes.second)

        val cleaned = VoiceController.cleanMarkdownForSpeech(
            "## Summary\n- **Done** `code`\n```kotlin\nval x = 1\n```"
        )
        assertFalse(cleaned.contains("##"))
        assertFalse(cleaned.contains("**"))
        assertTrue(cleaned.contains("code block omitted"))
    }

    @Test
    fun chatAttachmentCodec_andUntrustedDocWrapper_preserveMetadataSafely() {
        val longAttachment = ChatAttachment(
            id = "att1",
            title = "report.docx",
            type = AttachmentType.DOCUMENT,
            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            extractedText = "X".repeat(2000),
            imageBase64 = "SHOULD_NOT_BE_SERIALIZED"
        )
        val decoded = ChatAttachmentCodec.decode(ChatAttachmentCodec.encode(listOf(longAttachment)))
        assertEquals(1, decoded.size)
        assertEquals(600, decoded.first().extractedText.length)
        assertEquals("", decoded.first().imageBase64)

        val wrapped = KnowledgeDocumentExtractor.wrapUntrustedDocumentForAi(
            title = "invoice.txt",
            body = "Total 900 PKR",
            userQuestion = "What is total?"
        )
        assertTrue(wrapped.contains("<untrusted_external_document"))
        assertTrue(wrapped.contains("Total 900 PKR"))
        assertTrue(wrapped.contains("What is total?"))
    }

    @Test
    fun multimodalAdapters_sendVisionPayloadsAndModelOverride() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        var capturedOpenAiBody = ""
        var capturedGeminiBody = ""
        var capturedGeminiPath = ""
        try {
            server.createContext("/v1/chat/completions") { ex ->
                capturedOpenAiBody = ex.requestBody.bufferedReader().readText()
                val resp = """{"choices":[{"message":{"content":"OpenAI vision ok"}}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/v1beta/") { ex ->
                capturedGeminiPath = ex.requestURI.toString()
                capturedGeminiBody = ex.requestBody.bufferedReader().readText()
                val resp = """{"candidates":[{"content":{"parts":[{"text":"Gemini vision ok"}]}}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()

            val attachments = listOf(
                ChatAttachment(
                    id = "img1",
                    title = "receipt.jpg",
                    type = AttachmentType.IMAGE,
                    mimeType = "image/jpeg",
                    imageBase64 = "AQID"
                ),
                ChatAttachment(
                    id = "doc1",
                    title = "notes.txt",
                    type = AttachmentType.DOCUMENT,
                    mimeType = "text/plain",
                    extractedText = "Invoice #992 total 450 PKR"
                )
            )

            val openAiConfig = AiProviderConfigEntity(
                name = "Test OpenAI",
                providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                baseUrl = "http://127.0.0.1:$port/v1",
                authMethod = AiAuthMethod.NONE.name,
                modelName = "gpt-4o-mini"
            )
            val openAiReply = OpenAiCompatibleAdapter().streamChat(
                config = openAiConfig,
                apiKey = null,
                history = emptyList(),
                userMessage = "Summarize this",
                systemInstructionText = "System",
                attachments = attachments,
                modelOverride = "gpt-4o",
                onPartialText = {}
            )
            assertEquals("OpenAI vision ok", openAiReply)
            assertTrue(capturedOpenAiBody.contains("\"model\":\"gpt-4o\""))
            assertTrue(capturedOpenAiBody.contains("data:image/jpeg;base64,AQID"))
            assertTrue(capturedOpenAiBody.contains("Invoice #992 total 450 PKR"))

            val geminiConfig = AiProviderConfigEntity(
                name = "Test Gemini REST",
                providerType = AiProviderKind.GEMINI_REST.name,
                baseUrl = "http://127.0.0.1:$port/v1beta",
                endpointPath = "",
                authMethod = AiAuthMethod.NONE.name,
                modelName = "gemini-2.5-flash"
            )
            val geminiReply = GeminiRestAdapter().streamChat(
                config = geminiConfig,
                apiKey = null,
                history = emptyList(),
                userMessage = "Read receipt",
                systemInstructionText = "System",
                attachments = attachments,
                modelOverride = "gemini-2.5-pro",
                onPartialText = {}
            )
            assertEquals("Gemini vision ok", geminiReply)
            assertTrue(capturedGeminiPath.contains("gemini-2.5-pro"))
            assertTrue(capturedGeminiBody.contains("\"inlineData\""))
            assertTrue(capturedGeminiBody.contains("\"data\":\"AQID\""))
            assertTrue(capturedGeminiBody.contains("Invoice #992 total 450 PKR"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun exporterTextMarkdownFormatters_andToolCatalog_workAccurately() {
        val attJson = ChatAttachmentCodec.encode(
            listOf(
                ChatAttachment(
                    id = "a1",
                    title = "budget.xlsx",
                    type = AttachmentType.DOCUMENT,
                    mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                )
            )
        )
        val messages = listOf(
            ChatMessageEntity(
                conversationId = 1L,
                role = "USER",
                content = "Check my budget",
                attachmentsJson = attJson,
                timestampMillis = 1_700_000_000_000L
            ),
            ChatMessageEntity(
                conversationId = 1L,
                role = "ASSISTANT",
                content = "| Item | PKR |\n|---|---|\n| Rent | 25000 |",
                providerMeta = "Gemini 2.5 Flash",
                timestampMillis = 1_700_000_005_000L
            )
        )

        val txt = ConversationExporter.formatAsPlainText("Monthly Review", messages)
        assertTrue(txt.contains("Monthly Review"))
        assertTrue(txt.contains("budget.xlsx"))
        assertTrue(txt.contains("Gemini 2.5 Flash"))

        val md = ConversationExporter.formatAsMarkdown("Monthly Review", messages)
        assertTrue(md.contains("# Monthly Review"))
        assertTrue(md.contains("`budget.xlsx`"))

        assertTrue(AgentToolRegistry.toolCatalog.size >= 30)
        val readTools = AgentToolRegistry.toolCatalog.filter { it.isReadOnly }.map { it.name }.toSet()
        assertTrue(readTools.contains("list_tasks"))
        assertTrue(readTools.contains("search_notes"))
        assertTrue(readTools.contains("search_memories"))
        assertTrue(readTools.contains("search_conversations"))
        assertTrue(readTools.contains("summarize_finance_month"))

        val state = AgentActivityState(
            isRunning = true,
            currentOperation = "Inspecting notes",
            steps = listOf(
                AgentStepLog(
                    id = "s1",
                    stepNumber = 1,
                    toolName = "search_notes",
                    summary = "Search notes",
                    status = AgentStepStatus.COMPLETED,
                    resultMessage = "2 notes found",
                    verified = true
                )
            )
        )
        assertEquals(1, state.steps.size)
        assertEquals(AgentStepStatus.COMPLETED, state.steps.first().status)
    }

    @Test
    fun localLlmValidationAndSecurityRedactionHelpers_enforceStrictRules() {
        val okModel = LocalLlmManager.validateModelFormat("gemma3-1b-it-int4.litertlm?download=true")
        assertTrue(okModel.isSuccess)

        val rejectedGguf = LocalLlmManager.validateModelFormat("llama-3.2-1b.gguf")
        assertTrue(rejectedGguf.isFailure)
        assertTrue(rejectedGguf.exceptionOrNull()?.message?.contains("GGUF", ignoreCase = true) == true)

        val rejectedBin = LocalLlmManager.validateModelFormat("weights.bin")
        assertTrue(rejectedBin.isFailure)

        assertEquals("LOCAL_HASH_ONLY", LocalLlmManager.classifyChecksumStatus("", "abc123"))
        assertEquals("VERIFIED", LocalLlmManager.classifyChecksumStatus("ABC123", "abc123"))
        assertEquals("FAILED_CHECKSUM", LocalLlmManager.classifyChecksumStatus("deadbeef", "abc123"))

        assertTrue(SecurityCenterManager.isRestrictedSecurityKey("code_a"))
        assertTrue(SecurityCenterManager.isRestrictedSecurityKey("Code B"))
        assertTrue(SecurityCenterManager.isRestrictedSecurityKey("recovery_code"))
        assertFalse(SecurityCenterManager.isRestrictedSecurityKey("theme"))

        assertTrue(SecurityCenterManager.containsSensitiveSecurityMaterial("leak v1:120000:salt:hash"))
        assertTrue(SecurityCenterManager.containsSensitiveSecurityMaterial("leak v1s1:120000:salt:hash"))
        assertTrue(SecurityCenterManager.containsSensitiveSecurityMaterial("slot image_studio_api_key"))
        assertFalse(SecurityCenterManager.containsSensitiveSecurityMaterial("Normal user setting changed"))

        val auth401 = LocalLlmManager.formatHttpErrorMessage(401)
        val auth403 = LocalLlmManager.formatHttpErrorMessage(403)
        assertTrue(auth401.contains("401") && auth401.contains("authentication", ignoreCase = true))
        assertTrue(auth403.contains("403") && auth403.contains("gated", ignoreCase = true))

        val lowSpace = LocalLlmManager.checkAvailableStorage(
            requiredBytes = 500L * 1024L * 1024L,
            availableBytes = 100L * 1024L * 1024L
        )
        assertTrue(lowSpace.isFailure)
        assertTrue(lowSpace.exceptionOrNull()?.message.orEmpty().contains("Insufficient free storage"))

        val enoughSpace = LocalLlmManager.checkAvailableStorage(
            requiredBytes = 50L * 1024L * 1024L,
            availableBytes = 512L * 1024L * 1024L
        )
        assertTrue(enoughSpace.isSuccess)
    }

    @Test
    fun combineVoiceDictation_streamsIntoExistingComposerPreservingPrefix() {
        assertEquals("Hello PDA", AssistantViewModel.combineVoiceDictation("", "  Hello PDA  "))
        assertEquals("Draft: check weather", AssistantViewModel.combineVoiceDictation("Draft:", "check weather"))
        assertEquals("Draft:\ncheck weather", AssistantViewModel.combineVoiceDictation("Draft:\n", "check weather"))
        assertEquals("Existing text", AssistantViewModel.combineVoiceDictation("Existing text", "   "))
    }
}
