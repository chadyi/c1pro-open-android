package com.chadyi.c1pro.data.settings

import com.chadyi.c1pro.audio.AudioChannelMode
import com.chadyi.c1pro.hardware.c1pro.C1ProProtocol
import kotlinx.serialization.Serializable

@Serializable
enum class LlmApiFormat {
    OPENAI_COMPATIBLE,
    ANTHROPIC_CLAUDE,
    GOOGLE_GEMINI
}

@Serializable
data class LlmProviderConfig(
    val id: String,
    val name: String,
    val format: LlmApiFormat = LlmApiFormat.OPENAI_COMPATIBLE,
    val baseUrl: String,
    val apiKey: String = "",
    val model: String,
    val temperature: Float = 0.3f,
    val topP: Float = 1.0f,
    val maxTokens: Int = 4096,
    val timeoutSec: Int = 90,
    val streamOutput: Boolean = true,
    val customHeadersJson: String = "",
    val availableModels: List<String> = emptyList()
)

@Serializable
enum class AsrEngineType {
    LOCAL_SHERPA_OFFLINE,
    VOLCENGINE_BIGMODEL_STREAMING,
    VOLCENGINE_FLASH_BATCH,
    DASHSCOPE_REALTIME,
    DEEPGRAM_REALTIME,
    OPENAI_CHUNK_STREAMING,
    CUSTOM_OPENAI_BATCH
}

@Serializable
data class AsrProviderConfig(
    val id: String,
    val name: String,
    val engineType: AsrEngineType,
    val endpointUrl: String,
    val appId: String = "",
    val apiKey: String = "",
    val model: String,
    val language: String = "zh",
    val enableDiarization: Boolean = true,
    val enablePunctuation: Boolean = true,
    val interimResults: Boolean = true,
    val chunkSeconds: Int = 5,
    val hotwords: String = "",
    val extraParamsJson: String = ""
)

@Serializable
data class PromptTemplate(
    val id: String,
    val name: String,
    val description: String = "",
    val promptBody: String,
    val isBuiltIn: Boolean = false
)

@Serializable
data class HighlightSettings(
    val volumeKeyEnabled: Boolean = true,
    val doubleTapPenEnabled: Boolean = false,
    val doubleTapSensitivity: Float = 0.6f,
    val hapticFeedback: Boolean = true,
    val contextBeforeSec: Int = 15,
    val contextAfterSec: Int = 30,
    val quickTags: List<String> = listOf("核心结论", "待办事项", "关键数据", "待确认疑问")
)

@Serializable
data class HardwareSettings(
    val lastDeviceAddress: String = "",
    val lastDeviceName: String = "",
    val lastKnownSsn: String = "",
    val bindToken: String = C1ProProtocol.deriveBindToken(),
    val autoReconnect: Boolean = true,
    val channelMode: AudioChannelMode = AudioChannelMode.STEREO_MIX,
    val defaultRecScene: Int = 1,
    val defaultRecMode: Int = 0,
    val recLedEnabled: Boolean = true,
    val deletePenCopyAfterLiveRecord: Boolean = false,
    val autoFollowPenRecordKey: Boolean = true,
    val autoLaunchRecordUiOnPenKey: Boolean = true,
    val bleKeepAliveEnabled: Boolean = false,
    val autoConnectPenWifiOnInd: Boolean = true,
    val selectedExternalInputId: Int = -1
)

@Serializable
data class AudioPreprocessSettings(
    val agcEnabled: Boolean = true,
    val highPassEnabled: Boolean = true,
    val fixedGainDb: Float = 12f,
    val maxAgcGainDb: Float = 24f,
    val vadThreshold: Float = 0.28f
)

@Serializable
data class LocalModelSettings(
    val activeOfflineAsrModelId: String = "sensevoice_int8",
    val activeVoiceprintModelId: String = "campplus_zh_en",
    val downloadMirrorPrefix: String = "https://gh-proxy.org/",
    val offlineLanguage: String = "auto"
)

@Serializable
data class SpeakerSettings(
    val enableCloudDiarization: Boolean = true,
    val defaultSpeakerPrefix: String = "说话人",
    val localVoiceprintEnabled: Boolean = true,
    val voiceprintSimilarityThreshold: Float = 0.58f
)

