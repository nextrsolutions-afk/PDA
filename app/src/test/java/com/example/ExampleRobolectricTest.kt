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

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun readStringFromContext_returnsPda() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("PDA", appName)
    }

    @Test
    fun navigationAcrossFiveTabsDrawerTopBarAndControlCenters_displaysExpectedScreens() {
        composeRule.waitForIdle()
        // 1. Cold start opens blank Assistant chat directly
        composeRule.onNodeWithTag("assistant_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("assistant_incognito_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("assistant_message_input").assertIsDisplayed()

        // 2. Navigate across remaining 5-tab destinations
        composeRule.onNodeWithTag("nav_home").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_screen_list").assertIsDisplayed()
        composeRule.onNodeWithTag("home_privacy_badge").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_automations").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("automation_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("add_automation_fab").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_library").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("library_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_more").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_hub_screen").assertIsDisplayed()

        // 3. Navigate to API Management from More hub (fail-closed Code B setup gate first)
        composeRule.onNodeWithTag("more_hub_screen")
            .performScrollToNode(hasTestTag("more_api_management"))
        composeRule.onNodeWithTag("more_api_management").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("security_setup_gate_code_b").assertIsDisplayed()
        composeRule.onNodeWithTag("gate_setup_new_code_code_b").performTextInput("codeB1234")
        composeRule.onNodeWithTag("gate_setup_confirm_code_code_b").performTextInput("codeB1234")
        composeRule.onNodeWithTag("gate_setup_submit_code_b").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dismiss_recovery_code_once_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("api_management_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("add_ai_provider_fab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("provider_editor_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        // 4. Back -> Privacy Center
        composeRule.onNodeWithTag("top_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_hub_screen")
            .performScrollToNode(hasTestTag("more_privacy_center"))
        composeRule.onNodeWithTag("more_privacy_center").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("privacy_center_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("master_lockdown_switch").assertIsDisplayed()

        // 5. Back -> Integrations -> Back -> Help & About
        composeRule.onNodeWithTag("top_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_hub_screen")
            .performScrollToNode(hasTestTag("more_integrations"))
        composeRule.onNodeWithTag("more_integrations").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("integrations_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("top_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_hub_screen")
            .performScrollToNode(hasTestTag("more_help_about"))
        composeRule.onNodeWithTag("more_help_about").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("help_about_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("top_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_hub_screen")
            .performScrollToNode(hasTestTag("more_finance"))
        composeRule.onNodeWithText("Personal Finance (PKR)").assertIsDisplayed()
    }

    @Test
    fun editDashboardGlobalSearchAndSettingsSearch_workEndToEnd() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_home").performClick()
        composeRule.waitForIdle()

        // Open Edit Dashboard via Profile Menu
        composeRule.onNodeWithTag("topbar_profile_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("profile_menu_edit_dashboard").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("edit_dashboard_screen").assertIsDisplayed()

        // Scroll to catalog and add a widget
        composeRule.onNodeWithTag("edit_dashboard_screen")
            .performScrollToNode(hasTestTag("add_widget_FINANCE_SNAPSHOT"))
        composeRule.onNodeWithTag("add_widget_FINANCE_SNAPSHOT").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("edit_dashboard_screen")
            .performScrollToNode(hasTestTag("edit_dashboard_done_button"))
        composeRule.onNodeWithTag("edit_dashboard_done_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_screen_list")
            .assertIsDisplayed()
            .performScrollToNode(hasTestTag("widget_finance_snapshot"))
        composeRule.onNodeWithTag("widget_finance_snapshot").assertIsDisplayed()

        // Open Global Search from TopAppBar
        composeRule.onNodeWithTag("topbar_search_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("global_search_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("global_search_input").performTextInput("pda")
        composeRule.waitForIdle()

        // Back -> Open Drawer -> Open Settings & test Settings Search
        composeRule.onNodeWithTag("top_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("topbar_profile_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("profile_menu_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_search_input").performTextInput("privacy")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_section_privacy").assertIsDisplayed()

        // Verify Drawer opens cleanly from top-level screen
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

        composeRule.onNodeWithTag("topbar_search_button").performClick()
        composeRule.waitForIdle()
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
