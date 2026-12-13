# Completed steps

This folder is the reference shelf. Each step that was moved from the Android app to
the Node server is copied here, so a later agent can see the original Kotlin code and
the server code that replaced it.

The app keeps its working copy. Nothing was deleted from `Client/` yet, because the
app still needs to build.

## Done

### 1. Agent loop and provider streaming

| Kotlin reference (still in `Client/`) | Server replacement |
| --- | --- |
| `feature/agent/domain/workflow/StatefulAgentWorkflow.kt` | `Server/src/agent/loop.js` |
| `feature/agent/domain/workflow/AgentWorkflow.kt` | `Server/src/agent/loop.js` (event names) |
| `feature/agent/domain/provider/AIProvider.kt` | `Server/src/providers/base.js` |
| `feature/agent/domain/provider/OpenAIAdapter.kt` | `Server/src/providers/openai.js` |
| `feature/agent/domain/provider/AnthropicAdapter.kt` | `Server/src/providers/anthropic.js` |
| `feature/agent/domain/provider/GeminiAdapter.kt` | `Server/src/providers/gemini.js` |
| `feature/agent/domain/prompt/SystemPromptProvider.kt` | `Server/src/agent/prompt.js` |
| `feature/settings/domain/model/AIProviderConfig.kt` | `Server/config/provider.json` |
| `feature/settings/data/repository/GeneralSettingsRepository.kt` | `Server/config/agent.json` |
| `feature/agent/domain/tool/ToolRegistry.kt` + tool classes | `Server/src/tools/index.js`, `Server/config/tools.json` |

What the server does now: model call, streaming, tool loop, tool results, run status,
and chat storage. Copies of the Kotlin files are in `01-agent-loop/`.

### 2. Mobile client talks to the server

New app code (not moved, it is live):

- `feature/server/data/ServerSettingsRepository.kt` - server URL and password
- `feature/server/data/ServerApiClient.kt` - endpoints and SSE reader
- `feature/server/domain/RemoteAgentWorkflow.kt` - server events to app events
- `feature/server/domain/DelegatingAgentWorkflow.kt` - server mode or local mode
- `feature/server/presentation/*` - setup gate, connection state, offline overlay

## Not done yet

These still run only in the app and need a server version:

1. Provider and model settings screens (`feature/settings`) - the app now gets the
   provider list from `GET /api/config`, but the UI still shows the old local list.
2. Permission prompts (`ToolPermissionManager`, `ToolPermissionPolicyEngine`). The
   server runs tools without asking. Add an `ask` event and a client reply.
3. MCP (`feature/agent/domain/mcp`).
4. Skills, memory, sub-agents and slash commands.
5. Context compaction (`ContextCompactor`).
6. Checkpoints and rewind.
7. Project/file browser on the phone pointed at the server workspace.
8. Resuming the visible stream after a reconnect: the run continues on the server and
   `GET /api/runs/:sessionId` shows its text, but the app does not yet replay it.
