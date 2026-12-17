package com.chadyi.c1pro.hardware.c1pro

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.PatternMatcher
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class PenWifiLinkStage {
    IDLE,
    SEARCHING,
    CONNECTED,
    FAILED
}

data class PenWifiLinkState(
    val stage: PenWifiLinkStage = PenWifiLinkStage.IDLE,
    val targetSsid: String = "",
    val password: String = "",
    val matchedSsidFromScan: String? = null,
    val statusText: String = "未连接笔端 Wi-Fi 热点"
)

/**
 * Direct Wi-Fi finder & connector for Sogou C1 Pro / Tinnotech Wi-Fi Fast Transfer AP.
 *
 * Key verified protocol facts (from Sogou WifiControlManager & C1ProConfig):
 * 1. C1 Pro does NOT expose a BLE command to turn on Wi-Fi; the user short-presses the pen's Power button
 *    (when NOT recording and NOT in USB mode) until the Power LED flashes blue.
 * 2. Exact hotspot SSID is "搜狗AI录音笔C1 Pro-<SN last 4>" and WPA2 password is "<SN last 8>".
 * 3. On Android 10+ (API 29+), WifiNetworkSpecifier + ConnectivityManager.requestNetwork() lets the app
 *    search & connect directly to the pen's AP and bind the process to that no-internet Wi-Fi network
 *    so TCP :8081 traffic routes cleanly to the pen.
 */
class C1ProWifiConnector(private val context: Context) {

    companion object {
        private const val TAG = "C1ProWifiConnector"
    }

    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val connectivityManager = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _state = MutableStateFlow(PenWifiLinkState())
    val state: StateFlow<PenWifiLinkState> = _state.asStateFlow()

    private var activeCallback: ConnectivityManager.NetworkCallback? = null

