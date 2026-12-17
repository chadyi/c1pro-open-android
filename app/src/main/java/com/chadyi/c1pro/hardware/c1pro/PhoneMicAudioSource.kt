package com.chadyi.c1pro.hardware.c1pro

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * 16 kHz mono PCM16 audio capture supporting:
 * - Android built-in microphone
 * - External USB-C UAC microphones / audio interfaces / wireless lavalier receivers
 * - Bluetooth HFP/SCO & BLE Audio headset microphones (with proper SCO/communication routing)
 * - Wired 3.5mm headset microphones
 */
class PhoneMicAudioSource(private val context: Context? = null) {

    companion object {
        const val SAMPLE_RATE = 16000
    }

    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var captureJob: Job? = null
    private var activeBluetoothSco: Boolean = false
    private var usedCommunicationDeviceApi: Boolean = false

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        preferredDevice: AudioDeviceInfo? = null,
        onPcmChunk: (pcm16Le: ByteArray, rmsNormalized: Float) -> Unit
    ): Boolean {
        stop()

        val isBluetoothInput = preferredDevice != null && (
            preferredDevice.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && preferredDevice.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            )
        if (isBluetoothInput) {
            activateBluetoothMicRouting(preferredDevice)
        }

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(6400)

        val audioSource = if (isBluetoothInput) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
            MediaRecorder.AudioSource.MIC
        }

        val record = try {
            AudioRecord(
                audioSource,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (_: Exception) {
            releaseBluetoothMicRouting()
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            releaseBluetoothMicRouting()
            return false
        }

        if (preferredDevice != null) {
            try {
                record.setPreferredDevice(preferredDevice)
            } catch (_: Exception) {
            }
        }

        audioRecord = record
        try {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
        } catch (_: Exception) {
        }

        try {
            record.startRecording()
        } catch (_: Exception) {
            stop()
            return false
        }

        captureJob = scope.launch(Dispatchers.IO) {
            val shortBuf = ShortArray(1600) // 100 ms per chunk at 16 kHz
            while (isActive) {
                val read = record.read(shortBuf, 0, shortBuf.size)
                if (read > 0) {
                    val bytes = ByteArray(read * 2)
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = shortBuf[i].toInt()
                        bytes[i * 2] = (s and 0xFF).toByte()
                        bytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                        sumSq += s.toDouble() * s.toDouble()
                    }
                    val rms = sqrt(sumSq / read) / 32768.0
                    val normalized = (rms * 4.5).toFloat().coerceIn(0f, 1f)
                    onPcmChunk(bytes, normalized)
                }
            }
        }
        return true
    }

    private fun activateBluetoothMicRouting(device: AudioDeviceInfo?) {
        val am = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val commDevice = am.availableCommunicationDevices.firstOrNull {
                    (device != null && it.id == device.id) ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                if (commDevice != null) {
                    am.mode = AudioManager.MODE_IN_COMMUNICATION
                    usedCommunicationDeviceApi = am.setCommunicationDevice(commDevice)
                    activeBluetoothSco = usedCommunicationDeviceApi
                    return
                }
            }
            @Suppress("DEPRECATION")
            if (am.isBluetoothScoAvailableOffCall) {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                @Suppress("DEPRECATION")
                am.startBluetoothSco()
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = true
                activeBluetoothSco = true
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseBluetoothMicRouting() {
        if (!activeBluetoothSco) return
        val am = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && usedCommunicationDeviceApi) {
                    am.clearCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    am.isBluetoothScoOn = false
                    @Suppress("DEPRECATION")
                    am.stopBluetoothSco()
                }
                am.mode = AudioManager.MODE_NORMAL
            } catch (_: Exception) {
            }
        }
        activeBluetoothSco = false
        usedCommunicationDeviceApi = false
    }

    fun stop() {
        captureJob?.cancel()
        captureJob = null
        try {
            noiseSuppressor?.release()
        } catch (_: Exception) {
        }
        noiseSuppressor = null
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
        releaseBluetoothMicRouting()
    }
}
