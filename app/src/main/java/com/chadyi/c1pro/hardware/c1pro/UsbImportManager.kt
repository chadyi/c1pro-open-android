package com.chadyi.c1pro.hardware.c1pro

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.chadyi.c1pro.audio.AudioChannelMode
import com.chadyi.c1pro.audio.AudioPreprocessConfig
import com.chadyi.c1pro.audio.WavFileWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class ImportedUsbAudio(
    val title: String,
    val wavFile: File,
    val avoFile: File?,
    val durationMs: Long,
    val originalName: String
)

/**
 * Imports recordings directly from C1 Pro USB Mass Storage (via USB-C OTG & Android SAF)
 * or any local .WAV / .AVO audio file selected by the user.
 */
class UsbImportManager(private val context: Context) {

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
                val lower = (child.name ?: "").lowercase()
                if (lower.endsWith(".wav") || lower.endsWith(".avo")) {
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

        val input = context.contentResolver.openInputStream(uri) ?: return null
        return if (fileName.endsWith(".avo", ignoreCase = true)) {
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
            ImportedUsbAudio(
                title = baseTitle,
                wavFile = wavFile,
                avoFile = avoFile,
                durationMs = durationMs,
                originalName = fileName
            )
        } else {
            val wavFile = File(targetDir, "usb_${stamp}.wav")
            input.use { src ->
                FileOutputStream(wavFile).use { dst -> src.copyTo(dst) }
            }
            val audioDataBytes = (wavFile.length() - 44L).coerceAtLeast(0L)
            // C1 Pro WAV is 16kHz 16-bit mono = 32,000 bytes/sec
            val durationMs = (audioDataBytes * 1000L) / 32_000L
            ImportedUsbAudio(
                title = baseTitle,
                wavFile = wavFile,
                avoFile = null,
                durationMs = durationMs,
                originalName = fileName
            )
        }
    }
}
