package com.aicode.feature.server.domain

import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.model.AgentMessage
import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.ToolCall
import com.aicode.feature.agent.domain.workflow.AgentEvent
import com.aicode.feature.agent.domain.workflow.AgentWorkflow
import com.aicode.feature.server.data.ServerApiClient
import com.aicode.feature.server.data.ServerEvent
import com.aicode.feature.server.data.ServerSettingsRepository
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
        api.streamChat(config.url, config.password, body.toString()).collect { event ->
            when (event) {
                is ServerEvent.Session -> Unit
                is ServerEvent.Delta -> emit(AgentEvent.AssistantDelta(event.text))
                is ServerEvent.ReasoningDelta -> emit(AgentEvent.ReasoningDelta(event.text))
                is ServerEvent.ToolPreparing -> emit(AgentEvent.ToolCallPreparing(event.name))
                is ServerEvent.ToolStarted -> emit(
                    AgentEvent.ToolCallStarted(event.id, event.name, event.args)
                )
                is ServerEvent.ToolFinished -> emit(
                    AgentEvent.ToolCallFinished(
                        id = event.id,
                        toolName = event.name,
                        result = event.result,
                        isError = event.isError
                    )
                )
                is ServerEvent.AssistantText -> emit(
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
                // Token counts already arrive with AssistantText. The server owns the
                // real context window, so the app does not report a fake budget.
                is ServerEvent.ContextUsage -> Unit
                is ServerEvent.Completed -> {
                    finished = true
                    emit(AgentEvent.Completed)
                }
                is ServerEvent.Failed -> {
                    finished = true
                    emit(AgentEvent.Failed(event.error))
                }
            }
        }

        if (!finished) {
            emit(AgentEvent.Failed("The server closed the connection before the run finished."))
        }
    }

    override suspend fun compactSession(sessionId: String, onEvent: suspend (AgentEvent) -> Unit): Boolean {
        // Context compaction runs on the server.
        return false
    }

    override suspend fun generateTitle(sessionId: String, request: String): String? = null

    override suspend fun generateCommitMessage(diff: String): String? = null
}
