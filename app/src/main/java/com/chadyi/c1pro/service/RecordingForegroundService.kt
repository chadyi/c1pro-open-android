package com.chadyi.c1pro.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.VolumeProviderCompat
import com.chadyi.c1pro.C1ProApplication
import com.chadyi.c1pro.MainActivity
import com.chadyi.c1pro.R

/**
 * Keeps BLE Opus streaming & live ASR alive when the screen is locked or app is backgrounded.
 * Features:
 * 1. Persistent notification with direct "标记重点" and "停止录音" action buttons.
 * 2. MediaSessionCompat + VolumeProviderCompat so pressing physical Volume Up / Down while
 *    the screen is off triggers an instant timestamped highlight bookmark with haptic feedback!
 */
class RecordingForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "c1pro_live_recording"
        const val NOTIFICATION_ID = 1096
        const val ACTION_START = "com.chadyi.c1pro.action.START_RECORDING_SVC"
        const val ACTION_STOP = "com.chadyi.c1pro.action.STOP_RECORDING_SVC"
        const val ACTION_MARK_HIGHLIGHT = "com.chadyi.c1pro.action.MARK_HIGHLIGHT"
        const val ACTION_USER_STOP = "com.chadyi.c1pro.action.USER_STOP_RECORDING"
        const val ACTION_UPDATE_COUNT = "com.chadyi.c1pro.action.UPDATE_HIGHLIGHT_COUNT"
        const val EXTRA_VOLUME_KEY_ENABLED = "extra_volume_key_enabled"
        const val EXTRA_HIGHLIGHT_COUNT = "extra_highlight_count"
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaSession: MediaSessionCompat? = null
    private var highlightCount: Int = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? C1ProApplication
        when (intent?.action) {
            ACTION_START -> {
                highlightCount = 0
                val volumeKeyEnabled = intent.getBooleanExtra(EXTRA_VOLUME_KEY_ENABLED, true)
                ensureChannel()
                val notification = buildNotification(highlightCount)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                acquireWakeLock()
                if (volumeKeyEnabled) {
                    setupVolumeKeyMediaSession()
                }
            }

            ACTION_MARK_HIGHLIGHT -> {
                app?.sessionCoordinator?.markHighlight(
                    label = "重点",
                    triggerSource = "NOTIFICATION"
                )
            }

            ACTION_UPDATE_COUNT -> {
                highlightCount = intent.getIntExtra(EXTRA_HIGHLIGHT_COUNT, highlightCount)
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification(highlightCount))
            }

            ACTION_USER_STOP -> {
                app?.sessionCoordinator?.stopRecording()
            }

            ACTION_STOP -> {
                releaseResources()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun setupVolumeKeyMediaSession() {
        releaseMediaSession()
        val app = application as? C1ProApplication ?: return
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
                    app.sessionCoordinator.markHighlight(
                        label = "重点",
                        triggerSource = "VOLUME_KEY"
                    )
                }
            }
        }
        session.setPlaybackToRemote(volumeProvider)
        session.isActive = true
        mediaSession = session
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "C1ProOpen::RecordingWakeLock").apply {
            acquire(6 * 60 * 60 * 1000L) // up to 6 hours
        }
    }

    private fun releaseMediaSession() {
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Exception) {
        }
        mediaSession = null
    }

    private fun releaseResources() {
        releaseMediaSession()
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
                "实时录音与流式转写",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保持 C1 Pro 蓝牙音频流与实时转写后台运行，并提供通知栏一键标记重点。"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(markedCount: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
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
            "已标记 $markedCount 处重点 · 按音量键或点下方按钮继续打点"
        } else {
            "正在实时采集与转写 · 按手机音量键可息屏盲标重点"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("C1Pro Open 正在录音")
            .setContentText(content)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "标记重点", markIntent)
            .addAction(0, "停止录音", stopIntent)
            .build()
    }
}
