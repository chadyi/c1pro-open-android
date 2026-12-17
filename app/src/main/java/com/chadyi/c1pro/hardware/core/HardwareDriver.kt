package com.chadyi.c1pro.hardware.core

/**
 * Transport mechanism used by a supported voice recording hardware driver.
 */
enum class HardwareTransport(val displayName: String) {
    BLE_CUSTOM("专有蓝牙 BLE 协议"),
    BLUETOOTH_AUDIO("标准蓝牙音频 (HFP/SCO/LE)"),
    USB_AUDIO_UAC("USB-C 外置麦克风 / 声卡 (UAC)"),
    USB_MASS_STORAGE("USB-C U盘直读 / 多格式音频导入"),
    WIFI_DIRECT("设备 Wi-Fi 直连快传"),
    BUILT_IN_MIC("手机内置麦克风")
}

/**
 * Capability flags exposed by a hardware driver.
 */
enum class HardwareCapability(val label: String) {
    LIVE_AUDIO_STREAM("实时音频流"),
    ON_DEVICE_FILE_SYNC("机内文件同步"),
    WIFI_FAST_TRANSFER("Wi-Fi 极速快传"),
    USB_DISK_IMPORT("USB 存储导入"),
    PHYSICAL_BUTTON_TRIGGER("机身按键联动"),
    BATTERY_TELEMETRY("电量/存储遥测"),
    DUAL_MIC_STEREO("双麦/立体声")
}

enum class DriverSupportLevel(val badge: String) {
    VERIFIED("已实机验证"),
    BUILT_IN("内置即用"),
    ROADMAP("开源适配计划")
}

/**
 * Metadata descriptor for pluggable hardware drivers.
 * New recorder hardware (e.g., Omi, Plaud, HiDock, white-label BLE recorder cards)
 * can plug into the same live ASR, highlight bookmarking, local voiceprint & LLM pipeline.
 */
data class HardwareDriverDescriptor(
    val id: String,
    val name: String,
    val vendor: String,
    val transport: HardwareTransport,
    val supportLevel: DriverSupportLevel,
    val capabilities: Set<HardwareCapability>,
    val description: String,
    val protocolSpec: String = ""
)

/**
 * Central registry of built-in and planned multi-hardware recorder drivers.
 */
object HardwareDriverRegistry {

