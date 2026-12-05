package com.example.agent

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import android.util.Log
import com.example.data.model.DeviceRamInfo
import com.example.data.model.DownloadableModelSpec
import com.example.data.model.InstalledLocalModel
import com.example.data.model.LocalModelFormat
import com.example.data.model.ModelDownloadPhase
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
private val ALLOWED_MODEL_EXTENSIONS = setOf("task", "litertlm", "bin")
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
    private val appContext = context.applicationContext
    private val modelsDir = File(appContext.filesDir, "oxy_models").apply {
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

    fun inspectDeviceRam(): DeviceRamInfo {
        return runCatching {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return@runCatching DeviceRamInfo()
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            val gb = 1024f * 1024f * 1024f
            DeviceRamInfo(
                totalRamGb = (info.totalMem / gb).coerceAtLeast(0f),
                availableRamGb = (info.availMem / gb).coerceAtLeast(0f)
            )
        }.getOrDefault(DeviceRamInfo())
    }

    fun refreshInstalledModels() {
        modelsDir.listFiles()?.forEach { file ->
            if (file.isFile && com.example.data.model.OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(file.name)) {
                runCatching { file.delete() }
            }
        }
        val list = modelsDir.listFiles()
            ?.filter { file ->
                file.isFile &&
                    !file.name.endsWith(".part") &&
                    file.length() >= MIN_VALID_MODEL_BYTES &&
                    file.extension.lowercase() in ALLOWED_MODEL_EXTENSIONS &&
                    !com.example.data.model.OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(file.name)
            }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                InstalledLocalModel(
                    fileName = file.name,
                    absolutePath = file.absolutePath,
                    sizeBytes = file.length(),
                    format = LocalModelFormat.fromExtension(file.extension),
                    lastModifiedMs = file.lastModified()
                )
            }
            .orEmpty()
        _installedModels.value = list
    }

    fun clearDownloadStatus() {
        if (_downloadProgress.value?.isDownloading != true) {
            _downloadProgress.value = null
        }
    }

    suspend fun downloadModel(spec: DownloadableModelSpec): Result<InstalledLocalModel> {
        val candidateUrls = (listOf(spec.downloadUrl) + spec.fallbackUrls).distinct()
        var lastResult: Result<InstalledLocalModel>? = null
        for (url in candidateUrls) {
            val attempt = downloadFromUrl(
                modelId = spec.id,
                fileName = spec.fileName,
                url = url
            )
            if (attempt.isSuccess) return attempt
            if (attempt.exceptionOrNull() is CancellationException) return attempt
            lastResult = attempt
        }
        return lastResult ?: Result.failure(IllegalStateException("No download URL configured for ${spec.title}"))
    }

    suspend fun downloadCustomUrl(rawUrl: String): Result<InstalledLocalModel> {
        val cleanUrl = rawUrl.trim()
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) {
            return Result.failure(IllegalArgumentException("Enter a valid https:// HuggingFace or direct .task URL."))
        }
        val pathPart = cleanUrl.substringBefore("?").substringAfterLast("/").trim()
        val sanitizedName = pathPart.replace(Regex("[^A-Za-z0-9._\\-]"), "_")
        val ext = sanitizedName.substringAfterLast('.', "").lowercase()
        if (ext !in ALLOWED_MODEL_EXTENSIONS) {
            return Result.failure(
                IllegalArgumentException("Only in-app model files (.task, .litertlm, .bin) are supported.")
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
            activeCall?.cancel()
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
                isDownloading = true,
                phase = ModelDownloadPhase.DOWNLOADING
            )

            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val codeMsg = if (response.code == 401 || response.code == 403) {
                        "Model repository requires access or returned HTTP ${response.code}. Pick another model from the list."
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
                        phase = ModelDownloadPhase.ERROR,
                        error = codeMsg
                    )
                    return@withContext Result.failure(IllegalStateException(codeMsg))
                }

                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if ("text/html" in contentType) {
                    val msg = "Download URL returned an HTML webpage instead of .task model weights."
                    _downloadProgress.value = ModelDownloadProgress(
                        modelId = modelId,
                        fileName = safeFileName,
                        bytesDownloaded = 0L,
                        totalBytes = -1L,
                        speedBytesPerSec = 0L,
                        isDownloading = false,
                        phase = ModelDownloadPhase.ERROR,
                        error = msg
                    )
                    return@withContext Result.failure(IllegalStateException(msg))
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
                        phase = ModelDownloadPhase.ERROR,
                        error = msg
                    )
                    return@withContext Result.failure(IllegalStateException(msg))
                }

                var downloaded = 0L
                val startTime = System.currentTimeMillis()
                var lastEmitTime = startTime
                var checkedMagicBytes = false

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (coroutineContext[Job]?.isActive != false) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            if (!checkedMagicBytes && read > 0) {
                                checkedMagicBytes = true
                                val head = String(buffer, 0, minOf(read, 256), Charsets.UTF_8).trimStart().lowercase()
                                if (head.startsWith("<!doctype html") || head.startsWith("<html")) {
                                    throw IllegalStateException("URL served an HTML page instead of binary .task weights.")
                                }
                            }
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
                                    isDownloading = true,
                                    phase = ModelDownloadPhase.DOWNLOADING
                                )
                                lastEmitTime = now
                            }
                        }
                    }
                }

                if (coroutineContext[Job]?.isActive == false) {
                    partFile.delete()
                    _downloadProgress.value = ModelDownloadProgress(
                        modelId = modelId,
                        fileName = safeFileName,
                        bytesDownloaded = downloaded,
                        totalBytes = totalBytes,
                        speedBytesPerSec = 0L,
                        isDownloading = false,
                        phase = ModelDownloadPhase.CANCELLED
                    )
                    return@withContext Result.failure(CancellationException("Download cancelled"))
                }

                if (downloaded < MIN_VALID_MODEL_BYTES) {
                    partFile.delete()
                    val msg = "Downloaded file was incomplete ($downloaded bytes) — check your internet connection or URL."
                    _downloadProgress.value = ModelDownloadProgress(
                        modelId = modelId,
                        fileName = safeFileName,
                        bytesDownloaded = downloaded,
                        totalBytes = totalBytes,
                        speedBytesPerSec = 0L,
                        isDownloading = false,
                        phase = ModelDownloadPhase.ERROR,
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
            _downloadProgress.value = ModelDownloadProgress(
                modelId = modelId,
                fileName = safeFileName,
                bytesDownloaded = finalFile.length(),
                totalBytes = finalFile.length(),
                speedBytesPerSec = 0L,
                isDownloading = false,
                phase = ModelDownloadPhase.COMPLETED
            )

            val installed = _installedModels.value.firstOrNull { it.fileName == safeFileName }
                ?: InstalledLocalModel(
                    fileName = safeFileName,
                    absolutePath = finalFile.absolutePath,
                    sizeBytes = finalFile.length(),
                    format = LocalModelFormat.fromExtension(finalFile.extension),
                    lastModifiedMs = finalFile.lastModified()
                )
            Result.success(installed)
        } catch (e: CancellationException) {
            partFile.delete()
            _downloadProgress.value = ModelDownloadProgress(
                modelId = modelId,
                fileName = safeFileName,
                bytesDownloaded = 0L,
                totalBytes = -1L,
                speedBytesPerSec = 0L,
                isDownloading = false,
                phase = ModelDownloadPhase.CANCELLED
            )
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
                phase = ModelDownloadPhase.ERROR,
                error = msg
            )
            Result.failure(e)
        } finally {
            activeCall = null
        }
    }

    fun cancelDownload() {
        runCatching { activeCall?.cancel() }
        _downloadProgress.value = _downloadProgress.value?.copy(
            isDownloading = false,
            phase = ModelDownloadPhase.CANCELLED
        )
    }

    fun deleteModel(fileName: String): Boolean {
        val cleanName = File(fileName).name
        val target = File(modelsDir, cleanName)
        val part = File(modelsDir, "$cleanName.part")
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
