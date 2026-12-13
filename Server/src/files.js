import fs from 'node:fs';
import path from 'node:path';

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
    return {
      path: relative(abs),
      content: fs.readFileSync(abs, 'utf8'),
      size: stat.size,
      modifiedAt: stat.mtimeMs
    };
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

  return { root, list, tree, read, write, make, rename, remove };
}
