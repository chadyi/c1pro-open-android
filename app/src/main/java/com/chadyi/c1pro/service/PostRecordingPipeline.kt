package com.chadyi.c1pro.service

import com.chadyi.c1pro.asr.BatchAsrTranscriber
import com.chadyi.c1pro.asr.VolcengineFlashBatchTranscriber
import com.chadyi.c1pro.audio.AudioPreprocessConfig
import com.chadyi.c1pro.data.db.AppDatabase
import com.chadyi.c1pro.data.db.TranscriptSegmentEntity
import com.chadyi.c1pro.data.settings.AppSettings
import com.chadyi.c1pro.data.settings.AsrEngineType
import com.chadyi.c1pro.data.settings.SettingsRepository
import com.chadyi.c1pro.llm.HighlightPromptBuilder
import com.chadyi.c1pro.llm.LlmClient
import com.chadyi.c1pro.localmodel.LocalOfflineAsrEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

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

/**
 * Application-scoped post-recording automation and manual transcription/summary pipeline.
 * Runs cleanly even when recording stops via physical pen button or notification while app is in background,
 * and exposes unified progress states for RecordingDetailScreen and RecordingsScreen.
 */
class PostRecordingPipeline(
    private val db: AppDatabase,
    private val settingsRepository: SettingsRepository,
    private val localOfflineAsrEngine: LocalOfflineAsrEngine,
    private val llmClient: LlmClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _batchTranscribeState = MutableStateFlow(BatchTranscribeState())
    val batchTranscribeState: StateFlow<BatchTranscribeState> = _batchTranscribeState.asStateFlow()

    private val _summaryState = MutableStateFlow(SummaryGenerationState())
    val summaryState: StateFlow<SummaryGenerationState> = _summaryState.asStateFlow()

    private val _events = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var summaryJob: Job? = null

    /**
     * Triggered automatically right after a recording finishes and is persisted.
     * Executes post-recording batch transcription and/or AI summary according to [RecordingWorkflowSettings].
     */
    fun triggerPostRecordingAutomation(recordingId: Long) {
        scope.launch {
            val settings = settingsRepository.getSettings()
            val wf = settings.workflowSettings
            if (!wf.autoTranscribeAfterRecord && !wf.autoSummarizeAfterRecord) return@launch

            val rec = db.recordingDao().getRecordingById(recordingId) ?: return@launch
            if (rec.durationMs < 800L) return@launch

            var readyForSummary = true
            if (wf.autoTranscribeAfterRecord) {
                _events.tryEmit("录音已保存，正在自动转写...")
                readyForSummary = transcribeRecordingInternal(recordingId, settings)
            }

            if (readyForSummary && wf.autoSummarizeAfterRecord) {
                val segs = db.transcriptDao().getSegments(recordingId)
                val hls = db.highlightDao().getHighlights(recordingId)
                if (segs.isNotEmpty() || hls.isNotEmpty()) {
                    _events.tryEmit("正在自动生成 AI 整理...")
                    generateSummaryInternal(recordingId, templateId = null, currentSettings = settings)
                }
            }
        }
    }

    fun transcribeRecordingOffline(recordingId: Long) {
        if (_batchTranscribeState.value.isRunning) return
        scope.launch {
            val settings = settingsRepository.getSettings()
            transcribeRecordingInternal(recordingId, settings)
        }
    }

    fun generateSummary(recordingId: Long, templateId: String? = null) {
        summaryJob?.cancel()
        summaryJob = scope.launch {
            val settings = settingsRepository.getSettings()
            generateSummaryInternal(recordingId, templateId, settings)
        }
    }

    fun cancelSummaryGeneration() {
        summaryJob?.cancel()
        val recId = _summaryState.value.recordingId
        _summaryState.update { it.copy(isGenerating = false) }
        if (recId != null) {
            scope.launch {
                val rec = db.recordingDao().getRecordingById(recId)
                if (rec != null && rec.status == "SUMMARIZING") {
                    db.recordingDao().updateProgress(recId, rec.durationMs, "DONE")
                }
            }
        }
    }

    private suspend fun transcribeRecordingInternal(recordingId: Long, curSettings: AppSettings): Boolean {
        if (_batchTranscribeState.value.isRunning) return false
        val rec = db.recordingDao().getRecordingById(recordingId) ?: return false
        val wavFile = File(rec.wavFilePath)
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

        return result.fold(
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
                _events.tryEmit("离线转写完成，共 ${segments.size} 段")
                segments.isNotEmpty()
            },
            onFailure = { err ->
                db.recordingDao().updateProgress(recordingId, rec.durationMs, "DONE")
                _batchTranscribeState.value = BatchTranscribeState(
                    recordingId = recordingId,
                    isRunning = false,
                    error = err.message ?: "转写失败"
                )
                _events.tryEmit("转写失败：${err.message}")
                false
            }
        )
    }

    private suspend fun generateSummaryInternal(
        recordingId: Long,
        templateId: String?,
        currentSettings: AppSettings
    ) {
        val rec = db.recordingDao().getRecordingById(recordingId) ?: return
        val segments = db.transcriptDao().getSegments(recordingId)
        val highlights = db.highlightDao().getHighlights(recordingId)
        val provider = currentSettings.activeLlmProvider()
        val template = templateId?.let { tid ->
            currentSettings.promptTemplates.firstOrNull { it.id == tid }
        } ?: currentSettings.activeTemplate()

        if (segments.isEmpty() && highlights.isEmpty()) {
            _summaryState.value = SummaryGenerationState(
                recordingId = recordingId,
                isGenerating = false,
                error = "当前录音还没有转写文本，请先执行「转写」"
            )
            return
        }

        val userPrompt = HighlightPromptBuilder.buildUserPrompt(
            recording = rec,
            segments = segments,
            highlights = highlights,
            template = template,
            settings = currentSettings
        )

        db.recordingDao().updateProgress(recordingId, rec.durationMs, "SUMMARIZING")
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
            db.recordingDao().updateProgress(recordingId, rec.durationMs, "DONE")
            _summaryState.value = SummaryGenerationState(
                recordingId = recordingId,
                isGenerating = false,
                streamingText = finalMd
            )
            _events.tryEmit("AI 整理完成")
        } catch (e: Exception) {
            db.recordingDao().updateProgress(recordingId, rec.durationMs, "DONE")
            _summaryState.value = SummaryGenerationState(
                recordingId = recordingId,
                isGenerating = false,
                streamingText = acc.toString(),
                error = e.message ?: "生成失败"
            )
        }
    }
}
