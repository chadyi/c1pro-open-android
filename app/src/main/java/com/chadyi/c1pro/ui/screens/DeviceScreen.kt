package com.chadyi.c1pro.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.chadyi.c1pro.hardware.c1pro.BleConnectionState
import com.chadyi.c1pro.hardware.c1pro.C1ProProtocol
import com.chadyi.c1pro.llm.HighlightPromptBuilder
import com.chadyi.c1pro.ui.AppViewModel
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

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) viewModel.importFromUsbFolder(uri)
    }

    val singleFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importSingleAudioFile(uri)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ---- 1. C1 Pro BLE Connection & Telemetry ----
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = AppColors.Surface,
                border = BorderStroke(1.dp, AppColors.Border)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = telemetry.deviceName.ifBlank { "搜狗 AI 录音笔 C1 Pro" },
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = telemetry.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (telemetry.connectionState == BleConnectionState.READY) {
                                    AppColors.SuccessGreen
                                } else {
                                    AppColors.TextSecondary
                                }
                            )
                        }
                        if (telemetry.connectionState == BleConnectionState.READY) {
                            OutlinedButton(onClick = { viewModel.disconnectPen() }) {
                                Text("断开")
                            }
                        } else {
                            Button(
                                onClick = {
                                    onRequestPermissions()
                                    if (telemetry.connectionState == BleConnectionState.SCANNING) {
                                        viewModel.stopBleScan()
                                    } else {
                                        viewModel.startBleScan()
                                    }
                                }
                            ) {
                                Icon(Icons.Outlined.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (telemetry.connectionState == BleConnectionState.SCANNING) "停止扫描" else "扫描设备")
                            }
                        }
                    }

                    // Quick reconnect button if last device known
                    if (telemetry.connectionState == BleConnectionState.DISCONNECTED &&
                        settings.hardwareSettings.lastDeviceAddress.isNotBlank()
                    ) {
                        OutlinedButton(
                            onClick = {
                                onRequestPermissions()
                                viewModel.connectPen(
                                    settings.hardwareSettings.lastDeviceAddress,
                                    settings.hardwareSettings.lastDeviceName
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("重连上次设备 (${settings.hardwareSettings.lastDeviceAddress})")
                        }
                    }

                    // Scanned BLE list
                    if (scanned.isNotEmpty() && telemetry.connectionState != BleConnectionState.READY) {
                        HorizontalDivider(color = AppColors.Border)
                        scanned.forEach { dev ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(dev.name, style = MaterialTheme.typography.titleSmall)
                                    Text("${dev.address} · 信号 ${dev.rssi} dBm", style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton(onClick = { viewModel.connectPen(dev.address, dev.name) }) {
                                    Text("连接")
                                }
                            }
                        }
                    }

                    // Live telemetry metrics when connected
                    if (telemetry.connectionState == BleConnectionState.READY) {
                        HorizontalDivider(color = AppColors.Border)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MetricItem(
                                label = "电量",
                                value = if (telemetry.batteryPercent >= 0) {
                                    "${telemetry.batteryPercent}%" + if (telemetry.isCharging) " (充电中)" else ""
                                } else "--"
                            )
                            val freeGb = telemetry.freeStorageKb / (1024.0 * 1024.0)
                            val totalGb = telemetry.totalStorageKb / (1024.0 * 1024.0)
                            MetricItem(
                                label = "剩余空间",
                                value = if (telemetry.uDiskMounted) "U盘占用中" else "%.1f / %.1f GB".format(freeGb, totalGb)
                            )
                            MetricItem(
                                label = "固件",
                                value = telemetry.firmwareVersion.ifBlank { "--" }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.refreshPenStatus() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("刷新状态")
                            }
                            OutlinedButton(
                                onClick = { viewModel.syncPenTime() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("同步时间")
                            }
                        }
                    } else {
                        Text(
                            text = "首次配对提示：先关机，长按电源键约 5 秒至蓝灯闪烁进入配对模式；App 连接提示确认时短按一下电源键即可永久绑定当前本地 Token (${settings.hardwareSettings.bindToken})。",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppColors.TextTertiary
                        )
                    }
                }
            }
        }

        // ---- 2. Pen Hardware Controls (when READY) ----
        if (telemetry.connectionState == BleConnectionState.READY) {
            item {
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
                        Text("机身录音参数", style = MaterialTheme.typography.titleMedium)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("录音指示灯", style = MaterialTheme.typography.bodyLarge)
                                Text("控制机身录音时是否亮灯提示", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = telemetry.recLed == 1,
                                onCheckedChange = { checked ->
                                    viewModel.updatePenHardwareSettings(
                                        recLed = if (checked) 1 else 0,
                                        recScene = telemetry.recScene,
                                        recMode = telemetry.recMode
                                    )
                                }
                            )
                        }

                        Text("拾音场景", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1 to "会议/通用", 2 to "访谈", 3 to "演讲", 4 to "音乐").forEach { (id, label) ->
                                FilterChip(
                                    selected = telemetry.recScene == id,
                                    onClick = {
                                        viewModel.updatePenHardwareSettings(telemetry.recLed, id, telemetry.recMode)
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }

                        Text("录音模式", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0 to "标准模式", 1 to "高清模式").forEach { (mode, label) ->
                                FilterChip(
                                    selected = telemetry.recMode == mode,
                                    onClick = {
                                        viewModel.updatePenHardwareSettings(telemetry.recLed, telemetry.recScene, mode)
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
            }

            // ---- 3. Pen On-Device Recordings List (BLE Sync) ----
            item {
                Text(
                    text = "笔内录音文件 (${telemetry.penSessions.size}) · 蓝牙同步约 40 KB/s",
                    style = MaterialTheme.typography.titleSmall,
                    color = AppColors.TextSecondary
                )
            }

            downloadProgress?.let { dp ->
                if (!dp.isFinished) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = AppColors.PrimaryContainer
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val pct = if (dp.totalBytes > 0) (dp.receivedBytes * 100 / dp.totalBytes) else 0
                                Text(
                                    text = "正在同步会话 #${dp.sessionId}：$pct% (${dp.receivedBytes / 1024} / ${dp.totalBytes / 1024} KB)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AppColors.Primary
                                )
                                LinearProgressIndicator(
                                    progress = { (dp.receivedBytes.toFloat() / dp.totalBytes.coerceAtLeast(1)).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }

            if (telemetry.penSessions.isEmpty()) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = AppColors.Surface,
                        border = BorderStroke(1.dp, AppColors.Border)
                    ) {
                        Text(
                            text = if (telemetry.uDiskMounted) {
                                "当前处于 USB U盘模式，笔内文件列表需拔掉 USB 后通过蓝牙读取，或直接用下方 USB OTG 导入。"
                            } else {
                                "笔内暂无待同步的录音文件"
                            },
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = AppColors.TextTertiary
                        )
                    }
                }
            } else {
                items(telemetry.penSessions, key = { it.sessionId }) { session ->
                    val timeLabel = remember(session.sessionId) {
                        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                            .format(Date(session.sessionId.toLong() * 1000L))
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = AppColors.Surface,
                        border = BorderStroke(1.dp, AppColors.Border)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(timeLabel, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "约 ${HighlightPromptBuilder.formatTimestamp(session.estimatedDurationSec * 1000L)} · ${"%.2f".format(session.fileSizeBytes / (1024.0 * 1024.0))} MB (.AVO)",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            IconButton(onClick = { viewModel.downloadPenSession(session) }) {
                                Icon(Icons.Outlined.Download, contentDescription = "蓝牙同步并解码", tint = AppColors.Primary)
                            }
                            IconButton(onClick = { pendingDeletePenSession = session }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除笔端文件", tint = AppColors.DangerRed)
                            }
                        }
                    }
                }
            }
        }

        // ---- 4. Wi-Fi Fast Transfer Server ----
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = AppColors.Surface,
                border = BorderStroke(1.dp, AppColors.Border)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.Wifi, contentDescription = null, tint = AppColors.AccentTeal)
                            Text("Wi-Fi 快传服务 (端口 8081)", style = MaterialTheme.typography.titleMedium)
                        }
                        Switch(
                            checked = wifiState.isServerRunning,
                            onCheckedChange = { viewModel.toggleWifiFastTransferServer() }
                        )
                    }
                    Text(wifiState.lastMessageSummary, style = MaterialTheme.typography.bodySmall)
                    wifiState.batteryVoltageMv?.let { mv ->
                        Text(
                            text = "实测电池电压：${mv} mV (${"%.2f".format(mv / 1000.0)} V)",
                            style = MaterialTheme.typography.labelMedium,
                            color = AppColors.AccentTeal
                        )
                    }
                    Text(
                        text = "使用方式：开启开关 -> 待机下短按录音笔电源键开启热点 -> 手机连上笔热点（密码为机身完整 16 位 SN 号），笔端将自动连入本机 8081 端口。",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.TextTertiary
                    )
                }
            }
        }

        // ---- 5. USB-C OTG / Local Audio Import ----
        item {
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Outlined.Usb, contentDescription = null, tint = AppColors.Primary)
                        Text("USB-C OTG U盘极速导入", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = "超大长录音（如 5 小时会议）推荐直接用数据线将 C1 Pro 接入手机，选择 U 盘里的 RECORD 文件夹或单个 .WAV / .AVO 文件，App 自动解码导入本地库并支持离线转写。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { folderPicker.launch(null) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("选 RECORD 目录")
                        }
                        OutlinedButton(
                            onClick = { singleFilePicker.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("导入单个文件")
                        }
                    }
                }
            }
        }
    }

    pendingDeletePenSession?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeletePenSession = null },
            title = { Text("删除录音笔上的文件") },
            text = { Text("确认永久删除 C1 Pro 机内会话 #${target.sessionId}（约 ${"%.2f".format(target.fileSizeBytes / (1024.0 * 1024.0))} MB）？建议先确认已同步到手机本地。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deletePenSession(target.sessionId)
                    pendingDeletePenSession = null
                }) { Text("永久删除", color = AppColors.DangerRed) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePenSession = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun MetricItem(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}
