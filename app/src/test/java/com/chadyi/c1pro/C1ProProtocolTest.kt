package com.chadyi.c1pro

import com.chadyi.c1pro.hardware.c1pro.C1ProProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class C1ProProtocolTest {

    @Test
    fun deriveBindToken_isDeterministic16Chars() {
        val token = C1ProProtocol.deriveBindToken()
        assertEquals(16, token.length)
        assertEquals("c8afc7246661f112", token)
    }

    @Test
    fun buildHandshakeStep1_matchesVerifiedWireFormat() {
        val pkt = C1ProProtocol.buildHandshakeStep1("c8afc7246661f112")
        assertEquals(22, pkt.size)
        assertEquals(0x01, pkt[0].toInt() and 0xFF)
        assertEquals(0x01, pkt[1].toInt() and 0xFF) // LE cmd=1 low byte
        assertEquals(0x00, pkt[2].toInt() and 0xFF) // LE cmd=1 high byte
        assertEquals(2, pkt[3].toInt())
        assertEquals(3, pkt[4].toInt())
        assertEquals(0, pkt[5].toInt())
    }

    @Test
    fun parseRealCapturedNotifications() {
        // Real HANDSHAKE_CNF: status=0, protVer=5, tz=8
        val hs = C1ProProtocol.parseNotification(byteArrayOf(0x01, 0x01, 0x00, 0x00, 0x05, 0x00, 0x08))
        assertTrue(hs is C1ProProtocol.BlePacket.HandshakeConfirm)
        val hsCnf = hs as C1ProProtocol.BlePacket.HandshakeConfirm
        assertEquals(0, hsCnf.status)
        assertEquals(5, hsCnf.protocolVersion)
        assertEquals(8, hsCnf.timezone)

        // Real BATT_STATUS: charging=1, level=70%
        val bat = C1ProProtocol.parseNotification(byteArrayOf(0x01, 0x09, 0x00, 0x01, 0x46))
        assertTrue(bat is C1ProProtocol.BlePacket.BatteryStatus)
        val batStatus = bat as C1ProProtocol.BlePacket.BatteryStatus
        assertTrue(batStatus.charging)
        assertEquals(70, batStatus.levelPercent)

        // Real STATE_CNF: state=0x1003, uDisk=0, privacy=0, keyState=0
        val st = C1ProProtocol.parseNotification(
            byteArrayOf(0x01, 0x03, 0x00, 0x03, 0x10, 0x00, 0x00, 0x00, 0x00, 0x00)
        )
        assertTrue(st is C1ProProtocol.BlePacket.DeviceState)
        val state = st as C1ProProtocol.BlePacket.DeviceState
        assertEquals(0x1003, state.rawState)
        assertFalse(state.uDiskMounted)
        assertEquals(0, state.keyState)
    }

    @Test
    fun wifiBinaryHeader_roundTrip() {
        val json = """{"voltage":3860,"power":70}"""
        val bin = byteArrayOf(0x11, 0x22, 0x33)
        val encoded = C1ProProtocol.encodeWifiFrame(type = 102, jsonBody = json, binaryPayload = bin)
        val decoded = C1ProProtocol.decodeWifiFrame(encoded)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.version)
        assertEquals(102, decoded.type)
        assertEquals(json, decoded.jsonBody)
        assertEquals(3, decoded.binaryPayload.size)
    }
}
