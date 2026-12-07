package com.example.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.agent.OxyLocalModelManager
import com.example.agent.OxyOnDeviceRunner
import com.example.agent.OxyProjectWorkspaceManager
import com.example.viewmodel.StreamingDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val BG_TAG = "OxyBackgroundTask"
private const val CHANNEL_PROGRESS = "oxy_bg_tasks"
private const val CHANNEL_COMPLETE = "oxy_bg_complete"
private const val FOREGROUND_NOTIFICATION_ID = 4101
private const val COMPLETION_NOTIFICATION_ID = 4102

/**
 * Process-scoped runtime that keeps on-device AI generation and offline model downloads
 * alive even when the user switches apps or closes the Activity.
 */
object OxyBackgroundTaskRuntime {
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val streamingDraft: MutableStateFlow<StreamingDraft?> = MutableStateFlow(null)

    @Volatile
    var activeGenerationJob: Job? = null

    @Volatile
    var activeDownloadJob: Job? = null

    @Volatile
    var activeSideBrainJob: Job? = null

    @Volatile
    var lastActiveConversationId: String? = null

    @Volatile
    private var sharedRunner: OxyOnDeviceRunner? = null

    @Volatile
    private var sharedModelManager: OxyLocalModelManager? = null

    @Volatile
    private var sharedProjectManager: OxyProjectWorkspaceManager? = null

    @Volatile
    private var activeTaskTitle: String = "OXY is working…"

    @Volatile
    private var activeTaskDetail: String = "Running AI task in background"

    @Volatile
    private var lastNotificationUpdateMs = AtomicLong(0L)

    private val isForeground = AtomicBoolean(true)
    private val activeTasks = ConcurrentHashMap<String, String>()
    private val lock = Any()

    fun setAppInForeground(inForeground: Boolean) {
        isForeground.set(inForeground)
    }

    fun isAppInForeground(): Boolean = isForeground.get()

    fun hasActiveTasks(): Boolean = activeTasks.isNotEmpty() ||
        activeGenerationJob?.isActive == true ||
        activeDownloadJob?.isActive == true ||
        activeSideBrainJob?.isActive == true

    fun getOrCreateRunner(context: Context): OxyOnDeviceRunner {
        sharedRunner?.let { return it }
        return synchronized(lock) {
            sharedRunner ?: OxyOnDeviceRunner(context.applicationContext).also { sharedRunner = it }
        }
    }

    fun getOrCreateModelManager(context: Context): OxyLocalModelManager {
        sharedModelManager?.let { return it }
        return synchronized(lock) {
            sharedModelManager ?: OxyLocalModelManager(context.applicationContext).also { sharedModelManager = it }
        }
    }

    fun getOrCreateProjectManager(context: Context): OxyProjectWorkspaceManager {
        sharedProjectManager?.let { return it }
        return synchronized(lock) {
            sharedProjectManager ?: OxyProjectWorkspaceManager(context.applicationContext).also { sharedProjectManager = it }
        }
    }

    internal fun currentNotificationText(): Pair<String, String> = activeTaskTitle to activeTaskDetail

    fun beginTask(context: Context?, taskId: String, title: String, detail: String) {
        activeTasks[taskId] = title
        activeTaskTitle = title
        activeTaskDetail = detail
        lastNotificationUpdateMs.set(System.currentTimeMillis())
        val appCtx = context?.applicationContext ?: return
        ensureNotificationChannels(appCtx)
        val intent = Intent(appCtx, OxyBackgroundTaskService::class.java).apply {
            action = OxyBackgroundTaskService.ACTION_START_OR_UPDATE
            putExtra(OxyBackgroundTaskService.EXTRA_TITLE, title)
            putExtra(OxyBackgroundTaskService.EXTRA_DETAIL, detail)
        }
        runCatching {
            ContextCompat.startForegroundService(appCtx, intent)
        }.onFailure { err ->
            Log.w(BG_TAG, "Could not elevate to foreground service: ${err.message}")
        }
    }

    fun updateTaskProgress(context: Context?, title: String, detail: String, force: Boolean = false) {
        if (activeTasks.isEmpty()) return
        val now = System.currentTimeMillis()
        val prev = lastNotificationUpdateMs.get()
        if (!force && now - prev < 1500L) return
        if (!lastNotificationUpdateMs.compareAndSet(prev, now) && !force) return
        activeTaskTitle = title
        activeTaskDetail = detail
        val appCtx = context?.applicationContext ?: return
        runCatching {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(FOREGROUND_NOTIFICATION_ID, buildOngoingNotification(appCtx, title, detail))
        }
    }

