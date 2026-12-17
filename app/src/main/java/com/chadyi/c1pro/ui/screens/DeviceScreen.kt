package com.chadyi.c1pro.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.HeadsetMic
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chadyi.c1pro.hardware.c1pro.BleConnectionState
import com.chadyi.c1pro.hardware.c1pro.C1ProProtocol
import com.chadyi.c1pro.hardware.c1pro.PenWifiLinkStage
import com.chadyi.c1pro.hardware.core.DriverSupportLevel
import com.chadyi.c1pro.hardware.core.ExternalInputCategory
import com.chadyi.c1pro.hardware.core.HardwareDriverRegistry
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
    val context = LocalContext.current
    val telemetry by viewModel.penTelemetry.collectAsStateWithLifecycle()
    val scanned by viewModel.scannedDevices.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val wifiState by viewModel.wifiState.collectAsStateWithLifecycle()
    val wifiLink by viewModel.wifiLinkState.collectAsStateWithLifecycle()
    val audioInputs by viewModel.externalAudioInputs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    var pendingDeletePenSession by remember { mutableStateOf<C1ProProtocol.PenRecordingSession?>(null) }
    var showDriversCatalog by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.importFromUsbFolder(uri)
    }
    val singleFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importSingleAudioFile(uri)
    }

    val isReady = telemetry.connectionState == BleConnectionState.READY
    val knownSsn = telemetry.ssn.ifBlank { settings.hardwareSettings.lastKnownSsn }
    val wifiCreds = remember(knownSsn) { C1ProProtocol.deriveWifiCredentials(knownSsn) }
    val externalOnlyInputs = remember(audioInputs) { audioInputs.filter { it.isExternal } }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("多硬件设备中心", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "支持 BLE 专用录音笔、外置蓝牙/USB-C 麦克风与任意品牌 USB 录音笔导入",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextTertiary
                )
            }
        }

        // ---- 1. Hero BLE Dedicated Recorder Card ----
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
                                    text = telemetry.deviceName.ifBlank { "BLE 录音笔 (搜狗 C1 Pro)" },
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

        // ---- 2. Wi-Fi Fast Transfer (Auto-Discover & Direct Connect) ----
        item {
            GroupedSection(
                title = "Wi-Fi 极速快传（自动寻网直连）",
                footer = "C1 Pro 需通过机身触发开启热点：确保未录音且未插 USB 线，短按一下录音笔电源键，待电源灯呈「蓝灯闪烁」即表示热点已开启；传输完再短按电源键恢复绿灯蓝牙模式。"
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Wifi,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = if (wifiState.isPenConnected || wifiLink.stage == PenWifiLinkStage.CONNECTED) AppColors.SuccessGreen else AppColors.Ink
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    wifiState.isHandshakeReady -> "Wi-Fi 快传已连接就绪"
                                    wifiState.isPenConnected -> "笔端已接入 8081，握手中..."
                                    wifiLink.stage == PenWifiLinkStage.CONNECTED -> "已直连笔端热点，等待笔端握手"
                                    wifiLink.stage == PenWifiLinkStage.SEARCHING -> "正在寻找笔端热点..."
                                    telemetry.penWifiOpenActive -> "检测到笔端已开启热点（蓝灯闪烁）"
                                    else -> "未连接笔端 Wi-Fi 热点"
                                },
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = when {
                                    wifiState.isPenConnected -> {
                                        val volt = wifiState.batteryVoltageMv?.let { " · ${it}mV" } ?: ""
                                        "${wifiState.lastMessageSummary}$volt"
                                    }
                                    wifiLink.stage != PenWifiLinkStage.IDLE -> wifiLink.statusText
                                    telemetry.penWifiNotice.isNotBlank() -> telemetry.penWifiNotice
                                    else -> wifiState.lastMessageSummary
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = AppColors.TextSecondary
                            )
                        }
                    }

                    // Show derived SSID & WPA2 Password (SN last 8 digits) with one-tap Copy
                    if (wifiCreds != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = AppColors.Background,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "热点名：${wifiCreds.ssid}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AppColors.Ink
                                    )
                                    Text(
                                        text = "密码（SN后8位）：${wifiCreds.password}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = AppColors.TextSecondary
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("PenWifiPassword", wifiCreds.password))
                                        Toast.makeText(context, "已复制 Wi-Fi 密码：${wifiCreds.password}", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Icon(Icons.Outlined.ContentCopy, contentDescription = "复制密码", modifier = Modifier.size(18.dp), tint = AppColors.Ink)
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "尚未获取录音笔 SN 号：请先蓝牙连接一次 C1 Pro，App 会自动记住专属热点名与密码。",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppColors.TextTertiary
                        )
                    }

                    // Primary one-tap direct search & connect button (BSSID + post-DHCP IPv4 rebind)
                    Button(
                        onClick = {
                            onRequestPermissions()
                            viewModel.connectPenWifiDirect(hiddenOrFuzzyMode = false)
                        },
                        enabled = wifiCreds != null && wifiLink.stage != PenWifiLinkStage.SEARCHING,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.Ink),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (wifiLink.stage == PenWifiLinkStage.SEARCHING) "正在自动寻网连接..." else "自动寻找并直连笔端 Wi-Fi",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    // Recommended Android 11+ System Wi-Fi Save (avoids MIUI/ColorOS/OriginOS P2P drop!)
                    OutlinedButton(
                        onClick = {
                            onRequestPermissions()
                            try {
                                context.startActivity(viewModel.prepareSystemWifiSaveAndWatch())
                            } catch (_: Exception) {
                            }
                        },
                        enabled = wifiCreds != null,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("免密写入系统 Wi-Fi 并自动绑定（推荐 · 防秒断）", style = MaterialTheme.typography.labelMedium)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                onRequestPermissions()
                                viewModel.connectPenWifiDirect(hiddenOrFuzzyMode = true)
                            },
                            enabled = wifiCreds != null,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Text("隐藏热点强连", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                try {
                                    context.startActivity(viewModel.startPassiveWifiWatchAndOpenSettings())
                                } catch (_: Exception) {
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Text("系统 Wi-Fi 设置", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    // Live Wi-Fi diagnostic log for instant troubleshooting
                    if (wifiLink.diagnostics.isNotEmpty() || wifiLink.boundLocalIpv4.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = AppColors.Background,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (wifiLink.boundLocalIpv4.isNotBlank()) {
                                    Text(
                                        text = "本机IP: ${wifiLink.boundLocalIpv4}  网关: ${wifiLink.gatewayIpv4.ifBlank { "--" }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = AppColors.SuccessGreen
                                    )
                                }
                                wifiLink.diagnostics.takeLast(4).forEach { line ->
                                    Text(
                                        text = line,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = AppColors.TextTertiary
                                    )
                                }
                            }
                        }
                    }

                    if (wifiLink.stage == PenWifiLinkStage.CONNECTED || wifiState.isServerRunning) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (wifiState.isHandshakeReady) {
                                TextButton(onClick = { viewModel.requestWifiFileList() }) {
                                    Text("刷新 Wi-Fi 列表", color = AppColors.Ink)
                                }
                            } else {
                                Spacer(Modifier.width(1.dp))
                            }
                            TextButton(
                                onClick = {
                                    viewModel.disconnectPenWifi()
                                    if (wifiState.isServerRunning) viewModel.toggleWifiFastTransferServer()
                                }
                            ) {
                                Text("断开热点并恢复上网", color = AppColors.DangerRed)
                            }
                        }
                    }
                }

                // Active Wi-Fi download progress
                wifiState.activeDownloadProgress?.let { dp ->
                    if (!dp.isFinished) {
                        InsetDivider()
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val pct = if (dp.totalBytes > 0) (dp.receivedBytes * 100 / dp.totalBytes) else 0
                            Text("Wi-Fi 极速拉取中 $pct% (${dp.receivedBytes / 1024} / ${dp.totalBytes / 1024} KB)", style = MaterialTheme.typography.labelMedium)
                            LinearProgressIndicator(
                                progress = { (dp.receivedBytes.toFloat() / dp.totalBytes.coerceAtLeast(1)).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                                color = AppColors.SuccessGreen
                            )
                        }
                    }
                }

                // Wi-Fi Sessions List when connected
                if (wifiState.wifiSessions.isNotEmpty()) {
                    InsetDivider()
                    wifiState.wifiSessions.forEachIndexed { idx, session ->
                        if (idx > 0) InsetDivider()
                        val timeLabel = remember(session.sessionId) {
                            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                                .format(Date(session.sessionId.toLong() * 1000L))
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(timeLabel, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "Wi-Fi · ${HighlightPromptBuilder.formatTimestamp(session.estimatedDurationSec * 1000L)} · ${"%.1f".format(session.fileSizeBytes / (1024.0 * 1024.0))} MB",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Surface(
                                onClick = { viewModel.downloadPenSessionOverWifi(session) },
                                shape = RoundedCornerShape(999.dp),
                                color = AppColors.Ink
                            ) {
                                Text(
                                    text = "快传拉取",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---- 3. Pen On-Device Sessions (BLE Sync when connected) ----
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
                                Text("蓝牙同步中 $pct% (${dp.receivedBytes / 1024} / ${dp.totalBytes / 1024} KB)", style = MaterialTheme.typography.labelMedium)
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

            // ---- 4. Pen Hardware Settings ----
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

        // ---- 5. Generic External Microphones (Bluetooth Headset / Lavalier / USB-C UAC) ----
        item {
            GroupedSection(
                title = "外置麦克风（蓝牙耳机 / 领夹麦 / USB-C 麦）",
                footer = "连接 DJI Mic、Rode、USB-C 外置声卡或任意蓝牙耳机后，点选即可在「录音 -> 外置麦」直接实时流式转写。"
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (externalOnlyInputs.isEmpty()) "当前未检测到外置音频输入" else "已检测到 ${externalOnlyInputs.size} 个外置麦克风",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.TextSecondary
                    )
                    TextButton(onClick = { viewModel.refreshExternalAudioInputs() }) {
                        Text("刷新列表", style = MaterialTheme.typography.labelMedium, color = AppColors.Ink)
                    }
                }

                if (externalOnlyInputs.isNotEmpty()) {
                    externalOnlyInputs.forEach { dev ->
                        InsetDivider()
                        val selected = settings.hardwareSettings.selectedExternalInputId == dev.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.selectExternalInputDevice(dev.id) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = when (dev.category) {
                                    ExternalInputCategory.USB_AUDIO -> Icons.Outlined.Usb
                                    ExternalInputCategory.BLUETOOTH_MIC -> Icons.Outlined.HeadsetMic
                                    else -> Icons.Outlined.Mic
                                },
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = if (selected) AppColors.SuccessGreen else AppColors.Ink
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(dev.name, style = MaterialTheme.typography.bodyLarge)
                                Text(dev.category.label, style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
                            }
                            PillTag(
                                text = if (selected) "已选用" else "选用",
                                bgColor = if (selected) AppColors.SuccessGreenBg else AppColors.SurfaceMuted,
                                textColor = if (selected) AppColors.SuccessGreen else AppColors.Ink
                            )
                        }
                    }
                }
            }
        }

        // ---- 6. Universal USB Mass Storage & Multi-Format Audio Import ----
        item {
            GroupedSection(
                title = "通用 USB 录音笔与多格式音频导入",
                footer = "兼容搜狗 C1 Pro、索尼、讯飞、爱国者、奥林巴斯、飞利浦等所有 U盘录音笔及手机本地音频，自动硬件解码转 16kHz WAV。"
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
                        Text("USB-C U盘目录批量导入", style = MaterialTheme.typography.bodyLarge)
                        Text("选择任意录音笔的 RECORD / VOICE 文件夹", style = MaterialTheme.typography.bodySmall)
                    }
                    PillTag(text = "打开", bgColor = AppColors.SurfaceMuted, textColor = AppColors.Ink)
                }
                InsetDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { singleFilePicker.launch(arrayOf("audio/*", "*/*")) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Usb, contentDescription = null, modifier = Modifier.size(20.dp), tint = AppColors.Ink)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("导入单个多格式音频文件", style = MaterialTheme.typography.bodyLarge)
                        Text("支持 WAV / AVO / MP3 / M4A / OPUS / OGG / FLAC", style = MaterialTheme.typography.bodySmall)
                    }
                    PillTag(text = "选择", bgColor = AppColors.SurfaceMuted, textColor = AppColors.Ink)
                }
            }
        }

        // ---- 7. Open Multi-Hardware Driver Registry ----
        item {
            GroupedSection(
                title = "开源多硬件驱动架构",
                footer = "所有硬件均复用同一套本地离线转写、声纹分离、重点标记与大模型纪要引擎，后续可持续通过插件驱动接入更多开放协议硬件。"
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showDriversCatalog = !showDriversCatalog }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Memory, contentDescription = null, modifier = Modifier.size(20.dp), tint = AppColors.Ink)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("查看已内置与规划适配的硬件驱动", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "已内置 ${HardwareDriverRegistry.activeDrivers().size} 类 · 开源路线图 ${HardwareDriverRegistry.roadmapDrivers().size} 类",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    PillTag(
                        text = if (showDriversCatalog) "收起" else "展开",
                        bgColor = AppColors.SurfaceMuted,
                        textColor = AppColors.Ink
                    )
                }

                if (showDriversCatalog) {
                    HardwareDriverRegistry.allDrivers.forEach { driver ->
                        InsetDivider()
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(driver.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(8.dp))
                                PillTag(
                                    text = driver.supportLevel.badge,
                                    bgColor = when (driver.supportLevel) {
                                        DriverSupportLevel.VERIFIED -> AppColors.SuccessGreenBg
                                        DriverSupportLevel.BUILT_IN -> AppColors.SurfaceMuted
                                        DriverSupportLevel.ROADMAP -> AppColors.HighlightAmberBg
                                    },
                                    textColor = when (driver.supportLevel) {
                                        DriverSupportLevel.VERIFIED -> AppColors.SuccessGreen
                                        DriverSupportLevel.BUILT_IN -> AppColors.Ink
                                        DriverSupportLevel.ROADMAP -> AppColors.HighlightAmber
                                    }
                                )
                            }
                            Text(driver.description, style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
                            if (driver.protocolSpec.isNotBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Outlined.SettingsEthernet, contentDescription = null, modifier = Modifier.size(13.dp), tint = AppColors.TextTertiary)
                                    Text(driver.protocolSpec, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = AppColors.TextTertiary)
                                }
                            }
                        }
                    }
                }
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
