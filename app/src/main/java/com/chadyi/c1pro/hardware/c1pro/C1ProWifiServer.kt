package com.chadyi.c1pro.hardware.c1pro

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.net.InetSocketAddress
import java.nio.ByteBuffer

data class WifiTransferState(
    val isServerRunning: Boolean = false,
    val isPenConnected: Boolean = false,
    val penAddress: String = "",
    val batteryVoltageMv: Int? = null,
    val batteryPercent: Int? = null,
    val lastMessageSummary: String = "未启动 Wi-Fi 快传服务",
    val receivedBytes: Long = 0L
)

/**
 * Embedded WebSocket Server on TCP 8081 for Sogou C1 Pro Wi-Fi Fast Transfer.
 * Workflow:
 * 1. User starts this server in the app.
 * 2. User short-presses power button on C1 Pro to open pen Wi-Fi AP (SSID ends with last 4 digits of SN, password = full 16-char SN).
 * 3. Phone joins pen Wi-Fi AP; pen automatically dials ws://<phone-ip>:8081 and exchanges 8-byte binary-header frames.
 */
class C1ProWifiServer {

    companion object {
        private const val TAG = "C1ProWifiServer"
    }

    private val json = Json { ignoreUnknownKeys = true }
    private var server: InternalWsServer? = null

    private val _state = MutableStateFlow(WifiTransferState())
    val state: StateFlow<WifiTransferState> = _state.asStateFlow()

    fun startServer() {
        if (server != null) return
        try {
            val ws = InternalWsServer(InetSocketAddress(C1ProProtocol.WIFI_WS_PORT))
            ws.isReuseAddr = true
            ws.start()
            server = ws
            _state.update {
                it.copy(
                    isServerRunning = true,
                    lastMessageSummary = "Wi-Fi 快传监听中 (端口 ${C1ProProtocol.WIFI_WS_PORT})，请连接录音笔热点"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start Wi-Fi WS server: ${e.message}")
            _state.update {
                it.copy(
                    isServerRunning = false,
                    lastMessageSummary = "启动失败: ${e.message}"
                )
            }
        }
    }

    fun stopServer() {
        try {
            server?.stop(500)
        } catch (_: Exception) {
        }
        server = null
        _state.value = WifiTransferState(lastMessageSummary = "Wi-Fi 快传服务已停止")
    }

    private inner class InternalWsServer(address: InetSocketAddress) : WebSocketServer(address) {
        override fun onOpen(conn: WebSocket, handshake: ClientHandshake?) {
            val remote = conn.remoteSocketAddress?.address?.hostAddress ?: "unknown"
            _state.update {
                it.copy(
                    isPenConnected = true,
                    penAddress = remote,
                    lastMessageSummary = "录音笔已连入 Wi-Fi 服务 ($remote)"
                )
            }
        }

        override fun onClose(conn: WebSocket?, code: Int, reason: String?, remote: Boolean) {
            _state.update {
                it.copy(
                    isPenConnected = false,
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

            try {
                val obj = json.parseToJsonElement(frame.jsonBody).jsonObject
                val voltage = obj["voltage"]?.jsonPrimitive?.intOrNull
                val power = obj["power"]?.jsonPrimitive?.intOrNull ?: obj["battery"]?.jsonPrimitive?.intOrNull
                _state.update {
                    it.copy(
                        batteryVoltageMv = voltage ?: it.batteryVoltageMv,
                        batteryPercent = power ?: it.batteryPercent,
                        lastMessageSummary = "帧 type=${frame.type} json=${frame.jsonBody.take(90)}"
                    )
                }
            } catch (_: Exception) {
                _state.update {
                    it.copy(lastMessageSummary = "帧 type=${frame.type} (${raw.size} B)")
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
