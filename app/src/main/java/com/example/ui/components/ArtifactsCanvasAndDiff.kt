package com.example.ui.components

import android.annotation.SuppressLint
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.agent.CodePatchBlock
import com.example.agent.DiffLineType
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme
import com.example.viewmodel.AppliedPatchSnapshot
import com.example.viewmodel.CanvasArtifactState
import java.io.ByteArrayInputStream
import java.util.Locale

@Composable
fun DiffPatchPreviewCard(
    patch: CodePatchBlock,
    appliedSnapshot: AppliedPatchSnapshot?,
    onApplyPatch: () -> Unit,
    onUndoPatch: () -> Unit,
    palette: OxyPalette = OxyTheme.palette,
    modifier: Modifier = Modifier
) {
    val isApplied = appliedSnapshot != null
    val additionsCount = remember(patch.diffLines) {
        patch.diffLines.count { it.type == DiffLineType.ADD }
    }
    val deletionsCount = remember(patch.diffLines) {
        patch.diffLines.count { it.type == DiffLineType.DELETE }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.codeBg,
        border = BorderStroke(
            width = 1.dp,
            color = if (isApplied) palette.green.copy(alpha = 0.65f) else palette.border
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.codeHeader)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = patch.title,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Color(0xFFECECEC),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "+$additionsCount",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = Color(0xFF4ADE80)
                        )
                        Text(
                            text = "-$deletionsCount",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = Color(0xFFF87171)
                        )
                        if (isApplied) {
                            Text(
                                text = "• Applied",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.green
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                if (isApplied) {
                    OutlinedButton(
                        onClick = onUndoPatch,
                        border = BorderStroke(1.dp, palette.border),
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("undo_patch_button_${patch.id}")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                            contentDescription = "Undo patch",
                            tint = Color(0xFFECECEC),
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Undo",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFFECECEC)
                        )
                    }
                } else {
                    Button(
                        onClick = onApplyPatch,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.green,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("apply_patch_button_${patch.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = "Apply patch",
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Apply Patch",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 8.dp)
            ) {
                patch.diffLines.forEach { line ->
                    val rowBg = when (line.type) {
                        DiffLineType.DELETE -> Color(0xFF451A1D)
                        DiffLineType.ADD -> Color(0xFF133B2A)
                        DiffLineType.CONTEXT -> Color.Transparent
                    }
                    val signChar = when (line.type) {
                        DiffLineType.DELETE -> "-"
                        DiffLineType.ADD -> "+"
                        DiffLineType.CONTEXT -> " "
                    }
                    val textColor = when (line.type) {
                        DiffLineType.DELETE -> Color(0xFFFCA5A5)
                        DiffLineType.ADD -> Color(0xFF86EFAC)
                        DiffLineType.CONTEXT -> Color(0xFFD1D5DB)
                    }
                    val numStr = (line.newLineNum ?: line.oldLineNum ?: 0).toString().padStart(2, ' ')

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(rowBg)
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = numStr,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = Color(0xFF6B7280),
                            modifier = Modifier.width(24.dp)
                        )
                        Text(
                            text = signChar,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = textColor,
                            modifier = Modifier.width(14.dp)
                        )
                        Text(
                            text = line.text,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = textColor
                        )
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtifactsCanvasSheet(
    canvas: CanvasArtifactState,
    onUpdateCode: (String) -> Unit,
    onSaveToChat: () -> Unit,
    onCopiedCode: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = OxyTheme.palette
    val clipboard = LocalClipboardManager.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val canHtmlPreview = remember(canvas.language, canvas.editedCode) {
        isHtmlPreviewable(canvas.language, canvas.editedCode)
    }
    var activeTabIsPreview by remember(canvas.messageId, canvas.language, canvas.originalCode) {
        mutableStateOf(canHtmlPreview)
    }
    val hasUnsavedChanges = canvas.editedCode != canvas.originalCode
    var reloadKey by remember { mutableIntStateOf(0) }
    var renderCrashed by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.sidebarBg,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Header bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.sidebarBg)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = null,
                        tint = palette.green,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        val artifactTitle = remember(canvas.language, canvas.editedCode) {
                            extractArtifactTitle(canvas.language, null, canvas.editedCode)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = artifactTitle,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = palette.surfaceHigh
                            ) {
                                Text(
                                    text = "${canvas.language.uppercase(Locale.US)} v${canvas.version}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.green,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = if (hasUnsavedChanges) "Unsaved live edits" else "Synced with chat artifact",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasUnsavedChanges) palette.amber else palette.textSecondary
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Button(
                        onClick = onSaveToChat,
                        enabled = hasUnsavedChanges,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.green,
                            contentColor = Color.White,
                            disabledContainerColor = palette.surfaceHigh,
                            disabledContentColor = palette.textTertiary
                        ),
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("canvas_save_button")
                    ) {
                        Icon(
                            imageVector = if (hasUnsavedChanges) Icons.Rounded.Save else Icons.Rounded.Check,
                            contentDescription = "Save Canvas changes to chat",
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (hasUnsavedChanges) "Save" else "Saved",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }

                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(canvas.editedCode))
                            onCopiedCode()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy Canvas code",
                            tint = palette.textSecondary
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("canvas_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close Canvas",
                            tint = palette.textPrimary
                        )
                    }
                }
            }

            // Segmented Code / Preview bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.sidebarBg)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CanvasTabPill(
                    label = "Code Editor",
                    icon = Icons.Rounded.Code,
                    selected = !activeTabIsPreview,
                    palette = palette,
                    onClick = { activeTabIsPreview = false },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("canvas_tab_code")
                )
                CanvasTabPill(
                    label = if (canHtmlPreview) "Live Preview" else "Formatted View",
                    icon = Icons.Rounded.PlayArrow,
                    selected = activeTabIsPreview,
                    palette = palette,
                    onClick = {
                        activeTabIsPreview = true
                        reloadKey++
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("canvas_tab_preview")
                )
            }

            HorizontalDivider(color = palette.borderSubtle)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.codeBg)
            ) {
                if (!activeTabIsPreview) {
                    OutlinedTextField(
                        value = canvas.editedCode,
                        onValueChange = onUpdateCode,
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            color = Color(0xFFE6EDF3)
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = palette.codeBg,
                            unfocusedContainerColor = palette.codeBg,
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            cursorColor = palette.green
                        ),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp)
                            .testTag("canvas_code_editor")
                    )
                } else if (canHtmlPreview) {
                    val safeHtml = remember(canvas.editedCode, reloadKey) {
                        buildSafeHtmlPreviewDocument(canvas.editedCode)
                    }
                    if (renderCrashed) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = palette.amber,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Preview renderer reset safely",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    renderCrashed = false
                                    reloadKey++
                                }
                            ) {
                                Text("Reload Preview")
                            }
                        }
                    } else {
                        key(reloadKey, safeHtml) {
                            AndroidView(
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        setLayerType(
                                            if (OxyWebViewRuntime.preferSoftwareLayer) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_HARDWARE,
                                            null
                                        )
                                        setBackgroundColor(android.graphics.Color.parseColor("#090D16"))
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                                            settings.safeBrowsingEnabled = false
                                        }
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        settings.allowFileAccess = false
                                        settings.allowContentAccess = false
                                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                        settings.setSupportMultipleWindows(false)
                                        settings.javaScriptCanOpenWindowsAutomatically = false
                                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                        overScrollMode = View.OVER_SCROLL_NEVER
                                        isVerticalScrollBarEnabled = false
                                        isHorizontalScrollBarEnabled = false
                                        settings.useWideViewPort = true
                                        settings.loadWithOverviewMode = false
                                        settings.builtInZoomControls = false
                                        settings.displayZoomControls = false
                                        webChromeClient = WebChromeClient()
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): Boolean = !isAllowedHtmlPreviewUrl(request?.url?.toString().orEmpty())

                                            override fun shouldInterceptRequest(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): WebResourceResponse? {
                                                val url = request?.url?.toString().orEmpty()
                                                return if (isAllowedHtmlPreviewUrl(url)) null
                                                else WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                                            }

                                            override fun onRenderProcessGone(
                                                view: WebView?,
                                                detail: RenderProcessGoneDetail?
                                            ): Boolean {
                                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                                    OxyWebViewRuntime.safeDestroyWebView(view)
                                                    OxyWebViewRuntime.preferSoftwareLayer = true
                                                    OxyWebViewRuntime.rendererCrashCount += 1
                                                    renderCrashed = true
                                                    return true
                                                }
                                                return super.onRenderProcessGone(view, detail)
                                            }
                                        }
                                        loadDataWithBaseURL("https://oxy.local/", safeHtml, "text/html", "UTF-8", null)
                                    }
                                },
                                onRelease = { webView ->
                                    OxyWebViewRuntime.safeDestroyWebView(webView)
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0xFF090D16))
                            )
                        }
                    }
                } else {
                    val highlighted = remember(canvas.language, canvas.editedCode) {
                        highlightSyntax(canvas.language, canvas.editedCode)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Live visual preview runs for HTML / SVG files. Switch to Code Editor to edit ${canvas.language} directly and tap Save.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF9CA3AF)
                        )
                        SelectionContainer {
                            Text(
                                text = highlighted,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 13.sp,
                                lineHeight = 20.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CanvasTabPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    palette: OxyPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) palette.surfaceHigh else palette.composerBg,
        border = BorderStroke(1.dp, if (selected) palette.green.copy(alpha = 0.65f) else palette.borderSubtle),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .minimumInteractiveComponentSize()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) palette.green else palette.textSecondary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) palette.textPrimary else palette.textSecondary
            )
        }
    }
}
