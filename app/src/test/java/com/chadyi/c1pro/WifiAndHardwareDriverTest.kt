package com.chadyi.c1pro

import com.chadyi.c1pro.hardware.c1pro.C1ProProtocol
import com.chadyi.c1pro.hardware.c1pro.ScannedPenHotspot
import com.chadyi.c1pro.hardware.c1pro.UsbImportManager
import com.chadyi.c1pro.hardware.core.DriverSupportLevel
import com.chadyi.c1pro.hardware.core.HardwareCapability
import com.chadyi.c1pro.hardware.core.HardwareDriverRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WifiAndHardwareDriverTest {

    @Test
    fun deriveWifiCredentials_matchesVerifiedSogouC1ProRule() {
        val creds = C1ProProtocol.deriveWifiCredentials("5215051010047101")
        assertNotNull(creds)
        assertEquals("搜狗AI录音笔C1 Pro-7101", creds!!.ssid)
        assertEquals("10047101", creds.password)
        assertEquals("7101", creds.suffix4)
    }

    @Test
    fun deriveWifiCredentials_supportsOtherSogouFamiliesAndRejectsInvalid() {
        val c1Max = C1ProProtocol.deriveWifiCredentials("5241234588990011")
        assertEquals("搜狗AI录音笔C1 Max-0011", c1Max!!.ssid)
        assertEquals("88990011", c1Max.password)

        val c2 = C1ProProtocol.deriveWifiCredentials("5251234511223344")
        assertEquals("搜狗AI录音笔C2-3344", c2!!.ssid)
        assertEquals("11223344", c2.password)

        assertNull(C1ProProtocol.deriveWifiCredentials("short"))
    }

    @Test
    fun wifiWebSocketFrames_encodeDecodeRoundtripAndFileListEntries() {
        val hs = C1ProProtocol.buildWifiHandshakeFrame(token = "abcdef1234567890", epochSec = 1710000000L)
        val decodedHs = C1ProProtocol.decodeWifiFrame(hs)
        assertNotNull(decodedHs)
        assertEquals(C1ProProtocol.WIFI_TYPE_HANDSHAKE, decodedHs!!.type)
        assertTrue(decodedHs.jsonBody.contains("\"stamp\":1710000000"))
        assertTrue(decodedHs.jsonBody.contains("\"token\":\"abcdef1234567890\""))

        val dl = C1ProProtocol.buildWifiFileDownloadRequestFrame(sessionId = 1715384075, scene = 1, startByte = 0, endByte = 19680)
        val decodedDl = C1ProProtocol.decodeWifiFrame(dl)
        assertNotNull(decodedDl)
        assertEquals(C1ProProtocol.WIFI_TYPE_FILE_DOWN, decodedDl!!.type)
        assertTrue(decodedDl.jsonBody.contains("\"session\":1715384075"))
        assertTrue(decodedDl.jsonBody.contains("\"end\":19680"))

        val hb = C1ProProtocol.buildWifiPowerHeartbeatAckFrame()
        assertEquals(8, hb.size)
        val decodedHb = C1ProProtocol.decodeWifiFrame(hb)
        assertEquals(C1ProProtocol.WIFI_TYPE_POWER, decodedHb!!.type)
        assertEquals("", decodedHb.jsonBody)

        // Two 10-byte file list entries: [sid:4][size:4][scene:2]
        val buf = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(1715384075)
        buf.putInt(19680)
        buf.putShort(1)
        buf.putInt(1715385000)
        buf.putInt(64000)
        buf.putShort(2)

        val parsed = C1ProProtocol.parseWifiFileListEntries(buf.array())
        assertEquals(2, parsed.size)
        assertEquals(1715384075, parsed[0].sessionId)
        assertEquals(19680, parsed[0].fileSizeBytes)
        assertEquals(1, parsed[0].sceneAttr)
        assertEquals(1715385000, parsed[1].sessionId)
        assertEquals(64000, parsed[1].fileSizeBytes)
        assertEquals(2, parsed[1].sceneAttr)
    }

    @Test
    fun hardwareDriverRegistry_containsMultiHardwareDriversAndUniversalUsbFormats() {
        val active = HardwareDriverRegistry.activeDrivers()
        val roadmap = HardwareDriverRegistry.roadmapDrivers()
        assertTrue(active.size >= 4)
        assertTrue(roadmap.size >= 3)

        val c1 = HardwareDriverRegistry.byId("tinnotech_sogou_ble")
        assertNotNull(c1)
        assertEquals(DriverSupportLevel.VERIFIED, c1!!.supportLevel)
        assertTrue(HardwareCapability.WIFI_FAST_TRANSFER in c1.capabilities)
        assertTrue(HardwareCapability.PHYSICAL_BUTTON_TRIGGER in c1.capabilities)

        assertNotNull(HardwareDriverRegistry.byId("android_external_audio"))
        assertNotNull(HardwareDriverRegistry.byId("generic_usb_recorder"))
        assertNotNull(HardwareDriverRegistry.byId("omi_open_wearable"))

        assertTrue("mp3" in UsbImportManager.SUPPORTED_EXTENSIONS)
        assertTrue("m4a" in UsbImportManager.SUPPORTED_EXTENSIONS)
        assertTrue("opus" in UsbImportManager.SUPPORTED_EXTENSIONS)
        assertTrue("flac" in UsbImportManager.SUPPORTED_EXTENSIONS)
        assertTrue("avo" in UsbImportManager.SUPPORTED_EXTENSIONS)
        assertTrue("wav" in UsbImportManager.SUPPORTED_EXTENSIONS)
    }

    @Test
    fun scannedPenHotspot_detectsSecurityModeAccurately() {
        val wpa2 = ScannedPenHotspot("搜狗AI录音笔C1 Pro-7101", "aa:bb:cc:dd:ee:ff", "[WPA2-PSK-CCMP][ESS]", 2437, -45)
        val open = ScannedPenHotspot("搜狗AI录音笔C1 Pro-7101", "aa:bb:cc:dd:ee:ff", "[ESS]", 2437, -45)
        assertEquals(false, wpa2.isOpenNetwork)
        assertEquals(true, open.isOpenNetwork)
    }
}
