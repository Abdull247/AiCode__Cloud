import express from 'express';
import { publicConfig } from './config.js';
import { sendEvent, openStream } from './sse.js';
import { runAgent } from './agent/loop.js';

export function createRouter({ config, store }) {
  const router = express.Router();

  // One run per session. A run keeps going when the phone disconnects, so the user
  // can go offline while the AI works. The status and live text stay readable.
  const controllers = new Map();
  const runs = new Map();

  router.get('/health', (_req, res) => {
    res.json({ ok: true, name: config.server.name, time: Date.now() });
  });

  router.get('/config', (_req, res) => {
    res.json(publicConfig(config));
  });

  router.get('/providers', (_req, res) => {
    res.json(publicConfig(config).providers);
  });

  router.get('/settings', (_req, res) => {
    res.json(publicConfig(config));
  });

  router.get('/tools', (_req, res) => {
    res.json(config.tools.enabled);
  });

  router.get('/sessions', (_req, res) => {
    res.json(store.list());
  });

  router.post('/sessions', (req, res) => {
    res.json(store.create(req.body?.title));
  });

  router.get('/sessions/:id', (req, res) => {
    const session = store.get(req.params.id);
    if (!session) {
      res.status(404).json({ error: 'Session not found' });
      return;
    }
    res.json(session);
  });

  router.delete('/sessions/:id', (req, res) => {
    controllers.get(req.params.id)?.abort();
    controllers.delete(req.params.id);
    runs.delete(req.params.id);
    store.remove(req.params.id);
    res.json({ ok: true });
  });

  /** Live state of the last run for a session. Used after the phone reconnects. */
  router.get('/runs/:sessionId', (req, res) => {
    const run = runs.get(req.params.sessionId);
    res.json(run ?? { status: 'none' });
  });

  router.post('/sessions/:id/stop', (req, res) => {
    controllers.get(req.params.id)?.abort();
    res.json({ ok: true });
  });

  /** Chat run with Server-Sent Events. */
  router.post('/chat', async (req, res) => {
    const body = req.body ?? {};
    const message = String(body.message ?? '').trim();
    if (!message) {
      res.status(400).json({ error: 'message is required' });
      return;
    }

    const sessionId = String(body.sessionId ?? '').trim() || 'default';
    const seed = Array.isArray(body.history)
      ? body.history
          .filter((item) => item && (item.role === 'user' || item.role === 'assistant'))
          .slice(-40)
          .map((item) => ({
            role: item.role,
            content: String(item.content ?? ''),
            toolCalls: [],
            at: Date.now()
          }))
      : [];

    const session = store.ensure(sessionId, body.title, seed);
    if (!session.messages.length && body.title) session.title = String(body.title).slice(0, 120);

    const abort = new AbortController();
    controllers.set(sessionId, abort);
    const run = { status: 'running', text: '', startedAt: Date.now(), updatedAt: Date.now() };
    runs.set(sessionId, run);

    openStream(res);
    const emit = (type, data) => {
      if (type === 'assistant_delta' && data?.text) {
        run.text = String(data.text);
        run.updatedAt = Date.now();
      }
      if (type === 'completed' || type === 'failed') {
        run.status = type === 'completed' ? 'completed' : 'failed';
        run.updatedAt = Date.now();
        if (type === 'failed') run.error = data?.error;
      }
      if (res.writableEnded) return;
      sendEvent(res, type, data);
    };

    const keepAlive = setInterval(() => {
      if (!res.writableEnded) res.write(': ping\n\n');
    }, 15000);

    try {
      await runAgent({
        config,
        store,
        session,
        request: body,
        emit,
        signal: abort.signal
      });
    } finally {
      clearInterval(keepAlive);
      controllers.delete(sessionId);
      if (!res.writableEnded) res.end();
    }
  });

  return router;
}
