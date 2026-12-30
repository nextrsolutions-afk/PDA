package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.core.firebase.CloudNote
import com.example.core.firebase.CloudTask
import com.example.core.firebase.CloudUserProfile
import com.google.firebase.firestore.FieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudSyncModelsAndUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun cloudModels_matchFirestoreRulesKeysetsAndBounds() {
        val profile = CloudUserProfile(
            id = "doc_should_be_omitted",
            userId = "uid_123",
            displayName = "   ",
            email = "user@example.com",
            photoUrl = null
        )
        val createProfile = profile.toCreateMap()
        assertFalse(createProfile.containsKey("id"))
        assertFalse(createProfile.containsKey("photoUrl"))
        assertEquals("uid_123", createProfile["userId"])
        assertEquals("PDA User", createProfile["displayName"])
        assertTrue(createProfile["createdAt"] == FieldValue.serverTimestamp())
        assertTrue(createProfile["updatedAt"] == FieldValue.serverTimestamp())

        val updateProfile = profile.toUpdateMap()
        assertFalse(updateProfile.containsKey("id"))
        assertFalse(updateProfile.containsKey("userId"))
        assertFalse(updateProfile.containsKey("createdAt"))
        assertFalse(updateProfile.containsKey("photoUrl"))
        assertTrue(updateProfile["updatedAt"] == FieldValue.serverTimestamp())

        val note = CloudNote(
            id = "note_doc_id",
            userId = "uid_123",
            title = "a".repeat(260),
            content = "Body",
            category = "",
            pinned = true,
            archived = false
        )
        val noteMap = note.toCreateMap()
        assertFalse(noteMap.containsKey("id"))
        assertEquals(200, (noteMap["title"] as String).length)
        assertEquals("General", noteMap["category"])
        assertEquals(true, noteMap["pinned"])
        assertEquals(false, noteMap["archived"])

        val task = CloudTask(
            id = "task_doc_id",
            userId = "uid_123",
            title = "Ship build",
            priority = "invalid_lowercase",
            completed = false,
            dueDateEpochDay = null
        )
        val taskMap = task.toCreateMap()
        assertFalse(taskMap.containsKey("id"))
        assertFalse(taskMap.containsKey("dueDateEpochDay"))
        assertEquals("MEDIUM", taskMap["priority"])
        assertEquals(false, taskMap["completed"])
    }

    @Test
    fun moreHubCloudSync_opensAuthGateSafelyWhenSignedOut() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_more").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_hub_screen")
            .performScrollToNode(hasTestTag("more_cloud_sync"))
        composeRule.onNodeWithTag("more_cloud_sync").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cloud_sync_auth_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("firebase_google_sign_in_button").assertIsDisplayed()
    }
}
