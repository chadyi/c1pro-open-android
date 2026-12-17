package com.chadyi.c1pro.hardware.c1pro

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.chadyi.c1pro.audio.AudioChannelMode
import com.chadyi.c1pro.audio.AudioPreprocessConfig
import com.chadyi.c1pro.audio.AudioTranscoder
import com.chadyi.c1pro.audio.WavFileWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class ImportedUsbAudio(
    val title: String,
    val wavFile: File,
    val avoFile: File?,
    val durationMs: Long,
    val originalName: String
)

/**
 * Universal USB Mass Storage & multi-format audio importer.
 * Supports Sogou C1 Pro (.AVO / .WAV) as well as any generic USB recorder brand
 * (Sony, Olympus, iFlytek, Aigo, Philips, etc.) outputting .WAV, .MP3, .M4A, .AAC, .OPUS, .OGG, .FLAC, .AMR, .3GP.
 */
class UsbImportManager(private val context: Context) {

    companion object {
        val SUPPORTED_EXTENSIONS = setOf(
            "wav", "avo", "mp3", "m4a", "aac", "ogg", "opus", "flac", "amr", "3gp"
        )
    }

    suspend fun importSingleUri(
        uri: Uri,
        targetDir: File,
        channelMode: AudioChannelMode = AudioChannelMode.STEREO_MIX,
        preprocessConfig: AudioPreprocessConfig? = AudioPreprocessConfig()
    ): ImportedUsbAudio? = withContext(Dispatchers.IO) {
        val doc = DocumentFile.fromSingleUri(context, uri)
        val name = doc?.name ?: "import_${System.currentTimeMillis()}.wav"
        importDocumentFile(uri, name, targetDir, channelMode, preprocessConfig = preprocessConfig)
    }

    suspend fun importFolderTree(
        treeUri: Uri,
        targetDir: File,
        channelMode: AudioChannelMode = AudioChannelMode.STEREO_MIX,
        preprocessConfig: AudioPreprocessConfig? = AudioPreprocessConfig()
    ): List<ImportedUsbAudio> = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext emptyList()
        val found = mutableListOf<DocumentFile>()
        collectAudioFiles(root, found, maxDepth = 4)

        // Prefer .WAV over duplicate .AVO if both exist in same folder with same basename
        val grouped = found.groupBy { file ->
            val parent = file.parentFile?.name ?: ""
            val base = (file.name ?: "").substringBeforeLast('.').uppercase()
            "$parent/$base"
        }

