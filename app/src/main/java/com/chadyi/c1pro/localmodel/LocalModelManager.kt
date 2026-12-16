package com.chadyi.c1pro.localmodel

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class ModelInstallStage {
    NOT_INSTALLED,
    DOWNLOADING,
    EXTRACTING,
    INSTALLED,
    ERROR
}

data class ModelInstallStatus(
    val modelId: String,
    val stage: ModelInstallStage = ModelInstallStage.NOT_INSTALLED,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val installedSizeMb: Float = 0f,
    val errorMessage: String? = null
)

data class ResolvedAsrFiles(
    val rootDir: File,
    val tokensFile: File,
    val singleModelFile: File? = null,
    val encoderFile: File? = null,
    val decoderFile: File? = null,
    val joinerFile: File? = null
)

/**
 * Manages on-demand downloading, .tar.bz2 extraction, verification, and deletion of
 * sherpa-onnx offline ASR, VAD, and voiceprint models inside app-private storage.
 */
class LocalModelManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val modelsRoot: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _statuses = MutableStateFlow<Map<String, ModelInstallStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, ModelInstallStatus>> = _statuses.asStateFlow()

    init {
        refreshInstalledStatuses()
    }

    fun modelDir(modelId: String): File = File(modelsRoot, modelId)

    fun refreshInstalledStatuses() {
        val map = mutableMapOf<String, ModelInstallStatus>()
        for (spec in ModelCatalog.allModels) {
            val current = _statuses.value[spec.id]
            if (current?.stage == ModelInstallStage.DOWNLOADING || current?.stage == ModelInstallStage.EXTRACTING) {
                map[spec.id] = current
                continue
            }
            val installed = isModelInstalled(spec.id)
            val sizeBytes = if (installed) computeDirSize(modelDir(spec.id)) else 0L
            map[spec.id] = ModelInstallStatus(
                modelId = spec.id,
                stage = if (installed) ModelInstallStage.INSTALLED else ModelInstallStage.NOT_INSTALLED,
                progress = if (installed) 1f else 0f,
                installedSizeMb = sizeBytes / (1024f * 1024f)
            )
        }
        _statuses.value = map
    }

    fun isModelInstalled(modelId: String): Boolean {
        val dir = modelDir(modelId)
        val marker = File(dir, ".installed")
        return marker.exists() && dir.exists()
    }

    fun resolveSingleOnnxFile(modelId: String): File? {
        if (!isModelInstalled(modelId)) return null
        return findFilesByExt(modelDir(modelId), ".onnx").firstOrNull()
    }

    fun resolveAsrFiles(modelId: String): ResolvedAsrFiles? {
        val spec = ModelCatalog.byId(modelId) ?: return null
        if (!isModelInstalled(modelId)) return null
        val root = modelDir(modelId)
        val tokens = root.walkTopDown().firstOrNull { it.isFile && it.name.endsWith("tokens.txt") }
            ?: return null
        val onnxFiles = findFilesByExt(root, ".onnx")
        if (onnxFiles.isEmpty()) return null

        return when (spec.asrArch) {
            OfflineAsrArch.SENSE_VOICE, OfflineAsrArch.PARAFORMER -> {
                val model = onnxFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) }
                    ?: onnxFiles.firstOrNull { it.name.contains("model", ignoreCase = true) }
                    ?: onnxFiles.first()
                ResolvedAsrFiles(rootDir = root, tokensFile = tokens, singleModelFile = model)
            }

            OfflineAsrArch.NEMO_TRANSDUCER -> {
                val enc = pickPreferInt8(onnxFiles, "encoder") ?: return null
                val dec = pickPreferInt8(onnxFiles, "decoder") ?: return null
                val joiner = pickPreferInt8(onnxFiles, "joiner") ?: return null
                ResolvedAsrFiles(root, tokens, encoderFile = enc, decoderFile = dec, joinerFile = joiner)
            }

            OfflineAsrArch.WHISPER -> {
                val enc = pickPreferInt8(onnxFiles, "encoder") ?: return null
                val dec = pickPreferInt8(onnxFiles, "decoder") ?: return null
                ResolvedAsrFiles(root, tokens, encoderFile = enc, decoderFile = dec)
            }

            null -> null
        }
    }

    fun downloadModel(modelId: String, mirrorPrefix: String) {
        val spec = ModelCatalog.byId(modelId) ?: return
        if (activeJobs[modelId]?.isActive == true) return

        val job = scope.launch {
            val targetDir = modelDir(modelId)
            val tmpFile = File(modelsRoot, "${modelId}.download.tmp")
            try {
                updateStatus(
                    ModelInstallStatus(
                        modelId = modelId,
                        stage = ModelInstallStage.DOWNLOADING,
                        progress = 0.01f
                    )
                )

                val url = ModelCatalog.resolveDownloadUrl(spec, mirrorPrefix)
                val req = Request.Builder().url(url).build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("下载失败 HTTP ${resp.code}，可在设置切换下载镜像重试")
                    }
                    val body = resp.body ?: throw IllegalStateException("响应体为空")
                    val total = body.contentLength().takeIf { it > 0L } ?: (spec.sizeMb.toLong() * 1024L * 1024L)
                    var copied = 0L
                    var lastEmitMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (isActive) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                copied += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 180L) {
                                    lastEmitMs = now
                                    updateStatus(
                                        ModelInstallStatus(
                                            modelId = modelId,
                                            stage = ModelInstallStage.DOWNLOADING,
                                            progress = (copied.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 0.99f),
                                            downloadedBytes = copied,
                                            totalBytes = total
                                        )
                                    )
                                }
                            }
                        }
                    }
                    if (!isActive) throw CancellationException("用户取消下载")
                }

                // Prepare clean target directory
                if (targetDir.exists()) targetDir.deleteRecursively()
                targetDir.mkdirs()

                if (spec.isTarBz2) {
                    updateStatus(
                        ModelInstallStatus(
                            modelId = modelId,
                            stage = ModelInstallStage.EXTRACTING,
                            progress = 0.95f
                        )
                    )
                    extractTarBz2(tmpFile, targetDir)
                    tmpFile.delete()
                } else {
                    val fileName = spec.githubDownloadUrl.substringAfterLast('/')
                    val dest = File(targetDir, fileName)
                    if (!tmpFile.renameTo(dest)) {
                        tmpFile.copyTo(dest, overwrite = true)
                        tmpFile.delete()
                    }
                }

                File(targetDir, ".installed").writeText("ok")
                val finalSizeMb = computeDirSize(targetDir) / (1024f * 1024f)
                updateStatus(
                    ModelInstallStatus(
                        modelId = modelId,
                        stage = ModelInstallStage.INSTALLED,
                        progress = 1f,
                        installedSizeMb = finalSizeMb
                    )
                )
            } catch (_: CancellationException) {
                tmpFile.delete()
                refreshInstalledStatuses()
            } catch (e: Exception) {
                tmpFile.delete()
                updateStatus(
                    ModelInstallStatus(
                        modelId = modelId,
                        stage = ModelInstallStage.ERROR,
                        errorMessage = e.message ?: "下载或解压失败"
                    )
                )
            } finally {
                activeJobs.remove(modelId)
            }
        }
        activeJobs[modelId] = job
    }

    fun cancelDownload(modelId: String) {
        activeJobs.remove(modelId)?.cancel()
    }

    fun deleteModel(modelId: String) {
        cancelDownload(modelId)
        modelDir(modelId).takeIf { it.exists() }?.deleteRecursively()
        refreshInstalledStatuses()
    }

    private fun extractTarBz2(archive: File, destDir: File) {
        val canonicalDest = destDir.canonicalPath + File.separator
        FileInputStream(archive).use { fis ->
            BufferedInputStream(fis, 64 * 1024).use { bis ->
                BZip2CompressorInputStream(bis).use { bzis ->
                    TarArchiveInputStream(bzis).use { tis ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val entry = tis.nextEntry ?: break
                            val outFile = File(destDir, entry.name)
                            if (!outFile.canonicalPath.startsWith(canonicalDest)) {
                                continue // zip-slip guard
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val read = tis.read(buf)
                                        if (read <= 0) break
                                        fos.write(buf, 0, read)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun updateStatus(status: ModelInstallStatus) {
        _statuses.update { it + (status.modelId to status) }
    }

    private fun findFilesByExt(root: File, ext: String): List<File> =
        root.walkTopDown().filter { it.isFile && it.name.endsWith(ext, ignoreCase = true) }.toList()

    private fun pickPreferInt8(files: List<File>, keyword: String): File? {
        val matching = files.filter { it.name.contains(keyword, ignoreCase = true) }
        return matching.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: matching.firstOrNull()
    }

    private fun computeDirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
