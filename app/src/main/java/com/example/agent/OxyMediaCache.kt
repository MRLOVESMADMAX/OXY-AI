package com.example.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class OxyMediaCache(context: Context) {
    private val thumbsDir = File(context.applicationContext.filesDir, "oxy_thumbs").apply {
        if (!exists()) mkdirs()
    }

    suspend fun saveThumbnail(key: String, bitmap: Bitmap): File? = withContext(Dispatchers.IO) {
        if (key.isBlank()) return@withContext null
        runCatching {
            val safeKey = key.replace(Regex("[^A-Za-z0-9_\\-]"), "_")
            val file = File(thumbsDir, "$safeKey.jpg")
            val scaled = scaleForThumb(bitmap, 280)
            FileOutputStream(file).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            if (scaled !== bitmap) scaled.recycle()
            file
        }.getOrNull()
    }

    fun getThumbnailFile(key: String): File? {
        if (key.isBlank()) return null
        val safeKey = key.replace(Regex("[^A-Za-z0-9_\\-]"), "_")
        val file = File(thumbsDir, "$safeKey.jpg")
        return if (file.exists() && file.length() > 0L) file else null
    }

    suspend fun loadThumbnailBitmap(key: String): Bitmap? = withContext(Dispatchers.IO) {
        val file = getThumbnailFile(key) ?: return@withContext null
        runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    fun totalCacheBytes(): Long =
        thumbsDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    fun clearCache(): Int {
        var count = 0
        thumbsDir.listFiles()?.forEach { file ->
            if (file.isFile && file.delete()) count++
        }
        return count
    }

    private fun scaleForThumb(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = minOf(maxDim.toFloat() / w, maxDim.toFloat() / h)
        return Bitmap.createScaledBitmap(
            src,
            (w * ratio).toInt().coerceAtLeast(1),
            (h * ratio).toInt().coerceAtLeast(1),
            true
        )
    }
}
