package com.example.voiceinputlab

import android.Manifest
import android.content.Context
import android.util.Log
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import com.example.voiceinputlab.data.SettingsStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * End-to-end UI check of the Dictate tab: tapping the microphone button starts a real hybrid
 * session (AudioRecord runs on the emulator, which yields silence), the UI switches to
 * "Listening", and tapping Stop finalizes and returns to idle without errors.
 *
 * Models are downloaded if needed; Moonshine Base is selected to keep the run fast.
 */
@RunWith(AndroidJUnit4::class)
class DictationUiTest {

    @get:Rule
    val permissionRule: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun micButton_startsAndStopsDictationWithoutErrors() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val modelManager = ModelManager(File(context.filesDir, "models"))
        ensureInstalled(modelManager, ModelCatalog.zipformerEnStreaming)
        ensureInstalled(modelManager, ModelCatalog.moonshineBaseEnInt8)
        val settings = SettingsStore(context)
        settings.selectedOfflineModelId = ModelCatalog.moonshineBaseEnInt8.id

        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithContentDescription("Start dictation").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Tap the microphone to start dictating in English").assertIsDisplayed()
            composeRule.onNodeWithText("Moonshine Base EN (int8)", substring = true).assertIsDisplayed()

            composeRule.onNodeWithContentDescription("Start dictation").performClick()
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithText("Listening… tap stop to finalize").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithContentDescription("Stop dictation").assertIsDisplayed()

            // Let the capture thread deliver a few chunks (emulator microphone = silence).
            Thread.sleep(1_500)
            composeRule.onNodeWithContentDescription("Stop dictation").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithContentDescription("Start dictation").fetchSemanticsNodes().isNotEmpty()
            }

            composeRule.onNodeWithText("Tap the microphone to start dictating in English").assertIsDisplayed()
            composeRule.onAllNodesWithText("Transcription failed", substring = true).assertCountEquals(0)
            composeRule.onAllNodesWithText("not installed", substring = true, ignoreCase = true).assertCountEquals(0)
            Log.i(TAG, "dictation UI smoke test finished without errors")
        }

        settings.selectedOfflineModelId = ModelCatalog.parakeetV2Int8.id
    }

    private fun ensureInstalled(manager: ModelManager, spec: ModelSpec) {
        if (manager.isInstalled(spec)) return
        val result = runBlocking { manager.download(spec) }
        assertTrue("download failed: ${result.exceptionOrNull()}", result.isSuccess)
    }

    companion object {
        private const val TAG = "VoiceInputLabTest"
    }
}
