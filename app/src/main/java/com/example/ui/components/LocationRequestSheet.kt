package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.OxyLocationService
import com.example.ui.theme.OxyTheme

/**
 * Clean Google Maps-style location request bottom sheet shown whenever the user asks
 * to find a nearest/closest place without specifying an area.
 * Supports one-tap GPS location permission + live coordinate fix, or manual area entry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationRequestSheet(
    pendingQuery: String,
    isLocating: Boolean,
    statusMessage: String?,
    onUseCurrentLocation: () -> Unit,
    onSubmitManualArea: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = OxyTheme.palette
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var manualArea by remember(pendingQuery) { mutableStateOf("") }
    val gpsDisabledHint = statusMessage?.contains("turned off", ignoreCase = true) == true

    val radarTransition = rememberInfiniteTransition(label = "location_radar")
    val pulseScale by radarTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radar_scale"
    )
    val pulseAlpha by radarTransition.animateFloat(
        initialValue = 0.42f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radar_alpha"
    )

    val mapsBlue = if (palette.isLight) Color(0xFF1A73E8) else Color(0xFF8AB4F8)
    val mapsBlueOn = if (palette.isLight) Color.White else Color(0xFF0A192F)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .testTag("location_request_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header row with close button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = CircleShape,
                    color = mapsBlue.copy(alpha = 0.14f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.MyLocation,
                            contentDescription = "Location",
                            tint = mapsBlue,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Allow location for accurate results",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Used only to find real nearby places & distances",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("location_sheet_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close location dialog",
                        tint = palette.textSecondary
                    )
                }
            }

            // Google Maps-inspired stylized map preview header with pulsing blue dot
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (palette.isLight) Color(0xFFE8F0FE) else Color(0xFF171A1E))
            ) {
                val roadColor = if (palette.isLight) Color(0xFFFFFFFF) else Color(0xFF282D35)
                val minorRoadColor = if (palette.isLight) Color(0xFFD2E3FC) else Color(0xFF20252C)
                val blockColor = if (palette.isLight) Color(0xFFDCE8FA) else Color(0xFF1C2026)

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    // Subtle city blocks
                    drawRect(color = blockColor, topLeft = Offset(w * 0.06f, h * 0.14f), size = androidx.compose.ui.geometry.Size(w * 0.18f, h * 0.32f))
                    drawRect(color = blockColor, topLeft = Offset(w * 0.72f, h * 0.16f), size = androidx.compose.ui.geometry.Size(w * 0.21f, h * 0.28f))
                    drawRect(color = blockColor, topLeft = Offset(w * 0.10f, h * 0.62f), size = androidx.compose.ui.geometry.Size(w * 0.22f, h * 0.26f))
                    drawRect(color = blockColor, topLeft = Offset(w * 0.68f, h * 0.58f), size = androidx.compose.ui.geometry.Size(w * 0.24f, h * 0.30f))

                    // Minor streets
                    drawLine(minorRoadColor, Offset(0f, h * 0.26f), Offset(w, h * 0.36f), strokeWidth = 3f)
                    drawLine(minorRoadColor, Offset(w * 0.28f, 0f), Offset(w * 0.22f, h), strokeWidth = 3f)
                    drawLine(minorRoadColor, Offset(w * 0.78f, 0f), Offset(w * 0.72f, h), strokeWidth = 3f)

                    // Primary arterial roads
                    drawLine(roadColor, Offset(0f, h * 0.56f), Offset(w, h * 0.44f), strokeWidth = 7f)
                    drawLine(roadColor, Offset(w * 0.46f, 0f), Offset(w * 0.54f, h), strokeWidth = 7f)

                    // Animated GPS radar ring
                    val center = Offset(w * 0.5f, h * 0.5f)
                    val maxRadius = h * 0.40f
                    drawCircle(
                        color = mapsBlue.copy(alpha = pulseAlpha),
                        radius = maxRadius * pulseScale,
                        center = center
                    )
                    drawCircle(
                        color = mapsBlue.copy(alpha = 0.22f),
                        radius = maxRadius * 0.62f,
                        center = center,
                        style = Stroke(
                            width = 2f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                        )
                    )
                    // Google Maps blue location dot
                    drawCircle(color = Color.White, radius = 13f, center = center)
                    drawCircle(color = mapsBlue, radius = 8.5f, center = center)
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.surface.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocationOn,
                            contentDescription = null,
                            tint = mapsBlue,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = pendingQuery.take(44),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (!statusMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceHigh,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary
                        )
                        if (gpsDisabledHint) {
                            OutlinedButton(
                                onClick = { OxyLocationService.openLocationSettings(context) },
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(1.dp, mapsBlue.copy(alpha = 0.65f)),
                                modifier = Modifier.testTag("location_open_settings_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Settings,
                                    contentDescription = "Open device location settings",
                                    tint = mapsBlue,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Turn on Device Location",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = mapsBlue
                                )
                            }
                        }
                    }
                }
            }

            // Primary Google Maps-style CTA button
            Button(
                onClick = onUseCurrentLocation,
                enabled = !isLocating,
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = mapsBlue,
                    contentColor = mapsBlueOn
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("location_allow_use_gps_button")
            ) {
                if (isLocating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = mapsBlueOn,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Getting your location…",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Use my current location",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                HorizontalDivider(modifier = Modifier.weight(1f), color = palette.borderSubtle)
                Text(
                    text = "  or enter your area  ",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary
                )
                HorizontalDivider(modifier = Modifier.weight(1f), color = palette.borderSubtle)
            }

            // Manual area / city fallback input
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = manualArea,
                    onValueChange = { manualArea = it },
                    placeholder = {
                        Text(
                            text = "e.g. Isanpur, Ahmedabad",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textTertiary
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = mapsBlue,
                        unfocusedBorderColor = palette.borderSubtle,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        cursorColor = mapsBlue
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            if (manualArea.isNotBlank() && !isLocating) {
                                onSubmitManualArea(manualArea.trim())
                            }
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("location_manual_area_input")
                )

                Button(
                    onClick = {
                        if (manualArea.isNotBlank()) {
                            onSubmitManualArea(manualArea.trim())
                        }
                    },
                    enabled = manualArea.isNotBlank() && !isLocating,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentCta,
                        contentColor = palette.onAccentCta
                    ),
                    modifier = Modifier
                        .height(54.dp)
                        .testTag("location_manual_search_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "Search near entered area",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("location_not_now_button")
                ) {
                    Text(
                        text = "Not now",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary
                    )
                }
            }
        }
    }
}
