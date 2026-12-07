package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.agent.OxyBrowserUrlSanitizer
import com.example.agent.ResearchBrowserPane
import com.example.agent.ResearchBrowserState
import com.example.agent.ResearchPageEntry
import com.example.agent.ResearchPageStatus
import com.example.core.inspectAppCheckStatus
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme
import kotlinx.coroutines.delay

@Composable
fun rememberGeminiGlowBrush(palette: OxyPalette): Brush = remember(palette) {
    Brush.horizontalGradient(
        colors = listOf(
            palette.geminiBlue,
            palette.geminiCyan,
            palette.geminiViolet
        )
    )
}

/**
 * Compact live AI browsing card shown inside the chat stream while OXY is searching or reading web pages.
 * Gives the user one-tap access to Watch Live inside the interactive Research Browser Sheet.
 */
@Composable
fun LiveAiBrowsingCard(
    statusText: String,
    isBrowsing: Boolean,
    browsedPages: List<ResearchPageEntry>,
    watchLiveEnabled: Boolean,
    onWatchLiveClick: () -> Unit,
    onOpenPage: (url: String, title: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = OxyTheme.palette
    val glowBrush = rememberGeminiGlowBrush(palette)
    val pulseTransition = rememberInfiniteTransition(label = "browser_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surface,
        border = if (isBrowsing) {
            BorderStroke(1.dp, palette.geminiBlue.copy(alpha = 0.55f))
        } else {
            BorderStroke(1.dp, palette.borderSubtle)
        },
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_ai_browsing_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(palette.geminiBlue.copy(alpha = 0.16f))
                ) {
                    if (isBrowsing) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(16.dp)
                                .alpha(pulseAlpha),
                            color = palette.geminiCyan,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.TravelExplore,
                            contentDescription = "AI Research Browser",
                            tint = palette.geminiBlue,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isBrowsing) "AI Browser Active" else "Research Sources Ready",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.geminiBlue
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (watchLiveEnabled) palette.accentCta else palette.surfaceHigh,
                    border = BorderStroke(
                        1.dp,
                        if (watchLiveEnabled) palette.accentCta else palette.borderSubtle
                    ),
                    modifier = Modifier
                        .clickable(onClick = onWatchLiveClick)
                        .testTag("watch_live_browser_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = "Watch live browser",
                            tint = if (watchLiveEnabled) palette.onAccentCta else palette.textPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (watchLiveEnabled) "Watching" else "Watch Live",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (watchLiveEnabled) palette.onAccentCta else palette.textPrimary
                        )
                    }
                }
            }

            if (browsedPages.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    browsedPages.take(6).forEachIndexed { idx, page ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.surface,
                            border = BorderStroke(1.dp, palette.borderSubtle),
                            modifier = Modifier
                                .clickable { onOpenPage(page.url, page.title) }
                                .testTag("live_browsing_source_$idx")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                when (page.status) {
                                    ResearchPageStatus.READING -> CircularProgressIndicator(
                                        modifier = Modifier.size(10.dp),
                                        color = palette.geminiCyan,
                                        strokeWidth = 1.5.dp
                                    )
                                    ResearchPageStatus.READ -> Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Read",
                                        tint = palette.green,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    else -> Icon(
                                        imageVector = Icons.Rounded.Language,
                                        contentDescription = null,
                                        tint = palette.textSecondary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = page.domain.take(24),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Security-hardened interactive in-app Research Browser modal bottom sheet.
 * Supports Watch Live synchronization with AI research, omnibox URL/search navigation,
 * source tabs, back/forward/reload, and one-tap Summarize Page & Ask OXY actions.
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResearchBrowserSheet(
    state: ResearchBrowserState,
    isOnline: Boolean,
    onDismiss: () -> Unit,
    onToggleWatchLive: () -> Unit,
    onNavigate: (String) -> Unit,
    onPageUpdate: (
        url: String?,
        title: String?,
        isLoading: Boolean?,
        progress: Int?,
        canGoBack: Boolean?,
        canGoForward: Boolean?,
        errorMessage: String?,
        clearError: Boolean
    ) -> Unit,
    onSummarizePage: (url: String, title: String, domText: String) -> Unit,
    onAskAboutPage: (url: String, title: String, domText: String) -> Unit,
    onFetchReaderText: (suspend (String) -> Pair<String, String>?)? = null,
    sideBrainEnabled: Boolean = true,
    onToggleSideBrainEnabled: (Boolean) -> Unit = {},
    onSelectPane: (ResearchBrowserPane) -> Unit = {},
    onRunSideBrainMission: (goal: String, includeCurrentPage: Boolean, forceWebBrowse: Boolean, keepInBackground: Boolean) -> Unit = { _, _, _, _ -> },
    onAnalyzePageWithSideBrain: (url: String, title: String, domText: String) -> Unit = { _, _, _ -> },
    onStopSideBrain: () -> Unit = {},
    onSendSideBrainToChat: () -> Unit = {},
    renderWebView: Boolean = true
) {
    val palette = OxyTheme.palette
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    var omniboxText by remember(state.currentUrl) { mutableStateOf(state.currentUrl) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var renderCrashed by remember { mutableStateOf(false) }
    var browserUseSoftwareLayer by remember { mutableStateOf(OxyWebViewRuntime.preferSoftwareLayer) }
    var readerModeEnabled by remember { mutableStateOf(OxyWebViewRuntime.browserCrashDetected) }
    var readerTitle by remember { mutableStateOf("") }
    var readerBody by remember { mutableStateOf("") }
    var isLoadingReader by remember { mutableStateOf(false) }
    var webViewInstanceKey by remember { mutableIntStateOf(0) }
    var lastLoadedUrl by remember { mutableStateOf("") }
    var lastLoadedNonce by remember { mutableStateOf(-1L) }

    fun safeTeardownWebView(target: WebView?) {
        OxyWebViewRuntime.safeDestroyWebView(target)
        if (webViewRef === target) {
            webViewRef = null
        }
    }

    fun extractDomAndInvoke(callback: (url: String, title: String, domText: String) -> Unit) {
        val currentWebView = webViewRef
        val activeUrl = currentWebView?.url?.takeIf { OxyBrowserUrlSanitizer.isSafeHttpUrl(it) }
            ?: state.currentUrl
        val activeTitle = readerTitle.takeIf { readerModeEnabled && it.isNotBlank() }
            ?: currentWebView?.title?.takeIf { it.isNotBlank() }
            ?: state.pageTitle
        if (readerModeEnabled || renderCrashed || currentWebView == null) {
            val bestText = readerBody.ifBlank { state.extractedPageText }
            callback(activeUrl, activeTitle, bestText)
            return
        }
        runCatching {
            currentWebView.evaluateJavascript(
                "(function(){return document.body ? document.body.innerText.slice(0, 18000) : '';})();"
            ) { rawResult ->
                val cleaned = OxyBrowserUrlSanitizer.cleanExtractedDomText(rawResult)
                callback(activeUrl, activeTitle, cleaned.ifBlank { readerBody.ifBlank { state.extractedPageText } })
            }
        }.onFailure {
            callback(activeUrl, activeTitle, readerBody.ifBlank { state.extractedPageText })
        }
    }

    BackHandler(enabled = true) {
        val wv = webViewRef
        if (!readerModeEnabled && wv != null && !renderCrashed && wv.canGoBack()) {
            wv.goBack()
        } else {
            onDismiss()
        }
    }

    LaunchedEffect(readerModeEnabled, state.currentUrl, state.navigationNonce) {
        if (!readerModeEnabled) return@LaunchedEffect
        val targetUrl = state.currentUrl
        if (!OxyBrowserUrlSanitizer.isSafeHttpUrl(targetUrl)) return@LaunchedEffect
        if (onFetchReaderText != null && isOnline) {
            isLoadingReader = true
            val fetched = runCatching { onFetchReaderText(targetUrl) }.getOrNull()
            isLoadingReader = false
            if (fetched != null) {
                readerTitle = fetched.first
                readerBody = fetched.second
                onPageUpdate(targetUrl, fetched.first, false, 100, null, null, null, true)
            } else {
                readerTitle = state.pageTitle
                readerBody = state.extractedPageText
            }
        } else {
            readerTitle = state.pageTitle
            readerBody = state.extractedPageText
        }
    }

    LaunchedEffect(state.currentUrl, state.navigationNonce, webViewRef, readerModeEnabled) {
        omniboxText = state.currentUrl
        if (readerModeEnabled) return@LaunchedEffect
        val wv = webViewRef
        if (wv != null && !renderCrashed && OxyBrowserUrlSanitizer.isSafeHttpUrl(state.currentUrl)) {
            if (state.currentUrl != lastLoadedUrl || state.navigationNonce != lastLoadedNonce) {
                if (state.isAiBrowsing) {
                    // Debounce rapid-fire Watch Live updates to avoid thrashing Blink/V8
                    delay(380L)
                }
                lastLoadedUrl = state.currentUrl
                lastLoadedNonce = state.navigationNonce
                runCatching { wv.loadUrl(state.currentUrl) }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.52f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(onClick = onDismiss)
            )
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = palette.bg,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.94f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .imePadding()
                        .testTag("research_browser_sheet")
                ) {
            // Top bar: Title + Watch Live toggle + External + Close
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.TravelExplore,
                    contentDescription = null,
                    tint = palette.geminiBlue,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.pageTitle.ifBlank { "OXY Research Browser" },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = OxyBrowserUrlSanitizer.extractDisplayDomain(state.currentUrl),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (readerModeEnabled) palette.geminiSurface else palette.surface,
                    border = BorderStroke(
                        1.dp,
                        if (readerModeEnabled) palette.geminiBlue.copy(alpha = 0.65f) else palette.borderSubtle
                    ),
                    modifier = Modifier
                        .clickable {
                            if (readerModeEnabled) {
                                readerModeEnabled = false
                                renderCrashed = false
                                browserUseSoftwareLayer = true
                                lastLoadedUrl = ""
                                lastLoadedNonce = -1L
                                webViewInstanceKey += 1
                            } else {
                                safeTeardownWebView(webViewRef)
                                readerModeEnabled = true
                            }
                        }
                        .testTag("browser_reader_mode_toggle")
                ) {
                    Text(
                        text = if (readerModeEnabled) "Reader" else "Web",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (readerModeEnabled) palette.textPrimary else palette.textSecondary,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (state.watchLiveEnabled) palette.geminiSurface else palette.surface,
                    border = BorderStroke(
                        1.dp,
                        if (state.watchLiveEnabled) palette.geminiBlue.copy(alpha = 0.65f) else palette.borderSubtle
                    ),
                    modifier = Modifier
                        .clickable(onClick = onToggleWatchLive)
                        .testTag("browser_watch_live_toggle")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = "Toggle Watch Live",
                            tint = if (state.watchLiveEnabled) palette.geminiBlue else palette.textSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (state.watchLiveEnabled) "Live On" else "Live",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (state.watchLiveEnabled) palette.textPrimary else palette.textSecondary
                        )
                    }
                }

                IconButton(
                    onClick = {
                        if (OxyBrowserUrlSanitizer.isSafeHttpUrl(state.currentUrl)) {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(state.currentUrl)))
                            }
                        }
                    },
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("browser_open_external_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Open in external browser",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("browser_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close browser",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Segmented pane switcher: AI Browser | Gemini Side Brain
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                val isBrowserPane = state.activePane == ResearchBrowserPane.BROWSER
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isBrowserPane) palette.surfaceHigh else palette.surface,
                    border = BorderStroke(
                        1.dp,
                        if (isBrowserPane) palette.geminiBlue.copy(alpha = 0.7f) else palette.borderSubtle
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectPane(ResearchBrowserPane.BROWSER) }
                        .testTag("browser_pane_tab")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.TravelExplore,
                            contentDescription = null,
                            tint = if (isBrowserPane) palette.geminiBlue else palette.textSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "AI Browser",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isBrowserPane) palette.textPrimary else palette.textSecondary
                        )
                    }
                }

                val isSideBrainPane = state.activePane == ResearchBrowserPane.SIDE_BRAIN
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSideBrainPane) palette.geminiSurface else palette.surface,
                    border = BorderStroke(
                        1.dp,
                        if (isSideBrainPane || state.sideBrain.isRunning) palette.geminiCyan.copy(alpha = 0.75f) else palette.borderSubtle
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectPane(ResearchBrowserPane.SIDE_BRAIN) }
                        .testTag("side_brain_pane_tab")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp)
                    ) {
                        if (state.sideBrain.isRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                color = palette.geminiCyan,
                                strokeWidth = 1.8.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = if (isSideBrainPane || sideBrainEnabled) palette.geminiCyan else palette.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "AI Research",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isSideBrainPane) palette.textPrimary else palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (state.sideBrain.hasUnreadResult && !isSideBrainPane) {
                            Spacer(modifier = Modifier.width(5.dp))
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(palette.geminiCyan)
                            )
                        }
                    }
                }
            }

            if (state.activePane == ResearchBrowserPane.SIDE_BRAIN) {
                GeminiSideBrainPane(
                    state = state,
                    isOnline = isOnline,
                    sideBrainEnabled = sideBrainEnabled,
                    onToggleSideBrainEnabled = onToggleSideBrainEnabled,
                    onRunMission = onRunSideBrainMission,
                    onStopMission = onStopSideBrain,
                    onSendToChat = onSendSideBrainToChat,
                    onAnalyzeActivePage = {
                        extractDomAndInvoke(onAnalyzePageWithSideBrain)
                    },
                    onOpenSourceUrl = { url ->
                        onSelectPane(ResearchBrowserPane.BROWSER)
                        onNavigate(url)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            } else {
            // Clean Chrome/Gemini-style omnibox capsule
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = palette.surface,
                border = BorderStroke(
                    1.dp,
                    if (state.isLoading || state.isAiBrowsing) palette.geminiBlue.copy(alpha = 0.5f) else palette.borderSubtle
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = if (state.currentUrl.startsWith("https://")) Icons.Rounded.Lock else Icons.Rounded.Language,
                        contentDescription = null,
                        tint = if (state.currentUrl.startsWith("https://")) palette.green else palette.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (omniboxText.isEmpty()) {
                            Text(
                                text = "Search web or enter URL…",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                        BasicTextField(
                            value = omniboxText,
                            onValueChange = { omniboxText = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(color = palette.textPrimary),
                            cursorBrush = SolidColor(palette.geminiCyan),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    focusManager.clearFocus()
                                    onNavigate(omniboxText)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("browser_omnibox_input")
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.surfaceHigh,
                        modifier = Modifier
                            .clickable {
                                focusManager.clearFocus()
                                onNavigate(omniboxText)
                            }
                            .testTag("browser_go_button")
                    ) {
                        Text(
                            text = "Go",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Thin loading progress indicator
            if (state.isLoading) {
                LinearProgressIndicator(
                    progress = { (state.loadProgress.coerceIn(5, 100)) / 100f },
                    color = palette.geminiCyan,
                    trackColor = palette.borderSubtle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                )
            }

            // AI live status banner
            AnimatedVisibility(visible = !state.aiActivityBanner.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.geminiSurface)
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    if (state.isAiBrowsing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            color = palette.geminiCyan,
                            strokeWidth = 1.6.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = palette.geminiCyan,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = state.aiActivityBanner.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Discovered research source tabs
            if (state.visitedPages.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    state.visitedPages.forEachIndexed { idx, entry ->
                        val isSelected = entry.url == state.currentUrl
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) palette.geminiSurface else palette.surface,
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) palette.geminiBlue else palette.borderSubtle
                            ),
                            modifier = Modifier
                                .clickable { onNavigate(entry.url) }
                                .testTag("browser_source_tab_$idx")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                val tabLabel = entry.title
                                    .takeIf { it.isNotBlank() && !it.startsWith("http") }
                                    ?.take(24)
                                    ?: entry.domain.take(22)
                                Text(
                                    text = tabLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) palette.textPrimary else palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Offline / error banner
            AnimatedVisibility(visible = !isOnline || !state.errorMessage.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.redContainer)
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudOff,
                        contentDescription = null,
                        tint = palette.red,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = if (!isOnline) {
                            "Offline — reconnect to load live web pages"
                        } else {
                            state.errorMessage.orEmpty()
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(color = palette.borderSubtle)

            // Main WebView / Safe Native Reader canvas
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(if (readerModeEnabled || renderCrashed || !renderWebView) palette.bg else Color.White)
            ) {
                if (!renderWebView || renderCrashed || readerModeEnabled) {
                    val displayText = readerBody.ifBlank { state.extractedPageText }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (renderCrashed) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.surface,
                                border = BorderStroke(1.dp, palette.borderSubtle),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.TravelExplore,
                                        contentDescription = null,
                                        tint = palette.geminiBlue,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Safe Reader Mode active (protected from WebView memory reset).",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textSecondary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            renderCrashed = false
                                            readerModeEnabled = false
                                            browserUseSoftwareLayer = true
                                            lastLoadedUrl = ""
                                            lastLoadedNonce = -1L
                                            webViewInstanceKey += 1
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text("Retry Web", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }

                        if (isLoadingReader) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(vertical = 24.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = palette.geminiBlue,
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = "Loading clean readable view…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textSecondary
                                )
                            }
                        } else if (displayText.isNotBlank()) {
                            Text(
                                text = readerTitle.ifBlank { state.pageTitle.ifBlank { OxyBrowserUrlSanitizer.extractDisplayDomain(state.currentUrl) } },
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = palette.textPrimary
                            )
                            Text(
                                text = state.currentUrl,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            HorizontalDivider(color = palette.borderSubtle)
                            SelectionContainer {
                                Text(
                                    text = displayText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textPrimary
                                )
                            }
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.TravelExplore,
                                    contentDescription = null,
                                    tint = palette.geminiBlue,
                                    modifier = Modifier.size(34.dp)
                                )
                                Text(
                                    text = OxyBrowserUrlSanitizer.extractDisplayDomain(state.currentUrl),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = if (!renderWebView) {
                                        "Viewing ${state.currentUrl}"
                                    } else {
                                        "This interactive page works best in your system browser or Maps app."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            if (OxyBrowserUrlSanitizer.isSafeHttpUrl(state.currentUrl)) {
                                                runCatching {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(state.currentUrl)))
                                                }
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.accentCta,
                                            contentColor = palette.onAccentCta
                                        )
                                    ) {
                                        Text("Open External")
                                    }
                                    if (renderWebView) {
                                        OutlinedButton(
                                            onClick = {
                                                renderCrashed = false
                                                readerModeEnabled = false
                                                browserUseSoftwareLayer = true
                                                lastLoadedUrl = ""
                                                lastLoadedNonce = -1L
                                                webViewInstanceKey += 1
                                            }
                                        ) {
                                            Text("Try WebView")
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    key(webViewInstanceKey) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    setBackgroundColor(android.graphics.Color.WHITE)
                                    setLayerType(
                                        if (browserUseSoftwareLayer) {
                                            View.LAYER_TYPE_SOFTWARE
                                        } else {
                                            View.LAYER_TYPE_HARDWARE
                                        },
                                        null
                                    )
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                                        settings.safeBrowsingEnabled = false
                                    }
                                    // Strip "; wv" so modern web pages load normally
                                    val defaultUa = settings.userAgentString.orEmpty()
                                    settings.userAgentString = if (defaultUa.isNotBlank()) {
                                        defaultUa.replace("; wv)", ")").replace("Version/4.0 ", "")
                                    } else {
                                        "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                                    }
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.loadsImagesAutomatically = true
                                    settings.loadWithOverviewMode = true
                                    settings.useWideViewPort = true
                                    settings.setSupportZoom(true)
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    settings.setSupportMultipleWindows(false)
                                    settings.javaScriptCanOpenWindowsAutomatically = false
                                    settings.mediaPlaybackRequiresUserGesture = true
                                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                    runCatching {
                                        CookieManager.getInstance().setAcceptCookie(true)
                                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                                    }

                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            onPageUpdate(
                                                view?.url,
                                                view?.title,
                                                newProgress < 100,
                                                newProgress,
                                                view?.canGoBack(),
                                                view?.canGoForward(),
                                                null,
                                                false
                                            )
                                        }

                                        override fun onReceivedTitle(view: WebView?, title: String?) {
                                            onPageUpdate(
                                                view?.url,
                                                title,
                                                null,
                                                null,
                                                view?.canGoBack(),
                                                view?.canGoForward(),
                                                null,
                                                false
                                            )
                                        }
                                    }

                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean {
                                            val target = request?.url?.toString().orEmpty()
                                            return !OxyBrowserUrlSanitizer.isSafeHttpUrl(target)
                                        }

                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            if (url != null) {
                                                omniboxText = url
                                            }
                                            onPageUpdate(
                                                url,
                                                view?.title,
                                                true,
                                                15,
                                                view?.canGoBack(),
                                                view?.canGoForward(),
                                                null,
                                                true
                                            )
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            if (url != null) {
                                                omniboxText = url
                                            }
                                            onPageUpdate(
                                                url,
                                                view?.title,
                                                false,
                                                100,
                                                view?.canGoBack(),
                                                view?.canGoForward(),
                                                null,
                                                false
                                            )
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                val desc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                                    error?.description?.toString()
                                                } else {
                                                    null
                                                }
                                                onPageUpdate(
                                                    view?.url,
                                                    view?.title,
                                                    false,
                                                    100,
                                                    view?.canGoBack(),
                                                    view?.canGoForward(),
                                                    desc ?: "Page could not be loaded.",
                                                    false
                                                )
                                            }
                                        }

                                        override fun onRenderProcessGone(
                                            view: WebView?,
                                            detail: RenderProcessGoneDetail?
                                        ): Boolean {
                                            OxyWebViewRuntime.rendererCrashCount += 1
                                            OxyWebViewRuntime.preferSoftwareLayer = true
                                            OxyWebViewRuntime.browserCrashDetected = true
                                            browserUseSoftwareLayer = true
                                            safeTeardownWebView(view)
                                            renderCrashed = true
                                            readerModeEnabled = true
                                            return true
                                        }
                                    }

                                    webViewRef = this
                                    if (OxyBrowserUrlSanitizer.isSafeHttpUrl(state.currentUrl)) {
                                        lastLoadedUrl = state.currentUrl
                                        lastLoadedNonce = state.navigationNonce
                                        loadUrl(state.currentUrl)
                                    }
                                }
                            },
                            update = { wv ->
                                val desiredLayer = if (browserUseSoftwareLayer) {
                                    View.LAYER_TYPE_SOFTWARE
                                } else {
                                    View.LAYER_TYPE_HARDWARE
                                }
                                if (wv.layerType != desiredLayer) {
                                    wv.setLayerType(desiredLayer, null)
                                }
                            },
                            onRelease = { webView ->
                                safeTeardownWebView(webView)
                            }
                        )
                    }
                }
            }

            HorizontalDivider(color = palette.borderSubtle)

            // Bottom Interactive Action Bar: Back / Forward / Reload + Summarize Page + Ask OXY
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.sidebarBg)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                IconButton(
                    onClick = { webViewRef?.goBack() },
                    enabled = state.canGoBack,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("browser_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Browser back",
                        tint = if (state.canGoBack) palette.textPrimary else palette.textTertiary,
                        modifier = Modifier.size(19.dp)
                    )
                }

                IconButton(
                    onClick = { webViewRef?.goForward() },
                    enabled = state.canGoForward,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("browser_forward_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Browser forward",
                        tint = if (state.canGoForward) palette.textPrimary else palette.textTertiary,
                        modifier = Modifier.size(19.dp)
                    )
                }

                IconButton(
                    onClick = {
                        if (readerModeEnabled || renderCrashed) {
                            onNavigate(state.currentUrl)
                        } else {
                            webViewRef?.reload()
                        }
                    },
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("browser_reload_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Reload page",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(19.dp)
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                OutlinedButton(
                    onClick = { extractDomAndInvoke(onAnalyzePageWithSideBrain) },
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, palette.geminiCyan.copy(alpha = 0.6f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("browser_gemini_analyze_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = "Analyze page with OXY AI",
                        tint = palette.geminiCyan,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Analyze",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                }

                OutlinedButton(
                    onClick = { extractDomAndInvoke(onAskAboutPage) },
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, palette.border),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("browser_ask_page_button")
                ) {
                    Text(
                        text = "Ask OXY",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = palette.textPrimary
                    )
                }

                Button(
                    onClick = { extractDomAndInvoke(onSummarizePage) },
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentCta,
                        contentColor = palette.onAccentCta
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("browser_summarize_page_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Summarize,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Summarize",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
            }
        }
            }
        }
    }
}

