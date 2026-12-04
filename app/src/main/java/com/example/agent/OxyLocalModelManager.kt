package com.example.agent

import android.content.Context
import android.os.StatFs
import android.util.Log
import com.example.data.model.DownloadableModelSpec
import com.example.data.model.InstalledLocalModel
import com.example.data.model.LocalModelFormat
import com.example.data.model.ModelDownloadProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

private const val TAG = "OxyLocalModelManager"
private val ALLOWED_MODEL_EXTENSIONS = setOf("task", "litertlm", "bin", "gguf")
private const val MIN_VALID_MODEL_BYTES = 64L * 1024L

class OxyLocalModelManager(
    context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    private val modelsDir = File(context.applicationContext.filesDir, "oxy_models").apply {
        if (!exists()) mkdirs()
    }

    private val _installedModels = MutableStateFlow<List<InstalledLocalModel>>(emptyList())
    val installedModels: StateFlow<List<InstalledLocalModel>> = _installedModels.asStateFlow()

    private val _downloadProgress = MutableStateFlow<ModelDownloadProgress?>(null)
    val downloadProgress: StateFlow<ModelDownloadProgress?> = _downloadProgress.asStateFlow()

    @Volatile
    private var activeCall: okhttp3.Call? = null

    init {
        refreshInstalledModels()
    }

    fun refreshInstalledModels() {
        val list = modelsDir.listFiles()
            ?.filter { file ->
                file.isFile &&
                    !file.name.endsWith(".part") &&
                    file.length() > 0L &&
                    file.extension.lowercase() in ALLOWED_MODEL_EXTENSIONS
            }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                val format = if (file.extension.equals("gguf", ignoreCase = true)) {
                    LocalModelFormat.GGUF
                } else {
                    LocalModelFormat.MEDIAPIPE_TASK
                }
                InstalledLocalModel(
                    fileName = file.name,
                    absolutePath = file.absolutePath,
                    sizeBytes = file.length(),
                    format = format,
                    lastModifiedMs = file.lastModified()
                )
            }
            .orEmpty()
        _installedModels.value = list
    }

    suspend fun downloadModel(spec: DownloadableModelSpec): Result<InstalledLocalModel> =
        downloadFromUrl(
            modelId = spec.id,
            fileName = spec.fileName,
            url = spec.downloadUrl
        )

    suspend fun downloadCustomUrl(rawUrl: String): Result<InstalledLocalModel> {
        val cleanUrl = rawUrl.trim()
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) {
            return Result.failure(IllegalArgumentException("Enter a valid https:// HuggingFace or direct model URL."))
        }
        val pathPart = cleanUrl.substringBefore("?").substringAfterLast("/").trim()
        val sanitizedName = pathPart.replace(Regex("[^A-Za-z0-9._\\-]"), "_")
        val ext = sanitizedName.substringAfterLast('.', "").lowercase()
        if (ext !in ALLOWED_MODEL_EXTENSIONS) {
            return Result.failure(
                IllegalArgumentException("Only model data files (.task, .litertlm, .bin, .gguf) can be downloaded.")
            )
        }
        val safeName = sanitizedName.ifBlank { "custom_model.$ext" }
        return downloadFromUrl(
            modelId = "custom_${safeName.hashCode()}",
            fileName = safeName,
            url = cleanUrl
        )
    }

    private suspend fun downloadFromUrl(
        modelId: String,
        fileName: String,
        url: String
    ): Result<InstalledLocalModel> = withContext(Dispatchers.IO) {
        val safeFileName = File(fileName).name
        val finalFile = File(modelsDir, safeFileName)
        val partFile = File(modelsDir, "$safeFileName.part")

        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "OXY-4.1-Android/1.0")
                .build()

            val call = httpClient.newCall(request)
            activeCall = call

            _downloadProgress.value = ModelDownloadProgress(
                modelId = modelId,
                fileName = safeFileName,
                bytesDownloaded = 0L,
                totalBytes = -1L,
                speedBytesPerSec = 0L,
                isDownloading = true
            )

            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val codeMsg = if (response.code == 401 || response.code == 403) {
                        "Repository requires auth/gated license (HTTP ${response.code}). Pick a public model from the catalog."
                    } else {
                        "Download failed (HTTP ${response.code})"
                    }
                    _downloadProgress.value = ModelDownloadProgress(
                        modelId = modelId,
                        fileName = safeFileName,
                        bytesDownloaded = 0L,
                        totalBytes = -1L,
                        speedBytesPerSec = 0L,
                        isDownloading = false,
                        error = codeMsg
                    )
                    return@withContext Result.failure(IllegalStateException(codeMsg))
                }

                val body = response.body ?: throw IllegalStateException("Empty download stream")
                val totalBytes = body.contentLength()
                val availableBytes = runCatching { StatFs(modelsDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
                if (totalBytes > 0L && availableBytes < totalBytes + 64L * 1024L * 1024L) {
                    val needMb = (totalBytes / (1024L * 1024L)) + 64L
                    val msg = "Insufficient storage: need ~${needMb} MB free to download $safeFileName."
                    _downloadProgress.value = ModelDownloadProgress(
                        modelId = modelId,
                        fileName = safeFileName,
                        bytesDownloaded = 0L,
                        totalBytes = totalBytes,
                        speedBytesPerSec = 0L,
                        isDownloading = false,
                        error = msg
                    )
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                var downloaded = 0L
                val startTime = System.currentTimeMillis()
                var lastEmitTime = startTime

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (coroutineContext[Job]?.isActive != false) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastEmitTime >= 250L) {
                                val elapsedSec = ((now - startTime).coerceAtLeast(1L)) / 1000.0
                                val speed = (downloaded / elapsedSec).toLong()
                                _downloadProgress.value = ModelDownloadProgress(
                                    modelId = modelId,
                                    fileName = safeFileName,
                                    bytesDownloaded = downloaded,
                                    totalBytes = totalBytes,
                                    speedBytesPerSec = speed,
                                    isDownloading = true
                                )
                                lastEmitTime = now
                            }
                        }
                    }
                }

                if (coroutineContext[Job]?.isActive == false) {
                    partFile.delete()
                    _downloadProgress.value = null
                    return@withContext Result.failure(CancellationException("Download cancelled"))
                }

                if (downloaded < MIN_VALID_MODEL_BYTES) {
                    partFile.delete()
                    val msg = "Downloaded file was too small ($downloaded bytes) — URL may point to a webpage instead of model weights."
                    _downloadProgress.value = ModelDownloadProgress(
                        modelId = modelId,
                        fileName = safeFileName,
                        bytesDownloaded = downloaded,
                        totalBytes = totalBytes,
                        speedBytesPerSec = 0L,
                        isDownloading = false,
                        error = msg
                    )
                    return@withContext Result.failure(IllegalStateException(msg))
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
            }

            refreshInstalledModels()
            _downloadProgress.value = null

            val installed = _installedModels.value.firstOrNull { it.fileName == safeFileName }
                ?: InstalledLocalModel(
                    fileName = safeFileName,
                    absolutePath = finalFile.absolutePath,
                    sizeBytes = finalFile.length(),
                    format = if (safeFileName.endsWith(".gguf", ignoreCase = true)) {
                        LocalModelFormat.GGUF
                    } else {
                        LocalModelFormat.MEDIAPIPE_TASK
                    },
                    lastModifiedMs = finalFile.lastModified()
                )
            Result.success(installed)
        } catch (e: CancellationException) {
            partFile.delete()
            _downloadProgress.value = null
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Model download error for $fileName", e)
            partFile.delete()
            val msg = e.localizedMessage ?: "Download failed"
            _downloadProgress.value = ModelDownloadProgress(
                modelId = modelId,
                fileName = safeFileName,
                bytesDownloaded = 0L,
                totalBytes = -1L,
                speedBytesPerSec = 0L,
                isDownloading = false,
                error = msg
            )
            Result.failure(e)
        } finally {
            activeCall = null
        }
    }

    fun cancelDownload() {
        runCatching { activeCall?.cancel() }
        _downloadProgress.value = null
    }

    fun deleteModel(fileName: String): Boolean {
        val target = File(modelsDir, File(fileName).name)
        val part = File(modelsDir, "${File(fileName).name}.part")
        if (part.exists()) part.delete()
        val deleted = if (target.exists()) target.delete() else false
        refreshInstalledModels()
        return deleted
    }

    fun clearAllModels(): Int {
        var count = 0
        modelsDir.listFiles()?.forEach { file ->
            if (file.isFile && file.delete()) count++
        }
        refreshInstalledModels()
        return count
    }

    fun totalStorageBytes(): Long =
        modelsDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
}
