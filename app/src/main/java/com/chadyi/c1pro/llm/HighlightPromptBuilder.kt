package com.chadyi.c1pro.llm

import com.chadyi.c1pro.data.db.HighlightEntity
import com.chadyi.c1pro.data.db.RecordingEntity
import com.chadyi.c1pro.data.db.TranscriptSegmentEntity
import com.chadyi.c1pro.data.settings.AppSettings
import com.chadyi.c1pro.data.settings.PromptTemplate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object HighlightPromptBuilder {

    fun formatTimestamp(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0) {
            "%02d:%02d:%02d".format(hours, mins, secs)
        } else {
            "%02d:%02d".format(mins, secs)
        }
    }

    fun buildHighlightSnippet(
        highlight: HighlightEntity,
        segments: List<TranscriptSegmentEntity>,
        beforeSec: Int,
        afterSec: Int
    ): String {
        val windowStart = (highlight.timestampMs - beforeSec * 1000L).coerceAtLeast(0L)
        val windowEnd = highlight.timestampMs + afterSec * 1000L
        val nearby = segments.filter { seg ->
            seg.endMs >= windowStart && seg.startMs <= windowEnd
        }
        if (nearby.isEmpty()) return "（该时间点附近暂无转写文本）"
        return nearby.joinToString(" ") { seg ->
            val spk = if (seg.speakerLabel.isNotBlank()) "${seg.speakerLabel}: " else ""
            "$spk${seg.text.trim()}"
        }
    }

    fun buildUserPrompt(
        recording: RecordingEntity,
        segments: List<TranscriptSegmentEntity>,
        highlights: List<HighlightEntity>,
        template: PromptTemplate,
        settings: AppSettings
    ): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            .format(Date(recording.createdAtMs))
        val durationStr = formatTimestamp(recording.durationMs)
        val speakers = segments
            .map { it.speakerLabel.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .ifEmpty { listOf("未区分说话人") }
            .joinToString("、")

        val transcriptBlock = if (segments.isEmpty()) {
            "（当前尚无转写内容）"
        } else {
            segments.joinToString("\n") { seg ->
                val ts = "[${formatTimestamp(seg.startMs)}]"
                val spk = if (seg.speakerLabel.isNotBlank()) "${seg.speakerLabel}: " else ""
                "$ts $spk${seg.text.trim()}"
            }
        }

        val beforeSec = settings.highlightSettings.contextBeforeSec.coerceIn(5, 120)
        val afterSec = settings.highlightSettings.contextAfterSec.coerceIn(5, 180)
        val highlightsBlock = if (highlights.isEmpty()) {
            "（本次录音未手动添加重点标记）"
        } else {
            highlights.mapIndexed { index, hl ->
                val ts = formatTimestamp(hl.timestampMs)
                val notePart = if (hl.note.isNotBlank()) " | 备注: ${hl.note.trim()}" else ""
                val context = buildHighlightSnippet(hl, segments, beforeSec, afterSec)
                "${index + 1}. [$ts] 标签「${hl.label}」$notePart\n   附近上下文（-${beforeSec}s ~ +${afterSec}s）：$context"
            }.joinToString("\n\n")
        }

        val highlightInstruction = if (highlights.isEmpty()) {
            ""
        } else {
            settings.highlightPriorityInstruction
        }

        return template.promptBody
            .replace("{{title}}", recording.title)
            .replace("{{date}}", dateStr)
            .replace("{{duration}}", durationStr)
            .replace("{{speakers}}", speakers)
            .replace("{{highlight_instruction}}", highlightInstruction)
            .replace("{{highlights}}", highlightsBlock)
            .replace("{{transcript}}", transcriptBlock)
    }

    fun buildExportMarkdown(
        recording: RecordingEntity,
        segments: List<TranscriptSegmentEntity>,
        highlights: List<HighlightEntity>,
        settings: AppSettings
    ): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            .format(Date(recording.createdAtMs))
        val sb = StringBuilder()
        sb.appendLine("# ${recording.title}")
        sb.appendLine()
        sb.appendLine("- 时间：$dateStr")
        sb.appendLine("- 时长：${formatTimestamp(recording.durationMs)}")
        sb.appendLine("- 来源：${recording.sourceType}")
        if (recording.summaryModelUsed.isNotBlank()) {
            sb.appendLine("- 总结模型：${recording.summaryModelUsed}")
        }
        sb.appendLine()

        if (recording.summaryMarkdown.isNotBlank()) {
            sb.appendLine("## AI 会议纪要")
            sb.appendLine()
            sb.appendLine(recording.summaryMarkdown.trim())
            sb.appendLine()
        }

        if (settings.exportSettings.includeHighlightsSection && highlights.isNotEmpty()) {
            sb.appendLine("## 手动标记重点")
            sb.appendLine()
            highlights.forEachIndexed { idx, hl ->
                val ts = formatTimestamp(hl.timestampMs)
                val note = if (hl.note.isNotBlank()) " — ${hl.note}" else ""
                sb.appendLine("${idx + 1}. **[$ts] ${hl.label}**$note")
            }
            sb.appendLine()
        }

        if (segments.isNotEmpty()) {
            sb.appendLine("## 完整转写原文")
            sb.appendLine()
            segments.forEach { seg ->
                val ts = if (settings.exportSettings.includeTimestamps) "[${formatTimestamp(seg.startMs)}] " else ""
                val spk = if (settings.exportSettings.includeSpeakerNames && seg.speakerLabel.isNotBlank()) {
                    "**${seg.speakerLabel}**: "
                } else {
                    ""
                }
                sb.appendLine("- $ts$spk${seg.text.trim()}")
            }
        }
        return sb.toString()
    }
}
