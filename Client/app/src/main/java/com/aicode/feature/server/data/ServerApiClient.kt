package com.aicode.feature.server.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import java.util.concurrent.TimeUnit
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
            // A dead network must fail fast, so reconnect never hangs.
            client.newBuilder()
                .callTimeout(6, TimeUnit.SECONDS)
                .build()
                .newCall(request)
                .execute()
                .use { it.isSuccessful }
        }.getOrDefault(false)
    }

    /** Vendor list from the server catalog. */
    suspend fun fetchVendors(
        baseUrl: String,
        password: String
    ): Result<List<ServerVendor>> = getJson(baseUrl, password, "/api/vendors") { body ->
        json.parseToJsonElement(body).jsonArray.mapNotNull { element ->
            (element as? JsonObject)?.let(::parseVendor)
        }
    }

    /** One vendor with its models. */
    suspend fun fetchVendor(
        baseUrl: String,
        password: String,
        id: String
    ): Result<ServerVendor> = getJson(baseUrl, password, "/api/vendors/$id") { body ->
        parseVendor(json.parseToJsonElement(body).jsonObject)
    }

    /** Models of one vendor, with an optional text filter. */
    suspend fun fetchModels(
        baseUrl: String,
        password: String,
        providerId: String,
        query: String = ""
    ): Result<List<ServerModel>> {
        val suffix = if (query.isBlank()) "" else "?q=${java.net.URLEncoder.encode(query, "UTF-8")}"
        return getJson(baseUrl, password, "/api/vendors/$providerId/models$suffix") { body ->
            json.parseToJsonElement(body).jsonArray.mapNotNull { element ->
                (element as? JsonObject)?.let { parseModel(it, providerId) }
            }
        }
    }

    /** Create one workspace folder under the server workspace root. */
    suspend fun createWorkspace(
        baseUrl: String,
        password: String,
        name: String
    ): Result<ServerFileEntry> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject { put("name", name) }.toString()
            val request = authorized("${this@ServerApiClient.baseUrl(baseUrl)}/api/workspaces", password)
                .post(payload.toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val message = runCatching {
                        json.parseToJsonElement(body).jsonObject.stringOrEmpty("error")
                    }.getOrDefault("")
                    throw IllegalStateException(
                        when {
                            response.code == 401 -> "Wrong server password"
                            message.isNotBlank() -> message
                            else -> "Server error ${response.code}"
                        }
                    )
                }
                parseFileEntry(json.parseToJsonElement(body).jsonObject)
            }
        }
    }

    /** Every model of every vendor. Used by the chat model sheet. */
    suspend fun fetchAllModels(
        baseUrl: String,
        password: String,
        query: String = ""
    ): Result<List<ServerModel>> {
        val suffix = if (query.isBlank()) "" else "?q=${java.net.URLEncoder.encode(query, "UTF-8")}"
        return getJson(baseUrl, password, "/api/models$suffix") { body ->
            json.parseToJsonElement(body).jsonArray.mapNotNull { element ->
                (element as? JsonObject)?.let { parseModel(it, it.stringOrEmpty("providerId")) }
            }
        }
    }

    /** State of the last chat run. Used to finish a run after the network returns. */
    suspend fun fetchRun(
        baseUrl: String,
        password: String,
        sessionId: String
    ): Result<ServerRunState> = getJson(baseUrl, password, "/api/runs/${java.net.URLEncoder.encode(sessionId, "UTF-8")}") { body ->
        val root = json.parseToJsonElement(body).jsonObject
        val output = (root["output"] as? JsonObject)?.let { item ->
            ServerRunOutput(
                content = item.stringOrEmpty("content"),
                reasoning = item.stringOrEmpty("reasoning"),
                inputTokens = item.intOrZero("inputTokens"),
                outputTokens = item.intOrZero("outputTokens"),
                toolCalls = item.arrayOrEmpty("toolCalls").mapNotNull { call ->
                    val obj = call as? JsonObject ?: return@mapNotNull null
                    ServerRunToolCall(
                        id = obj.stringOrEmpty("id"),
                        name = obj.stringOrEmpty("name"),
                        arguments = obj["arguments"] as? JsonObject ?: JsonObject(emptyMap())
                    )
                }
            )
        }
        ServerRunState(
            status = root.stringOrEmpty("status").ifBlank { "none" },
            text = root.stringOrEmpty("text"),
            output = output,
            error = root.stringOrNullValue("error"),
            startedAt = root.longOrZero("startedAt"),
            updatedAt = root.longOrZero("updatedAt")
        )
    }

    suspend fun fetchTree(
        baseUrl: String,
        password: String,
        path: String = ".",
        depth: Int = 2
    ): Result<ServerFileEntry> = getJson(
        baseUrl,
        password,
        "/api/files/tree?path=${java.net.URLEncoder.encode(path, "UTF-8")}&depth=$depth"
    ) { body ->
        parseFileEntry(json.parseToJsonElement(body).jsonObject)
    }

    suspend fun fetchDirectory(
        baseUrl: String,
        password: String,
        path: String
    ): Result<ServerDirectoryListing> = getJson(
        baseUrl,
        password,
        "/api/files?path=${java.net.URLEncoder.encode(path, "UTF-8")}"
    ) { body ->
        val root = json.parseToJsonElement(body).jsonObject
        ServerDirectoryListing(
            path = root.stringOrEmpty("path").ifBlank { path },
            entries = root.arrayOrEmpty("entries").mapNotNull { element ->
                (element as? JsonObject)?.let(::parseFileEntry)
            }
        )
    }

    suspend fun fetchFileContent(
        baseUrl: String,
        password: String,
        path: String
    ): Result<ServerFileContent> = getJson(
        baseUrl,
        password,
        "/api/files/content?path=${java.net.URLEncoder.encode(path, "UTF-8")}"
    ) { body ->
        val root = json.parseToJsonElement(body).jsonObject
        ServerFileContent(
            path = root.stringOrEmpty("path"),
            content = root.stringOrEmpty("content"),
            binary = root.booleanOrFalse("binary"),
            mimeType = root.stringOrEmpty("mimeType"),
            previewUrl = root.stringOrNullValue("previewUrl"),
            size = root.longOrZero("size"),
            modifiedAt = root.longOrZero("modifiedAt")
        )
    }

    private suspend fun <T> getJson(
        baseUrl: String,
        password: String,
        path: String,
        parse: (String) -> T
    ): Result<T> = withContext(Dispatchers.IO) {
        runCatching {
            val request = authorized("${this@ServerApiClient.baseUrl(baseUrl)}$path", password)
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val message = runCatching {
                        json.parseToJsonElement(body).jsonObject.stringOrEmpty("error")
                    }.getOrDefault("")
                    throw IllegalStateException(
                        when {
                            response.code == 401 -> "Wrong server password"
                            message.isNotBlank() -> message
                            else -> "Server error ${response.code}"
                        }
                    )
                }
                parse(body)
            }
        }
    }

    private fun parseVendor(item: JsonObject): ServerVendor = ServerVendor(
        id = item.stringOrEmpty("id"),
        name = item.stringOrEmpty("name"),
        type = item.stringOrEmpty("type"),
        enabled = item.booleanOrFalse("enabled"),
        baseUrl = item.stringOrEmpty("baseUrl"),
        websiteUrl = item.stringOrNullValue("websiteUrl"),
        description = item.stringOrEmpty("description"),
        tags = item.arrayOrEmpty("tags").mapNotNull { (it as? JsonPrimitive)?.content },
        defaultModel = item.stringOrEmpty("defaultModel"),
        modelCount = item.intOrZero("modelCount"),
        hasApiKey = item.booleanOrFalse("hasApiKey"),
        apiPath = item.stringOrEmpty("apiPath"),
        apiKeyEnv = item.stringOrEmpty("apiKeyEnv"),
        models = item.arrayOrEmpty("models").mapNotNull { element ->
            (element as? JsonObject)?.let { parseModel(it, item.stringOrEmpty("id")) }
        }
    )

    private fun parseModel(item: JsonObject, providerId: String): ServerModel = ServerModel(
        id = item.stringOrEmpty("id"),
        name = item.stringOrEmpty("name"),
        enabled = item.booleanOrTrue("enabled"),
        contextWindow = item.intOrZero("contextWindow"),
        description = item.stringOrEmpty("description"),
        providerId = item.stringOrEmpty("providerId").ifBlank { providerId },
        providerName = item.stringOrEmpty("providerName")
    )

    private fun parseFileEntry(item: JsonObject): ServerFileEntry = ServerFileEntry(
        name = item.stringOrEmpty("name"),
        path = item.stringOrEmpty("path"),
        type = item.stringOrEmpty("type").ifBlank { "file" },
        size = item.longOrZero("size"),
        modifiedAt = item.longOrZero("modifiedAt"),
        children = item.arrayOrEmpty("children").mapNotNull { element ->
            (element as? JsonObject)?.let(::parseFileEntry)
        }
    )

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
