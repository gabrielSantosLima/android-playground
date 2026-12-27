package com.example.voiceinputlab

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun homeScreen_showsAppNameAndSubtitle() {
        // App name appears twice: in the top app bar and as the home heading.
        composeRule.onAllNodesWithText("VoiceInputLab").assertCountEquals(2)
        composeRule.onNodeWithText("On-device English voice transcription (streaming + Parakeet) — work in progress.")
            .assertIsDisplayed()
    }
}
