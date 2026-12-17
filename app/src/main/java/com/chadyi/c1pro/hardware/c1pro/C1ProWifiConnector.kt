package com.chadyi.c1pro.hardware.c1pro

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.MacAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.ScanResult
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.PatternMatcher
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class PenWifiLinkStage {
    IDLE,
    SEARCHING,
    CONNECTED,
    FAILED
}

data class ScannedPenHotspot(
    val ssid: String,
    val bssid: String,
    val capabilities: String,
    val frequencyMhz: Int,
    val rssiDbm: Int
) {
    val isOpenNetwork: Boolean
        get() = !capabilities.contains("WPA", ignoreCase = true) &&
            !capabilities.contains("PSK", ignoreCase = true) &&
            !capabilities.contains("WEP", ignoreCase = true) &&
            !capabilities.contains("SAE", ignoreCase = true)
}

data class PenWifiLinkState(
    val stage: PenWifiLinkStage = PenWifiLinkStage.IDLE,
    val targetSsid: String = "",
    val password: String = "",
    val scannedHotspot: ScannedPenHotspot? = null,
    val boundLocalIpv4: String = "",
    val gatewayIpv4: String = "",
    val connectedViaSystemWifi: Boolean = false,
    val statusText: String = "未连接笔端 Wi-Fi 热点",
    val diagnostics: List<String> = emptyList()
)

/**
 * Hardened Wi-Fi finder & connector for Sogou C1 Pro / Tinnotech Wi-Fi Fast Transfer AP.
 *
 * Fixes Android 10-15 connect-then-disconnect issues on Chinese OEM ROMs (MIUI/HyperOS, ColorOS,
 * OriginOS, HarmonyOS) via three complementary mechanisms:
 * 1. Direct WifiNetworkSpecifier with exact BSSID (critical for UTF-8 Chinese SSIDs), WifiLock,
 *    and post-onAvailable LinkProperties IPv4 extraction so C1ProWifiServer binds AFTER
 *    ConnectivityManager.bindProcessToNetwork(network).
 * 2. Official Android 11+ ACTION_WIFI_ADD_NETWORKS (saves SSID + WPA2 password into System Wi-Fi
 *    with one tap, avoiding WifiNetworkSpecifier's local-only sandbox drops on aggressive OEMs).
 * 3. Passive system Wi-Fi NetworkCallback monitor: whenever the phone connects to the pen AP via
 *    System Wi-Fi OR saved suggestion, automatically binds the process & rebinds TCP :8081 to the
 *    pen Wi-Fi IPv4 interface.
 */
class C1ProWifiConnector(private val context: Context) {

    companion object {
        private const val TAG = "C1ProWifiConnector"
    }

    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val connectivityManager = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _state = MutableStateFlow(PenWifiLinkState())
    val state: StateFlow<PenWifiLinkState> = _state.asStateFlow()

    private var specifierCallback: ConnectivityManager.NetworkCallback? = null
    private var passiveWifiCallback: ConnectivityManager.NetworkCallback? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var connectedAtMs: Long = 0L
    private var activeCreds: C1ProProtocol.WifiHotspotCredentials? = null
    private var onNetworkReadyHandler: ((localIpv4: String?) -> Unit)? = null

    private fun logDiag(msg: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        Log.i(TAG, msg)
        _state.update { cur ->
            val next = (cur.diagnostics + "$ts $msg").takeLast(8)
            cur.copy(diagnostics = next)
        }
    }

    @SuppressLint("MissingPermission")
    fun scanMatchingHotspot(creds: C1ProProtocol.WifiHotspotCredentials): ScannedPenHotspot? {
        return try {
            @Suppress("DEPRECATION")
            wifiManager.startScan()
            val results: List<ScanResult> = wifiManager.scanResults.orEmpty()
            val matched = results.firstOrNull { it.SSID == creds.ssid }
                ?: results.firstOrNull { sr ->
                    val s = sr.SSID.orEmpty()
                    s.endsWith("-${creds.suffix4}") ||
                        (s.contains(creds.suffix4) && (s.contains("C1", ignoreCase = true) || s.contains("Sogou", ignoreCase = true) || s.contains("搜狗")))
                }
            matched?.let {
                ScannedPenHotspot(
                    ssid = it.SSID.orEmpty(),
                    bssid = it.BSSID.orEmpty(),
                    capabilities = it.capabilities.orEmpty(),
                    frequencyMhz = it.frequency,
                    rssiDbm = it.level
                )
            }
        } catch (e: SecurityException) {
            logDiag("无定位/附近Wi-Fi扫描权限，跳过预扫描，直接按推导 SSID 连接")
            null
        } catch (e: Exception) {
            logDiag("扫描热点异常: ${e.message}")
            null
        }
    }

