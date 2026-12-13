import { joinUrl, readSse, readError, normalizeToolArgs } from './base.js';

/** Anthropic Messages API with streaming and tool use. */
export async function streamAnthropic({ provider, system, messages, tools, signal, onDelta }) {
  const body = {
    model: provider.model,
    max_tokens: provider.maxOutputTokens || 4096,
    system,
    messages: toAnthropicMessages(messages),
    stream: true
  };
  if (tools.length) {
    body.tools = tools.map((tool) => ({
      name: tool.name,
      description: tool.description,
      input_schema: tool.parameters
    }));
  }
  if (provider.temperature !== null && provider.temperature !== undefined) {
    body.temperature = provider.temperature;
  }

  const response = await fetch(joinUrl(provider.baseUrl, provider.apiPath ?? 'v1/messages'), {
    method: 'POST',
    signal,
    headers: {
      'content-type': 'application/json',
      'x-api-key': provider.apiKey,
      'anthropic-version': '2023-06-01',
      ...(provider.customHeaders ?? {})
    },
    body: JSON.stringify(body)
  });

  if (!response.ok) throw new Error(await readError(response));

  let content = '';
  let reasoning = '';
  let stopReason = null;
  let inputTokens = 0;
  let outputTokens = 0;
  const calls = [];
  const blocks = new Map();

  await readSse(response, (_event, data) => {
    let chunk;
    try {
      chunk = JSON.parse(data);
    } catch {
      return;
    }
    switch (chunk.type) {
      case 'message_start': {
        inputTokens = chunk.message?.usage?.input_tokens ?? inputTokens;
        break;
      }
      case 'content_block_start': {
        const block = chunk.content_block ?? {};
        if (block.type === 'tool_use') {
          const call = { id: block.id, name: block.name, rawArgs: '' };
          blocks.set(chunk.index, call);
          calls.push(call);
          onDelta({ toolName: block.name });
        } else if (block.type === 'text' && block.text) {
          content += block.text;
          onDelta({ text: block.text });
        }
        break;
      }
      case 'content_block_delta': {
        const delta = chunk.delta ?? {};
        if (delta.type === 'text_delta' && delta.text) {
          content += delta.text;
          onDelta({ text: delta.text });
        } else if (delta.type === 'input_json_delta' && delta.partial_json) {
          const call = blocks.get(chunk.index);
          if (call) call.rawArgs += delta.partial_json;
        } else if (delta.type === 'thinking_delta' && delta.thinking) {
          reasoning += delta.thinking;
          onDelta({ reasoning: delta.thinking });
        }
        break;
      }
      case 'message_delta': {
        if (chunk.delta?.stop_reason) stopReason = chunk.delta.stop_reason;
        if (chunk.usage?.output_tokens) outputTokens = chunk.usage.output_tokens;
        break;
      }
      case 'error':
        throw new Error(chunk.error?.message ?? 'Anthropic stream error');
      default:
        break;
    }
  });

  return {
    content,
    reasoning,
    stopReason,
    inputTokens,
    outputTokens,
    toolCalls: calls.map((call) => ({
      id: call.id,
      name: call.name,
      arguments: normalizeToolArgs(call.rawArgs)
    }))
  };
}

function toAnthropicMessages(messages) {
  const out = [];
  for (const message of messages) {
    if (message.role === 'user') {
      out.push({ role: 'user', content: [{ type: 'text', text: message.content }] });
      continue;
    }
    if (message.role === 'assistant') {
      const content = [];
      if (message.content) content.push({ type: 'text', text: message.content });
      for (const call of message.toolCalls ?? []) {
        content.push({ type: 'tool_use', id: call.id, name: call.name, input: call.arguments ?? {} });
      }
      if (content.length) out.push({ role: 'assistant', content });
      continue;
    }
    if (message.role === 'tool') {
      const block = {
        type: 'tool_result',
        tool_use_id: message.toolCallId,
        content: message.content
      };
      const last = out[out.length - 1];
      // Consecutive tool results must share one user turn.
      if (last && last.role === 'user' && Array.isArray(last.content) && last.isToolResults) {
        last.content.push(block);
      } else {
        const entry = { role: 'user', content: [block], isToolResults: true };
        out.push(entry);
      }
    }
  }
  return out.map(({ isToolResults, ...rest }) => rest);
}
