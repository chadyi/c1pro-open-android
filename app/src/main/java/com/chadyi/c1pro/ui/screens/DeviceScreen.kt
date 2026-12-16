package com.chadyi.c1pro.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chadyi.c1pro.hardware.c1pro.BleConnectionState
import com.chadyi.c1pro.hardware.c1pro.C1ProProtocol
import com.chadyi.c1pro.llm.HighlightPromptBuilder
import com.chadyi.c1pro.ui.AppViewModel
import com.chadyi.c1pro.ui.components.GroupedSection
import com.chadyi.c1pro.ui.components.GroupedSwitchRow
import com.chadyi.c1pro.ui.components.InsetDivider
import com.chadyi.c1pro.ui.components.PillTag
import com.chadyi.c1pro.ui.components.SegmentedPillBar
import com.chadyi.c1pro.ui.components.StatusDot
import com.chadyi.c1pro.ui.theme.AppColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DeviceScreen(
    viewModel: AppViewModel,
    onRequestPermissions: () -> Unit
) {
    val telemetry by viewModel.penTelemetry.collectAsStateWithLifecycle()
    val scanned by viewModel.scannedDevices.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val wifiState by viewModel.wifiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    var pendingDeletePenSession by remember { mutableStateOf<C1ProProtocol.PenRecordingSession?>(null) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.importFromUsbFolder(uri)
    }
    val singleFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importSingleAudioFile(uri)
    }

    val isReady = telemetry.connectionState == BleConnectionState.READY

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("设备", style = MaterialTheme.typography.headlineSmall)
        }

        // ---- 1. Hero C1 Pro Hardware Card ----
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = AppColors.Surface
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(if (isReady) AppColors.Ink else AppColors.SurfaceMuted),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.GraphicEq,
                                contentDescription = null,
                                tint = if (isReady) Color.White else AppColors.TextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = telemetry.deviceName.ifBlank { "搜狗 C1 Pro" },
                                    style = MaterialTheme.typography.titleMedium
                                )
                                StatusDot(if (isReady) AppColors.SuccessGreen else AppColors.TextTertiary)
                            }
                            Text(
                                text = telemetry.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = AppColors.TextSecondary
                            )
                        }

                        Button(
                            onClick = {
                                if (isReady) {
                                    viewModel.disconnectPen()
                                } else {
                                    onRequestPermissions()
                                    if (telemetry.connectionState == BleConnectionState.SCANNING) {
                                        viewModel.stopBleScan()
                                    } else {
                                        viewModel.startBleScan()
                                    }
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isReady) AppColors.SurfaceMuted else AppColors.Ink,
                                contentColor = if (isReady) AppColors.Ink else Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = when {
                                    isReady -> "断开"
                                    telemetry.connectionState == BleConnectionState.SCANNING -> "停止"
                                    else -> "扫描"
                                },
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }

                    if (!isReady && settings.hardwareSettings.lastDeviceAddress.isNotBlank()) {
                        Surface(
                            onClick = {
                                onRequestPermissions()
                                viewModel.connectPen(
                                    settings.hardwareSettings.lastDeviceAddress,
                                    settings.hardwareSettings.lastDeviceName
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = AppColors.SurfaceMuted,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Outlined.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp), tint = AppColors.Ink)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "一键重连 ${settings.hardwareSettings.lastDeviceAddress}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AppColors.Ink
                                )
                            }
                        }
                    }

                    if (scanned.isNotEmpty() && !isReady) {
                        Column {
                            scanned.forEachIndexed { idx, dev ->
                                if (idx > 0) InsetDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { viewModel.connectPen(dev.address, dev.name) }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(dev.name, style = MaterialTheme.typography.titleSmall)
                                        Text("${dev.address} · ${dev.rssi} dBm", style = MaterialTheme.typography.bodySmall)
                                    }
                                    PillTag(text = "连接", bgColor = AppColors.Ink, textColor = Color.White)
                                }
                            }
                        }
                    }

                    if (isReady) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(AppColors.Background)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val batText = if (telemetry.batteryPercent >= 0) {
                                "${telemetry.batteryPercent}%" + if (telemetry.isCharging) " 充" else ""
                            } else "--"
                            val freeGb = telemetry.freeStorageKb / (1024.0 * 1024.0)
                            val totalGb = telemetry.totalStorageKb / (1024.0 * 1024.0)
                            val storeText = if (telemetry.uDiskMounted) "U盘中" else "%.1f/%.0fGB".format(freeGb, totalGb)
                            MetricCol("电量", batText)
                            MetricCol("剩余空间", storeText)
                            MetricCol("固件", telemetry.firmwareVersion.ifBlank { "--" })
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                onClick = { viewModel.refreshPenStatus() },
                                shape = RoundedCornerShape(10.dp),
                                color = AppColors.SurfaceMuted,
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 9.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppColors.Ink)
                                    Spacer(Modifier.width(5.dp))
                                    Text("刷新状态", style = MaterialTheme.typography.labelMedium, color = AppColors.Ink)
                                }
                            }
                            Surface(
                                onClick = { viewModel.syncPenTime() },
                                shape = RoundedCornerShape(10.dp),
                                color = AppColors.SurfaceMuted,
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 9.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Outlined.Schedule, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppColors.Ink)
                                    Spacer(Modifier.width(5.dp))
                                    Text("同步时间", style = MaterialTheme.typography.labelMedium, color = AppColors.Ink)
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "首次绑定：关机后长按电源键 5 秒至蓝灯闪烁 -> 点击扫描连接 -> 提示确认时短按电源键即可永久绑定。",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppColors.TextTertiary
                        )
                    }
                }
            }
        }

        // ---- 2. Pen On-Device Sessions (when connected) ----
        if (isReady) {
            item {
                GroupedSection(
                    title = "笔内录音（${telemetry.penSessions.size} 条 · 蓝牙同步）",
                    footer = if (telemetry.uDiskMounted) "当前处于 USB U盘模式，请拔线读取或用下方 USB 导入。" else null
                ) {
                    downloadProgress?.let { dp ->
                        if (!dp.isFinished) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val pct = if (dp.totalBytes > 0) (dp.receivedBytes * 100 / dp.totalBytes) else 0
                                Text("同步中 #$pct% (${dp.receivedBytes / 1024} / ${dp.totalBytes / 1024} KB)", style = MaterialTheme.typography.labelMedium)
                                LinearProgressIndicator(
                                    progress = { (dp.receivedBytes.toFloat() / dp.totalBytes.coerceAtLeast(1)).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                                    color = AppColors.Ink
                                )
                            }
                            InsetDivider()
                        }
                    }

                    if (telemetry.penSessions.isEmpty()) {
                        Text(
                            text = "笔内暂无录音文件",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = AppColors.TextTertiary
                        )
                    } else {
                        telemetry.penSessions.forEachIndexed { idx, session ->
                            if (idx > 0) InsetDivider()
                            val timeLabel = remember(session.sessionId) {
                                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                                    .format(Date(session.sessionId.toLong() * 1000L))
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(timeLabel, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "${HighlightPromptBuilder.formatTimestamp(session.estimatedDurationSec * 1000L)} · ${"%.1f".format(session.fileSizeBytes / (1024.0 * 1024.0))} MB",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                IconButton(onClick = { viewModel.downloadPenSession(session) }) {
                                    Icon(Icons.Outlined.Download, contentDescription = "下载", modifier = Modifier.size(19.dp), tint = AppColors.Ink)
                                }
                                IconButton(onClick = { pendingDeletePenSession = session }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(19.dp), tint = AppColors.TextTertiary)
                                }
                            }
                        }
                    }
                }
            }

            // ---- 3. Pen Hardware Settings ----
            item {
                GroupedSection(title = "机身拾音参数") {
                    GroupedSwitchRow(
                        title = "录音指示灯",
                        subtitle = "录音期间机身灯亮起提示",
                        checked = telemetry.recLed == 1,
                        onCheckedChange = { checked ->
                            viewModel.updatePenHardwareSettings(if (checked) 1 else 0, telemetry.recScene, telemetry.recMode)
                        }
                    )
                    InsetDivider()
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("拾音场景", style = MaterialTheme.typography.bodyMedium, color = AppColors.Ink)
                        SegmentedPillBar(
                            options = listOf("会议", "访谈", "演讲", "音乐"),
                            selectedIndex = (telemetry.recScene - 1).coerceIn(0, 3),
                            onSelected = { idx ->
                                viewModel.updatePenHardwareSettings(telemetry.recLed, idx + 1, telemetry.recMode)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    InsetDivider()
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("录音质量", style = MaterialTheme.typography.bodyMedium, color = AppColors.Ink)
                        SegmentedPillBar(
                            options = listOf("标准模式", "高清模式"),
                            selectedIndex = telemetry.recMode.coerceIn(0, 1),
                            onSelected = { idx ->
                                viewModel.updatePenHardwareSettings(telemetry.recLed, telemetry.recScene, idx)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        // ---- 4. Fast Transfer & USB OTG Import ----
        item {
            GroupedSection(
                title = "高速导入与 Wi-Fi 快传",
                footer = "数小时长录音建议直接用 USB-C 线接入手机，点上方选 RECORD 目录秒速导入。"
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { folderPicker.launch(null) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp), tint = AppColors.Ink)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("USB-C U盘批量导入", style = MaterialTheme.typography.bodyLarge)
                        Text("选择 C1 Pro U盘中的 RECORD 文件夹", style = MaterialTheme.typography.bodySmall)
                    }
                    PillTag(text = "打开", bgColor = AppColors.SurfaceMuted, textColor = AppColors.Ink)
                }
                InsetDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { singleFilePicker.launch(arrayOf("*/*")) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Usb, contentDescription = null, modifier = Modifier.size(20.dp), tint = AppColors.Ink)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("导入单个音频文件", style = MaterialTheme.typography.bodyLarge)
                        Text("支持 .WAV 或 C1 Pro 原生 .AVO（自动 Opus 解码）", style = MaterialTheme.typography.bodySmall)
                    }
                    PillTag(text = "选择", bgColor = AppColors.SurfaceMuted, textColor = AppColors.Ink)
                }
                InsetDivider()
                GroupedSwitchRow(
                    title = "Wi-Fi 快传服务 (端口 8081)",
                    subtitle = wifiState.batteryVoltageMv?.let { "${wifiState.lastMessageSummary} · ${it}mV" } ?: wifiState.lastMessageSummary,
                    checked = wifiState.isServerRunning,
                    onCheckedChange = { viewModel.toggleWifiFastTransferServer() }
                )
            }
        }
    }

    pendingDeletePenSession?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeletePenSession = null },
            title = { Text("删除笔内文件") },
            text = { Text("确认永久删除 C1 Pro 机内会话 #${target.sessionId}？") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deletePenSession(target.sessionId)
                    pendingDeletePenSession = null
                }) { Text("删除", color = AppColors.DangerRed) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePenSession = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun MetricCol(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = AppColors.TextTertiary)
        Text(value, style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace)
    }
}
