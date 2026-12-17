package com.chadyi.c1pro.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.VolumeProviderCompat
import com.chadyi.c1pro.C1ProApplication
import com.chadyi.c1pro.MainActivity
import com.chadyi.c1pro.R
import com.chadyi.c1pro.data.settings.AppSettings
import com.chadyi.c1pro.hardware.c1pro.BleConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps BLE Opus streaming & live ASR alive in background / screen-off, and optionally provides
 * lightweight BLE standby keep-alive so pressing the physical Record key on the pen can wake
 * the phone recording pipeline and bring up the Recording UI.
 */
class RecordingForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "c1pro_live_recording"
        const val CHANNEL_ID_TRIGGER = "c1pro_pen_trigger"
        const val NOTIFICATION_ID = 1096
        const val TRIGGER_NOTIFICATION_ID = 1097

        const val ACTION_START = "com.chadyi.c1pro.action.START_RECORDING_SVC"
        const val ACTION_STOP = "com.chadyi.c1pro.action.STOP_RECORDING_SVC"
        const val ACTION_KEEP_ALIVE_BLE = "com.chadyi.c1pro.action.KEEP_ALIVE_BLE"
        const val ACTION_STOP_KEEP_ALIVE = "com.chadyi.c1pro.action.STOP_KEEP_ALIVE"
        const val ACTION_MARK_HIGHLIGHT = "com.chadyi.c1pro.action.MARK_HIGHLIGHT"
        const val ACTION_USER_STOP = "com.chadyi.c1pro.action.USER_STOP_RECORDING"
        const val ACTION_UPDATE_COUNT = "com.chadyi.c1pro.action.UPDATE_HIGHLIGHT_COUNT"

        const val EXTRA_VOLUME_KEY_ENABLED = "extra_volume_key_enabled"
        const val EXTRA_DOUBLE_TAP_ENABLED = "extra_double_tap_enabled"
        const val EXTRA_REALTIME_ASR_ENABLED = "extra_realtime_asr_enabled"
        const val EXTRA_AUTO_TRANSCRIBE = "extra_auto_transcribe"
        const val EXTRA_AUTO_SUMMARIZE = "extra_auto_summarize"
        const val EXTRA_HIGHLIGHT_COUNT = "extra_highlight_count"
        const val EXTRA_USE_BLE = "extra_use_ble"
        const val EXTRA_FALLBACK_KEEP_ALIVE = "extra_fallback_keep_alive"

        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val TRANSCRIPT_NOTIFY_THROTTLE_MS = 900L
        private const val BATTERY_POLL_INTERVAL_MS = 120_000L

        fun postPenTriggerNotification(context: Context, title: String, content: String) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val ch = NotificationChannel(
                        CHANNEL_ID_TRIGGER,
                        "录音笔物理按键触发",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "当录音笔物理按键开始录音时，快速拉起手机端录音界面。"
                        enableVibration(true)
                    }
                    nm.createNotificationChannel(ch)
                }
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_OPEN_RECORD_TAB, true)
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    )
                }
                val pi = PendingIntent.getActivity(
                    context,
                    1097,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notif = NotificationCompat.Builder(context, CHANNEL_ID_TRIGGER)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle(title)
                    .setContentText(content)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_CALL)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .setFullScreenIntent(pi, true)
                    .build()
                nm.notify(TRIGGER_NOTIFICATION_ID, notif)
            } catch (_: Exception) {
            }
        }

        fun cancelPenTriggerNotification(context: Context) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(TRIGGER_NOTIFICATION_ID)
            } catch (_: Exception) {
            }
        }
    }

    private data class ObservedState(
        val penConnected: Boolean,
        val deviceName: String,
        val batteryPercent: Int,
        val isCharging: Boolean,
        val source: LiveAudioSource,
        val activeInputLabel: String,
        val partialText: String,
        val latestFinalText: String,
        val asrStatus: String,
        val markedCount: Int,
        val settings: AppSettings
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var batteryPollJob: Job? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaSession: MediaSessionCompat? = null
    private var silentAudioTrack: AudioTrack? = null
    private var volumeReceiverRegistered = false
    private var volumeKeyHookActive = false
    private var savedMusicVolume: Int = -1
    private var ignoreNextVolumeBroadcastUntilMs: Long = 0L
    private var highlightCount: Int = 0
    private var isActiveRecordingMode: Boolean = false
    private var recordingStartWallClockMs: Long = 0L
    private var cachedSettings: AppSettings = AppSettings()
    private var lastPostedText: NotificationText? = null
    private var lastPostedTitle: String? = null
    private var lastPostedHighlightCount: Int = -1
    private var lastTranscriptNotifyMs: Long = 0L

    private val volumeBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!volumeKeyHookActive) return
            if (intent?.action != VOLUME_CHANGED_ACTION) return
            val now = System.currentTimeMillis()
            if (now < ignoreNextVolumeBroadcastUntilMs) return

            val streamType = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
            val newVol = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1)
            val oldVol = intent.getIntExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", -1)
            if (streamType == AudioManager.STREAM_MUSIC && newVol != oldVol && newVol >= 0) {
                val app = application as? C1ProApplication
                if (app?.sessionCoordinator?.state?.value?.isRecording == true) {
                    app.sessionCoordinator.markHighlight(label = "重点", triggerSource = "VOLUME_KEY")
                    if (savedMusicVolume >= 0) {
                        ignoreNextVolumeBroadcastUntilMs = System.currentTimeMillis() + 600L
                        try {
                            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, savedMusicVolume, 0)
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? C1ProApplication
        when (intent?.action) {
            ACTION_KEEP_ALIVE_BLE -> {
                if (isActiveRecordingMode) return START_STICKY
                applySettingsExtras(intent)
                ensureChannel()
                val text = formatCurrentKeepAlive(app)
                val notification = buildKeepAliveNotification(text)
                recordPosted(text, marked = 0)
                startForegroundCompat(notification, useBle = true, useMic = false)
                if (app != null) {
                    startLiveNotificationObserver(app)
                    startBatteryPolling(app)
                }
                return START_STICKY
            }

            ACTION_START -> {
                isActiveRecordingMode = true
                highlightCount = 0
                val elapsed = app?.sessionCoordinator?.state?.value?.elapsedMs ?: 0L
                recordingStartWallClockMs = (System.currentTimeMillis() - elapsed).coerceAtLeast(0L)
                applySettingsExtras(intent)
                val useBle = intent.getBooleanExtra(EXTRA_USE_BLE, true)
                ensureChannel()
                val text = formatCurrentRecording(app)
                val notification = buildRecordingNotification(text)
                recordPosted(text, marked = highlightCount)
                startForegroundCompat(notification, useBle = useBle, useMic = !useBle)
                acquireWakeLock()
                syncVolumeKeyHooks(enabled = cachedSettings.highlightSettings.volumeKeyEnabled)
                if (app != null) {
                    startLiveNotificationObserver(app)
                    startBatteryPolling(app)
                }
            }

            ACTION_MARK_HIGHLIGHT -> {
                app?.sessionCoordinator?.markHighlight(label = "重点", triggerSource = "NOTIFICATION")
            }

            ACTION_UPDATE_COUNT -> {
                if (isActiveRecordingMode) {
                    highlightCount = intent.getIntExtra(EXTRA_HIGHLIGHT_COUNT, highlightCount)
                    val text = formatCurrentRecording(app)
                    postNotification(buildRecordingNotification(text), text, highlightCount)
                }
            }

            ACTION_USER_STOP -> {
                app?.sessionCoordinator?.stopRecording()
            }

            ACTION_STOP -> {
                isActiveRecordingMode = false
                releaseResources()
                cancelPenTriggerNotification(this)
                applySettingsExtras(intent)
                val keepAlive = intent.getBooleanExtra(EXTRA_FALLBACK_KEEP_ALIVE, false)
                val penConnected = app?.bleManager?.telemetry?.value?.connectionState == BleConnectionState.READY
                if (keepAlive && penConnected) {
                    ensureChannel()
                    val text = formatCurrentKeepAlive(app)
                    val notif = buildKeepAliveNotification(text)
                    recordPosted(text, marked = 0)
                    startForegroundCompat(notif, useBle = true, useMic = false)
                    if (app != null) {
                        startLiveNotificationObserver(app)
                        startBatteryPolling(app)
                    }
                    return START_STICKY
                }
                stopLiveObservers()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }

            ACTION_STOP_KEEP_ALIVE -> {
                if (!isActiveRecordingMode) {
                    stopLiveObservers()
                    releaseResources()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun applySettingsExtras(intent: Intent) {
        val cur = cachedSettings
        var hl = cur.highlightSettings
        var wf = cur.workflowSettings
        if (intent.hasExtra(EXTRA_VOLUME_KEY_ENABLED)) {
            hl = hl.copy(volumeKeyEnabled = intent.getBooleanExtra(EXTRA_VOLUME_KEY_ENABLED, hl.volumeKeyEnabled))
        }
        if (intent.hasExtra(EXTRA_DOUBLE_TAP_ENABLED)) {
            hl = hl.copy(doubleTapPenEnabled = intent.getBooleanExtra(EXTRA_DOUBLE_TAP_ENABLED, hl.doubleTapPenEnabled))
        }
        if (intent.hasExtra(EXTRA_REALTIME_ASR_ENABLED)) {
            wf = wf.copy(realtimeAsrEnabled = intent.getBooleanExtra(EXTRA_REALTIME_ASR_ENABLED, wf.realtimeAsrEnabled))
        }
        if (intent.hasExtra(EXTRA_AUTO_TRANSCRIBE)) {
            wf = wf.copy(autoTranscribeAfterRecord = intent.getBooleanExtra(EXTRA_AUTO_TRANSCRIBE, wf.autoTranscribeAfterRecord))
        }
        if (intent.hasExtra(EXTRA_AUTO_SUMMARIZE)) {
            wf = wf.copy(autoSummarizeAfterRecord = intent.getBooleanExtra(EXTRA_AUTO_SUMMARIZE, wf.autoSummarizeAfterRecord))
        }
        cachedSettings = cur.copy(highlightSettings = hl, workflowSettings = wf)
    }

    private fun startLiveNotificationObserver(app: C1ProApplication) {
        if (observerJob?.isActive == true) return
        observerJob = serviceScope.launch {
            combine(
                app.bleManager.telemetry,
                app.sessionCoordinator.state,
                app.settingsRepository.settingsFlow
            ) { tel, live, settings ->
                ObservedState(
                    penConnected = tel.connectionState == BleConnectionState.READY,
                    deviceName = tel.deviceName,
                    batteryPercent = tel.batteryPercent,
                    isCharging = tel.isCharging,
                    source = live.source,
                    activeInputLabel = live.activeInputLabel,
                    partialText = live.partialText,
                    latestFinalText = live.finalizedSegments.lastOrNull()?.text.orEmpty(),
                    asrStatus = live.asrStatus,
                    markedCount = live.highlights.size,
                    settings = settings
                )
            }
                .distinctUntilChanged()
                .conflate()
                .collect { snap ->
                    cachedSettings = snap.settings
                    if (isActiveRecordingMode) {
                        highlightCount = snap.markedCount
                        syncVolumeKeyHooks(enabled = snap.settings.highlightSettings.volumeKeyEnabled)
                        val text = formatCurrentRecording(app)
                        if (text == lastPostedText) return@collect

                        val isUrgentChange = text.title != lastPostedTitle ||
                            snap.markedCount != lastPostedHighlightCount
                        if (!isUrgentChange) {
                            val elapsed = System.currentTimeMillis() - lastTranscriptNotifyMs
                            if (elapsed in 0 until TRANSCRIPT_NOTIFY_THROTTLE_MS) {
                                delay(TRANSCRIPT_NOTIFY_THROTTLE_MS - elapsed)
                                if (!isActiveRecordingMode) return@collect
                            }
                        }
                        val latestText = formatCurrentRecording(app)
                        val latestMarked = app.sessionCoordinator.state.value.highlights.size
                        if (latestText != lastPostedText) {
                            postNotification(buildRecordingNotification(latestText), latestText, latestMarked)
                        }
                    } else if (snap.penConnected) {
                        val text = formatCurrentKeepAlive(app)
                        if (text != lastPostedText) {
                            postNotification(buildKeepAliveNotification(text), text, marked = 0)
                        }
                    }
                }
        }
    }

    private fun startBatteryPolling(app: C1ProApplication) {
        if (batteryPollJob?.isActive == true) return
        batteryPollJob = serviceScope.launch {
            while (isActive) {
                delay(BATTERY_POLL_INTERVAL_MS)
                if (app.bleManager.telemetry.value.connectionState == BleConnectionState.READY) {
                    app.bleManager.refreshBattery()
                }
            }
        }
    }

    private fun stopLiveObservers() {
        observerJob?.cancel()
        observerJob = null
        batteryPollJob?.cancel()
        batteryPollJob = null
        lastPostedText = null
        lastPostedTitle = null
        lastPostedHighlightCount = -1
    }

    private fun syncVolumeKeyHooks(enabled: Boolean) {
        if (!isActiveRecordingMode) {
            if (volumeKeyHookActive) releaseVolumeKeyHooks()
            return
        }
        if (enabled && !volumeKeyHookActive) {
            setupVolumeKeyHooks()
        } else if (!enabled && volumeKeyHookActive) {
            releaseVolumeKeyHooks()
        }
    }

    private fun formatCurrentRecording(app: C1ProApplication?): NotificationText {
        val tel = app?.bleManager?.telemetry?.value
        val live = app?.sessionCoordinator?.state?.value
        val marked = maxOf(highlightCount, live?.highlights?.size ?: 0)
        return RecordingNotificationFormatter.formatRecording(
            source = live?.source ?: LiveAudioSource.C1_PRO_BLE,
            deviceName = tel?.deviceName.orEmpty(),
            activeInputLabel = live?.activeInputLabel.orEmpty(),
            penConnected = tel?.connectionState == BleConnectionState.READY,
            batteryPercent = tel?.batteryPercent ?: -1,
            isCharging = tel?.isCharging ?: false,
            workflowSettings = cachedSettings.workflowSettings,
            highlightSettings = cachedSettings.highlightSettings,
            partialText = live?.partialText.orEmpty(),
            latestFinalText = live?.finalizedSegments?.lastOrNull()?.text.orEmpty(),
            asrStatus = live?.asrStatus.orEmpty(),
            markedCount = marked
        )
    }

    private fun formatCurrentKeepAlive(app: C1ProApplication?): NotificationText {
        val tel = app?.bleManager?.telemetry?.value
        return RecordingNotificationFormatter.formatKeepAlive(
            deviceName = tel?.deviceName.orEmpty(),
            batteryPercent = tel?.batteryPercent ?: -1,
            isCharging = tel?.isCharging ?: false,
            workflowSettings = cachedSettings.workflowSettings
        )
    }

    private fun recordPosted(text: NotificationText, marked: Int) {
        lastPostedText = text
        lastPostedTitle = text.title
        lastPostedHighlightCount = marked
        lastTranscriptNotifyMs = System.currentTimeMillis()
    }

    private fun postNotification(notification: Notification, text: NotificationText, marked: Int) {
        recordPosted(text, marked)
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, notification)
        } catch (_: Exception) {
        }
    }

    private fun startForegroundCompat(notification: Notification, useBle: Boolean, useMic: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val hasBle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
            var fgsType = 0
            if (useBle && hasBle) fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (useMic && hasMic) fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (fgsType == 0) {
                fgsType = if (hasBle) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                else if (hasMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                else 0
            }
            try {
                if (fgsType != 0) {
                    startForeground(NOTIFICATION_ID, notification, fgsType)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            } catch (_: Exception) {
                try {
                    startForeground(NOTIFICATION_ID, notification)
                } catch (_: Exception) {
                }
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun setupVolumeKeyHooks() {
        releaseVolumeKeyHooks()
        val app = application as? C1ProApplication ?: return
        volumeKeyHookActive = true

        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            savedMusicVolume = cur.coerceIn(1, (max - 1).coerceAtLeast(1))
        } catch (_: Exception) {
            savedMusicVolume = -1
        }

        try {
            val sampleRate = 8000
            val silentPcm = ByteArray(sampleRate)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(silentPcm.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(silentPcm, 0, silentPcm.size)
            track.setLoopPoints(0, silentPcm.size / 2, -1)
            track.setVolume(0f)
            track.play()
            silentAudioTrack = track
        } catch (_: Exception) {
        }

        try {
            val session = MediaSessionCompat(this, "C1ProHighlightVolumeKey")
            session.setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setState(PlaybackStateCompat.STATE_PLAYING, 0L, 1.0f)
                    .setActions(PlaybackStateCompat.ACTION_PLAY_PAUSE)
                    .build()
            )
            val volumeProvider = object : VolumeProviderCompat(VOLUME_CONTROL_RELATIVE, 100, 50) {
                override fun onAdjustVolume(direction: Int) {
                    if (volumeKeyHookActive && direction != 0) {
                        app.sessionCoordinator.markHighlight(label = "重点", triggerSource = "VOLUME_KEY")
                    }
                }
            }
            session.setPlaybackToRemote(volumeProvider)
            session.isActive = true
            mediaSession = session
        } catch (_: Exception) {
        }

        try {
            val filter = IntentFilter(VOLUME_CHANGED_ACTION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(volumeBroadcastReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(volumeBroadcastReceiver, filter)
            }
            volumeReceiverRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "C1ProOpen::RecordingWakeLock").apply {
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun releaseVolumeKeyHooks() {
        volumeKeyHookActive = false
        if (volumeReceiverRegistered) {
            try {
                unregisterReceiver(volumeBroadcastReceiver)
            } catch (_: Exception) {
            }
            volumeReceiverRegistered = false
        }
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Exception) {
        }
        mediaSession = null
        try {
            silentAudioTrack?.stop()
            silentAudioTrack?.release()
        } catch (_: Exception) {
        }
        silentAudioTrack = null
    }

    private fun releaseResources() {
        releaseVolumeKeyHooks()
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    override fun onDestroy() {
        stopLiveObservers()
        serviceScope.cancel()
        releaseResources()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "实时录音与蓝牙待机",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保持录音硬件蓝牙音频流、实时转写及按键监听后台运行。"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildKeepAliveNotification(text: NotificationText): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(text.title)
            .setContentText(text.content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun buildRecordingNotification(text: NotificationText): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_OPEN_RECORD_TAB, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val markIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, RecordingForegroundService::class.java).apply { action = ACTION_MARK_HIGHLIGHT },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, RecordingForegroundService::class.java).apply { action = ACTION_USER_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(text.title)
            .setContentText(text.content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setWhen(if (recordingStartWallClockMs > 0L) recordingStartWallClockMs else System.currentTimeMillis())
            .setContentIntent(openIntent)
            .addAction(0, "标记重点", markIntent)
            .addAction(0, "停止录音", stopIntent)

        if (!text.bigText.isNullOrBlank()) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(text.bigText))
        }
        return builder.build()
    }
}
