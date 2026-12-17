package com.chadyi.c1pro.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chadyi.c1pro.data.db.HighlightEntity
import com.chadyi.c1pro.data.db.TranscriptSegmentEntity
import com.chadyi.c1pro.llm.HighlightPromptBuilder
import com.chadyi.c1pro.ui.AppViewModel
import com.chadyi.c1pro.ui.components.InsetDivider
import com.chadyi.c1pro.ui.components.MarkdownSummaryView
import com.chadyi.c1pro.ui.components.PillTag
import com.chadyi.c1pro.ui.components.SegmentedPillBar
import com.chadyi.c1pro.ui.theme.AppColors
import kotlinx.coroutines.launch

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
    var showExportDialog by remember { mutableStateOf(false) }
    var showAddHighlightDialog by remember { mutableStateOf(false) }
    var editingHighlight by remember { mutableStateOf<HighlightEntity?>(null) }
    var speakerDialogSegment by remember { mutableStateOf<TranscriptSegmentEntity?>(null) }

    val rec = recording
    if (rec == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("正在加载...", color = AppColors.TextTertiary)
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
        // ---- Clean Minimal Top Bar ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(AppColors.Surface)
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", tint = AppColors.Ink)
            }
            Text(
                text = rec.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = {
                renameInput = rec.title
                showRenameDialog = true
            }) {
                Icon(Icons.Outlined.Edit, contentDescription = "重命名", modifier = Modifier.size(19.dp), tint = AppColors.TextSecondary)
            }
            IconButton(onClick = { showExportDialog = true }) {
                Icon(Icons.Outlined.Share, contentDescription = "导出", modifier = Modifier.size(19.dp), tint = AppColors.TextSecondary)
            }
        }

        // ---- Segmented Mode Switcher ----
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(AppColors.Surface)
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
        ) {
            SegmentedPillBar(
                options = listOf("AI 纪要", "转写 (${segments.size})", "重点 (${highlights.size})"),
                selectedIndex = selectedTab,
                onSelected = { selectedTab = it },
                modifier = Modifier.fillMaxWidth()
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = AppColors.Hairline)

        // ---- Tab Content Body ----
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when (selectedTab) {
                // TAB 0: RENDERED AI SUMMARY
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
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(settings.promptTemplates) { tpl ->
                                val active = selectedTemplateId == tpl.id
                                PillTag(
                                    text = tpl.name,
                                    bgColor = if (active) AppColors.Ink else AppColors.Surface,
                                    textColor = if (active) Color.White else AppColors.TextSecondary,
                                    onClick = { selectedTemplateId = tpl.id }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    if (isGeneratingHere) viewModel.cancelSummaryGeneration()
                                    else viewModel.generateSummary(recordingId, selectedTemplateId)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp),
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Ink)
                            ) {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isGeneratingHere) "停止生成"
                                    else if (displayMarkdown.isBlank()) "生成会议纪要"
                                    else "重新生成",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }

                            if (displayMarkdown.isNotBlank()) {
                                Surface(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("MeetingSummary", displayMarkdown))
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    color = AppColors.Surface,
                                    modifier = Modifier.height(42.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppColors.Ink)
                                        Text("复制", style = MaterialTheme.typography.labelMedium, color = AppColors.Ink)
                                    }
                                }
                            }
                        }

                        if (batchState.recordingId == recordingId && batchState.isRunning) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "正在自动转写 ${(batchState.progress * 100).toInt()}%...",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AppColors.LinkBlue
                                )
                                LinearProgressIndicator(
                                    progress = { batchState.progress.coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(999.dp)),
                                    color = AppColors.LinkBlue
                                )
                            }
                        }

                        if (isGeneratingHere) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(999.dp)),
                                color = AppColors.Ink
                            )
                        }

                        if (summaryState.recordingId == recordingId && !summaryState.error.isNullOrBlank()) {
                            Surface(shape = RoundedCornerShape(12.dp), color = AppColors.DangerRedBg) {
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
                            shape = RoundedCornerShape(18.dp),
                            color = AppColors.Surface
                        ) {
                            if (displayMarkdown.isBlank()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(28.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("尚未生成会议纪要", style = MaterialTheme.typography.titleSmall, color = AppColors.Ink)
                                }
                            } else {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (rec.summaryModelUsed.isNotBlank()) {
                                        Text(
                                            text = rec.summaryModelUsed,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = AppColors.TextTertiary
                                        )
                                    }
                                    SelectionContainer {
                                        MarkdownSummaryView(
                                            markdown = displayMarkdown,
                                            onTimestampClick = { ms -> viewModel.audioPlayer.playFile(rec.wavFilePath, ms) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // TAB 1: EDITORIAL TRANSCRIPT
                1 -> {
                    val isTranscribingHere = batchState.recordingId == recordingId && batchState.isRunning
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CompactActionPill(
                                icon = Icons.Outlined.Subtitles,
                                label = if (segments.isEmpty()) "转写" else "重转写",
                                enabled = !isTranscribingHere,
                                onClick = { viewModel.transcribeRecordingOffline(recordingId) },
                                modifier = Modifier.weight(1f)
                            )
                            CompactActionPill(
                                icon = Icons.Outlined.PersonOutline,
                                label = if (voiceprintRunning) "识别中..." else "声纹识别",
                                enabled = !voiceprintRunning && segments.isNotEmpty(),
                                onClick = { viewModel.runLocalVoiceprintOnRecording(recordingId) },
                                modifier = Modifier.weight(1f)
                            )
                            CompactActionPill(
                                icon = Icons.Outlined.BookmarkAdd,
                                label = "标重点",
                                enabled = true,
                                onClick = { showAddHighlightDialog = true },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (isTranscribingHere || voiceprintRunning) {
                            LinearProgressIndicator(
                                progress = { if (isTranscribingHere) batchState.progress.coerceIn(0.05f, 1f) else 0.5f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(999.dp)),
                                color = AppColors.Ink
                            )
                        }

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            shape = RoundedCornerShape(18.dp),
                            color = AppColors.Surface
                        ) {
                            if (segments.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(28.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "尚无转写内容，点击上方「转写」将使用 ${settings.activeBatchAsr().name} 自动处理。",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = AppColors.TextTertiary
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(vertical = 8.dp)
                                ) {
                                    itemsIndexed(segments, key = { _, seg -> seg.id }) { idx, seg ->
                                        if (idx > 0) InsetDivider()
                                        val nearHighlight = highlights.any { hl ->
                                            kotlin.math.abs(hl.timestampMs - seg.startMs) <= 15_000L
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(if (nearHighlight) AppColors.HighlightAmberBg.copy(alpha = 0.55f) else Color.Transparent)
                                                .clickable { viewModel.audioPlayer.playFile(rec.wavFilePath, seg.startMs) }
                                                .padding(horizontal = 16.dp, vertical = 12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            if (nearHighlight) {
                                                Box(
                                                    modifier = Modifier
                                                        .width(3.dp)
                                                        .height(34.dp)
                                                        .clip(RoundedCornerShape(2.dp))
                                                        .background(AppColors.HighlightAmber)
                                                )
                                            }
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = HighlightPromptBuilder.formatTimestamp(seg.startMs),
                                                        fontSize = 11.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = AppColors.TextTertiary
                                                    )
                                                    PillTag(
                                                        text = seg.speakerLabel.ifBlank { "指派说话人" },
                                                        bgColor = AppColors.LinkBlueBg,
                                                        textColor = AppColors.LinkBlue,
                                                        onClick = { speakerDialogSegment = seg }
                                                    )
                                                }
                                                Text(text = seg.text, style = MaterialTheme.typography.bodyLarge)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // TAB 2: HIGHLIGHTS TIMELINE
                2 -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CompactActionPill(
                            icon = Icons.Outlined.BookmarkAdd,
                            label = "在当前播放位置 (${HighlightPromptBuilder.formatTimestamp(currentPosMs)}) 添加重点",
                            enabled = true,
                            onClick = { showAddHighlightDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            shape = RoundedCornerShape(18.dp),
                            color = AppColors.Surface
                        ) {
                            if (highlights.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(28.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "暂无重点标记。录音中按音量键或回听时随时点上方添加。",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = AppColors.TextTertiary
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(vertical = 8.dp)
                                ) {
                                    itemsIndexed(highlights, key = { _, hl -> hl.id }) { idx, hl ->
                                        if (idx > 0) InsetDivider()
                                        val contextSnippet = HighlightPromptBuilder.buildHighlightSnippet(
                                            highlight = hl,
                                            segments = segments,
                                            beforeSec = settings.highlightSettings.contextBeforeSec,
                                            afterSec = settings.highlightSettings.contextAfterSec
                                        )
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { viewModel.audioPlayer.playFile(rec.wavFilePath, hl.timestampMs) }
                                                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .padding(top = 4.dp)
                                                    .width(3.dp)
                                                    .height(36.dp)
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(AppColors.HighlightAmber)
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = HighlightPromptBuilder.formatTimestamp(hl.timestampMs),
                                                        fontSize = 12.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = AppColors.HighlightAmber
                                                    )
                                                    PillTag(
                                                        text = hl.label,
                                                        bgColor = AppColors.HighlightAmberBg,
                                                        textColor = AppColors.HighlightAmber
                                                    )
                                                }
                                                if (hl.note.isNotBlank()) {
                                                    Text(text = hl.note, style = MaterialTheme.typography.bodyMedium, color = AppColors.Ink)
                                                }
                                                Text(
                                                    text = contextSnippet,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = AppColors.TextSecondary,
                                                    maxLines = 3,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            IconButton(onClick = { editingHighlight = hl }, modifier = Modifier.size(32.dp)) {
                                                Icon(Icons.Outlined.Edit, contentDescription = "编辑", modifier = Modifier.size(16.dp), tint = AppColors.TextTertiary)
                                            }
                                            IconButton(onClick = { viewModel.deleteHighlight(hl.id) }, modifier = Modifier.size(32.dp)) {
                                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(16.dp), tint = AppColors.TextTertiary)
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

        // ---- Sticky Minimalist Bottom Audio Player Dock ----
        HorizontalDivider(thickness = 0.5.dp, color = AppColors.Hairline)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = AppColors.Surface
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    onClick = { viewModel.audioPlayer.togglePlay(rec.wavFilePath) },
                    shape = CircleShape,
                    color = AppColors.Ink,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isCurrentPlayingFile && playback.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = "播放或暂停",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Text(
                    text = HighlightPromptBuilder.formatTimestamp(currentPosMs),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = AppColors.TextSecondary
                )
                Slider(
                    value = (currentPosMs.toFloat() / totalDurMs.toFloat()).coerceIn(0f, 1f),
                    onValueChange = { frac ->
                        val target = (frac * totalDurMs).toLong()
                        if (isCurrentPlayingFile) viewModel.audioPlayer.seekTo(target)
                        else viewModel.audioPlayer.playFile(rec.wavFilePath, target)
                    },
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = AppColors.Ink,
                        activeTrackColor = AppColors.Ink,
                        inactiveTrackColor = AppColors.SurfaceMuted
                    )
                )
                Text(
                    text = HighlightPromptBuilder.formatTimestamp(totalDurMs),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = AppColors.TextTertiary
                )
                PillTag(
                    text = "${playback.speed}x",
                    onClick = {
                        val next = when {
                            playback.speed < 1.2f -> 1.25f
                            playback.speed < 1.45f -> 1.5f
                            playback.speed < 1.9f -> 2.0f
                            else -> 1.0f
                        }
                        viewModel.audioPlayer.setSpeed(next)
                    }
                )
            }
        }
    }

    // Rename Dialog
    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("导出") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        onClick = {
                            showExportDialog = false
                            scope.launch {
                                val intent = viewModel.buildShareMarkdownIntent(recordingId)
                                if (intent != null) {
                                    context.startActivity(Intent.createChooser(intent, "导出 Markdown"))
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = AppColors.SurfaceMuted,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "导出会议纪要与转写 (.md)",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        )
                    }
                    Surface(
                        onClick = {
                            showExportDialog = false
                            scope.launch {
                                val intent = viewModel.buildShareRawAudioIntent(recordingId)
                                if (intent != null) {
                                    context.startActivity(Intent.createChooser(intent, "导出原始音频 WAV"))
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = AppColors.SurfaceMuted,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "导出原始未预处理音频 (.wav)",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        )
                    }
                    if (!rec.avoFilePath.isNullOrBlank()) {
                        Surface(
                            onClick = {
                                showExportDialog = false
                                scope.launch {
                                    val intent = viewModel.buildShareRawAvoIntent(recordingId)
                                    if (intent != null) {
                                        context.startActivity(Intent.createChooser(intent, "导出原始双麦 Opus (.avo)"))
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = AppColors.SurfaceMuted,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "导出笔端原始 Opus 裸流 (.avo)",
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showExportDialog = false }) { Text("关闭") }
            }
        )
    }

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
                    OutlinedTextField(value = labelText, onValueChange = { labelText = it }, label = { Text("标签") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = noteText, onValueChange = { noteText = it }, label = { Text("备注（可选）") }, modifier = Modifier.fillMaxWidth())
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
                        label = { Text("同时将本句语音录入为该人声纹样本") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (enrollAsVoiceprint) {
                        viewModel.enrollSpeakerFromSegment(recordingId, seg, speakerName, selectedProfileId, applyToAllSame)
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

@Composable
private fun CompactActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(38.dp),
        shape = RoundedCornerShape(999.dp),
        color = AppColors.Surface
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = if (enabled) AppColors.Ink else AppColors.TextTertiary
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) AppColors.Ink else AppColors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
