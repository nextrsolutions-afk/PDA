package com.example

import com.example.core.ai.AssistantReplyParser
import com.example.core.ai.CustomRestAdapter
import com.example.core.ai.GeminiRestAdapter
import com.example.core.ai.JsonPathExtractor
import com.example.core.ai.OpenAiCompatibleAdapter
import com.example.core.ai.PrivacyRedactor
import com.example.core.automation.AutomationEngine
import com.example.core.notifications.ReminderScheduler
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.AiRequestFormat
import com.example.data.local.entity.AutomationConditionType
import com.example.data.local.entity.AutomationRuleEntity
import com.example.data.local.entity.AutomationTriggerType
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.FinanceTransactionEntity
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TransactionType
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.TimeUnit

class PdaDomainAndMathTest {

    @Test
    fun financeSummary_calculatesAccuratePkrTotalsAndCategoryBreakdown() {
        val targetMonth = YearMonth.of(2026, 12)
        val dec1 = targetMonth.atDay(1).toEpochDay()
        val dec5 = targetMonth.atDay(5).toEpochDay()
        val nov20 = targetMonth.minusMonths(1).atDay(20).toEpochDay()

        val transactions = listOf(
            FinanceTransactionEntity(type = TransactionType.INCOME.name, amountPkr = 120000.0, category = "Salary", title = "Dec Salary", dateEpochDay = dec1),
            FinanceTransactionEntity(type = TransactionType.EXPENSE.name, amountPkr = 15000.0, category = "Food", title = "Groceries", dateEpochDay = dec5),
            FinanceTransactionEntity(type = TransactionType.EXPENSE.name, amountPkr = 5000.0, category = "Food", title = "Dinner", dateEpochDay = dec5),
            FinanceTransactionEntity(type = TransactionType.EXPENSE.name, amountPkr = 3000.0, category = "Transport", title = "Fuel", dateEpochDay = dec5),
            FinanceTransactionEntity(type = TransactionType.EXPENSE.name, amountPkr = 10000.0, category = "Rent", title = "Old Expense", dateEpochDay = nov20)
        )

        val summary = LifeModulesRepository.computeFinanceSummary(transactions, targetMonth)
        assertEquals(120000.0, summary.totalIncomePkr, 0.01)
        assertEquals(33000.0, summary.totalExpensePkr, 0.01)
        assertEquals(87000.0, summary.netBalancePkr, 0.01)
        assertEquals(120000.0, summary.monthlyIncomePkr, 0.01)
        assertEquals(23000.0, summary.monthlyExpensePkr, 0.01)
        assertEquals(20000.0, summary.categoryExpensesPkr["Food"] ?: 0.0, 0.01)
        assertEquals(3000.0, summary.categoryExpensesPkr["Transport"] ?: 0.0, 0.01)
    }

    @Test
    fun habitStreak_countsConsecutiveDaysFromTodayOrYesterday() {
        val today = 20000L
        val days = setOf(today, today - 1, today - 2, today - 4)
        assertEquals(3, ProductivityRepository.calculateHabitStreak(days, today))

        val yesterdayOnly = setOf(today - 1, today - 2)
        assertEquals(2, ProductivityRepository.calculateHabitStreak(yesterdayOnly, today))

        val broken = setOf(today - 2, today - 3)
        assertEquals(0, ProductivityRepository.calculateHabitStreak(broken, today))
    }

    @Test
    fun reminderLogic_computesNonNegativeDelayAndNextRecurrence() {
        assertEquals(0L, ReminderScheduler.computeDelayMillis(1000L, 5000L))
        assertEquals(60000L, ReminderScheduler.computeDelayMillis(65000L, 5000L))

        val base = 1_700_000_000_000L
        assertNull(ReminderScheduler.computeNextRecurrenceMillis(base, RecurrenceType.NONE))
        assertEquals(
            base + TimeUnit.DAYS.toMillis(1),
            ReminderScheduler.computeNextRecurrenceMillis(base, RecurrenceType.DAILY)
        )
        assertEquals(
            base + TimeUnit.DAYS.toMillis(7),
            ReminderScheduler.computeNextRecurrenceMillis(base, RecurrenceType.WEEKLY)
        )
    }

