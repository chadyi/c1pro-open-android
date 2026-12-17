package com.chadyi.c1pro.service

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.chadyi.c1pro.MainActivity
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
import com.chadyi.c1pro.hardware.c1pro.C1ProProtocol
import com.chadyi.c1pro.hardware.c1pro.PhoneMicAudioSource
import com.chadyi.c1pro.hardware.core.ExternalAudioInputManager
import com.chadyi.c1pro.localmodel.LocalOfflineAsrEngine
import com.chadyi.c1pro.localmodel.LocalVoiceprintEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
    EXTERNAL_MIC,
    PHONE_MIC
}

data class LiveRecordingUiState(
    val isRecording: Boolean = false,
    val isStarting: Boolean = false,
    val isStopping: Boolean = false,
    val activeRecordingId: Long? = null,
    val source: LiveAudioSource = LiveAudioSource.C1_PRO_BLE,
    val activeInputLabel: String = "",
    val triggeredByPenButton: Boolean = false,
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
 * Coordinates end-to-end live recording across multiple hardware inputs:
 * - BLE dedicated voice recorder (Sogou C1 Pro Opus stream + physical Record key auto-trigger & UI launch)
 * - External USB-C / Bluetooth headset / wired microphones
 * - Phone built-in microphone
 */
class RecordingSessionCoordinator(
    private val context: Context,
    private val db: AppDatabase,
    private val settingsRepository: SettingsRepository,
    private val bleManager: C1ProBleManager,
    private val externalAudioManager: ExternalAudioInputManager,
    private val localOfflineAsrEngine: LocalOfflineAsrEngine,
    private val localVoiceprintEngine: LocalVoiceprintEngine,
    private val postRecordingPipeline: PostRecordingPipeline
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()
    private val phoneMic = PhoneMicAudioSource(context)

    private val _state = MutableStateFlow(LiveRecordingUiState())
    val state: StateFlow<LiveRecordingUiState> = _state.asStateFlow()

    private val _openRecordScreenEvents = MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val openRecordScreenEvents: SharedFlow<Unit> = _openRecordScreenEvents.asSharedFlow()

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

    init {
        observePenHardwareEvents()
        observeBleKeepAliveAndIdentity()
    }

    private fun observePenHardwareEvents() {
        scope.launch {
            bleManager.penEvents.collect { packet ->
                when (packet) {
                    is C1ProProtocol.BlePacket.RecordStarted -> {
                        if (packet.fromPenKey && packet.status == 0) {
                            val settings = settingsRepository.getSettings()
                            val hw = settings.hardwareSettings
                            if (hw.autoFollowPenRecordKey) {
                                attachFromPenButton(
                                    penSid = packet.sessionId,
                                    autoLaunchUi = hw.autoLaunchRecordUiOnPenKey,
                                    initialSettings = settings
                                )
                            }
                        }
                    }

                    is C1ProProtocol.BlePacket.RecordStopped -> {
                        val cur = _state.value
                        if (cur.isRecording && !cur.isStopping && cur.source == LiveAudioSource.C1_PRO_BLE) {
                            stopRecording(initiatedByPen = true)
                        }
                    }

                    else -> Unit
                }
            }
        }
    }

    private fun observeBleKeepAliveAndIdentity() {
        // Persist latest connected device SN so Wi-Fi auto-connect knows SSID/password even after BLE drops
        scope.launch {
            bleManager.telemetry.collect { tel ->
                if (tel.ssn.length >= 12) {
                    val saved = settingsRepository.getSettings().hardwareSettings.lastKnownSsn
                    if (saved != tel.ssn) {
                        settingsRepository.updateSettings {
                            it.copy(hardwareSettings = it.hardwareSettings.copy(lastKnownSsn = tel.ssn))
                        }
                    }
                }
            }
        }

        // Toggle lightweight BLE standby foreground service when user enables keep-alive
        scope.launch {
            combine(
                bleManager.telemetry,
                settingsRepository.settingsFlow
            ) { tel, settings ->
                Triple(
                    tel.connectionState == BleConnectionState.READY,
                    settings.hardwareSettings.bleKeepAliveEnabled,
                    settings.workflowSettings
                )
            }.distinctUntilChanged().collect { (isReady, keepAlive, workflow) ->
                if (_state.value.isRecording) return@collect
                if (isReady && keepAlive) {
                    sendKeepAliveAction(workflow)
                } else {
                    sendServiceAction(RecordingForegroundService.ACTION_STOP_KEEP_ALIVE, foreground = false)
                }
            }
        }
    }

    fun selectSource(source: LiveAudioSource) {
        val cur = _state.value
        if (cur.isRecording || cur.isStarting || cur.isStopping) return
        _state.update { it.copy(source = source, errorMessage = null) }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    /**
     * Automatically attaches the phone's recording, live ASR, and UI to a recording started by pressing
     * the physical Record button on the connected pen.
     */
    private fun attachFromPenButton(penSid: Int, autoLaunchUi: Boolean, initialSettings: AppSettings) {
        val snapshot = _state.value
        if (snapshot.isRecording || snapshot.isStarting || snapshot.isStopping) return

        val wf = initialSettings.workflowSettings
        _state.update {
            it.copy(
                source = LiveAudioSource.C1_PRO_BLE,
                isStarting = true,
                triggeredByPenButton = true,
                errorMessage = null,
                asrStatus = if (wf.realtimeAsrEnabled) {
                    "检测到机身按键开录，正在拉起实时转写..."
                } else {
                    "检测到机身按键开录，正在同步录音..."
                }
            )
        }

        if (autoLaunchUi) {
            bringRecordUiToFront(wf)
        } else {
            _openRecordScreenEvents.tryEmit(Unit)
        }

        scope.launch {
            sessionMutex.withLock {
                try {
                    if (_state.value.isRecording) return@withLock
                    val settings = settingsRepository.getSettings()
                    val attached = bleManager.attachToPenLiveRecording(penSid)
                    if (!attached) {
                        _state.update {
                            it.copy(
                                isStarting = false,
                                triggeredByPenButton = false,
                                asrStatus = "待机",
                                errorMessage = "检测到笔端开录，但蓝牙实时拉流未就绪，请检查蓝牙连接"
                            )
                        }
                        return@withLock
                    }
                    startInternalRecordingLocked(
                        settings = settings,
                        source = LiveAudioSource.C1_PRO_BLE,
                        penSid = penSid,
                        triggeredByPen = true
                    )
                } catch (e: Exception) {
                    _state.update {
                        it.copy(
                            isStarting = false,
                            isRecording = false,
                            triggeredByPenButton = false,
                            asrStatus = "待机",
                            errorMessage = "笔端联动开录异常：${e.message ?: "未知错误"}"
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

    private fun bringRecordUiToFront(workflowSettings: com.chadyi.c1pro.data.settings.RecordingWorkflowSettings) {
        _openRecordScreenEvents.tryEmit(Unit)
        val tel = bleManager.telemetry.value
        val triggerText = RecordingNotificationFormatter.formatPenTrigger(
            deviceName = tel.deviceName,
            batteryPercent = tel.batteryPercent,
            isCharging = tel.isCharging,
            workflowSettings = workflowSettings
        )
        RecordingForegroundService.postPenTriggerNotification(
            context = context,
            title = triggerText.title,
            content = triggerText.content
        )
        try {
            val intent = Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_OPEN_RECORD_TAB, true)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            // Android 10+ may restrict background startActivity if overlay permission isn't granted;
            // the high-priority heads-up / full-screen notification above still alerts the user!
        }
    }

    fun startRecording() {
        val snapshot = _state.value
        if (snapshot.isRecording || snapshot.isStarting || snapshot.isStopping) return
        val statusMsg = when (snapshot.source) {
            LiveAudioSource.C1_PRO_BLE -> "正在启动 BLE 录音笔..."
            LiveAudioSource.EXTERNAL_MIC -> "正在连接外置麦克风..."
            LiveAudioSource.PHONE_MIC -> "正在启动手机麦克风..."
        }
        _state.update {
            it.copy(
                isStarting = true,
                triggeredByPenButton = false,
                errorMessage = null,
                asrStatus = statusMsg
            )
        }

        scope.launch {
            sessionMutex.withLock {
                try {
                    if (_state.value.isRecording) return@withLock
                    val settings = settingsRepository.getSettings()
                    val source = _state.value.source

                    var penSid: Int? = null
                    if (source == LiveAudioSource.C1_PRO_BLE) {
                        val tel = bleManager.telemetry.value
                        if (tel.connectionState != BleConnectionState.READY) {
                            _state.update {
                                it.copy(
                                    isStarting = false,
                                    asrStatus = "待机",
                                    errorMessage = "请先在「设备」页连接蓝牙录音笔，或切换至「外置麦 / 手机麦」"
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

                    startInternalRecordingLocked(
                        settings = settings,
                        source = source,
                        penSid = penSid,
                        triggeredByPen = false
                    )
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

    private suspend fun startInternalRecordingLocked(
        settings: AppSettings,
        source: LiveAudioSource,
        penSid: Int?,
        triggeredByPen: Boolean
    ) {
        val recordingsDir = File(context.filesDir, "recordings").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        val titlePrefix = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(stamp))
        val wavFile = File(recordingsDir, "rec_$stamp.wav")
        val avoFile = if (source == LiveAudioSource.C1_PRO_BLE) File(recordingsDir, "rec_$stamp.avo") else null

        val preferredExternal = if (source == LiveAudioSource.EXTERNAL_MIC) {
            externalAudioManager.resolveDeviceInfo(
                preferredId = settings.hardwareSettings.selectedExternalInputId,
                preferExternal = true
            )
        } else {
            null
        }

        val inputLabel = when (source) {
            LiveAudioSource.C1_PRO_BLE -> bleManager.telemetry.value.deviceName.ifBlank { "C1 Pro BLE" }
            LiveAudioSource.EXTERNAL_MIC -> externalAudioManager.resolveLabel(
                preferredId = settings.hardwareSettings.selectedExternalInputId,
                preferExternal = true
            )
            LiveAudioSource.PHONE_MIC -> "手机内置麦"
        }

        val dbSourceType = when (source) {
            LiveAudioSource.C1_PRO_BLE -> "C1PRO_BLE"
            LiveAudioSource.EXTERNAL_MIC -> "EXT_MIC"
            LiveAudioSource.PHONE_MIC -> "PHONE_MIC"
        }

        val recordingId = db.recordingDao().insert(
            RecordingEntity(
                penSessionId = penSid,
                title = "录音 $titlePrefix",
                sourceType = dbSourceType,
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
        val wf = settings.workflowSettings
        val pre = settings.audioPreprocessSettings
        audioPreprocessor = if (wf.realtimeAsrEnabled) {
            AudioPreprocessor(
                AudioPreprocessConfig(
                    highPassEnabled = pre.highPassEnabled,
                    agcEnabled = pre.agcEnabled,
                    fixedGainDb = if (source == LiveAudioSource.C1_PRO_BLE) pre.fixedGainDb else pre.fixedGainDb.coerceAtMost(3f),
                    maxAgcGainDb = if (source == LiveAudioSource.C1_PRO_BLE) pre.maxAgcGainDb else pre.maxAgcGainDb.coerceAtMost(16f)
                )
            )
        } else {
            null
        }
        doubleTapDetector = if (settings.highlightSettings.doubleTapPenEnabled) {
            DoubleTapDetector(settings.highlightSettings.doubleTapSensitivity)
        } else {
            null
        }
        startWallClockMs = System.currentTimeMillis()

        val initialStatus = when {
            !wf.realtimeAsrEnabled && wf.autoTranscribeAfterRecord && wf.autoSummarizeAfterRecord ->
                "仅录音 · 录完自动转写并整理"
            !wf.realtimeAsrEnabled && wf.autoTranscribeAfterRecord ->
                "仅录音 · 录完自动转写"
            !wf.realtimeAsrEnabled ->
                "仅录音（已关闭实时转写）"
            triggeredByPen ->
                "机身按键已触发 · 正在连接转写..."
            else ->
                "正在连接实时转写..."
        }

        _state.value = LiveRecordingUiState(
            isRecording = true,
            isStarting = false,
            isStopping = false,
            activeRecordingId = recordingId,
            source = source,
            activeInputLabel = inputLabel,
            triggeredByPenButton = triggeredByPen,
            elapsedMs = 0L,
            asrStatus = initialStatus
        )

        startForegroundService(
            settings = settings,
            useBle = (source == LiveAudioSource.C1_PRO_BLE)
        )
        if (wf.realtimeAsrEnabled) {
            startStreamingAsr(recordingId, settings)
        }
        startAudioPipeline(source, settings.hardwareSettings.channelMode, penSid, preferredExternal)
        startTimer(recordingId)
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
        penSid: Int?,
        preferredExternalDevice: android.media.AudioDeviceInfo?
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
                            if (doubleTapDetector?.feedPcm16Le(frame.monoPcm16Le) == true) {
                                markHighlight(label = "重点", triggerSource = "PEN_TAP")
                            }
                            // Persist pure raw unprocessed audio on disk; apply HPF + AGC only to the live ASR stream
                            wavWriter?.writePcm(frame.monoPcm16Le)
                            val processed = audioPreprocessor?.processPcm16Le(frame.monoPcm16Le)
                            val asrPcm = processed?.pcm16Le ?: frame.monoPcm16Le
                            val level = processed?.rmsNormalized ?: frame.rmsNormalized
                            asrClient?.feedPcm(asrPcm)
                            if (level > peak) peak = level
                        }
                        pushAmplitude(peak)
                    }
                }
            }
            if (penSid != null) {
                bleWatchdogJob = scope.launch {
                    delay(3200L)
                    if (_state.value.isRecording && bleChunkCounter.get() == 0) {
                        bleManager.kickLiveAudioStream(penSid)
                    }
                }
            }
        } else {
            val started = phoneMic.start(
                scope = scope,
                preferredDevice = preferredExternalDevice
            ) { pcm, rms ->
                if (!_state.value.isRecording) return@start
                if (doubleTapDetector?.feedPcm16Le(pcm) == true) {
                    markHighlight(label = "重点", triggerSource = "PEN_TAP")
                }
                // Persist pure raw unprocessed audio on disk; apply HPF + AGC only to the live ASR stream
                wavWriter?.writePcm(pcm)
                val processed = audioPreprocessor?.processPcm16Le(pcm)
                val asrPcm = processed?.pcm16Le ?: pcm
                val level = processed?.rmsNormalized ?: rms
                asrClient?.feedPcm(asrPcm)
                pushAmplitude(level)
            }
            if (!started) {
                _state.update {
                    it.copy(
                        errorMessage = if (source == LiveAudioSource.EXTERNAL_MIC) {
                            "无法打开外置麦克风，请检查蓝牙耳机/USB-C 麦连接及录音权限"
                        } else {
                            "无法打开手机麦克风，请授予录音权限"
                        }
                    )
                }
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

    fun markHighlight(
        label: String = "重点",
        note: String = "",
        triggerSource: String = "UI_BUTTON"
    ) {
        val current = _state.value
        val recId = current.activeRecordingId ?: return
        if (!current.isRecording) return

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

    fun stopRecording(
        initiatedByPen: Boolean = false,
        onFinished: ((Long?) -> Unit)? = null
    ) {
        val cur = _state.value
        if (!cur.isRecording || cur.isStopping) return
        val recId = cur.activeRecordingId
        val source = cur.source

        _state.update {
            it.copy(
                isRecording = false,
                isStopping = true,
                asrStatus = if (initiatedByPen) "录音笔已停止，正在保存..." else "正在保存录音..."
            )
        }

        scope.launch {
            sessionMutex.withLock {
                try {
                    timerJob?.cancel()
                    bleWatchdogJob?.cancel()
                    bleAudioJob?.cancel()
                    phoneMic.stop()

                    val settings = settingsRepository.getSettings()
                    if (source == LiveAudioSource.C1_PRO_BLE) {
                        bleManager.stopLiveRecording(
                            deleteOnPen = settings.hardwareSettings.deletePenCopyAfterLiveRecord,
                            initiatedByPen = initiatedByPen
                        )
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
                        postRecordingPipeline.triggerPostRecordingAutomation(recId)
                    }

                    stopForegroundService(
                        fallbackKeepAlive = settings.hardwareSettings.bleKeepAliveEnabled,
                        settings = settings
                    )
                    val wf = settings.workflowSettings
                    val doneMsg = when {
                        wf.autoTranscribeAfterRecord && wf.autoSummarizeAfterRecord -> "录音已保存，正在自动转写并整理..."
                        wf.autoTranscribeAfterRecord -> "录音已保存，正在自动转写..."
                        wf.autoSummarizeAfterRecord -> "录音已保存，正在自动整理..."
                        else -> "录音已保存"
                    }
                    _state.update {
                        it.copy(
                            isRecording = false,
                            isStopping = false,
                            triggeredByPenButton = false,
                            elapsedMs = finalDuration,
                            partialText = "",
                            asrStatus = doneMsg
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

    private fun sendServiceAction(actionName: String, foreground: Boolean) {
        try {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = actionName
            }
            if (foreground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (_: Exception) {
        }
    }

    private fun sendKeepAliveAction(workflow: com.chadyi.c1pro.data.settings.RecordingWorkflowSettings) {
        try {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = RecordingForegroundService.ACTION_KEEP_ALIVE_BLE
                putExtra(RecordingForegroundService.EXTRA_REALTIME_ASR_ENABLED, workflow.realtimeAsrEnabled)
                putExtra(RecordingForegroundService.EXTRA_AUTO_TRANSCRIBE, workflow.autoTranscribeAfterRecord)
                putExtra(RecordingForegroundService.EXTRA_AUTO_SUMMARIZE, workflow.autoSummarizeAfterRecord)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (_: Exception) {
        }
    }

    private fun startForegroundService(settings: AppSettings, useBle: Boolean) {
        try {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = RecordingForegroundService.ACTION_START
                putExtra(RecordingForegroundService.EXTRA_VOLUME_KEY_ENABLED, settings.highlightSettings.volumeKeyEnabled)
                putExtra(RecordingForegroundService.EXTRA_DOUBLE_TAP_ENABLED, settings.highlightSettings.doubleTapPenEnabled)
                putExtra(RecordingForegroundService.EXTRA_REALTIME_ASR_ENABLED, settings.workflowSettings.realtimeAsrEnabled)
                putExtra(RecordingForegroundService.EXTRA_AUTO_TRANSCRIBE, settings.workflowSettings.autoTranscribeAfterRecord)
                putExtra(RecordingForegroundService.EXTRA_AUTO_SUMMARIZE, settings.workflowSettings.autoSummarizeAfterRecord)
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
        try {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = RecordingForegroundService.ACTION_UPDATE_COUNT
                putExtra(RecordingForegroundService.EXTRA_HIGHLIGHT_COUNT, count)
            }
            context.startService(intent)
        } catch (_: Exception) {
        }
    }

    private fun stopForegroundService(fallbackKeepAlive: Boolean, settings: AppSettings) {
        try {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = RecordingForegroundService.ACTION_STOP
                putExtra(RecordingForegroundService.EXTRA_FALLBACK_KEEP_ALIVE, fallbackKeepAlive)
                putExtra(RecordingForegroundService.EXTRA_REALTIME_ASR_ENABLED, settings.workflowSettings.realtimeAsrEnabled)
                putExtra(RecordingForegroundService.EXTRA_AUTO_TRANSCRIBE, settings.workflowSettings.autoTranscribeAfterRecord)
                putExtra(RecordingForegroundService.EXTRA_AUTO_SUMMARIZE, settings.workflowSettings.autoSummarizeAfterRecord)
            }
            context.startService(intent)
        } catch (_: Exception) {
        }
    }
}
