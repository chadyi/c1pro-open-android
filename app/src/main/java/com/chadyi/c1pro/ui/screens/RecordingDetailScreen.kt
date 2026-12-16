package com.chadyi.c1pro.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chadyi.c1pro.data.db.HighlightEntity
import com.chadyi.c1pro.data.db.TranscriptSegmentEntity
import com.chadyi.c1pro.llm.HighlightPromptBuilder
import com.chadyi.c1pro.ui.AppViewModel
import com.chadyi.c1pro.ui.theme.AppColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingDetailScreen(
    recordingId: Long,
    viewModel: AppViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val recording by viewModel.observeRecording(recordingId).collectAsStateWithLifecycle(initialValue = null)
    val segments by viewModel.observeSegments(recordingId).collectAsStateWithLifecycle(initialValue = emptyList())
    val highlights by viewModel.observeHighlights(recordingId).collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val speakers by viewModel.speakerProfiles.collectAsStateWithLifecycle()
    val playback by viewModel.playbackState.collectAsStateWithLifecycle()
    val summaryState by viewModel.summaryState.collectAsStateWithLifecycle()
    val batchState by viewModel.batchTranscribeState.collectAsStateWithLifecycle()
    val voiceprintRunning by viewModel.voiceprintRunning.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedTemplateId by remember(settings.activeTemplateId) { mutableStateOf(settings.activeTemplateId) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameInput by remember { mutableStateOf("") }
    var showAddHighlightDialog by remember { mutableStateOf(false) }
    var editingHighlight by remember { mutableStateOf<HighlightEntity?>(null) }
    var speakerDialogSegment by remember { mutableStateOf<TranscriptSegmentEntity?>(null) }

    val rec = recording
    if (rec == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("正在加载录音...", color = AppColors.TextTertiary)
        }
        return
    }

    val isCurrentPlayingFile = playback.activePath == rec.wavFilePath
    val currentPosMs = if (isCurrentPlayingFile) playback.positionMs else 0L
    val totalDurMs = (if (isCurrentPlayingFile && playback.durationMs > 0L) playback.durationMs else rec.durationMs)
        .coerceAtLeast(1000L)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background)
    ) {
        TopAppBar(
            title = {
                Text(
                    text = rec.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1
                )
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                }
            },
            actions = {
                IconButton(onClick = {
                    renameInput = rec.title
                    showRenameDialog = true
                }) {
                    Icon(Icons.Outlined.Edit, contentDescription = "重命名")
                }
                IconButton(onClick = {
                    scope.launch {
                        val intent = viewModel.buildShareMarkdownIntent(recordingId)
                        if (intent != null) {
                            context.startActivity(Intent.createChooser(intent, "导出会议纪要 Markdown"))
                        }
                    }
                }) {
                    Icon(Icons.Outlined.Share, contentDescription = "导出分享")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = AppColors.Surface)
        )

        // Compact Audio Player Strip
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = AppColors.Surface
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { viewModel.audioPlayer.togglePlay(rec.wavFilePath) }
                    ) {
                        Icon(
                            imageVector = if (isCurrentPlayingFile && playback.isPlaying) {
                                Icons.Outlined.Pause
                            } else {
                                Icons.Outlined.PlayArrow
                            },
                            contentDescription = "播放或暂停",
                            tint = AppColors.Primary
                        )
                    }
                    Text(
                        text = HighlightPromptBuilder.formatTimestamp(currentPosMs),
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace
                    )
                    Slider(
                        value = (currentPosMs.toFloat() / totalDurMs.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { frac ->
                            val target = (frac * totalDurMs).toLong()
                            if (isCurrentPlayingFile) {
                                viewModel.audioPlayer.seekTo(target)
                            } else {
                                viewModel.audioPlayer.playFile(rec.wavFilePath, target)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = HighlightPromptBuilder.formatTimestamp(totalDurMs),
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace
                    )
                    TextButton(
                        onClick = {
                            val next = when {
                                playback.speed < 1.2f -> 1.25f
                                playback.speed < 1.45f -> 1.5f
                                playback.speed < 1.9f -> 2.0f
                                else -> 1.0f
                            }
                            viewModel.audioPlayer.setSpeed(next)
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Text("${playback.speed}x", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        HorizontalDivider(color = AppColors.Border)

        // Sub-tabs: AI Summary | Transcript | Highlights
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = AppColors.Surface,
            contentColor = AppColors.Primary
        ) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("AI 纪要") })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("转写 (${segments.size})") })
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("重点 (${highlights.size})") })
        }

        when (selectedTab) {
            // ---- TAB 0: AI MEETING SUMMARY ----
            0 -> {
                val isGeneratingHere = summaryState.recordingId == recordingId && summaryState.isGenerating
                val displayMarkdown = when {
                    isGeneratingHere -> summaryState.streamingText
                    summaryState.recordingId == recordingId && summaryState.streamingText.isNotBlank() -> summaryState.streamingText
                    else -> rec.summaryMarkdown
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Template chips
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(settings.promptTemplates) { tpl ->
                            FilterChip(
                                selected = selectedTemplateId == tpl.id,
                                onClick = { selectedTemplateId = tpl.id },
                                label = { Text(tpl.name, style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                if (isGeneratingHere) {
                                    viewModel.cancelSummaryGeneration()
                                } else {
                                    viewModel.generateSummary(recordingId, selectedTemplateId)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (isGeneratingHere) "停止生成"
                                else if (displayMarkdown.isBlank()) "生成重点优先纪要"
                                else "重新生成纪要"
                            )
                        }

                        if (displayMarkdown.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("MeetingSummary", displayMarkdown))
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("复制")
                            }
                        }
                    }

                    if (isGeneratingHere) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    if (summaryState.recordingId == recordingId && !summaryState.error.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = AppColors.DangerRedBg
                        ) {
                            Text(
                                text = summaryState.error!!,
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = AppColors.DangerRed
                            )
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        color = AppColors.Surface,
                        border = BorderStroke(1.dp, AppColors.Border)
                    ) {
                        if (displayMarkdown.isBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "使用模型：${settings.activeLlmProvider().name} / ${settings.activeLlmProvider().model}\n" +
                                        "当前已收录 ${highlights.size} 处重点标记，点击上方按钮将按提示词模板流式生成结构化纪要。",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AppColors.TextTertiary
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (rec.summaryModelUsed.isNotBlank()) {
                                    Text(
                                        text = "模型：${rec.summaryModelUsed}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AppColors.TextTertiary
                                    )
                                }
                                SelectionContainer {
                                    Text(
                                        text = displayMarkdown,
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ---- TAB 1: FULL TRANSCRIPT ----
            1 -> {
                val isTranscribingHere = batchState.recordingId == recordingId && batchState.isRunning
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.transcribeRecordingOffline(recordingId) },
                            enabled = !isTranscribingHere,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Outlined.Subtitles, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (segments.isEmpty()) "转写" else "重转写", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { viewModel.runLocalVoiceprintOnRecording(recordingId) },
                            enabled = !voiceprintRunning && segments.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Outlined.PersonOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (voiceprintRunning) "识别中..." else "声纹识别", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { showAddHighlightDialog = true },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Outlined.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("标重点", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    if (isTranscribingHere || voiceprintRunning) {
                        LinearProgressIndicator(
                            progress = { if (isTranscribingHere) batchState.progress.coerceIn(0.05f, 1f) else 0.5f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (segments.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "尚无转写文本。可点击上方「离线全量转写」，将使用当前设置的批量引擎（${settings.activeBatchAsr().name}）自动切片识别。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = AppColors.TextTertiary
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            items(segments, key = { it.id }) { seg ->
                                val nearHighlight = highlights.any { hl ->
                                    kotlin.math.abs(hl.timestampMs - seg.startMs) <= 15_000L
                                }
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { viewModel.audioPlayer.playFile(rec.wavFilePath, seg.startMs) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (nearHighlight) AppColors.HighlightAmberBg else AppColors.Surface,
                                    border = BorderStroke(
                                        1.dp,
                                        if (nearHighlight) AppColors.HighlightAmber.copy(alpha = 0.35f) else AppColors.Border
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
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = HighlightPromptBuilder.formatTimestamp(seg.startMs),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = AppColors.TextTertiary
                                                )
                                                Surface(
                                                    onClick = { speakerDialogSegment = seg },
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = AppColors.PrimaryContainer
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Outlined.PersonOutline,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(12.dp),
                                                            tint = AppColors.Primary
                                                        )
                                                        Text(
                                                            text = seg.speakerLabel.ifBlank { "指派说话人" },
                                                            style = MaterialTheme.typography.labelMedium,
                                                            color = AppColors.Primary
                                                        )
                                                    }
                                                }
                                            }
                                            if (nearHighlight) {
                                                Text(
                                                    text = "重点附近",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = AppColors.HighlightAmber
                                                )
                                            }
                                        }
                                        Text(text = seg.text, style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ---- TAB 2: HIGHLIGHT ANCHORS ----
            2 -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showAddHighlightDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Outlined.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("在当前播放位置 (${HighlightPromptBuilder.formatTimestamp(currentPosMs)}) 添加重点")
                    }

                    if (highlights.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "本条录音还没有重点标记。录音中可按手机音量键盲标，也可回听时随时补充。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = AppColors.TextTertiary
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            items(highlights, key = { it.id }) { hl ->
                                val contextSnippet = HighlightPromptBuilder.buildHighlightSnippet(
                                    highlight = hl,
                                    segments = segments,
                                    beforeSec = settings.highlightSettings.contextBeforeSec,
                                    afterSec = settings.highlightSettings.contextAfterSec
                                )
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { viewModel.audioPlayer.playFile(rec.wavFilePath, hl.timestampMs) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = AppColors.Surface,
                                    border = BorderStroke(1.dp, AppColors.HighlightAmber.copy(alpha = 0.45f))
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
                                            Text(
                                                text = "[${HighlightPromptBuilder.formatTimestamp(hl.timestampMs)}] ${hl.label}",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = AppColors.HighlightAmber
                                            )
                                            Row {
                                                IconButton(
                                                    onClick = { editingHighlight = hl },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(Icons.Outlined.Edit, contentDescription = "编辑", modifier = Modifier.size(16.dp))
                                                }
                                                IconButton(
                                                    onClick = { viewModel.deleteHighlight(hl.id) },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.DeleteOutline,
                                                        contentDescription = "删除",
                                                        modifier = Modifier.size(16.dp),
                                                        tint = AppColors.DangerRed
                                                    )
                                                }
                                            }
                                        }
                                        if (hl.note.isNotBlank()) {
                                            Text(
                                                text = "备注：${hl.note}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = AppColors.TextPrimary
                                            )
                                        }
                                        Text(
                                            text = contextSnippet,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = AppColors.TextSecondary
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

    // Rename Recording Dialog
    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("重命名录音") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameRecording(recordingId, renameInput)
                    showRenameDialog = false
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("取消") }
            }
        )
    }

    // Add / Edit Highlight Dialog
    if (showAddHighlightDialog || editingHighlight != null) {
        val editing = editingHighlight
        var labelText by remember(editing) {
            mutableStateOf(editing?.label ?: settings.highlightSettings.quickTags.firstOrNull() ?: "重点")
        }
        var noteText by remember(editing) { mutableStateOf(editing?.note ?: "") }

        AlertDialog(
            onDismissRequest = {
                showAddHighlightDialog = false
                editingHighlight = null
            },
            title = { Text(if (editing == null) "添加重点标记" else "编辑重点标记") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(settings.highlightSettings.quickTags) { tag ->
                            FilterChip(
                                selected = labelText == tag,
                                onClick = { labelText = tag },
                                label = { Text(tag) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = labelText,
                        onValueChange = { labelText = it },
                        label = { Text("标签") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        label = { Text("备注（可选）") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (editing == null) {
                        viewModel.addHighlightToRecording(recordingId, currentPosMs, labelText, noteText)
                    } else {
                        viewModel.updateHighlight(editing.copy(label = labelText.ifBlank { "重点" }, note = noteText.trim()))
                    }
                    showAddHighlightDialog = false
                    editingHighlight = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAddHighlightDialog = false
                    editingHighlight = null
                }) { Text("取消") }
            }
        )
    }

    // Speaker Assignment / Batch Rename / Direct Voiceprint Enrollment Dialog
    speakerDialogSegment?.let { seg ->
        var speakerName by remember(seg) { mutableStateOf(seg.speakerLabel) }
        var applyToAllSame by remember(seg) { mutableStateOf(seg.speakerLabel.isNotBlank()) }
        var enrollAsVoiceprint by remember(seg) { mutableStateOf(false) }
        var selectedProfileId by remember(seg) { mutableStateOf(seg.speakerId) }

        AlertDialog(
            onDismissRequest = { speakerDialogSegment = null },
            title = { Text("标注说话人 / 录入声纹") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (speakers.isNotEmpty()) {
                        Text("从已建说话人档案快速选择：", style = MaterialTheme.typography.bodySmall)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(speakers) { spk ->
                                FilterChip(
                                    selected = speakerName == spk.name,
                                    onClick = {
                                        speakerName = spk.name
                                        selectedProfileId = spk.id
                                    },
                                    label = { Text(spk.name) }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = speakerName,
                        onValueChange = {
                            speakerName = it
                            selectedProfileId = null
                        },
                        label = { Text("说话人姓名 / 角色") },
                        placeholder = { Text("例如：张三 / 产品经理") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (seg.speakerLabel.isNotBlank()) {
                        FilterChip(
                            selected = applyToAllSame,
                            onClick = { applyToAllSame = !applyToAllSame },
                            label = { Text("批量替换所有「${seg.speakerLabel}」") }
                        )
                    }
                    FilterChip(
                        selected = enrollAsVoiceprint,
                        onClick = { enrollAsVoiceprint = !enrollAsVoiceprint },
                        label = { Text("同时将本句语音录入为该人本地声纹样本") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (enrollAsVoiceprint) {
                        viewModel.enrollSpeakerFromSegment(
                            recordingId = recordingId,
                            segment = seg,
                            speakerName = speakerName,
                            existingProfileId = selectedProfileId,
                            applyToAllMatching = applyToAllSame
                        )
                    } else if (applyToAllSame && seg.speakerLabel.isNotBlank()) {
                        viewModel.renameAllMatchingSpeaker(recordingId, seg.speakerLabel, speakerName, selectedProfileId)
                    } else {
                        viewModel.assignSpeakerToSegment(seg.id, speakerName, selectedProfileId)
                    }
                    speakerDialogSegment = null
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { speakerDialogSegment = null }) { Text("取消") }
            }
        )
    }
}
