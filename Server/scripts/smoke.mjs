/**
 * Local smoke test. Starts a fake OpenAI-compatible provider, runs one agent turn
 * that calls a tool, and prints every event. No real API key is used.
 *
 *   node scripts/smoke.mjs
 */
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { loadConfig } from '../src/config.js';
import { createStore } from '../src/store.js';
import { runAgent } from '../src/agent/loop.js';

let requestCount = 0;

const fake = http.createServer((req, res) => {
  let body = '';
  req.on('data', (chunk) => (body += chunk));
  req.on('end', () => {
    requestCount += 1;
    res.writeHead(200, { 'content-type': 'text/event-stream' });
    const send = (payload) => res.write(`data: ${JSON.stringify(payload)}\n\n`);
    const base = { id: 'chatcmpl', object: 'chat.completion.chunk', model: 'fake' };

    if (requestCount === 1) {
      send({ ...base, choices: [{ index: 0, delta: { role: 'assistant', tool_calls: [{ index: 0, id: 'call_1', type: 'function', function: { name: 'list', arguments: '' } }] } }] });
      send({ ...base, choices: [{ index: 0, delta: { tool_calls: [{ index: 0, function: { arguments: '{"path":"."}' } }] } }] });
      send({ ...base, choices: [{ index: 0, delta: {}, finish_reason: 'tool_calls' }] });
    } else {
      for (const word of ['The ', 'workspace ', 'is ', 'readable.']) {
        send({ ...base, choices: [{ index: 0, delta: { content: word } }] });
      }
      send({ ...base, choices: [{ index: 0, delta: {}, finish_reason: 'stop' }], usage: { prompt_tokens: 12, completion_tokens: 5 } });
    }
    res.write('data: [DONE]\n\n');
    res.end();
  });
});

await new Promise((resolve) => fake.listen(0, '127.0.0.1', resolve));
const port = fake.address().port;

const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'aicode-smoke-'));
process.env.AICODE_API_KEY = 'test-key';
process.env.AICODE_DATA_DIR = dataDir;

const config = loadConfig();
const fakeVendor = {
  id: 'main',
  name: 'Fake',
  type: 'openai',
  enabled: true,
  baseUrl: `http://127.0.0.1:${port}`,
  apiPath: 'v1/chat/completions',
  apiKeyEnv: 'AICODE_API_KEY',
  model: 'fake',
  defaultModel: 'fake',
  models: [{ id: 'fake', name: 'Fake', enabled: true, contextWindow: null, description: '' }],
  temperature: null,
  maxOutputTokens: 512,
  customHeaders: {}
};
config.vendors = [fakeVendor];
config.providers = [fakeVendor];

const store = createStore(config);
const session = store.ensure('smoke-session', 'Smoke test');
const events = [];
const abort = new AbortController();

await runAgent({
  config,
  store,
  session,
  request: { message: 'List the workspace.', mode: 'BUILD' },
  emit: (type, data) => events.push({ type, data }),
  signal: abort.signal
});

fake.close();

const types = events.map((event) => event.type);
const ok =
  types.includes('assistant_delta') &&
  types.includes('tool_call_started') &&
  types.includes('tool_call_finished') &&
  types.includes('assistant_text') &&
  types.includes('completed') &&
  !types.includes('failed');

console.log(types.join(', '));
console.log(events.find((event) => event.type === 'assistant_text')?.data?.content);
console.log(types.filter((type) => type === 'tool_call_finished').length, 'tool results');
fs.rmSync(dataDir, { recursive: true, force: true });
if (!ok) {
  console.error('SMOKE FAILED');
  console.error(JSON.stringify(events, null, 2));
  process.exit(1);
}
console.log('SMOKE OK');
