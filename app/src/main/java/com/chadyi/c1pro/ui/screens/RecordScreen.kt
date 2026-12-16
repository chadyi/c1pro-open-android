package com.chadyi.c1pro.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.BluetoothConnected
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chadyi.c1pro.hardware.c1pro.BleConnectionState
import com.chadyi.c1pro.llm.HighlightPromptBuilder
import com.chadyi.c1pro.service.LiveAudioSource
import com.chadyi.c1pro.ui.AppViewModel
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
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    var selectedTag by remember(settings.highlightSettings.quickTags) {
        mutableStateOf(settings.highlightSettings.quickTags.firstOrNull() ?: "重点")
    }
    var showNoteDialog by remember { mutableStateOf(false) }
    var noteInput by remember { mutableStateOf("") }

    val listState = rememberLazyListState()
    LaunchedEffect(liveState.finalizedSegments.size, liveState.highlights.size, liveState.partialText) {
        val total = liveState.finalizedSegments.size + liveState.highlights.size
        if (total > 0) {
            listState.animateScrollToItem(total)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header: source selector & pen status badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = liveState.source == LiveAudioSource.C1_PRO_BLE,
                    onClick = { viewModel.selectLiveSource(LiveAudioSource.C1_PRO_BLE) },
                    enabled = !liveState.isRecording,
                    label = { Text("C1 Pro 蓝牙") }
                )
                FilterChip(
                    selected = liveState.source == LiveAudioSource.PHONE_MIC,
                    onClick = { viewModel.selectLiveSource(LiveAudioSource.PHONE_MIC) },
                    enabled = !liveState.isRecording,
                    label = { Text("手机麦克风") }
                )
            }

            Surface(
                onClick = onGoToDeviceTab,
                shape = RoundedCornerShape(20.dp),
                color = if (telemetry.connectionState == BleConnectionState.READY) {
                    AppColors.SuccessGreenBg
                } else {
                    AppColors.SurfaceMuted
                }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (telemetry.connectionState == BleConnectionState.READY) {
                            Icons.Outlined.BluetoothConnected
                        } else {
                            Icons.Outlined.BluetoothDisabled
                        },
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = if (telemetry.connectionState == BleConnectionState.READY) {
                            AppColors.SuccessGreen
                        } else {
                            AppColors.TextSecondary
                        }
                    )
                    val label = if (telemetry.connectionState == BleConnectionState.READY) {
                        val bat = if (telemetry.batteryPercent >= 0) " ${telemetry.batteryPercent}%" else ""
                        "已连$bat"
                    } else {
                        "未连接"
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (telemetry.connectionState == BleConnectionState.READY) {
                            AppColors.SuccessGreen
                        } else {
                            AppColors.TextSecondary
                        }
                    )
                }
            }
        }

        // Error banner
        liveState.errorMessage?.let { err ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = AppColors.DangerRedBg,
                border = BorderStroke(1.dp, AppColors.DangerRed.copy(alpha = 0.25f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.DangerRed,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { viewModel.clearLiveError() }) {
                        Text("关闭", color = AppColors.DangerRed)
                    }
                }
            }
        }

        // Recording Console Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = AppColors.Surface,
            border = BorderStroke(1.dp, AppColors.Border)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = HighlightPromptBuilder.formatTimestamp(liveState.elapsedMs),
                    fontSize = 36.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = if (liveState.isRecording) AppColors.TextPrimary else AppColors.TextSecondary
                )

                Text(
                    text = if (liveState.isRecording) {
                        liveState.asrStatus
                    } else {
                        "流式引擎：${settings.activeStreamingAsr().name}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextSecondary
                )

                // Clean waveform bars
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    liveState.amplitudeHistory.forEach { level ->
                        val h = (4f + level * 28f).dp
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(h)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    if (liveState.isRecording) AppColors.Primary else AppColors.Border
                                )
                        )
                    }
                }

                // Primary Record / Stop + Highlight actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            if (liveState.isRecording) {
                                viewModel.stopLiveRecording { savedId ->
                                    if (savedId != null) onOpenRecordingDetail(savedId)
                                }
                            } else {
                                onRequestPermissions()
                                viewModel.startLiveRecording()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (liveState.isRecording) AppColors.DangerRed else AppColors.Primary
                        )
                    ) {
                        Icon(
                            imageVector = if (liveState.isRecording) Icons.Outlined.Stop else Icons.Outlined.Mic,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (liveState.isRecording) "停止并保存" else "开始实时录音")
                    }

                    if (liveState.isRecording) {
                        Button(
                            onClick = {
                                viewModel.markLiveHighlight(
                                    label = selectedTag,
                                    triggerSource = "UI_BUTTON"
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.HighlightAmber)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BookmarkAdd,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("标记重点 (${liveState.highlights.size})")
                        }
                    }
                }

                if (liveState.isRecording) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LazyRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(settings.highlightSettings.quickTags) { tag ->
                                FilterChip(
                                    selected = selectedTag == tag,
                                    onClick = { selectedTag = tag },
                                    label = { Text(tag, style = MaterialTheme.typography.labelMedium) }
                                )
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        OutlinedButton(
                            onClick = {
                                noteInput = ""
                                showNoteDialog = true
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("带备注标记", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    if (settings.highlightSettings.volumeKeyEnabled) {
                        Text(
                            text = "息屏/后台按手机音量键可直接震动标记重点",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppColors.TextTertiary
                        )
                    }
                }
            }
        }

        // Live Streaming Transcript & Highlight Timeline
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(16.dp),
            color = AppColors.Surface,
            border = BorderStroke(1.dp, AppColors.Border)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("实时流式转写", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "${liveState.finalizedSegments.size} 段 · ${liveState.highlights.size} 处重点",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                HorizontalDivider(color = AppColors.Border)

                if (liveState.finalizedSegments.isEmpty() &&
                    liveState.highlights.isEmpty() &&
                    liveState.partialText.isBlank()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (liveState.isRecording) {
                                "等待语音输入... 录音笔蓝牙流每 1 秒推送一次 Opus 音频帧"
                            } else {
                                "点击上方「开始实时录音」即可边录边流式转写，并在关键处一键打重点。"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppColors.TextTertiary
                        )
                    }
                } else {
                    // Merge finalized segments and highlights chronologically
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
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(timelineItems) { entry ->
                            when (entry) {
                                is TimelineEntry.Segment -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                text = HighlightPromptBuilder.formatTimestamp(entry.segment.startMs),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontFamily = FontFamily.Monospace,
                                                color = AppColors.TextTertiary
                                            )
                                            if (entry.segment.speakerLabel.isNotBlank()) {
                                                Text(
                                                    text = entry.segment.speakerLabel,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = AppColors.Primary
                                                )
                                            }
                                        }
                                        Text(
                                            text = entry.segment.text,
                                            style = MaterialTheme.typography.bodyLarge
                                        )
                                    }
                                }

                                is TimelineEntry.Highlight -> {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = AppColors.HighlightAmberBg,
                                        border = BorderStroke(1.dp, AppColors.HighlightAmber.copy(alpha = 0.35f))
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(AppColors.HighlightAmber)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "[${HighlightPromptBuilder.formatTimestamp(entry.highlight.timestampMs)}] 重点标记 · ${entry.highlight.label}",
                                                    style = MaterialTheme.typography.titleSmall,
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
                                                    "NOTIFICATION" -> "通知栏"
                                                    else -> "手动"
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                color = AppColors.HighlightAmber
                                            )
                                        }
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
    }

    if (showNoteDialog) {
        AlertDialog(
            onDismissRequest = { showNoteDialog = false },
            title = { Text("添加带备注重点标记") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "当前时间：${HighlightPromptBuilder.formatTimestamp(liveState.elapsedMs)} · 标签：$selectedTag",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it },
                        label = { Text("重点备注（将直接注入 AI 纪要提示词）") },
                        placeholder = { Text("例如：下周三上线前需确认报价方案") },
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
                ) {
                    Text("确认标记")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNoteDialog = false }) {
                    Text("取消")
                }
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
