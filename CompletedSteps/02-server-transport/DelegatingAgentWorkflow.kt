package com.aicode.feature.server.domain

import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.workflow.AgentEvent
import com.aicode.feature.agent.domain.workflow.AgentWorkflow
import com.aicode.feature.server.data.ServerSettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Picks where the agent runs. With a server URL and password saved, all AI work
 * goes to the server. Without them, the old on-device engine is used.
 * Built by hand in AgentModule, so it has no @Inject constructor.
 */
class DelegatingAgentWorkflow(
    private val local: AgentWorkflow,
    private val remote: RemoteAgentWorkflow,
    private val settings: ServerSettingsRepository
) : AgentWorkflow {

    private suspend fun useServer(): Boolean = settings.config().isConfigured

    override fun executeEvents(
        userRequest: String,
        context: AgentContext,
        tools: List<AgentTool>
    ): Flow<AgentEvent> = flow {
        val engine = if (useServer()) remote else local
        engine.executeEvents(userRequest, context, tools).collect { emit(it) }
    }

    override suspend fun compactSession(
        sessionId: String,
        onEvent: suspend (AgentEvent) -> Unit
    ): Boolean =
        if (useServer()) remote.compactSession(sessionId, onEvent)
        else local.compactSession(sessionId, onEvent)

    override suspend fun generateTitle(sessionId: String, request: String): String? =
        if (useServer()) remote.generateTitle(sessionId, request)
        else local.generateTitle(sessionId, request)

    override suspend fun generateCommitMessage(diff: String): String? =
        if (useServer()) remote.generateCommitMessage(diff)
        else local.generateCommitMessage(diff)
}
