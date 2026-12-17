package com.chadyi.c1pro.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chadyi.c1pro.C1ProApplication
import com.chadyi.c1pro.asr.BatchAsrTranscriber
import com.chadyi.c1pro.asr.VolcengineFlashBatchTranscriber
import com.chadyi.c1pro.audio.AudioPreprocessConfig
import com.chadyi.c1pro.audio.PlaybackState
import com.chadyi.c1pro.audio.WavFileWriter
import com.chadyi.c1pro.data.db.HighlightEntity
import com.chadyi.c1pro.data.db.RecordingEntity
import com.chadyi.c1pro.data.db.RecordingListItem
import com.chadyi.c1pro.data.db.SpeakerProfileEntity
import com.chadyi.c1pro.data.db.TranscriptSegmentEntity
import com.chadyi.c1pro.data.settings.AppSettings
import com.chadyi.c1pro.data.settings.AsrEngineType
import com.chadyi.c1pro.data.settings.AsrProviderConfig
import com.chadyi.c1pro.data.settings.LlmProviderConfig
import com.chadyi.c1pro.data.settings.PromptTemplate
import com.chadyi.c1pro.hardware.c1pro.C1ProProtocol
import com.chadyi.c1pro.hardware.c1pro.DownloadProgress
import com.chadyi.c1pro.hardware.c1pro.PenTelemetry
import com.chadyi.c1pro.hardware.c1pro.PenWifiLinkState
import com.chadyi.c1pro.hardware.c1pro.PhoneMicAudioSource
import com.chadyi.c1pro.hardware.c1pro.ScannedPenDevice
import com.chadyi.c1pro.hardware.c1pro.WifiTransferState
import com.chadyi.c1pro.hardware.core.AudioInputDeviceUi
import com.chadyi.c1pro.llm.HighlightPromptBuilder
import com.chadyi.c1pro.localmodel.ModelCatalog
import com.chadyi.c1pro.localmodel.ModelInstallStatus
import com.chadyi.c1pro.localmodel.VoiceprintMath
import com.chadyi.c1pro.service.LiveAudioSource
import com.chadyi.c1pro.service.LiveRecordingUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SummaryGenerationState(
    val recordingId: Long? = null,
    val isGenerating: Boolean = false,
    val streamingText: String = "",
    val error: String? = null
)