@Serializable
data class ExportSettings(
    val includeTimestamps: Boolean = true,
    val includeHighlightsSection: Boolean = true,
    val includeSpeakerNames: Boolean = true
)

@Serializable
data class RecordingWorkflowSettings(
    val realtimeAsrEnabled: Boolean = true,
    val autoTranscribeAfterRecord: Boolean = false,
    val autoSummarizeAfterRecord: Boolean = false
)

@Serializable
data class AppSettings(
    val schemaVersion: Int = 4,
    val llmProviders: List<LlmProviderConfig> = DefaultPresets.llmProviders(),
    val activeLlmProviderId: String = "openai",
    val asrProviders: List<AsrProviderConfig> = DefaultPresets.asrProviders(),
    val activeStreamingAsrId: String = "dashscope_paraformer",
    val activeBatchAsrId: String = "openai_whisper",
    val globalSystemPrompt: String = DefaultPresets.DEFAULT_SYSTEM_PROMPT,
    val highlightPriorityInstruction: String = DefaultPresets.DEFAULT_HIGHLIGHT_INSTRUCTION,
    val promptTemplates: List<PromptTemplate> = DefaultPresets.promptTemplates(),
    val activeTemplateId: String = "meeting_highlight_focus",
    val highlightSettings: HighlightSettings = HighlightSettings(),
    val hardwareSettings: HardwareSettings = HardwareSettings(),
    val audioPreprocessSettings: AudioPreprocessSettings = AudioPreprocessSettings(),
    val localModelSettings: LocalModelSettings = LocalModelSettings(),
    val speakerSettings: SpeakerSettings = SpeakerSettings(),
    val exportSettings: ExportSettings = ExportSettings(),
    val workflowSettings: RecordingWorkflowSettings = RecordingWorkflowSettings()
) {
    fun activeLlmProvider(): LlmProviderConfig =
        llmProviders.firstOrNull { it.id == activeLlmProviderId } ?: llmProviders.first()

    fun activeStreamingAsr(): AsrProviderConfig =
        asrProviders.firstOrNull { it.id == activeStreamingAsrId } ?: asrProviders.first()

    fun activeBatchAsr(): AsrProviderConfig =
        asrProviders.firstOrNull { it.id == activeBatchAsrId } ?: asrProviders.last()

    fun activeTemplate(): PromptTemplate =
        promptTemplates.firstOrNull { it.id == activeTemplateId } ?: promptTemplates.first()
}

object DefaultPresets {
    const val DEFAULT_SYSTEM_PROMPT =
        "你是一位专业、严谨的中文会议与知识整理专家。请严格忠实于录音转写内容，不要凭空编造未提及的事实或数据；若转写存在同音错字，请结合上下文合理修正，并保持输出结构清晰、简洁、可直接归档。"

    const val DEFAULT_HIGHLIGHT_INSTRUCTION =
        "用户在录音过程中手动标记了若干「重点时刻」（含时间戳及前后上下文）。整理时请务必对这些重点标记给予最高权重：在顶部单独汇总「标记重点精要」，并在正文对应章节着重展开，同时保留 `[MM:SS]` 时间戳以便一键回听。"

