import fs from 'node:fs';
import express from 'express';
import { publicConfig, publicVendor, publicVendorDetail } from './config.js';
import { sendEvent, openStream } from './sse.js';
import { runAgent } from './agent/loop.js';
import { createFileService } from './files.js';
import { signPreview } from './tokens.js';

export function createRouter({ config, store }) {
  const router = express.Router();
  const files = createFileService(config);

  // One run per session. A run keeps going when the phone disconnects, so the user
  // can go offline while the AI works. The status and final output stay readable.
  const controllers = new Map();
  const runs = new Map();

  router.get('/health', (_req, res) => {
    res.json({ ok: true, name: config.server.name, time: Date.now() });
  });

  router.get('/config', (_req, res) => {
    res.json(publicConfig(config));
  });

  router.get('/settings', (_req, res) => {
    res.json(publicConfig(config));
  });

  /** Vendor list for the Ai vendors page. Shows every catalog entry with its enabled state. */
  router.get('/vendors', (_req, res) => {
    res.json(config.vendors.map(publicVendor));
  });

  /** One vendor with its full model list. */
  router.get('/vendors/:id', (req, res) => {
    const vendor = config.vendors.find((item) => item.id === req.params.id);
    if (!vendor) {
      res.status(404).json({ error: 'Vendor not found' });
      return;
    }
    res.json(publicVendorDetail(vendor));
  });

  /** Models of one vendor. Filter with ?q= or ?enabled=true. */
  router.get('/vendors/:id/models', (req, res) => {
    const vendor = config.vendors.find((item) => item.id === req.params.id);
    if (!vendor) {
      res.status(404).json({ error: 'Vendor not found' });
      return;
    }
    res.json(filterModels(vendor.models, req.query));
  });

  /** Every model of every vendor. Filter with ?providerId=, ?q= or ?enabled=true. */
  router.get('/models', (req, res) => {
    const vendorId = String(req.query.providerId ?? '').trim();
    const vendors = vendorId
      ? config.vendors.filter((item) => item.id === vendorId)
      : config.vendors;
    if (vendorId && vendors.length === 0) {
      res.status(404).json({ error: 'Vendor not found' });
      return;
    }
    const models = vendors.flatMap((vendor) =>
      filterModels(vendor.models, req.query).map((model) => ({
        ...model,
        providerId: vendor.id,
        providerName: vendor.name
      }))
    );
    res.json(models);
  });

  /** Old endpoint, kept so existing app builds still get a provider list. */
  router.get('/providers', (_req, res) => {
    res.json(publicConfig(config).providers);
  });

  router.get('/tools', (_req, res) => {
    res.json(config.tools.enabled);
  });

  // ── Files ────────────────────────────────────────────────────────────────
  router.get('/files', (req, res, next) => {
    try {
      res.json(files.list(req.query.path));
    } catch (error) {
      next(error);
    }
  });

  router.get('/files/tree', (req, res, next) => {
    try {
      res.json(files.tree(req.query.path, req.query.depth));
    } catch (error) {
      next(error);
    }
  });

  router.get('/files/content', (req, res, next) => {
    try {
      const file = files.read(req.query.path);
      if (file.binary) {
        const { expires, token } = signPreview(process.env.SERVER_PASSWORD ?? '', file.path);
        const query = new URLSearchParams({
          path: file.path,
          expires: String(expires),
          token
        });
        file.previewUrl = `/api/files/raw?${query.toString()}`;
      }
      res.json(file);
    } catch (error) {
      next(error);
    }
  });

  /** Raw file bytes for an image or PDF preview link. The token is checked before this route. */
  router.get('/files/raw', (req, res, next) => {
    try {
      const file = files.raw(req.query.path);
      res.setHeader('Content-Type', file.mimeType);
      res.setHeader('Content-Length', String(file.size));
      res.setHeader('Cache-Control', 'private, max-age=60');
      fs.createReadStream(file.abs).pipe(res);
    } catch (error) {
      next(error);
    }
  });

  // ── Workspaces ────────────────────────────────────────────────────────────
  /** Every workspace is a folder under the workspace root. */
  router.get('/workspaces', (_req, res, next) => {
    try {
      res.json(files.listWorkspaces());
    } catch (error) {
      next(error);
    }
  });

  router.post('/workspaces', (req, res, next) => {
    try {
      res.status(201).json(files.createWorkspace(req.body?.name));
    } catch (error) {
      next(error);
    }
  });

  router.put('/files/content', (req, res, next) => {
    try {
      res.json(files.write(req.body?.path, req.body?.content));
    } catch (error) {
      next(error);
    }
  });

  router.post('/files', (req, res, next) => {
    try {
      res.status(201).json(files.make(req.body?.path, req.body?.type, req.body?.content));
    } catch (error) {
      next(error);
    }
  });

  router.post('/files/rename', (req, res, next) => {
    try {
      res.json(files.rename(req.body?.from, req.body?.to));
    } catch (error) {
      next(error);
    }
  });

  router.delete('/files', (req, res, next) => {
    try {
      res.json(files.remove(req.query.path));
    } catch (error) {
      next(error);
    }
  });

  // ── Sessions and runs ────────────────────────────────────────────────────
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

  /**
   * Short chat text of a finished run, so a client that reconnects can render the
   * answer without a second model turn. This is the same shape as /api/runs.
   */
  router.get('/runs/:sessionId/output', (req, res) => {
    const run = runs.get(req.params.sessionId);
    if (!run?.output) {
      res.status(404).json({ error: 'No finished output for this session' });
      return;
    }
    res.json(run.output);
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
    const run = {
      status: 'running',
      text: '',
      output: null,
      error: null,
      startedAt: Date.now(),
      updatedAt: Date.now()
    };
    runs.set(sessionId, run);

    openStream(res);
    const connected = () => !res.writableEnded && !res.destroyed;
    const emit = (type, data) => {
      if (type === 'assistant_delta' && data?.text) {
        run.text = String(data.text);
        run.updatedAt = Date.now();
      }
      if (type === 'assistant_text') {
        // The phone may reconnect after this point and needs the finished answer.
        run.output = {
          content: String(data?.content ?? ''),
          reasoning: String(data?.reasoning ?? ''),
          toolCalls: Array.isArray(data?.toolCalls) ? data.toolCalls : [],
          inputTokens: Number(data?.inputTokens ?? 0),
          outputTokens: Number(data?.outputTokens ?? 0)
        };
        run.updatedAt = Date.now();
      }
      if (type === 'completed' || type === 'failed') {
        run.status = type === 'completed' ? 'completed' : 'failed';
        run.updatedAt = Date.now();
        if (type === 'failed') run.error = data?.error;
      }
      if (!connected()) return;
      try {
        sendEvent(res, type, data);
      } catch {
        // The socket is gone. The run keeps going and the phone reads it from /api/runs.
      }
    };

    const keepAlive = setInterval(() => {
      if (connected()) res.write(': ping\n\n');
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
      if (run.status === 'running') {
        run.status = 'failed';
        run.error = 'The run stopped before it finished.';
        run.updatedAt = Date.now();
      }
      if (!res.writableEnded) res.end();
    }
  });

  return router;
}

/** Shared filter for one vendor's model list. */
function filterModels(models, query) {
  const text = String(query.q ?? '').trim().toLowerCase();
  const enabledOnly = String(query.enabled ?? '').toLowerCase() === 'true';
  return models.filter((model) => {
    if (enabledOnly && !model.enabled) return false;
    if (!text) return true;
    return model.id.toLowerCase().includes(text) || model.name.toLowerCase().includes(text);
  });
}
