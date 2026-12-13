import express from 'express';
import crypto from 'node:crypto';
import { loadEnv } from './env.js';
import { loadConfig } from './config.js';
import { createStore } from './store.js';
import { createRouter } from './routes.js';
import { checkPreview } from './tokens.js';

loadEnv();

const password = (process.env.SERVER_PASSWORD ?? '').trim();
if (!password) {
  console.error('SERVER_PASSWORD is missing. Set it in the .env file (see .env.example).');
  process.exit(1);
}

const config = loadConfig();
const store = createStore(config);
const app = express();

app.disable('x-powered-by');
app.use(express.json({ limit: config.server.maxBodyBytes }));

/** Constant-time password check. Accepts a bearer token or the X-Server-Password header. */
function authorized(req) {
  const header = req.get('authorization') ?? '';
  const bearer = header.toLowerCase().startsWith('bearer ') ? header.slice(7).trim() : '';
  const direct = String(req.get('x-server-password') ?? '').trim();
  const given = bearer || direct;
  if (!given) return false;
  const a = Buffer.from(given);
  const b = Buffer.from(password);
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

app.use('/api', (req, res, next) => {
  if (req.path === '/health') {
    next();
    return;
  }
  // The phone opens image and PDF previews as plain URLs, so this one route
  // accepts a short-lived signed token instead of the password header.
  if (req.path === '/files/raw') {
    const ok = checkPreview(password, req.query.path, req.query.expires, req.query.token);
    if (ok) {
      next();
      return;
    }
    res.status(401).json({ error: 'The preview link is not valid or has expired' });
    return;
  }
  if (!authorized(req)) {
    res.status(401).json({ error: 'Wrong or missing server password' });
    return;
  }
  next();
});

app.use('/api', createRouter({ config, store }));

app.get('/', (_req, res) => {
  res.json({ name: config.server.name, status: 'ok' });
});

app.use((error, _req, res, _next) => {
  const message = String(error?.message ?? 'Server error');
  const status = error?.type === 'entity.too.large'
    ? 413
    : Number.isInteger(error?.status)
      ? error.status
      : 500;
  res.status(status).json({ error: message });
});

const server = app.listen(config.server.port, config.server.host, () => {
  console.log(`${config.server.name} listening on http://${config.server.host}:${config.server.port}`);
  console.log(`Workspace: ${config.data.workspace}`);
  console.log(`Chats: ${config.data.chats}`);
});

for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => {
    server.close(() => process.exit(0));
  });
}