    val allDrivers: List<HardwareDriverDescriptor> = listOf(
        HardwareDriverDescriptor(
            id = "tinnotech_sogou_ble",
            name = "搜狗 / Tinnotech 系列 BLE 录音笔",
            vendor = "Sogou / Tinnotech",
            transport = HardwareTransport.BLE_CUSTOM,
            supportLevel = DriverSupportLevel.VERIFIED,
            capabilities = setOf(
                HardwareCapability.LIVE_AUDIO_STREAM,
                HardwareCapability.ON_DEVICE_FILE_SYNC,
                HardwareCapability.WIFI_FAST_TRANSFER,
                HardwareCapability.USB_DISK_IMPORT,
                HardwareCapability.PHYSICAL_BUTTON_TRIGGER,
                HardwareCapability.BATTERY_TELEMETRY,
                HardwareCapability.DUAL_MIC_STEREO
            ),
            description = "已实机验证搜狗 C1 Pro (C19N)；支持 BLE 实时 Opus 音频流、按键联动拉起、机内文件同步与 Wi-Fi 自动寻网快传，协议框架可扩展 C1 / C1 Max / C2 同源硬件。",
            protocolSpec = "BLE Service 0x1910 (2BB1/2BB0) + Wi-Fi WS :8081"
        ),
        HardwareDriverDescriptor(
            id = "android_external_audio",
            name = "通用外置麦克风（蓝牙耳机 / 领夹麦 / USB-C 声卡）",
            vendor = "Generic UAC / Bluetooth",
            transport = HardwareTransport.USB_AUDIO_UAC,
            supportLevel = DriverSupportLevel.BUILT_IN,
            capabilities = setOf(
                HardwareCapability.LIVE_AUDIO_STREAM
            ),
            description = "直连任意 USB-C 外置麦克风（如 DJI Mic、Rode、博雅、桌面声卡）、蓝牙耳机麦 (SCO/LE Audio) 或有线 3.5mm 麦，直接接入实时流式转写、AGC 增益与本地声纹。",
            protocolSpec = "Android AudioRecord preferredDevice + Bluetooth SCO / UAC"
        ),
        HardwareDriverDescriptor(
            id = "generic_usb_recorder",
            name = "通用 USB U盘录音笔与多格式导入",
            vendor = "Sony / iFlytek / Olympus / Aigo / Philips",
            transport = HardwareTransport.USB_MASS_STORAGE,
            supportLevel = DriverSupportLevel.BUILT_IN,
            capabilities = setOf(
                HardwareCapability.USB_DISK_IMPORT
            ),
            description = "通过 USB-C OTG 或文件选择批量导入任意品牌录音笔文件，自动硬件解码 WAV / MP3 / M4A / AAC / OPUS / OGG / FLAC / AVO 并执行离线转写、声纹分离与 AI 纪要。",
            protocolSpec = "Android SAF + MediaCodec Hardware Decoder"
        ),
        HardwareDriverDescriptor(
            id = "phone_builtin_mic",
            name = "手机内置麦克风",
            vendor = "Android",
            transport = HardwareTransport.BUILT_IN_MIC,
            supportLevel = DriverSupportLevel.BUILT_IN,
            capabilities = setOf(
                HardwareCapability.LIVE_AUDIO_STREAM
            ),
            description = "零外设即时开录，复用完整流式转写、音量键息屏打点与会议纪要链路。",
            protocolSpec = "Android AudioRecord 16 kHz PCM16"
        ),
        HardwareDriverDescriptor(
            id = "omi_open_wearable",
            name = "Omi / Friend 开源 BLE 穿戴录音硬件",
            vendor = "BasedHardware (Open Protocol)",
            transport = HardwareTransport.BLE_CUSTOM,
            supportLevel = DriverSupportLevel.ROADMAP,
            capabilities = setOf(
                HardwareCapability.LIVE_AUDIO_STREAM,
                HardwareCapability.BATTERY_TELEMETRY
            ),
            description = "兼容基于开源 BLE GATT Audio Service 的 nRF52/ESP32 穿戴录音吊坠与 DIY 开源硬件（Opus/PCM8/PCM16）。",
            protocolSpec = "BLE Service 19B10000-E8F2-537E-4F6C-D104768A1214"
        ),
        HardwareDriverDescriptor(
            id = "plaud_card_ble",
            name = "Plaud Note / 卡片式 BLE 录音硬件",
            vendor = "Plaud / White-label BLE Cards",
            transport = HardwareTransport.BLE_CUSTOM,
            supportLevel = DriverSupportLevel.ROADMAP,
            capabilities = setOf(
                HardwareCapability.LIVE_AUDIO_STREAM,
                HardwareCapability.ON_DEVICE_FILE_SYNC,
                HardwareCapability.WIFI_FAST_TRANSFER,
                HardwareCapability.BATTERY_TELEMETRY
            ),
            description = "基于公开社区逆向/开放 SDK 适配磁吸卡片式 AI 录音硬件（含同源 Tinnotech 方案及公版 BLE 录音卡）。",
            protocolSpec = "BLE GATT + Encrypted/Raw Opus Sync"
        ),
        HardwareDriverDescriptor(
            id = "hidock_jensen",
            name = "HiDock H1 / P1 会议录音底座",
            vendor = "HiDock (Jensen Protocol)",
            transport = HardwareTransport.USB_MASS_STORAGE,
            supportLevel = DriverSupportLevel.ROADMAP,
            capabilities = setOf(
                HardwareCapability.ON_DEVICE_FILE_SYNC,
                HardwareCapability.BATTERY_TELEMETRY
            ),
            description = "计划接入社区开源 Jensen USB/BLE 协议，支持直接拉取 HiDock 桌面/随身录音机内文件。",
            protocolSpec = "USB Bulk / BLE Jensen Framing"
        )
    )

    fun activeDrivers(): List<HardwareDriverDescriptor> =
        allDrivers.filter { it.supportLevel != DriverSupportLevel.ROADMAP }

    fun roadmapDrivers(): List<HardwareDriverDescriptor> =
        allDrivers.filter { it.supportLevel == DriverSupportLevel.ROADMAP }

    fun byId(id: String): HardwareDriverDescriptor? = allDrivers.firstOrNull { it.id == id }
}
