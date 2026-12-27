package com.example.voiceinputlab

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun dictateTab_isDefaultAndShowsPipelineAndControls() {
        composeRule.onNodeWithText("VoiceInputLab").assertIsDisplayed()
        composeRule.onNodeWithText("Dictate").assertIsDisplayed()
        composeRule.onNodeWithText("Benchmark").assertIsDisplayed()
        composeRule.onNodeWithText("Settings").assertIsDisplayed()
        composeRule.onNodeWithText("Hybrid pipeline").assertIsDisplayed()
        composeRule.onNodeWithText("Tap the microphone to start dictating in English").assertIsDisplayed()
    }

    @Test
    fun bottomNavigation_switchesBetweenBenchmarkAndSettings() {
        composeRule.onNodeWithText("Benchmark").performClick()
        composeRule.onNodeWithText("Corpus benchmark").assertIsDisplayed()

        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("On-device models").assertIsDisplayed()
        composeRule.onNodeWithText("Remote providers").performScrollTo().assertIsDisplayed()
    }
}
