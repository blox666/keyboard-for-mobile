package com.example.quickkeys.ui.main

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.example.quickkeys.settings.KeyboardSettings
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** UI tests for [com.example.quickkeys.ui.main.MainScreen]. */
class MainScreenTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  @Before
  fun setup() {
    composeTestRule.setContent {
      QuickKeysHomeContent(
        isEnabled = false,
        isSelected = false,
        isMicGranted = false,
        settings = KeyboardSettings(),
        testText = "",
        maskedAiKey = null,
        clipboardCandidateKey = null,
        aiKeyInput = "",
        aiStatus = null,
        isValidatingAi = false,
        onTestTextChange = {},
        onEnableClick = {},
        onSelectClick = {},
        onRequestMicClick = {},
        onOpenAiStudioClick = {},
        onUseClipboardKeyClick = {},
        onAiKeyInputChange = {},
        onConnectAiKeyClick = {},
        onDisconnectAiClick = {},
        onSettingsChange = {},
      )
    }
  }

  @Test
  fun setupControls_exist() {
    composeTestRule.onNodeWithText("Setup").assertExists()
    composeTestRule.onNodeWithText("1. Enable QuickKeys").assertExists()
    composeTestRule.onNodeWithText("Try Your Keyboard").assertExists()
  }
}
