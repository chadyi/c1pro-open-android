package com.chadyi.c1pro.ui.screens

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chadyi.c1pro.hardware.c1pro.BleConnectionState
import com.chadyi.c1pro.llm.HighlightPromptBuilder
import com.chadyi.c1pro.service.LiveAudioSource
import com.chadyi.c1pro.ui.AppViewModel
import com.chadyi.c1pro.ui.components.PillTag
import com.chadyi.c1pro.ui.components.SegmentedPillBar
import com.chadyi.c1pro.ui.components.StatusDot
import com.chadyi.c1pro.ui.theme.AppColors

@Composable
fun RecordScreen(
    viewModel: AppViewModel,
    onOpenRecordingDetail: (Long) -> Unit,
    onGoToDeviceTab: () -> Unit,
    onRequestPermissions: () -> Unit
) {
    val liveState by viewModel.liveState.collectAsStateWithLifecycle()
    val telemetry by viewModel.penTelemetry.collectAsStateWithLifecycle()
    val externalInputs by viewModel.externalAudioInputs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    var selectedTag by remember(settings.highlightSettings.quickTags) {
        mutableStateOf(settings.highlightSettings.quickTags.firstOrNull() ?: "重点")
    }
    var showNoteDialog by remember { mutableStateOf(false) }
    var noteInput by remember { mutableStateOf("") }

    val listState = rememberLazyListState()
    LaunchedEffect(liveState.finalizedSegments.size, liveState.highlights.size, liveState.partialText) {
        val total = liveState.finalizedSegments.size + liveState.highlights.size + if (liveState.partialText.isNotBlank()) 1 else 0
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    val isPenReady = telemetry.connectionState == BleConnectionState.READY
    val connectedExternalCount = externalInputs.count { it.isExternal }
    val isBusy = liveState.isStarting || liveState.isStopping

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background)
    ) {
        // ---- Minimalist Top Context Bar (Orca-style Multi-Hardware Switcher) ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SegmentedPillBar(
                options = listOf("BLE 笔", "外置麦", "手机麦"),
                selectedIndex = when (liveState.source) {
                    LiveAudioSource.C1_PRO_BLE -> 0
                    LiveAudioSource.EXTERNAL_MIC -> 1
                    LiveAudioSource.PHONE_MIC -> 2
                },
                onSelected = { idx ->
                    viewModel.selectLiveSource(
                        when (idx) {
                            0 -> LiveAudioSource.C1_PRO_BLE
                            1 -> LiveAudioSource.EXTERNAL_MIC
                            else -> LiveAudioSource.PHONE_MIC
                        }
                    )
                },
                enabled = !liveState.isRecording && !isBusy,
                modifier = Modifier.width(204.dp)
            )

            Surface(
                onClick = onGoToDeviceTab,
                shape = RoundedCornerShape(999.dp),
                color = AppColors.Surface
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusDot(
                        color = when {
                            liveState.isRecording -> AppColors.RecordCrimson
                            liveState.source == LiveAudioSource.EXTERNAL_MIC && connectedExternalCount > 0 -> AppColors.SuccessGreen
                            isPenReady -> AppColors.SuccessGreen
                            else -> AppColors.TextTertiary
                        }
                    )
                    val pillText = when {
                        liveState.source == LiveAudioSource.EXTERNAL_MIC && connectedExternalCount > 0 ->
                            "外置麦 ($connectedExternalCount)"
                        isPenReady && telemetry.batteryPercent >= 0 ->
                            "已连 · ${telemetry.batteryPercent}%"
                        isPenReady -> "已连接"
                        else -> "设备中心"
                    }
                    Text(
                        text = pillText,
                        style = MaterialTheme.typography.labelMedium,
                        color = AppColors.TextPrimary
                    )
                }
            }
        }

        // Concise error banner if needed
        liveState.errorMessage?.let { err ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(12.dp),
                color = AppColors.DangerRedBg
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.DangerRed,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { viewModel.clearLiveError() }) {
                        Text("知道了", color = AppColors.DangerRed)
                    }
                }
            }
        }

        // ---- Full-Height Editorial Live Transcript Canvas ----
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp),
            shape = RoundedCornerShape(20.dp),
            color = AppColors.Surface
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 13.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val wf = settings.workflowSettings
                    val idleStatusText = when {
                        wf.realtimeAsrEnabled -> settings.activeStreamingAsr().name
                        wf.autoTranscribeAfterRecord && wf.autoSummarizeAfterRecord -> "录后自动转写并整理 · ${settings.activeBatchAsr().name}"
                        wf.autoTranscribeAfterRecord -> "录后自动转写 · ${settings.activeBatchAsr().name}"
                        else -> "仅录原始音频（已关闭实时转写）"
                    }
                    val statusText = if (liveState.isRecording || isBusy) liveState.asrStatus else idleStatusText
                    val isStatusWarning = (liveState.isRecording || isBusy) && (
                        statusText.startsWith("转写提示") || statusText.startsWith("仅本地录音")
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isStatusWarning) AppColors.HighlightAmber else AppColors.TextSecondary,
                        maxLines = if (isStatusWarning) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (!liveState.isRecording && !isBusy) {
                        Spacer(Modifier.width(8.dp))
                        PillTag(
                            text = if (wf.realtimeAsrEnabled) "实时转写 开" else "仅录原声",
                            bgColor = if (wf.realtimeAsrEnabled) AppColors.Ink else AppColors.SurfaceMuted,
                            textColor = if (wf.realtimeAsrEnabled) Color.White else AppColors.TextSecondary,
                            onClick = {
                                viewModel.updateAppSettings { cur ->
                                    cur.copy(
                                        workflowSettings = cur.workflowSettings.copy(
                                            realtimeAsrEnabled = !cur.workflowSettings.realtimeAsrEnabled
                                        )
                                    )
                                }
                            }
                        )
                    }
                    if (liveState.triggeredByPenButton) {
                        Spacer(Modifier.width(6.dp))
                        PillTag(
                            text = "机身触发",
                            bgColor = AppColors.SuccessGreenBg,
                            textColor = AppColors.SuccessGreen
                        )
                    }
                    if (liveState.highlights.isNotEmpty() || liveState.finalizedSegments.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        PillTag(
                            text = "${liveState.highlights.size} 重点",
                            bgColor = if (liveState.highlights.isNotEmpty()) AppColors.HighlightAmberBg else AppColors.SurfaceMuted,
                            textColor = if (liveState.highlights.isNotEmpty()) AppColors.HighlightAmber else AppColors.TextSecondary
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = AppColors.Hairline)

                if (liveState.finalizedSegments.isEmpty() &&
                    liveState.highlights.isEmpty() &&
                    liveState.partialText.isBlank()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = when {
                                liveState.isStarting -> "正在启动录音..."
                                liveState.isStopping -> "正在保存录音..."
                                liveState.isRecording -> "正在聆听..."
                                else -> "准备就绪"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = AppColors.Ink
                        )
                    }
                } else {
                    val timelineItems: List<TimelineEntry> = remember(
                        liveState.finalizedSegments,
                        liveState.highlights
                    ) {
                        val list = mutableListOf<TimelineEntry>()
                        liveState.finalizedSegments.forEach { list.add(TimelineEntry.Segment(it.startMs, it)) }
                        liveState.highlights.forEach { list.add(TimelineEntry.Highlight(it.timestampMs, it)) }
                        list.sortedBy { it.timeMs }
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(timelineItems) { entry ->
                            when (entry) {
                                is TimelineEntry.Segment -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = HighlightPromptBuilder.formatTimestamp(entry.segment.startMs),
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = AppColors.TextTertiary
                                            )
                                            if (entry.segment.speakerLabel.isNotBlank()) {
                                                Text(
                                                    text = entry.segment.speakerLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = AppColors.LinkBlue
                                                )
                                            }
                                        }
                                        Text(
                                            text = entry.segment.text,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = AppColors.TextPrimary
                                        )
                                    }
                                }

                                is TimelineEntry.Highlight -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(AppColors.HighlightAmberBg)
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .height(26.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(AppColors.HighlightAmber)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${entry.highlight.label} · ${HighlightPromptBuilder.formatTimestamp(entry.highlight.timestampMs)}",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = AppColors.HighlightAmber
                                            )
                                            if (entry.highlight.note.isNotBlank()) {
                                                Text(
                                                    text = entry.highlight.note,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = AppColors.TextPrimary
                                                )
                                            }
                                        }
                                        Text(
                                            text = when (entry.highlight.triggerSource) {
                                                "VOLUME_KEY" -> "音量键"
                                                "PEN_TAP" -> "轻敲两下"
                                                "NOTIFICATION" -> "通知栏"
                                                else -> "手动"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = AppColors.HighlightAmber
                                        )
                                    }
                                }
                            }
                        }

                        if (liveState.partialText.isNotBlank()) {
                            item(key = "partial") {
                                Text(
                                    text = liveState.partialText,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = AppColors.TextTertiary
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---- Unified Minimalist Floating Studio Dock ----
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Slim symmetric waveform + crisp mono timer
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(26.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.Start),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    liveState.amplitudeHistory.takeLast(28).forEach { level ->
                        val barH = (4f + level * 22f).dp
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(barH)
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (liveState.isRecording) AppColors.Ink else AppColors.Hairline
                                )
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = HighlightPromptBuilder.formatTimestamp(liveState.elapsedMs),
                    fontSize = 20.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = if (liveState.isRecording) AppColors.Ink else AppColors.TextTertiary
                )
            }

            // Primary studio control bar
            if (!liveState.isRecording) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        onClick = {
                            if (!isBusy) {
                                onRequestPermissions()
                                viewModel.startLiveRecording()
                            }
                        },
                        enabled = !isBusy,
                        shape = CircleShape,
                        color = if (isBusy) AppColors.TextSecondary else AppColors.Ink,
                        modifier = Modifier.size(64.dp),
                        shadowElevation = 2.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isBusy) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(24.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.Mic,
                                    contentDescription = "开始录音",
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left: One-tap Highlight Bookmark pill
                    Surface(
                        onClick = {
                            viewModel.markLiveHighlight(label = selectedTag, triggerSource = "UI_BUTTON")
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = AppColors.HighlightAmberBg,
                        modifier = Modifier.height(48.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BookmarkAdd,
                                contentDescription = "标记重点",
                                tint = AppColors.HighlightAmber,
                                modifier = Modifier.size(19.dp)
                            )
                            Text(
                                text = "标重点",
                                style = MaterialTheme.typography.titleSmall,
                                color = AppColors.HighlightAmber
                            )
                        }
                    }

                    // Center: Crimson Stop button inside clean ring
                    Surface(
                        onClick = {
                            viewModel.stopLiveRecording { savedId ->
                                if (savedId != null) onOpenRecordingDetail(savedId)
                            }
                        },
                        shape = CircleShape,
                        color = AppColors.RecordCrimson,
                        modifier = Modifier.size(64.dp),
                        shadowElevation = 2.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Stop,
                                contentDescription = "停止录音",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }

                    // Right: Highlight with Tag/Note pill
                    Surface(
                        onClick = {
                            noteInput = ""
                            showNoteDialog = true
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = AppColors.Surface,
                        modifier = Modifier.height(48.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.EditNote,
                                contentDescription = "带备注标记",
                                tint = AppColors.Ink,
                                modifier = Modifier.size(19.dp)
                            )
                            Text(
                                text = "备注",
                                style = MaterialTheme.typography.titleSmall,
                                color = AppColors.Ink
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNoteDialog) {
        AlertDialog(
            onDismissRequest = { showNoteDialog = false },
            title = { Text("标记重点并备注") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(settings.highlightSettings.quickTags) { tag ->
                            FilterChip(
                                selected = selectedTag == tag,
                                onClick = { selectedTag = tag },
                                label = { Text(tag, style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it },
                        label = { Text("重点备注（将直接注入 AI 纪要）") },
                        placeholder = { Text("例如：下周三前定稿报价") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.markLiveHighlight(
                            label = selectedTag,
                            note = noteInput,
                            triggerSource = "UI_BUTTON"
                        )
                        showNoteDialog = false
                    }
                ) { Text("确认标记") }
            },
            dismissButton = {
                TextButton(onClick = { showNoteDialog = false }) { Text("取消") }
            }
        )
    }
}

private sealed class TimelineEntry(val timeMs: Long) {
    class Segment(
        timeMs: Long,
        val segment: com.chadyi.c1pro.data.db.TranscriptSegmentEntity
    ) : TimelineEntry(timeMs)

    class Highlight(
        timeMs: Long,
        val highlight: com.chadyi.c1pro.data.db.HighlightEntity
    ) : TimelineEntry(timeMs)
}
