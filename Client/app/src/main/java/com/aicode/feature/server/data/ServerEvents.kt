package com.aicode.feature.server.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

data class ServerToolCall(
    val id: String,
    val name: String,
    val arguments: JsonObject
)

/** One event from the server chat stream (Server-Sent Events). */
sealed interface ServerEvent {
    data class Session(val id: String, val title: String?) : ServerEvent
    data class Delta(val text: String) : ServerEvent
    data class ReasoningDelta(val text: String) : ServerEvent
    data class ToolPreparing(val name: String) : ServerEvent
    data class ToolStarted(val id: String, val name: String, val args: String) : ServerEvent
    data class ToolFinished(
        val id: String,
        val name: String,
        val result: String,
        val isError: Boolean
    ) : ServerEvent

    data class AssistantText(
        val content: String,
        val reasoning: String,
        val toolCalls: List<ServerToolCall>
    ) : ServerEvent

    data class ContextUsage(val inputTokens: Int) : ServerEvent
    data class Completed(val outputTokens: Int) : ServerEvent
    data class Failed(val error: String) : ServerEvent
}

data class ServerProviderInfo(
    val id: String,
    val name: String,
    val type: String,
    val model: String,
    val models: List<String>,
    val hasApiKey: Boolean
)

/** Settings the app loads from the server instead of keeping them on the phone. */
data class ServerConfigResponse(
    val name: String,
    val activeProvider: String,
    val providers: List<ServerProviderInfo>,
    val tools: List<String>
) {
    val activeModel: String?
        get() = providers.firstOrNull { it.id == activeProvider }?.model
            ?: providers.firstOrNull()?.model
}

/** Helper used by the SSE parser. */
internal fun JsonObject.stringOrEmpty(key: String): String =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()

internal fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content

internal fun JsonObject.intOrZero(key: String): Int =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: 0

internal fun JsonObject.booleanOrFalse(key: String): Boolean =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false

internal fun JsonObject.booleanOrTrue(key: String): Boolean =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: true

internal fun JsonObject.longOrZero(key: String): Long =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() ?: 0L

/** JsonNull content reads as the text "null"; treat it and blank as absent. */
internal fun JsonObject.stringOrNullValue(key: String): String? =
    stringOrNull(key)?.takeUnless { it.isBlank() || it == "null" }

internal fun JsonObject.arrayOrEmpty(key: String): JsonArray =
    this[key] as? JsonArray ?: JsonArray(emptyList())
