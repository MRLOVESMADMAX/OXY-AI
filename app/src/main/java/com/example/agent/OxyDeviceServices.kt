package com.example.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.data.model.AttachedDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale

object OxyMediaLoader {
    private const val MAX_IMAGE_DIM = 1280
    private const val MAX_DOC_BYTES = 32_000

    suspend fun loadScaledBitmap(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            var sampleSize = 1
            while (boundsOpts.outWidth / sampleSize > MAX_IMAGE_DIM ||
                boundsOpts.outHeight / sampleSize > MAX_IMAGE_DIM
            ) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        }.getOrNull()
    }

    suspend fun readAttachedDocument(context: Context, uri: Uri): AttachedDocument? = withContext(Dispatchers.IO) {
        runCatching {
            var fileName = "attached_file.txt"
            var sizeBytes = 0L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIndex >= 0) fileName = cursor.getString(nameIndex) ?: fileName
                    if (sizeIndex >= 0) sizeBytes = cursor.getLong(sizeIndex)
                }
            }
            val mimeType = context.contentResolver.getType(uri) ?: "text/plain"
            val extracted = context.contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(MAX_DOC_BYTES)
                val read = stream.read(buffer)
                if (read > 0) String(buffer, 0, read, Charsets.UTF_8) else ""
            }.orEmpty()

            if (extracted.isBlank()) return@runCatching null
            AttachedDocument(
                fileName = fileName,
                mimeType = mimeType,
                sizeBytes = if (sizeBytes > 0L) sizeBytes else extracted.length.toLong(),
                extractedText = extracted
            )
        }.getOrNull()
    }
}

class OxyTtsController(context: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false

    private val _speakingMessageId = MutableStateFlow<String?>(null)
    val speakingMessageId: StateFlow<String?> = _speakingMessageId.asStateFlow()

    @Volatile
    private var pendingOnDone: (() -> Unit)? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val indianEnglish = Locale.forLanguageTag("en-IN")
                val result = tts?.setLanguage(indianEnglish)
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.US)
                }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        _speakingMessageId.value = null
                        val cb = pendingOnDone
                        pendingOnDone = null
                        cb?.invoke()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _speakingMessageId.value = null
                        pendingOnDone = null
                    }
                })
                ready = true
            }
        }
    }

    fun toggleSpeak(
        messageId: String,
        markdownText: String,
        speechRate: Float = 1.0f,
        onComplete: (() -> Unit)? = null
    ) {
        if (!ready) {
            onComplete?.invoke()
            return
        }
        if (_speakingMessageId.value == messageId) {
            stop()
            return
        }
        val cleanText = stripMarkdownForSpeech(markdownText).take(3500)
        if (cleanText.isBlank()) {
            onComplete?.invoke()
            return
        }
        pendingOnDone = onComplete
        tts?.setSpeechRate(speechRate.coerceIn(0.6f, 1.8f))
        _speakingMessageId.value = messageId
        tts?.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, messageId)
    }

    fun speakFresh(
        messageId: String,
        markdownText: String,
        speechRate: Float = 1.0f,
        onComplete: (() -> Unit)? = null
    ) {
        if (!ready) {
            onComplete?.invoke()
            return
        }
        val cleanText = stripMarkdownForSpeech(markdownText).take(3500)
        if (cleanText.isBlank()) {
            onComplete?.invoke()
            return
        }
        pendingOnDone = onComplete
        tts?.setSpeechRate(speechRate.coerceIn(0.6f, 1.8f))
        _speakingMessageId.value = messageId
        tts?.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, messageId)
    }

    fun stop() {
        pendingOnDone = null
        tts?.stop()
        _speakingMessageId.value = null
    }

    fun shutdown() {
        pendingOnDone = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
        _speakingMessageId.value = null
    }

    private fun stripMarkdownForSpeech(text: String): String = text
        .replace(Regex("```[\\s\\S]*?```"), " Code block included. ")
        .replace(Regex("\\|[^\\n]+\\|"), " Table row. ")
        .replace(Regex("`([^`]+)`"), "$1")
        .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
        .replace(Regex("\\*([^*]+)\\*"), "$1")
        .replace(Regex("(?m)^#{1,6}\\s*"), "")
        .replace(Regex("(?m)^>\\s*"), "")
        .replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1")
        .replace(Regex("https?://\\S+"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
}
