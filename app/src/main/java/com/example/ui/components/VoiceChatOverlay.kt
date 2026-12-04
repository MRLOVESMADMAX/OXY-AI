package com.example.ui.components

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.ui.theme.OxyTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceChatOverlay(
    isThinking: Boolean,
    isSpeaking: Boolean,
    latestVoiceReply: Pair<String, String>?,
    autoListenLoop: Boolean,
    onSubmitSpokenPrompt: (String) -> Unit,
    onConsumeVoiceReply: () -> Unit,
    onSpeakReply: (msgId: String, markdown: String, onFinished: () -> Unit) -> Unit,
    onStopAudio: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = OxyTheme.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var lastSpokenTranscript by remember { mutableStateOf<String?>(null) }
    var voiceError by remember { mutableStateOf<String?>(null) }
    var loopActive by remember { mutableStateOf(autoListenLoop) }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrBlank()) {
                voiceError = null
                lastSpokenTranscript = spoken
                onSubmitSpokenPrompt(spoken)
            }
        } else {
            loopActive = false
        }
    }

    fun launchRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "OXY 4.1 Voice Chat (English / Hinglish)")
        }
        runCatching { speechLauncher.launch(intent) }
            .onFailure {
                voiceError = "Speech recognizer unavailable on this device."
                loopActive = false
            }
    }

    LaunchedEffect(Unit) {
        if (!isThinking && !isSpeaking) {
            launchRecognizer()
        }
    }

    LaunchedEffect(latestVoiceReply) {
        val reply = latestVoiceReply ?: return@LaunchedEffect
        onConsumeVoiceReply()
        if (autoListenLoop) {
            onSpeakReply(reply.first, reply.second) {
                if (loopActive) {
                    launchRecognizer()
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            loopActive = false
            onStopAudio()
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "voice_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    val statusText = when {
        isThinking -> "OXY 4.1 is thinking…"
        isSpeaking -> "Speaking reply…"
        loopActive -> "Tap mic or speak…"
        else -> "Hands-free voice chat ready"
    }

    ModalBottomSheet(
        onDismissRequest = {
            loopActive = false
            onStopAudio()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = palette.sidebarBg
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 14.dp)
                .testTag("voice_chat_overlay")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Voice Mode",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary
                )
                IconButton(
                    onClick = {
                        loopActive = false
                        onStopAudio()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("close_voice_overlay_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close voice mode",
                        tint = palette.textSecondary
                    )
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(132.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (isSpeaking) palette.green.copy(alpha = 0.16f) else palette.accentCta.copy(alpha = 0.12f),
                    modifier = Modifier
                        .size(124.dp)
                        .scale(if (isThinking || isSpeaking) pulseScale else 1f)
                ) {}
                Surface(
                    shape = CircleShape,
                    color = if (isSpeaking) palette.green else palette.accentCta,
                    modifier = Modifier.size(78.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isSpeaking || isThinking) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                            contentDescription = statusText,
                            tint = if (isSpeaking) palette.bg else palette.onAccentCta,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }
            }

            Text(
                text = statusText,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = palette.textPrimary,
                textAlign = TextAlign.Center
            )

            if (!lastSpokenTranscript.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.composerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "“$lastSpokenTranscript”",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }

            if (voiceError != null) {
                Text(
                    text = voiceError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.red,
                    textAlign = TextAlign.Center
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isSpeaking) {
                    OutlinedButton(
                        onClick = { onStopAudio() },
                        border = BorderStroke(1.dp, palette.border),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Stop Voice", color = palette.textPrimary)
                    }
                }

                Button(
                    onClick = {
                        loopActive = true
                        onStopAudio()
                        launchRecognizer()
                    },
                    enabled = !isThinking,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentCta,
                        contentColor = palette.onAccentCta
                    ),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isThinking) "Thinking…" else "Speak Now", fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}
