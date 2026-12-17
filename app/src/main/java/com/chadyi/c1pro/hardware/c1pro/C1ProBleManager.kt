package com.chadyi.c1pro.hardware.c1pro

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream

enum class BleConnectionState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    HANDSHAKING,
    WAITING_PAIR_CONFIRM,
    READY
}

data class ScannedPenDevice(
    val name: String,
    val address: String,
    val rssi: Int
)

data class PenTelemetry(
    val connectionState: BleConnectionState = BleConnectionState.DISCONNECTED,
    val deviceName: String = "",
    val deviceAddress: String = "",
    val ssn: String = "",
    val firmwareVersion: String = "",
    val protocolVersion: Int = 0,
    val isBound: Boolean = false,
    val batteryPercent: Int = -1,
    val isCharging: Boolean = false,
    val totalStorageKb: Long = 0L,
    val freeStorageKb: Long = 0L,
    val uDiskMounted: Boolean = false,
    val recLed: Int = 0,
    val recScene: Int = 1,
    val recMode: Int = 0,
    val isRecordingOnPen: Boolean = false,
    val activePenSessionId: Int? = null,
    val penWifiOpenActive: Boolean = false,
    val penWifiNotice: String = "",
    val statusMessage: String = "未连接录音笔",
    val penSessions: List<C1ProProtocol.PenRecordingSession> = emptyList()
)

data class DownloadProgress(
    val sessionId: Int,
    val receivedBytes: Int,
    val totalBytes: Int,
    val isFinished: Boolean = false,
    val error: String? = null
)

@SuppressLint("MissingPermission")
class C1ProBleManager(private val context: Context) {

    companion object {
        private const val TAG = "C1ProBleManager"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager.adapter

    private val _telemetry = MutableStateFlow(PenTelemetry())
    val telemetry: StateFlow<PenTelemetry> = _telemetry.asStateFlow()

    private val _scannedDevices = MutableStateFlow<List<ScannedPenDevice>>(emptyList())
    val scannedDevices: StateFlow<List<ScannedPenDevice>> = _scannedDevices.asStateFlow()

    private val _liveAudioChunks = MutableSharedFlow<C1ProProtocol.BlePacket.AudioChunk>(
        replay = 0,
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val liveAudioChunks: SharedFlow<C1ProProtocol.BlePacket.AudioChunk> = _liveAudioChunks.asSharedFlow()

    private val _downloadProgress = MutableStateFlow<DownloadProgress?>(null)
    val downloadProgress: StateFlow<DownloadProgress?> = _downloadProgress.asStateFlow()

    private val _penEvents = MutableSharedFlow<C1ProProtocol.BlePacket>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val penEvents: SharedFlow<C1ProProtocol.BlePacket> = _penEvents.asSharedFlow()

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var notifyChar: BluetoothGattCharacteristic? = null

    private var currentBindToken: String = C1ProProtocol.deriveBindToken()
    private val writeQueue = Channel<ByteArray>(capacity = 128)
    private var writeWorkerJob: Job? = null
    private var scanTimeoutJob: Job? = null

    // Sync/download tracking
    @Volatile
    private var activeDownloadSessionId: Int? = null
    private var activeDownloadStream: FileOutputStream? = null
    private var activeDownloadReceived: Int = 0
    private var activeDownloadExpected: Int = 0
    private var downloadDeferred: CompletableDeferred<Boolean>? = null

    // Session listing accumulator & serialized BLE command synchronization
    private val bleOpMutex = Mutex()
    private val sessionsBuffer = mutableListOf<C1ProProtocol.PenRecordingSession>()
    private var recordStartDeferred: CompletableDeferred<Int?>? = null
    private var recordStopDeferred: CompletableDeferred<C1ProProtocol.BlePacket.RecordStopped?>? = null
    private var syncFileHeadDeferred: CompletableDeferred<Boolean>? = null
    private var deleteDeferred: CompletableDeferred<Boolean>? = null

    init {
        startWriteWorker()
    }

    private fun startWriteWorker() {
        writeWorkerJob?.cancel()
        writeWorkerJob = scope.launch {
            for (payload in writeQueue) {
                val g = gatt ?: continue
                val ch = writeChar ?: continue
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeCharacteristic(ch, payload, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
                    } else {
                        @Suppress("DEPRECATION")
                        ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                        @Suppress("DEPRECATION")
                        ch.value = payload
                        @Suppress("DEPRECATION")
                        g.writeCharacteristic(ch)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "BLE write failed: ${e.message}")
                }
                delay(28)
            }
        }
    }

    private fun enqueueCommand(cmd: ByteArray) {
        writeQueue.trySend(cmd)
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val name = result.scanRecord?.deviceName ?: device.name ?: return
            val matchesC1 = name.contains("C1", ignoreCase = true) ||
                name.contains("Sogou", ignoreCase = true) ||
                name.contains("搜狗", ignoreCase = true) ||
                result.scanRecord?.serviceUuids?.any { it.uuid == C1ProProtocol.SERVICE_UUID } == true

            if (!matchesC1) return
            val entry = ScannedPenDevice(name = name, address = device.address, rssi = result.rssi)
            _scannedDevices.update { current ->
                val filtered = current.filterNot { it.address == entry.address }
                (filtered + entry).sortedByDescending { it.rssi }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            _telemetry.update {
                it.copy(
                    connectionState = BleConnectionState.DISCONNECTED,
                    statusMessage = "蓝牙扫描失败 (code=$errorCode)"
                )
            }
        }
    }

    fun startScan(durationMs: Long = 10_000L) {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null || adapter?.isEnabled != true) {
            _telemetry.update { it.copy(statusMessage = "请先开启手机蓝牙") }
            return
        }
        stopScan()
        _scannedDevices.value = emptyList()
        _telemetry.update {
            it.copy(
                connectionState = if (it.connectionState == BleConnectionState.READY) it.connectionState else BleConnectionState.SCANNING,
                statusMessage = "正在扫描搜狗 C1 Pro 录音笔..."
            )
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, scanCallback)
        scanTimeoutJob = scope.launch {
            delay(durationMs)
            stopScan()
        }
    }

