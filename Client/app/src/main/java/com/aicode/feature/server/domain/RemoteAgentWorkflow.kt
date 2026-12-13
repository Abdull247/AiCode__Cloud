package com.aicode.feature.server.domain

import com.aicode.core.network.ConnectivityMonitor
import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.model.AgentMessage
import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.ToolCall
import com.aicode.feature.agent.domain.workflow.AgentEvent
import com.aicode.feature.agent.domain.workflow.AgentWorkflow
import com.aicode.feature.server.data.ServerApiClient
import com.aicode.feature.server.data.ServerCatalogRepository
import com.aicode.feature.server.data.ServerConfig
import com.aicode.feature.server.data.ServerEvent
import com.aicode.feature.server.data.ServerRunState
import com.aicode.feature.server.data.ServerSettingsRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sends the user request to the AiCode server and maps the server event stream
 * back to the agent events the existing chat screen already understands.
 *
 * If the phone loses its data connection the stream pauses. The run keeps going on
 * the server. When the phone is online again this workflow reads the live run and
 * sends the new text to the chat as normal deltas, so the three dots keep moving and
 * the answer finishes in place. There is no health check in this path.
 */
@Singleton
class RemoteAgentWorkflow @Inject constructor(
    private val api: ServerApiClient,
    private val settings: ServerSettingsRepository,
    private val catalog: ServerCatalogRepository,
    private val connectivity: ConnectivityMonitor
) : AgentWorkflow {

    override fun executeEvents(
        userRequest: String,
        context: AgentContext,
        tools: List<AgentTool>
    ): Flow<AgentEvent> = flow {
        val config = settings.config()
        if (!config.isConfigured) {
            emit(AgentEvent.Failed("The server is not set up. Open AiCode settings and connect it."))
            return@flow
        }

        val body = buildJsonObject {
            put("sessionId", context.sessionId.orEmpty())
            put("message", userRequest)
            put("mode", context.mode.name)
            // A workspace is a folder under the server workspace root. Send its name,
            // never a phone path, so the agent works inside the chosen project.
            val workspaceName = context.projectRoot.trimEnd('/').substringAfterLast('/')
            if (workspaceName.isNotBlank() && Regex("[A-Za-z0-9._-]+").matches(workspaceName)) {
                put("projectRoot", workspaceName)
            }
            context.currentFile?.let { put("currentFile", it) }
            context.selectedCode?.let { put("selectedCode", it.take(4000)) }
            context.language?.let { put("language", it) }
            context.reasoningEffort?.let { put("reasoningEffort", it) }
            // Send a vendor only when the server catalog knows it. Old sessions may
            // still hold a local vendor id that means nothing to the server.
            val vendorId = context.providerId.orEmpty()
            if (vendorId.isNotBlank() && vendorId in catalog.cachedVendorIds()) {
                put("providerId", vendorId)
            }
            context.model?.takeIf { it.isNotBlank() }?.let { put("model", it) }
            // Seed history only. The server keeps its own copy of the session after the first run.
            putJsonArray("history") {
                context.history.takeLast(40).forEach { message ->
                    when (message) {
                        is AgentMessage.UserMessage -> add(buildJsonObject {
                            put("role", "user")
                            put("content", message.content)
                        })
                        is AgentMessage.AssistantMessage -> add(buildJsonObject {
                            put("role", "assistant")
                            put("content", message.content)
                        })
                        else -> Unit
                    }
                }
            }
        }

        var finished = false
        var lastContent = ""
        var lastFailure: String? = null
        val seenToolCalls = mutableSetOf<String>()

        api.streamChat(config.url, config.password, body.toString()).collect { event ->
            when (event) {
                is ServerEvent.Session -> Unit
                is ServerEvent.Delta -> emit(AgentEvent.AssistantDelta(event.text))
                is ServerEvent.ReasoningDelta -> emit(AgentEvent.ReasoningDelta(event.text))
                is ServerEvent.ToolPreparing -> emit(AgentEvent.ToolCallPreparing(event.name))
                is ServerEvent.ToolStarted -> {
                    seenToolCalls.add(event.id)
                    emit(AgentEvent.ToolCallStarted(event.id, event.name, event.args))
                }
                is ServerEvent.ToolFinished -> {
                    seenToolCalls.add(event.id)
                    emit(
                        AgentEvent.ToolCallFinished(
                            id = event.id,
                            toolName = event.name,
                            result = event.result,
                            isError = event.isError
                        )
                    )
                }
                is ServerEvent.AssistantText -> {
                    lastContent = event.content
                    event.toolCalls.forEach { seenToolCalls.add(it.id) }
                    emit(
                        AgentEvent.AssistantText(
                            content = event.content,
                            toolCalls = event.toolCalls.map { call ->
                                ToolCall(
                                    id = call.id,
                                    name = call.name,
                                    arguments = call.arguments
                                )
                            },
                            reasoning = event.reasoning
                        )
                    )
                }
                // Token counts already arrive with AssistantText. The server owns the
                // real context window, so the app does not report a fake budget.
                is ServerEvent.ContextUsage -> Unit
                is ServerEvent.Completed -> {
                    finished = true
                    emit(AgentEvent.Completed)
                }
                // The stream can fail because the phone went offline. Do not show an
                // error yet: the run may still be alive on the server. Recovery decides.
                is ServerEvent.Failed -> lastFailure = event.error
            }
        }

        if (finished) return@flow

        val waitMessage = lastFailure
        val isAuthProblem = waitMessage?.contains("password", ignoreCase = true) == true ||
            waitMessage?.contains("401") == true
        if (isAuthProblem) {
            emit(AgentEvent.Failed(waitMessage ?: "Wrong server password"))
            return@flow
        }

        // The network dropped (or the socket closed early). Wait for the phone to come
        // back, then follow the run on the server: new text arrives as deltas and the
        // finished answer closes the stream like a normal run.
        val recovered = resumeRun(config, context.sessionId.orEmpty()) { text, reasoning ->
            if (text.isNotBlank()) emit(AgentEvent.AssistantDelta(text))
            if (reasoning.isNotBlank()) emit(AgentEvent.ReasoningDelta(reasoning))
        }
        if (recovered == null) {
            emit(
                AgentEvent.Failed(
                    lastFailure ?: "The server did not finish the run. Check the server and try again."
                )
            )
            return@flow
        }

        val output = recovered.output
        val content = output?.content?.takeIf { it.isNotBlank() } ?: recovered.text
        if (content.isNotBlank() && content != lastContent) {
            val calls = output?.toolCalls.orEmpty()
                .filterNot { it.id in seenToolCalls }
                .map { call ->
                    ToolCall(
                        id = call.id.ifBlank { "tool_${System.nanoTime()}" },
                        name = call.name,
                        arguments = call.arguments
                    )
                }
            emit(
                AgentEvent.AssistantText(
                    content = content,
                    toolCalls = calls,
                    reasoning = output?.reasoning.orEmpty(),
                    inputTokens = output?.inputTokens ?: 0,
                    outputTokens = output?.outputTokens ?: 0
                )
            )
        }

        if (recovered.status == "completed") {
            emit(AgentEvent.Completed)
        } else {
            emit(AgentEvent.Failed(recovered.error ?: "The server could not finish the run."))
        }
    }

    /**
     * Wait for the phone to have a data connection, then follow the last run of the
     * session. Returns null when the server has no run for this session or the wait
     * runs out. No health check is used.
     */
    private suspend fun resumeRun(
        config: ServerConfig,
        sessionId: String,
        onProgress: suspend (String, String) -> Unit
    ): ServerRunState? {
        if (sessionId.isBlank()) return null
        // Pause until the data connection is back, but never wait forever.
        withTimeoutOrNull(RECOVERY_TIMEOUT_MS) { connectivity.awaitOnline() } ?: return null
        val deadline = System.currentTimeMillis() + RECOVERY_TIMEOUT_MS
        var missingChecks = 0
        var lastText = ""
        var lastReasoning = ""
        while (System.currentTimeMillis() < deadline) {
            // A dead network here is not a missing run: wait, do not count it.
            if (!connectivity.hasInternet()) {
                withTimeoutOrNull(RECOVERY_TIMEOUT_MS) { connectivity.awaitOnline() } ?: return null
                continue
            }
            val run = api.fetchRun(config.url, config.password, sessionId).getOrNull()
            if (run == null && !connectivity.hasInternet()) {
                withTimeoutOrNull(RECOVERY_TIMEOUT_MS) { connectivity.awaitOnline() } ?: return null
                continue
            }
            if (run == null || run.status == "none") {
                // The server is up but has no run for this session (for example after
                // a server restart). Stop after a few checks instead of waiting 20 min.
                missingChecks += 1
                if (missingChecks >= 3) return null
            } else {
                missingChecks = 0
                val text = run.text
                val reasoning = run.output?.reasoning.orEmpty()
                if (text.length > lastText.length) {
                    lastText = text
                    onProgress(text, "")
                }
                if (reasoning.length > lastReasoning.length) {
                    lastReasoning = reasoning
                    onProgress("", reasoning)
                }
                if (run.isFinished) return run
            }
            // A paused stream must react as soon as the connection is back.
            connectivity.awaitOnline()
            delay(RECOVERY_POLL_MS)
        }
        return null
    }

    override suspend fun compactSession(sessionId: String, onEvent: suspend (AgentEvent) -> Unit): Boolean {
        // Context compaction runs on the server.
        return false
    }

    override suspend fun generateTitle(sessionId: String, request: String): String? = null

    override suspend fun generateCommitMessage(diff: String): String? = null

    private companion object {
        const val RECOVERY_POLL_MS = 1_500L
        const val RECOVERY_TIMEOUT_MS = 20 * 60 * 1000L
    }
}
