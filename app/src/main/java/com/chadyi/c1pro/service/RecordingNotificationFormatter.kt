package com.chadyi.c1pro.service

import com.chadyi.c1pro.data.settings.HighlightSettings
import com.chadyi.c1pro.data.settings.RecordingWorkflowSettings

data class NotificationText(
    val title: String,
    val content: String,
    val bigText: String? = null
)

/**
 * Pure formatter for foreground recording, BLE standby keep-alive, and pen-trigger notifications.
 * Displays live battery, active transcription/post-record mode, live transcript snippet, and
 * strictly omits disabled feature hints (such as volume-key or double-tap triggers).
 */
object RecordingNotificationFormatter {

    fun formatRecording(
        source: LiveAudioSource,
        deviceName: String,
        activeInputLabel: String,
        penConnected: Boolean,
        batteryPercent: Int,
        isCharging: Boolean,
        workflowSettings: RecordingWorkflowSettings,
        highlightSettings: HighlightSettings,
        partialText: String,
        latestFinalText: String,
        asrStatus: String,
        markedCount: Int
    ): NotificationText {
        val realtimeEffective = workflowSettings.realtimeAsrEnabled && !asrStatus.startsWith("仅本地录音")
        val modeLabel = if (realtimeEffective) "实时转写中" else "正在录音"
        val sourceLabel = when (source) {
            LiveAudioSource.C1_PRO_BLE -> shortDeviceName(deviceName, fallback = "C1 Pro")
            LiveAudioSource.EXTERNAL_MIC -> activeInputLabel.trim().ifBlank { "外置麦" }.take(12)
            LiveAudioSource.PHONE_MIC -> "手机麦"
        }
        val batteryBadge = if (penConnected) {
            formatBatteryBadge(
                batteryPercent = batteryPercent,
                isCharging = isCharging,
                prefix = if (source == LiveAudioSource.C1_PRO_BLE) "" else "笔"
            )
        } else {
            null
        }

        val title = when {
            source == LiveAudioSource.C1_PRO_BLE && batteryBadge != null -> "$modeLabel · $batteryBadge"
            batteryBadge != null -> "$sourceLabel · $modeLabel · $batteryBadge"
            else -> "$sourceLabel · $modeLabel"
        }

        val triggerHints = buildList {
            if (highlightSettings.volumeKeyEnabled) add("音量键打点")
            if (highlightSettings.doubleTapPenEnabled) add("轻敲打点")
        }

        if (realtimeEffective) {
            val rawLive = partialText.trim()
                .ifBlank { latestFinalText.trim() }
                .replace(Regex("\\s+"), " ")
            if (rawLive.isNotBlank()) {
                val compactSnippet = tailEllipsize(rawLive, maxChars = 28)
                val content = if (markedCount > 0) {
                    "已标 $markedCount 处 · $compactSnippet"
                } else {
                    "实时：$compactSnippet"
                }
                val expandedSnippet = tailEllipsize(rawLive, maxChars = 110)
                val metaParts = buildList {
                    if (markedCount > 0) add("已标 $markedCount 处重点")
                    addAll(triggerHints)
                }
                val bigText = if (metaParts.isNotEmpty()) {
                    "实时：$expandedSnippet\n${metaParts.joinToString(" · ")}"
                } else {
                    "实时：$expandedSnippet"
                }
                return NotificationText(title = title, content = content, bigText = bigText)
            }

            if (asrStatus.startsWith("转写提示")) {
                return NotificationText(
                    title = title,
                    content = asrStatus.take(44),
                    bigText = asrStatus
                )
            }

            val parts = buildList {
                if (markedCount > 0) {
                    add("已标 $markedCount 处重点")
                } else {
                    add("实时转写监听中")
                }
                addAll(triggerHints)
            }
            val content = parts.joinToString(" · ")
            return NotificationText(
                title = title,
                content = content,
                bigText = if (content.length > 30) content else null
            )
        }

        val postMode = when {
            asrStatus.startsWith("仅本地录音") -> "仅录原声（未配置实时转写 Key）"
            workflowSettings.autoTranscribeAfterRecord && workflowSettings.autoSummarizeAfterRecord -> "录后自动转写并整理"
            workflowSettings.autoTranscribeAfterRecord -> "录后自动转写"
            workflowSettings.autoSummarizeAfterRecord -> "录后自动整理"
            else -> "仅录原始音频"
        }
        val parts = buildList {
            add(postMode)
            if (markedCount > 0) add("已标 $markedCount 处重点")
            addAll(triggerHints)
        }
        val content = parts.joinToString(" · ")
        return NotificationText(
            title = title,
            content = content,
            bigText = if (content.length > 30) content else null
        )
    }

    fun formatKeepAlive(
        deviceName: String,
        batteryPercent: Int,
        isCharging: Boolean,
        workflowSettings: RecordingWorkflowSettings
    ): NotificationText {
        val shortName = shortDeviceName(deviceName, fallback = "录音硬件")
        val batteryBadge = formatBatteryBadge(batteryPercent, isCharging)
        val title = if (batteryBadge != null) {
            "$shortName 待机监听 · $batteryBadge"
        } else {
            "$shortName 待机监听中"
        }
        val content = when {
            workflowSettings.realtimeAsrEnabled -> "按机身录音键自动开录并实时转写"
            workflowSettings.autoTranscribeAfterRecord && workflowSettings.autoSummarizeAfterRecord ->
                "按机身录音键自动开录 · 录后转写并整理"
            workflowSettings.autoTranscribeAfterRecord ->
                "按机身录音键自动开录 · 录后自动转写"
            workflowSettings.autoSummarizeAfterRecord ->
                "按机身录音键自动开录 · 录后自动整理"
            else -> "按机身录音键自动同步录音"
        }
        return NotificationText(title = title, content = content)
    }

    fun formatPenTrigger(
        deviceName: String,
        batteryPercent: Int,
        isCharging: Boolean,
        workflowSettings: RecordingWorkflowSettings
    ): NotificationText {
        val shortName = shortDeviceName(deviceName, fallback = "录音笔")
        val batteryBadge = formatBatteryBadge(batteryPercent, isCharging)
        val title = if (batteryBadge != null) {
            "$shortName 已开始录音 · $batteryBadge"
        } else {
            "$shortName 已开始录音"
        }
        val content = when {
            workflowSettings.realtimeAsrEnabled -> "已自动接入实时转写，点击查看实时字幕"
            workflowSettings.autoTranscribeAfterRecord && workflowSettings.autoSummarizeAfterRecord ->
                "已自动同步录音，录后自动转写并整理"
            workflowSettings.autoTranscribeAfterRecord ->
                "已自动同步录音，录后自动转写"
            else -> "已自动同步录音，点击查看状态"
        }
        return NotificationText(title = title, content = content)
    }

    internal fun shortDeviceName(deviceName: String, fallback: String): String {
        val clean = deviceName.trim()
        if (clean.isBlank()) return fallback
        if (clean.contains("C1 Pro", ignoreCase = true)) return "C1 Pro"
        if (clean.contains("C1", ignoreCase = true) && clean.length > 10) return "C1 Pro"
        return clean.take(12)
    }

    internal fun formatBatteryBadge(
        batteryPercent: Int,
        isCharging: Boolean,
        prefix: String = ""
    ): String? {
        if (batteryPercent !in 0..100) return null
        return if (isCharging) "${prefix}充电 $batteryPercent%" else "${prefix}电量 $batteryPercent%"
    }

    internal fun tailEllipsize(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        return "…" + text.takeLast((maxChars - 1).coerceAtLeast(1))
    }
}
