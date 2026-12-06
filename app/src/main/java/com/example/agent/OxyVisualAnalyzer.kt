package com.example.agent

import android.graphics.Bitmap
import android.graphics.Color
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class VisualAnalysisSummary(
    val width: Int,
    val height: Int,
    val aspectLabel: String,
    val themeLabel: String,
    val avgBrightnessPct: Int,
    val dominantHexColors: List<String>,
    val sceneHint: String,
    val promptContextBlock: String,
    val shortTraceDetail: String
)

/**
 * Fast (<15ms), zero-dependency on-device Bitmap visual analyzer.
 * Extracts verified image dimensions, aspect ratio, dark/light luminance, dominant palette hex swatches,
 * and UI-screenshot vs photograph edge/flatness heuristics so local offline models receive real,
 * grounded visual properties instead of guessing blindly.
 */
object OxyVisualAnalyzer {

    fun analyzeBitmap(bitmap: Bitmap): VisualAnalysisSummary {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val aspectLabel = classifyAspectRatio(w, h)

        val stepX = (w / 32).coerceAtLeast(1)
        val stepY = (h / 32).coerceAtLeast(1)
        val bucketCounts = HashMap<Int, Int>(64)
        var sampleCount = 0
        var lumSum = 0.0
        var flatPairs = 0
        var sharpEdges = 0
        var totalPairs = 0

        var y = 0
        while (y < h) {
            var prevLum = -1.0
            var x = 0
            while (x < w) {
                val px = bitmap.getPixel(x, y)
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                val lum = 0.299 * r + 0.587 * g + 0.114 * b
                lumSum += lum
                sampleCount++

                if (prevLum >= 0.0) {
                    val diff = abs(lum - prevLum)
                    totalPairs++
                    if (diff < 3.5) flatPairs++
                    if (diff > 45.0) sharpEdges++
                }
                prevLum = lum

                // Quantize into 32-level RGB buckets to extract clean dominant palette swatches
                val qr = (r / 32) * 32 + 16
                val qg = (g / 32) * 32 + 16
                val qb = (b / 32) * 32 + 16
                val key = (qr.coerceAtMost(255) shl 16) or (qg.coerceAtMost(255) shl 8) or qb.coerceAtMost(255)
                bucketCounts[key] = (bucketCounts[key] ?: 0) + 1

                x += stepX
            }
            y += stepY
        }

        val avgLum = if (sampleCount > 0) lumSum / sampleCount else 128.0
        val avgBrightnessPct = ((avgLum / 255.0) * 100.0).roundToInt().coerceIn(0, 100)
        val themeLabel = when {
            avgBrightnessPct <= 28 -> "Dark theme / low-light"
            avgBrightnessPct >= 72 -> "Light / bright background"
            else -> "Balanced mid-tone"
        }

        val dominantHex = bucketCounts.entries
            .sortedByDescending { it.value }
            .take(4)
            .map { String.format(Locale.US, "#%06X", it.key and 0xFFFFFF) }

        val flatRatio = if (totalPairs > 0) flatPairs.toDouble() / totalPairs else 0.0
        val edgeRatio = if (totalPairs > 0) sharpEdges.toDouble() / totalPairs else 0.0
        val sceneHint = when {
            flatRatio >= 0.58 && edgeRatio >= 0.05 -> "App UI screenshot, document, or crisp digital graphic"
            flatRatio >= 0.65 -> "Minimal graphic, slide, or solid-background screenshot"
            else -> "Natural photograph or rich textured image"
        }

        val paletteLine = dominantHex.joinToString(", ").ifBlank { "N/A" }
        val contextBlock = buildString {
            appendLine("[ATTACHED_IMAGE_METADATA — VERIFIED ON-DEVICE]")
            appendLine("- Dimensions: ${w}x${h} px ($aspectLabel)")
            appendLine("- Visual Theme: $themeLabel (${avgBrightnessPct}% average brightness)")
            appendLine("- Dominant Palette Hex: $paletteLine")
            appendLine("- Layout/Type Estimate: $sceneHint")
            append("- Grounding Note: Use these verified visual metrics accurately (e.g., if recreating a UI palette or layout). If the active offline model is text-only and cannot read fine text inside pixels, be honest and ask the user to paste any specific text/code from the image rather than inventing unseen text.")
        }

        val shortTrace = "${w}x${h} ($aspectLabel) • $themeLabel • Palette: ${dominantHex.take(3).joinToString(" ")}"
        return VisualAnalysisSummary(
            width = w,
            height = h,
            aspectLabel = aspectLabel,
            themeLabel = themeLabel,
            avgBrightnessPct = avgBrightnessPct,
            dominantHexColors = dominantHex,
            sceneHint = sceneHint,
            promptContextBlock = contextBlock,
            shortTraceDetail = shortTrace
        )
    }

    internal fun classifyAspectRatio(width: Int, height: Int): String {
        val ratio = width.toDouble() / height.coerceAtLeast(1).toDouble()
        return when {
            ratio in 0.92..1.08 -> "1:1 Square"
            ratio < 0.62 -> "Tall Portrait (Phone Screenshot)"
            ratio < 0.92 -> "Portrait"
            ratio > 1.65 -> "Widescreen Landscape"
            else -> "Landscape"
        }
    }
}
