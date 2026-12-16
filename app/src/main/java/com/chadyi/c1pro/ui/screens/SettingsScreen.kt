package com.chadyi.c1pro.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.chadyi.c1pro.ui.theme.AppColors
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun SettingsScreen(viewModel: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val speakers by viewModel.speakerProfiles.collectAsStateWithLifecycle()
    val modelStatuses by viewModel.modelStatuses.collectAsStateWithLifecycle()
    val enrollingName by viewModel.enrollingSpeakerName.collectAsStateWithLifecycle()
    val enrollCountdown by viewModel.enrollCountdownSec.collectAsStateWithLifecycle()

    var editingLlm by remember { mutableStateOf<LlmProviderConfig?>(null) }
    var editingAsr by remember { mutableStateOf<AsrProviderConfig?>(null) }
    var editingTemplate by remember { mutableStateOf<PromptTemplate?>(null) }
    var editingSpeaker by remember { mutableStateOf<SpeakerProfileEntity?>(null) }
    var showSystemPromptDialog by remember { mutableStateOf(false) }
    var showImportJsonDialog by remember { mutableStateOf(false) }
    var importJsonInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // ---- 1. LLM Providers (Chatbox Style) ----
        item {
            SettingsCard(
                title = "大模型供应商与参数",
                subtitle = "支持自填任意 API Key、Base URL、自定义模型、采样参数与连通性测试",
                actionLabel = "新增",
                onAction = {
                    editingLlm = LlmProviderConfig(
                        id = "llm_${UUID.randomUUID().toString().take(8)}",
                        name = "新自定义大模型",
                        format = LlmApiFormat.OPENAI_COMPATIBLE,
                        baseUrl = "https://api.openai.com/v1",
                        model = "gpt-4o-mini"
                    )
                }
            ) {
                settings.llmProviders.forEachIndexed { index, provider ->
                    if (index > 0) HorizontalDivider(color = AppColors.Border)
                    val isActive = provider.id == settings.activeLlmProviderId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.updateAppSettings { it.copy(activeLlmProviderId = provider.id) }
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isActive,
                            onClick = { viewModel.updateAppSettings { it.copy(activeLlmProviderId = provider.id) } }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(provider.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${provider.model} · ${if (provider.apiKey.isBlank()) "未填 Key" else "已配置 Key"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (provider.apiKey.isBlank()) AppColors.HighlightAmber else AppColors.TextSecondary
                            )
                        }
                        IconButton(onClick = { editingLlm = provider }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "编辑", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // ---- 2. Streaming & Batch ASR Engines ----
        item {
            SettingsCard(
                title = "语音转写引擎（流式 + 离线）",
                subtitle = "实时录音使用「流式引擎」，U盘/蓝牙导入录音使用「离线引擎」，均可自填 Key 与地址",
                actionLabel = "新增",
                onAction = {
                    editingAsr = AsrProviderConfig(
                        id = "asr_${UUID.randomUUID().toString().take(8)}",
                        name = "自定义转写引擎",
                        engineType = AsrEngineType.OPENAI_CHUNK_STREAMING,
                        endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
                        model = "whisper-1"
                    )
                }
            ) {
                settings.asrProviders.forEachIndexed { index, asr ->
                    if (index > 0) HorizontalDivider(color = AppColors.Border)
                    val isStream = asr.id == settings.activeStreamingAsrId
                    val isBatch = asr.id == settings.activeBatchAsrId
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(asr.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "${asr.model} · ${if (asr.apiKey.isBlank()) "未填 Key" else "已配置 Key"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (asr.apiKey.isBlank()) AppColors.HighlightAmber else AppColors.TextSecondary
                                )
                            }
                            IconButton(onClick = { editingAsr = asr }) {
                                Icon(Icons.Outlined.Edit, contentDescription = "编辑", modifier = Modifier.size(18.dp))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = isStream,
                                onClick = { viewModel.updateAppSettings { it.copy(activeStreamingAsrId = asr.id) } },
                                label = { Text("设为实时流式引擎", style = MaterialTheme.typography.labelMedium) }
                            )
                            if (asr.engineType == AsrEngineType.LOCAL_SHERPA_OFFLINE ||
                                asr.engineType == AsrEngineType.OPENAI_CHUNK_STREAMING ||
                                asr.engineType == AsrEngineType.CUSTOM_OPENAI_BATCH
                            ) {
                                FilterChip(
                                    selected = isBatch,
                                    onClick = { viewModel.updateAppSettings { it.copy(activeBatchAsrId = asr.id) } },
                                    label = { Text("设为离线文件引擎", style = MaterialTheme.typography.labelMedium) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---- 2.5 On-Demand Offline Models & Voiceprint Download Center ----
        item {
            val lm = settings.localModelSettings
            var mirrorInput by remember(lm.downloadMirrorPrefix) { mutableStateOf(lm.downloadMirrorPrefix) }

            SettingsCard(
                title = "离线模型下载中心（App 内按需下载）",
                subtitle = "APK 不预装大模型；按需下载 sherpa-onnx 离线模型（SenseVoice / Paraformer / Parakeet / Whisper / CAM++ 声纹）即可完全脱离网络使用"
            ) {
                Text("下载镜像加速", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "https://gh-proxy.org/" to "国内加速 (gh-proxy)",
                        "" to "GitHub 官方直连"
                    ).forEach { (prefix, label) ->
                        FilterChip(
                            selected = lm.downloadMirrorPrefix == prefix,
                            onClick = {
                                mirrorInput = prefix
                                viewModel.updateAppSettings {
                                    it.copy(localModelSettings = it.localModelSettings.copy(downloadMirrorPrefix = prefix))
                                }
                            },
                            label = { Text(label, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
                OutlinedTextField(
                    value = mirrorInput,
                    onValueChange = { mirrorInput = it },
                    label = { Text("自定义下载镜像前缀（留空为 GitHub 直连）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        viewModel.updateAppSettings {
                            it.copy(localModelSettings = it.localModelSettings.copy(downloadMirrorPrefix = mirrorInput.trim()))
                        }
                    }
                ) {
                    Text("保存镜像配置")
                }

                listOf(
                    LocalModelCategory.VAD to "1. 语音断句 VAD（离线流式必备，<1MB）",
                    LocalModelCategory.OFFLINE_ASR to "2. 离线语音识别模型（Spokenly 同款 + 中文精选）",
                    LocalModelCategory.VOICEPRINT to "3. 本地声纹识别模型（说话人具名 & 聚类）"
                ).forEach { (cat, sectionTitle) ->
                    HorizontalDivider(color = AppColors.Border)
                    Text(sectionTitle, style = MaterialTheme.typography.titleSmall, color = AppColors.Primary)

                    ModelCatalog.allModels.filter { it.category == cat }.forEach { spec ->
                        val st = modelStatuses[spec.id]
                        val stage = st?.stage ?: ModelInstallStage.NOT_INSTALLED
                        val isActiveAsr = cat == LocalModelCategory.OFFLINE_ASR && lm.activeOfflineAsrModelId == spec.id
                        val isActiveVp = cat == LocalModelCategory.VOICEPRINT && lm.activeVoiceprintModelId == spec.id

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = if (isActiveAsr || isActiveVp) AppColors.PrimaryContainer.copy(alpha = 0.45f) else AppColors.Background,
                            border = BorderStroke(
                                1.dp,
                                if (isActiveAsr || isActiveVp) AppColors.Primary.copy(alpha = 0.5f) else AppColors.Border
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        val recBadge = if (spec.recommended) " [推荐]" else ""
                                        Text("${spec.name}$recBadge", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = "约 ${spec.sizeMb} MB · ${spec.description}",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }

                                when (stage) {
                                    ModelInstallStage.DOWNLOADING, ModelInstallStage.EXTRACTING -> {
                                        val pct = ((st?.progress ?: 0f) * 100).toInt()
                                        val detail = if (stage == ModelInstallStage.EXTRACTING) {
                                            "正在解压 ONNX 模型文件..."
                                        } else {
                                            val dlMb = (st?.downloadedBytes ?: 0L) / (1024f * 1024f)
                                            val totMb = (st?.totalBytes ?: 1L) / (1024f * 1024f)
                                            "下载中 $pct% (${"%.1f".format(dlMb)} / ${"%.1f".format(totMb)} MB)"
                                        }
                                        Text(detail, style = MaterialTheme.typography.bodySmall, color = AppColors.Primary)
                                        LinearProgressIndicator(
                                            progress = { (st?.progress ?: 0f).coerceIn(0f, 1f) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        TextButton(onClick = { viewModel.cancelLocalModelDownload(spec.id) }) {
                                            Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("取消下载", color = AppColors.DangerRed)
                                        }
                                    }

                                    ModelInstallStage.INSTALLED -> {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "已下载 (${"%.1f".format(st?.installedSizeMb ?: spec.sizeMb.toFloat())} MB)",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = AppColors.SuccessGreen
                                            )
                                            Spacer(Modifier.weight(1f))
                                            if (cat == LocalModelCategory.OFFLINE_ASR) {
                                                FilterChip(
                                                    selected = isActiveAsr,
                                                    onClick = {
                                                        viewModel.updateAppSettings {
                                                            it.copy(
                                                                localModelSettings = it.localModelSettings.copy(activeOfflineAsrModelId = spec.id),
                                                                activeStreamingAsrId = "local_sherpa_offline",
                                                                activeBatchAsrId = "local_sherpa_offline"
                                                            )
                                                        }
                                                    },
                                                    label = { Text(if (isActiveAsr) "使用中" else "启用此模型") }
                                                )
                                            } else if (cat == LocalModelCategory.VOICEPRINT) {
                                                FilterChip(
                                                    selected = isActiveVp,
                                                    onClick = {
                                                        viewModel.updateAppSettings {
                                                            it.copy(
                                                                localModelSettings = it.localModelSettings.copy(activeVoiceprintModelId = spec.id),
                                                                speakerSettings = it.speakerSettings.copy(localVoiceprintEnabled = true)
                                                            )
                                                        }
                                                    },
                                                    label = { Text(if (isActiveVp) "声纹使用中" else "启用此声纹") }
                                                )
                                            }
                                            IconButton(onClick = { viewModel.deleteLocalModel(spec.id) }) {
                                                Icon(
                                                    Icons.Outlined.DeleteOutline,
                                                    contentDescription = "删除模型",
                                                    modifier = Modifier.size(18.dp),
                                                    tint = AppColors.DangerRed
                                                )
                                            }
                                        }
                                    }

                                    ModelInstallStage.NOT_INSTALLED, ModelInstallStage.ERROR -> {
                                        if (stage == ModelInstallStage.ERROR && !st?.errorMessage.isNullOrBlank()) {
                                            Text(
                                                text = st!!.errorMessage!!,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = AppColors.DangerRed
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { viewModel.downloadLocalModel(spec.id) },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                        ) {
                                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(if (stage == ModelInstallStage.ERROR) "重新下载" else "下载模型")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- 3. Prompts & Meeting Summary Templates ----
        item {
            SettingsCard(
                title = "提示词与纪要模板",
                subtitle = "支持自定义全局 System Prompt、重点加权指令及多套可编辑总结模板",
                actionLabel = "新建模板",
                onAction = {
                    editingTemplate = PromptTemplate(
                        id = "tpl_${UUID.randomUUID().toString().take(8)}",
                        name = "自定义模板",
                        description = "",
                        promptBody = "{{highlight_instruction}}\n\n【重点】\n{{highlights}}\n\n【全文】\n{{transcript}}"
                    )
                }
            ) {
                OutlinedButton(
                    onClick = { showSystemPromptDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("编辑全局 System Prompt 与重点加权规则")
                }

                settings.promptTemplates.forEach { tpl ->
                    HorizontalDivider(color = AppColors.Border)
                    val isDefault = tpl.id == settings.activeTemplateId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.updateAppSettings { it.copy(activeTemplateId = tpl.id) } }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isDefault,
                            onClick = { viewModel.updateAppSettings { it.copy(activeTemplateId = tpl.id) } }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tpl.name, style = MaterialTheme.typography.titleSmall)
                            if (tpl.description.isNotBlank()) {
                                Text(tpl.description, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        IconButton(onClick = { editingTemplate = tpl }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "编辑", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // ---- 4. Highlight Bookmarking & Volume-Key Controls ----
        item {
            val hl = settings.highlightSettings
            SettingsCard(
                title = "重点标记与物理按键",
                subtitle = "控制音量键息屏盲按、震动反馈、以及总结时截取重点前后的上下文窗口"
            ) {
                SwitchRow(
                    title = "手机音量键盲标重点",
                    subtitle = "录音中（含息屏/口袋状态）按音量键即可打上重点时间戳",
                    checked = hl.volumeKeyEnabled,
                    onCheckedChange = { v ->
                        viewModel.updateAppSettings { it.copy(highlightSettings = it.highlightSettings.copy(volumeKeyEnabled = v)) }
                    }
                )
                SwitchRow(
                    title = "打点震动反馈",
                    subtitle = "每次标记重点时轻震提示，确认盲按成功",
                    checked = hl.hapticFeedback,
                    onCheckedChange = { v ->
                        viewModel.updateAppSettings { it.copy(highlightSettings = it.highlightSettings.copy(hapticFeedback = v)) }
                    }
                )
                Text("重点前向截取：${hl.contextBeforeSec} 秒", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = hl.contextBeforeSec.toFloat(),
                    onValueChange = { v ->
                        viewModel.updateAppSettings {
                            it.copy(highlightSettings = it.highlightSettings.copy(contextBeforeSec = v.toInt()))
                        }
                    },
                    valueRange = 5f..60f
                )
                Text("重点后向截取：${hl.contextAfterSec} 秒", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = hl.contextAfterSec.toFloat(),
                    onValueChange = { v ->
                        viewModel.updateAppSettings {
                            it.copy(highlightSettings = it.highlightSettings.copy(contextAfterSec = v.toInt()))
                        }
                    },
                    valueRange = 10f..90f
                )

                var tagsInput by remember(hl.quickTags) { mutableStateOf(hl.quickTags.joinToString(", ")) }
                OutlinedTextField(
                    value = tagsInput,
                    onValueChange = { tagsInput = it },
                    label = { Text("快捷重点标签（逗号分隔）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedButton(
                    onClick = {
                        val parsed = tagsInput.split(",", "，").map { it.trim() }.filter { it.isNotEmpty() }
                        if (parsed.isNotEmpty()) {
                            viewModel.updateAppSettings {
                                it.copy(highlightSettings = it.highlightSettings.copy(quickTags = parsed))
                            }
                        }
                    }
                ) {
                    Text("保存快捷标签")
                }
            }
        }

        // ---- 5. Speaker Management & Local Voiceprint Recognition ----
        item {
            SettingsCard(
                title = "说话人档案与本地声纹识别",
                subtitle = "支持 5 秒录音录入声纹或在录音详情里直接从单句提取声纹；离线自动识别具名说话人并聚类未知说话人",
                actionLabel = "添加说话人",
                onAction = {
                    editingSpeaker = SpeakerProfileEntity(name = "", roleOrNotes = "")
                }
            ) {
                SwitchRow(
                    title = "开启本地声纹识别 (CAM++ / ERes2NetV2)",
                    subtitle = "离线转写与一键声纹标注时自动匹配已录入说话人",
                    checked = settings.speakerSettings.localVoiceprintEnabled,
                    onCheckedChange = { v ->
                        viewModel.updateAppSettings {
                            it.copy(speakerSettings = it.speakerSettings.copy(localVoiceprintEnabled = v))
                        }
                    }
                )
                Text(
                    text = "声纹匹配相似度阈值：${"%.2f".format(settings.speakerSettings.voiceprintSimilarityThreshold)}（越高越严格，推荐 0.55~0.65）",
                    style = MaterialTheme.typography.bodySmall
                )
                Slider(
                    value = settings.speakerSettings.voiceprintSimilarityThreshold,
                    onValueChange = { v ->
                        viewModel.updateAppSettings {
                            it.copy(speakerSettings = it.speakerSettings.copy(voiceprintSimilarityThreshold = v))
                        }
                    },
                    valueRange = 0.40f..0.85f
                )
                SwitchRow(
                    title = "云端转写开启说话人区分",
                    subtitle = "阿里云 Paraformer / Deepgram 自动标注说话人 1、2...",
                    checked = settings.speakerSettings.enableCloudDiarization,
                    onCheckedChange = { v ->
                        viewModel.updateAppSettings {
                            it.copy(speakerSettings = it.speakerSettings.copy(enableCloudDiarization = v))
                        }
                    }
                )

                if (speakers.isEmpty()) {
                    Text(
                        text = "尚未创建说话人档案。添加「我」「同事」等姓名后，可点右侧麦克风录音 5 秒录声纹，或在历史录音里直接选一句录入。",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.TextTertiary
                    )
                } else {
                    speakers.forEach { spk ->
                        HorizontalDivider(color = AppColors.Border)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(spk.name, style = MaterialTheme.typography.titleSmall)
                                val hasVp = spk.embeddingBlob != null && spk.embeddingBlob.isNotEmpty()
                                Text(
                                    text = listOfNotNull(
                                        spk.roleOrNotes.takeIf { it.isNotBlank() },
                                        if (hasVp) "本地声纹已录入" else "尚未录入声纹"
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (hasVp) AppColors.SuccessGreen else AppColors.TextTertiary
                                )
                            }
                            OutlinedButton(
                                onClick = { viewModel.enrollSpeakerFromMic(spk) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("录声纹", style = MaterialTheme.typography.labelMedium)
                            }
                            IconButton(onClick = { editingSpeaker = spk }) {
                                Icon(Icons.Outlined.Edit, contentDescription = "编辑", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { viewModel.deleteSpeakerProfile(spk) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(18.dp), tint = AppColors.DangerRed)
                            }
                        }
                    }
                }
            }
        }

        // ---- 6. Hardware Preferences & Settings JSON Backup ----
        item {
            val hw = settings.hardwareSettings
            var tokenInput by remember(hw.bindToken) { mutableStateOf(hw.bindToken) }

            SettingsCard(
                title = "硬件偏好与全量配置备份",
                subtitle = "管理 C1 Pro 绑定 Token、双麦声道解码模式，以及一键导出/导入所有设置（含 API 与模板）"
            ) {
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    label = { Text("C1 Pro 本地绑定 Token（16 位 ASCII）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        viewModel.updateAppSettings {
                            it.copy(hardwareSettings = it.hardwareSettings.copy(bindToken = tokenInput.trim()))
                        }
                    }
                ) {
                    Text("更新绑定 Token")
                }

                Text("双麦 Opus 解码声道", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AudioChannelMode.STEREO_MIX to "立体声混音",
                        AudioChannelMode.LEFT_ONLY to "仅左麦",
                        AudioChannelMode.RIGHT_ONLY to "仅右麦"
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = hw.channelMode == mode,
                            onClick = {
                                viewModel.updateAppSettings {
                                    it.copy(hardwareSettings = it.hardwareSettings.copy(channelMode = mode))
                                }
                            },
                            label = { Text(label) }
                        )
                    }
                }

                SwitchRow(
                    title = "实时录完后自动删除笔端副本",
                    subtitle = "默认关闭（保留笔内双轨 WAV/AVO 作为硬件备份更安全）",
                    checked = hw.deletePenCopyAfterLiveRecord,
                    onCheckedChange = { v ->
                        viewModel.updateAppSettings {
                            it.copy(hardwareSettings = it.hardwareSettings.copy(deletePenCopyAfterLiveRecord = v))
                        }
                    }
                )

                HorizontalDivider(color = AppColors.Border)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val raw = viewModel.exportSettingsJson()
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("C1ProSettingsJson", raw))
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("复制配置 JSON")
                    }
                    OutlinedButton(
                        onClick = {
                            importJsonInput = ""
                            showImportJsonDialog = true
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("导入配置 JSON")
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
                    OutlinedTextField(
                        value = sysPrompt,
                        onValueChange = { sysPrompt = it },
                        label = { Text("全局 System Prompt") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = hlInstruction,
                        onValueChange = { hlInstruction = it },
                        label = { Text("重点标记注入指令 ({{highlight_instruction}})") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.updateAppSettings {
                        it.copy(
                            globalSystemPrompt = sysPrompt.trim(),
                            highlightPriorityInstruction = hlInstruction.trim()
                        )
                    }
                    showSystemPromptDialog = false
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showSystemPromptDialog = false }) { Text("取消") }
            }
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
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("姓名 / 称呼") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = role,
                        onValueChange = { role = it },
                        label = { Text("角色 / 备注（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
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
            dismissButton = {
                TextButton(onClick = { editingSpeaker = null }) { Text("取消") }
            }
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
                    label = { Text("粘贴之前导出的配置 JSON") },
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.importSettingsJson(importJsonInput)
                    showImportJsonDialog = false
                }) { Text("导入覆盖") }
            },
            dismissButton = {
                TextButton(onClick = { showImportJsonDialog = false }) { Text("取消") }
            }
        )
    }

    enrollingName?.let { spkName ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("正在录入「$spkName」的本地声纹") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "请用正常语速连续说话（剩余 $enrollCountdown 秒），例如朗读一句话或自我介绍。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    LinearProgressIndicator(
                        progress = { ((5 - enrollCountdown) / 5f).coerceIn(0.1f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {}
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = AppColors.Surface,
        border = BorderStroke(1.dp, AppColors.Border)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall)
                }
                if (actionLabel != null && onAction != null) {
                    TextButton(onClick = onAction) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(2.dp))
                        Text(actionLabel)
                    }
                }
            }
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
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
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("显示名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                Text("接口协议格式", style = MaterialTheme.typography.labelMedium)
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

                OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("API Host / Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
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
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("模型名称 (Model ID)") }, singleLine = true, modifier = Modifier.fillMaxWidth())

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
                            testStatus = "正在拉取模型列表..."
                            viewModel.fetchLlmModels(buildCurrent()) { res ->
                                res.fold(
                                    onSuccess = { list ->
                                        availableModels = list
                                        testStatus = "已获取 ${list.size} 个模型"
                                    },
                                    onFailure = { testStatus = "拉取失败：${it.message}" }
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("拉取模型") }

                    OutlinedButton(
                        onClick = {
                            testStatus = "正在测试连通性..."
                            viewModel.testLlmProvider(buildCurrent()) { msg -> testStatus = msg }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("测试连接") }
                }

                testStatus?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = AppColors.Primary)
                }

                Text("Temperature: ${"%.2f".format(temperature)}", style = MaterialTheme.typography.bodySmall)
                Slider(value = temperature, onValueChange = { temperature = it }, valueRange = 0f..1.5f)

                Text("Top-P: ${"%.2f".format(topP)}", style = MaterialTheme.typography.bodySmall)
                Slider(value = topP, onValueChange = { topP = it }, valueRange = 0.1f..1.0f)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = maxTokensText, onValueChange = { maxTokensText = it }, label = { Text("Max Tokens") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = timeoutText, onValueChange = { timeoutText = it }, label = { Text("超时(秒)") }, singleLine = true, modifier = Modifier.weight(1f))
                }

                SwitchRow(title = "流式输出 (SSE)", subtitle = "实时逐字显示会议纪要", checked = streamOutput, onCheckedChange = { streamOutput = it })

                OutlinedTextField(
                    value = customHeaders,
                    onValueChange = { customHeaders = it },
                    label = { Text("自定义 Headers JSON（可选）") },
                    placeholder = { Text("{\"HTTP-Referer\":\"https://example.com\"}") },
                    modifier = Modifier.fillMaxWidth()
                )

                if (canDelete) {
                    TextButton(onClick = onDelete) {
                        Text("删除此供应商", color = AppColors.DangerRed)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(buildCurrent()) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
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
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(initial.model) }
    var language by remember { mutableStateOf(initial.language) }
    var hotwords by remember { mutableStateOf(initial.hotwords) }
    var diarization by remember { mutableStateOf(initial.enableDiarization) }
    var punctuation by remember { mutableStateOf(initial.enablePunctuation) }
    var interim by remember { mutableStateOf(initial.interimResults) }
    var chunkSec by remember { mutableIntStateOf(initial.chunkSeconds) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("配置语音转写引擎") },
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
                            onClick = { engineType = type },
                            label = {
                                Text(
                                    when (type) {
                                        AsrEngineType.LOCAL_SHERPA_OFFLINE -> "本地离线模型"
                                        AsrEngineType.DASHSCOPE_REALTIME -> "阿里云 DashScope"
                                        AsrEngineType.DEEPGRAM_REALTIME -> "Deepgram WS"
                                        AsrEngineType.OPENAI_CHUNK_STREAMING -> "OpenAI 分片流式"
                                        AsrEngineType.CUSTOM_OPENAI_BATCH -> "自定义兼容接口"
                                    }
                                )
                            }
                        )
                    }
                }

                OutlinedTextField(value = endpoint, onValueChange = { endpoint = it }, label = { Text("Endpoint URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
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
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("模型名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = language, onValueChange = { language = it }, label = { Text("语言代码 (zh / zh-CN / en)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = hotwords, onValueChange = { hotwords = it }, label = { Text("热词 / Prompt 引导词 / 词表 ID") }, modifier = Modifier.fillMaxWidth())

                SwitchRow(title = "说话人区分 (Diarization)", subtitle = "DashScope/Deepgram 返回说话人标签", checked = diarization, onCheckedChange = { diarization = it })
                SwitchRow(title = "自动标点与顺滑", subtitle = "输出更易读的标点断句", checked = punctuation, onCheckedChange = { punctuation = it })
                SwitchRow(title = "显示中间实时字幕", subtitle = "边说边出字（WebSocket 引擎）", checked = interim, onCheckedChange = { interim = it })

                if (engineType == AsrEngineType.OPENAI_CHUNK_STREAMING || engineType == AsrEngineType.CUSTOM_OPENAI_BATCH) {
                    Text("分片上传间隔：$chunkSec 秒", style = MaterialTheme.typography.bodySmall)
                    Slider(value = chunkSec.toFloat(), onValueChange = { chunkSec = it.toInt() }, valueRange = 3f..15f)
                }

                if (canDelete) {
                    TextButton(onClick = onDelete) {
                        Text("删除此转写引擎", color = AppColors.DangerRed)
                    }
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
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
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

    val variables = listOf(
        "{{title}}", "{{date}}", "{{duration}}", "{{speakers}}",
        "{{highlight_instruction}}", "{{highlights}}", "{{transcript}}"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑总结提示词模板") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("模板名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("简介（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("点击插入变量占位符：", style = MaterialTheme.typography.bodySmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(variables) { v ->
                        FilterChip(
                            selected = false,
                            onClick = { body = "$body\n$v" },
                            label = { Text(v, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text("提示词正文") },
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth()
                )
                if (canDelete) {
                    TextButton(onClick = onDelete) {
                        Text("删除此模板", color = AppColors.DangerRed)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim().ifBlank { initial.name },
                            description = desc.trim(),
                            promptBody = body
                        )
                    )
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
