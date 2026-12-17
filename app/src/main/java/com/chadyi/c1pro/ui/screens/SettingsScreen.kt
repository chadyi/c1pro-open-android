package com.chadyi.c1pro.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chadyi.c1pro.audio.AudioChannelMode
import com.chadyi.c1pro.data.db.SpeakerProfileEntity
import com.chadyi.c1pro.data.settings.AsrEngineType
import com.chadyi.c1pro.data.settings.AsrProviderConfig
import com.chadyi.c1pro.data.settings.LlmApiFormat
import com.chadyi.c1pro.data.settings.LlmProviderConfig
import com.chadyi.c1pro.data.settings.PromptTemplate
import com.chadyi.c1pro.localmodel.LocalModelCategory
import com.chadyi.c1pro.localmodel.ModelCatalog
import com.chadyi.c1pro.localmodel.ModelInstallStage
import com.chadyi.c1pro.ui.AppViewModel
import com.chadyi.c1pro.ui.components.GroupedNavRow
import com.chadyi.c1pro.ui.components.GroupedSection
import com.chadyi.c1pro.ui.components.GroupedSwitchRow
import com.chadyi.c1pro.ui.components.InsetDivider
import com.chadyi.c1pro.ui.components.PillTag
import com.chadyi.c1pro.ui.components.SegmentedPillBar
import com.chadyi.c1pro.ui.theme.AppColors
import kotlinx.coroutines.launch
import java.util.UUID

private enum class SettingsPage(val title: String) {
    HOME("设置"),
    LLM("大模型供应商"),
    ASR("语音转写引擎"),
    MODELS("离线模型下载中心"),
    PROMPTS("提示词与纪要模板"),
    HIGHLIGHTS("重点标记与物理热键"),
    SPEAKERS("说话人档案与声纹"),
    HARDWARE("硬件偏好、音频增益与备份")
}

