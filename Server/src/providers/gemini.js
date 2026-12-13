import { joinUrl, readSse, readError, normalizeToolArgs } from './base.js';

/** Google Gemini generateContent with streaming. */
export async function streamGemini({ provider, system, messages, tools, signal, onDelta }) {
  const modelPath = provider.apiPath ?? 'v1beta';
  const url = `${joinUrl(provider.baseUrl, `${modelPath}/models/${provider.model}:streamGenerateContent`)}?alt=sse&key=${encodeURIComponent(provider.apiKey)}`;

  const body = {
    systemInstruction: { parts: [{ text: system }] },
    contents: toGeminiContents(messages)
  };
  if (tools.length) {
    body.tools = [
      {
        functionDeclarations: tools.map((tool) => ({
          name: tool.name,
          description: tool.description,
          parameters: tool.parameters
        }))
      }
    ];
  }
  const generationConfig = {};
  if (provider.temperature !== null && provider.temperature !== undefined) {
    generationConfig.temperature = provider.temperature;
  }
  if (provider.maxOutputTokens) generationConfig.maxOutputTokens = provider.maxOutputTokens;
  if (Object.keys(generationConfig).length) body.generationConfig = generationConfig;

  const response = await fetch(url, {
    method: 'POST',
    signal,
    headers: {
      'content-type': 'application/json',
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
  let index = 0;
  const calls = [];

  await readSse(response, (_event, data) => {
    if (!data || data === '[DONE]') return;
    let chunk;
    try {
      chunk = JSON.parse(data);
    } catch {
      return;
    }
    if (chunk.usageMetadata) {
      inputTokens = chunk.usageMetadata.promptTokenCount ?? inputTokens;
      outputTokens = chunk.usageMetadata.candidatesTokenCount ?? outputTokens;
    }
    const candidate = chunk.candidates?.[0];
    if (!candidate) return;
    for (const part of candidate.content?.parts ?? []) {
      if (typeof part.text === 'string' && part.text) {
        if (part.thought) {
          reasoning += part.text;
          onDelta({ reasoning: part.text });
        } else {
          content += part.text;
          onDelta({ text: part.text });
        }
      }
      if (part.functionCall) {
        index += 1;
        const call = {
          id: `call_${index}`,
          name: part.functionCall.name,
          arguments: part.functionCall.args ?? {}
        };
        calls.push(call);
        onDelta({ toolName: call.name });
      }
    }
    if (candidate.finishReason) stopReason = candidate.finishReason;
  });

  return {
    content,
    reasoning,
    stopReason: stopReason === 'MAX_TOKENS' ? 'max_tokens' : stopReason,
    inputTokens,
    outputTokens,
    toolCalls: calls.map((call) => ({
      id: call.id,
      name: call.name,
      arguments: normalizeToolArgs(call.arguments)
    }))
  };
}

function toGeminiContents(messages) {
  const out = [];
  const toolNamesById = new Map();

  for (const message of messages) {
    if (message.role === 'user') {
      out.push({ role: 'user', parts: [{ text: message.content }] });
      continue;
    }
    if (message.role === 'assistant') {
      const parts = [];
      if (message.content) parts.push({ text: message.content });
      for (const call of message.toolCalls ?? []) {
        toolNamesById.set(call.id, call.name);
        parts.push({ functionCall: { name: call.name, args: call.arguments ?? {} } });
      }
      if (parts.length) out.push({ role: 'model', parts });
      continue;
    }
    if (message.role === 'tool') {
      const name = toolNamesById.get(message.toolCallId) ?? message.name ?? 'tool';
      out.push({
        role: 'user',
        parts: [{ functionResponse: { name, response: { result: message.content } } }]
      });
    }
  }
  return out;
}