    /**
     * Starts passive monitoring for System Wi-Fi connections (e.g. after user saves the network via
     * ACTION_WIFI_ADD_NETWORKS or connects manually in System Wi-Fi Settings).
     * Automatically binds process to the pen's Wi-Fi network and triggers [onNetworkReady] with
     * the exact assigned IPv4 address!
     */
    @SuppressLint("MissingPermission")
    fun startPassiveSystemWifiWatch(
        ssn: String,
        onNetworkReady: (localIpv4: String?) -> Unit
    ) {
        val creds = C1ProProtocol.deriveWifiCredentials(ssn) ?: return
        activeCreds = creds
        onNetworkReadyHandler = onNetworkReady

        stopPassiveSystemWifiWatch()

        // First check if phone is ALREADY connected to the pen hotspot right now!
        checkExistingSystemWifi(creds, onNetworkReady)

        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                handlePassiveNetworkUpdate(network, connectivityManager.getLinkProperties(network))
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                handlePassiveNetworkUpdate(network, linkProperties)
            }

            override fun onLost(network: Network) {
                if (_state.value.connectedViaSystemWifi && specifierCallback == null) {
                    val durSec = ((System.currentTimeMillis() - connectedAtMs) / 1000.0).coerceAtLeast(0.0)
                    logDiag("系统 Wi-Fi 笔端连接已断开 (维持 ${"%.1f".format(durSec)}s)")
                    unbindProcessNetwork()
                    releaseWifiLock()
                    _state.update {
                        it.copy(
                            stage = PenWifiLinkStage.IDLE,
                            boundLocalIpv4 = "",
                            gatewayIpv4 = "",
                            connectedViaSystemWifi = false,
                            statusText = "笔端 Wi-Fi 已断开，已恢复正常网络"
                        )
                    }
                }
            }
        }
        passiveWifiCallback = cb
        try {
            connectivityManager.registerNetworkCallback(req, cb)
            logDiag("已开启系统 Wi-Fi 自动识别与网络绑定监听")
        } catch (e: Exception) {
            passiveWifiCallback = null
            logDiag("注册 Wi-Fi 监听失败: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun checkExistingSystemWifi(
        creds: C1ProProtocol.WifiHotspotCredentials,
        onNetworkReady: (localIpv4: String?) -> Unit
    ) {
        try {
            val currentSsid = currentConnectedWifiSsid()
            if (isMatchingPenSsid(currentSsid, creds)) {
                @Suppress("DEPRECATION")
                val wifiNet = connectivityManager.allNetworks.firstOrNull { net ->
                    connectivityManager.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                }
                if (wifiNet != null) {
                    val lp = connectivityManager.getLinkProperties(wifiNet)
                    bindAndNotify(wifiNet, lp, currentSsid.ifBlank { creds.ssid }, viaSystemWifi = true, onNetworkReady = onNetworkReady)
                }
            }
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun handlePassiveNetworkUpdate(network: Network, linkProperties: LinkProperties?) {
        // Don't collide if WifiNetworkSpecifier is actively managing the network
        if (specifierCallback != null) return
        val creds = activeCreds ?: return
        val ssid = currentConnectedWifiSsid()
        val ip = extractIpv4(linkProperties)
        val gw = extractGatewayIpv4(linkProperties)

        // Match either by SSID OR by typical C1 Pro / Realtek SoftAP IP when location hides SSID (<unknown ssid>)
        val ssidMatches = isMatchingPenSsid(ssid, creds)
        val unknownSsidPrivateAp = (ssid.isBlank() || ssid == "<unknown ssid>") &&
            ip != null &&
            connectivityManager.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == false

        if (ssidMatches || unknownSsidPrivateAp) {
            if (_state.value.boundLocalIpv4 == ip && _state.value.stage == PenWifiLinkStage.CONNECTED) return
            val label = if (ssidMatches) ssid else "${creds.ssid} (系统已连无外网热点)"
            logDiag("系统 Wi-Fi 已连上「$label」ip=${ip ?: "--"} gw=${gw ?: "--"}")
            bindAndNotify(network, linkProperties, label, viaSystemWifi = true, onNetworkReady = onNetworkReadyHandler)
        }
    }

    private fun stopPassiveSystemWifiWatch() {
        passiveWifiCallback?.let { cb ->
            try {
                connectivityManager.unregisterNetworkCallback(cb)
            } catch (_: Exception) {
            }
        }
        passiveWifiCallback = null
    }

    @SuppressLint("MissingPermission")
    fun connectDirectToPenWifi(
        ssn: String,
        hiddenOrFuzzyMode: Boolean = false,
        onNetworkBound: (localIpv4: String?) -> Unit = {}
    ) {
        val creds = C1ProProtocol.deriveWifiCredentials(ssn)
        if (creds == null) {
            _state.value = PenWifiLinkState(
                stage = PenWifiLinkStage.FAILED,
                statusText = "尚未获取录音笔 SN 号，请先蓝牙连接一次录音笔以自动读取 SSID 与密码"
            )
            return
        }
        activeCreds = creds
        onNetworkReadyHandler = onNetworkBound

        if (!wifiManager.isWifiEnabled) {
            _state.value = PenWifiLinkState(
                stage = PenWifiLinkStage.FAILED,
                targetSsid = creds.ssid,
                password = creds.password,
                statusText = "手机 Wi-Fi 未开启，请先打开 Wi-Fi 开关后再重试"
            )
            return
        }

        // If already connected to the pen hotspot via system Wi-Fi, just bind immediately!
        val existingSsid = currentConnectedWifiSsid()
        if (isMatchingPenSsid(existingSsid, creds)) {
            logDiag("检测到系统 Wi-Fi 已连上「$existingSsid」，直接绑定网络并启动 8081")
            startPassiveSystemWifiWatch(ssn, onNetworkBound)
            return
        }

        disconnectSpecifierOnly()

        val scanned = scanMatchingHotspot(creds)
        val targetSsid = scanned?.ssid?.takeIf { it.isNotBlank() } ?: creds.ssid

        _state.update {
            it.copy(
                stage = PenWifiLinkStage.SEARCHING,
                targetSsid = targetSsid,
                password = creds.password,
                scannedHotspot = scanned,
                boundLocalIpv4 = "",
                gatewayIpv4 = "",
                connectedViaSystemWifi = false,
                statusText = if (scanned != null) {
                    "已扫到「${scanned.ssid}」(${scanned.frequencyMhz}MHz ${scanned.rssiDbm}dBm)，正在发起系统直连..."
                } else if (hiddenOrFuzzyMode) {
                    "正在按隐藏热点/尾号 -${creds.suffix4} 强搜连接「$targetSsid」..."
                } else {
                    "正在系统寻找「$targetSsid」... 请确认笔端已短按电源键且蓝灯闪烁"
                }
            )
        }

        if (scanned != null) {
            logDiag("扫描命中: ${scanned.ssid} | ${scanned.bssid} | ${scanned.capabilities} | ${scanned.frequencyMhz}MHz ${scanned.rssiDbm}dBm")
        } else {
            logDiag("未在扫描缓存命中，使用推导 SSID=$targetSsid (hidden=$hiddenOrFuzzyMode)")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val specBuilder = WifiNetworkSpecifier.Builder()

            // Only attach WPA2 passphrase if AP is encrypted (or scan unavailable -> default WPA2)
            val isOpen = scanned?.isOpenNetwork == true
            if (!isOpen) {
                specBuilder.setWpa2Passphrase(creds.password)
            } else {
                logDiag("检测到开放热点 (无加密)，跳过 WPA2 密码设置")
            }

            if (hiddenOrFuzzyMode && scanned == null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    specBuilder.setSsid(targetSsid).setIsHiddenSsid(true)
                } else {
                    specBuilder.setSsidPattern(PatternMatcher(".*-${creds.suffix4}", PatternMatcher.PATTERN_ADVANCED_GLOB))
                }
            } else {
                specBuilder.setSsid(targetSsid)
                // Supplying BSSID dramatically improves Android 10-15 connection stability for Chinese UTF-8 SSIDs
                if (scanned != null && scanned.bssid.isNotBlank()) {
                    try {
                        specBuilder.setBssid(MacAddress.fromString(scanned.bssid))
                    } catch (_: Exception) {
                    }
                }
            }

            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specBuilder.build())
                .build()

            var lastBoundIp: String? = null
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    connectedAtMs = System.currentTimeMillis()
                    val lp = connectivityManager.getLinkProperties(network)
                    val ip = extractIpv4(lp)
                    lastBoundIp = ip
                    logDiag("onAvailable 触发! ip=${ip ?: "待DHCP"} gw=${extractGatewayIpv4(lp) ?: "--"}")
                    bindAndNotify(network, lp, targetSsid, viaSystemWifi = false, onNetworkReady = onNetworkBound)
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    val ip = extractIpv4(linkProperties)
                    if (ip != null && ip != lastBoundIp) {
                        lastBoundIp = ip
                        logDiag("DHCP IPv4 已分配: $ip (gw=${extractGatewayIpv4(linkProperties) ?: "--"})，重绑 8081")
                        bindAndNotify(network, linkProperties, targetSsid, viaSystemWifi = false, onNetworkReady = onNetworkBound)
                    }
                }

                override fun onUnavailable() {
                    logDiag("onUnavailable: 系统提示无法连接或用户取消 (若小米/OPPO/vivo 请改用「免密写入系统 Wi-Fi」)")
                    unbindProcessNetwork()
                    releaseWifiLock()
                    _state.update {
                        it.copy(
                            stage = PenWifiLinkStage.FAILED,
                            statusText = "直连通道被系统拒绝或中断：若提示「无法连接」或连上秒断，请先在系统 WLAN 中「忘记此网络」+ 暂时关闭「WLAN助理/智能切网」，或直接点下方「免密写入系统 Wi-Fi」！"
                        )
                    }
                }

                override fun onLost(network: Network) {
                    val durSec = ((System.currentTimeMillis() - connectedAtMs) / 1000.0).coerceAtLeast(0.0)
                    logDiag("onLost: 热点连接已断开 (仅维持 ${"%.1f".format(durSec)}s)")
                    unbindProcessNetwork()
                    releaseWifiLock()
                    _state.update {
                        it.copy(
                            stage = if (durSec < 4.0) PenWifiLinkStage.FAILED else PenWifiLinkStage.IDLE,
                            boundLocalIpv4 = "",
                            gatewayIpv4 = "",
                            statusText = if (durSec < 4.0) {
                                "连上后仅 ${"%.1f".format(durSec)} 秒即被系统断开：这是国产系统对无外网 P2P 热点的拦截。请改点下方「免密写入系统 Wi-Fi」并在系统提示“无互联网连接”时选「保持连接」！"
                            } else {
                                "笔端 Wi-Fi 热点已断开，已恢复正常网络"
                            }
                        )
                    }
                }
            }
            specifierCallback = callback
            try {
                connectivityManager.requestNetwork(request, callback, 45_000)
                logDiag("已向系统发起 WifiNetworkSpecifier 直连请求")
            } catch (e: Exception) {
                specifierCallback = null
                logDiag("requestNetwork 异常: ${e.message}")
                _state.update {
                    it.copy(
                        stage = PenWifiLinkStage.FAILED,
                        statusText = "发起 Wi-Fi 直连失败：${e.message ?: "系统拒绝"}"
                    )
                }
            }
        } else {
            connectLegacyWifi(targetSsid, creds.password, onNetworkBound)
        }
    }

    /**
     * Builds the official Android 11+ (API 30+) Intent to save the pen's SSID + WPA2 password
     * directly into System Wi-Fi without manual password entry.
     * Bypasses WifiNetworkSpecifier's local-only sandbox drops on MIUI/HyperOS/ColorOS/OriginOS!
     */
    fun buildSaveToSystemWifiIntent(ssn: String): Intent? {
        val creds = C1ProProtocol.deriveWifiCredentials(ssn) ?: return null
        val scanned = scanMatchingHotspot(creds)
        val targetSsid = scanned?.ssid?.takeIf { it.isNotBlank() } ?: creds.ssid
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val suggestion = WifiNetworkSuggestion.Builder()
                .setSsid(targetSsid)
                .apply {
                    if (scanned?.isOpenNetwork != true) {
                        setWpa2Passphrase(creds.password)
                    }
                }
                .setIsHiddenSsid(false)
                .build()
            logDiag("唤起系统保存网络弹窗: SSID=$targetSsid (密码已自动填入)")
            return Intent(Settings.ACTION_WIFI_ADD_NETWORKS).apply {
                putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(suggestion))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return null
    }

    private fun bindAndNotify(
        network: Network,
        linkProperties: LinkProperties?,
        ssidLabel: String,
        viaSystemWifi: Boolean,
        onNetworkReady: ((localIpv4: String?) -> Unit)?
    ) {
        acquireWifiLock()
        val boundOk = try {
            connectivityManager.bindProcessToNetwork(network)
        } catch (e: Exception) {
            logDiag("bindProcessToNetwork 失败: ${e.message}")
            false
        }
        val ip = extractIpv4(linkProperties)
        val gw = extractGatewayIpv4(linkProperties)
        logDiag("bindProcessToNetwork=$boundOk | 本机IP=${ip ?: "--"} | 笔端网关=${gw ?: "--"}")
        _state.update {
            it.copy(
                stage = PenWifiLinkStage.CONNECTED,
                targetSsid = ssidLabel,
                boundLocalIpv4 = ip.orEmpty(),
                gatewayIpv4 = gw.orEmpty(),
                connectedViaSystemWifi = viaSystemWifi,
                statusText = if (ip != null) {
                    "已连上「$ssidLabel」($ip)，8081 端口已绑定等待笔端握手..."
                } else {
                    "已连上「$ssidLabel」，等待 DHCP 分配 IP..."
                }
            )
        }
        onNetworkReady?.invoke(ip)
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun connectLegacyWifi(ssid: String, password: String, onNetworkBound: (String?) -> Unit) {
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
            onNetworkBound(null)
        } catch (e: Exception) {
            _state.update {
                it.copy(stage = PenWifiLinkStage.FAILED, statusText = "连接失败：${e.message}")
            }
        }
    }

    private fun disconnectSpecifierOnly() {
        specifierCallback?.let { cb ->
            try {
                connectivityManager.unregisterNetworkCallback(cb)
            } catch (_: Exception) {
            }
        }
        specifierCallback = null
    }

    fun disconnectPenWifi(resetState: Boolean = true) {
        disconnectSpecifierOnly()
        stopPassiveSystemWifiWatch()
        unbindProcessNetwork()
        releaseWifiLock()
        if (resetState) {
            _state.update {
                it.copy(
                    stage = PenWifiLinkStage.IDLE,
                    boundLocalIpv4 = "",
                    gatewayIpv4 = "",
                    connectedViaSystemWifi = false,
                    statusText = "已断开笔端 Wi-Fi 热点，恢复正常网络"
                )
            }
        }
    }

    private fun acquireWifiLock() {
        if (wifiLock?.isHeld == true) return
        try {
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wifiManager.createWifiLock(mode, "C1ProOpen::PenWifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWifiLock() {
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    private fun unbindProcessNetwork() {
        try {
            connectivityManager.bindProcessToNetwork(null)
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun currentConnectedWifiSsid(): String {
        return try {
            val info: WifiInfo? = wifiManager.connectionInfo
            info?.ssid?.trim()?.removePrefix("\"")?.removeSuffix("\"").orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    private fun isMatchingPenSsid(ssid: String, creds: C1ProProtocol.WifiHotspotCredentials): Boolean {
        if (ssid.isBlank() || ssid == "<unknown ssid>") return false
        return ssid == creds.ssid || ssid.endsWith("-${creds.suffix4}")
    }

    private fun extractIpv4(lp: LinkProperties?): String? {
        return lp?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress }
            ?.address?.hostAddress
    }

    private fun extractGatewayIpv4(lp: LinkProperties?): String? {
        return lp?.routes
            ?.firstOrNull { it.gateway is Inet4Address && it.gateway?.isAnyLocalAddress == false }
            ?.gateway?.hostAddress
    }

    fun buildOpenSystemWifiIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
