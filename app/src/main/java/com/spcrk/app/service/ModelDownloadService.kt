package com.spcrk.app.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.spcrk.app.MODEL_DOWNLOAD_CHANNEL_ID
import com.spcrk.app.MainActivity
import com.spcrk.app.R
import com.spcrk.app.getAppContainer
import com.spcrk.app.ai.api.LocalModelService
import com.spcrk.app.ai.download.DownloadEvent
import com.spcrk.app.ai.download.DownloadStatus
import com.spcrk.app.ai.download.ModelDownloadState
import com.spcrk.app.ai.download.ModelDownloadStore
import com.spcrk.app.ai.download.ModelMeta
import com.spcrk.app.ui.l10n.AppStrings
import com.spcrk.app.ui.l10n.appStringsFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * 模型下載的前景服務。
 *
 * 存在的理由是 Android 的背景下載限制：一般背景協程會被凍結或連同行程一起被殺掉，
 * 動輒數百 MB 到數 GB 的模型下載因此半途而廢。前景服務 + 常駐通知是官方支援、
 * 能在使用者離開 App 後繼續傳輸的做法。
 *
 * 進度不經過 Intent 回傳，而是寫進行程級的 [ModelDownloadStore]，
 * 讓 UI 用 StateFlow 訂閱，避免畫面重建時遺漏進度。
 */
class ModelDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    private lateinit var store: ModelDownloadStore
    private lateinit var modelService: LocalModelService

    private var lastNotifyAt = 0L
    private var isForeground = false

    override fun onCreate() {
        super.onCreate()
        val container = getAppContainer(application)
        store = container.modelDownloadStore
        modelService = container.localModelService
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val modelId = intent.getStringExtra(EXTRA_MODEL_ID)
                val url = intent.getStringExtra(EXTRA_URL)
                val fileName = intent.getStringExtra(EXTRA_FILE_NAME)
                val displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: fileName
                val repoId = intent.getStringExtra(EXTRA_REPO_ID).orEmpty()
                val type = intent.getStringExtra(EXTRA_TYPE) ?: ModelMeta.TYPE_LLM
                if (modelId == null || url == null || fileName == null) {
                    Log.w(TAG, "start ignored: missing extras")
                } else {
                    enqueue(modelId, url, fileName, displayName ?: fileName, repoId, type)
                }
            }
            ACTION_CANCEL -> {
                intent.getStringExtra(EXTRA_MODEL_ID)?.let {
                    Log.i(TAG, "user cancelled from notification: $it")
                    modelService.cancelDownload(it)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun enqueue(
        modelId: String,
        url: String,
        fileName: String,
        displayName: String,
        repoId: String,
        type: String
    ) {
        if (jobs.containsKey(modelId)) {
            Log.i(TAG, "already downloading: $modelId")
            return
        }
        store.update(
            ModelDownloadState(modelId = modelId, fileName = fileName, displayName = displayName)
        )
        // startForeground 必須在 startForegroundService 後 5 秒內完成，這裡不做任何耗時工作
        goForeground()

        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = modelService.downloadModel(modelId, url, fileName) { progress ->
                    store.update(
                        ModelDownloadState(
                            modelId = modelId,
                            fileName = fileName,
                            displayName = displayName,
                            bytesDownloaded = progress.bytesDownloaded,
                            totalBytes = progress.totalBytes,
                            bytesPerSecond = progress.bytesPerSecond,
                            etaSeconds = progress.etaSeconds,
                            status = DownloadStatus.DOWNLOADING
                        )
                    )
                    maybeNotify()
                }
                when {
                    result.success -> {
                        modelService.saveModelMeta(
                            ModelMeta(
                                fileName = fileName,
                                modelId = modelId,
                                displayName = displayName,
                                type = type,
                                sourceUrl = url,
                                repoId = repoId,
                                sizeBytes = 0L,
                                downloadedAt = System.currentTimeMillis()
                            )
                        )
                        store.emit(DownloadEvent.Finished(modelId, displayName))
                    }
                    result.cancelled -> store.emit(DownloadEvent.Cancelled(modelId))
                    else -> store.emit(DownloadEvent.Failed(modelId, result.errorCode))
                }
                Log.i(TAG, "finished $modelId success=${result.success} cancelled=${result.cancelled}")
            } finally {
                store.remove(modelId)
                jobs.remove(modelId)
                if (jobs.isEmpty()) stopEverything()
            }
        }
        jobs[modelId] = job
        job.start()
    }

    private fun goForeground() {
        if (isForeground) return
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(store.states.value.values.toList()),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        isForeground = true
        lastNotifyAt = System.currentTimeMillis()
    }

    private fun stopEverything() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        isForeground = false
        stopSelf()
    }

    private fun maybeNotify(force: Boolean = false) {
        if (!isForeground) return
        val now = System.currentTimeMillis()
        if (!force && now - lastNotifyAt < PROGRESS_NOTIFY_INTERVAL_MS) return
        lastNotifyAt = now
        val states = store.states.value.values.toList()
        getSystemService(NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID, buildNotification(states))
    }

    private fun buildNotification(states: List<ModelDownloadState>): Notification {
        val strings = currentStrings()
        val builder = NotificationCompat.Builder(this, MODEL_DOWNLOAD_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        val single = states.singleOrNull()
        if (single != null) {
            builder
                .setContentTitle(single.displayName)
                .setContentText(
                    "${single.percent}% · ${formatSpeed(single.bytesPerSecond)} · " +
                        formatEta(single.etaSeconds, strings)
                )
                .setProgress(100, single.percent, single.totalBytes <= 0L)
                .addAction(0, strings.cancel, cancelIntent(single.modelId))
            return builder.build()
        }

        if (states.isEmpty()) {
            builder.setContentTitle(getString(R.string.app_name))
            return builder.build()
        }

        val average = (states.sumOf { it.fraction.toDouble() } / states.size * 100).toInt()
        builder
            .setContentTitle(states.last().displayName)
            .setContentText(strings.activeDownloadsFormat.replace("%d", states.size.toString()))
            .setProgress(100, average, false)
        return builder.build()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun cancelIntent(modelId: String): PendingIntent = PendingIntent.getService(
        this,
        modelId.hashCode(),
        Intent(this, ModelDownloadService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_MODEL_ID, modelId)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun currentStrings(): AppStrings =
        appStringsFor(getAppContainer(application).settingsStore.languageFlow.value)

    private fun formatSpeed(bytesPerSecond: Long): String = when {
        bytesPerSecond <= 0L -> "-- MB/s"
        bytesPerSecond >= 1024L * 1024L -> "%.1f MB/s".format(bytesPerSecond / 1024.0 / 1024.0)
        else -> "%.0f KB/s".format(bytesPerSecond / 1024.0)
    }

    private fun formatEta(etaSeconds: Long, strings: AppStrings): String = when {
        etaSeconds < 0L -> "--"
        etaSeconds >= 60L -> "${strings.etaLabel} ${etaSeconds / 60L}m ${etaSeconds % 60L}s"
        else -> "${strings.etaLabel} ${etaSeconds}s"
    }

    companion object {
        private const val TAG = "ModelDownloadService"
        private const val NOTIFICATION_ID = 2001
        private const val PROGRESS_NOTIFY_INTERVAL_MS = 1000L

        const val ACTION_START = "com.spcrk.app.action.MODEL_DOWNLOAD_START"
        const val ACTION_CANCEL = "com.spcrk.app.action.MODEL_DOWNLOAD_CANCEL"
        const val EXTRA_MODEL_ID = "modelId"
        const val EXTRA_URL = "url"
        const val EXTRA_FILE_NAME = "fileName"
        const val EXTRA_DISPLAY_NAME = "displayName"
        const val EXTRA_REPO_ID = "repoId"
        const val EXTRA_TYPE = "type"

        fun start(
            context: Context,
            modelId: String,
            url: String,
            fileName: String,
            displayName: String,
            repoId: String = "",
            type: String = ModelMeta.TYPE_UNKNOWN
        ) {
            val intent = Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MODEL_ID, modelId)
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_FILE_NAME, fileName)
                putExtra(EXTRA_DISPLAY_NAME, displayName)
                putExtra(EXTRA_REPO_ID, repoId)
                putExtra(EXTRA_TYPE, type)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