    fun llmProviders(): List<LlmProviderConfig> = listOf(
        LlmProviderConfig(
            id = "openai",
            name = "OpenAI",
            format = LlmApiFormat.OPENAI_COMPATIBLE,
            baseUrl = "https://api.openai.com/v1",
            model = "gpt-4o-mini",
            availableModels = listOf("gpt-4o", "gpt-4o-mini", "gpt-4.1", "gpt-4.1-mini", "o4-mini")
        ),
        LlmProviderConfig(
            id = "deepseek",
            name = "DeepSeek",
            format = LlmApiFormat.OPENAI_COMPATIBLE,
            baseUrl = "https://api.deepseek.com/v1",
            model = "deepseek-chat",
            availableModels = listOf("deepseek-chat", "deepseek-reasoner")
        ),
        LlmProviderConfig(
            id = "siliconflow",
            name = "硅基流动 SiliconFlow",
            format = LlmApiFormat.OPENAI_COMPATIBLE,
            baseUrl = "https://api.siliconflow.cn/v1",
            model = "Qwen/Qwen2.5-72B-Instruct",
            availableModels = listOf("Qwen/Qwen2.5-72B-Instruct", "deepseek-ai/DeepSeek-V3", "deepseek-ai/DeepSeek-R1")
        ),
        LlmProviderConfig(
            id = "dashscope_llm",
            name = "阿里云百炼 Qwen",
            format = LlmApiFormat.OPENAI_COMPATIBLE,
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            model = "qwen-plus",
            availableModels = listOf("qwen-max", "qwen-plus", "qwen-turbo")
        ),
        LlmProviderConfig(
            id = "volcengine_ark",
            name = "火山方舟 · 豆包大模型",
            format = LlmApiFormat.OPENAI_COMPATIBLE,
            baseUrl = "https://ark.cn-beijing.volces.com/api/v3",
            model = "doubao-1-5-pro-32k-250115",
            availableModels = listOf("doubao-1-5-pro-32k-250115", "doubao-1-5-thinking-pro-250415", "deepseek-v3-250324")
        ),
        LlmProviderConfig(
            id = "claude",
            name = "Anthropic Claude",
            format = LlmApiFormat.ANTHROPIC_CLAUDE,
            baseUrl = "https://api.anthropic.com",
            model = "claude-3-5-sonnet-latest",
            availableModels = listOf("claude-3-7-sonnet-latest", "claude-3-5-sonnet-latest", "claude-3-5-haiku-latest")
        ),
        LlmProviderConfig(
            id = "gemini",
            name = "Google Gemini",
            format = LlmApiFormat.GOOGLE_GEMINI,
            baseUrl = "https://generativelanguage.googleapis.com",
            model = "gemini-2.5-flash",
            availableModels = listOf("gemini-2.5-pro", "gemini-2.5-flash", "gemini-2.0-flash")
        ),
        LlmProviderConfig(
            id = "openrouter",
            name = "OpenRouter",
            format = LlmApiFormat.OPENAI_COMPATIBLE,
            baseUrl = "https://openrouter.ai/api/v1",
            model = "anthropic/claude-3.5-sonnet",
            availableModels = listOf("anthropic/claude-3.5-sonnet", "openai/gpt-4o-mini", "google/gemini-2.5-flash")
        ),
        LlmProviderConfig(
            id = "custom_openai",
            name = "自定义 OpenAI 兼容端点",
            format = LlmApiFormat.OPENAI_COMPATIBLE,
            baseUrl = "http://127.0.0.1:11434/v1",
            model = "qwen2.5:14b"
        )
    )

