import fs from 'node:fs';
import path from 'node:path';

const MIME_TYPES = {
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.gif': 'image/gif',
  '.webp': 'image/webp',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
  '.bmp': 'image/bmp',
  '.pdf': 'application/pdf',
  '.mp3': 'audio/mpeg',
  '.mp4': 'video/mp4',
  '.webm': 'video/webm',
  '.wav': 'audio/wav',
  '.txt': 'text/plain; charset=utf-8',
  '.json': 'application/json; charset=utf-8'
};

/** Files in the agent workspace, opened to the phone through the API. */
export function createFileService(config) {
  const root = path.resolve(config.tools.fs.root);

  function resolveInside(input) {
    const raw = String(input ?? '').trim() || '.';
    const abs = path.resolve(root, raw);
    if (abs !== root && !abs.startsWith(`${root}${path.sep}`)) {
      const error = new Error(`Path escapes the workspace: ${raw}`);
      error.status = 400;
      throw error;
    }
    return abs;
  }

  function relative(abs) {
    const value = path.relative(root, abs);
    return value === '' ? '.' : value.split(path.sep).join('/');
  }

  function entryOf(abs) {
    const stat = fs.statSync(abs);
    return {
      name: path.basename(abs),
      path: relative(abs),
      type: stat.isDirectory() ? 'folder' : 'file',
      size: stat.isDirectory() ? 0 : stat.size,
      modifiedAt: stat.mtimeMs
    };
  }

  function list(input) {
    const abs = resolveInside(input);
    const stat = fs.statSync(abs);
    if (!stat.isDirectory()) {
      const error = new Error(`${relative(abs)} is a file, not a folder`);
      error.status = 400;
      throw error;
    }
    const entries = fs
      .readdirSync(abs, { withFileTypes: true })
      .filter((entry) => entry.name !== '.git')
      .map((entry) => entryOf(path.join(abs, entry.name)))
      .sort((a, b) => Number(b.type === 'folder') - Number(a.type === 'folder') || a.name.localeCompare(b.name));
    return { path: relative(abs), entries };
  }

  /** Nested snapshot for the files tree. Depth is capped so a big folder cannot flood the phone. */
  function tree(input, depth = 2) {
    const maxDepth = Math.min(Math.max(Number(depth) || 2, 1), 6);
    const walk = (abs, level) => {
      const node = { ...entryOf(abs) };
      if (node.type === 'folder' && level < maxDepth) {
        const children = fs
          .readdirSync(abs, { withFileTypes: true })
          .filter((entry) => entry.name !== '.git')
          .map((entry) => entryOf(path.join(abs, entry.name)))
          .sort((a, b) => Number(b.type === 'folder') - Number(a.type === 'folder') || a.name.localeCompare(b.name));
        node.children = children.map((child) => walk(path.join(root, child.path), level + 1));
      }
      return node;
    };
    return walk(resolveInside(input), 0);
  }

  /** True when the first bytes look like binary data, not text. */
  function isBinary(buffer) {
    const sample = buffer.subarray(0, Math.min(buffer.length, 8000));
    for (const byte of sample) {
      if (byte === 0) return true;
    }
    return false;
  }

  /**
   * Read one file for the phone. Binary files return no text, a `binary` flag and a
   * MIME type. The route adds a short-lived preview link for them.
   */
  function read(input) {
    const abs = resolveInside(input);
    const stat = fs.statSync(abs);
    if (stat.isDirectory()) {
      const error = new Error(`${relative(abs)} is a folder`);
      error.status = 400;
      throw error;
    }
    if (stat.size > config.tools.fs.maxReadBytes) {
      const error = new Error(`File is too large to show (${stat.size} bytes)`);
      error.status = 413;
      throw error;
    }
    const buffer = fs.readFileSync(abs);
    const binary = isBinary(buffer);
    return {
      path: relative(abs),
      content: binary ? '' : buffer.toString('utf8'),
      binary,
      mimeType: MIME_TYPES[path.extname(abs).toLowerCase()] ?? 'application/octet-stream',
      size: stat.size,
      modifiedAt: stat.mtimeMs
    };
  }

  /** Open a file as a byte stream, for an <img>/PDF preview link. */
  function raw(input) {
    const abs = resolveInside(input);
    const stat = fs.statSync(abs);
    if (stat.isDirectory()) {
      const error = new Error(`${relative(abs)} is a folder`);
      error.status = 400;
      throw error;
    }
    return {
      abs,
      size: stat.size,
      mimeType: MIME_TYPES[path.extname(abs).toLowerCase()] ?? 'application/octet-stream'
    };
  }

  /** Every top-level folder in the workspace. Each one is a project workspace. */
  function listWorkspaces() {
    return fs
      .readdirSync(root, { withFileTypes: true })
      .filter((entry) => entry.isDirectory() && entry.name !== '.git')
      .map((entry) => entryOf(path.join(root, entry.name)))
      .sort((a, b) => a.name.localeCompare(b.name));
  }

  /** Create a new workspace folder under the workspace root. */
  function createWorkspace(name) {
    const clean = String(name ?? '').trim();
    if (!/^[A-Za-z0-9._-]+$/.test(clean) || clean === '.' || clean === '..') {
      const error = new Error('Workspace names may use letters, numbers, dot, dash and underscore only');
      error.status = 400;
      throw error;
    }
    const abs = resolveInside(clean);
    if (fs.existsSync(abs)) {
      const error = new Error(`Workspace "${clean}" already exists`);
      error.status = 409;
      throw error;
    }
    fs.mkdirSync(abs, { recursive: true });
    return entryOf(abs);
  }

  function write(input, content) {
    const abs = resolveInside(input);
    fs.mkdirSync(path.dirname(abs), { recursive: true });
    fs.writeFileSync(abs, String(content ?? ''), 'utf8');
    return { ...entryOf(abs) };
  }

  function make(input, type, content) {
    const abs = resolveInside(input);
    if (fs.existsSync(abs)) {
      const error = new Error(`${relative(abs)} already exists`);
      error.status = 409;
      throw error;
    }
    if (type === 'folder') {
      fs.mkdirSync(abs, { recursive: true });
    } else {
      fs.mkdirSync(path.dirname(abs), { recursive: true });
      fs.writeFileSync(abs, String(content ?? ''), 'utf8');
    }
    return entryOf(abs);
  }

  function rename(from, to) {
    const source = resolveInside(from);
    const target = resolveInside(to);
    if (!fs.existsSync(source)) {
      const error = new Error(`${relative(source)} was not found`);
      error.status = 404;
      throw error;
    }
    fs.mkdirSync(path.dirname(target), { recursive: true });
    fs.renameSync(source, target);
    return entryOf(target);
  }

  function remove(input) {
    const abs = resolveInside(input);
    if (abs === root) {
      const error = new Error('The workspace root cannot be deleted');
      error.status = 400;
      throw error;
    }
    if (!fs.existsSync(abs)) {
      const error = new Error(`${relative(abs)} was not found`);
      error.status = 404;
      throw error;
    }
    fs.rmSync(abs, { recursive: true, force: true });
    return { ok: true, path: relative(abs) };
  }

  return { root, list, tree, read, raw, write, make, rename, remove, listWorkspaces, createWorkspace };
}
