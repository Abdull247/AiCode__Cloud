import fs from 'node:fs';
import path from 'node:path';
import { createTools } from '../tools/index.js';
import { streamChat } from '../providers/index.js';
import { buildSystemPrompt } from './prompt.js';
import { resolveProvider, systemPrompt } from '../config.js';

const MAX_TEXT_EVENT_CHARS = 6000;

/**
 * The agent loop: model -> tool calls -> tool results -> model, until the model stops
 * or maxIterations is reached. Every step is reported through emit(type, data).
 */
export async function runAgent({ config, store, session, request, emit, signal }) {
  // A workspace is a folder under the workspace root. The phone sends the folder
  // name as projectRoot, so tools and the prompt stay inside that project.
  const workspaceRoot = workspaceForRun(config, request.projectRoot);
  const tools = createTools(config, workspaceRoot);
  const providerConfig = resolveProvider(config, request.providerId);
  const provider = {
    ...providerConfig,
    model: request.model || providerConfig.model,
    temperature: providerConfig.temperature ?? config.agent.temperature,
    maxOutputTokens: providerConfig.maxOutputTokens || config.agent.maxOutputTokens
  };

  const system = buildSystemPrompt(systemPrompt(config), {
    mode: request.mode,
    currentFile: request.currentFile,
    selectedCode: request.selectedCode,
    language: request.language,
    projectRoot: workspaceRoot
  });

  session.messages.push({ role: 'user', content: request.message, at: Date.now() });
  trim(session, config.agent.maxHistoryMessages);
  store.save(session);
  emit('session', { id: session.id, title: session.title });

  try {
    for (let iteration = 0; iteration < config.server.maxIterations; iteration += 1) {
      if (signal.aborted) throw new Error('Run stopped by the client');

      let text = '';
      let lastFlush = 0;
      let pending = false;
      const flush = () => {
        if (!pending) return;
        pending = false;
        emit('assistant_delta', { text });
      };

      const context = toModelMessages(session.messages);
      const result = await streamChat({
        provider,
        system,
        messages: context,
        tools: tools.schemas,
        signal,
        onDelta: (delta) => {
          if (signal.aborted) return;
          if (delta.text) {
            text += delta.text;
            pending = true;
            const now = Date.now();
            if (now - lastFlush >= config.server.deltaThrottleMs) {
              lastFlush = now;
              flush();
            }
          }
          if (delta.reasoning) {
            emit('reasoning_delta', { text: delta.reasoning });
          }
          if (delta.toolName) {
            emit('tool_call_preparing', { name: delta.toolName });
          }
        }
      });
      flush();

      const toolCalls = result.toolCalls ?? [];
      const assistantMessage = {
        role: 'assistant',
        content: result.content || text || '',
        reasoning: result.reasoning || '',
        toolCalls,
        at: Date.now()
      };
      session.messages.push(assistantMessage);
      store.save(session);

      emit('assistant_text', {
        content: assistantMessage.content,
        reasoning: assistantMessage.reasoning,
        toolCalls: toolCalls.map((call) => ({ id: call.id, name: call.name, arguments: call.arguments })),
        inputTokens: result.inputTokens ?? 0,
        outputTokens: result.outputTokens ?? 0
      });
      emit('context_usage', { inputTokens: result.inputTokens ?? 0, estimated: false });

      if (!toolCalls.length) {
        emit('completed', {});
        return;
      }

      for (const call of toolCalls) {
        if (signal.aborted) throw new Error('Run stopped by the client');
        emit('tool_call_started', { id: call.id, name: call.name, args: call.arguments });
        const outcome = await tools.run(call.name, call.arguments);
        emit('tool_call_finished', {
          id: call.id,
          name: call.name,
          result: outcome.content,
          isError: outcome.isError
        });
        session.messages.push({
          role: 'tool',
          toolCallId: call.id,
          name: call.name,
          content: outcome.content,
          at: Date.now()
        });
      }
      store.save(session);
    }

    // The step budget is a safety net, not a normal end. Say so in a way the user can act on.
    emit('failed', {
      error:
        `The task hit the step limit (${config.server.maxIterations} model turns). ` +
        'Send "continue" to keep going, or raise server.maxIterations in config/server.json.'
    });
  } catch (error) {
    emit('failed', { error: String(error?.message ?? error) });
  }
}

/**
 * Turn a requested workspace name into a folder under the workspace root. Only a
 * plain folder name is accepted; anything else falls back to the workspace root.
 */
function workspaceForRun(config, requested) {
  const base = path.resolve(config.data.workspace);
  const name = String(requested ?? '').trim();
  if (!name || name === '.' || name.includes('/') || name.includes('\\') || name.startsWith('.')) {
    return base;
  }
  const abs = path.resolve(base, name);
  if (abs !== base && !abs.startsWith(`${base}${path.sep}`)) return base;
  try {
    if (!fs.statSync(abs).isDirectory()) return base;
  } catch {
    return base;
  }
  return abs;
}

/** Keep the stored history small. The first user message stays as context. */
function trim(session, limit) {
  if (session.messages.length <= limit) return;
  const keep = session.messages.slice(-limit);
  // Never start the window with a tool result: cut back to the last user message.
  const firstUser = keep.findIndex((message) => message.role === 'user');
  session.messages = firstUser > 0 ? keep.slice(firstUser) : keep;
}

/** Convert stored messages to the provider-neutral shape. */
function toModelMessages(messages) {
  return messages.map((message) => {
    if (message.role === 'assistant') {
      return {
        role: 'assistant',
        content: String(message.content ?? '').slice(0, MAX_TEXT_EVENT_CHARS),
        toolCalls: message.toolCalls ?? []
      };
    }
    if (message.role === 'tool') {
      return {
        role: 'tool',
        toolCallId: message.toolCallId,
        name: message.name,
        content: String(message.content ?? '')
      };
    }
    return { role: 'user', content: String(message.content ?? '') };
  });
}