@Composable
fun SettingsScreen(viewModel: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val speakers by viewModel.speakerProfiles.collectAsStateWithLifecycle()
    val modelStatuses by viewModel.modelStatuses.collectAsStateWithLifecycle()
    val enrollingName by viewModel.enrollingSpeakerName.collectAsStateWithLifecycle()
    val enrollCountdown by viewModel.enrollCountdownSec.collectAsStateWithLifecycle()

    var currentPageName by rememberSaveable { mutableStateOf(SettingsPage.HOME.name) }
    val currentPage = SettingsPage.valueOf(currentPageName)

    BackHandler(enabled = currentPage != SettingsPage.HOME) {
        currentPageName = SettingsPage.HOME.name
    }

    var editingLlm by remember { mutableStateOf<LlmProviderConfig?>(null) }
    var editingAsr by remember { mutableStateOf<AsrProviderConfig?>(null) }
    var editingTemplate by remember { mutableStateOf<PromptTemplate?>(null) }
    var editingSpeaker by remember { mutableStateOf<SpeakerProfileEntity?>(null) }
    var showSystemPromptDialog by remember { mutableStateOf(false) }
    var showImportJsonDialog by remember { mutableStateOf(false) }
    var importJsonInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background)
    ) {
        if (currentPage != SettingsPage.HOME) {
            SubPageTopBar(
                title = currentPage.title,
                onBack = { currentPageName = SettingsPage.HOME.name },
                actionText = when (currentPage) {
                    SettingsPage.LLM -> "新增"
                    SettingsPage.ASR -> "新增"
                    SettingsPage.PROMPTS -> "新建"
                    SettingsPage.SPEAKERS -> "添加"
                    else -> null
                },
                onAction = {
                    when (currentPage) {
                        SettingsPage.LLM -> editingLlm = LlmProviderConfig(
                            id = "llm_${UUID.randomUUID().toString().take(8)}",
                            name = "新自定义大模型",
                            format = LlmApiFormat.OPENAI_COMPATIBLE,
                            baseUrl = "https://api.openai.com/v1",
                            model = "gpt-4o-mini"
                        )
                        SettingsPage.ASR -> editingAsr = AsrProviderConfig(
                            id = "asr_${UUID.randomUUID().toString().take(8)}",
                            name = "自定义转写接口",
                            engineType = AsrEngineType.OPENAI_CHUNK_STREAMING,
                            endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
                            model = "whisper-1"
                        )
                        SettingsPage.PROMPTS -> editingTemplate = PromptTemplate(
                            id = "tpl_${UUID.randomUUID().toString().take(8)}",
                            name = "自定义模板",
                            promptBody = "{{highlight_instruction}}\n\n【重点】\n{{highlights}}\n\n【全文】\n{{transcript}}"
                        )
                        SettingsPage.SPEAKERS -> editingSpeaker = SpeakerProfileEntity(name = "", roleOrNotes = "")
                        else -> Unit
                    }
                }
            )
        }

        when (currentPage) {
            // ---- CLEAN ROOT SETTINGS HUB (Orca / Chatbox / iOS Style) ----
            SettingsPage.HOME -> {
                val installedModelsCount = modelStatuses.values.count { it.stage == ModelInstallStage.INSTALLED }
                val enrolledVpCount = speakers.count { it.embeddingBlob != null && it.embeddingBlob.isNotEmpty() }
                val activeLlm = settings.activeLlmProvider()

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    item {
                        Text("设置", style = MaterialTheme.typography.headlineSmall)
                    }

                    item {
                        GroupedSection(title = "模型与转写引擎") {
                            GroupedNavRow(
                                icon = Icons.Outlined.AutoAwesome,
                                title = "大模型供应商",
                                subtitle = "${activeLlm.name} · ${activeLlm.model}",
                                badgeColor = if (activeLlm.apiKey.isNotBlank()) AppColors.SuccessGreen else AppColors.HighlightAmber,
                                onClick = { currentPageName = SettingsPage.LLM.name }
                            )
                            InsetDivider()
                            val wf = settings.workflowSettings
                            val asrModeLabel = when {
                                wf.realtimeAsrEnabled && wf.autoSummarizeAfterRecord -> "实时+自动整理"
                                wf.realtimeAsrEnabled -> "实时转写"
                                wf.autoTranscribeAfterRecord && wf.autoSummarizeAfterRecord -> "录后转写+整理"
                                wf.autoTranscribeAfterRecord -> "录后转写"
                                else -> "仅录音"
                            }
                            GroupedNavRow(
                                icon = Icons.Outlined.GraphicEq,
                                title = "语音转写引擎",
                                valueText = asrModeLabel,
                                onClick = { currentPageName = SettingsPage.ASR.name }
                            )
                            InsetDivider()
                            GroupedNavRow(
                                icon = Icons.Outlined.CloudDownload,
                                title = "离线模型下载中心",
                                subtitle = "SenseVoice / Paraformer / Parakeet / Whisper / CAM++",
                                valueText = "已装 $installedModelsCount 个",
                                onClick = { currentPageName = SettingsPage.MODELS.name }
                            )
                            InsetDivider()
                            GroupedNavRow(
                                icon = Icons.Outlined.Tune,
                                title = "提示词与纪要模板",
                                subtitle = settings.activeTemplate().name,
                                valueText = "${settings.promptTemplates.size} 套",
                                onClick = { currentPageName = SettingsPage.PROMPTS.name }
                            )
                        }
                    }

                    item {
                        val hlSummary = buildList {
                            if (settings.highlightSettings.volumeKeyEnabled) add("音量键")
                            if (settings.highlightSettings.doubleTapPenEnabled) add("轻敲笔身")
                        }.joinToString(" + ").ifEmpty { "仅手动" }

                        GroupedSection(title = "打点、声纹与硬件") {
                            GroupedNavRow(
                                icon = Icons.Outlined.BookmarkBorder,
                                title = "重点标记与物理热键",
                                subtitle = "窗口 -${settings.highlightSettings.contextBeforeSec}s ~ +${settings.highlightSettings.contextAfterSec}s",
                                valueText = hlSummary,
                                onClick = { currentPageName = SettingsPage.HIGHLIGHTS.name }
                            )
                            InsetDivider()
                            GroupedNavRow(
                                icon = Icons.Outlined.RecordVoiceOver,
                                title = "说话人档案与本地声纹",
                                subtitle = if (settings.speakerSettings.localVoiceprintEnabled) "本地 CAM++ 声纹已开启" else "云端说话人模式",
                                valueText = "$enrolledVpCount/${speakers.size} 已录",
                                onClick = { currentPageName = SettingsPage.SPEAKERS.name }
                            )
                            InsetDivider()
                            GroupedNavRow(
                                icon = Icons.Outlined.Memory,
                                title = "硬件偏好、音频增益与备份",
                                subtitle = "AGC 音量放大、VAD 灵敏度、双麦声道、配置 JSON",
                                valueText = if (settings.audioPreprocessSettings.agcEnabled) "+${settings.audioPreprocessSettings.fixedGainDb.toInt()}dB" else "原声",
                                onClick = { currentPageName = SettingsPage.HARDWARE.name }
                            )
                        }
                    }
                }
            }

            // ---- SUB-PAGE: LLM PROVIDERS ----
            SettingsPage.LLM -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item {
                        GroupedSection(
                            title = "选择当前总结大模型（点右侧图标编辑 API Key 与参数）",
                            footer = "所有供应商均支持自填 API Key、Base URL、自定义模型 ID、拉取模型、测速与 Temperature/Top-P/Headers 配置。"
                        ) {
                            settings.llmProviders.forEachIndexed { idx, provider ->
                                if (idx > 0) InsetDivider()
                                val isActive = provider.id == settings.activeLlmProviderId
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            viewModel.updateAppSettings { it.copy(activeLlmProviderId = provider.id) }
                                        }
                                        .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = isActive,
                                        onClick = { viewModel.updateAppSettings { it.copy(activeLlmProviderId = provider.id) } }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(provider.name, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = "${provider.model} · ${if (provider.apiKey.isBlank()) "未填 Key" else "已填 Key"}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (provider.apiKey.isBlank()) AppColors.HighlightAmber else AppColors.TextSecondary
                                        )
                                    }
                                    IconButton(onClick = { editingLlm = provider }) {
                                        Icon(Icons.Outlined.Edit, contentDescription = "编辑", modifier = Modifier.size(18.dp), tint = AppColors.Ink)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ---- SUB-PAGE: ASR ENGINES ----
            SettingsPage.ASR -> {
                val wf = settings.workflowSettings
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item {
                        GroupedSection(title = "录音与转写流程") {
                            GroupedSwitchRow(
                                title = "录音中实时流式转写",
                                checked = wf.realtimeAsrEnabled,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(workflowSettings = it.workflowSettings.copy(realtimeAsrEnabled = v))
                                    }
                                }
                            )
                            InsetDivider()
                            GroupedSwitchRow(
                                title = "录音结束后自动转写",
                                checked = wf.autoTranscribeAfterRecord,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(workflowSettings = it.workflowSettings.copy(autoTranscribeAfterRecord = v))
                                    }
                                }
                            )
                            InsetDivider()
                            GroupedSwitchRow(
                                title = "转写完成后自动 AI 整理",
                                checked = wf.autoSummarizeAfterRecord,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(workflowSettings = it.workflowSettings.copy(autoSummarizeAfterRecord = v))
                                    }
                                }
                            )
                        }
                    }

                    item {
                        GroupedSection(title = "流式实时引擎 & 离线批量引擎") {
                            settings.asrProviders.forEachIndexed { idx, asr ->
                                if (idx > 0) InsetDivider()
                                val isStream = asr.id == settings.activeStreamingAsrId
                                val isBatch = asr.id == settings.activeBatchAsrId
                                val isVolc = asr.engineType == AsrEngineType.VOLCENGINE_BIGMODEL_STREAMING ||
                                    asr.engineType == AsrEngineType.VOLCENGINE_FLASH_BATCH
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(asr.name, style = MaterialTheme.typography.titleSmall)
                                            val keyHint = when {
                                                asr.engineType == AsrEngineType.LOCAL_SHERPA_OFFLINE -> "免 Key · 使用已下载本地模型"
                                                asr.apiKey.isBlank() -> if (isVolc) "未填 App ID / Access Token" else "未填 Key"
                                                isVolc && asr.appId.isNotBlank() -> "已填 App ID + Token · ${asr.model}"
                                                else -> "已填 Key · ${asr.model}"
                                            }
                                            val isMissingKey = keyHint.startsWith("未填")
                                            Text(
                                                text = keyHint,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (isMissingKey) AppColors.HighlightAmber else AppColors.TextSecondary
                                            )
                                        }
                                        IconButton(onClick = { editingAsr = asr }) {
                                            Icon(Icons.Outlined.Edit, contentDescription = "编辑", modifier = Modifier.size(18.dp), tint = AppColors.Ink)
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PillTag(
                                            text = if (isStream) "实时流式使用中" else "设为实时流式",
                                            bgColor = if (isStream) AppColors.Ink else AppColors.SurfaceMuted,
                                            textColor = if (isStream) Color.White else AppColors.TextSecondary,
                                            onClick = { viewModel.updateAppSettings { it.copy(activeStreamingAsrId = asr.id) } }
                                        )
                                        if (asr.engineType == AsrEngineType.LOCAL_SHERPA_OFFLINE ||
                                            asr.engineType == AsrEngineType.VOLCENGINE_FLASH_BATCH ||
                                            asr.engineType == AsrEngineType.OPENAI_CHUNK_STREAMING ||
                                            asr.engineType == AsrEngineType.CUSTOM_OPENAI_BATCH
                                        ) {
                                            PillTag(
                                                text = if (isBatch) "离线文件使用中" else "设为离线文件",
                                                bgColor = if (isBatch) AppColors.LinkBlue else AppColors.SurfaceMuted,
                                                textColor = if (isBatch) Color.White else AppColors.TextSecondary,
                                                onClick = { viewModel.updateAppSettings { it.copy(activeBatchAsrId = asr.id) } }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ---- SUB-PAGE: ON-DEMAND OFFLINE MODELS ----
            SettingsPage.MODELS -> {
                val lm = settings.localModelSettings
                var mirrorInput by remember(lm.downloadMirrorPrefix) { mutableStateOf(lm.downloadMirrorPrefix) }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        GroupedSection(title = "下载加速源（模型按需下载，不预装进 APK）") {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SegmentedPillBar(
                                    options = listOf("国内加速 (gh-proxy)", "GitHub 直连"),
                                    selectedIndex = if (lm.downloadMirrorPrefix.isNotBlank()) 0 else 1,
                                    onSelected = { idx ->
                                        val prefix = if (idx == 0) "https://gh-proxy.org/" else ""
                                        mirrorInput = prefix
                                        viewModel.updateAppSettings {
                                            it.copy(localModelSettings = it.localModelSettings.copy(downloadMirrorPrefix = prefix))
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = mirrorInput,
                                    onValueChange = { mirrorInput = it },
                                    label = { Text("自定义镜像前缀（留空直连）") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                TextButton(
                                    onClick = {
                                        viewModel.updateAppSettings {
                                            it.copy(localModelSettings = it.localModelSettings.copy(downloadMirrorPrefix = mirrorInput.trim()))
                                        }
                                    }
                                ) { Text("保存自定义镜像") }
                            }
                        }
                    }

                    listOf(
                        LocalModelCategory.VAD to "1. 语音断句 VAD（推荐首装，<1MB）",
                        LocalModelCategory.OFFLINE_ASR to "2. 离线语音识别（Spokenly 同款 + 中文精选）",
                        LocalModelCategory.VOICEPRINT to "3. 本地声纹识别（3D-Speaker）"
                    ).forEach { (cat, sectionTitle) ->
                        item {
                            GroupedSection(title = sectionTitle) {
                                val models = ModelCatalog.allModels.filter { it.category == cat }
                                models.forEachIndexed { idx, spec ->
                                    if (idx > 0) InsetDivider()
                                    val st = modelStatuses[spec.id]
                                    val stage = st?.stage ?: ModelInstallStage.NOT_INSTALLED
                                    val isActiveAsr = cat == LocalModelCategory.OFFLINE_ASR && lm.activeOfflineAsrModelId == spec.id
                                    val isActiveVp = cat == LocalModelCategory.VOICEPRINT && lm.activeVoiceprintModelId == spec.id

                                    Column(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(spec.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                            if (spec.recommended) {
                                                PillTag("推荐", AppColors.LinkBlueBg, AppColors.LinkBlue)
                                            }
                                            Text("${spec.sizeMb}MB", style = MaterialTheme.typography.labelSmall, color = AppColors.TextTertiary)
                                        }

                                        when (stage) {
                                            ModelInstallStage.DOWNLOADING, ModelInstallStage.EXTRACTING -> {
                                                val pct = ((st?.progress ?: 0f) * 100).toInt()
                                                val label = if (stage == ModelInstallStage.EXTRACTING) "正在解压模型..." else "下载中 $pct%"
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(label, style = MaterialTheme.typography.labelMedium, color = AppColors.LinkBlue)
                                                    TextButton(onClick = { viewModel.cancelLocalModelDownload(spec.id) }) {
                                                        Text("取消", color = AppColors.DangerRed)
                                                    }
                                                }
                                                LinearProgressIndicator(
                                                    progress = { (st?.progress ?: 0f).coerceIn(0f, 1f) },
                                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                                                    color = AppColors.Ink
                                                )
                                            }

                                            ModelInstallStage.INSTALLED -> {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    PillTag("已下载", AppColors.SuccessGreenBg, AppColors.SuccessGreen)
                                                    Spacer(Modifier.weight(1f))
                                                    if (cat == LocalModelCategory.OFFLINE_ASR) {
                                                        PillTag(
                                                            text = if (isActiveAsr) "当前使用中" else "启用此模型",
                                                            bgColor = if (isActiveAsr) AppColors.Ink else AppColors.SurfaceMuted,
                                                            textColor = if (isActiveAsr) Color.White else AppColors.Ink,
                                                            onClick = {
                                                                viewModel.updateAppSettings {
                                                                    it.copy(
                                                                        localModelSettings = it.localModelSettings.copy(activeOfflineAsrModelId = spec.id),
                                                                        activeStreamingAsrId = "local_sherpa_offline",
                                                                        activeBatchAsrId = "local_sherpa_offline"
                                                                    )
                                                                }
                                                            }
                                                        )
                                                    } else if (cat == LocalModelCategory.VOICEPRINT) {
                                                        PillTag(
                                                            text = if (isActiveVp) "声纹使用中" else "启用此声纹",
                                                            bgColor = if (isActiveVp) AppColors.Ink else AppColors.SurfaceMuted,
                                                            textColor = if (isActiveVp) Color.White else AppColors.Ink,
                                                            onClick = {
                                                                viewModel.updateAppSettings {
                                                                    it.copy(
                                                                        localModelSettings = it.localModelSettings.copy(activeVoiceprintModelId = spec.id),
                                                                        speakerSettings = it.speakerSettings.copy(localVoiceprintEnabled = true)
                                                                    )
                                                                }
                                                            }
                                                        )
                                                    }
                                                    IconButton(onClick = { viewModel.deleteLocalModel(spec.id) }, modifier = Modifier.size(30.dp)) {
                                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(17.dp), tint = AppColors.TextTertiary)
                                                    }
                                                }
                                            }

                                            ModelInstallStage.NOT_INSTALLED, ModelInstallStage.ERROR -> {
                                                if (stage == ModelInstallStage.ERROR && !st?.errorMessage.isNullOrBlank()) {
                                                    Text(st!!.errorMessage!!, style = MaterialTheme.typography.bodySmall, color = AppColors.DangerRed)
                                                }
                                                Surface(
                                                    onClick = { viewModel.downloadLocalModel(spec.id) },
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = AppColors.Ink
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                    ) {
                                                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                                                        Text(
                                                            text = if (stage == ModelInstallStage.ERROR) "重试下载" else "下载模型",
                                                            style = MaterialTheme.typography.labelMedium,
                                                            color = Color.White
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ---- SUB-PAGE: PROMPTS & TEMPLATES ----
            SettingsPage.PROMPTS -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        GroupedSection(title = "全局基础提示词") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showSystemPromptDialog = true }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("System Prompt 与重点加权指令", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp), tint = AppColors.Ink)
                            }
                        }
                    }
                    item {
                        GroupedSection(title = "总结模板列表") {
                            settings.promptTemplates.forEachIndexed { idx, tpl ->
                                if (idx > 0) InsetDivider()
                                val isDefault = tpl.id == settings.activeTemplateId
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { viewModel.updateAppSettings { it.copy(activeTemplateId = tpl.id) } }
                                        .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = isDefault,
                                        onClick = { viewModel.updateAppSettings { it.copy(activeTemplateId = tpl.id) } }
                                    )
                                    Text(tpl.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    IconButton(onClick = { editingTemplate = tpl }) {
                                        Icon(Icons.Outlined.Edit, contentDescription = "编辑", modifier = Modifier.size(18.dp), tint = AppColors.Ink)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ---- SUB-PAGE: HIGHLIGHTS & PHYSICAL TRIGGERS ----
            SettingsPage.HIGHLIGHTS -> {
                val hl = settings.highlightSettings
                var tagsInput by remember(hl.quickTags) { mutableStateOf(hl.quickTags.joinToString(", ")) }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        GroupedSection(
                            title = "实体盲按打点方式",
                            footer = "说明：搜狗 C1 Pro 固件在录音期间屏蔽机身按键 BLE 上报；开启「轻敲录音笔两下」可通过双麦音频流检测轻敲机身动作直接打点。"
                        ) {
                            GroupedSwitchRow(
                                title = "手机音量键盲标重点（三重捕获）",
                                subtitle = "亮屏、息屏、后台及国产 ROM 下按手机音量键即震动打点并自动还原音量",
                                checked = hl.volumeKeyEnabled,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings { it.copy(highlightSettings = it.highlightSettings.copy(volumeKeyEnabled = v)) }
                                }
                            )
                            InsetDivider()
                            GroupedSwitchRow(
                                title = "轻敲录音笔两下打重点（声学检测）",
                                subtitle = "录音期间手指轻敲 C1 Pro 机身两下（笃笃）自动打上重点时间戳",
                                checked = hl.doubleTapPenEnabled,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings { it.copy(highlightSettings = it.highlightSettings.copy(doubleTapPenEnabled = v)) }
                                }
                            )
                            if (hl.doubleTapPenEnabled) {
                                InsetDivider()
                                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                    Text(
                                        text = "轻敲灵敏度：${(hl.doubleTapSensitivity * 100).toInt()}%",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Slider(
                                        value = hl.doubleTapSensitivity,
                                        onValueChange = { v ->
                                            viewModel.updateAppSettings {
                                                it.copy(highlightSettings = it.highlightSettings.copy(doubleTapSensitivity = v))
                                            }
                                        },
                                        valueRange = 0.25f..0.95f,
                                        colors = SliderDefaults.colors(thumbColor = AppColors.Ink, activeTrackColor = AppColors.Ink)
                                    )
                                }
                            }
                            InsetDivider()
                            GroupedSwitchRow(
                                title = "打点震动反馈",
                                subtitle = "每次成功标记重点时短震确认",
                                checked = hl.hapticFeedback,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings { it.copy(highlightSettings = it.highlightSettings.copy(hapticFeedback = v)) }
                                }
                            )
                        }
                    }

                    item {
                        GroupedSection(title = "重点上下文截取与快捷标签") {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("标记前向截取：${hl.contextBeforeSec} 秒", style = MaterialTheme.typography.bodyMedium)
                                Slider(
                                    value = hl.contextBeforeSec.toFloat(),
                                    onValueChange = { v ->
                                        viewModel.updateAppSettings {
                                            it.copy(highlightSettings = it.highlightSettings.copy(contextBeforeSec = v.toInt()))
                                        }
                                    },
                                    valueRange = 5f..60f,
                                    colors = SliderDefaults.colors(thumbColor = AppColors.Ink, activeTrackColor = AppColors.Ink)
                                )
                                Text("标记后向截取：${hl.contextAfterSec} 秒", style = MaterialTheme.typography.bodyMedium)
                                Slider(
                                    value = hl.contextAfterSec.toFloat(),
                                    onValueChange = { v ->
                                        viewModel.updateAppSettings {
                                            it.copy(highlightSettings = it.highlightSettings.copy(contextAfterSec = v.toInt()))
                                        }
                                    },
                                    valueRange = 10f..90f,
                                    colors = SliderDefaults.colors(thumbColor = AppColors.Ink, activeTrackColor = AppColors.Ink)
                                )
                                OutlinedTextField(
                                    value = tagsInput,
                                    onValueChange = { tagsInput = it },
                                    label = { Text("快捷重点标签（逗号分隔）") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        val parsed = tagsInput.split(",", "，").map { it.trim() }.filter { it.isNotEmpty() }
                                        if (parsed.isNotEmpty()) {
                                            viewModel.updateAppSettings {
                                                it.copy(highlightSettings = it.highlightSettings.copy(quickTags = parsed))
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Ink)
                                ) { Text("保存快捷标签") }
                            }
                        }
                    }
                }
            }

            // ---- SUB-PAGE: SPEAKER VOICEPRINTS ----
            SettingsPage.SPEAKERS -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        GroupedSection(title = "声纹识别开关与阈值") {
                            GroupedSwitchRow(
                                title = "本地声纹识别 (CAM++ / ERes2NetV2)",
                                subtitle = "离线识别具名说话人，并对未知说话人自动余弦聚类",
                                checked = settings.speakerSettings.localVoiceprintEnabled,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(speakerSettings = it.speakerSettings.copy(localVoiceprintEnabled = v))
                                    }
                                }
                            )
                            InsetDivider()
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Text(
                                    text = "匹配相似度阈值：${"%.2f".format(settings.speakerSettings.voiceprintSimilarityThreshold)}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Slider(
                                    value = settings.speakerSettings.voiceprintSimilarityThreshold,
                                    onValueChange = { v ->
                                        viewModel.updateAppSettings {
                                            it.copy(speakerSettings = it.speakerSettings.copy(voiceprintSimilarityThreshold = v))
                                        }
                                    },
                                    valueRange = 0.40f..0.85f,
                                    colors = SliderDefaults.colors(thumbColor = AppColors.Ink, activeTrackColor = AppColors.Ink)
                                )
                            }
                            InsetDivider()
                            GroupedSwitchRow(
                                title = "云端转写开启说话人区分",
                                subtitle = "阿里云 Paraformer / Deepgram 返回说话人标签",
                                checked = settings.speakerSettings.enableCloudDiarization,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(speakerSettings = it.speakerSettings.copy(enableCloudDiarization = v))
                                    }
                                }
                            )
                        }
                    }

                    item {
                        GroupedSection(
                            title = "已建说话人档案（${speakers.size} 位）",
                            footer = "提示：点击右上角「添加」新建人名，再点「录声纹」读 5 秒即可；也可在历史录音的转写页选一句直接录入。"
                        ) {
                            if (speakers.isEmpty()) {
                                Text(
                                    text = "暂无说话人档案，点击右上角「添加」开始建立。",
                                    modifier = Modifier.padding(16.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AppColors.TextTertiary
                                )
                            } else {
                                speakers.forEachIndexed { idx, spk ->
                                    if (idx > 0) InsetDivider()
                                    val hasVp = spk.embeddingBlob != null && spk.embeddingBlob.isNotEmpty()
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(spk.name, style = MaterialTheme.typography.titleSmall)
                                            Text(
                                                text = listOfNotNull(
                                                    spk.roleOrNotes.takeIf { it.isNotBlank() },
                                                    if (hasVp) "本地声纹已录入" else "尚未录入声纹"
                                                ).joinToString(" · "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (hasVp) AppColors.SuccessGreen else AppColors.TextTertiary
                                            )
                                        }
                                        Surface(
                                            onClick = { viewModel.enrollSpeakerFromMic(spk) },
                                            shape = RoundedCornerShape(999.dp),
                                            color = AppColors.SurfaceMuted
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppColors.Ink)
                                                Text("录声纹", style = MaterialTheme.typography.labelSmall, color = AppColors.Ink)
                                            }
                                        }
                                        IconButton(onClick = { editingSpeaker = spk }, modifier = Modifier.size(34.dp)) {
                                            Icon(Icons.Outlined.Edit, contentDescription = "编辑", modifier = Modifier.size(17.dp), tint = AppColors.TextSecondary)
                                        }
                                        IconButton(onClick = { viewModel.deleteSpeakerProfile(spk) }, modifier = Modifier.size(34.dp)) {
                                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(17.dp), tint = AppColors.TextTertiary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ---- SUB-PAGE: HARDWARE, AUDIO PREPROCESS & BACKUP ----
            SettingsPage.HARDWARE -> {
                val hw = settings.hardwareSettings
                val pre = settings.audioPreprocessSettings
                var tokenInput by remember(hw.bindToken) { mutableStateOf(hw.bindToken) }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        GroupedSection(
                            title = "音频预处理与增益（针对 C1 Pro 低音量优化）",
                            footer = "C1 Pro 硬件为保留大动态余量，原始双麦录音偏轻（约 -55~-70 dBFS），搜狗官方 App 也是在手机端叠加 AGC 后再送转写。开启后正常说话即可清晰拾音，无需大声喊叫。"
                        ) {
                            GroupedSwitchRow(
                                title = "AGC 智能自动增益 + 防爆音限幅",
                                subtitle = "自动将轻声人声平稳提升至最佳识别响度，安静时不盲目放大底噪",
                                checked = pre.agcEnabled,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(audioPreprocessSettings = it.audioPreprocessSettings.copy(agcEnabled = v))
                                    }
                                }
                            )
                            InsetDivider()
                            GroupedSwitchRow(
                                title = "85Hz 低频高通降噪滤波",
                                subtitle = "滤除空调低频嗡鸣、桌面震动与衣物摩擦闷响",
                                checked = pre.highPassEnabled,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(audioPreprocessSettings = it.audioPreprocessSettings.copy(highPassEnabled = v))
                                    }
                                }
                            )
                            InsetDivider()
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "转写基础增益：+${pre.fixedGainDb.toInt()} dB",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AppColors.Ink
                                )
                                Slider(
                                    value = pre.fixedGainDb,
                                    onValueChange = { v ->
                                        viewModel.updateAppSettings {
                                            it.copy(audioPreprocessSettings = it.audioPreprocessSettings.copy(fixedGainDb = v))
                                        }
                                    },
                                    valueRange = 0f..24f,
                                    colors = SliderDefaults.colors(thumbColor = AppColors.Ink, activeTrackColor = AppColors.Ink)
                                )
                                Text(
                                    text = "AGC 动态增益上限：+${pre.maxAgcGainDb.toInt()} dB",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AppColors.Ink
                                )
                                Slider(
                                    value = pre.maxAgcGainDb,
                                    onValueChange = { v ->
                                        viewModel.updateAppSettings {
                                            it.copy(audioPreprocessSettings = it.audioPreprocessSettings.copy(maxAgcGainDb = v))
                                        }
                                    },
                                    valueRange = 0f..30f,
                                    colors = SliderDefaults.colors(thumbColor = AppColors.Ink, activeTrackColor = AppColors.Ink)
                                )
                                Text(
                                    text = "离线 VAD 阈值：${"%.2f".format(pre.vadThreshold)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AppColors.Ink
                                )
                                Slider(
                                    value = pre.vadThreshold,
                                    onValueChange = { v ->
                                        viewModel.updateAppSettings {
                                            it.copy(audioPreprocessSettings = it.audioPreprocessSettings.copy(vadThreshold = v))
                                        }
                                    },
                                    valueRange = 0.12f..0.60f,
                                    colors = SliderDefaults.colors(thumbColor = AppColors.Ink, activeTrackColor = AppColors.Ink)
                                )
                            }
                        }
                    }

                    item {
                        val canOverlay = Settings.canDrawOverlays(context)
                        GroupedSection(
                            title = "录音笔按键自动拉起与后台保活",
                            footer = "Android 10+ 限制后台直接弹出页面：若希望在手机桌面/其他 App 或息屏状态下按下录音笔按键时自动拉起录音页，请开启「蓝牙后台保活」并点击下方授予「显示在其他应用上层」权限（小米/OPPO/vivo 请同时在系统应用信息中允许「后台弹出界面」）。"
                        ) {
                            GroupedSwitchRow(
                                title = "跟随机身录音键自动开录与停录",
                                subtitle = "在录音笔上按录音键时，手机自动接入蓝牙音频流并同步实时转写",
                                checked = hw.autoFollowPenRecordKey,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(hardwareSettings = it.hardwareSettings.copy(autoFollowPenRecordKey = v))
                                    }
                                }
                            )
                            InsetDivider()
                            GroupedSwitchRow(
                                title = "笔端开录时自动拉起手机录音界面",
                                subtitle = "切回录音页并推送强提醒通知；授予悬浮窗权限后支持从后台直接弹出",
                                checked = hw.autoLaunchRecordUiOnPenKey,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(hardwareSettings = it.hardwareSettings.copy(autoLaunchRecordUiOnPenKey = v))
                                    }
                                }
                            )
                            InsetDivider()
                            GroupedSwitchRow(
                                title = "蓝牙后台待机保活（监听机身按键）",
                                subtitle = "蓝牙已连接时常驻低功耗前台通知，避免切后台或息屏后被系统杀进程",
                                checked = hw.bleKeepAliveEnabled,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(hardwareSettings = it.hardwareSettings.copy(bleKeepAliveEnabled = v))
                                    }
                                }
                            )
                            InsetDivider()
                            GroupedSwitchRow(
                                title = "笔端开 Wi-Fi 时自动寻找并直连热点",
                                subtitle = "短按录音笔电源键开启 Wi-Fi 后，自动启动快传并发起系统寻网直连",
                                checked = hw.autoConnectPenWifiOnInd,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(hardwareSettings = it.hardwareSettings.copy(autoConnectPenWifiOnInd = v))
                                    }
                                }
                            )
                            InsetDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        try {
                                            val intent = Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}")
                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            context.startActivity(intent)
                                        } catch (_: Exception) {
                                        }
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "后台拉起 / 显示在其他应用上层权限",
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.weight(1f)
                                )
                                PillTag(
                                    text = if (canOverlay) "已授权" else "去开启",
                                    bgColor = if (canOverlay) AppColors.SuccessGreenBg else AppColors.HighlightAmberBg,
                                    textColor = if (canOverlay) AppColors.SuccessGreen else AppColors.HighlightAmber
                                )
                            }
                        }
                    }

                    item {
                        GroupedSection(title = "C1 Pro 连接与双麦声道") {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = tokenInput,
                                    onValueChange = { tokenInput = it },
                                    label = { Text("本地绑定 Token（16 位 ASCII）") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        viewModel.updateAppSettings {
                                            it.copy(hardwareSettings = it.hardwareSettings.copy(bindToken = tokenInput.trim()))
                                        }
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Ink)
                                ) { Text("更新绑定 Token") }

                                Text("双麦 Opus 解码声道", style = MaterialTheme.typography.bodyMedium, color = AppColors.Ink)
                                SegmentedPillBar(
                                    options = listOf("立体声混音", "仅左麦", "仅右麦"),
                                    selectedIndex = when (hw.channelMode) {
                                        AudioChannelMode.STEREO_MIX -> 0
                                        AudioChannelMode.LEFT_ONLY -> 1
                                        AudioChannelMode.RIGHT_ONLY -> 2
                                    },
                                    onSelected = { idx ->
                                        val mode = when (idx) {
                                            1 -> AudioChannelMode.LEFT_ONLY
                                            2 -> AudioChannelMode.RIGHT_ONLY
                                            else -> AudioChannelMode.STEREO_MIX
                                        }
                                        viewModel.updateAppSettings {
                                            it.copy(hardwareSettings = it.hardwareSettings.copy(channelMode = mode))
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            InsetDivider()
                            GroupedSwitchRow(
                                title = "实时录完后自动删除笔端副本",
                                subtitle = "默认关闭，保留笔内双轨 WAV/AVO 作为硬件备份",
                                checked = hw.deletePenCopyAfterLiveRecord,
                                onCheckedChange = { v ->
                                    viewModel.updateAppSettings {
                                        it.copy(hardwareSettings = it.hardwareSettings.copy(deletePenCopyAfterLiveRecord = v))
                                    }
                                }
                            )
                        }
                    }

                    item {
                        GroupedSection(title = "全量配置 JSON 备份与迁移") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val raw = viewModel.exportSettingsJson()
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("C1ProSettingsJson", raw))
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Ink)
                                ) { Text("复制配置 JSON") }

                                OutlinedButton(
                                    onClick = {
                                        importJsonInput = ""
                                        showImportJsonDialog = true
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(999.dp)
                                ) { Text("导入配置 JSON") }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- Modal Editors ----
    editingLlm?.let { llm ->
        LlmProviderEditorDialog(
            initial = llm,
            canDelete = settings.llmProviders.size > 1,
            viewModel = viewModel,
            onDismiss = { editingLlm = null },
            onSave = { updated ->
                viewModel.saveLlmProvider(updated)
                editingLlm = null
            },
            onDelete = {
                viewModel.deleteLlmProvider(llm.id)
                editingLlm = null
            }
        )
    }

    editingAsr?.let { asr ->
        AsrProviderEditorDialog(
            initial = asr,
            canDelete = settings.asrProviders.size > 1,
            onDismiss = { editingAsr = null },
            onSave = { updated ->
                viewModel.saveAsrProvider(updated)
                editingAsr = null
            },
            onDelete = {
                viewModel.deleteAsrProvider(asr.id)
                editingAsr = null
            }
        )
    }

    editingTemplate?.let { tpl ->
        PromptTemplateEditorDialog(
            initial = tpl,
            canDelete = settings.promptTemplates.size > 1,
            onDismiss = { editingTemplate = null },
            onSave = { updated ->
                viewModel.savePromptTemplate(updated)
                editingTemplate = null
            },
            onDelete = {
                viewModel.deletePromptTemplate(tpl.id)
                editingTemplate = null
            }
        )
    }

    if (showSystemPromptDialog) {
        var sysPrompt by remember { mutableStateOf(settings.globalSystemPrompt) }
        var hlInstruction by remember { mutableStateOf(settings.highlightPriorityInstruction) }
        AlertDialog(
            onDismissRequest = { showSystemPromptDialog = false },
            title = { Text("全局提示词与重点加权规则") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(value = sysPrompt, onValueChange = { sysPrompt = it }, label = { Text("全局 System Prompt") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = hlInstruction, onValueChange = { hlInstruction = it }, label = { Text("重点加权规则 ({{highlight_instruction}})") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.updateAppSettings {
                        it.copy(globalSystemPrompt = sysPrompt.trim(), highlightPriorityInstruction = hlInstruction.trim())
                    }
                    showSystemPromptDialog = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showSystemPromptDialog = false }) { Text("取消") } }
        )
    }

    editingSpeaker?.let { spk ->
        var name by remember(spk) { mutableStateOf(spk.name) }
        var role by remember(spk) { mutableStateOf(spk.roleOrNotes) }
        AlertDialog(
            onDismissRequest = { editingSpeaker = null },
            title = { Text(if (spk.id == 0L) "添加说话人档案" else "编辑说话人档案") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("姓名 / 称呼") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = role, onValueChange = { role = it }, label = { Text("角色 / 备注（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) {
                        viewModel.addOrUpdateSpeakerProfile(spk.copy(name = name.trim(), roleOrNotes = role.trim()))
                    }
                    editingSpeaker = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingSpeaker = null }) { Text("取消") } }
        )
    }

    if (showImportJsonDialog) {
        AlertDialog(
            onDismissRequest = { showImportJsonDialog = false },
            title = { Text("导入配置 JSON") },
            text = {
                OutlinedTextField(
                    value = importJsonInput,
                    onValueChange = { importJsonInput = it },
                    label = { Text("粘贴配置 JSON") },
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.importSettingsJson(importJsonInput)
                    showImportJsonDialog = false
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { showImportJsonDialog = false }) { Text("取消") } }
        )
    }

    enrollingName?.let { spkName ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("正在录入「$spkName」声纹") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("请用正常语速连续说话（剩余 $enrollCountdown 秒）", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(
                        progress = { ((5 - enrollCountdown) / 5f).coerceIn(0.1f, 1f) },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                        color = AppColors.Ink
                    )
                }
            },
            confirmButton = {}
        )
    }
}

