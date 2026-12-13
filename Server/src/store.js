import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

function safeName(value) {
  const cleaned = String(value ?? '').replace(/[^a-zA-Z0-9._-]/g, '_');
  return cleaned.slice(0, 120) || 'session';
}

/**
 * Sessions are stored as one JSON file each under data/chats.
 * One user, low traffic: a file store is enough and easy to back up.
 */
export function createStore(config) {
  const dir = config.data.chats;
  fs.mkdirSync(dir, { recursive: true });

  const fileOf = (id) => path.join(dir, `${safeName(id)}.json`);

  function write(session) {
    const target = fileOf(session.id);
    const tmp = `${target}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(session, null, 2));
    fs.renameSync(tmp, target);
  }

  return {
    list() {
      return fs
        .readdirSync(dir)
        .filter((name) => name.endsWith('.json'))
        .map((name) => {
          try {
            const data = JSON.parse(fs.readFileSync(path.join(dir, name), 'utf8'));
            const last = data.messages?.[data.messages.length - 1];
            return {
              id: data.id,
              title: data.title ?? 'New chat',
              updatedAt: data.updatedAt ?? 0,
              messageCount: data.messages?.length ?? 0,
              preview: typeof last?.content === 'string' ? last.content.slice(0, 80) : ''
            };
          } catch {
            return null;
          }
        })
        .filter(Boolean)
        .sort((a, b) => b.updatedAt - a.updatedAt);
    },

    get(id) {
      const file = fileOf(id);
      if (!fs.existsSync(file)) return null;
      try {
        return JSON.parse(fs.readFileSync(file, 'utf8'));
      } catch {
        return null;
      }
    },

    create(title) {
      const now = Date.now();
      const session = {
        id: crypto.randomUUID(),
        title: title?.trim() || 'New chat',
        createdAt: now,
        updatedAt: now,
        messages: []
      };
      write(session);
      return session;
    },

    /** Create with a caller-provided id (the phone sends its local session id). */
    ensure(id, title, seedMessages = []) {
      const existing = this.get(id);
      if (existing) return existing;
      const now = Date.now();
      const session = {
        id: safeName(id) === id ? id : id,
        title: title?.trim() || 'New chat',
        createdAt: now,
        updatedAt: now,
        messages: seedMessages
      };
      write(session);
      return session;
    },

    save(session) {
      session.updatedAt = Date.now();
      write(session);
      return session;
    },

    remove(id) {
      const file = fileOf(id);
      if (fs.existsSync(file)) fs.unlinkSync(file);
    }
  };
}