    @SuppressLint("MissingPermission")
    fun findMatchingScannedSsid(creds: C1ProProtocol.WifiHotspotCredentials): String? {
        return try {
            @Suppress("DEPRECATION")
            wifiManager.startScan()
            val results = wifiManager.scanResults.orEmpty()
            val exact = results.firstOrNull { it.SSID == creds.ssid }?.SSID
            if (!exact.isNullOrBlank()) return exact

            val bySuffix = results.firstOrNull { sr ->
                val s = sr.SSID.orEmpty()
                s.endsWith("-${creds.suffix4}") ||
                    (s.contains(creds.suffix4) && (s.contains("C1", ignoreCase = true) || s.contains("Sogou", ignoreCase = true) || s.contains("搜狗")))
            }?.SSID
            bySuffix?.takeIf { it.isNotBlank() }
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Searches for and directly connects to the C1 Pro Wi-Fi AP.
     * @param hiddenOrFuzzyMode If true, tries hidden-SSID probing (API 30+) or suffix-pattern matching
     *                          for firmwares/ROMs where the pen's AP doesn't appear in standard scan results.
     */
    @SuppressLint("MissingPermission")
    fun connectDirectToPenWifi(
        ssn: String,
        hiddenOrFuzzyMode: Boolean = false,
        onNetworkBound: () -> Unit = {}
    ) {
        val creds = C1ProProtocol.deriveWifiCredentials(ssn)
        if (creds == null) {
            _state.value = PenWifiLinkState(
                stage = PenWifiLinkStage.FAILED,
                statusText = "尚未获取录音笔 SN 号，请先蓝牙连接一次录音笔以自动读取 SSID 与密码"
            )
            return
        }

        if (!wifiManager.isWifiEnabled) {
            _state.value = PenWifiLinkState(
                stage = PenWifiLinkStage.FAILED,
                targetSsid = creds.ssid,
                password = creds.password,
                statusText = "手机 Wi-Fi 未开启，请先打开 Wi-Fi 开关后再重试"
            )
            return
        }

        disconnectPenWifi(resetState = false)

        val scanned = findMatchingScannedSsid(creds)
        val targetSsid = scanned ?: creds.ssid

        _state.value = PenWifiLinkState(
            stage = PenWifiLinkStage.SEARCHING,
            targetSsid = targetSsid,
            password = creds.password,
            matchedSsidFromScan = scanned,
            statusText = if (scanned != null) {
                "已扫描到热点「$scanned」，正在直连..."
            } else if (hiddenOrFuzzyMode) {
                "正在按隐藏热点/尾号 -${creds.suffix4} 强搜连接「$targetSsid」..."
            } else {
                "正在系统寻找「$targetSsid」... 请确认笔端已短按电源键且蓝灯闪烁"
            }
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val specBuilder = WifiNetworkSpecifier.Builder()
                .setWpa2Passphrase(creds.password)

            if (hiddenOrFuzzyMode && scanned == null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    specBuilder.setSsid(targetSsid).setIsHiddenSsid(true)
                } else {
                    specBuilder.setSsidPattern(PatternMatcher(".*-${creds.suffix4}", PatternMatcher.PATTERN_ADVANCED_GLOB))
                }
            } else {
                specBuilder.setSsid(targetSsid)
            }

            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specBuilder.build())
                .build()

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Log.i(TAG, "Pen Wi-Fi AP available, binding process to network")
                    try {
                        connectivityManager.bindProcessToNetwork(network)
                    } catch (e: Exception) {
                        Log.w(TAG, "bindProcessToNetwork failed: ${e.message}")
                    }
                    _state.update {
                        it.copy(
                            stage = PenWifiLinkStage.CONNECTED,
                            statusText = "已直连笔端热点「$targetSsid」，等待录音笔连入 8081 端口..."
                        )
                    }
                    onNetworkBound()
                }

                override fun onUnavailable() {
                    Log.w(TAG, "Pen Wi-Fi AP unavailable or user cancelled")
                    unbindProcessNetwork()
                    _state.update {
                        it.copy(
                            stage = PenWifiLinkStage.FAILED,
                            statusText = "未搜到热点「$targetSsid」或已取消：请确认①未在录音/未插USB ②短按一下录音笔电源键看到蓝灯闪烁 ③可尝试「隐藏热点强连」"
                        )
                    }
                }

                override fun onLost(network: Network) {
                    Log.i(TAG, "Pen Wi-Fi AP lost")
                    unbindProcessNetwork()
                    _state.update {
                        it.copy(
                            stage = PenWifiLinkStage.IDLE,
                            statusText = "笔端 Wi-Fi 热点已断开，已恢复正常网络"
                        )
                    }
                }
            }
            activeCallback = callback
            try {
                connectivityManager.requestNetwork(request, callback, 45_000)
            } catch (e: Exception) {
                activeCallback = null
                _state.update {
                    it.copy(
                        stage = PenWifiLinkStage.FAILED,
                        statusText = "发起 Wi-Fi 直连失败：${e.message ?: "系统拒绝"}"
                    )
                }
            }
        } else {
            // Android 8/9 legacy WifiManager path
            connectLegacyWifi(targetSsid, creds.password, onNetworkBound)
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun connectLegacyWifi(ssid: String, password: String, onNetworkBound: () -> Unit) {
        try {
            val cfg = WifiConfiguration().apply {
                SSID = "\"$ssid\""
                preSharedKey = "\"$password\""
                hiddenSSID = true
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
            }
            val netId = wifiManager.addNetwork(cfg)
            if (netId == -1) {
                _state.update {
                    it.copy(stage = PenWifiLinkStage.FAILED, statusText = "无法写入 Wi-Fi 配置，请手动连接「$ssid」")
                }
                return
            }
            wifiManager.disconnect()
            wifiManager.enableNetwork(netId, true)
            wifiManager.reconnect()
            _state.update {
                it.copy(stage = PenWifiLinkStage.CONNECTED, statusText = "已尝试连接「$ssid」")
            }
            onNetworkBound()
        } catch (e: Exception) {
            _state.update {
                it.copy(stage = PenWifiLinkStage.FAILED, statusText = "连接失败：${e.message}")
            }
        }
    }

    fun disconnectPenWifi(resetState: Boolean = true) {
        activeCallback?.let { cb ->
            try {
                connectivityManager.unregisterNetworkCallback(cb)
            } catch (_: Exception) {
            }
        }
        activeCallback = null
        unbindProcessNetwork()
        if (resetState) {
            _state.update {
                it.copy(
                    stage = PenWifiLinkStage.IDLE,
                    statusText = "已断开笔端 Wi-Fi 热点，恢复正常网络"
                )
            }
        }
    }

    private fun unbindProcessNetwork() {
        try {
            connectivityManager.bindProcessToNetwork(null)
        } catch (_: Exception) {
        }
    }

    fun buildOpenSystemWifiIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
