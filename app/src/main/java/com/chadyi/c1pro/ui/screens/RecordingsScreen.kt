package com.chadyi.c1pro.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chadyi.c1pro.data.db.RecordingListItem
import com.chadyi.c1pro.llm.HighlightPromptBuilder
import com.chadyi.c1pro.ui.AppViewModel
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
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜索录音标题...") },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (recordings.isEmpty()) {
                        "暂无录音记录。可点击底部「录音」实时录制，或在「设备」同步/导入 C1 Pro 文件。"
                    } else {
                        "未找到匹配的录音"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextTertiary
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.id }) { item ->
                    RecordingCard(
                        item = item,
                        onClick = { onOpenDetail(item.id) },
                        onDelete = { pendingDelete = item }
                    )
                }
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除本地录音") },
            text = { Text("确认删除「${target.title}」及其转写、重点标记和会议纪要？此操作不会删除录音笔内的原始文件。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteRecording(target.id)
                        pendingDelete = null
                    }
                ) {
                    Text("删除", color = AppColors.DangerRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun RecordingCard(
    item: RecordingListItem,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val dateStr = remember(item.createdAtMs) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(item.createdAtMs))
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = AppColors.Surface,
        border = BorderStroke(1.dp, AppColors.Border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(dateStr, style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = HighlightPromptBuilder.formatTimestamp(item.durationMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.TextSecondary
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = AppColors.SurfaceMuted
                    ) {
                        Text(
                            text = when (item.sourceType) {
                                "C1PRO_BLE" -> "C1 Pro 蓝牙"
                                "C1PRO_USB" -> "U盘导入"
                                "C1PRO_WIFI" -> "Wi-Fi 快传"
                                else -> "手机麦"
                            },
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = AppColors.TextSecondary
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (item.highlightCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = AppColors.HighlightAmberBg
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Bookmark,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                    tint = AppColors.HighlightAmber
                                )
                                Text(
                                    text = "${item.highlightCount} 重点",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AppColors.HighlightAmber
                                )
                            }
                        }
                    }
                    if (item.hasSummary) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = AppColors.PrimaryContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                    tint = AppColors.Primary
                                )
                                Text(
                                    text = "已生成纪要",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AppColors.Primary
                                )
                            }
                        }
                    } else if (item.segmentCount > 0) {
                        Text(
                            text = "${item.segmentCount} 段转写",
                            style = MaterialTheme.typography.labelMedium,
                            color = AppColors.TextTertiary
                        )
                    }
                }
            }

            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "删除",
                    tint = AppColors.TextTertiary
                )
            }
        }
    }
}
