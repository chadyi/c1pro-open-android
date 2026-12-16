package com.chadyi.c1pro.llm

import com.chadyi.c1pro.data.settings.LlmApiFormat
import com.chadyi.c1pro.data.settings.LlmProviderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class LlmClient {

    private val json = Json { ignoreUnknownKeys = true }

    private fun buildHttpClient(timeoutSec: Int): OkHttpClient {
        val t = timeoutSec.coerceIn(15, 300).toLong()
        return OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(t, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private fun applyCustomHeaders(builder: Request.Builder, customHeadersJson: String) {
        if (customHeadersJson.isBlank()) return
        try {
            val obj = json.parseToJsonElement(customHeadersJson).jsonObject
            obj.forEach { (k, v) ->
                if (k.isNotBlank()) {
                    builder.addHeader(k.trim(), v.jsonPrimitive.content)
                }
            }
        } catch (_: Exception) {
        }
    }

    fun streamCompletion(
        provider: LlmProviderConfig,
        systemPrompt: String,
        userPrompt: String
    ): Flow<String> = flow {
        if (provider.apiKey.isBlank() &&
            !provider.baseUrl.contains("127.0.0.1") &&
            !provider.baseUrl.contains("localhost")
        ) {
            throw IllegalStateException("请先在「设置 -> 大模型配置」中填写 ${provider.name} 的 API Key")
        }

        val client = buildHttpClient(provider.timeoutSec)
        when (provider.format) {
            LlmApiFormat.OPENAI_COMPATIBLE -> streamOpenAi(client, provider, systemPrompt, userPrompt).collect { emit(it) }
            LlmApiFormat.ANTHROPIC_CLAUDE -> streamAnthropic(client, provider, systemPrompt, userPrompt).collect { emit(it) }
            LlmApiFormat.GOOGLE_GEMINI -> streamGemini(client, provider, systemPrompt, userPrompt).collect { emit(it) }
        }
    }.flowOn(Dispatchers.IO)

    private fun streamOpenAi(
        client: OkHttpClient,
        provider: LlmProviderConfig,
        systemPrompt: String,
        userPrompt: String
    ): Flow<String> = flow {
        val base = provider.baseUrl.trim().trimEnd('/')
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"

        val bodyJson = buildJsonObject {
            put("model", provider.model.trim())
            put("stream", provider.streamOutput)
            put("temperature", provider.temperature.toDouble())
            put("top_p", provider.topP.toDouble())
            if (provider.maxTokens > 0) put("max_tokens", provider.maxTokens)
            putJsonArray("messages") {
                if (systemPrompt.isNotBlank()) {
                    addJsonObject {
                        put("role", "system")
                        put("content", systemPrompt)
                    }
                }
                addJsonObject {
                    put("role", "user")
                    put("content", userPrompt)
                }
            }
        }.toString()

        val reqBuilder = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (provider.apiKey.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer ${provider.apiKey.trim()}")
        }
        applyCustomHeaders(reqBuilder, provider.customHeadersJson)

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                val err = resp.body?.string()?.take(300).orEmpty()
                throw IllegalStateException("HTTP ${resp.code}: $err")
            }
            val respBody = resp.body ?: return@use
            if (!provider.streamOutput) {
                val root = json.parseToJsonElement(respBody.string()).jsonObject
                val content = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content.orEmpty()
                if (content.isNotEmpty()) emit(content)
                return@use
            }

            BufferedReader(InputStreamReader(respBody.byteStream(), Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("data:")) continue
                    val data = trimmed.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    try {
                        val obj = json.parseToJsonElement(data).jsonObject
                        val delta = obj["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                            ?.get("delta")?.jsonObject
                        val content = delta?.get("content")?.jsonPrimitive?.content
                        if (!content.isNullOrEmpty()) {
                            emit(content)
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun streamAnthropic(
        client: OkHttpClient,
        provider: LlmProviderConfig,
        systemPrompt: String,
        userPrompt: String
    ): Flow<String> = flow {
        val base = provider.baseUrl.trim().trimEnd('/')
        val url = if (base.endsWith("/v1/messages")) base else "$base/v1/messages"

        val bodyJson = buildJsonObject {
            put("model", provider.model.trim())
            put("max_tokens", provider.maxTokens.coerceAtLeast(256))
            put("temperature", provider.temperature.toDouble())
            put("stream", provider.streamOutput)
            if (systemPrompt.isNotBlank()) put("system", systemPrompt)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    put("content", userPrompt)
                }
            }
        }.toString()

        val reqBuilder = Request.Builder()
            .url(url)
            .addHeader("x-api-key", provider.apiKey.trim())
            .addHeader("anthropic-version", "2023-06-01")
            .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
        applyCustomHeaders(reqBuilder, provider.customHeadersJson)

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                val err = resp.body?.string()?.take(300).orEmpty()
                throw IllegalStateException("Claude HTTP ${resp.code}: $err")
            }
            val respBody = resp.body ?: return@use
            if (!provider.streamOutput) {
                val root = json.parseToJsonElement(respBody.string()).jsonObject
                val text = root["content"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("text")?.jsonPrimitive?.content.orEmpty()
                if (text.isNotEmpty()) emit(text)
                return@use
            }

            BufferedReader(InputStreamReader(respBody.byteStream(), Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("data:")) continue
                    val data = trimmed.removePrefix("data:").trim()
                    try {
                        val obj = json.parseToJsonElement(data).jsonObject
                        if (obj["type"]?.jsonPrimitive?.content == "content_block_delta") {
                            val text = obj["delta"]?.jsonObject?.get("text")?.jsonPrimitive?.content
                            if (!text.isNullOrEmpty()) emit(text)
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun streamGemini(
        client: OkHttpClient,
        provider: LlmProviderConfig,
        systemPrompt: String,
        userPrompt: String
    ): Flow<String> = flow {
        val base = provider.baseUrl.trim().trimEnd('/')
        val modelName = provider.model.trim().removePrefix("models/")
        val endpoint = if (provider.streamOutput) {
            "$base/v1beta/models/$modelName:streamGenerateContent?alt=sse&key=${provider.apiKey.trim()}"
        } else {
            "$base/v1beta/models/$modelName:generateContent?key=${provider.apiKey.trim()}"
        }

        val bodyJson = buildJsonObject {
            if (systemPrompt.isNotBlank()) {
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") {
                        addJsonObject { put("text", systemPrompt) }
                    }
                }
            }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject { put("text", userPrompt) }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("temperature", provider.temperature.toDouble())
                put("topP", provider.topP.toDouble())
                if (provider.maxTokens > 0) put("maxOutputTokens", provider.maxTokens)
            }
        }.toString()

        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
        applyCustomHeaders(reqBuilder, provider.customHeadersJson)

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                val err = resp.body?.string()?.take(300).orEmpty()
                throw IllegalStateException("Gemini HTTP ${resp.code}: $err")
            }
            val respBody = resp.body ?: return@use
            if (!provider.streamOutput) {
                val root = json.parseToJsonElement(respBody.string()).jsonObject
                val text = extractGeminiText(root)
                if (text.isNotEmpty()) emit(text)
                return@use
            }

            BufferedReader(InputStreamReader(respBody.byteStream(), Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("data:")) continue
                    val data = trimmed.removePrefix("data:").trim()
                    try {
                        val obj = json.parseToJsonElement(data).jsonObject
                        val text = extractGeminiText(obj)
                        if (text.isNotEmpty()) emit(text)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun extractGeminiText(root: kotlinx.serialization.json.JsonObject): String {
        val parts = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject?.get("parts")?.jsonArray ?: return ""
        return parts.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }.joinToString("")
    }

    suspend fun fetchModels(provider: LlmProviderConfig): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val client = buildHttpClient(20)
            when (provider.format) {
                LlmApiFormat.OPENAI_COMPATIBLE -> {
                    val base = provider.baseUrl.trim().trimEnd('/')
                    val url = if (base.endsWith("/models")) base else "$base/models"
                    val req = Request.Builder().url(url).apply {
                        if (provider.apiKey.isNotBlank()) addHeader("Authorization", "Bearer ${provider.apiKey.trim()}")
                        applyCustomHeaders(this, provider.customHeadersJson)
                    }.build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}"))
                        val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                        val models = root["data"]?.jsonArray
                            ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.content }
                            ?.sorted()
                            ?: emptyList()
                        Result.success(models)
                    }
                }

                LlmApiFormat.GOOGLE_GEMINI -> {
                    val base = provider.baseUrl.trim().trimEnd('/')
                    val url = "$base/v1beta/models?key=${provider.apiKey.trim()}"
                    val req = Request.Builder().url(url).build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}"))
                        val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                        val models = root["models"]?.jsonArray
                            ?.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.content?.removePrefix("models/") }
                            ?.sorted()
                            ?: emptyList()
                        Result.success(models)
                    }
                }

                LlmApiFormat.ANTHROPIC_CLAUDE -> {
                    Result.success(
                        listOf(
                            "claude-3-7-sonnet-latest",
                            "claude-3-5-sonnet-latest",
                            "claude-3-5-haiku-latest"
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun testConnection(provider: LlmProviderConfig): Result<String> = withContext(Dispatchers.IO) {
        try {
            val sb = StringBuilder()
            streamCompletion(
                provider = provider.copy(maxTokens = 32, streamOutput = false),
                systemPrompt = "Reply concisely.",
                userPrompt = "Reply OK."
            ).collect { sb.append(it) }
            val text = sb.toString().trim().ifEmpty { "连接正常" }
            Result.success("连接成功：$text")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
