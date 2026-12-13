import { joinUrl, readSse, readError, normalizeToolArgs } from './base.js';

/** OpenAI-compatible chat completions (also works for DeepSeek, Groq, OpenRouter, ...). */
export async function streamOpenAI({ provider, system, messages, tools, signal, onDelta }) {
  const body = {
    model: provider.model,
    stream: true,
    messages: [{ role: 'system', content: system }, ...toOpenAIMessages(messages)]
  };
  if (tools.length) {
    body.tools = tools.map((tool) => ({
      type: 'function',
      function: { name: tool.name, description: tool.description, parameters: tool.parameters }
    }));
  }
  if (provider.temperature !== null && provider.temperature !== undefined) {
    body.temperature = provider.temperature;
  }
  if (provider.maxOutputTokens) body.max_tokens = provider.maxOutputTokens;

  const response = await fetch(joinUrl(provider.baseUrl, provider.apiPath ?? 'v1/chat/completions'), {
    method: 'POST',
    signal,
    headers: {
      'content-type': 'application/json',
      authorization: `Bearer ${provider.apiKey}`,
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
  const byIndex = new Map();

  await readSse(response, (_event, data) => {
    if (!data || data === '[DONE]') return;
    let chunk;
    try {
      chunk = JSON.parse(data);
    } catch {
      return;
    }
    if (chunk.usage) {
      inputTokens = chunk.usage.prompt_tokens ?? inputTokens;
      outputTokens = chunk.usage.completion_tokens ?? outputTokens;
    }
    const choice = chunk.choices?.[0];
    if (!choice) return;
    const delta = choice.delta ?? {};

    if (typeof delta.reasoning_content === 'string' && delta.reasoning_content) {
      reasoning += delta.reasoning_content;
      onDelta({ reasoning: delta.reasoning_content });
    }
    if (typeof delta.reasoning === 'string' && delta.reasoning) {
      reasoning += delta.reasoning;
      onDelta({ reasoning: delta.reasoning });
    }
    if (typeof delta.content === 'string' && delta.content) {
      content += delta.content;
      onDelta({ text: delta.content });
    }
    if (Array.isArray(delta.tool_calls)) {
      for (const part of delta.tool_calls) {
        const index = part.index ?? 0;
        let entry = byIndex.get(index);
        if (!entry) {
          entry = { id: part.id ?? `call_${index}`, name: '', arguments: '' };
          byIndex.set(index, entry);
          calls.push(entry);
        }
        if (part.id) entry.id = part.id;
        if (part.function?.name) {
          entry.name += part.function.name;
          onDelta({ toolName: entry.name });
        }
        if (part.function?.arguments) entry.arguments += part.function.arguments;
      }
    }
    if (choice.finish_reason) stopReason = choice.finish_reason;
  });

  return {
    content,
    reasoning,
    stopReason: mapStop(stopReason),
    inputTokens,
    outputTokens,
    toolCalls: calls
      .filter((call) => call.name)
      .map((call) => ({
        id: call.id,
        name: call.name,
        arguments: normalizeToolArgs(call.arguments)
      }))
  };
}

function mapStop(reason) {
  if (!reason) return null;
  if (reason === 'length') return 'max_tokens';
  if (reason === 'tool_calls' || reason === 'function_call') return 'tool_use';
  if (reason === 'content_filter') return 'refusal';
  return reason;
}

function toOpenAIMessages(messages) {
  const out = [];
  for (const message of messages) {
    if (message.role === 'user') {
      out.push({ role: 'user', content: message.content });
    } else if (message.role === 'assistant') {
      const entry = { role: 'assistant', content: message.content || '' };
      if (message.toolCalls?.length) {
        entry.tool_calls = message.toolCalls.map((call) => ({
          id: call.id,
          type: 'function',
          function: { name: call.name, arguments: JSON.stringify(call.arguments ?? {}) }
        }));
      }
      out.push(entry);
    } else if (message.role === 'tool') {
      out.push({ role: 'tool', tool_call_id: message.toolCallId, content: message.content });
    }
  }
  return out;
}
