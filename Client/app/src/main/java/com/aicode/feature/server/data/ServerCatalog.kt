package com.aicode.feature.server.data

import kotlinx.serialization.Serializable

/** One AI vendor from the server catalog. [id] is stable and used to ask for details. */
@Serializable
data class ServerVendor(
    val id: String = "",
    val name: String = "",
    val type: String = "",
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val websiteUrl: String? = null,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val defaultModel: String = "",
    val modelCount: Int = 0,
    val hasApiKey: Boolean = false,
    val apiPath: String = "",
    val apiKeyEnv: String = "",
    val models: List<ServerModel> = emptyList()
) {
    /** Vendor details arrive with models; the list does not. */
    val hasDetails: Boolean get() = models.isNotEmpty() || apiPath.isNotBlank()
}

/** One model of a vendor. */
@Serializable
data class ServerModel(
    val id: String = "",
    val name: String = "",
    val enabled: Boolean = true,
    val contextWindow: Int = 0,
    val description: String = "",
    val providerId: String = "",
    val providerName: String = ""
) {
    val label: String get() = name.ifBlank { id }
    val contextLabel: String
        get() = when {
            contextWindow >= 1_000_000 -> "${contextWindow / 1_000_000}M context"
            contextWindow >= 1_000 -> "${contextWindow / 1_000}K context"
            contextWindow > 0 -> "$contextWindow context"
            else -> ""
        }
}

/** The last run of a session, read after the phone reconnects. */
@Serializable
data class ServerRunState(
    val status: String = "none",
    val text: String = "",
    val output: ServerRunOutput? = null,
    val error: String? = null,
    val startedAt: Long = 0,
    val updatedAt: Long = 0
) {
    val isRunning: Boolean get() = status == "running"
    val isFinished: Boolean get() = status == "completed" || status == "failed"
}

@Serializable
data class ServerRunOutput(
    val content: String = "",
    val reasoning: String = "",
    val toolCalls: List<ServerRunToolCall> = emptyList(),
    val inputTokens: Int = 0,
    val outputTokens: Int = 0
)

@Serializable
data class ServerRunToolCall(
    val id: String = "",
    val name: String = "",
    val arguments: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap())
)

/** One entry in a server folder listing. */
@Serializable
data class ServerFileEntry(
    val name: String = "",
    val path: String = "",
    val type: String = "file",
    val size: Long = 0,
    val modifiedAt: Long = 0,
    val children: List<ServerFileEntry> = emptyList()
) {
    val isFolder: Boolean get() = type == "folder"
}

@Serializable
data class ServerDirectoryListing(
    val path: String = ".",
    val entries: List<ServerFileEntry> = emptyList()
)

@Serializable
data class ServerFileContent(
    val path: String = "",
    val content: String = "",
    /** True when the file is binary. [content] is empty for these files. */
    val binary: Boolean = false,
    val mimeType: String = "",
    /** Short-lived link for an image or PDF preview. */
    val previewUrl: String? = null,
    val size: Long = 0,
    val modifiedAt: Long = 0
)

/** Why a catalog call returned no fresh data. */
data class ServerCatalogError(val message: String)
