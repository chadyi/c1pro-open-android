package com.chadyi.c1pro.hardware.c1pro

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.io.File
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.nio.ByteBuffer

data class WifiTransferState(
    val isServerRunning: Boolean = false,
    val isPenConnected: Boolean = false,
    val isHandshakeReady: Boolean = false,
    val penAddress: String = "",
    val batteryVoltageMv: Int? = null,
    val batteryPercent: Int? = null,
    val lastMessageSummary: String = "未启动 Wi-Fi 快传服务",
    val receivedBytes: Long = 0L,
    val wifiSessions: List<C1ProProtocol.PenRecordingSession> = emptyList(),
    val activeDownloadProgress: DownloadProgress? = null
)

/**
 * Full Embedded WebSocket Server on TCP 8081 for Sogou C1 Pro Wi-Fi Fast Transfer.
 * Protocol verified against Sogou ServerSocketManager + WifiStickManager + C1proWifiActionParser:
 * 1. Phone listens on :8081 and connects to pen's AP ("搜狗AI录音笔C1 Pro-xxxx").
 * 2. Pen dials ws://<phone-ip>:8081 and sends TYPE_SAYHELLO (2).
 * 3. Server sends TYPE_HANDSHAKE (1) -> Pen replies status=0 -> Server requests TYPE_FILE_LIST (11).
 * 4. Server requests TYPE_FILE_DOWN (12) -> Pen streams TYPE_FILE_CONTENT (13) binary Opus chunks at Wi-Fi speed.
 */
class C1ProWifiServer {

    companion object {
        private const val TAG = "C1ProWifiServer"
    }

    private val json = Json { ignoreUnknownKeys = true }
    private var server: InternalWsServer? = null
    @Volatile
    private var boundHost: String? = null
    @Volatile
    private var activeConn: WebSocket? = null
    @Volatile
    private var currentBindToken: String = C1ProProtocol.deriveBindToken()
    @Volatile
    private var handshakeFallbackAttempt: Int = 0

    // Active Wi-Fi download state
    @Volatile
    private var dlSessionId: Int? = null
    @Volatile
    private var dlScene: Int = 1
    @Volatile
    private var dlExpectedBytes: Int = 0
    @Volatile
    private var dlReceivedBytes: Int = 0
    private var dlRaf: RandomAccessFile? = null
    private var dlDeferred: CompletableDeferred<Boolean>? = null
    private val dlLock = Any()

    private val _state = MutableStateFlow(WifiTransferState())
    val state: StateFlow<WifiTransferState> = _state.asStateFlow()

