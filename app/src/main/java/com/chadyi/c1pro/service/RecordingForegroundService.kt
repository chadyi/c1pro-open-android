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
import com.chadyi.c1pro.hardware.c1pro.BleConnectionState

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
        const val EXTRA_HIGHLIGHT_COUNT = "extra_highlight_count"
        const val EXTRA_USE_BLE = "extra_use_ble"
        const val EXTRA_FALLBACK_KEEP_ALIVE = "extra_fallback_keep_alive"
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"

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

    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaSession: MediaSessionCompat? = null
    private var silentAudioTrack: AudioTrack? = null
    private var volumeReceiverRegistered = false
    private var savedMusicVolume: Int = -1
    private var ignoreNextVolumeBroadcastUntilMs: Long = 0L
    private var highlightCount: Int = 0
    private var isActiveRecordingMode: Boolean = false

    private val volumeBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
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
                ensureChannel()
                val notification = buildKeepAliveNotification(
                    deviceName = app?.bleManager?.telemetry?.value?.deviceName?.ifBlank { "录音硬件" } ?: "录音硬件"
                )
                startForegroundCompat(notification, useBle = true, useMic = false)
                return START_STICKY
            }

            ACTION_START -> {
                isActiveRecordingMode = true
                highlightCount = 0
                val volumeKeyEnabled = intent.getBooleanExtra(EXTRA_VOLUME_KEY_ENABLED, true)
                val useBle = intent.getBooleanExtra(EXTRA_USE_BLE, true)
                ensureChannel()
                val notification = buildRecordingNotification(highlightCount)
                startForegroundCompat(notification, useBle = useBle, useMic = !useBle)
                acquireWakeLock()
                if (volumeKeyEnabled) {
                    setupVolumeKeyHooks()
                }
            }

            ACTION_MARK_HIGHLIGHT -> {
                app?.sessionCoordinator?.markHighlight(label = "重点", triggerSource = "NOTIFICATION")
            }

            ACTION_UPDATE_COUNT -> {
                if (isActiveRecordingMode) {
                    highlightCount = intent.getIntExtra(EXTRA_HIGHLIGHT_COUNT, highlightCount)
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildRecordingNotification(highlightCount))
                }
            }

            ACTION_USER_STOP -> {
                app?.sessionCoordinator?.stopRecording()
            }

            ACTION_STOP -> {
                isActiveRecordingMode = false
                releaseResources()
                cancelPenTriggerNotification(this)
                val keepAlive = intent.getBooleanExtra(EXTRA_FALLBACK_KEEP_ALIVE, false)
                val penConnected = app?.bleManager?.telemetry?.value?.connectionState == BleConnectionState.READY
                if (keepAlive && penConnected) {
                    ensureChannel()
                    val notif = buildKeepAliveNotification(
                        deviceName = app?.bleManager?.telemetry?.value?.deviceName?.ifBlank { "录音硬件" } ?: "录音硬件"
                    )
                    startForegroundCompat(notif, useBle = true, useMic = false)
                    return START_STICKY
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }

            ACTION_STOP_KEEP_ALIVE -> {
                if (!isActiveRecordingMode) {
                    releaseResources()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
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
                    if (direction != 0) {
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

    private fun buildKeepAliveNotification(deviceName: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("$deviceName 蓝牙监听待机中")
            .setContentText("按机身录音键将自动同步实时转写并拉起录音界面")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun buildRecordingNotification(markedCount: Int): Notification {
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

        val content = if (markedCount > 0) {
            "已标记 $markedCount 处重点 · 按手机音量键或点下方按钮继续打点"
        } else {
            "正在实时采集与转写 · 按手机音量键可息屏盲标重点"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("正在实时录音与转写")
            .setContentText(content)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "标记重点", markIntent)
            .addAction(0, "停止录音", stopIntent)
            .build()
    }
}
