/** Shared helpers for provider adapters. */

export function joinUrl(baseUrl, apiPath) {
  const base = String(baseUrl ?? '').trim().replace(/\/+$/, '');
  const tail = String(apiPath ?? '').trim().replace(/^\/+/, '');
  if (!tail) return base;
  const last = base.substring(base.lastIndexOf('/') + 1);
  if (last && tail.toLowerCase().startsWith(`${last.toLowerCase()}/`)) {
    return `${base}/${tail.slice(last.length + 1)}`;
  }
  return `${base}/${tail}`;
}

/**
 * Split an SSE response body into events.
 * Calls onEvent(eventName, dataString) for each block.
 */
export async function readSse(response, onEvent) {
  if (!response.body) throw new Error('The provider returned no stream body');
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';

  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    let split;
    while ((split = buffer.indexOf('\n\n')) >= 0) {
      const block = buffer.slice(0, split);
      buffer = buffer.slice(split + 2);
      let event = 'message';
      const dataLines = [];
      for (const line of block.split(/\r?\n/)) {
        if (line.startsWith('event:')) event = line.slice(6).trim();
        else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim());
      }
      if (dataLines.length) onEvent(event, dataLines.join('\n'));
    }
  }
}

export async function readError(response) {
  let text = '';
  try {
    text = await response.text();
  } catch {
    text = '';
  }
  let message = text;
  try {
    const parsed = JSON.parse(text);
    message = parsed.error?.message ?? parsed.message ?? text;
  } catch {
    /* keep raw text */
  }
  const status = response.status ? `HTTP ${response.status}: ` : '';
  return `${status}${String(message).slice(0, 800) || 'Request failed'}`;
}

export function normalizeToolArgs(raw) {
  if (!raw) return {};
  if (typeof raw === 'object') return raw;
  try {
    const value = JSON.parse(raw);
    return value && typeof value === 'object' ? value : {};
  } catch {
    return {};
  }
}