    @Synchronized
    fun startServer(bindToken: String = C1ProProtocol.deriveBindToken(), hostAddress: String? = null) {
        currentBindToken = bindToken.ifBlank { C1ProProtocol.deriveBindToken() }
        if (server != null && boundHost == hostAddress) return
        if (server != null) {
            // If pen is already connected over WebSocket, don't disrupt the live socket
            if (activeConn?.isOpen == true) return
            try {
                server?.stop(300)
            } catch (_: Exception) {
            }
            server = null
        }
        try {
            val addr = if (!hostAddress.isNullOrBlank()) {
                InetSocketAddress(hostAddress, C1ProProtocol.WIFI_WS_PORT)
            } else {
                InetSocketAddress(C1ProProtocol.WIFI_WS_PORT)
            }
            val ws = InternalWsServer(addr)
            ws.isReuseAddr = true
            ws.connectionLostTimeout = 60
            ws.start()
            server = ws
            boundHost = hostAddress
            val listenLabel = if (!hostAddress.isNullOrBlank()) "$hostAddress:${C1ProProtocol.WIFI_WS_PORT}" else ":${C1ProProtocol.WIFI_WS_PORT}"
            _state.update {
                it.copy(
                    isServerRunning = true,
                    lastMessageSummary = "Wi-Fi 快传监听中 ($listenLabel)，等待录音笔连入"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start Wi-Fi WS server: ${e.message}")
            // Fallback to wildcard 0.0.0.0 if explicit IP bind failed
            if (!hostAddress.isNullOrBlank()) {
                startServer(currentBindToken, hostAddress = null)
                return
            }
            _state.update {
                it.copy(
                    isServerRunning = false,
                    lastMessageSummary = "启动失败: ${e.message}"
                )
            }
        }
    }

    @Synchronized
    fun stopServer() {
        finishWifiDownload(success = false, error = "Wi-Fi 服务已停止")
        try {
            activeConn?.close()
        } catch (_: Exception) {
        }
        activeConn = null
        try {
            server?.stop(500)
        } catch (_: Exception) {
        }
        server = null
        boundHost = null
        _state.value = WifiTransferState(lastMessageSummary = "Wi-Fi 快传服务已停止")
    }

    fun requestWifiFileList() {
        val conn = activeConn ?: return
        if (!conn.isOpen) return
        try {
            conn.send(C1ProProtocol.buildWifiFileListRequestFrame(uid = 1L, startSec = 0L, single = 0))
            _state.update { it.copy(lastMessageSummary = "正在通过 Wi-Fi 拉取笔内录音列表...") }
        } catch (e: Exception) {
            _state.update { it.copy(lastMessageSummary = "请求列表失败: ${e.message}") }
        }
    }

    suspend fun downloadSessionOverWifi(
        session: C1ProProtocol.PenRecordingSession,
        outputAvoFile: File
    ): Boolean {
        val conn = activeConn
        if (conn == null || !conn.isOpen) return false
        if (dlSessionId != null) return false

        outputAvoFile.parentFile?.mkdirs()
        val deferred = CompletableDeferred<Boolean>()
        synchronized(dlLock) {
            dlSessionId = session.sessionId
            dlScene = session.sceneAttr.coerceIn(1, 4)
            dlExpectedBytes = session.fileSizeBytes
            dlReceivedBytes = 0
            dlRaf = RandomAccessFile(outputAvoFile, "rw").apply { setLength(0) }
            dlDeferred = deferred
        }

        _state.update {
            it.copy(
                activeDownloadProgress = DownloadProgress(session.sessionId, 0, session.fileSizeBytes),
                lastMessageSummary = "Wi-Fi 极速拉取会话 #${session.sessionId}..."
            )
        }

        try {
            conn.send(
                C1ProProtocol.buildWifiFileDownloadRequestFrame(
                    sessionId = session.sessionId,
                    scene = dlScene,
                    startByte = 0,
                    endByte = session.fileSizeBytes
                )
            )
        } catch (e: Exception) {
            finishWifiDownload(success = false, error = e.message)
            return false
        }

        // Wi-Fi is ~10-20x faster than BLE; scale timeout generously
        val timeoutMs = ((session.fileSizeBytes / 100_000L) * 1000L).coerceAtLeast(25_000L)
        val ok = withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
        if (!ok) {
            try {
                conn.send(C1ProProtocol.buildWifiStopDownloadFrame(session.sessionId, dlScene))
            } catch (_: Exception) {
            }
            finishWifiDownload(success = false, error = "Wi-Fi 下载超时或中断")
        }
        return ok
    }

    private fun finishWifiDownload(success: Boolean, error: String? = null) {
        val sid: Int
        val received: Int
        val expected: Int
        val def: CompletableDeferred<Boolean>?
        synchronized(dlLock) {
            sid = dlSessionId ?: return
            received = dlReceivedBytes
            expected = dlExpectedBytes
            def = dlDeferred
            try {
                dlRaf?.fd?.sync()
                dlRaf?.close()
            } catch (_: Exception) {
            }
            dlRaf = null
            dlSessionId = null
            dlDeferred = null
        }
        _state.update {
            it.copy(
                activeDownloadProgress = DownloadProgress(
                    sessionId = sid,
                    receivedBytes = received,
                    totalBytes = expected.coerceAtLeast(received),
                    isFinished = true,
                    error = if (success) null else error
                ),
                lastMessageSummary = if (success) {
                    "Wi-Fi 快传完成 (${received / 1024} KB)"
                } else {
                    error ?: "Wi-Fi 下载已中止"
                }
            )
        }
        def?.complete(success)
    }

    private fun sendHandshake(conn: WebSocket, tokenToSend: String) {
        try {
            conn.send(C1ProProtocol.buildWifiHandshakeFrame(token = tokenToSend))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send Wi-Fi handshake: ${e.message}")
        }
    }

    private inner class InternalWsServer(address: InetSocketAddress) : WebSocketServer(address) {
        override fun onOpen(conn: WebSocket, handshake: ClientHandshake?) {
            activeConn = conn
            handshakeFallbackAttempt = 0
            val remote = conn.remoteSocketAddress?.address?.hostAddress ?: "unknown"
            _state.update {
                it.copy(
                    isPenConnected = true,
                    isHandshakeReady = false,
                    penAddress = remote,
                    lastMessageSummary = "录音笔已连入 Wi-Fi 服务 ($remote)，等待握手..."
                )
            }
        }

        override fun onClose(conn: WebSocket?, code: Int, reason: String?, remote: Boolean) {
            if (activeConn == conn) activeConn = null
            finishWifiDownload(success = false, error = "Wi-Fi 连接已断开")
            _state.update {
                it.copy(
                    isPenConnected = false,
                    isHandshakeReady = false,
                    lastMessageSummary = "录音笔已断开 Wi-Fi 快传 ($code)"
                )
            }
        }

        override fun onMessage(conn: WebSocket, message: String) {
            _state.update { it.copy(lastMessageSummary = "收到文本帧: ${message.take(80)}") }
        }

        override fun onMessage(conn: WebSocket, message: ByteBuffer) {
            val raw = ByteArray(message.remaining())
            message.get(raw)
            val frame = C1ProProtocol.decodeWifiFrame(raw) ?: return
            _state.update { it.copy(receivedBytes = it.receivedBytes + raw.size) }

            val obj = try {
                if (frame.jsonBody.isNotBlank()) json.parseToJsonElement(frame.jsonBody).jsonObject else null
            } catch (_: Exception) {
                null
            }

            when (frame.type) {
                C1ProProtocol.WIFI_TYPE_SAYHELLO -> {
                    handshakeFallbackAttempt = 0
                    _state.update { it.copy(lastMessageSummary = "收到笔端 SayHello，正在执行 Wi-Fi 握手...") }
                    sendHandshake(conn, currentBindToken)
                }

                C1ProProtocol.WIFI_TYPE_HANDSHAKE -> {
                    val status = obj?.get("status")?.jsonPrimitive?.intOrNull ?: -1
                    if (status == 0) {
                        _state.update {
                            it.copy(
                                isHandshakeReady = true,
                                lastMessageSummary = "Wi-Fi 握手成功，正在同步笔内文件列表..."
                            )
                        }
                        requestWifiFileList()
                    } else if (handshakeFallbackAttempt == 0) {
                        handshakeFallbackAttempt = 1
                        sendHandshake(conn, C1ProProtocol.md5Hex(C1ProProtocol.DEFAULT_BIND_TOKEN_SEED))
                    } else if (handshakeFallbackAttempt == 1) {
                        handshakeFallbackAttempt = 2
                        sendHandshake(conn, "")
                    } else {
                        _state.update {
                            it.copy(lastMessageSummary = "Wi-Fi 握手返回 status=$status（请检查绑定 Token）")
                        }
                    }
                }

                C1ProProtocol.WIFI_TYPE_POWER -> {
                    val voltage = obj?.get("voltage")?.jsonPrimitive?.intOrNull
                    val volume = obj?.get("volume")?.jsonPrimitive?.intOrNull
                        ?: obj?.get("power")?.jsonPrimitive?.intOrNull
                        ?: obj?.get("battery")?.jsonPrimitive?.intOrNull
                    _state.update {
                        it.copy(
                            batteryVoltageMv = voltage ?: it.batteryVoltageMv,
                            batteryPercent = volume ?: it.batteryPercent
                        )
                    }
                    try {
                        conn.send(C1ProProtocol.buildWifiPowerHeartbeatAckFrame())
                    } catch (_: Exception) {
                    }
                }

                C1ProProtocol.WIFI_TYPE_FILE_LIST -> {
                    val entries = C1ProProtocol.parseWifiFileListEntries(frame.binaryPayload)
                    val totalCount = obj?.get("count")?.jsonPrimitive?.intOrNull ?: entries.size
                    val offset = obj?.get("offset")?.jsonPrimitive?.intOrNull ?: 0
                    _state.update { cur ->
                        val merged = if (offset == 0) {
                            entries
                        } else {
                            (cur.wifiSessions + entries).distinctBy { it.sessionId }
                        }.sortedByDescending { it.sessionId }
                        cur.copy(
                            wifiSessions = merged,
                            lastMessageSummary = "Wi-Fi 已就绪：检测到 ${merged.size}/$totalCount 条笔内录音"
                        )
                    }
                }

                C1ProProtocol.WIFI_TYPE_FILE_DOWN -> {
                    val status = obj?.get("status")?.jsonPrimitive?.intOrNull ?: 0
                    if (status != 0) {
                        finishWifiDownload(success = false, error = "笔端拒绝下载 (status=$status)")
                    }
                }

                C1ProProtocol.WIFI_TYPE_FILE_CONTENT -> {
                    val sid = obj?.get("session")?.jsonPrimitive?.longOrNull?.toInt() ?: return
                    val offset = obj["offset"]?.jsonPrimitive?.intOrNull ?: 0
                    val length = obj["length"]?.jsonPrimitive?.intOrNull ?: frame.binaryPayload.size
                    val payload = frame.binaryPayload

                    var completed = false
                    var curReceived = 0
                    var curExpected = 0
                    synchronized(dlLock) {
                        if (dlSessionId == sid && dlRaf != null) {
                            if (payload.isNotEmpty()) {
                                val writeLen = length.coerceAtMost(payload.size)
                                dlRaf?.seek(offset.toLong().coerceAtLeast(0L))
                                dlRaf?.write(payload, 0, writeLen)
                                dlReceivedBytes = (offset + writeLen).coerceAtLeast(dlReceivedBytes + writeLen)
                            }
                            curReceived = dlReceivedBytes
                            curExpected = dlExpectedBytes
                            if (payload.isEmpty() || (curExpected > 0 && curReceived >= curExpected)) {
                                completed = true
                            }
                        }
                    }
                    if (completed) {
                        finishWifiDownload(success = true)
                    } else if (curExpected > 0) {
                        _state.update {
                            it.copy(
                                activeDownloadProgress = DownloadProgress(sid, curReceived, curExpected.coerceAtLeast(curReceived))
                            )
                        }
                    }
                }

                C1ProProtocol.WIFI_TYPE_CLOSE -> {
                    _state.update { it.copy(lastMessageSummary = "笔端主动关闭了 Wi-Fi 快传模式") }
                }

                C1ProProtocol.WIFI_TYPE_RECORD_TIP -> {
                    _state.update { it.copy(lastMessageSummary = "Wi-Fi 快传期间暂不支持录音，请短按笔端电源键退出 Wi-Fi") }
                }

                else -> {
                    _state.update {
                        it.copy(lastMessageSummary = "Wi-Fi 帧 type=${frame.type} (${raw.size} B)")
                    }
                }
            }
        }

        override fun onError(conn: WebSocket?, ex: Exception?) {
            _state.update {
                it.copy(lastMessageSummary = "Wi-Fi 服务异常: ${ex?.message ?: "unknown"}")
            }
        }

        override fun onStart() {
            Log.i(TAG, "C1 Pro Wi-Fi WebSocket server listening on :${C1ProProtocol.WIFI_WS_PORT}")
        }
    }
}
