package com.aicode.feature.server.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

/**
 * Talks to the AiCode server. Every request carries the server password.
 * Chat responses arrive as Server-Sent Events and are exposed as a [Flow].
 */
@Singleton
class ServerApiClient @Inject constructor(
    private val client: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun baseUrl(raw: String): String = ServerSettingsRepository.normalizeUrl(raw)

    private fun authorized(url: String, password: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $password")
            .header("Accept", "application/json")

    suspend fun health(baseUrl: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url("${this@ServerApiClient.baseUrl(baseUrl)}/api/health")
                .get()
                .build()
            client.newCall(request).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun fetchConfig(
        baseUrl: String,
        password: String
    ): Result<ServerConfigResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val request = authorized("${this@ServerApiClient.baseUrl(baseUrl)}/api/config", password)
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(
                        if (response.code == 401) "Wrong server password" else "Server error ${response.code}: ${body.take(200)}"
                    )
                }
                val root = json.parseToJsonElement(body).jsonObject
                ServerConfigResponse(
                    name = root.stringOrEmpty("name"),
                    activeProvider = root.stringOrEmpty("activeProvider"),
                    providers = root.arrayOrEmpty("providers").mapNotNull { element ->
                        val item = element as? JsonObject ?: return@mapNotNull null
                        ServerProviderInfo(
                            id = item.stringOrEmpty("id"),
                            name = item.stringOrEmpty("name"),
                            type = item.stringOrEmpty("type"),
                            model = item.stringOrEmpty("model"),
                            models = item.arrayOrEmpty("models")
                                .mapNotNull { it.toString().trim('"') },
                            hasApiKey = item.booleanOrFalse("hasApiKey")
                        )
                    },
                    tools = root.arrayOrEmpty("tools").mapNotNull { it.toString().trim('"') }
                )
            }
        }
    }

    /**
     * Runs one chat turn. [body] is the JSON request. The flow closes when the server
     * finishes, disconnects, or the collector is cancelled (the HTTP call is cancelled too).
     */
    fun streamChat(baseUrl: String, password: String, body: String): Flow<ServerEvent> = callbackFlow {
        val request = Request.Builder()
            .url("${this@ServerApiClient.baseUrl(baseUrl)}/api/chat")
            .post(body.toRequestBody(JSON_MEDIA))
            .header("Authorization", "Bearer $password")
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .build()

        val call = client.newCall(request)

        val reader = launch(Dispatchers.IO) {
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val text = response.body?.string().orEmpty()
                        trySend(
                            ServerEvent.Failed(
                                if (response.code == 401) "Wrong server password"
                                else "Server error ${response.code}: ${text.take(300)}"
                            )
                        )
                        return@use
                    }
                    val source = response.body?.source()
                    if (source == null) {
                        trySend(ServerEvent.Failed("The server sent an empty response"))
                        return@use
                    }
                    var event = "message"
                    val data = StringBuilder()
                    while (isActive && !source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                            line.startsWith("data:") -> data.append(line.removePrefix("data:").trim())
                            line.isEmpty() -> {
                                if (data.isNotEmpty()) {
                                    parseEvent(event, data.toString())?.let { trySend(it) }
                                    event = "message"
                                    data.clear()
                                }
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                if (isActive) {
                    trySend(ServerEvent.Failed(error.message ?: "Cannot reach the server"))
                }
            }
            close()
        }

        awaitClose {
            call.cancel()
            reader.cancel()
        }
    }

    private fun parseEvent(event: String, raw: String): ServerEvent? = runCatching {
        val data = json.parseToJsonElement(raw).jsonObject
        when (event) {
            "session" -> ServerEvent.Session(data.stringOrEmpty("id"), data.stringOrNull("title"))
            "assistant_delta" -> ServerEvent.Delta(data.stringOrEmpty("text"))
            "reasoning_delta" -> ServerEvent.ReasoningDelta(data.stringOrEmpty("text"))
            "tool_call_preparing" -> ServerEvent.ToolPreparing(data.stringOrEmpty("name"))
            "tool_call_started" -> ServerEvent.ToolStarted(
                id = data.stringOrEmpty("id"),
                name = data.stringOrEmpty("name"),
                args = data["args"]?.toString().orEmpty()
            )
            "tool_call_finished" -> ServerEvent.ToolFinished(
                id = data.stringOrEmpty("id"),
                name = data.stringOrEmpty("name"),
                result = data.stringOrEmpty("result"),
                isError = data.booleanOrFalse("isError")
            )
            "assistant_text" -> {
                val calls = data.arrayOrEmpty("toolCalls").mapNotNull { element ->
                    val item = element as? JsonObject ?: return@mapNotNull null
                    ServerToolCall(
                        id = item.stringOrEmpty("id"),
                        name = item.stringOrEmpty("name"),
                        arguments = item["arguments"] as? JsonObject ?: JsonObject(emptyMap())
                    )
                }
                ServerEvent.AssistantText(
                    content = data.stringOrEmpty("content"),
                    reasoning = data.stringOrEmpty("reasoning"),
                    toolCalls = calls
                )
            }
            "context_usage" -> ServerEvent.ContextUsage(data.intOrZero("inputTokens"))
            "completed" -> ServerEvent.Completed(data.intOrZero("outputTokens"))
            "failed" -> ServerEvent.Failed(
                data.stringOrEmpty("error").ifBlank { "The server could not finish the run" }
            )
            else -> null
        }
    }.getOrNull()
}