    @Test
    fun assistantReplyParser_extractsSingleAndMultiStepToolProposals() {
        val raw = """
            I can add that study task for tomorrow.
            <tool_call>{"tool":"create_task","summary":"Create task 'Study Kotlin'","requiresConfirmation":true,"params":{"title":"Study Kotlin","priority":"HIGH","dueDaysFromToday":"1"}}</tool_call>
        """.trimIndent()

        val parsed = AssistantReplyParser.parse(raw)
        assertEquals("I can add that study task for tomorrow.", parsed.visibleText)
        assertNotNull(parsed.toolProposal)
        assertEquals("create_task", parsed.toolProposal?.tool)
        assertEquals("Study Kotlin", parsed.toolProposal?.params?.get("title"))

        val multiRaw = """
            Here is your 2-step plan:
            <tool_calls>[{"tool":"create_task","summary":"Add study task","params":{"title":"Study"}},{"tool":"create_reminder","summary":"Set daily reminder","params":{"title":"Study now","minutesFromNow":"60"}}]</tool_calls>
        """.trimIndent()
        val multiParsed = AssistantReplyParser.parse(multiRaw)
        assertEquals("Here is your 2-step plan:", multiParsed.visibleText)
        assertEquals(2, multiParsed.toolProposals.size)
        assertEquals("create_reminder", multiParsed.toolProposals[1].tool)

        val partial = "Sure! <tool_calls>[{\"tool\":\"create_task\""
        assertEquals("Sure!", AssistantReplyParser.stripToolTagForDisplay(partial))
    }

    @Test
    fun assistantReplyParser_handlesMalformedToolJsonSafely() {
        val raw = "Hello there <tool_call>{bad json</tool_call>"
        val parsed = AssistantReplyParser.parse(raw)
        assertEquals("Hello there", parsed.visibleText)
        assertNull(parsed.toolProposal)
    }

    @Test
    fun privacyRedactor_redactsSensitiveIdentifiers() {
        val input = "Meeting on 2026-12-03 budget 1200 PKR. Contact ali@example.com or 0300-1234567, +92 300 1234567, CNIC 12345-1234567-1, card 4111 2222 3333 4444."
        val redacted = PrivacyRedactor.redact(input)
        assertTrue(redacted.contains("2026-12-03"))
        assertTrue(redacted.contains("1200 PKR"))
        assertFalse(redacted.contains("ali@example.com"))
        assertFalse(redacted.contains("0300-1234567"))
        assertFalse(redacted.contains("12345-1234567-1"))
        assertFalse(redacted.contains("4111"))
        assertTrue(redacted.contains("[REDACTED_EMAIL]"))
        assertTrue(redacted.contains("[REDACTED_PHONE]"))
        assertTrue(redacted.contains("[REDACTED_ID]"))
        assertTrue(redacted.contains("[REDACTED_CARD]"))
    }

    @Test
    fun keystoreHelpers_maskSecretsAndEnforceHttps() {
        assertEquals("Not configured", KeystoreCryptoManager.maskSecret(""))
        assertEquals("••••••", KeystoreCryptoManager.maskSecret("1234"))
        assertEquals("••••••wxyz", KeystoreCryptoManager.maskSecret("sk-abcdefghwxyz"))

        assertTrue(KeystoreCryptoManager.validateHttpsEndpoint("https://api.openai.com").isSuccess)
        assertTrue(KeystoreCryptoManager.validateHttpsEndpoint("http://127.0.0.1:8080").isSuccess)
        assertTrue(KeystoreCryptoManager.validateHttpsEndpoint("http://insecure.example.com").isFailure)
    }

    @Test
    fun jsonPathExtractor_resolvesNestedObjectsAndArrays() {
        val payload = """{"choices":[{"message":{"content":"Salam from PDA"}}]}"""
        assertEquals("Salam from PDA", JsonPathExtractor.extract(payload, "choices[0].message.content"))
        assertNull(JsonPathExtractor.extract(payload, "choices[2].message.content"))
    }

    @Test
    fun automationEngine_evaluatesConditionsAndSchedulesNextTrigger() {
        val today = LocalDate.now().toEpochDay()
        val yesterday = today - 1
        val overdueTask = TaskEntity(title = "Overdue", isCompleted = false, dueDateEpochDay = yesterday)
        assertTrue(
            AutomationEngine.evaluateCondition(
                conditionType = AutomationConditionType.IF_OVERDUE_TASKS,
                tasks = listOf(overdueTask),
                goals = emptyList(),
                events = emptyList(),
                habits = emptyList(),
                habitLogs = emptyList(),
                transactions = emptyList(),
                monthlyBudgetPkr = 50000.0,
                todayEpochDay = today
            )
        )
        val rule = AutomationRuleEntity(
            name = "Daily Digest",
            triggerType = AutomationTriggerType.DAILY.name,
            hourOfDay = 8,
            minuteOfDay = 30
        )
        val nextDaily = AutomationEngine.computeNextTriggerMillis(rule, System.currentTimeMillis())
        assertTrue(nextDaily > System.currentTimeMillis())
    }

