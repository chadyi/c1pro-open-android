package com.chadyi.c1pro.service

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.chadyi.c1pro.asr.AsrEngineFactory
import com.chadyi.c1pro.asr.AsrEvent
import com.chadyi.c1pro.asr.StreamingAsrClient
import com.chadyi.c1pro.audio.AudioPreprocessConfig
import com.chadyi.c1pro.audio.AudioPreprocessor
import com.chadyi.c1pro.audio.DoubleTapDetector
import com.chadyi.c1pro.audio.OpusFrameDecoder
import com.chadyi.c1pro.audio.WavFileWriter
import com.chadyi.c1pro.data.db.AppDatabase
import com.chadyi.c1pro.data.db.HighlightEntity
import com.chadyi.c1pro.data.db.RecordingEntity
import com.chadyi.c1pro.data.db.TranscriptSegmentEntity
import com.chadyi.c1pro.data.settings.AppSettings
import com.chadyi.c1pro.data.settings.AsrEngineType
import com.chadyi.c1pro.data.settings.SettingsRepository
import com.chadyi.c1pro.hardware.c1pro.BleConnectionState
import com.chadyi.c1pro.hardware.c1pro.C1ProBleManager
import com.chadyi.c1pro.hardware.c1pro.PhoneMicAudioSource
import com.chadyi.c1pro.localmodel.LocalOfflineAsrEngine
import com.chadyi.c1pro.localmodel.LocalVoiceprintEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

enum class LiveAudioSource {
    C1_PRO_BLE,
    PHONE_MIC
}

data class LiveRecordingUiState(
    val isRecording: Boolean = false,
    val isStarting: Boolean = false,
    val isStopping: Boolean = false,
    val activeRecordingId: Long? = null,
    val source: LiveAudioSource = LiveAudioSource.C1_PRO_BLE,
    val elapsedMs: Long = 0L,
    val liveAmplitude: Float = 0f,
    val amplitudeHistory: List<Float> = List(36) { 0.05f },
    val partialText: String = "",
    val finalizedSegments: List<TranscriptSegmentEntity> = emptyList(),
    val highlights: List<HighlightEntity> = emptyList(),
    val asrStatus: String = "待机",
    val errorMessage: String? = null
)

/**
 * Coordinates end-to-end live recording:
 * Audio Source (C1 Pro BLE Opus stream OR Phone Mic) -> Opus decode -> Local WAV/AVO write
 * -> Real-time Streaming ASR -> Room persistence + Volume-key/UI/Notification highlight bookmarking.
 */
