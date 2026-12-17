package com.chadyi.c1pro.hardware.c1pro

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

/**
 * Verified BLE & Wi-Fi binary protocol for Sogou AI Voice Recorder C1 Pro (model C19N, productType=521).
 * All multi-byte integer fields are Little-Endian.
 */
object C1ProProtocol {

    val SERVICE_UUID: UUID = UUID.fromString("00001910-0000-1000-8000-00805f9b34fb")
    val CHAR_WRITE_UUID: UUID = UUID.fromString("00002bb1-0000-1000-8000-00805f9b34fb")
    val CHAR_NOTIFY_UUID: UUID = UUID.fromString("00002bb0-0000-1000-8000-00805f9b34fb")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val WIFI_WS_PORT = 8081
    const val OPUS_SAMPLE_RATE = 16000
    const val OPUS_CHANNELS = 2
    const val OPUS_FRAME_BYTES = 160
    const val BLE_AUDIO_CHUNK_BYTES = 80
    const val BYTES_PER_SECOND_OPUS = 8000 // 50 frames/sec * 160 bytes

    // Default deterministic local binding token matching our live-paired C1 Pro
    const val DEFAULT_BIND_TOKEN_SEED = "sogou-c19n-local-v1"

    fun deriveBindToken(seed: String = DEFAULT_BIND_TOKEN_SEED): String {
        val digest = MessageDigest.getInstance("MD5").digest(seed.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    fun normalizeTokenBytes(token: String): ByteArray {
        val clean = token.trim().ifEmpty { deriveBindToken() }
        val bytes = clean.toByteArray(StandardCharsets.US_ASCII)
        return when {
            bytes.size == 16 -> bytes
            bytes.size > 16 -> bytes.copyOf(16)
            else -> bytes + ByteArray(16 - bytes.size) { '0'.code.toByte() }
        }
    }

    // ---- Command IDs ----
    const val CMD_HANDSHAKE = 1
    const val CMD_GET_SSN = 2
    const val CMD_GET_STATE = 3
    const val CMD_TIME_SYNC = 4
    const val CMD_DEPAIR = 5
    const val CMD_GET_STORAGE = 6
    const val CMD_COMMON_SETTINGS = 8
    const val CMD_BATT_STATUS = 9
    const val CMD_WIFI_OPEN_IND = 10
    const val CMD_RECORD_START = 20
    const val CMD_RECORD_PAUSE = 21
    const val CMD_RECORD_RESUME = 22
    const val CMD_RECORD_STOP = 23
    const val CMD_RECORD_START_CNF = 24
    const val CMD_GET_REC_SESSIONS = 26
    const val CMD_SYNC_FILE_START = 28
    const val CMD_SYNC_FILE_STOP = 29
    const val CMD_SYNC_FILE_DEL_REQ = 30
    const val CMD_SYNC_FILE_DEL_RSP = 31
    const val CMD_SYNC_STAT_FILE = 61

    private fun buildCommand(cmdId: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        val buf = ByteBuffer.allocate(3 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(1.toByte())
        buf.putShort(cmdId.toShort())
        buf.put(payload)
        return buf.array()
    }

    fun buildHandshakeStep1(token: String): ByteArray {
        val tok = normalizeTokenBytes(token)
        val payload = ByteArray(3 + 16)
        payload[0] = 2
        payload[1] = 3
        payload[2] = 0
        System.arraycopy(tok, 0, payload, 3, 16)
        return buildCommand(CMD_HANDSHAKE, payload)
    }

    fun buildHandshakeStep2(token: String): ByteArray {
        val tok = normalizeTokenBytes(token)
        val payload = ByteArray(3 + 16)
        payload[0] = 2
        payload[1] = 3
        payload[2] = 1
        System.arraycopy(tok, 0, payload, 3, 16)
        return buildCommand(CMD_HANDSHAKE, payload)
    }

    fun buildGetState(): ByteArray = buildCommand(CMD_GET_STATE)

    fun buildTimeSync(epochSeconds: Long = System.currentTimeMillis() / 1000L): ByteArray {
        val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(epochSeconds.toInt())
        return buildCommand(CMD_TIME_SYNC, buf.array())
    }

    fun buildDepair(keepData: Boolean = true): ByteArray =
        buildCommand(CMD_DEPAIR, byteArrayOf(if (keepData) 1 else 0))

    fun buildGetStorage(): ByteArray = buildCommand(CMD_GET_STORAGE)

    fun buildQueryCommonSettings(): ByteArray = buildCommand(CMD_COMMON_SETTINGS, byteArrayOf(1))

    fun buildUpdateCommonSettings(recLed: Int, recScene: Int, recMode: Int): ByteArray =
        buildCommand(
            CMD_COMMON_SETTINGS,
            byteArrayOf(2, recLed.toByte(), recScene.toByte(), recMode.toByte())
        )

    fun buildGetBatteryStatus(): ByteArray = buildCommand(CMD_BATT_STATUS)

    /**
     * @param mode 1 = standard live/local recording, 2 = simultaneous mode
     * @param scene 1 = common/meeting, 2 = interview, 3 = speech, 4 = music
     */
    fun buildRecordStart(mode: Int = 1, scene: Int = 1): ByteArray =
        buildCommand(CMD_RECORD_START, byteArrayOf(mode.toByte(), scene.toByte()))

    fun buildRecordPause(sessionId: Int): ByteArray {
        val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(sessionId)
        return buildCommand(CMD_RECORD_PAUSE, buf.array())
    }

    fun buildRecordResume(sessionId: Int, scene: Int = 1): ByteArray {
        val buf = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(sessionId)
        buf.put(scene.toByte())
        return buildCommand(CMD_RECORD_RESUME, buf.array())
    }

    fun buildRecordStop(): ByteArray = buildCommand(CMD_RECORD_STOP)

    fun buildGetRecSessions(startTimeSec: Int = 0, endTimeSec: Int = 0, includeAll: Boolean = false): ByteArray {
        val buf = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(startTimeSec)
        buf.putInt(endTimeSec)
        buf.put(if (includeAll) 1.toByte() else 0.toByte())
        return buildCommand(CMD_GET_REC_SESSIONS, buf.array())
    }

    /**
     * Start streaming or downloading a session's Opus audio.
     * Pass offsetBytes = 0, lengthBytes = 0 for continuous live streaming or full-file download.
     */
    fun buildSyncFileStart(sessionId: Int, offsetBytes: Int = 0, lengthBytes: Int = 0): ByteArray {
        val buf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(sessionId)
        buf.putInt(offsetBytes)
        buf.putInt(lengthBytes)
        return buildCommand(CMD_SYNC_FILE_START, buf.array())
    }

    fun buildSyncFileStop(): ByteArray = buildCommand(CMD_SYNC_FILE_STOP)

    fun buildDeleteFile(sessionId: Int): ByteArray {
        val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(sessionId)
        return buildCommand(CMD_SYNC_FILE_DEL_REQ, buf.array())
    }

    // ---- Parsed Notification Models ----

    sealed class BlePacket {
        data class HandshakeConfirm(val status: Int, val protocolVersion: Int, val timezone: Int) : BlePacket()
        data class DeviceIdentity(val ssn: String, val versionFlag: String, val firmwareVersion: Int, val isBound: Boolean) : BlePacket()
        data class DeviceState(val rawState: Int, val uDiskMounted: Boolean, val privacyMode: Boolean, val keyState: Int) : BlePacket()
        data class TimeSyncConfirm(val timestamp: Int, val success: Boolean) : BlePacket()
        data class StorageInfo(val totalKb: Long, val freeKb: Long, val bytesPerSec: Long, val isFull: Boolean) : BlePacket()
        data class CommonSettings(val recLed: Int, val recScene: Int, val recMode: Int) : BlePacket()
        data class BatteryStatus(val charging: Boolean, val levelPercent: Int) : BlePacket()
        data class WifiOpenIndication(val status: Int) : BlePacket()
        data class RecordStarted(val sessionId: Int, val scene: Int, val startOffset: Int, val status: Int, val fromPenKey: Boolean) : BlePacket()
        data class RecordPaused(val sessionId: Int, val status: Int) : BlePacket()
        data class RecordResumed(val sessionId: Int, val status: Int) : BlePacket()
        data class RecordStopped(val sessionId: Int, val reason: Int, val fileExists: Boolean, val fileSizeBytes: Int) : BlePacket()
        data class RecSessionsPage(val total: Int, val startIndex: Int, val sessions: List<PenRecordingSession>, val isComplete: Boolean) : BlePacket()
        data class SyncFileHead(val sessionId: Int, val status: Int) : BlePacket()
        data class SyncFileTail(val sessionId: Int, val extra: Int) : BlePacket()
        data class SyncFileStopAck(val rawLen: Int) : BlePacket()
        data class DeleteFileResponse(val sessionId: Int, val status: Int) : BlePacket()
        data class AudioChunk(val sessionId: Int, val offsetBytes: Int, val payload: ByteArray) : BlePacket()
        data class Unknown(val packetType: Int, val cmdId: Int, val raw: ByteArray) : BlePacket()
    }

    data class PenRecordingSession(
        val sessionId: Int,
        val fileSizeBytes: Int,
        val sceneAttr: Int,
        val extraAttr: Int
    ) {
        val estimatedDurationSec: Int
            get() = (fileSizeBytes / BYTES_PER_SECOND_OPUS).coerceAtLeast(1)
    }

    fun parseNotification(raw: ByteArray): BlePacket {
        if (raw.isEmpty()) return BlePacket.Unknown(-1, -1, raw)
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val packetType = buf.get(0).toInt() and 0xFF

        if (packetType == 2 && raw.size >= 10) {
            val sessionId = buf.getInt(1)
            val offsetBytes = buf.getInt(5)
            val chunkLen = buf.get(9).toInt() and 0xFF
            val actualLen = chunkLen.coerceAtMost(raw.size - 10)
            val audioBytes = if (actualLen > 0) raw.copyOfRange(10, 10 + actualLen) else ByteArray(0)
            return BlePacket.AudioChunk(sessionId, offsetBytes, audioBytes)
        }

        if (packetType != 1 || raw.size < 3) {
            return BlePacket.Unknown(packetType, -1, raw)
        }

        val cmdId = buf.getShort(1).toInt() and 0xFFFF
        return when (cmdId) {
            CMD_HANDSHAKE -> {
                if (raw.size < 7) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.HandshakeConfirm(
                    status = raw[3].toInt() and 0xFF,
                    protocolVersion = buf.getShort(4).toInt() and 0xFFFF,
                    timezone = raw[6].toInt() and 0xFF
                )
            }

            CMD_GET_SSN -> {
                if (raw.size < 64) return BlePacket.Unknown(packetType, cmdId, raw)
                val ssnBytes = raw.copyOfRange(3, 59)
                val nullIdx = ssnBytes.indexOf(0)
                val ssn = String(
                    if (nullIdx >= 0) ssnBytes.copyOfRange(0, nullIdx) else ssnBytes,
                    StandardCharsets.UTF_8
                ).trim()
                val versionFlag = raw[59].toInt().toChar().toString()
                val fwVer = (raw[60].toInt() and 0xFF) or
                    ((raw[61].toInt() and 0xFF) shl 8) or
                    ((raw[62].toInt() and 0xFF) shl 16)
                val isBound = (raw[63].toInt() and 0xFF) == 1
                BlePacket.DeviceIdentity(ssn, versionFlag, fwVer, isBound)
            }

            CMD_GET_STATE -> {
                if (raw.size < 10) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.DeviceState(
                    rawState = buf.getInt(3),
                    uDiskMounted = (raw[7].toInt() and 0xFF) == 1,
                    privacyMode = (raw[8].toInt() and 0xFF) == 1,
                    keyState = raw[9].toInt() and 0xFF
                )
            }

            CMD_TIME_SYNC -> {
                if (raw.size < 8) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.TimeSyncConfirm(
                    timestamp = buf.getInt(3),
                    success = (raw[7].toInt() and 0xFF) == 1
                )
            }

            CMD_GET_STORAGE -> {
                if (raw.size < 16) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.StorageInfo(
                    totalKb = buf.getInt(3).toLong() and 0xFFFFFFFFL,
                    freeKb = buf.getInt(7).toLong() and 0xFFFFFFFFL,
                    bytesPerSec = buf.getInt(11).toLong() and 0xFFFFFFFFL,
                    isFull = (raw[15].toInt() and 0xFF) == 1
                )
            }

            CMD_COMMON_SETTINGS -> {
                when {
                    raw.size >= 6 -> BlePacket.CommonSettings(
                        recLed = raw[3].toInt() and 0xFF,
                        recScene = raw[4].toInt() and 0xFF,
                        recMode = raw[5].toInt() and 0xFF
                    )
                    raw.size >= 4 -> BlePacket.CommonSettings(
                        recLed = raw[3].toInt() and 0xFF,
                        recScene = 1,
                        recMode = 0
                    )
                    else -> BlePacket.Unknown(packetType, cmdId, raw)
                }
            }

            CMD_BATT_STATUS -> {
                if (raw.size < 5) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.BatteryStatus(
                    charging = (raw[3].toInt() and 0xFF) == 1,
                    levelPercent = (raw[4].toInt() and 0xFF).coerceIn(0, 100)
                )
            }

            CMD_WIFI_OPEN_IND -> {
                if (raw.size < 4) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.WifiOpenIndication(status = raw[3].toInt() and 0xFF)
            }

            CMD_RECORD_START, CMD_RECORD_START_CNF -> {
                if (raw.size < 13) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.RecordStarted(
                    sessionId = buf.getInt(3),
                    scene = raw[7].toInt() and 0xFF,
                    startOffset = buf.getInt(8),
                    status = raw[12].toInt() and 0xFF,
                    fromPenKey = (cmdId == CMD_RECORD_START)
                )
            }

            CMD_RECORD_PAUSE -> {
                if (raw.size < 13) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.RecordPaused(sessionId = buf.getInt(3), status = raw[12].toInt() and 0xFF)
            }

            CMD_RECORD_RESUME -> {
                if (raw.size < 13) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.RecordResumed(sessionId = buf.getInt(3), status = raw[12].toInt() and 0xFF)
            }

            CMD_RECORD_STOP -> {
                if (raw.size < 13) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.RecordStopped(
                    sessionId = buf.getInt(3),
                    reason = raw[7].toInt() and 0xFF,
                    fileExists = (raw[8].toInt() and 0xFF) == 1,
                    fileSizeBytes = buf.getInt(9)
                )
            }

            CMD_GET_REC_SESSIONS -> {
                if (raw.size < 11) return BlePacket.Unknown(packetType, cmdId, raw)
                val total = buf.getShort(7).toInt() and 0xFFFF
                val startIdx = buf.getShort(9).toInt() and 0xFFFF
                val list = mutableListOf<PenRecordingSession>()
                var pos = 11
                while (pos + 10 <= raw.size) {
                    val sid = buf.getInt(pos)
                    if (sid == 0) break
                    val sizeBytes = buf.getInt(pos + 4)
                    val attrLow = raw[pos + 8].toInt() and 0xFF
                    val attrHigh = raw[pos + 9].toInt() and 0xFF
                    list.add(PenRecordingSession(sid, sizeBytes, attrLow, attrHigh))
                    pos += 10
                }
                val isComplete = (total == 0) || (startIdx + list.size >= total)
                BlePacket.RecSessionsPage(total, startIdx, list, isComplete)
            }

            CMD_SYNC_FILE_START -> {
                if (raw.size < 8) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.SyncFileHead(sessionId = buf.getInt(3), status = raw[7].toInt() and 0xFF)
            }

            CMD_SYNC_FILE_STOP -> {
                if (raw.size < 9) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.SyncFileTail(
                    sessionId = buf.getInt(3),
                    extra = buf.getShort(7).toInt() and 0xFFFF
                )
            }

            CMD_SYNC_FILE_DEL_REQ -> BlePacket.SyncFileStopAck(raw.size)

            CMD_SYNC_FILE_DEL_RSP -> {
                if (raw.size < 8) return BlePacket.Unknown(packetType, cmdId, raw)
                BlePacket.DeleteFileResponse(sessionId = buf.getInt(3), status = raw[7].toInt() and 0xFF)
            }

            else -> BlePacket.Unknown(packetType, cmdId, raw)
        }
    }

    // ---- Wi-Fi Fast Transfer Hotspot Credentials & WebSocket Framing ----
    // Verified from Sogou WifiControlManager.kt + DeviceFactory.kt + C1ProConfig.kt:
    //   SSID = "<ModelPrefix>-<last 4 chars of 16-char SN>" (e.g. "搜狗AI录音笔C1 Pro-7101")
    //   WPA2 Passphrase = last 8 chars of 16-char SN (ssn.substring(8))
    // Header (8 bytes): [totalLen: 3B LE][version=1: 1B][type: 2B LE][jsonLen: 2B LE][jsonBytes][binaryPayload]

    const val WIFI_TYPE_HANDSHAKE = 1
    const val WIFI_TYPE_SAYHELLO = 2
    const val WIFI_TYPE_POWER = 3
    const val WIFI_TYPE_CLOSE = 4
    const val WIFI_TYPE_RECORD_TIP = 5
    const val WIFI_TYPE_FILE_LIST = 11
    const val WIFI_TYPE_FILE_DOWN = 12
    const val WIFI_TYPE_FILE_CONTENT = 13
    const val WIFI_TYPE_FILE_DELETE = 14
    const val WIFI_TYPE_STOP_DOWN = 15

    data class WifiHotspotCredentials(
        val ssn: String,
        val ssid: String,
        val password: String,
        val suffix4: String
    )

    fun deriveWifiCredentials(ssn: String): WifiHotspotCredentials? {
        val clean = ssn.trim()
        if (clean.length < 12) return null
        val prefix = when {
            clean.startsWith("521") -> "搜狗AI录音笔C1 Pro"
            clean.startsWith("524") -> "搜狗AI录音笔C1 Max"
            clean.startsWith("525") -> "搜狗AI录音笔C2"
            clean.startsWith("506") || clean.startsWith("520") -> "搜狗AI录音笔C1"
            else -> "搜狗AI录音笔C1 Pro"
        }
        val suffix4 = if (clean.length >= 16) clean.substring(12, 16) else clean.takeLast(4)
        val password = if (clean.length >= 16) clean.substring(8, 16) else clean.takeLast(8)
        return WifiHotspotCredentials(
            ssn = clean,
            ssid = "$prefix-$suffix4",
            password = password,
            suffix4 = suffix4
        )
    }

    fun md5Hex(input: String, uppercase: Boolean = false): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(StandardCharsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return if (uppercase) hex.uppercase() else hex
    }

    data class WifiFrame(
        val version: Int,
        val type: Int,
        val jsonBody: String,
        val binaryPayload: ByteArray
    )

    fun encodeWifiFrame(type: Int, jsonBody: String, binaryPayload: ByteArray = ByteArray(0), version: Int = 1): ByteArray {
        val jsonBytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
        val totalLen = 8 + jsonBytes.size + binaryPayload.size
        val out = ByteArray(totalLen)
        out[0] = (totalLen and 0xFF).toByte()
        out[1] = ((totalLen shr 8) and 0xFF).toByte()
        out[2] = ((totalLen shr 16) and 0xFF).toByte()
        out[3] = (version and 0xFF).toByte()
        out[4] = (type and 0xFF).toByte()
        out[5] = ((type shr 8) and 0xFF).toByte()
        out[6] = (jsonBytes.size and 0xFF).toByte()
        out[7] = ((jsonBytes.size shr 8) and 0xFF).toByte()
        System.arraycopy(jsonBytes, 0, out, 8, jsonBytes.size)
        if (binaryPayload.isNotEmpty()) {
            System.arraycopy(binaryPayload, 0, out, 8 + jsonBytes.size, binaryPayload.size)
        }
        return out
    }

    fun buildWifiHandshakeFrame(
        token: String,
        epochSec: Long = System.currentTimeMillis() / 1000L
    ): ByteArray {
        val escaped = token.replace("\"", "")
        return encodeWifiFrame(WIFI_TYPE_HANDSHAKE, """{"stamp":$epochSec,"token":"$escaped"}""")
    }

    fun buildWifiFileListRequestFrame(
        uid: Long = 1L,
        startSec: Long = 0L,
        single: Int = 0
    ): ByteArray = encodeWifiFrame(
        WIFI_TYPE_FILE_LIST,
        """{"uid":$uid,"start":$startSec,"single":$single}"""
    )

    fun buildWifiFileDownloadRequestFrame(
        sessionId: Int,
        scene: Int = 1,
        startByte: Int = 0,
        endByte: Int
    ): ByteArray = encodeWifiFrame(
        WIFI_TYPE_FILE_DOWN,
        """{"session":$sessionId,"scene":$scene,"start":$startByte,"end":$endByte}"""
    )

    fun buildWifiStopDownloadFrame(sessionId: Int, scene: Int = 1): ByteArray =
        encodeWifiFrame(WIFI_TYPE_STOP_DOWN, """{"session":$sessionId,"scene":$scene}""")

    fun buildWifiPowerHeartbeatAckFrame(): ByteArray =
        encodeWifiFrame(WIFI_TYPE_POWER, "")

    fun parseWifiFileListEntries(binaryPayload: ByteArray): List<PenRecordingSession> {
        if (binaryPayload.size < 10) return emptyList()
        val buf = ByteBuffer.wrap(binaryPayload).order(ByteOrder.LITTLE_ENDIAN)
        val out = mutableListOf<PenRecordingSession>()
        var pos = 0
        while (pos + 10 <= binaryPayload.size) {
            val sid = buf.getInt(pos)
            val size = buf.getInt(pos + 4)
            val scene = buf.getShort(pos + 8).toInt() and 0xFFFF
            if (sid != 0) {
                out.add(PenRecordingSession(sessionId = sid, fileSizeBytes = size, sceneAttr = scene, extraAttr = 0))
            }
            pos += 10
        }
        return out
    }

    fun decodeWifiFrame(raw: ByteArray): WifiFrame? {
        if (raw.size < 8) return null
        val version = raw[3].toInt() and 0xFF
        val type = (raw[4].toInt() and 0xFF) or ((raw[5].toInt() and 0xFF) shl 8)
        val jsonLen = (raw[6].toInt() and 0xFF) or ((raw[7].toInt() and 0xFF) shl 8)
        if (8 + jsonLen > raw.size) return null
        val jsonBody = String(raw, 8, jsonLen, StandardCharsets.UTF_8)
        val payload = if (8 + jsonLen < raw.size) {
            raw.copyOfRange(8 + jsonLen, raw.size)
        } else {
            ByteArray(0)
        }
        return WifiFrame(version, type, jsonBody, payload)
    }
}
