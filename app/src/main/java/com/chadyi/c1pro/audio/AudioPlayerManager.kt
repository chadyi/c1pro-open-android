package com.chadyi.c1pro.audio

import android.media.MediaPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class PlaybackState(
    val activePath: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f
)

class AudioPlayerManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaPlayer: MediaPlayer? = null
    private var tickerJob: Job? = null

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    fun togglePlay(filePath: String) {
        val current = _state.value
        if (current.activePath == filePath && mediaPlayer != null) {
            if (current.isPlaying) {
                pause()
            } else {
                resume()
            }
            return
        }
        playFile(filePath, seekMs = 0L)
    }

    fun playFile(filePath: String, seekMs: Long = 0L) {
        val file = File(filePath)
        if (!file.exists()) return

        if (_state.value.activePath == filePath && mediaPlayer != null) {
            seekTo(seekMs)
            if (!_state.value.isPlaying) resume()
            return
        }

        release()
        try {
            val mp = MediaPlayer().apply {
                setDataSource(filePath)
                prepare()
                if (seekMs > 0L) {
                    seekTo(seekMs.toInt().coerceIn(0, duration))
                }
                setOnCompletionListener {
                    _state.value = _state.value.copy(isPlaying = false, positionMs = duration.toLong())
                    tickerJob?.cancel()
                }
                start()
            }
            mediaPlayer = mp
            _state.value = PlaybackState(
                activePath = filePath,
                isPlaying = true,
                positionMs = mp.currentPosition.toLong(),
                durationMs = mp.duration.toLong(),
                speed = _state.value.speed
            )
            startTicker()
        } catch (_: Exception) {
            release()
        }
    }

    fun pause() {
        mediaPlayer?.takeIf { it.isPlaying }?.pause()
        tickerJob?.cancel()
        _state.value = _state.value.copy(isPlaying = false)
    }

    fun resume() {
        val mp = mediaPlayer ?: return
        mp.start()
        _state.value = _state.value.copy(isPlaying = true)
        startTicker()
    }

    fun seekTo(positionMs: Long) {
        val mp = mediaPlayer ?: return
        val clamped = positionMs.toInt().coerceIn(0, mp.duration.coerceAtLeast(1))
        mp.seekTo(clamped)
        _state.value = _state.value.copy(positionMs = clamped.toLong())
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.5f)
        try {
            mediaPlayer?.let { mp ->
                mp.playbackParams = mp.playbackParams.setSpeed(clamped)
            }
            _state.value = _state.value.copy(speed = clamped)
        } catch (_: Exception) {
            // Device may not support custom playbackParams while paused
        }
    }

    fun release() {
        tickerJob?.cancel()
        tickerJob = null
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        _state.value = PlaybackState()
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer ?: break
                if (mp.isPlaying) {
                    _state.value = _state.value.copy(
                        positionMs = mp.currentPosition.toLong(),
                        durationMs = mp.duration.toLong()
                    )
                }
                delay(200)
            }
        }
    }
}