@Composable
private fun GeminiSideBrainPane(
    state: ResearchBrowserState,
    isOnline: Boolean,
    sideBrainEnabled: Boolean,
    onToggleSideBrainEnabled: (Boolean) -> Unit,
    onRunMission: (goal: String, includeCurrentPage: Boolean, forceWebBrowse: Boolean, keepInBackground: Boolean) -> Unit,
    onStopMission: () -> Unit,
    onSendToChat: () -> Unit,
    onAnalyzeActivePage: () -> Unit,
    onOpenSourceUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = OxyTheme.palette
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val sb = state.sideBrain
    var missionInput by remember(sb.activeGoal) { mutableStateOf(sb.activeGoal) }
    var forceWebBrowse by remember { mutableStateOf(true) }
    var copiedFeedback by remember { mutableStateOf(false) }
    var copiedDebugToken by remember { mutableStateOf(false) }

    LaunchedEffect(copiedDebugToken) {
        if (copiedDebugToken) {
            delay(1500L)
            copiedDebugToken = false
        }
    }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1500L)
            copiedFeedback = false
        }
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Side Brain Background Toggle Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            border = BorderStroke(
                1.dp,
                if (sideBrainEnabled) palette.geminiCyan.copy(alpha = 0.45f) else palette.borderSubtle
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(palette.geminiSurface)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = "OXY AI Research",
                        tint = palette.geminiCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Background AI Research",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                    Text(
                        text = if (sideBrainEnabled) {
                            "Auto-assists in background inside the AI Research Browser"
                        } else {
                            "Paused — on-demand research only"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary
                    )
                }
                Switch(
                    checked = sideBrainEnabled,
                    onCheckedChange = onToggleSideBrainEnabled,
                    modifier = Modifier.testTag("side_brain_enabled_switch")
                )
            }
        }

        // Mission Launcher
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(14.dp)
            ) {
                Text(
                    text = "Launch Background Browser Mission",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.bg,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        if (missionInput.isEmpty()) {
                            Text(
                                text = "Ask OXY to research the web, build HTML/code, or verify facts in background…",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textTertiary
                            )
                        }
                        BasicTextField(
                            value = missionInput,
                            onValueChange = { missionInput = it },
                            textStyle = MaterialTheme.typography.bodySmall.copy(color = palette.textPrimary),
                            cursorBrush = SolidColor(palette.geminiCyan),
                            maxLines = 4,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("side_brain_mission_input")
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (forceWebBrowse) palette.geminiSurface else palette.bg,
                        border = BorderStroke(
                            1.dp,
                            if (forceWebBrowse) palette.geminiBlue.copy(alpha = 0.7f) else palette.borderSubtle
                        ),
                        modifier = Modifier
                            .clickable { forceWebBrowse = !forceWebBrowse }
                            .testTag("side_brain_web_browse_chip")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.TravelExplore,
                                contentDescription = null,
                                tint = if (forceWebBrowse) palette.geminiBlue else palette.textSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (forceWebBrowse) "Web Crawl On" else "Direct Think",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (forceWebBrowse) palette.textPrimary else palette.textSecondary
                            )
                        }
                    }

                    if (state.currentUrl != ResearchBrowserState.DEFAULT_HOME_URL) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.bg,
                            border = BorderStroke(1.dp, palette.borderSubtle),
                            modifier = Modifier
                                .clickable(onClick = onAnalyzeActivePage)
                                .testTag("side_brain_analyze_tab_button")
                        ) {
                            Text(
                                text = "Read Open Tab",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.geminiCyan,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (sb.isRunning) {
                        OutlinedButton(
                            onClick = onStopMission,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, palette.red.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("side_brain_stop_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop AI Research",
                                tint = palette.red,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Stop", color = palette.red)
                        }
                    } else {
                        Button(
                            onClick = {
                                onRunMission(missionInput, true, forceWebBrowse, false)
                            },
                            enabled = isOnline && missionInput.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accentCta,
                                contentColor = palette.onAccentCta
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("side_brain_run_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Run Here", style = MaterialTheme.typography.labelMedium)
                        }

                        OutlinedButton(
                            onClick = {
                                onRunMission(missionInput, true, forceWebBrowse, true)
                            },
                            enabled = isOnline && missionInput.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, palette.geminiCyan.copy(alpha = 0.7f)),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("side_brain_run_background_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = palette.geminiCyan,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Run Background",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Live Status Strip
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(palette.geminiSurface)
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            if (sb.isRunning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = palette.geminiCyan,
                    strokeWidth = 2.dp
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = palette.geminiCyan,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = sb.statusText,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (sb.modelUsed.isNotBlank()) {
                Text(
                    text = if (sb.modelUsed.contains("gemini", ignoreCase = true)) "OXY 4.1" else sb.modelUsed,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.geminiCyan
                )
            }
        }

        // Real Error Display (never hidden or mocked)
        if (!isOnline || !sb.errorMessage.isNullOrBlank()) {
            val appCheckInfo = remember(sb.errorMessage) { inspectAppCheckStatus(context) }
            val isAppCheckFailure = isOnline && (
                sb.errorMessage?.contains("App Check", ignoreCase = true) == true ||
                    sb.errorMessage?.contains("verification", ignoreCase = true) == true
                )
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.redContainer,
                border = BorderStroke(1.dp, palette.red.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudOff,
                            contentDescription = null,
                            tint = palette.red,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (!isOnline) {
                                "Offline — reconnect to run OXY Research."
                            } else {
                                sb.errorMessage.orEmpty()
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary
                        )
                    }
                    if (isAppCheckFailure && appCheckInfo.isPhoneDebugWithoutHarnessToken) {
                        Text(
                            text = "This Debug APK was opened outside the preview harness. Install a signed Release APK or register this phone's debug token in Firebase App Check.",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary
                        )
                        val debugUuid = appCheckInfo.persistedDebugToken
                        if (!debugUuid.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(debugUuid))
                                    copiedDebugToken = true
                                },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, palette.borderSubtle),
                                modifier = Modifier.testTag("copy_appcheck_debug_token_button")
                            ) {
                                Icon(
                                    imageVector = if (copiedDebugToken) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy Debug Token",
                                    tint = palette.geminiCyan,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (copiedDebugToken) "Debug Token Copied" else "Copy App Check Debug Token",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Sources discovered by Side Brain
        if (sb.sources.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                sb.sources.forEachIndexed { idx, src ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        modifier = Modifier
                            .clickable { onOpenSourceUrl(src.url) }
                            .testTag("side_brain_source_$idx")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = null,
                                tint = palette.geminiBlue,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = src.title.ifBlank { OxyBrowserUrlSanitizer.extractDisplayDomain(src.url) }.take(28),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Output card
        val outputText = sb.displayOutput
        if (outputText.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("side_brain_output_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "OXY Research Output",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.geminiCyan,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.surfaceHigh,
                            modifier = Modifier
                                .clickable {
                                    clipboard.setText(AnnotatedString(outputText))
                                    copiedFeedback = true
                                }
                                .testTag("side_brain_copy_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy output",
                                    tint = palette.textPrimary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (copiedFeedback) "Copied" else "Copy",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textPrimary
                                )
                            }
                        }

                        if (!sb.isRunning) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = palette.accentCta,
                                modifier = Modifier
                                    .clickable(onClick = onSendToChat)
                                    .testTag("side_brain_send_to_chat_button")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = "Insert into chat",
                                        tint = palette.onAccentCta,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Use in Chat",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = palette.onAccentCta
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = palette.borderSubtle)

                    SelectionContainer {
                        Text(
                            text = outputText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary
                        )
                    }
                }
            }
        }
    }
}
