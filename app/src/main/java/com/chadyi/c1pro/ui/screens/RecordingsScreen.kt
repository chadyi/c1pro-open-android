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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chadyi.c1pro.data.db.RecordingListItem
import com.chadyi.c1pro.llm.HighlightPromptBuilder
import com.chadyi.c1pro.ui.AppViewModel
import com.chadyi.c1pro.ui.components.InsetDivider
import com.chadyi.c1pro.ui.components.PillTag
import com.chadyi.c1pro.ui.theme.AppColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecordingsScreen(
    viewModel: AppViewModel,
    onOpenDetail: (Long) -> Unit
) {
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<RecordingListItem?>(null) }

    val filtered = remember(recordings, query) {
        if (query.isBlank()) recordings
        else recordings.filter { it.title.contains(query.trim(), ignoreCase = true) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text("记录", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "${recordings.size} 条录音",
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextTertiary
            )
        }
        Spacer(Modifier.height(12.dp))

        // Borderless pill search bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(AppColors.SurfaceMuted)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = AppColors.TextTertiary
            )
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = "搜索录音标题...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppColors.TextTertiary
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = AppColors.TextPrimary),
                    cursorBrush = SolidColor(AppColors.Ink),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "清除",
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { query = "" },
                    tint = AppColors.TextTertiary
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (recordings.isEmpty()) {
                        "暂无录音记录。开始实时录音，或在「设备」页连接硬件/导入音频。"
                    } else {
                        "未找到匹配的录音"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextTertiary
                )
            }
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(18.dp),
                color = AppColors.Surface
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    itemsIndexed(filtered, key = { _, item -> item.id }) { idx, item ->
                        if (idx > 0) InsetDivider()
                        RecordingRow(
                            item = item,
                            onClick = { onOpenDetail(item.id) },
                            onDelete = { pendingDelete = item }
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除本地录音") },
            text = { Text("确认删除「${target.title}」及其转写、重点和纪要？不会删除录音笔内的原始文件。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteRecording(target.id)
                        pendingDelete = null
                    }
                ) { Text("删除", color = AppColors.DangerRed) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun RecordingRow(
    item: RecordingListItem,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val dateStr = remember(item.createdAtMs) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(item.createdAtMs))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 6.dp, top = 13.dp, bottom = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = dateStr,
                    fontSize = 12.sp,
                    color = AppColors.TextTertiary
                )
                Text(
                    text = HighlightPromptBuilder.formatTimestamp(item.durationMs),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = AppColors.TextSecondary
                )
                val sourceTag = when (item.sourceType) {
                    "C1PRO_BLE" -> "BLE 笔"
                    "EXT_MIC" -> "外置麦"
                    "C1PRO_USB" -> "USB"
                    "C1PRO_WIFI" -> "Wi-Fi"
                    else -> "手机麦"
                }
                PillTag(text = sourceTag)
                if (item.highlightCount > 0) {
                    PillTag(
                        text = "${item.highlightCount} 重点",
                        bgColor = AppColors.HighlightAmberBg,
                        textColor = AppColors.HighlightAmber
                    )
                }
                if (item.status == "TRANSCRIBING") {
                    PillTag(
                        text = "转写中",
                        bgColor = AppColors.LinkBlueBg,
                        textColor = AppColors.LinkBlue
                    )
                } else if (item.status == "SUMMARIZING") {
                    PillTag(
                        text = "整理中",
                        bgColor = AppColors.SuccessGreenBg,
                        textColor = AppColors.SuccessGreen
                    )
                } else if (item.hasSummary) {
                    PillTag(
                        text = "纪要",
                        bgColor = AppColors.LinkBlueBg,
                        textColor = AppColors.LinkBlue
                    )
                }
            }
        }
        IconButton(onClick = onDelete) {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = "删除",
                modifier = Modifier.size(18.dp),
                tint = AppColors.TextTertiary
            )
        }
    }
}
