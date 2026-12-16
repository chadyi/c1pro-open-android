package com.chadyi.c1pro.localmodel

enum class LocalModelCategory {
    VAD,
    OFFLINE_ASR,
    VOICEPRINT
}

enum class OfflineAsrArch {
    SENSE_VOICE,
    PARAFORMER,
    NEMO_TRANSDUCER,
    WHISPER
}

data class LocalModelSpec(
    val id: String,
    val name: String,
    val category: LocalModelCategory,
    val asrArch: OfflineAsrArch? = null,
    val sizeMb: Int,
    val description: String,
    val recommended: Boolean = false,
    val githubDownloadUrl: String,
    val isTarBz2: Boolean
)

/**
 * Curated on-demand downloadable model catalog powered by k2-fsa/sherpa-onnx v2.0.4.
 * Models are downloaded strictly inside the app at runtime (zero models bundled inside the APK).
 * Covers Spokenly-equivalent local models (Parakeet TDT, Whisper) plus top Chinese ASR & voiceprint models.
 */
object ModelCatalog {

    private const val ASR_RELEASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"
    private const val SPK_RELEASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models"

    val allModels: List<LocalModelSpec> = listOf(
        // ---- VAD ----
        LocalModelSpec(
            id = "silero_vad_int8",
            name = "Silero VAD 语音断句 (int8)",
            category = LocalModelCategory.VAD,
            sizeMb = 1,
            description = "轻量级语音活动检测（<1MB），用于离线实时流式自动切句和长录音智能分段。",
            recommended = true,
            githubDownloadUrl = "$ASR_RELEASE/silero_vad.int8.onnx",
            isTarBz2 = false
        ),

        // ---- Offline ASR (Spokenly equivalents + Top Chinese models) ----
        LocalModelSpec(
            id = "sensevoice_int8",
            name = "SenseVoice 多语种 (int8)",
            category = LocalModelCategory.OFFLINE_ASR,
            asrArch = OfflineAsrArch.SENSE_VOICE,
            sizeMb = 158,
            description = "阿里 SenseVoice（中/英/日/韩/粤），自带标点与数字规整，手机 CPU 极速，中文离线首选。",
            recommended = true,
            githubDownloadUrl = "$ASR_RELEASE/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2",
            isTarBz2 = true
        ),
        LocalModelSpec(
            id = "paraformer_zh_int8",
            name = "Paraformer 中文会议版 (int8)",
            category = LocalModelCategory.OFFLINE_ASR,
            asrArch = OfflineAsrArch.PARAFORMER,
            sizeMb = 217,
            description = "阿里 Paraformer 中文离线大模型（int8 量化），会议与长中文口述准确率极高。",
            recommended = false,
            githubDownloadUrl = "$ASR_RELEASE/sherpa-onnx-paraformer-zh-int8-2025-10-07.tar.bz2",
            isTarBz2 = true
        ),
        LocalModelSpec(
            id = "parakeet_tdt_v3_int8",
            name = "NVIDIA Parakeet TDT 0.6B v3 (int8)",
            category = LocalModelCategory.OFFLINE_ASR,
            asrArch = OfflineAsrArch.NEMO_TRANSDUCER,
            sizeMb = 465,
            description = "Spokenly 同款 NVIDIA 极速模型，支持多语种自动识别，英文及欧美多语表现优异。",
            recommended = false,
            githubDownloadUrl = "$ASR_RELEASE/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            isTarBz2 = true
        ),
        LocalModelSpec(
            id = "whisper_tiny",
            name = "Whisper Tiny 多语种",
            category = LocalModelCategory.OFFLINE_ASR,
            asrArch = OfflineAsrArch.WHISPER,
            sizeMb = 110,
            description = "Spokenly 同款 OpenAI Whisper 轻量版，支持近 100 种语言，适合内存较小机型。",
            recommended = false,
            githubDownloadUrl = "$ASR_RELEASE/sherpa-onnx-whisper-tiny.tar.bz2",
            isTarBz2 = true
        ),
        LocalModelSpec(
            id = "whisper_base",
            name = "Whisper Base 多语种",
            category = LocalModelCategory.OFFLINE_ASR,
            asrArch = OfflineAsrArch.WHISPER,
            sizeMb = 197,
            description = "Spokenly 同款 OpenAI Whisper 均衡版，兼顾多语种准确率与推理速度。",
            recommended = false,
            githubDownloadUrl = "$ASR_RELEASE/sherpa-onnx-whisper-base.tar.bz2",
            isTarBz2 = true
        ),

        // ---- Voiceprint / Speaker Embedding ----
        LocalModelSpec(
            id = "campplus_zh_en",
            name = "3D-Speaker CAM++ 中英声纹",
            category = LocalModelCategory.VOICEPRINT,
            sizeMb = 28,
            description = "达摩院 CAM++ 中英双语增强版声纹模型（28MB），支持本地录入声纹与离线自动说话人识别。",
            recommended = true,
            githubDownloadUrl = "$SPK_RELEASE/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
            isTarBz2 = false
        ),
        LocalModelSpec(
            id = "eres2netv2_zh",
            name = "3D-Speaker ERes2NetV2 中文高精度声纹",
            category = LocalModelCategory.VOICEPRINT,
            sizeMb = 40,
            description = "中文声纹高精度模型，适合多人会议复杂环境下的说话人区分与具名识别。",
            recommended = false,
            githubDownloadUrl = "$SPK_RELEASE/3dspeaker_speech_eres2netv2_sv_zh-cn_16k-common.onnx",
            isTarBz2 = false
        )
    )

    fun byId(id: String): LocalModelSpec? = allModels.firstOrNull { it.id == id }

    fun resolveDownloadUrl(spec: LocalModelSpec, mirrorPrefix: String): String {
        val clean = mirrorPrefix.trim()
        if (clean.isEmpty()) return spec.githubDownloadUrl
        val normalized = if (clean.endsWith("/")) clean else "$clean/"
        return "$normalized${spec.githubDownloadUrl}"
    }
}