        val results = mutableListOf<ImportedUsbAudio>()
        for ((_, group) in grouped) {
            val chosen = group.firstOrNull { (it.name ?: "").endsWith(".wav", ignoreCase = true) }
                ?: group.firstOrNull { (it.name ?: "").endsWith(".avo", ignoreCase = true) }
                ?: group.firstOrNull()
                ?: continue
            val imported = importDocumentFile(
                uri = chosen.uri,
                fileName = chosen.name ?: "recording.wav",
                targetDir = targetDir,
                channelMode = channelMode,
                parentHint = chosen.parentFile?.name,
                preprocessConfig = preprocessConfig
            )
            if (imported != null) results.add(imported)
        }
        results
    }

    private fun collectAudioFiles(dir: DocumentFile, out: MutableList<DocumentFile>, maxDepth: Int) {
        if (maxDepth <= 0) return
        for (child in dir.listFiles()) {
            if (child.isDirectory) {
                collectAudioFiles(child, out, maxDepth - 1)
            } else {
                val ext = (child.name ?: "").substringAfterLast('.', "").lowercase()
                if (ext in SUPPORTED_EXTENSIONS) {
                    out.add(child)
                }
            }
        }
    }

    private fun importDocumentFile(
        uri: Uri,
        fileName: String,
        targetDir: File,
        channelMode: AudioChannelMode,
        parentHint: String? = null,
        preprocessConfig: AudioPreprocessConfig? = AudioPreprocessConfig()
    ): ImportedUsbAudio? {
        targetDir.mkdirs()
        val stamp = System.currentTimeMillis()
        val baseTitle = if (!parentHint.isNullOrBlank() && parentHint.all { it.isDigit() } && parentHint.length == 8) {
            "${parentHint.substring(0, 4)}-${parentHint.substring(4, 6)}-${parentHint.substring(6, 8)} ${fileName.substringBeforeLast('.').replace('_', ':')}"
        } else {
            fileName.substringBeforeLast('.')
        }

        val ext = fileName.substringAfterLast('.', "").lowercase()

        if (ext == "avo") {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            val avoFile = File(targetDir, "usb_${stamp}.avo")
            input.use { src ->
                FileOutputStream(avoFile).use { dst -> src.copyTo(dst) }
            }
            val wavFile = File(targetDir, "usb_${stamp}.wav")
            val durationMs = WavFileWriter.convertAvoToWav(
                avoFile = avoFile,
                wavFile = wavFile,
                channelMode = channelMode,
                preprocessConfig = preprocessConfig
            )
            return ImportedUsbAudio(
                title = baseTitle,
                wavFile = wavFile,
                avoFile = avoFile,
                durationMs = durationMs,
                originalName = fileName
            )
        }

        val wavFile = File(targetDir, "usb_${stamp}.wav")

        // If it's already a standard 16kHz mono PCM16 WAV (e.g. C1 Pro USB WAV), fast-copy directly;
        // otherwise transcode any WAV (44.1/48kHz stereo) or MP3/M4A/AAC/OGG/OPUS/FLAC via MediaCodec.
        if (ext == "wav") {
            val copied = copyAndInspectStandard16kMonoWav(uri, wavFile)
            if (copied != null) {
                return ImportedUsbAudio(
                    title = baseTitle,
                    wavFile = wavFile,
                    avoFile = null,
                    durationMs = copied,
                    originalName = fileName
                )
            }
        }

        val transcodedDurationMs = AudioTranscoder.transcodeUriToMono16kWav(
            context = context,
            sourceUri = uri,
            targetWavFile = wavFile,
            preprocessConfig = preprocessConfig
        )
        if (transcodedDurationMs > 0L && wavFile.exists() && wavFile.length() > 44L) {
            return ImportedUsbAudio(
                title = baseTitle,
                wavFile = wavFile,
                avoFile = null,
                durationMs = transcodedDurationMs,
                originalName = fileName
            )
        }

        // Fallback raw copy for non-standard WAV files if MediaCodec refused container
        if (ext == "wav") {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { src ->
                FileOutputStream(wavFile).use { dst -> src.copyTo(dst) }
            }
            val audioDataBytes = (wavFile.length() - 44L).coerceAtLeast(0L)
            return ImportedUsbAudio(
                title = baseTitle,
                wavFile = wavFile,
                avoFile = null,
                durationMs = (audioDataBytes * 1000L) / 32_000L,
                originalName = fileName
            )
        }
        return null
    }

    private fun copyAndInspectStandard16kMonoWav(uri: Uri, targetWav: File): Long? {
        val header = ByteArray(44)
        val hdrRead = context.contentResolver.openInputStream(uri)?.use { it.read(header) } ?: return null
        if (hdrRead < 44) return null
        if (String(header, 0, 4) != "RIFF" || String(header, 8, 4) != "WAVE") return null
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val audioFormat = bb.getShort(20).toInt() and 0xFFFF
        val channels = bb.getShort(22).toInt() and 0xFFFF
        val sampleRate = bb.getInt(24)
        val bitsPerSample = bb.getShort(34).toInt() and 0xFFFF
        if (audioFormat != 1 || channels != 1 || sampleRate != 16000 || bitsPerSample != 16) {
            return null // Let AudioTranscoder resample/downmix cleanly
        }
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { src ->
            FileOutputStream(targetWav).use { dst -> src.copyTo(dst) }
        }
        val dataBytes = (targetWav.length() - 44L).coerceAtLeast(0L)
        return (dataBytes * 1000L) / 32_000L
    }
}
