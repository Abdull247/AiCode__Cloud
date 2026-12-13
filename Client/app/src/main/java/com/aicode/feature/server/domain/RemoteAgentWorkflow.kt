package com.aicode.feature.server.domain

import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.model.AgentMessage
import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.ToolCall
import com.aicode.feature.agent.domain.workflow.AgentEvent
import com.aicode.feature.agent.domain.workflow.AgentWorkflow
import com.aicode.feature.server.data.ServerApiClient
import com.aicode.feature.server.data.ServerConfig
import com.aicode.feature.server.data.ServerEvent
import com.aicode.feature.server.data.ServerRunState
import com.aicode.feature.server.data.ServerSettingsRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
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
 * The server keeps working when the phone loses its connection. If the stream
 * drops, this workflow does not raise an error. It waits for the server and reads
 * the finished run, then delivers the answer to the chat.
 */
@Singleton
class RemoteAgentWorkflow @Inject constructor(
    private val api: ServerApiClient,
    private val settings: ServerSettingsRepository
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
            context.projectRoot.takeIf { it.isNotBlank() }?.let { put("projectRoot", it) }
            context.currentFile?.let { put("currentFile", it) }
            context.selectedCode?.let { put("selectedCode", it.take(4000)) }
            context.language?.let { put("language", it) }
            context.reasoningEffort?.let { put("reasoningEffort", it) }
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

        // Network loss (or the connection closed early). Poll the run until the server
        // finishes it, then deliver the answer. The chat keeps its "responding" state
        // during this time, so the user sees progress and not a failed request.
        val recovered = awaitRun(config, context.sessionId.orEmpty())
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
     * Wait for the last run of the session to finish. Returns null when the server is
     * reachable but has no run for this session, or when the wait runs out.
     */
    private suspend fun awaitRun(config: ServerConfig, sessionId: String): ServerRunState? {
        if (sessionId.isBlank()) return null
        val deadline = System.currentTimeMillis() + RECOVERY_TIMEOUT_MS
        var missingChecks = 0
        while (System.currentTimeMillis() < deadline) {
            if (api.health(config.url)) {
                val run = api.fetchRun(config.url, config.password, sessionId).getOrNull()
                if (run != null && run.isFinished) return run
                // The server is up but has no run for this session (for example after
                // a server restart). Stop after a few checks instead of waiting 20 min.
                if (run == null || run.status == "none") {
                    missingChecks += 1
                    if (missingChecks >= 3) return null
                } else {
                    missingChecks = 0
                }
            }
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
        const val RECOVERY_POLL_MS = 3_000L
        const val RECOVERY_TIMEOUT_MS = 20 * 60 * 1000L
    }
}
