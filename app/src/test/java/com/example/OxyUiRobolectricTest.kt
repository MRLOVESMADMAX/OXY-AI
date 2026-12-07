package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.agent.ResearchBrowserState
import com.example.agent.ResearchPageEntry
import com.example.agent.ResearchPageStatus
import com.example.data.model.ChatMessage
import com.example.data.model.DownloadableModelSpec
import com.example.data.model.InstalledLocalModel
import com.example.data.model.LocalModelFormat
import com.example.data.model.OxyBuiltInDefaults
import com.example.data.model.OxySettings
import com.example.data.model.OxyThemeMode
import com.example.data.model.OxyToolMode
import com.example.ui.auth.AuthScreen
import com.example.ui.components.ResearchBrowserSheet
import com.example.ui.components.RichMarkdownContent
import com.example.ui.screens.AgentChatScreen
import com.example.ui.screens.EngineSettingsScreen
import com.example.ui.screens.ModelPickerScreen
import com.example.ui.theme.OxyTheme
import com.example.viewmodel.ComposerState
import com.example.viewmodel.DataLoadState
import com.example.viewmodel.StreamingDraft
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
    fun authScreenSupportsLocalAccountLoginAndOptionalGoogleLogin() {
        var signedInName = ""
        composeTestRule.setContent {
            OxyTheme {
                AuthScreen(
                    savedLocalName = "",
                    onLocalAccountSignIn = { signedInName = it },
                    onGoogleSignInSuccess = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("OXY 4.1").assertIsDisplayed()
        composeTestRule.onNodeWithText("Open-source offline AI by MR_GAMING1141").assertIsDisplayed()
        composeTestRule.onNodeWithTag("google_sign_in_button").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("local_account_name_input").performScrollTo().performTextInput("Alex Offline")
        composeTestRule.onNodeWithTag("local_account_sign_in_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals("Alex Offline", signedInName)
    }

    @Test
    fun modelPickerScreenDisplaysTaskCatalogAndHandlesDownloadAndSkip() {
        var requestedSpec: DownloadableModelSpec? = null
        var enteredChat = false
        composeTestRule.setContent {
            OxyTheme {
                ModelPickerScreen(
                    settings = OxySettings(),
                    accountLabel = "Alex Offline",
                    installedModels = emptyList(),
                    downloadProgress = null,
                    canNavigateBackToChat = false,
                    onBackToChat = {},
                    onEnterChat = { enteredChat = true },
                    onDownloadSpec = { requestedSpec = it },
                    onDownloadCustomUrl = {},
                    onCancelDownload = {},
                    onActivateModel = {},
                    onDeleteModel = {},
                    onSignOut = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Choose AI Model").assertIsDisplayed()
        composeTestRule.onNodeWithText("Offline Catalog (.task & .litertlm)").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("picker_download_gemma4_e2b_litertlm").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("picker_download_deepseek_r1_1_5b_task").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("picker_download_gemma3_1b_int4_task").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals("gemma3_1b_int4_task", requestedSpec?.id)

        composeTestRule.onNodeWithTag("skip_to_chat_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(enteredChat)
    }

    @Test
    fun modelPickerScreenShowsReadyActionWhenTaskModelIsInstalled() {
        var enteredChat = false
        val installed = InstalledLocalModel(
            fileName = "Qwen2.5-1.5B-Instruct_q8_ekv1280.task",
            absolutePath = "/data/user/0/com.example/files/oxy_models/Qwen2.5-1.5B-Instruct_q8_ekv1280.task",
            sizeBytes = 1_600_000_000L,
            format = LocalModelFormat.MEDIAPIPE_TASK,
            lastModifiedMs = 1L
        )
        composeTestRule.setContent {
            OxyTheme {
                ModelPickerScreen(
                    settings = OxySettings(onDeviceModelPath = installed.absolutePath),
                    accountLabel = "Alex Offline",
                    installedModels = listOf(installed),
                    downloadProgress = null,
                    canNavigateBackToChat = false,
                    onBackToChat = {},
                    onEnterChat = { enteredChat = true },
                    onDownloadSpec = {},
                    onDownloadCustomUrl = {},
                    onCancelDownload = {},
                    onActivateModel = {},
                    onDeleteModel = {},
                    onSignOut = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("enter_chat_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(enteredChat)
    }

    @Test
    fun agentChatScreenRendersFollowUpChipsEditContinueAndMissingModelCta() {
        var clickedChipPrompt = ""
        var continueClicked = false
        var openedModels = false
        val sampleMessages = listOf(
            ChatMessage(id = "u1", role = "user", content = "Hello OXY"),
            ChatMessage(id = "a1", role = "assistant", content = "Namaste! Running on 4K offline KV.", engineUsed = "OXY 4.1 Flagship")
        )
        composeTestRule.setContent {
            OxyTheme {
                AgentChatScreen(
                    messagesState = DataLoadState.Success(sampleMessages),
                    composerState = ComposerState(
                        errorMessage = "No downloaded offline .task model is active.",
                        lastFailedPrompt = "build a website",
                        missingModelRequired = true
                    ),
                    streamingDraft = null,
                    activePersona = OxyBuiltInDefaults.builtInPersonas.first(),
                    settings = OxySettings(),
                    templates = OxyBuiltInDefaults.builtInTemplates,
                    speakingMessageId = null,
                    hasReadyOfflineModel = false,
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
                    followUpSuggestions = listOf("Explain in Hinglish", "Add table", "Show Kotlin code"),
                    onOpenModelSwitcher = { openedModels = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("edit_message_button_u1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("regenerate_button_a1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("continue_button_a1").performClick()
        composeTestRule.onNodeWithTag("hands_free_voice_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("followup_chip_0").performClick()
        composeTestRule.onNodeWithTag("error_open_models_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(continueClicked)
        assertTrue(openedModels)
        assertEquals("Explain in Hinglish", clickedChipPrompt)
    }

    @Test
    fun settingsScreenAllowsSwitching8kContextThemeModelPickerAndApkDriveExport() {
        var updatedCtx = 0
        var updatedTheme: OxyThemeMode? = null
        var openedPicker = false
        composeTestRule.setContent {
            OxyTheme(themeMode = OxyThemeMode.OLED_BLACK) {
                EngineSettingsScreen(
                    settings = OxySettings(),
                    isLocalAccount = true,
                    userEmail = null,
                    userDisplayName = "Offline Builder",
                    installedModelCount = 1,
                    onBack = {},
                    onOpenModelPicker = { openedPicker = true },
                    onUpdateTtsRate = {},
                    onGoogleSignInSuccess = {},
                    onSignOut = {},
                    onSelectThemeMode = { updatedTheme = it },
                    onUpdateContextLength = { updatedCtx = it }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_open_model_picker_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(openedPicker)

        composeTestRule.onNodeWithTag("theme_mode_light").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(OxyThemeMode.LIGHT, updatedTheme)

        composeTestRule.onNodeWithTag("context_preset_8k").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(8192, updatedCtx)

        composeTestRule.onNodeWithText("SKILL.md • OXY 4.1 Offline Agent").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("save_apk_to_drive_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("share_apk_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("sign_out_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun agentChatScreenShowsQuickToolPillsAndLiveAiBrowsingCard() {
        var selectedMode: OxyToolMode? = null
        var openedBrowserUrl: String? = null
        var watchLiveRequested: Boolean? = null

        val streamingWithBrowser = StreamingDraft(
            conversationId = "conv_1",
            toolMode = OxyToolMode.DEEP_RESEARCH,
            engineLabel = "OXY 4.1 Flagship",
            active = true,
            partialText = "Synthesizing live research...",
            isBrowsingWeb = true,
            browsingStatus = "AI reading kotlinlang.org...",
            browsedPages = listOf(
                ResearchPageEntry(
                    url = "https://kotlinlang.org/docs/home.html",
                    title = "Kotlin Docs",
                    status = ResearchPageStatus.READING
                )
            )
        )

        composeTestRule.setContent {
            OxyTheme {
                AgentChatScreen(
                    messagesState = DataLoadState.Success(
                        listOf(ChatMessage(id = "u1", role = "user", content = "Research Kotlin Multiplatform"))
                    ),
                    composerState = ComposerState(),
                    streamingDraft = streamingWithBrowser,
                    activePersona = OxyBuiltInDefaults.builtInPersonas.first(),
                    settings = OxySettings(),
                    templates = OxyBuiltInDefaults.builtInTemplates,
                    speakingMessageId = null,
                    hasReadyOfflineModel = true,
                    onTextChange = {},
                    onVoiceResult = {},
                    onSelectToolMode = { selectedMode = it },
                    onAttachImage = { _, _ -> },
                    onClearImage = {},
                    onAttachDocument = {},
                    onClearDocument = {},
                    onSend = {},
                    onStopStreaming = {},
                    onQuickPrompt = { _, _ -> },
                    onRetryFailed = {},
                    onDismissError = {},
                    onRegenerateLast = {},
                    onApplyTemplate = {},
                    onSaveMemory = {},
                    onToggleSpeak = { _, _ -> },
                    onShowToast = {},
                    onOpenStudio = {},
                    onOpenResearchBrowser = { url, _, watchLive ->
                        openedBrowserUrl = url
                        watchLiveRequested = watchLive
                    }
                )
            }
        }
        composeTestRule.waitForIdle()

        // Verify refreshed composer quick tool pills
        composeTestRule.onNodeWithTag("composer_search_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("composer_research_toggle").performClick()
        composeTestRule.waitForIdle()
        assertEquals(OxyToolMode.DEEP_RESEARCH, selectedMode)

        // Verify Live AI Browsing Card and Watch Live button
        composeTestRule.onNodeWithTag("live_ai_browsing_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("live_browsing_source_0").assertIsDisplayed()
        composeTestRule.onNodeWithTag("watch_live_browser_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("https://kotlinlang.org/docs/home.html", openedBrowserUrl)
        assertEquals(true, watchLiveRequested)
    }

    @Test
    fun researchBrowserSheetHandlesWatchLiveTabsOmniboxAndSummarizeActions() {
        var watchLiveToggled = false
        var navigatedTarget = ""
        var summarizedUrl = ""
        var askedUrl = ""
        var dismissed = false

        val browserState = ResearchBrowserState(
            isOpen = true,
            watchLiveEnabled = true,
            isAiBrowsing = true,
            aiActivityBanner = "AI reading Android Developers...",
            currentUrl = "https://developer.android.com/compose",
            pageTitle = "Jetpack Compose",
            extractedPageText = "Jetpack Compose is Android's modern declarative UI toolkit.",
            visitedPages = listOf(
                ResearchPageEntry(
                    url = "https://developer.android.com/compose",
                    title = "Jetpack Compose",
                    status = ResearchPageStatus.READ
                ),
                ResearchPageEntry(
                    url = "https://kotlinlang.org",
                    title = "Kotlin",
                    status = ResearchPageStatus.READING
                )
            )
        )

        composeTestRule.setContent {
            OxyTheme {
                ResearchBrowserSheet(
                    state = browserState,
                    isOnline = true,
                    onDismiss = { dismissed = true },
                    onToggleWatchLive = { watchLiveToggled = true },
                    onNavigate = { navigatedTarget = it },
                    onPageUpdate = { _, _, _, _, _, _, _, _ -> },
                    onSummarizePage = { url, _, _ -> summarizedUrl = url },
                    onAskAboutPage = { url, _, _ -> askedUrl = url },
                    renderWebView = false
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("browser_omnibox_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("browser_watch_live_toggle").performClick()
        composeTestRule.onNodeWithTag("browser_source_tab_1").performClick()
        composeTestRule.onNodeWithTag("browser_summarize_page_button").performClick()
        composeTestRule.onNodeWithTag("browser_ask_page_button").performClick()
        composeTestRule.onNodeWithTag("browser_close_button").performClick()
        composeTestRule.waitForIdle()

        assertTrue(watchLiveToggled)
        assertEquals("https://kotlinlang.org", navigatedTarget)
        assertEquals("https://developer.android.com/compose", summarizedUrl)
        assertEquals("https://developer.android.com/compose", askedUrl)
        assertTrue(dismissed)
    }

    @Test
    fun streamingHtmlCodeBlockAutoCollapsesIntoArtifactCardOnceSubstantial() {
        var markdownState by mutableStateOf("```html\n<!DOCTYPE html>")

        composeTestRule.setContent {
            OxyTheme {
                RichMarkdownContent(
                    markdown = markdownState,
                    onCopyCode = {},
                    onShareCode = {},
                    onPreviewHtml = {},
                    isStreaming = true
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("<!DOCTYPE html>").assertIsDisplayed()

        // Stream 7+ lines -> must auto-collapse inline code into sleek Claude-style Artifact Hero Card
        markdownState = """
            ```html
            <!DOCTYPE html>
            <html>
            <head><title>OXY Calculator</title></head>
            <body>
            <div id="display">0</div>
            <button>7</button>
            </body>
            </html>
        """.trimIndent()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("OXY Calculator").assertIsDisplayed()
        composeTestRule.onNodeWithTag("toggle_code_button_0").assertIsDisplayed()
        composeTestRule.onNodeWithText("Code").assertIsDisplayed()
    }
}

