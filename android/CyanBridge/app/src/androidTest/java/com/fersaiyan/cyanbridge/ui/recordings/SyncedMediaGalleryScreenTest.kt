package com.fersaiyan.cyanbridge.ui.recordings

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performLongClick
import com.fersaiyan.cyanbridge.shared.recordings.SyncedMediaItem
import com.fersaiyan.cyanbridge.shared.ui.recordings.SyncedMediaGalleryScreen
import com.fersaiyan.cyanbridge.ui.theme.CyanBridgeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SyncedMediaGalleryScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun showsEmptyStateAndRefreshesThroughCallback() {
        var refreshCount = 0

        composeRule.setContent {
            CyanBridgeTheme {
                SyncedMediaGalleryScreen(
                    mediaItems = emptyList(),
                    isLoading = false,
                    folderHint = "Saved in DCIM/CyanBridge",
                    loadThumbnail = { null },
                    onNavigateBack = {},
                    onRefresh = { refreshCount += 1 },
                    onOpenMedia = {},
                    onShareItems = {},
                    onDeleteItems = {},
                )
            }
        }

        composeRule.onNodeWithText("No synced photos or videos yet.")
            .assertTextContains("No synced photos or videos yet.")
        composeRule.onNodeWithContentDescription("Refresh synced media").performClick()

        composeRule.runOnIdle {
            assertEquals(1, refreshCount)
        }
    }

    @Test
    fun offersLaptopRecognitionForOneSelectedPhoto() {
        val photo = SyncedMediaItem(
            id = 1,
            displayName = "glasses-photo.jpg",
            contentUriString = "content://media/1",
            isVideo = false,
        )
        var recognized: SyncedMediaItem? = null

        composeRule.setContent {
            CyanBridgeTheme {
                SyncedMediaGalleryScreen(
                    mediaItems = listOf(photo),
                    isLoading = false,
                    folderHint = "Saved in DCIM/CyanBridge",
                    loadThumbnail = { null },
                    onNavigateBack = {},
                    onRefresh = {},
                    onOpenMedia = {},
                    onShareItems = {},
                    onDeleteItems = {},
                    onRecognizeItem = { recognized = it },
                )
            }
        }

        composeRule.onNodeWithContentDescription("glasses-photo.jpg").performLongClick()
        composeRule.onNodeWithText("Recognize on laptop").performClick()
        composeRule.runOnIdle {
            assertEquals(photo, recognized)
        }
    }
}