    fun asrProviders(): List<AsrProviderConfig> = listOf(
        AsrProviderConfig(
            id = "local_sherpa_offline",
            name = "本地离线模型（免 Key · SenseVoice / Paraformer / Parakeet / Whisper）",
            engineType = AsrEngineType.LOCAL_SHERPA_OFFLINE,
            endpointUrl = "local://sherpa-onnx",
            model = "sensevoice_int8",
            language = "auto",
            enableDiarization = true,
            enablePunctuation = true,
            interimResults = false
        ),
        AsrProviderConfig(
            id = "volcengine_bigmodel_streaming",
            name = "火山引擎 · 流式语音识别 2.0 (Seed-ASR 2.0)",
            engineType = AsrEngineType.VOLCENGINE_BIGMODEL_STREAMING,
            endpointUrl = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async",
            model = "volc.seedasr.sauc.duration",
            language = "zh-CN",
            enableDiarization = false,
            enablePunctuation = true,
            interimResults = true
        ),
        AsrProviderConfig(
            id = "volcengine_flash_batch",
            name = "火山引擎 · 录音文件识别 2.0 (Seed-ASR 2.0 + 说话人)",
            engineType = AsrEngineType.VOLCENGINE_FLASH_BATCH,
            endpointUrl = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit",
            model = "volc.seedasr.auc",
            language = "zh-CN",
            enableDiarization = true,
            enablePunctuation = true,
            interimResults = false,
            chunkSeconds = 6
        ),
        AsrProviderConfig(
            id = "dashscope_paraformer",
            name = "阿里云 DashScope 实时流式 (Paraformer)",
            engineType = AsrEngineType.DASHSCOPE_REALTIME,
            endpointUrl = "wss://dashscope.aliyuncs.com/api-ws/v1/inference",
            model = "paraformer-realtime-v2",
            language = "zh",
            enableDiarization = true,
            enablePunctuation = true,
            interimResults = true
        ),
        AsrProviderConfig(
            id = "deepgram_nova",
            name = "Deepgram 实时流式 (Nova-3 + 说话人)",
            engineType = AsrEngineType.DEEPGRAM_REALTIME,
            endpointUrl = "wss://api.deepgram.com/v1/listen",
            model = "nova-3",
            language = "zh-CN",
            enableDiarization = true,
            enablePunctuation = true,
            interimResults = true
        ),
        AsrProviderConfig(
            id = "openai_whisper",
            name = "OpenAI / 兼容分片流式 (Whisper)",
            engineType = AsrEngineType.OPENAI_CHUNK_STREAMING,
            endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
            model = "whisper-1",
            language = "zh",
            enableDiarization = false,
            chunkSeconds = 6
        ),
        AsrProviderConfig(
            id = "siliconflow_sensevoice",
            name = "硅基流动 SenseVoiceSmall (兼容接口)",
            engineType = AsrEngineType.OPENAI_CHUNK_STREAMING,
            endpointUrl = "https://api.siliconflow.cn/v1/audio/transcriptions",
            model = "FunAudioLLM/SenseVoiceSmall",
            language = "zh",
            enableDiarization = false,
            chunkSeconds = 5
        ),
        AsrProviderConfig(
            id = "groq_whisper",
            name = "Groq Whisper Large V3 Turbo",
            engineType = AsrEngineType.OPENAI_CHUNK_STREAMING,
            endpointUrl = "https://api.groq.com/openai/v1/audio/transcriptions",
            model = "whisper-large-v3-turbo",
            language = "zh",
            enableDiarization = false,
            chunkSeconds = 5
        ),
        AsrProviderConfig(
            id = "custom_asr",
            name = "自定义转写接口 (OpenAI 兼容)",
            engineType = AsrEngineType.CUSTOM_OPENAI_BATCH,
            endpointUrl = "http://127.0.0.1:8000/v1/audio/transcriptions",
            model = "whisper-large-v3",
            language = "zh",
            enableDiarization = false,
            chunkSeconds = 6
        )
    )

