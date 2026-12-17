package com.chadyi.c1pro.hardware.core

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ExternalInputCategory(val label: String) {
    USB_AUDIO("USB-C 麦/声卡"),
    BLUETOOTH_MIC("蓝牙耳机/领夹麦"),
    WIRED_HEADSET("有线耳机麦"),
    BUILTIN("手机内置麦")
}

data class AudioInputDeviceUi(
    val id: Int,
    val name: String,
    val category: ExternalInputCategory,
    val isExternal: Boolean,
    val sampleRates: List<Int> = emptyList()
)

/**
 * Live discovery manager for standard Android external audio capture hardware:
 * - USB-C UAC microphones / wireless lavalier receivers (DJI Mic, Rode, Boya, audio interfaces)
 * - Bluetooth HFP/SCO & BLE Audio headsets/mics
 * - Wired 3.5mm headset mics
 * - Built-in phone microphone fallback
 */
class ExternalAudioInputManager(context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _inputs = MutableStateFlow<List<AudioInputDeviceUi>>(emptyList())
    val inputs: StateFlow<List<AudioInputDeviceUi>> = _inputs.asStateFlow()

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshDevices()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshDevices()
        }
    }

    init {
        refreshDevices()
        try {
            audioManager.registerAudioDeviceCallback(deviceCallback, null)
        } catch (_: Exception) {
        }
    }

    fun refreshDevices() {
        val raw = try {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).toList()
        } catch (_: Exception) {
            emptyList()
        }

        val mapped = raw.mapNotNull { info -> mapDevice(info) }
            .distinctBy { "${it.category}_${it.name}_${it.id}" }
            .sortedWith(
                compareBy<AudioInputDeviceUi> {
                    when (it.category) {
                        ExternalInputCategory.USB_AUDIO -> 0
                        ExternalInputCategory.BLUETOOTH_MIC -> 1
                        ExternalInputCategory.WIRED_HEADSET -> 2
                        ExternalInputCategory.BUILTIN -> 3
                    }
                }.thenBy { it.name }
            )
        _inputs.value = mapped
    }

    fun externalInputs(): List<AudioInputDeviceUi> = _inputs.value.filter { it.isExternal }

    /**
     * Resolves an AudioDeviceInfo suitable for AudioRecord.setPreferredDevice().
     * When preferredId == -1 and preferExternal == true, picks the highest-priority external mic
     * (USB-C -> Bluetooth -> Wired) if connected.
     */
    fun resolveDeviceInfo(preferredId: Int, preferExternal: Boolean): AudioDeviceInfo? {
        val allRaw = try {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).toList()
        } catch (_: Exception) {
            emptyList()
        }
        if (preferredId > 0) {
            allRaw.firstOrNull { it.id == preferredId }?.let { return it }
        }
        if (!preferExternal) return null

        val priority = listOf(
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) AudioDeviceInfo.TYPE_BLE_HEADSET else -1,
            AudioDeviceInfo.TYPE_WIRED_HEADSET
        )
        for (type in priority) {
            if (type < 0) continue
            val match = allRaw.firstOrNull { it.type == type }
            if (match != null) return match
        }
        return null
    }

    fun resolveLabel(preferredId: Int, preferExternal: Boolean): String {
        val info = resolveDeviceInfo(preferredId, preferExternal) ?: return "手机内置麦"
        val mapped = mapDevice(info)
        return mapped?.name ?: info.productName?.toString()?.takeIf { it.isNotBlank() } ?: "外置麦克风"
    }

    private fun mapDevice(info: AudioDeviceInfo): AudioInputDeviceUi? {
        val category = when (info.type) {
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET -> ExternalInputCategory.USB_AUDIO

            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> ExternalInputCategory.BLUETOOTH_MIC

            AudioDeviceInfo.TYPE_WIRED_HEADSET -> ExternalInputCategory.WIRED_HEADSET

            AudioDeviceInfo.TYPE_BUILTIN_MIC -> ExternalInputCategory.BUILTIN

            else -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                    ExternalInputCategory.BLUETOOTH_MIC
                } else {
                    return null
                }
            }
        }

        val rawName = info.productName?.toString()?.trim().orEmpty()
        val displayName = when {
            category == ExternalInputCategory.BUILTIN -> "手机内置麦克风"
            rawName.isNotBlank() && !rawName.equals(Build.MODEL, ignoreCase = true) -> rawName
            else -> category.label
        }

        return AudioInputDeviceUi(
            id = info.id,
            name = displayName,
            category = category,
            isExternal = category != ExternalInputCategory.BUILTIN,
            sampleRates = info.sampleRates.toList()
        )
    }
}