class RecordingSessionCoordinator(
    private val context: Context,
    private val db: AppDatabase,
    private val settingsRepository: SettingsRepository,
    private val bleManager: C1ProBleManager,
    private val localOfflineAsrEngine: LocalOfflineAsrEngine,
    private val localVoiceprintEngine: LocalVoiceprintEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()
    private val phoneMic = PhoneMicAudioSource()

    private val _state = MutableStateFlow(LiveRecordingUiState())
    val state: StateFlow<LiveRecordingUiState> = _state.asStateFlow()

    private var wavWriter: WavFileWriter? = null
    private var avoStream: FileOutputStream? = null
    private var opusDecoder: OpusFrameDecoder? = null
    private var audioPreprocessor: AudioPreprocessor? = null
    private var doubleTapDetector: DoubleTapDetector? = null
    private var asrClient: StreamingAsrClient? = null
    private var asrClosedSignal: CompletableDeferred<Unit>? = null
    private var bleAudioJob: Job? = null
    private var bleWatchdogJob: Job? = null
    private var asrEventJob: Job? = null
    private var timerJob: Job? = null
    private val bleChunkCounter = AtomicInteger(0)
    private var startWallClockMs: Long = 0L
    private var lastHighlightTimeMs: Long = 0L

    fun selectSource(source: LiveAudioSource) {
        val cur = _state.value
        if (cur.isRecording || cur.isStarting || cur.isStopping) return
        _state.update { it.copy(source = source, errorMessage = null) }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun startRecording() {
        val snapshot = _state.value
        if (snapshot.isRecording || snapshot.isStarting || snapshot.isStopping) return
        _state.update {
            it.copy(
                isStarting = true,
                errorMessage = null,
                asrStatus = if (it.source == LiveAudioSource.C1_PRO_BLE) "正在启动 C1 Pro 录音..." else "正在启动手机麦克风..."
            )
        }

        scope.launch {
            sessionMutex.withLock {
                try {
                    if (_state.value.isRecording) return@withLock
                    val settings = settingsRepository.getSettings()
                    val source = _state.value.source

                    if (source == LiveAudioSource.C1_PRO_BLE) {
                        val tel = bleManager.telemetry.value
                        if (tel.connectionState != BleConnectionState.READY) {
                            _state.update {
                                it.copy(
                                    isStarting = false,
                                    asrStatus = "待机",
                                    errorMessage = "请先在「设备」页连接搜狗 C1 Pro，或切换至「手机麦」"
                                )
                            }
                            return@withLock
                        }
                        if (tel.uDiskMounted) {
                            _state.update {
                                it.copy(
                                    isStarting = false,
                                    asrStatus = "待机",
                                    errorMessage = "录音笔当前处于 USB U盘模式，请先拔掉数据线后再开启蓝牙录音"
                                )
                            }
                            return@withLock
                        }
                    }

                    val recordingsDir = File(context.filesDir, "recordings").apply { mkdirs() }
                    val stamp = System.currentTimeMillis()
                    val titlePrefix = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(stamp))
                    val wavFile = File(recordingsDir, "rec_$stamp.wav")
                    val avoFile = if (source == LiveAudioSource.C1_PRO_BLE) File(recordingsDir, "rec_$stamp.avo") else null

                    var penSid: Int? = null
                    if (source == LiveAudioSource.C1_PRO_BLE) {
                        penSid = bleManager.startLiveRecording(scene = settings.hardwareSettings.defaultRecScene)
                        if (penSid == null) {
                            _state.update {
                                it.copy(
                                    isStarting = false,
                                    asrStatus = "待机",
                                    errorMessage = "录音笔未响应开录指令，请检查电量/蓝牙连接，或在「设备」页重新连接后重试"
                                )
                            }
                            return@withLock
                        }
                    }

                    val recordingId = db.recordingDao().insert(
                        RecordingEntity(
                            penSessionId = penSid,
                            title = "录音 $titlePrefix",
                            sourceType = if (source == LiveAudioSource.C1_PRO_BLE) "C1PRO_BLE" else "PHONE_MIC",
                            wavFilePath = wavFile.absolutePath,
                            avoFilePath = avoFile?.absolutePath,
                            createdAtMs = stamp,
                            durationMs = 0L,
                            status = "RECORDING"
                        )
                    )

                    wavWriter = WavFileWriter(wavFile, sampleRate = 16000, channels = 1)
                    avoStream = avoFile?.let { FileOutputStream(it) }
                    opusDecoder = OpusFrameDecoder()
                    bleChunkCounter.set(0)
                    val pre = settings.audioPreprocessSettings
                    audioPreprocessor = AudioPreprocessor(
                        AudioPreprocessConfig(
                            highPassEnabled = pre.highPassEnabled,
                            agcEnabled = pre.agcEnabled,
                            fixedGainDb = if (source == LiveAudioSource.C1_PRO_BLE) pre.fixedGainDb else pre.fixedGainDb.coerceAtMost(3f),
                            maxAgcGainDb = if (source == LiveAudioSource.C1_PRO_BLE) pre.maxAgcGainDb else pre.maxAgcGainDb.coerceAtMost(16f)
                        )
                    )
                    doubleTapDetector = if (settings.highlightSettings.doubleTapPenEnabled) {
                        DoubleTapDetector(settings.highlightSettings.doubleTapSensitivity)
                    } else {
                        null
                    }
                    startWallClockMs = System.currentTimeMillis()

                    _state.value = LiveRecordingUiState(
                        isRecording = true,
                        isStarting = false,
                        isStopping = false,
                        activeRecordingId = recordingId,
                        source = source,
                        elapsedMs = 0L,
                        asrStatus = "正在连接实时转写..."
                    )

                    startForegroundService(
                        enableVolumeKey = settings.highlightSettings.volumeKeyEnabled,
                        useBle = (source == LiveAudioSource.C1_PRO_BLE)
                    )
                    startStreamingAsr(recordingId, settings)
                    startAudioPipeline(source, settings.hardwareSettings.channelMode, penSid)
                    startTimer(recordingId)
                } catch (e: Exception) {
                    _state.update {
                        it.copy(
                            isStarting = false,
                            isRecording = false,
                            asrStatus = "待机",
                            errorMessage = "启动录音异常：${e.message ?: "未知错误"}"
                        )
                    }
                } finally {
                    if (_state.value.isStarting) {
                        _state.update { it.copy(isStarting = false) }
                    }
                }
            }
        }
    }

    private suspend fun startStreamingAsr(recordingId: Long, settings: AppSettings) {
        val asrConfig = settings.activeStreamingAsr()
        val isLocalOffline = asrConfig.engineType == AsrEngineType.LOCAL_SHERPA_OFFLINE
        if (!isLocalOffline &&
            asrConfig.apiKey.isBlank() &&
            !asrConfig.endpointUrl.contains("127.0.0.1") &&
            !asrConfig.endpointUrl.contains("localhost")
        ) {
            _state.update {
                it.copy(asrStatus = "仅本地录音（未配置转写 API Key，可切至本地离线模型或录完后补转写）")
            }
            return
        }

        val profiles = db.speakerProfileDao().getAllProfiles()
        val client = AsrEngineFactory.createStreamingClient(
            config = asrConfig,
            settings = settings,
            localOfflineAsrEngine = localOfflineAsrEngine,
            localVoiceprintEngine = localVoiceprintEngine,
            enrolledProfiles = profiles
        )
        asrClient = client
        val closedDeferred = CompletableDeferred<Unit>()
        asrClosedSignal = closedDeferred

        asrEventJob?.cancel()
        asrEventJob = scope.launch {
            client.events.collect { event ->
                when (event) {
                    is AsrEvent.Connected -> {
                        _state.update { it.copy(asrStatus = "实时流式转写中 · ${event.providerName}") }
                    }

                    is AsrEvent.PartialResult -> {
                        _state.update { it.copy(partialText = event.text) }
                    }

                    is AsrEvent.FinalResult -> {
                        val nowElapsed = (System.currentTimeMillis() - startWallClockMs).coerceAtLeast(0L)
                        val startMs = if (event.startMs > 0L) event.startMs else nowElapsed
                        val endMs = if (event.endMs >= startMs) event.endMs else nowElapsed
                        val seg = TranscriptSegmentEntity(
                            recordingId = recordingId,
                            startMs = startMs,
                            endMs = endMs,
                            text = event.text,
                            isFinal = true,
                            speakerLabel = event.speakerLabel
                        )
                        val insertedId = db.transcriptDao().insert(seg)
                        val saved = seg.copy(id = insertedId)
                        _state.update {
                            it.copy(
                                partialText = "",
                                finalizedSegments = it.finalizedSegments + saved
                            )
                        }
                    }

                    is AsrEvent.Error -> {
                        _state.update { it.copy(asrStatus = "转写提示：${event.message}") }
                    }

                    is AsrEvent.Closed -> {
                        closedDeferred.complete(Unit)
                    }
                }
            }
        }
        client.start()
    }

    private fun startAudioPipeline(
        source: LiveAudioSource,
        channelMode: com.chadyi.c1pro.audio.AudioChannelMode,
        penSid: Int?
    ) {
        bleWatchdogJob?.cancel()
        if (source == LiveAudioSource.C1_PRO_BLE) {
            bleAudioJob?.cancel()
            bleAudioJob = scope.launch {
                bleManager.liveAudioChunks.collect { chunk ->
                    if (!_state.value.isRecording) return@collect
                    if (penSid != null && chunk.sessionId != penSid) return@collect
                    bleChunkCounter.incrementAndGet()
                    try {
                        avoStream?.write(chunk.payload)
                    } catch (_: Exception) {
                    }
                    val frames = opusDecoder?.feedBytes(chunk.payload, channelMode).orEmpty()
                    if (frames.isNotEmpty()) {
                        var peak = 0f
                        for (frame in frames) {
                            // Run double-tap detection on RAW PCM before AGC so gain changes never false-trigger
                            if (doubleTapDetector?.feedPcm16Le(frame.monoPcm16Le) == true) {
                                markHighlight(label = "重点", triggerSource = "PEN_TAP")
                            }
                            val processed = audioPreprocessor?.processPcm16Le(frame.monoPcm16Le)
                            val finalPcm = processed?.pcm16Le ?: frame.monoPcm16Le
                            val level = processed?.rmsNormalized ?: frame.rmsNormalized
                            wavWriter?.writePcm(finalPcm)
                            asrClient?.feedPcm(finalPcm)
                            if (level > peak) peak = level
                        }
                        pushAmplitude(peak)
                    }
                }
            }
            // Watchdog: if C1 Pro hasn't pushed any BLE audio chunk after 3.2s, re-issue SYNC_FILE_START
            if (penSid != null) {
                bleWatchdogJob = scope.launch {
                    delay(3200L)
                    if (_state.value.isRecording && bleChunkCounter.get() == 0) {
                        bleManager.kickLiveAudioStream(penSid)
                    }
                }
            }
        } else {
            val started = phoneMic.start(scope) { pcm, rms ->
                if (!_state.value.isRecording) return@start
                if (doubleTapDetector?.feedPcm16Le(pcm) == true) {
                    markHighlight(label = "重点", triggerSource = "PEN_TAP")
                }
                val processed = audioPreprocessor?.processPcm16Le(pcm)
                val finalPcm = processed?.pcm16Le ?: pcm
                val level = processed?.rmsNormalized ?: rms
                wavWriter?.writePcm(finalPcm)
                asrClient?.feedPcm(finalPcm)
                pushAmplitude(level)
            }
            if (!started) {
                _state.update { it.copy(errorMessage = "无法打开手机麦克风，请授予录音权限") }
                stopRecording()
            }
        }
    }

    private fun pushAmplitude(level: Float) {
        _state.update { cur ->
            val next = (cur.amplitudeHistory.drop(1) + level.coerceIn(0.04f, 1f))
            cur.copy(liveAmplitude = level, amplitudeHistory = next)
        }
    }

    private fun startTimer(recordingId: Long) {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive && _state.value.isRecording) {
                val elapsed = (System.currentTimeMillis() - startWallClockMs).coerceAtLeast(0L)
                _state.update { it.copy(elapsedMs = elapsed) }
                if (elapsed % 5000L < 500L) {
                    db.recordingDao().updateProgress(recordingId, elapsed, "RECORDING")
                }
                delay(250)
            }
        }
    }

    /**
     * Marks a timestamped highlight bookmark during an active recording.
     * Triggered from UI button, persistent notification action, or screen-off physical volume key!
     */
    fun markHighlight(
        label: String = "重点",
        note: String = "",
        triggerSource: String = "UI_BUTTON"
    ) {
        val current = _state.value
        val recId = current.activeRecordingId ?: return
        if (!current.isRecording) return

        // Debounce accidental double-triggers within 450 ms (e.g., volume key bounce)
        val now = System.currentTimeMillis()
        if (now - lastHighlightTimeMs < 450L) return
        lastHighlightTimeMs = now

        val tsMs = (now - startWallClockMs).coerceAtLeast(0L)
        scope.launch {
            val settings = settingsRepository.getSettings()
            if (settings.highlightSettings.hapticFeedback) {
                triggerHapticPulse()
            }
            val entity = HighlightEntity(
                recordingId = recId,
                timestampMs = tsMs,
                label = label.ifBlank { "重点" },
                note = note.trim(),
                triggerSource = triggerSource
            )
            val id = db.highlightDao().insert(entity)
            val saved = entity.copy(id = id)
            _state.update { it.copy(highlights = it.highlights + saved) }
            updateNotificationHighlightCount(_state.value.highlights.size)
        }
    }

    fun stopRecording(onFinished: ((Long?) -> Unit)? = null) {
        val cur = _state.value
        if (!cur.isRecording || cur.isStopping) return
        val recId = cur.activeRecordingId
        val source = cur.source

        _state.update { it.copy(isRecording = false, isStopping = true, asrStatus = "正在保存录音...") }

        scope.launch {
            sessionMutex.withLock {
                try {
                    timerJob?.cancel()
                    bleWatchdogJob?.cancel()
                    bleAudioJob?.cancel()
                    phoneMic.stop()

                    if (source == LiveAudioSource.C1_PRO_BLE) {
                        val settings = settingsRepository.getSettings()
                        bleManager.stopLiveRecording(deleteOnPen = settings.hardwareSettings.deletePenCopyAfterLiveRecord)
                    }

                    asrClient?.stop()
                    val closedSig = asrClosedSignal
                    if (closedSig != null) {
                        withTimeoutOrNull(1400L) { closedSig.await() }
                    } else {
                        delay(350)
                    }
                    asrEventJob?.cancel()
                    asrClient = null
                    asrClosedSignal = null
                    audioPreprocessor = null
                    doubleTapDetector = null

                    val finalDuration = (wavWriter?.durationMs ?: 0L)
                        .takeIf { it > 0L }
                        ?: (System.currentTimeMillis() - startWallClockMs).coerceAtLeast(0L)

                    try {
                        wavWriter?.close()
                    } catch (_: Exception) {
                    }
                    wavWriter = null
                    try {
                        avoStream?.flush()
                        avoStream?.close()
                    } catch (_: Exception) {
                    }
                    avoStream = null
                    opusDecoder = null

                    if (recId != null) {
                        db.recordingDao().updateProgress(recId, finalDuration, "DONE")
                    }

                    stopForegroundService()
                    _state.update {
                        it.copy(
                            isRecording = false,
                            isStopping = false,
                            elapsedMs = finalDuration,
                            partialText = "",
                            asrStatus = "录音已保存"
                        )
                    }
                    onFinished?.invoke(recId)
                } finally {
                    if (_state.value.isStopping) {
                        _state.update { it.copy(isStopping = false) }
                    }
                }
            }
        }
    }

    private fun triggerHapticPulse() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(70, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                v.vibrate(VibrationEffect.createOneShot(70, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Exception) {
        }
    }

    private fun startForegroundService(enableVolumeKey: Boolean, useBle: Boolean) {
        try {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = RecordingForegroundService.ACTION_START
                putExtra(RecordingForegroundService.EXTRA_VOLUME_KEY_ENABLED, enableVolumeKey)
                putExtra(RecordingForegroundService.EXTRA_USE_BLE, useBle)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (_: Exception) {
        }
    }

    private fun updateNotificationHighlightCount(count: Int) {
        val intent = Intent(context, RecordingForegroundService::class.java).apply {
            action = RecordingForegroundService.ACTION_UPDATE_COUNT
            putExtra(RecordingForegroundService.EXTRA_HIGHLIGHT_COUNT, count)
        }
        context.startService(intent)
    }

    private fun stopForegroundService() {
        val intent = Intent(context, RecordingForegroundService::class.java).apply {
            action = RecordingForegroundService.ACTION_STOP
        }
        context.startService(intent)
    }
}