    fun promptTemplates(): List<PromptTemplate> = listOf(
        PromptTemplate(
            id = "meeting_highlight_focus",
            name = "标准会议纪要（重点优先）",
            description = "优先展开手动标记重点，输出背景、关键决策、行动项与详细议题。",
            isBuiltIn = true,
            promptBody = """
请根据以下录音信息生成一份结构化会议纪要：
- 标题：{{title}}
- 日期：{{date}}
- 时长：{{duration}}
- 参会说话人：{{speakers}}

{{highlight_instruction}}

### 一、用户手动标记的重点片段
{{highlights}}

### 二、完整转写记录
{{transcript}}

---
请按以下 Markdown 结构输出：
## 1. 一句话核心总结
## 2. 重点标记深度展开（逐条结合上下文提炼结论与依据，保留 [MM:SS] 时间戳）
## 3. 关键决议与共识
## 4. 待办事项 Action Items（事项 / 负责人 / 截止时间或条件）
## 5. 分议题要点回顾
## 6. 未决问题与风险提醒
            """.trimIndent()
        ),
        PromptTemplate(
            id = "all_day_lifelog",
            name = "全天候录音整理（日程 / 待办 / 灵感）",
            description = "自动过滤闲聊与环境杂音，按时间线切分全天事件，提炼重点标记、待办承诺、人物沟通与灵感碎片。",
            isBuiltIn = true,
            promptBody = """
以下是一段全天候连续录音的完整转写（日期：{{date}}，总时长：{{duration}}，识别到的说话人：{{speakers}}）。全天录音通常穿插多段工作沟通、电话、会议、随口备忘以及大量无效闲聊或环境背景声。

{{highlight_instruction}}

### 整理要求
1. **强去噪过滤**：自动忽略无意义的日常寒暄、重复口头禅、背景电视/路人杂音，只保留有信息价值的内容。
2. **自动事件切分**：根据话题切换、说话人变化与时间间隔，将全天内容拆分为清晰的「场景/事件」时间线，并保留 `[MM:SS]` 或 `[HH:MM:SS]` 起始时间戳以便一键回听。
3. **重点优先 & 零遗漏承诺**：所有手动标记的重点时刻必须优先展开；明确区分「我答应别人的事」与「别人答应我的事」。
4. **忠实原文**：不编造未提及的事实、金额或时间；不确定的人物/细节请标注「待确认」。

### 一、全天手动标记的重点时刻
{{highlights}}

### 二、全天转写原文
{{transcript}}

---
请严格按以下 Markdown 结构输出今日全天候复盘报告：

## 1. 今日总览
- 一句话概括今天的核心主线与推进结果
- 关键词标签（3~6 个）

## 2. 重点标记精要
- 逐条还原用户手动标记的重点时刻（保留 `[时间戳]`，结合前后上下文提炼结论、依据或原话）

## 3. 全天事件时间线（按场景自动分段）
- 按时间顺序列出各个独立事件/对话/会议，每条包含：
  - `【时间戳 · 场景/主题】`（如：项目同步 / 客户电话 / 临时沟通 / 个人语音备忘）
  - 涉及人物、核心内容、达成的结论或关键数据

## 4. 今日待办与承诺清单
### 我需要执行 / 答应别人的事
- [ ] 事项内容 · 涉及人 · 截止时间或触发条件（保留 `[时间戳]`）
### 别人答应我 / 等待对方反馈的事
- [ ] 跟进事项 · 责任方 · 预计时间（保留 `[时间戳]`）

## 5. 人物沟通备忘
- 按关键沟通对象归类今日的重要信息、对方诉求、偏好或后续合作点

## 6. 灵感碎片与个人备忘
- 提炼全天中闪现的想法、自言自语的备忘、提到的人名/书名/工具/数字/地点与临时决定
            """.trimIndent()
        ),
        PromptTemplate(
            id = "executive_brief",
            name = "极简结论 & 待办清单",
            description = "30 秒读完的高密度摘要，适合快速复盘与转发。",
            isBuiltIn = true,
            promptBody = """
请将以下录音内容压缩成高密度精简版备忘（{{date}}，时长 {{duration}}）：

{{highlight_instruction}}

【重点标记】
{{highlights}}

【完整原文】
{{transcript}}

请仅输出三部分：
## 核心结论（最多 5 条）
## 标记重点摘录（保留时间戳）
## 立即执行待办（使用 `- [ ]` 复选框）
            """.trimIndent()
        ),
        PromptTemplate(
            id = "lecture_notes",
            name = "课堂 / 讲座结构化笔记",
            description = "适合听课、分享会、播客，输出知识框架、金句与复盘问题。",
            isBuiltIn = true,
            promptBody = """
请将以下讲座/课程录音整理为系统化学习笔记（主题：{{title}}，时长 {{duration}}）：

{{highlight_instruction}}

【重点标记时刻】
{{highlights}}

【转写原文】
{{transcript}}

输出结构：
## 核心观点与知识大纲
## 标记重点详解与原话摘录
## 关键概念 / 术语 / 案例
## 可落地的启发与后续思考题
            """.trimIndent()
        ),
        PromptTemplate(
            id = "interview_digest",
            name = "访谈 / 沟通要点提炼",
            description = "按说话人角色梳理核心观点、分歧与关键事实。",
            isBuiltIn = true,
            promptBody = """
请整理这份访谈/一对一沟通记录（参与人：{{speakers}}，时长 {{duration}}）：

{{highlight_instruction}}

【重点标记】
{{highlights}}

【对话全文】
{{transcript}}

输出结构：
## 沟通背景与核心诉求
## 重点标记洞察（保留时间戳）
## 各方核心观点与关键事实
## 达成的下一步安排
            """.trimIndent()
        )
    )
}
