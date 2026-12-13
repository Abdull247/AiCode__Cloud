import { streamOpenAI } from './openai.js';
import { streamAnthropic } from './anthropic.js';
import { streamGemini } from './gemini.js';

export function streamChat({ provider, system, messages, tools, signal, onDelta }) {
  const input = { provider, system, messages, tools, signal, onDelta };
  switch (String(provider.type ?? 'openai').toLowerCase()) {
    case 'anthropic':
      return streamAnthropic(input);
    case 'gemini':
    case 'google':
      return streamGemini(input);
    default:
      return streamOpenAI(input);
  }
}
