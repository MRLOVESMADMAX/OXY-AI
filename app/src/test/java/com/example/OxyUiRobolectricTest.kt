package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.model.ChatMessage
import com.example.data.model.OxyBuiltInDefaults
import com.example.data.model.OxySettings
import com.example.data.model.OxyThemeMode
import com.example.ui.auth.AuthScreen
import com.example.ui.screens.AgentChatScreen
import com.example.ui.screens.EngineSettingsScreen
import com.example.ui.theme.OxyTheme
import com.example.viewmodel.ComposerState
import com.example.viewmodel.DataLoadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OxyUiRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun authScreenDisplaysOwnerMrGaming1141AndGuestButton() {
        var guestClicked = false
        composeTestRule.setContent {
            OxyTheme {
                AuthScreen(
                    onAuthSuccess = {},
                    onContinueAsGuest = { guestClicked = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("OXY 4.1").assertIsDisplayed()
        composeTestRule.onNodeWithText("Open-source AI by MR_GAMING1141").assertIsDisplayed()
        composeTestRule.onNodeWithTag("continue_as_guest_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(guestClicked)
    }

    @Test
    fun agentChatScreenRendersFollowUpChipsEditAndVoiceButtons() {
        var clickedChipPrompt = ""
        var continueClicked = false
        val sampleMessages = listOf(
            ChatMessage(id = "u1", role = "user", content = "Hello OXY"),
            ChatMessage(id = "a1", role = "assistant", content = "Namaste! Running on 16K context.", engineUsed = "OXY On-Device")
        )
        composeTestRule.setContent {
            OxyTheme {
                AgentChatScreen(
                    messagesState = DataLoadState.Success(sampleMessages),
                    composerState = ComposerState(),
                    streamingDraft = null,
                    activePersona = OxyBuiltInDefaults.builtInPersonas.first(),
                    settings = OxySettings(),
                    templates = OxyBuiltInDefaults.builtInTemplates,
                    speakingMessageId = null,
                    onTextChange = {},
                    onVoiceResult = {},
                    onSelectToolMode = {},
                    onAttachImage = { _, _ -> },
                    onClearImage = {},
                    onAttachDocument = {},
                    onClearDocument = {},
                    onSend = {},
                    onStopStreaming = {},
                    onQuickPrompt = { prompt, _ -> clickedChipPrompt = prompt },
                    onRetryFailed = {},
                    onDismissError = {},
                    onRegenerateLast = {},
                    onApplyTemplate = {},
                    onSaveMemory = {},
                    onToggleSpeak = { _, _ -> },
                    onShowToast = {},
                    onOpenStudio = {},
                    onContinueMessage = { continueClicked = true },
                    followUpSuggestions = listOf("Explain in Hinglish", "Add table", "Show Kotlin code")
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("edit_message_button_u1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("regenerate_button_a1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("continue_button_a1").performClick()
        composeTestRule.onNodeWithTag("hands_free_voice_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("followup_chip_0").performClick()
        composeTestRule.waitForIdle()
        assertTrue(continueClicked)
        assertEquals("Explain in Hinglish", clickedChipPrompt)
    }

    @Test
    fun settingsScreenAllowsSwitching16kContextAndThemeMode() {
        var updatedCtx = 0
        var updatedTheme: OxyThemeMode? = null
        composeTestRule.setContent {
            OxyTheme(themeMode = OxyThemeMode.OLED_BLACK) {
                EngineSettingsScreen(
                    settings = OxySettings(),
                    isGuestMode = true,
                    userEmail = null,
                    userDisplayName = "Guest",
                    pingResult = null,
                    discoveredModels = emptyList(),
                    testingConnection = false,
                    onBack = {},
                    onSelectEngineMode = {},
                    onSaveLocalServerConfig = { _, _, _ -> },
                    onToggleAutoFallback = {},
                    onTestConnection = { _, _ -> },
                    onUpdateTtsRate = {},
                    onGoogleSignInSuccess = {},
                    onExitGuestMode = {},
                    onSignOut = {},
                    onSelectThemeMode = { updatedTheme = it },
                    onUpdateContextLength = { updatedCtx = it }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("theme_mode_light").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(OxyThemeMode.LIGHT, updatedTheme)

        composeTestRule.onNodeWithTag("context_preset_32k").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(32768, updatedCtx)

        composeTestRule.onNodeWithTag("model_hub_tab_1").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("SKILL.md • OXY 4.1 Frontier Spec").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("save_apk_to_drive_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("share_apk_button").performScrollTo().assertIsDisplayed()
    }
}
