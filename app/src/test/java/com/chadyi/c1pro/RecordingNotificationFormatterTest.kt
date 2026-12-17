package com.chadyi.c1pro

import com.chadyi.c1pro.data.settings.HighlightSettings
import com.chadyi.c1pro.data.settings.RecordingWorkflowSettings
import com.chadyi.c1pro.service.LiveAudioSource
import com.chadyi.c1pro.service.RecordingNotificationFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingNotificationFormatterTest {

    @Test
    fun hidesVolumeKeyAndDoubleTapHintsWhenDisabled() {
        val disabledHighlights = HighlightSettings(
            volumeKeyEnabled = false,
            doubleTapPenEnabled = false
        )
        val cases = listOf(
            RecordingNotificationFormatter.formatRecording(
                source = LiveAudioSource.C1_PRO_BLE,
                deviceName = "搜狗AI录音笔C1 Pro-1234",
                activeInputLabel = "搜狗AI录音笔C1 Pro-1234",
                penConnected = true,
                batteryPercent = 82,
                isCharging = false,
                workflowSettings = RecordingWorkflowSettings(realtimeAsrEnabled = true),
                highlightSettings = disabledHighlights,
                partialText = "",
                latestFinalText = "",
                asrStatus = "实时流式转写中",
                markedCount = 0
            ),
            RecordingNotificationFormatter.formatRecording(
                source = LiveAudioSource.C1_PRO_BLE,
                deviceName = "C1 Pro",
                activeInputLabel = "C1 Pro",
                penConnected = true,
                batteryPercent = 64,
                isCharging = false,
                workflowSettings = RecordingWorkflowSettings(realtimeAsrEnabled = true),
                highlightSettings = disabledHighlights,
                partialText = "今天下午三点同步发布排期",
                latestFinalText = "",
                asrStatus = "实时流式转写中",
                markedCount = 2
            ),
            RecordingNotificationFormatter.formatRecording(
                source = LiveAudioSource.PHONE_MIC,
                deviceName = "",
                activeInputLabel = "手机内置麦",
                penConnected = false,
                batteryPercent = -1,
                isCharging = false,
                workflowSettings = RecordingWorkflowSettings(
                    realtimeAsrEnabled = false,
                    autoTranscribeAfterRecord = true,
                    autoSummarizeAfterRecord = true
                ),
                highlightSettings = disabledHighlights,
                partialText = "",
                latestFinalText = "",
                asrStatus = "仅录音 · 录完自动转写并整理",
                markedCount = 1
            )
        )

        for (notif in cases) {
            val combined = listOfNotNull(notif.title, notif.content, notif.bigText).joinToString("\n")
            assertFalse("Should not mention volume key when disabled: $combined", combined.contains("音量键"))
            assertFalse("Should not mention double-tap when disabled: $combined", combined.contains("轻敲"))
        }
    }

    @Test
    fun showsBatteryAndLiveTranscriptInRealtimeMode() {
        val notif = RecordingNotificationFormatter.formatRecording(
            source = LiveAudioSource.C1_PRO_BLE,
            deviceName = "搜狗AI录音笔C1 Pro-8899",
            activeInputLabel = "搜狗AI录音笔C1 Pro-8899",
            penConnected = true,
            batteryPercent = 78,
            isCharging = false,
            workflowSettings = RecordingWorkflowSettings(realtimeAsrEnabled = true),
            highlightSettings = HighlightSettings(volumeKeyEnabled = false, doubleTapPenEnabled = false),
            partialText = "下周一先灰度上线新版本",
            latestFinalText = "前面讨论完架构",
            asrStatus = "实时流式转写中",
            markedCount = 0
        )

        assertEquals("实时转写中 · 电量 78%", notif.title)
        assertEquals("实时：下周一先灰度上线新版本", notif.content)
        assertTrue(notif.bigText?.contains("下周一先灰度上线新版本") == true)
    }

    @Test
    fun showsChargingBatteryAndPostRecordModeWhenRealtimeDisabled() {
        val notif = RecordingNotificationFormatter.formatRecording(
            source = LiveAudioSource.C1_PRO_BLE,
            deviceName = "C1 Pro",
            activeInputLabel = "C1 Pro",
            penConnected = true,
            batteryPercent = 91,
            isCharging = true,
            workflowSettings = RecordingWorkflowSettings(
                realtimeAsrEnabled = false,
                autoTranscribeAfterRecord = true,
                autoSummarizeAfterRecord = true
            ),
            highlightSettings = HighlightSettings(volumeKeyEnabled = false, doubleTapPenEnabled = true),
            partialText = "",
            latestFinalText = "",
            asrStatus = "仅录音 · 录完自动转写并整理",
            markedCount = 3
        )

        assertEquals("正在录音 · 充电 91%", notif.title)
        assertEquals("录后自动转写并整理 · 已标 3 处重点 · 轻敲打点", notif.content)
        assertFalse(notif.title.contains("实时转写"))
        assertFalse(notif.content.contains("音量键"))
    }

    @Test
    fun showsOnlyEnabledTriggerHints() {
        val volOnly = RecordingNotificationFormatter.formatRecording(
            source = LiveAudioSource.PHONE_MIC,
            deviceName = "",
            activeInputLabel = "手机内置麦",
            penConnected = false,
            batteryPercent = -1,
            isCharging = false,
            workflowSettings = RecordingWorkflowSettings(realtimeAsrEnabled = false),
            highlightSettings = HighlightSettings(volumeKeyEnabled = true, doubleTapPenEnabled = false),
            partialText = "",
            latestFinalText = "",
            asrStatus = "",
            markedCount = 0
        )
        assertEquals("手机麦 · 正在录音", volOnly.title)
        assertEquals("仅录原始音频 · 音量键打点", volOnly.content)
        assertFalse(volOnly.content.contains("轻敲"))
    }

    @Test
    fun formatsKeepAliveAndPenTriggerWithBatteryAndMode() {
        val keepAliveRealtime = RecordingNotificationFormatter.formatKeepAlive(
            deviceName = "搜狗AI录音笔C1 Pro-0011",
            batteryPercent = 85,
            isCharging = false,
            workflowSettings = RecordingWorkflowSettings(realtimeAsrEnabled = true)
        )
        assertEquals("C1 Pro 待机监听 · 电量 85%", keepAliveRealtime.title)
        assertEquals("按机身录音键自动开录并实时转写", keepAliveRealtime.content)

        val keepAlivePost = RecordingNotificationFormatter.formatKeepAlive(
            deviceName = "C1 Pro",
            batteryPercent = 42,
            isCharging = true,
            workflowSettings = RecordingWorkflowSettings(
                realtimeAsrEnabled = false,
                autoTranscribeAfterRecord = true,
                autoSummarizeAfterRecord = true
            )
        )
        assertEquals("C1 Pro 待机监听 · 充电 42%", keepAlivePost.title)
        assertEquals("按机身录音键自动开录 · 录后转写并整理", keepAlivePost.content)

        val triggerPost = RecordingNotificationFormatter.formatPenTrigger(
            deviceName = "C1 Pro",
            batteryPercent = 55,
            isCharging = false,
            workflowSettings = RecordingWorkflowSettings(
                realtimeAsrEnabled = false,
                autoTranscribeAfterRecord = true,
                autoSummarizeAfterRecord = false
            )
        )
        assertEquals("C1 Pro 已开始录音 · 电量 55%", triggerPost.title)
        assertEquals("已自动同步录音，录后自动转写", triggerPost.content)
    }

    @Test
    fun tailEllipsizesLongLiveTranscript() {
        val longText = "这是一段非常长的实时流式转写语音内容用于测试通知栏尾部截断逻辑确保最新说的话总是可见的"
        val trimmed = RecordingNotificationFormatter.tailEllipsize(longText, maxChars = 20)
        assertEquals(20, trimmed.length)
        assertTrue(trimmed.startsWith("…"))
        assertTrue(trimmed.endsWith("最新说的话总是可见的"))
    }
}