    fun finishTask(
        context: Context?,
        taskId: String,
        completedTitle: String? = null,
        completedDetail: String? = null,
        notifyIfBackground: Boolean = false
    ) {
        activeTasks.remove(taskId)
        val appCtx = context?.applicationContext ?: return
        if (notifyIfBackground && !isForeground.get() && !completedTitle.isNullOrBlank()) {
            postCompletionNotification(appCtx, completedTitle, completedDetail.orEmpty())
        }
        if (activeTasks.isEmpty()) {
            runCatching {
                appCtx.stopService(Intent(appCtx, OxyBackgroundTaskService::class.java))
            }
        }
    }

    fun cancelAllActiveTasks(context: Context?) {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        activeSideBrainJob?.cancel()
        activeSideBrainJob = null
        sharedModelManager?.cancelDownload()
        streamingDraft.value = null
        activeTasks.clear()
        val appCtx = context?.applicationContext ?: return
        runCatching {
            appCtx.stopService(Intent(appCtx, OxyBackgroundTaskService::class.java))
        }
    }

    internal fun ensureNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val ongoingChannel = NotificationChannel(
            CHANNEL_PROGRESS,
            "Active AI Tasks",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps offline AI replies and model downloads running when the app is minimized."
            setShowBadge(false)
        }
        val completeChannel = NotificationChannel(
            CHANNEL_COMPLETE,
            "Completed Replies",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Alerts you when an AI reply or download finishes in the background."
        }
        nm.createNotificationChannel(ongoingChannel)
        nm.createNotificationChannel(completeChannel)
    }

    internal fun buildOngoingNotification(context: Context, title: String, detail: String): Notification {
        ensureNotificationChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(context, OxyBackgroundTaskService::class.java).apply {
            action = OxyBackgroundTaskService.ACTION_STOP_ALL
        }
        val stopPending = PendingIntent.getService(
            context,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .addAction(0, "Stop", stopPending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
    }

    private fun postCompletionNotification(context: Context, title: String, detail: String) {
        ensureNotificationChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            2,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(detail.ifBlank { "Tap to view in OXY AI" })
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail.ifBlank { "Tap to view in OXY AI" }))
                .setAutoCancel(true)
                .setContentIntent(openPending)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            nm.notify(COMPLETION_NOTIFICATION_ID, notification)
        }
    }
}

/**
 * Play-Policy-compliant dataSync Foreground Service that keeps offline LLM generation and model
 * downloads alive until completion when the user switches away or closes the app.
 */
class OxyBackgroundTaskService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_ALL) {
            OxyBackgroundTaskRuntime.cancelAllActiveTasks(applicationContext)
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        val (defaultTitle, defaultDetail) = OxyBackgroundTaskRuntime.currentNotificationText()
        val title = intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: defaultTitle
        val detail = intent?.getStringExtra(EXTRA_DETAIL)?.takeIf { it.isNotBlank() } ?: defaultDetail
        val notification = OxyBackgroundTaskRuntime.buildOngoingNotification(applicationContext, title, detail)

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(this, FOREGROUND_NOTIFICATION_ID, notification, fgsType)
        }.onFailure { err ->
            Log.w(BG_TAG, "Foreground promotion failed: ${err.message}")
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        acquireSafetyWakeLock()

        if (!OxyBackgroundTaskRuntime.hasActiveTasks()) {
            stopSelfCleanly()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(BG_TAG, "Foreground service timeout reached; stopping cleanly")
        stopSelfCleanly()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep running if an active generation or download is in progress!
        if (!OxyBackgroundTaskRuntime.hasActiveTasks()) {
            stopSelfCleanly()
        }
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun acquireSafetyWakeLock() {
        if (wakeLock?.isHeld != true) {
            runCatching {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@runCatching
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "oxy:ai_background_task").apply {
                    setReferenceCounted(false)
                    // Safety cap of 10 minutes so battery can never be drained indefinitely
                    acquire(10L * 60L * 1000L)
                }
            }
        }
        if (wifiLock?.isHeld != true) {
            runCatching {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return@runCatching
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "oxy:ai_background_wifi").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        }
        wifiLock = null
    }

    private fun stopSelfCleanly() {
        releaseWakeLock()
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    companion object {
        const val ACTION_START_OR_UPDATE = "com.example.action.OXY_BG_START_OR_UPDATE"
        const val ACTION_STOP_ALL = "com.example.action.OXY_BG_STOP_ALL"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_DETAIL = "extra_detail"
    }
}