    @Test
    fun aiProviderAdapters_performRealLocalHttpRoundTripsAndHandleErrors() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/v1/chat/completions") { exchange ->
                val auth = exchange.requestHeaders.getFirst("Authorization")
                if (auth != "Bearer test-openai-key") {
                    val err = """{"error":{"message":"Unauthorized"}}""".toByteArray()
                    exchange.sendResponseHeaders(401, err.size.toLong())
                    exchange.responseBody.use { it.write(err) }
                } else {
                    val body = """{"choices":[{"message":{"content":"OpenAI adapter OK"}}]}""".toByteArray()
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
            }
            server.createContext("/v1beta/models/gemini-test:generateContent") { exchange ->
                val body = """{"candidates":[{"content":{"parts":[{"text":"Gemini REST OK"}]}}]}""".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.createContext("/custom") { exchange ->
                val body = """{"data":{"answer":"Custom REST OK"}}""".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()

            val baseUrl = "http://127.0.0.1:$port"

            val openAiAdapter = OpenAiCompatibleAdapter()
            val openAiCfg = AiProviderConfigEntity(
                name = "Local OpenAI",
                providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                baseUrl = baseUrl,
                endpointPath = "/v1/chat/completions",
                authMethod = AiAuthMethod.BEARER_TOKEN.name,
                modelName = "gpt-test",
                requestFormat = AiRequestFormat.OPENAI_CHAT.name
            )
            val openAiOk = openAiAdapter.testConnection(openAiCfg, "test-openai-key")
            assertTrue(openAiOk.success)
            assertEquals("OpenAI adapter OK", openAiOk.sampleReply)

            val openAiUnauthorized = openAiAdapter.testConnection(openAiCfg, "wrong-key")
            assertFalse(openAiUnauthorized.success)

            val geminiAdapter = GeminiRestAdapter()
            val geminiCfg = AiProviderConfigEntity(
                name = "Local Gemini REST",
                providerType = AiProviderKind.GEMINI_REST.name,
                baseUrl = baseUrl,
                endpointPath = "/v1beta/models/gemini-test:generateContent",
                authMethod = AiAuthMethod.API_KEY_HEADER.name,
                authHeaderName = "x-goog-api-key",
                modelName = "gemini-test",
                requestFormat = AiRequestFormat.GEMINI_GENERATE_CONTENT.name
            )
            val geminiRes = geminiAdapter.testConnection(geminiCfg, "gem-key")
            assertTrue(geminiRes.success)
            assertEquals("Gemini REST OK", geminiRes.sampleReply)

            val customAdapter = CustomRestAdapter()
            val customCfg = AiProviderConfigEntity(
                name = "Local Custom",
                providerType = AiProviderKind.CUSTOM_REST.name,
                baseUrl = baseUrl,
                endpointPath = "/custom",
                authMethod = AiAuthMethod.NONE.name,
                modelName = "custom-1",
                requestFormat = AiRequestFormat.CUSTOM_JSON_TEMPLATE.name,
                requestBodyTemplate = """{"q":"{{prompt}}","model":"{{model}}"}""",
                responseJsonPath = "data.answer"
            )
            val customRes = customAdapter.testConnection(customCfg, null)
            assertTrue(customRes.success)
            assertEquals("Custom REST OK", customRes.sampleReply)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun openAiAdapter_streamsSseHistoryReasoningPayloadsAndMidStreamErrors() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        var capturedReasoningPayload = ""
        try {
            server.createContext("/v1/chat/completions") { exchange ->
                val reqBody = exchange.requestBody.bufferedReader().readText()
                val reqJson = Json.parseToJsonElement(reqBody).jsonObject
                val model = reqJson["model"]?.jsonPrimitive?.content ?: ""
                if (model == "o3-mini") {
                    capturedReasoningPayload = reqBody
                }
                val lastUser = reqJson["messages"]?.jsonArray?.lastOrNull()?.jsonObject
                    ?.get("content")?.jsonPrimitive?.content.orEmpty()
                if (lastUser == "trigger-sse-error") {
                    exchange.responseHeaders.add("Content-Type", "text/event-stream")
                    val sseErr = "data: {\"error\":{\"message\":\"Rate limit mid-stream\"}}\n\n".toByteArray()
                    exchange.sendResponseHeaders(200, sseErr.size.toLong())
                    exchange.responseBody.use { it.write(sseErr) }
                } else {
                    exchange.responseHeaders.add("Content-Type", "text/event-stream")
                    val sse = buildString {
                        append("data: {\"choices\":[{\"delta\":{\"content\":\"Hello \"}}]}\n\n")
                        append("data: {\"choices\":[{\"delta\":{\"content\":\"OpenAI!\"}}]}\n\n")
                        append("data: [DONE]\n\n")
                    }.toByteArray()
                    exchange.sendResponseHeaders(200, sse.size.toLong())
                    exchange.responseBody.use { it.write(sse) }
                }
            }
            server.createContext("/v1/models") { exchange ->
                val resp = """{"data":[{"id":"gpt-4o-mini"},{"id":"o3-mini"}]}""".toByteArray()
                exchange.sendResponseHeaders(200, resp.size.toLong())
                exchange.responseBody.use { it.write(resp) }
            }
            server.start()

            val adapter = OpenAiCompatibleAdapter()
            val cfg = AiProviderConfigEntity(
                name = "OpenAI Reasoning",
                providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                baseUrl = "http://127.0.0.1:$port/v1",
                endpointPath = "/chat/completions",
                authMethod = AiAuthMethod.BEARER_TOKEN.name,
                modelName = "o3-mini",
                temperature = 0.7f,
                maxTokens = 1024
            )
            val partials = mutableListOf<String>()
            val history = listOf(
                ChatMessageEntity(conversationId = 1L, role = "USER", content = "Earlier question"),
                ChatMessageEntity(conversationId = 1L, role = "ASSISTANT", content = "Earlier answer")
            )
            val full = adapter.streamChat(cfg, "sk-test", history, "Hi", "Sys", onPartialText = { partials += it })
            assertEquals("Hello OpenAI!", full)
            assertEquals(listOf("Hello ", "Hello OpenAI!"), partials)
            assertTrue(capturedReasoningPayload.contains("\"max_completion_tokens\""))
            assertFalse(capturedReasoningPayload.contains("\"max_tokens\""))
            assertFalse(capturedReasoningPayload.contains("\"temperature\""))
            assertTrue(capturedReasoningPayload.contains("Earlier question"))

            val models = adapter.fetchAvailableModels(cfg, "sk-test")
            assertEquals(listOf("gpt-4o-mini", "o3-mini"), models)

            var streamErrMsg = ""
            try {
                adapter.streamChat(cfg, "sk-test", emptyList(), "trigger-sse-error", "Sys") {}
            } catch (e: IllegalStateException) {
                streamErrMsg = e.message.orEmpty()
            }
            assertTrue(streamErrMsg.contains("Rate limit mid-stream"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun geminiRestAdapter_streamsSseAndReportsSafetyBlocks() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/v1beta/models/gemini-2.5-flash:streamGenerateContent") { exchange ->
                val reqBody = exchange.requestBody.bufferedReader().readText()
                if (reqBody.contains("unsafe-test")) {
                    exchange.responseHeaders.add("Content-Type", "text/event-stream")
                    val blocked = "data: {\"candidates\":[{\"finishReason\":\"SAFETY\"}]}\n\n".toByteArray()
                    exchange.sendResponseHeaders(200, blocked.size.toLong())
                    exchange.responseBody.use { it.write(blocked) }
                } else {
                    exchange.responseHeaders.add("Content-Type", "text/event-stream")
                    val sse = buildString {
                        append("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Gemini \"}]}}]}\n\n")
                        append("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Stream OK\"}]}}]}\n\n")
                    }.toByteArray()
                    exchange.sendResponseHeaders(200, sse.size.toLong())
                    exchange.responseBody.use { it.write(sse) }
                }
            }
            server.createContext("/v1beta/models") { exchange ->
                val resp = """{"models":[{"name":"models/gemini-2.5-flash"},{"name":"models/gemini-2.5-pro"}]}""".toByteArray()
                exchange.sendResponseHeaders(200, resp.size.toLong())
                exchange.responseBody.use { it.write(resp) }
            }
            server.start()

            val adapter = GeminiRestAdapter()
            val cfg = AiProviderConfigEntity(
                name = "Gemini REST Stream",
                providerType = AiProviderKind.GEMINI_REST.name,
                baseUrl = "http://127.0.0.1:$port/v1beta",
                endpointPath = "",
                authMethod = AiAuthMethod.API_KEY_HEADER.name,
                authHeaderName = "x-goog-api-key",
                modelName = "gemini-2.5-flash"
            )
            val partials = mutableListOf<String>()
            val reply = adapter.streamChat(cfg, "gem-key", emptyList(), "Hello", "Sys") { partials += it }
            assertEquals("Gemini Stream OK", reply)
            assertEquals(listOf("Gemini ", "Gemini Stream OK"), partials)

            val models = adapter.fetchAvailableModels(cfg, "gem-key")
            assertEquals(listOf("gemini-2.5-flash", "gemini-2.5-pro"), models)

            var safetyErr = ""
            try {
                adapter.streamChat(cfg, "gem-key", emptyList(), "unsafe-test", "Sys") {}
            } catch (e: IllegalStateException) {
                safetyErr = e.message.orEmpty()
            }
            assertTrue(safetyErr.contains("SAFETY"))
        } finally {
            server.stop(0)
        }
    }
}