@Composable
private fun SubPageTopBar(
    title: String,
    onBack: () -> Unit,
    actionText: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(modifier = Modifier.fillMaxWidth().background(AppColors.Surface)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", tint = AppColors.Ink)
            }
            Text(text = title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (actionText != null && onAction != null) {
                TextButton(onClick = onAction) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = AppColors.Ink)
                    Spacer(Modifier.width(2.dp))
                    Text(actionText, color = AppColors.Ink)
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = AppColors.Hairline)
    }
}

@Composable
private fun LlmProviderEditorDialog(
    initial: LlmProviderConfig,
    canDelete: Boolean,
    viewModel: AppViewModel,
    onDismiss: () -> Unit,
    onSave: (LlmProviderConfig) -> Unit,
    onDelete: () -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var format by remember { mutableStateOf(initial.format) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(initial.model) }
    var temperature by remember { mutableFloatStateOf(initial.temperature) }
    var topP by remember { mutableFloatStateOf(initial.topP) }
    var maxTokensText by remember { mutableStateOf(initial.maxTokens.toString()) }
    var timeoutText by remember { mutableStateOf(initial.timeoutSec.toString()) }
    var streamOutput by remember { mutableStateOf(initial.streamOutput) }
    var customHeaders by remember { mutableStateOf(initial.customHeadersJson) }
    var availableModels by remember { mutableStateOf(initial.availableModels) }
    var testStatus by remember { mutableStateOf<String?>(null) }

    fun buildCurrent(): LlmProviderConfig = initial.copy(
        name = name.trim().ifBlank { initial.name },
        format = format,
        baseUrl = baseUrl.trim(),
        apiKey = apiKey.trim(),
        model = model.trim(),
        temperature = temperature,
        topP = topP,
        maxTokens = maxTokensText.toIntOrNull() ?: 4096,
        timeoutSec = timeoutText.toIntOrNull() ?: 90,
        streamOutput = streamOutput,
        customHeadersJson = customHeaders.trim(),
        availableModels = availableModels
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("配置大模型供应商") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(LlmApiFormat.entries) { fmt ->
                        FilterChip(
                            selected = format == fmt,
                            onClick = { format = fmt },
                            label = {
                                Text(
                                    when (fmt) {
                                        LlmApiFormat.OPENAI_COMPATIBLE -> "OpenAI 兼容"
                                        LlmApiFormat.ANTHROPIC_CLAUDE -> "Claude"
                                        LlmApiFormat.GOOGLE_GEMINI -> "Gemini"
                                    }
                                )
                            }
                        )
                    }
                }
                OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = null)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Model ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                if (availableModels.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(availableModels.take(15)) { m ->
                            FilterChip(selected = model == m, onClick = { model = m }, label = { Text(m) })
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            testStatus = "正在拉取模型..."
                            viewModel.fetchLlmModels(buildCurrent()) { res ->
                                res.fold(
                                    onSuccess = { list ->
                                        availableModels = list
                                        testStatus = "已获取 ${list.size} 个模型"
                                    },
                                    onFailure = { testStatus = "失败：${it.message}" }
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("拉取模型") }
                    OutlinedButton(
                        onClick = {
                            testStatus = "测试中..."
                            viewModel.testLlmProvider(buildCurrent()) { msg -> testStatus = msg }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("测试连接") }
                }

                testStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AppColors.LinkBlue) }

                Text("Temperature: ${"%.2f".format(temperature)}", style = MaterialTheme.typography.bodySmall)
                Slider(value = temperature, onValueChange = { temperature = it }, valueRange = 0f..1.5f)
                Text("Top-P: ${"%.2f".format(topP)}", style = MaterialTheme.typography.bodySmall)
                Slider(value = topP, onValueChange = { topP = it }, valueRange = 0.1f..1.0f)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = maxTokensText, onValueChange = { maxTokensText = it }, label = { Text("Max Tokens") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = timeoutText, onValueChange = { timeoutText = it }, label = { Text("超时(秒)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                GroupedSwitchRow(title = "流式输出 (SSE)", checked = streamOutput, onCheckedChange = { streamOutput = it })
                OutlinedTextField(value = customHeaders, onValueChange = { customHeaders = it }, label = { Text("自定义 Headers JSON") }, modifier = Modifier.fillMaxWidth())

                if (canDelete) {
                    TextButton(onClick = onDelete) { Text("删除此供应商", color = AppColors.DangerRed) }
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(buildCurrent()) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun AsrProviderEditorDialog(
    initial: AsrProviderConfig,
    canDelete: Boolean,
    onDismiss: () -> Unit,
    onSave: (AsrProviderConfig) -> Unit,
    onDelete: () -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var engineType by remember { mutableStateOf(initial.engineType) }
    var endpoint by remember { mutableStateOf(initial.endpointUrl) }
    var appId by remember { mutableStateOf(initial.appId) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(initial.model) }
    var language by remember { mutableStateOf(initial.language) }
    var hotwords by remember { mutableStateOf(initial.hotwords) }
    var diarization by remember { mutableStateOf(initial.enableDiarization) }
    var punctuation by remember { mutableStateOf(initial.enablePunctuation) }
    var interim by remember { mutableStateOf(initial.interimResults) }
    var chunkSec by remember { mutableIntStateOf(initial.chunkSeconds) }

    val isVolcStreaming = engineType == AsrEngineType.VOLCENGINE_BIGMODEL_STREAMING
    val isVolcFlash = engineType == AsrEngineType.VOLCENGINE_FLASH_BATCH
    val isVolc = isVolcStreaming || isVolcFlash

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("配置转写引擎") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(AsrEngineType.entries) { type ->
                        FilterChip(
                            selected = engineType == type,
                            onClick = {
                                engineType = type
                                if (type == AsrEngineType.VOLCENGINE_BIGMODEL_STREAMING && !endpoint.contains("sauc")) {
                                    endpoint = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async"
                                    model = "volc.seedasr.sauc.duration"
                                } else if (type == AsrEngineType.VOLCENGINE_FLASH_BATCH && !endpoint.contains("/auc/bigmodel/")) {
                                    endpoint = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit"
                                    model = "volc.seedasr.auc"
                                }
                            },
                            label = {
                                Text(
                                    when (type) {
                                        AsrEngineType.LOCAL_SHERPA_OFFLINE -> "本地离线模型"
                                        AsrEngineType.VOLCENGINE_BIGMODEL_STREAMING -> "火山流式 2.0"
                                        AsrEngineType.VOLCENGINE_FLASH_BATCH -> "火山录音文件 2.0"
                                        AsrEngineType.DASHSCOPE_REALTIME -> "阿里云 DashScope"
                                        AsrEngineType.DEEPGRAM_REALTIME -> "Deepgram WS"
                                        AsrEngineType.OPENAI_CHUNK_STREAMING -> "OpenAI 分片"
                                        AsrEngineType.CUSTOM_OPENAI_BATCH -> "自定义兼容"
                                    }
                                )
                            }
                        )
                    }
                }
                if (engineType != AsrEngineType.LOCAL_SHERPA_OFFLINE) {
                    OutlinedTextField(value = endpoint, onValueChange = { endpoint = it }, label = { Text("Endpoint URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (isVolcStreaming) {
                        val volcWsPresets = listOf(
                            "双向优化(推荐)" to "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async",
                            "标准双向" to "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel",
                            "流式整句" to "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_nostream"
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(volcWsPresets) { (label, url) ->
                                FilterChip(
                                    selected = endpoint == url,
                                    onClick = { endpoint = url },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    } else if (isVolcFlash) {
                        val volcFilePresets = listOf(
                            "录音文件2.0 (submit)" to "https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit",
                            "极速版 (flash)" to "https://openspeech.bytedance.com/api/v3/auc/bigmodel/recognize/flash"
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(volcFilePresets) { (label, url) ->
                                FilterChip(
                                    selected = endpoint == url,
                                    onClick = {
                                        endpoint = url
                                        model = if (url.contains("recognize/flash")) "volc.bigasr.auc_turbo" else "volc.seedasr.auc"
                                    },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                    if (isVolc) {
                        OutlinedTextField(
                            value = appId,
                            onValueChange = { appId = it },
                            label = { Text("APP ID (X-Api-App-Key，用统一 API Key 可留空)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text(if (isVolc) "Access Token / 统一 API Key" else "API Key") },
                        singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = null)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text(if (isVolc) "Resource ID (X-Api-Resource-Id)" else "模型名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isVolc) {
                        val resourcePresets = if (isVolcStreaming) {
                            listOf("volc.seedasr.sauc.duration", "volc.seedasr.sauc.concurrent", "volc.bigasr.sauc.duration")
                        } else {
                            listOf("volc.seedasr.auc", "volc.bigasr.auc", "volc.bigasr.auc_turbo")
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(resourcePresets) { resId ->
                                FilterChip(
                                    selected = model == resId,
                                    onClick = { model = resId },
                                    label = { Text(resId, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        Text(
                            text = "已默认适配火山「流式语音识别 2.0」(volc.seedasr.sauc.duration) 与「录音文件识别 2.0」(volc.seedasr.auc)；填 APP ID + Access Token，或直接填新版 API Key 即可。",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppColors.TextTertiary
                        )
                    }
                }
                OutlinedTextField(value = language, onValueChange = { language = it }, label = { Text("语言 (zh / zh-CN / auto)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = hotwords, onValueChange = { hotwords = it }, label = { Text("热词 / Prompt 引导词") }, modifier = Modifier.fillMaxWidth())
                GroupedSwitchRow(title = "说话人区分", checked = diarization, onCheckedChange = { diarization = it })
                GroupedSwitchRow(title = "自动标点", checked = punctuation, onCheckedChange = { punctuation = it })
                GroupedSwitchRow(title = "显示中间实时字幕", checked = interim, onCheckedChange = { interim = it })
                if (engineType == AsrEngineType.OPENAI_CHUNK_STREAMING ||
                    engineType == AsrEngineType.CUSTOM_OPENAI_BATCH ||
                    engineType == AsrEngineType.VOLCENGINE_FLASH_BATCH
                ) {
                    Text("分片间隔：$chunkSec 秒", style = MaterialTheme.typography.bodySmall)
                    Slider(value = chunkSec.toFloat(), onValueChange = { chunkSec = it.toInt() }, valueRange = 3f..15f)
                }
                if (canDelete) {
                    TextButton(onClick = onDelete) { Text("删除此引擎", color = AppColors.DangerRed) }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim().ifBlank { initial.name },
                            engineType = engineType,
                            endpointUrl = endpoint.trim(),
                            appId = appId.trim(),
                            apiKey = apiKey.trim(),
                            model = model.trim(),
                            language = language.trim(),
                            hotwords = hotwords.trim(),
                            enableDiarization = diarization,
                            enablePunctuation = punctuation,
                            interimResults = interim,
                            chunkSeconds = chunkSec
                        )
                    )
                }
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun PromptTemplateEditorDialog(
    initial: PromptTemplate,
    canDelete: Boolean,
    onDismiss: () -> Unit,
    onSave: (PromptTemplate) -> Unit,
    onDelete: () -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var desc by remember { mutableStateOf(initial.description) }
    var body by remember { mutableStateOf(initial.promptBody) }
    val variables = listOf("{{title}}", "{{date}}", "{{duration}}", "{{speakers}}", "{{highlight_instruction}}", "{{highlights}}", "{{transcript}}")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑总结模板") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("模板名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("简介") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(variables) { v ->
                        FilterChip(selected = false, onClick = { body = "$body\n$v" }, label = { Text(v) })
                    }
                }
                OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("提示词正文") }, minLines = 6, maxLines = 12, modifier = Modifier.fillMaxWidth())
                if (canDelete) {
                    TextButton(onClick = onDelete) { Text("删除此模板", color = AppColors.DangerRed) }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(initial.copy(name = name.trim().ifBlank { initial.name }, description = desc.trim(), promptBody = body)) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