data class BatchTranscribeState(
    val recordingId: Long? = null,
    val isRunning: Boolean = false,
    val progress: Float = 0f,
    val error: String? = null
)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as C1ProApplication
    private val db = app.database
    private val settingsRepo = app.settingsRepository
    private val bleManager = app.bleManager
    private val wifiServer = app.wifiServer
    private val wifiConnector = app.wifiConnector
    private val externalAudioManager = app.externalAudioManager
    private val usbImportManager = app.usbImportManager
    private val llmClient = app.llmClient
    private val localModelManager = app.localModelManager
    private val localVoiceprintEngine = app.localVoiceprintEngine
    private val localOfflineAsrEngine = app.localOfflineAsrEngine
    val audioPlayer = app.audioPlayer
    private val coordinator = app.sessionCoordinator

    val settings: StateFlow<AppSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val modelStatuses: StateFlow<Map<String, ModelInstallStatus>> = localModelManager.statuses

    val liveState: StateFlow<LiveRecordingUiState> = coordinator.state
    val openRecordScreenEvents: SharedFlow<Unit> = coordinator.openRecordScreenEvents
    val penTelemetry: StateFlow<PenTelemetry> = bleManager.telemetry
    val scannedDevices: StateFlow<List<ScannedPenDevice>> = bleManager.scannedDevices
    val downloadProgress: StateFlow<DownloadProgress?> = bleManager.downloadProgress
    val wifiState: StateFlow<WifiTransferState> = wifiServer.state
    val wifiLinkState: StateFlow<PenWifiLinkState> = wifiConnector.state
    val externalAudioInputs: StateFlow<List<AudioInputDeviceUi>> = externalAudioManager.inputs
    val playbackState: StateFlow<PlaybackState> = audioPlayer.state

    val recordings: StateFlow<List<RecordingListItem>> = db.recordingDao().observeRecordingList()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val speakerProfiles: StateFlow<List<SpeakerProfileEntity>> = db.speakerProfileDao().observeProfiles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _summaryState = MutableStateFlow(SummaryGenerationState())
    val summaryState: StateFlow<SummaryGenerationState> = _summaryState.asStateFlow()

    private val _batchTranscribeState = MutableStateFlow(BatchTranscribeState())
    val batchTranscribeState: StateFlow<BatchTranscribeState> = _batchTranscribeState.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _voiceprintRunning = MutableStateFlow(false)
    val voiceprintRunning: StateFlow<Boolean> = _voiceprintRunning.asStateFlow()

    private val _enrollingSpeakerName = MutableStateFlow<String?>(null)
    val enrollingSpeakerName: StateFlow<String?> = _enrollingSpeakerName.asStateFlow()

    private val _enrollCountdownSec = MutableStateFlow(0)
    val enrollCountdownSec: StateFlow<Int> = _enrollCountdownSec.asStateFlow()

    private var summaryJob: Job? = null

    init {
        viewModelScope.launch {
            bleManager.penEvents.collect { pkt ->
                if (pkt is C1ProProtocol.BlePacket.WifiOpenIndication) {
                    when (pkt.status) {
                        0 -> {
                            showToast("检测到录音笔已开启 Wi-Fi 热点（蓝灯闪烁），3 秒后自动寻网...")
                            if (settings.value.hardwareSettings.autoConnectPenWifiOnInd) {
                                // Match Sogou WifiControlManager delay: give C1 Pro RTL8722 radio ~3s to finish booting SoftAP & DHCP
                                delay(3000L)
                                if (wifiLinkState.value.stage == com.chadyi.c1pro.hardware.c1pro.PenWifiLinkStage.IDLE ||
                                    wifiLinkState.value.stage == com.chadyi.c1pro.hardware.c1pro.PenWifiLinkStage.FAILED
                                ) {
                                    connectPenWifiDirect(hiddenOrFuzzyMode = false)
                                }
                            }
                        }
                        11 -> showToast("录音过程中无法开启 Wi-Fi 快传，请先停止录音")
                        12 -> showToast("U盘模式中无法开启 Wi-Fi 快传，请先拔掉数据线")
                    }
                }
            }
        }
    }

    fun consumeToast() {
        _toastMessage.value = null
    }

    private fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    // ---- Live Recording & Highlight Bookmarking ----

    fun selectLiveSource(source: LiveAudioSource) = coordinator.selectSource(source)

    fun startLiveRecording() = coordinator.startRecording()

    fun stopLiveRecording(onSaved: (Long?) -> Unit = {}) {
        coordinator.stopRecording { savedId ->
            viewModelScope.launch(Dispatchers.Main) {
                onSaved(savedId)
            }
        }
    }

    fun markLiveHighlight(label: String = "重点", note: String = "", triggerSource: String = "UI_BUTTON") {
        coordinator.markHighlight(label = label, note = note, triggerSource = triggerSource)
    }

    fun clearLiveError() = coordinator.clearError()

    // ---- Recording Detail Observations & Mutations ----

    fun observeRecording(id: Long): Flow<RecordingEntity?> = db.recordingDao().observeRecording(id)

    fun observeSegments(id: Long): Flow<List<TranscriptSegmentEntity>> = db.transcriptDao().observeSegments(id)

    fun observeHighlights(id: Long): Flow<List<HighlightEntity>> = db.highlightDao().observeHighlights(id)

    fun renameRecording(id: Long, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            db.recordingDao().updateTitle(id, clean)
        }
    }

    fun deleteRecording(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val rec = db.recordingDao().getRecordingById(id)
            if (rec != null) {
                if (audioPlayer.state.value.activePath == rec.wavFilePath) {
                    withContext(Dispatchers.Main) { audioPlayer.release() }
                }
                File(rec.wavFilePath).takeIf { it.exists() }?.delete()
                rec.avoFilePath?.let { File(it).takeIf { f -> f.exists() }?.delete() }
            }
            db.recordingDao().deleteById(id)
            showToast("已删除录音")
        }
    }

    fun addHighlightToRecording(recordingId: Long, timestampMs: Long, label: String, note: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.highlightDao().insert(
                HighlightEntity(
                    recordingId = recordingId,
                    timestampMs = timestampMs,
                    label = label.ifBlank { "重点" },
                    note = note.trim(),
                    triggerSource = "UI_BUTTON"
                )
            )
            showToast("已添加重点标记")
        }
    }

    fun updateHighlight(highlight: HighlightEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            db.highlightDao().update(highlight)
        }
    }

    fun deleteHighlight(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            db.highlightDao().deleteById(id)
        }
    }

    // ---- Speaker Assignment & Phase-2-Ready Speaker Directory ----

    fun addOrUpdateSpeakerProfile(profile: SpeakerProfileEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            db.speakerProfileDao().upsert(profile)
            showToast("已保存说话人档案：${profile.name}")
        }
    }

    fun deleteSpeakerProfile(profile: SpeakerProfileEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            db.speakerProfileDao().delete(profile)
        }
    }

    fun assignSpeakerToSegment(segmentId: Long, speakerName: String, speakerId: Long?) {
        viewModelScope.launch(Dispatchers.IO) {
            db.transcriptDao().updateSegmentSpeaker(segmentId, speakerName.trim(), speakerId)
        }
    }

    fun renameAllMatchingSpeaker(recordingId: Long, oldLabel: String, newName: String, speakerId: Long?) {
        if (oldLabel.isBlank() || newName.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            db.transcriptDao().renameSpeakerInRecording(recordingId, oldLabel, newName.trim(), speakerId)
            showToast("已将「$oldLabel」批量重命名为「${newName.trim()}」")
        }
    }

    // ---- On-Demand Local Model Downloads & Local Voiceprint Recognition ----

    fun downloadLocalModel(modelId: String) {
        val mirror = settings.value.localModelSettings.downloadMirrorPrefix
        localModelManager.downloadModel(modelId, mirror)
    }

    fun cancelLocalModelDownload(modelId: String) {
        localModelManager.cancelDownload(modelId)
    }

    fun deleteLocalModel(modelId: String) {
        if (settings.value.localModelSettings.activeOfflineAsrModelId == modelId) {
            localOfflineAsrEngine.release()
        }
        if (settings.value.localModelSettings.activeVoiceprintModelId == modelId) {
            localVoiceprintEngine.release()
        }
        localModelManager.deleteModel(modelId)
        showToast("已删除本地模型文件")
    }

    fun enrollSpeakerFromMic(profile: SpeakerProfileEntity) {
        if (_enrollingSpeakerName.value != null) return
        val vpModelId = settings.value.localModelSettings.activeVoiceprintModelId
        if (!localVoiceprintEngine.isReady(vpModelId)) {
            val spec = ModelCatalog.byId(vpModelId)
            showToast("请先在「离线模型下载中心」下载声纹模型：${spec?.name ?: vpModelId}")
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            val mic = PhoneMicAudioSource()
            val pcmOut = ByteArrayOutputStream()
            _enrollingSpeakerName.value = profile.name
            _enrollCountdownSec.value = 5

            try {
                val started = mic.start(this) { pcm, _ ->
                    synchronized(pcmOut) { pcmOut.write(pcm) }
                }
                if (!started) {
                    showToast("无法打开麦克风，请先授予录音权限")
                    return@launch
                }
                for (sec in 5 downTo 1) {
                    _enrollCountdownSec.value = sec
                    delay(1000L)
                }
                mic.stop()

                val pcmBytes = synchronized(pcmOut) { pcmOut.toByteArray() }
                val samples = VoiceprintMath.pcm16LeToFloatArray(pcmBytes)
                val newVec = localVoiceprintEngine.extractEmbedding(samples, vpModelId)
                if (newVec == null) {
                    showToast("未提取到有效声纹，请靠近麦克风正常说话 5 秒重试")
                    return@launch
                }
                val merged = profile.embeddingBlob?.let { existingBlob ->
                    val oldVec = VoiceprintMath.bytesToFloatArray(existingBlob)
                    if (oldVec.size == newVec.size) VoiceprintMath.averageNormalized(listOf(oldVec, newVec)) else newVec
                } ?: newVec

                db.speakerProfileDao().upsert(
                    profile.copy(embeddingBlob = VoiceprintMath.floatArrayToBytes(merged))
                )
                showToast("已完成「${profile.name}」的本地声纹录入 (${merged.size} 维向量)")
            } finally {
                mic.stop()
                _enrollingSpeakerName.value = null
                _enrollCountdownSec.value = 0
            }
        }
    }

    fun enrollSpeakerFromSegment(
        recordingId: Long,
        segment: TranscriptSegmentEntity,
        speakerName: String,
        existingProfileId: Long?,
        applyToAllMatching: Boolean
    ) {
        val cleanName = speakerName.trim()
        if (cleanName.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            val vpModelId = settings.value.localModelSettings.activeVoiceprintModelId
            val rec = db.recordingDao().getRecordingById(recordingId)
            var savedProfileId = existingProfileId

            if (rec != null && localVoiceprintEngine.isReady(vpModelId)) {
                val wavFile = File(rec.wavFilePath)
                val endMs = (segment.endMs).coerceAtLeast(segment.startMs + 2500L)
                val pre = settings.value.audioPreprocessSettings
                val preConfig = AudioPreprocessConfig(
                    highPassEnabled = pre.highPassEnabled,
                    agcEnabled = pre.agcEnabled,
                    fixedGainDb = pre.fixedGainDb,
                    maxAgcGainDb = pre.maxAgcGainDb
                )
                val newVec = localVoiceprintEngine.extractEmbeddingFromWavSlice(
                    wavFile = wavFile,
                    startMs = segment.startMs,
                    endMs = endMs,
                    modelId = vpModelId,
                    preprocessConfig = preConfig
                )
                if (newVec != null) {
                    val allProfiles = db.speakerProfileDao().getAllProfiles()
                    val existing = allProfiles.firstOrNull {
                        (existingProfileId != null && it.id == existingProfileId) ||
                            it.name.equals(cleanName, ignoreCase = true)
                    }
                    val merged = existing?.embeddingBlob?.let { blob ->
                        val old = VoiceprintMath.bytesToFloatArray(blob)
                        if (old.size == newVec.size) VoiceprintMath.averageNormalized(listOf(old, newVec)) else newVec
                    } ?: newVec

                    val toSave = (existing ?: SpeakerProfileEntity(name = cleanName)).copy(
                        name = cleanName,
                        embeddingBlob = VoiceprintMath.floatArrayToBytes(merged)
                    )
                    savedProfileId = db.speakerProfileDao().upsert(toSave)
                    showToast("已将此段语音录入为「$cleanName」的本地声纹样本")
                } else {
                    showToast("该句音频偏短，仅更新了说话人姓名")
                }
            } else {
                showToast("尚未下载本地声纹模型，仅更新了说话人姓名")
            }

            if (applyToAllMatching && segment.speakerLabel.isNotBlank()) {
                db.transcriptDao().renameSpeakerInRecording(recordingId, segment.speakerLabel, cleanName, savedProfileId)
            } else {
                db.transcriptDao().updateSegmentSpeaker(segment.id, cleanName, savedProfileId)
            }
        }
    }

    fun runLocalVoiceprintOnRecording(recordingId: Long) {
        if (_voiceprintRunning.value) return
        val vpModelId = settings.value.localModelSettings.activeVoiceprintModelId
        if (!localVoiceprintEngine.isReady(vpModelId)) {
            val spec = ModelCatalog.byId(vpModelId)
            showToast("请先在「设置 -> 离线模型下载中心」下载声纹模型：${spec?.name ?: vpModelId}")
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            _voiceprintRunning.value = true
            try {
                val rec = db.recordingDao().getRecordingById(recordingId) ?: return@launch
                val segments = db.transcriptDao().getSegments(recordingId)
                if (segments.isEmpty()) {
                    showToast("当前没有可识别的转写分段")
                    return@launch
                }
                val wavFile = File(rec.wavFilePath)
                if (!wavFile.exists()) {
                    showToast("找不到原始 WAV 音频文件")
                    return@launch
                }

                val profiles = db.speakerProfileDao().getAllProfiles()
                val curSettings = settings.value
                val clusterer = localVoiceprintEngine.buildSessionClusterer(
                    profiles = profiles,
                    threshold = curSettings.speakerSettings.voiceprintSimilarityThreshold,
                    unknownPrefix = curSettings.speakerSettings.defaultSpeakerPrefix
                )

                val pre = curSettings.audioPreprocessSettings
                val preConfig = AudioPreprocessConfig(
                    highPassEnabled = pre.highPassEnabled,
                    agcEnabled = pre.agcEnabled,
                    fixedGainDb = pre.fixedGainDb,
                    maxAgcGainDb = pre.maxAgcGainDb
                )
                val detectedNames = mutableSetOf<String>()
                for (seg in segments) {
                    val endMs = seg.endMs.coerceAtLeast(seg.startMs + 2000L)
                    val vec = localVoiceprintEngine.extractEmbeddingFromWavSlice(wavFile, seg.startMs, endMs, vpModelId, preConfig)
                    if (vec != null) {
                        val match = clusterer.identify(vec)
                        if (match.speakerLabel.isNotBlank()) {
                            db.transcriptDao().updateSegmentSpeaker(seg.id, match.speakerLabel, match.speakerId)
                            detectedNames.add(match.speakerLabel)
                        }
                    }
                }
                showToast("本地声纹识别完成：识别出 ${detectedNames.size} 位说话人 (${detectedNames.joinToString("、")})")
            } finally {
                _voiceprintRunning.value = false
            }
        }
    }

    // ---- Batch Offline Transcription ----

    fun transcribeRecordingOffline(recordingId: Long) {
        if (_batchTranscribeState.value.isRunning) return
        viewModelScope.launch(Dispatchers.IO) {
            val rec = db.recordingDao().getRecordingById(recordingId) ?: return@launch
            val wavFile = File(rec.wavFilePath)
            val curSettings = settings.value
            val cfg = curSettings.activeBatchAsr()

            _batchTranscribeState.value = BatchTranscribeState(
                recordingId = recordingId,
                isRunning = true,
                progress = 0.05f
            )
            db.recordingDao().updateProgress(recordingId, rec.durationMs, "TRANSCRIBING")

            val pre = curSettings.audioPreprocessSettings
            val preConfig = AudioPreprocessConfig(
                highPassEnabled = pre.highPassEnabled,
                agcEnabled = pre.agcEnabled,
                fixedGainDb = pre.fixedGainDb,
                maxAgcGainDb = pre.maxAgcGainDb
            )
            val result = when (cfg.engineType) {
                AsrEngineType.LOCAL_SHERPA_OFFLINE -> {
                    val profiles = db.speakerProfileDao().getAllProfiles()
                    localOfflineAsrEngine.transcribeWavFileLocally(
                        wavFile = wavFile,
                        asrModelId = curSettings.localModelSettings.activeOfflineAsrModelId,
                        language = curSettings.localModelSettings.offlineLanguage,
                        vadThreshold = pre.vadThreshold,
                        preprocessConfig = preConfig,
                        enableVoiceprint = curSettings.speakerSettings.localVoiceprintEnabled,
                        voiceprintModelId = curSettings.localModelSettings.activeVoiceprintModelId,
                        enrolledProfiles = profiles,
                        voiceprintThreshold = curSettings.speakerSettings.voiceprintSimilarityThreshold,
                        speakerPrefix = curSettings.speakerSettings.defaultSpeakerPrefix,
                        onProgress = { p -> _batchTranscribeState.update { it.copy(progress = p) } }
                    )
                }

                AsrEngineType.VOLCENGINE_FLASH_BATCH -> {
                    VolcengineFlashBatchTranscriber.transcribeWavFile(
                        config = cfg,
                        wavFile = wavFile,
                        speakerPrefix = curSettings.speakerSettings.defaultSpeakerPrefix,
                        preprocessConfig = preConfig
                    ) { p ->
                        _batchTranscribeState.update { it.copy(progress = p) }
                    }
                }

                else -> {
                    BatchAsrTranscriber.transcribeWavFile(cfg, wavFile, preprocessConfig = preConfig) { p ->
                        _batchTranscribeState.update { it.copy(progress = p) }
                    }
                }
            }

            result.fold(
                onSuccess = { segments ->
                    db.transcriptDao().deleteForRecording(recordingId)
                    db.transcriptDao().insertAll(
                        segments.map {
                            TranscriptSegmentEntity(
                                recordingId = recordingId,
                                startMs = it.startMs,
                                endMs = it.endMs,
                                text = it.text,
                                isFinal = true,
                                speakerLabel = it.speakerLabel
                            )
                        }
                    )
                    db.recordingDao().updateProgress(recordingId, rec.durationMs, "DONE")
                    _batchTranscribeState.value = BatchTranscribeState()
                    showToast("离线转写完成，共 ${segments.size} 段")
                },
                onFailure = { err ->
                    db.recordingDao().updateProgress(recordingId, rec.durationMs, "DONE")
                    _batchTranscribeState.value = BatchTranscribeState(
                        recordingId = recordingId,
                        isRunning = false,
                        error = err.message ?: "转写失败"
                    )
                    showToast("转写失败：${err.message}")
                }
            )
        }
    }

    // ---- Streaming AI Meeting Summary ----

    fun generateSummary(recordingId: Long, templateId: String? = null) {
        summaryJob?.cancel()
        summaryJob = viewModelScope.launch(Dispatchers.IO) {
            val rec = db.recordingDao().getRecordingById(recordingId) ?: return@launch
            val segments = db.transcriptDao().getSegments(recordingId)
            val highlights = db.highlightDao().getHighlights(recordingId)
            val currentSettings = settings.value
            val provider = currentSettings.activeLlmProvider()
            val template = templateId?.let { tid ->
                currentSettings.promptTemplates.firstOrNull { it.id == tid }
            } ?: currentSettings.activeTemplate()

            if (segments.isEmpty() && highlights.isEmpty()) {
                _summaryState.value = SummaryGenerationState(
                    recordingId = recordingId,
                    isGenerating = false,
                    error = "当前录音还没有转写文本，请先执行「离线转写」或开启实时流式转写"
                )
                return@launch
            }

            val userPrompt = HighlightPromptBuilder.buildUserPrompt(
                recording = rec,
                segments = segments,
                highlights = highlights,
                template = template,
                settings = currentSettings
            )

            _summaryState.value = SummaryGenerationState(
                recordingId = recordingId,
                isGenerating = true,
                streamingText = "",
                error = null
            )

            val acc = StringBuilder()
            try {
                llmClient.streamCompletion(
                    provider = provider,
                    systemPrompt = currentSettings.globalSystemPrompt,
                    userPrompt = userPrompt
                ).collect { delta ->
                    acc.append(delta)
                    _summaryState.update { it.copy(streamingText = acc.toString()) }
                }
                val finalMd = acc.toString().trim()
                db.recordingDao().updateSummary(
                    id = recordingId,
                    markdown = finalMd,
                    templateId = template.id,
                    model = "${provider.name} / ${provider.model}"
                )
                _summaryState.value = SummaryGenerationState(
                    recordingId = recordingId,
                    isGenerating = false,
                    streamingText = finalMd
                )
                showToast("AI 会议纪要生成完成")
            } catch (e: Exception) {
                _summaryState.value = SummaryGenerationState(
                    recordingId = recordingId,
                    isGenerating = false,
                    streamingText = acc.toString(),
                    error = e.message ?: "生成失败"
                )
            }
        }
    }

    fun cancelSummaryGeneration() {
        summaryJob?.cancel()
        _summaryState.update { it.copy(isGenerating = false) }
    }

    suspend fun buildShareMarkdownIntent(recordingId: Long): Intent? = withContext(Dispatchers.IO) {
        val rec = db.recordingDao().getRecordingById(recordingId) ?: return@withContext null
        val segs = db.transcriptDao().getSegments(recordingId)
        val hls = db.highlightDao().getHighlights(recordingId)
        val md = HighlightPromptBuilder.buildExportMarkdown(rec, segs, hls, settings.value)
        val exportDir = File(app.filesDir, "exports").apply { mkdirs() }
        val safeName = rec.title.replace(Regex("[^a-zA-Z0-9\\u4e00-\\u9fa5_-]"), "_").take(40)
        val outFile = File(exportDir, "${safeName}_${recordingId}.md")
        outFile.writeText(md, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", outFile)
        Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_SUBJECT, rec.title)
            putExtra(Intent.EXTRA_TEXT, md)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    suspend fun buildShareRawAudioIntent(recordingId: Long): Intent? = withContext(Dispatchers.IO) {
        val rec = db.recordingDao().getRecordingById(recordingId) ?: return@withContext null
        val wavFile = File(rec.wavFilePath)
        if (!wavFile.exists()) return@withContext null
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", wavFile)
        Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_SUBJECT, "${rec.title}.wav")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    suspend fun buildShareRawAvoIntent(recordingId: Long): Intent? = withContext(Dispatchers.IO) {
        val rec = db.recordingDao().getRecordingById(recordingId) ?: return@withContext null
        val avoPath = rec.avoFilePath ?: return@withContext null
        val avoFile = File(avoPath)
        if (!avoFile.exists()) return@withContext null
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", avoFile)
        Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_SUBJECT, "${rec.title}.avo")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    // ---- C1 Pro BLE, Wi-Fi & USB Hardware Operations ----

    fun startBleScan() = bleManager.startScan()

    fun stopBleScan() = bleManager.stopScan()

    fun connectPen(address: String, deviceName: String = "") {
        val token = settings.value.hardwareSettings.bindToken
        bleManager.connect(address, token)
        viewModelScope.launch {
            settingsRepo.updateSettings {
                it.copy(
                    hardwareSettings = it.hardwareSettings.copy(
                        lastDeviceAddress = address,
                        lastDeviceName = deviceName.ifBlank { it.hardwareSettings.lastDeviceName }
                    )
                )
            }
        }
    }

    fun disconnectPen() = bleManager.disconnect()

    fun refreshPenStatus() = bleManager.refreshDeviceStatus()

    fun syncPenTime() {
        bleManager.syncTime()
        showToast("已下发校准时间")
    }

    fun updatePenHardwareSettings(recLed: Int, recScene: Int, recMode: Int) {
        bleManager.updatePenSettings(recLed, recScene, recMode)
        viewModelScope.launch {
            settingsRepo.updateSettings {
                it.copy(
                    hardwareSettings = it.hardwareSettings.copy(
                        recLedEnabled = recLed == 1,
                        defaultRecScene = recScene,
                        defaultRecMode = recMode
                    )
                )
            }
        }
    }

    fun downloadPenSession(session: C1ProProtocol.PenRecordingSession) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = db.recordingDao().getByPenSessionId(session.sessionId)
            if (existing != null) {
                showToast("该录音已在本地库中：${existing.title}")
                return@launch
            }

            val dir = File(app.filesDir, "recordings").apply { mkdirs() }
            val avoFile = File(dir, "pen_${session.sessionId}.avo")
            val wavFile = File(dir, "pen_${session.sessionId}.wav")

            val ok = bleManager.downloadPenSession(session, avoFile)
            if (!ok || !avoFile.exists() || avoFile.length() == 0L) {
                showToast("蓝牙下载失败，请重试或改用 USB OTG 导入")
                return@launch
            }

            val durationMs = WavFileWriter.convertAvoToWav(
                avoFile = avoFile,
                wavFile = wavFile,
                channelMode = settings.value.hardwareSettings.channelMode,
                preprocessConfig = null
            )
            val createdMs = session.sessionId.toLong() * 1000L
            val dateLabel = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(createdMs))
            db.recordingDao().insert(
                RecordingEntity(
                    penSessionId = session.sessionId,
                    title = "C1 Pro $dateLabel",
                    sourceType = "C1PRO_BLE",
                    wavFilePath = wavFile.absolutePath,
                    avoFilePath = avoFile.absolutePath,
                    createdAtMs = createdMs,
                    durationMs = durationMs,
                    status = "DONE"
                )
            )
            showToast("已同步并解码为 WAV（$dateLabel）")
        }
    }

    fun deletePenSession(sessionId: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = bleManager.deletePenSession(sessionId)
            showToast(if (ok) "已删除笔端录音 #$sessionId" else "删除失败")
        }
    }

    fun toggleWifiFastTransferServer() {
        if (wifiState.value.isServerRunning) {
            wifiServer.stopServer()
            wifiConnector.disconnectPenWifi()
        } else {
            wifiServer.startServer(settings.value.hardwareSettings.bindToken)
        }
    }

    fun resolveKnownPenSsn(): String {
        return penTelemetry.value.ssn.ifBlank { settings.value.hardwareSettings.lastKnownSsn }
    }

    fun connectPenWifiDirect(hiddenOrFuzzyMode: Boolean = false) {
        val ssn = resolveKnownPenSsn()
        val token = settings.value.hardwareSettings.bindToken
        // Pre-start server on wildcard port; once WifiNetworkSpecifier binds the network & DHCP IPv4
        // arrives, onNetworkBound rebinds TCP :8081 onto the exact Wi-Fi IPv4 interface!
        wifiServer.startServer(token, hostAddress = null)
        wifiConnector.connectDirectToPenWifi(
            ssn = ssn,
            hiddenOrFuzzyMode = hiddenOrFuzzyMode,
            onNetworkBound = { localIp ->
                wifiServer.startServer(token, hostAddress = localIp)
                if (localIp != null) {
                    showToast("已绑定笔端 Wi-Fi ($localIp:8081)，等待录音笔握手...")
                }
            }
        )
    }

    /**
     * Starts passive system Wi-Fi observation + returns Android 11+ ACTION_WIFI_ADD_NETWORKS Intent
     * (or falls back to System Wi-Fi Panel) so MIUI/HyperOS/ColorOS/OriginOS can connect via the
     * regular System Wi-Fi stack without WifiNetworkSpecifier's local-only sandbox drops!
     */
    fun prepareSystemWifiSaveAndWatch(): Intent {
        val ssn = resolveKnownPenSsn()
        val token = settings.value.hardwareSettings.bindToken
        wifiServer.startServer(token, hostAddress = null)
        wifiConnector.startPassiveSystemWifiWatch(ssn) { localIp ->
            wifiServer.startServer(token, hostAddress = localIp)
            showToast("检测到系统已连上笔端热点 (${localIp ?: "8081"})，已绑定快传通道")
        }
        return wifiConnector.buildSaveToSystemWifiIntent(ssn)
            ?: wifiConnector.buildOpenSystemWifiIntent()
    }

    fun startPassiveWifiWatchAndOpenSettings(): Intent {
        val ssn = resolveKnownPenSsn()
        val token = settings.value.hardwareSettings.bindToken
        wifiServer.startServer(token, hostAddress = null)
        wifiConnector.startPassiveSystemWifiWatch(ssn) { localIp ->
            wifiServer.startServer(token, hostAddress = localIp)
            showToast("检测到系统已连上笔端热点 (${localIp ?: "8081"})，已绑定快传通道")
        }
        return wifiConnector.buildOpenSystemWifiIntent()
    }

    fun disconnectPenWifi() {
        wifiConnector.disconnectPenWifi()
    }

    fun buildOpenSystemWifiIntent(): Intent = wifiConnector.buildOpenSystemWifiIntent()

    fun requestWifiFileList() {
        wifiServer.requestWifiFileList()
    }

    fun downloadPenSessionOverWifi(session: C1ProProtocol.PenRecordingSession) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = db.recordingDao().getByPenSessionId(session.sessionId)
            if (existing != null) {
                showToast("该录音已在本地库中：${existing.title}")
                return@launch
            }
            val dir = File(app.filesDir, "recordings").apply { mkdirs() }
            val avoFile = File(dir, "wifi_${session.sessionId}.avo")
            val wavFile = File(dir, "wifi_${session.sessionId}.wav")

            val ok = wifiServer.downloadSessionOverWifi(session, avoFile)
            if (!ok || !avoFile.exists() || avoFile.length() == 0L) {
                showToast("Wi-Fi 下载失败，请检查热点连接状态")
                return@launch
            }

            val durationMs = WavFileWriter.convertAvoToWav(
                avoFile = avoFile,
                wavFile = wavFile,
                channelMode = settings.value.hardwareSettings.channelMode,
                preprocessConfig = null
            )
            val createdMs = session.sessionId.toLong() * 1000L
            val dateLabel = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(createdMs))
            db.recordingDao().insert(
                RecordingEntity(
                    penSessionId = session.sessionId,
                    title = "Wi-Fi 快传 $dateLabel",
                    sourceType = "C1PRO_WIFI",
                    wavFilePath = wavFile.absolutePath,
                    avoFilePath = avoFile.absolutePath,
                    createdAtMs = createdMs,
                    durationMs = durationMs,
                    status = "DONE"
                )
            )
            showToast("Wi-Fi 极速拉取并解码完成（$dateLabel）")
        }
    }

    fun refreshExternalAudioInputs() {
        externalAudioManager.refreshDevices()
    }

    fun selectExternalInputDevice(deviceId: Int) {
        updateAppSettings {
            it.copy(hardwareSettings = it.hardwareSettings.copy(selectedExternalInputId = deviceId))
        }
        selectLiveSource(LiveAudioSource.EXTERNAL_MIC)
    }

    fun importFromUsbFolder(treeUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val dir = File(app.filesDir, "recordings").apply { mkdirs() }
            val imported = usbImportManager.importFolderTree(
                treeUri = treeUri,
                targetDir = dir,
                channelMode = settings.value.hardwareSettings.channelMode,
                preprocessConfig = null
            )
            for (item in imported) {
                db.recordingDao().insert(
                    RecordingEntity(
                        title = item.title,
                        sourceType = "C1PRO_USB",
                        wavFilePath = item.wavFile.absolutePath,
                        avoFilePath = item.avoFile?.absolutePath,
                        createdAtMs = System.currentTimeMillis(),
                        durationMs = item.durationMs,
                        status = "DONE"
                    )
                )
            }
            showToast(if (imported.isEmpty()) "未在该目录找到支持的音频文件 (WAV/AVO/MP3/M4A/OPUS/FLAC)" else "成功导入 ${imported.size} 条录音")
        }
    }

    fun importSingleAudioFile(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val dir = File(app.filesDir, "recordings").apply { mkdirs() }
            val item = usbImportManager.importSingleUri(
                uri = uri,
                targetDir = dir,
                channelMode = settings.value.hardwareSettings.channelMode,
                preprocessConfig = null
            )
            if (item == null) {
                showToast("导入失败，无法读取该文件")
                return@launch
            }
            db.recordingDao().insert(
                RecordingEntity(
                    title = item.title,
                    sourceType = "C1PRO_USB",
                    wavFilePath = item.wavFile.absolutePath,
                    avoFilePath = item.avoFile?.absolutePath,
                    createdAtMs = System.currentTimeMillis(),
                    durationMs = item.durationMs,
                    status = "DONE"
                )
            )
            showToast("已导入：${item.title}")
        }
    }

    // ---- Chatbox-Style Full Settings Updates ----

    fun updateAppSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            settingsRepo.updateSettings(transform)
        }
    }

    fun saveLlmProvider(provider: LlmProviderConfig, makeActive: Boolean = false) {
        updateAppSettings { cur ->
            val exists = cur.llmProviders.any { it.id == provider.id }
            val updatedList = if (exists) {
                cur.llmProviders.map { if (it.id == provider.id) provider else it }
            } else {
                cur.llmProviders + provider
            }
            cur.copy(
                llmProviders = updatedList,
                activeLlmProviderId = if (makeActive) provider.id else cur.activeLlmProviderId
            )
        }
        showToast("已保存大模型配置：${provider.name}")
    }

    fun deleteLlmProvider(providerId: String) {
        updateAppSettings { cur ->
            if (cur.llmProviders.size <= 1) return@updateAppSettings cur
            val remaining = cur.llmProviders.filterNot { it.id == providerId }
            val active = if (cur.activeLlmProviderId == providerId) remaining.first().id else cur.activeLlmProviderId
            cur.copy(llmProviders = remaining, activeLlmProviderId = active)
        }
    }

    fun testLlmProvider(provider: LlmProviderConfig, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val res = llmClient.testConnection(provider)
            val msg = res.fold(onSuccess = { it }, onFailure = { "连接失败：${it.message}" })
            onResult(msg)
        }
    }

    fun fetchLlmModels(provider: LlmProviderConfig, onResult: (Result<List<String>>) -> Unit) {
        viewModelScope.launch {
            val res = llmClient.fetchModels(provider)
            res.onSuccess { list ->
                if (list.isNotEmpty()) {
                    saveLlmProvider(provider.copy(availableModels = list))
                }
            }
            onResult(res)
        }
    }

    fun saveAsrProvider(provider: AsrProviderConfig) {
        updateAppSettings { cur ->
            val exists = cur.asrProviders.any { it.id == provider.id }
            val updated = if (exists) {
                cur.asrProviders.map { if (it.id == provider.id) provider else it }
            } else {
                cur.asrProviders + provider
            }
            cur.copy(asrProviders = updated)
        }
        showToast("已保存转写引擎：${provider.name}")
    }

    fun deleteAsrProvider(providerId: String) {
        updateAppSettings { cur ->
            if (cur.asrProviders.size <= 1) return@updateAppSettings cur
            val remaining = cur.asrProviders.filterNot { it.id == providerId }
            cur.copy(
                asrProviders = remaining,
                activeStreamingAsrId = if (cur.activeStreamingAsrId == providerId) remaining.first().id else cur.activeStreamingAsrId,
                activeBatchAsrId = if (cur.activeBatchAsrId == providerId) remaining.last().id else cur.activeBatchAsrId
            )
        }
    }

    fun savePromptTemplate(template: PromptTemplate, makeActive: Boolean = false) {
        updateAppSettings { cur ->
            val exists = cur.promptTemplates.any { it.id == template.id }
            val updated = if (exists) {
                cur.promptTemplates.map { if (it.id == template.id) template else it }
            } else {
                cur.promptTemplates + template
            }
            cur.copy(
                promptTemplates = updated,
                activeTemplateId = if (makeActive) template.id else cur.activeTemplateId
            )
        }
        showToast("已保存提示词模板：${template.name}")
    }

    fun deletePromptTemplate(templateId: String) {
        updateAppSettings { cur ->
            if (cur.promptTemplates.size <= 1) return@updateAppSettings cur
            val remaining = cur.promptTemplates.filterNot { it.id == templateId }
            cur.copy(
                promptTemplates = remaining,
                activeTemplateId = if (cur.activeTemplateId == templateId) remaining.first().id else cur.activeTemplateId
            )
        }
    }

    suspend fun exportSettingsJson(): String = settingsRepo.exportSettingsJson()

    fun importSettingsJson(rawJson: String) {
        viewModelScope.launch {
            val res = settingsRepo.importSettingsJson(rawJson)
            showToast(res.fold(onSuccess = { "配置导入成功" }, onFailure = { "配置格式错误：${it.message}" }))
        }
    }

    override fun onCleared() {
        audioPlayer.release()
        super.onCleared()
    }
}
