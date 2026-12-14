package com.example

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.core.security.SecurityScope
import com.example.data.local.entity.MemoryCategory
import com.example.data.local.entity.MemoryEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private fun waitForTag(tag: String) {
        composeRule.waitUntil(
            timeoutMillis = 30_000L,
            conditionDescription = "Expected Compose test tag '$tag' after navigation"
        ) {
            composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun expandedComposerShowsLargeEditorAndKeepsDraftWhenClosed() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("assistant_expand_composer").performClick()
        composeRule.onNodeWithTag("assistant_expanded_composer").assertIsDisplayed()
        composeRule.onNodeWithTag("assistant_expanded_message_input")
            .performTextInput("This is a longer draft message for PDA.")
        composeRule.onNodeWithText("Done").performClick()
        composeRule.onNodeWithTag("assistant_message_input")
            .assertIsDisplayed()
        composeRule.onNodeWithText(
            "This is a longer draft message for PDA.",
            substring = true
        ).assertIsDisplayed()
    }

    @Test
    fun readStringFromContext_returnsPda() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("PDA", appName)
    }

    @Test
    fun chatFirstDrawerNavigation_opensLibrarySearchSettingsAndAutomation() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("assistant_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("assistant_message_input").assertIsDisplayed()

        // Main navigation is intentionally drawer-based; no bottom-tab navigation.
        composeRule.onNodeWithTag("drawer_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pda_navigation_drawer").assertIsDisplayed()
        composeRule.onNodeWithTag("drawer_library").performClick()
        composeRule.waitForIdle()
        waitForTag("library_screen")
        composeRule.onNodeWithTag("library_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("top_back_button").performClick()
        waitForTag("drawer_menu_button")

        composeRule.onNodeWithTag("drawer_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_search").performClick()
        composeRule.waitForIdle()
        waitForTag("global_search_screen")
        composeRule.onNodeWithTag("global_search_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("top_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_settings").performClick()
        composeRule.waitForIdle()
        waitForTag("settings_screen")
        composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("top_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_automations").performClick()
        composeRule.waitForIdle()
        waitForTag("automation_screen")
        composeRule.onNodeWithTag("automation_screen").assertIsDisplayed()
    }

    @Test
    fun drawerSearchAndSettingsSearch_workEndToEnd() {
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("drawer_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_search").performClick()
        composeRule.waitForIdle()
        waitForTag("global_search_screen")
        composeRule.onNodeWithTag("global_search_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("global_search_input").performTextInput("pda")

        composeRule.onNodeWithTag("top_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_search_input").performTextInput("privacy")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_screen")
            .performScrollToNode(hasTestTag("settings_section_privacy"))
        composeRule.onNodeWithTag("settings_section_privacy").assertIsDisplayed()

        composeRule.onNodeWithTag("top_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pda_navigation_drawer").assertIsDisplayed()
    }

    @Test
    fun incomingShareMultiple_populatesAssistantComposer() {
        composeRule.waitForIdle()
        val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Meeting Notes")
            putExtra(Intent.EXTRA_TEXT, "Summarize action items")
        }
        composeRule.runOnUiThread {
            composeRule.activity.handleIncomingIntent(shareIntent)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Meeting Notes\nSummarize action items", substring = true).assertIsDisplayed()
    }

    @Test
    fun incomingShareImageAndPdf_attachesFilesInAssistantComposer() {
        composeRule.waitForIdle()
        val ctx = composeRule.activity
        val imgFile = File(ctx.cacheDir, "shared_receipt.png")
        val bmp = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        FileOutputStream(imgFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        val pdfFile = File(ctx.cacheDir, "shared_brief.pdf").apply {
            writeText(
                "%PDF-1.4\n1 0 obj << >> endobj\nstream\nBT (Shared Brief Notes) Tj ET\nendstream\n%%EOF"
            )
        }

        val multiFileShare = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(
                Intent.EXTRA_STREAM,
                arrayListOf(Uri.fromFile(imgFile), Uri.fromFile(pdfFile))
            )
        }
        composeRule.runOnUiThread {
            composeRule.activity.handleIncomingIntent(multiFileShare)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("shared_receipt.png", substring = true).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("shared_brief.pdf", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("shared_receipt.png", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("shared_brief.pdf", substring = true).assertIsDisplayed()
    }

    @Test
    fun globalSearchScreen_redactsProtectedMemoriesWhenCodeALocked() {
        composeRule.waitForIdle()
        val container = (composeRule.activity.application as PdaApplication).container
        runBlocking {
            container.aiAndMemoryRepository.saveMemory(
                MemoryEntity(
                    title = "Secret Vault Hint",
                    content = "Private personal reminder token",
                    category = MemoryCategory.USER_FACT.name,
                    userApproved = true
                )
            )
        }
        container.securityCenterManager.setOrChangeCode(SecurityScope.CODE_A, "4321")
        container.securityCenterManager.lockAllSessions()

        composeRule.onNodeWithTag("drawer_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_search").performClick()
        composeRule.waitForIdle()
        waitForTag("global_search_screen")
        composeRule.onNodeWithTag("global_search_screen").assertIsDisplayed()
        composeRule.onNodeWithText("memories locked (Code A)", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("global_search_input").performTextInput("Secret Vault")
        composeRule.waitForIdle()
        assertEquals(
            0,
            composeRule.onAllNodesWithText("Secret Vault Hint", substring = true).fetchSemanticsNodes().size
        )
    }
}