    fun stopScan() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        try {
            adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Exception) {
        }
        if (_telemetry.value.connectionState == BleConnectionState.SCANNING) {
            _telemetry.update {
                it.copy(
                    connectionState = BleConnectionState.DISCONNECTED,
                    statusMessage = if (_scannedDevices.value.isEmpty()) "未发现录音笔，请确保已开机" else "请选择设备连接"
                )
            }
        }
    }

    fun connect(address: String, bindToken: String) {
        stopScan()
        currentBindToken = bindToken.ifBlank { C1ProProtocol.deriveBindToken() }
        val device: BluetoothDevice = try {
            adapter?.getRemoteDevice(address)
        } catch (_: Exception) {
            null
        } ?: run {
            _telemetry.update { it.copy(statusMessage = "无效蓝牙地址: $address") }
            return
        }

        disconnectInternal(updateState = false)
        _telemetry.update {
            it.copy(
                connectionState = BleConnectionState.CONNECTING,
                deviceAddress = address,
                deviceName = device.name ?: it.deviceName.ifBlank { "C1 Pro" },
                statusMessage = "正在连接 ${device.name ?: address}..."
            )
        }

        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
        disconnectInternal(updateState = true)
    }

    private fun disconnectInternal(updateState: Boolean) {
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Exception) {
        }
        gatt = null
        writeChar = null
        notifyChar = null
        closeActiveDownload(success = false, error = "连接已断开")
        if (updateState) {
            _telemetry.update {
                it.copy(
                    connectionState = BleConnectionState.DISCONNECTED,
                    isRecordingOnPen = false,
                    activePenSessionId = null,
                    statusMessage = "已断开连接"
                )
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                _telemetry.update {
                    it.copy(
                        connectionState = BleConnectionState.HANDSHAKING,
                        statusMessage = "蓝牙已连上，正在协商 MTU 与服务..."
                    )
                }
                gatt.requestMtu(185)
            } else {
                Log.w(TAG, "Disconnected status=$status newState=$newState")
                disconnectInternal(updateState = true)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            Log.i(TAG, "MTU changed to $mtu status=$status")
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _telemetry.update { it.copy(statusMessage = "服务发现失败 ($status)") }
                disconnect()
                return
            }
            val service = gatt.getService(C1ProProtocol.SERVICE_UUID)
            val wChar = service?.getCharacteristic(C1ProProtocol.CHAR_WRITE_UUID)
            val nChar = service?.getCharacteristic(C1ProProtocol.CHAR_NOTIFY_UUID)
            if (wChar == null || nChar == null) {
                _telemetry.update { it.copy(statusMessage = "未找到 C1 Pro 通信服务 (0x1910)") }
                disconnect()
                return
            }
            writeChar = wChar
            notifyChar = nChar

            gatt.setCharacteristicNotification(nChar, true)
            val cccd = nChar.getDescriptor(C1ProProtocol.CCCD_UUID)
            if (cccd != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
            } else {
                beginHandshake()
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == C1ProProtocol.CCCD_UUID) {
                beginHandshake()
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val data = characteristic.value ?: return
                handleIncomingData(data)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleIncomingData(value)
        }
    }

    private fun beginHandshake() {
        _telemetry.update {
            it.copy(
                connectionState = BleConnectionState.HANDSHAKING,
                statusMessage = "正在执行两步握手认证..."
            )
        }
        enqueueCommand(C1ProProtocol.buildHandshakeStep1(currentBindToken))
    }

    private fun handleIncomingData(raw: ByteArray) {
        val packet = C1ProProtocol.parseNotification(raw)
        when (packet) {
            is C1ProProtocol.BlePacket.DeviceIdentity -> {
                _telemetry.update {
                    it.copy(
                        ssn = packet.ssn,
                        firmwareVersion = "${packet.versionFlag}${packet.firmwareVersion}",
                        isBound = packet.isBound,
                        connectionState = if (!packet.isBound) BleConnectionState.WAITING_PAIR_CONFIRM else BleConnectionState.HANDSHAKING,
                        statusMessage = if (!packet.isBound) {
                            "检测到配对模式，请短按一下录音笔电源键确认绑定..."
                        } else {
                            "正在校验本地绑定 Token..."
                        }
                    )
                }
                enqueueCommand(C1ProProtocol.buildHandshakeStep2(currentBindToken))
            }

            is C1ProProtocol.BlePacket.HandshakeConfirm -> {
                if (packet.status == 0) {
                    _telemetry.update {
                        it.copy(
                            connectionState = BleConnectionState.READY,
                            protocolVersion = packet.protocolVersion,
                            isBound = true,
                            statusMessage = "已连接并就绪 (协议 v${packet.protocolVersion})"
                        )
                    }
                    refreshDeviceStatus()
                } else {
                    _telemetry.update {
                        it.copy(
                            connectionState = BleConnectionState.WAITING_PAIR_CONFIRM,
                            statusMessage = "绑定校验未通过 (status=${packet.status})：请关机长按电源键5秒进入蓝灯闪烁配对模式，或检查绑定 Token"
                        )
                    }
                }
            }

            is C1ProProtocol.BlePacket.DeviceState -> {
                _telemetry.update {
                    it.copy(
                        uDiskMounted = packet.uDiskMounted,
                        statusMessage = if (packet.uDiskMounted) "已连接（当前处于 USB U盘模式，闪存录音已锁定）" else "已连接并就绪"
                    )
                }
            }

            is C1ProProtocol.BlePacket.BatteryStatus -> {
                _telemetry.update {
                    it.copy(batteryPercent = packet.levelPercent, isCharging = packet.charging)
                }
            }

            is C1ProProtocol.BlePacket.StorageInfo -> {
                _telemetry.update {
                    it.copy(totalStorageKb = packet.totalKb, freeStorageKb = packet.freeKb)
                }
            }

            is C1ProProtocol.BlePacket.CommonSettings -> {
                _telemetry.update {
                    it.copy(recLed = packet.recLed, recScene = packet.recScene, recMode = packet.recMode)
                }
            }

            is C1ProProtocol.BlePacket.WifiOpenIndication -> {
                val (opened, notice) = when (packet.status) {
                    0 -> true to "录音笔 Wi-Fi 热点已开启（蓝灯闪烁）"
                    11 -> false to "录音过程中无法开启 Wi-Fi 快传，请先停止录音"
                    12 -> false to "U盘模式中无法开启 Wi-Fi 快传，请先拔掉数据线"
                    else -> false to "录音笔 Wi-Fi 状态上报 (code=${packet.status})"
                }
                _telemetry.update {
                    it.copy(
                        penWifiOpenActive = opened,
                        penWifiNotice = notice,
                        statusMessage = if (opened) notice else it.statusMessage
                    )
                }
            }

            is C1ProProtocol.BlePacket.RecordStarted -> {
                val ok = packet.status == 0 || (!packet.fromPenKey && packet.status == 4)
                if (ok) {
                    _telemetry.update {
                        it.copy(isRecordingOnPen = true, activePenSessionId = packet.sessionId)
                    }
                    recordStartDeferred?.complete(packet.sessionId)
                } else {
                    recordStartDeferred?.complete(null)
                }
            }

            is C1ProProtocol.BlePacket.RecordStopped -> {
                _telemetry.update {
                    it.copy(isRecordingOnPen = false, activePenSessionId = null)
                }
                recordStopDeferred?.complete(packet)
            }

            is C1ProProtocol.BlePacket.RecSessionsPage -> {
                if (packet.startIndex == 0) sessionsBuffer.clear()
                sessionsBuffer.addAll(packet.sessions)
                if (packet.isComplete) {
                    val sorted = sessionsBuffer.distinctBy { it.sessionId }.sortedByDescending { it.sessionId }
                    _telemetry.update { it.copy(penSessions = sorted) }
                }
            }

            is C1ProProtocol.BlePacket.DeleteFileResponse -> {
                val ok = packet.status == 0
                deleteDeferred?.complete(ok)
                if (ok) {
                    _telemetry.update { state ->
                        state.copy(penSessions = state.penSessions.filterNot { it.sessionId == packet.sessionId })
                    }
                }
            }

            is C1ProProtocol.BlePacket.SyncFileHead -> {
                if (activeDownloadSessionId == null) {
                    syncFileHeadDeferred?.complete(packet.status == 0)
                }
            }

            is C1ProProtocol.BlePacket.AudioChunk -> {
                val dlSid = activeDownloadSessionId
                if (dlSid != null && packet.sessionId == dlSid) {
                    if (packet.offsetBytes < 0) {
                        closeActiveDownload(success = true)
                    } else if (packet.payload.isNotEmpty()) {
                        try {
                            activeDownloadStream?.write(packet.payload)
                            activeDownloadReceived += packet.payload.size
                            _downloadProgress.value = DownloadProgress(
                                sessionId = dlSid,
                                receivedBytes = activeDownloadReceived,
                                totalBytes = activeDownloadExpected.coerceAtLeast(activeDownloadReceived)
                            )
                        } catch (e: Exception) {
                            closeActiveDownload(success = false, error = e.message)
                        }
                    }
                } else if (packet.offsetBytes >= 0 && packet.payload.isNotEmpty()) {
                    syncFileHeadDeferred?.complete(true)
                    _liveAudioChunks.tryEmit(packet)
                }
            }

            is C1ProProtocol.BlePacket.SyncFileTail -> {
                if (activeDownloadSessionId == packet.sessionId) {
                    closeActiveDownload(success = true)
                }
            }

            else -> Unit
        }
        _penEvents.tryEmit(packet)
    }

    fun refreshDeviceStatus() {
        if (_telemetry.value.connectionState != BleConnectionState.READY) return
        scope.launch {
            enqueueCommand(C1ProProtocol.buildTimeSync())
            enqueueCommand(C1ProProtocol.buildGetState())
            enqueueCommand(C1ProProtocol.buildGetBatteryStatus())
            enqueueCommand(C1ProProtocol.buildGetStorage())
            enqueueCommand(C1ProProtocol.buildQueryCommonSettings())
            enqueueCommand(C1ProProtocol.buildGetRecSessions())
        }
    }

    fun refreshSessions() {
        if (_telemetry.value.connectionState != BleConnectionState.READY) return
        sessionsBuffer.clear()
        enqueueCommand(C1ProProtocol.buildGetRecSessions())
    }

    fun refreshBattery() {
        if (_telemetry.value.connectionState != BleConnectionState.READY) return
        if (activeDownloadSessionId != null) return
        enqueueCommand(C1ProProtocol.buildGetBatteryStatus())
    }

    fun updatePenSettings(recLed: Int, recScene: Int, recMode: Int) {
        if (_telemetry.value.connectionState != BleConnectionState.READY) return
        enqueueCommand(C1ProProtocol.buildUpdateCommonSettings(recLed, recScene, recMode))
        scope.launch {
            delay(250)
            enqueueCommand(C1ProProtocol.buildQueryCommonSettings())
        }
    }

    fun syncTime() {
        if (_telemetry.value.connectionState != BleConnectionState.READY) return
        enqueueCommand(C1ProProtocol.buildTimeSync())
    }

    suspend fun startLiveRecording(scene: Int = 1): Int? = bleOpMutex.withLock {
        if (_telemetry.value.connectionState != BleConnectionState.READY) return@withLock null
        if (_telemetry.value.uDiskMounted) return@withLock null

        suspend fun attemptStart(): Int? {
            val deferred = CompletableDeferred<Int?>()
            recordStartDeferred = deferred
            enqueueCommand(C1ProProtocol.buildRecordStart(mode = 1, scene = scene))
            val sid = withTimeoutOrNull(3500L) { deferred.await() }
            recordStartDeferred = null
            return sid
        }

        var sessionId = attemptStart()
        // If pen was stuck in an interrupted recording state, cleanly stop and retry once
        if (sessionId == null && _telemetry.value.connectionState == BleConnectionState.READY) {
            enqueueCommand(C1ProProtocol.buildSyncFileStop())
            delay(150)
            enqueueCommand(C1ProProtocol.buildRecordStop())
            delay(400)
            sessionId = attemptStart()
        }

        if (sessionId != null) {
            // Give C1 Pro flash ~350 ms to create the .AVO/.WAV session before opening live stream
            delay(350)
            requestLiveAudioStreamLocked(sessionId)
        }
        return@withLock sessionId
    }

    private suspend fun requestLiveAudioStreamLocked(sessionId: Int) {
        repeat(2) { attempt ->
            val headDef = CompletableDeferred<Boolean>()
            syncFileHeadDeferred = headDef
            enqueueCommand(C1ProProtocol.buildSyncFileStart(sessionId = sessionId, offsetBytes = 0, lengthBytes = 0))
            val acked = withTimeoutOrNull(1400L) { headDef.await() } ?: false
            syncFileHeadDeferred = null
            if (acked) return
            if (attempt == 0) delay(300)
        }
    }

    /**
     * Attaches to a recording session that was started directly via the C1 Pro's physical Record key
     * (STICK_RECORD_START_IND, cmd=20) without sending a duplicate APP_RECORD_START_REQ.
     */
    suspend fun attachToPenLiveRecording(sessionId: Int): Boolean = bleOpMutex.withLock {
        if (_telemetry.value.connectionState != BleConnectionState.READY) return@withLock false
        _telemetry.update { it.copy(isRecordingOnPen = true, activePenSessionId = sessionId) }
        delay(350)
        requestLiveAudioStreamLocked(sessionId)
        return@withLock true
    }

    fun kickLiveAudioStream(sessionId: Int) {
        if (_telemetry.value.connectionState != BleConnectionState.READY) return
        enqueueCommand(C1ProProtocol.buildSyncFileStart(sessionId = sessionId, offsetBytes = 0, lengthBytes = 0))
    }

    suspend fun stopLiveRecording(
        deleteOnPen: Boolean = false,
        initiatedByPen: Boolean = false
    ): C1ProProtocol.BlePacket.RecordStopped? {
        var sidToPostProcess: Int? = null
        val stopped = bleOpMutex.withLock {
            if (_telemetry.value.connectionState != BleConnectionState.READY) return@withLock null
            sidToPostProcess = _telemetry.value.activePenSessionId
            enqueueCommand(C1ProProtocol.buildSyncFileStop())
            val res = if (initiatedByPen) {
                delay(120)
                null
            } else {
                delay(150)
                val stopDef = CompletableDeferred<C1ProProtocol.BlePacket.RecordStopped?>()
                recordStopDeferred = stopDef
                enqueueCommand(C1ProProtocol.buildRecordStop())
                val waited = withTimeoutOrNull(1800L) { stopDef.await() }
                recordStopDeferred = null
                waited
            }
            _telemetry.update { it.copy(isRecordingOnPen = false, activePenSessionId = null) }
            res
        }

        // Run session list refresh / optional cleanup asynchronously so rapid restarts never block
        val sid = sidToPostProcess
        scope.launch {
            delay(450)
            if (_telemetry.value.isRecordingOnPen) return@launch
            if (deleteOnPen && sid != null) {
                deletePenSession(sid)
            } else {
                refreshSessions()
            }
        }
        return stopped
    }

    suspend fun downloadPenSession(
        session: C1ProProtocol.PenRecordingSession,
        outputAvoFile: File
    ): Boolean {
        if (_telemetry.value.connectionState != BleConnectionState.READY) return false
        if (activeDownloadSessionId != null) return false

        outputAvoFile.parentFile?.mkdirs()
        activeDownloadSessionId = session.sessionId
        activeDownloadExpected = session.fileSizeBytes
        activeDownloadReceived = 0
        activeDownloadStream = FileOutputStream(outputAvoFile)
        val def = CompletableDeferred<Boolean>()
        downloadDeferred = def
        _downloadProgress.value = DownloadProgress(session.sessionId, 0, session.fileSizeBytes)

        enqueueCommand(C1ProProtocol.buildSyncFileStart(session.sessionId, offsetBytes = 0, lengthBytes = 0))

        // Generous timeout scaled to file size (BLE ~40KB/s -> at least 30s)
        val timeoutMs = ((session.fileSizeBytes / 15_000L) * 1000L).coerceAtLeast(30_000L)
        val ok = withTimeoutOrNull(timeoutMs) { def.await() } ?: false
        if (!ok) {
            enqueueCommand(C1ProProtocol.buildSyncFileStop())
            closeActiveDownload(success = false, error = "下载超时或中断")
        }
        return ok
    }

    private fun closeActiveDownload(success: Boolean, error: String? = null) {
        val sid = activeDownloadSessionId ?: return
        try {
            activeDownloadStream?.flush()
            activeDownloadStream?.close()
        } catch (_: Exception) {
        }
        activeDownloadStream = null
        activeDownloadSessionId = null
        _downloadProgress.value = DownloadProgress(
            sessionId = sid,
            receivedBytes = activeDownloadReceived,
            totalBytes = activeDownloadExpected.coerceAtLeast(activeDownloadReceived),
            isFinished = true,
            error = if (success) null else error
        )
        downloadDeferred?.complete(success)
        downloadDeferred = null
    }

    suspend fun deletePenSession(sessionId: Int): Boolean {
        if (_telemetry.value.connectionState != BleConnectionState.READY) return false
        val def = CompletableDeferred<Boolean>()
        deleteDeferred = def
        enqueueCommand(C1ProProtocol.buildDeleteFile(sessionId))
        val ok = withTimeoutOrNull(5000L) { def.await() } ?: false
        deleteDeferred = null
        return ok
    }
}
