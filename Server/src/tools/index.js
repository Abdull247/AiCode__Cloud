import fs from 'node:fs';
import path from 'node:path';
import { execFile } from 'node:child_process';

function clip(text, max) {
  const value = String(text ?? '');
  if (value.length <= max) return value;
  return `${value.slice(0, max)}\n... (output cut after ${max} characters)`;
}

export function createTools(config, rootOverride) {
  const root = rootOverride || config.tools.fs.root;

  function resolveInside(input) {
    const raw = String(input ?? '').trim() || '.';
    const abs = path.resolve(root, raw);
    const normalizedRoot = path.resolve(root);
    if (abs !== normalizedRoot && !abs.startsWith(`${normalizedRoot}${path.sep}`)) {
      throw new Error(`Path escapes the workspace: ${raw}`);
    }
    return abs;
  }

  function relative(abs) {
    const value = path.relative(root, abs);
    return value === '' ? '.' : value;
  }

  const all = {
    readFile: {
      description: 'Read a text file inside the server workspace. Paths are relative to the workspace root.',
      parameters: {
        type: 'object',
        properties: { path: { type: 'string', description: 'File path relative to the workspace' } },
        required: ['path']
      },
      run: async ({ path: filePath }) => {
        const abs = resolveInside(filePath);
        const stat = fs.statSync(abs);
        if (stat.isDirectory()) throw new Error(`${filePath} is a directory. Use list.`);
        const max = config.tools.fs.maxReadBytes;
        const handle = fs.openSync(abs, 'r');
        const buffer = Buffer.alloc(Math.min(stat.size, max));
        fs.readSync(handle, buffer, 0, buffer.length, 0);
        fs.closeSync(handle);
        return buffer.toString('utf8');
      }
    },

    writeFile: {
      description: 'Create or replace a text file inside the server workspace. Makes parent folders.',
      parameters: {
        type: 'object',
        properties: {
          path: { type: 'string', description: 'File path relative to the workspace' },
          content: { type: 'string', description: 'Full file content' }
        },
        required: ['path', 'content']
      },
      run: async ({ path: filePath, content }) => {
        const abs = resolveInside(filePath);
        fs.mkdirSync(path.dirname(abs), { recursive: true });
        fs.writeFileSync(abs, String(content ?? ''), 'utf8');
        return `Wrote ${relative(abs)}`;
      }
    },

    list: {
      description: 'List files and folders in the server workspace.',
      parameters: {
        type: 'object',
        properties: { path: { type: 'string', description: 'Folder path relative to the workspace. Default "."' } },
        required: []
      },
      run: async ({ path: dirPath }) => {
        const abs = resolveInside(dirPath ?? '.');
        const entries = fs.readdirSync(abs, { withFileTypes: true });
        if (entries.length === 0) return '(empty)';
        return entries
          .sort((a, b) => Number(b.isDirectory()) - Number(a.isDirectory()) || a.name.localeCompare(b.name))
          .map((entry) => `${entry.isDirectory() ? 'd' : '-'} ${entry.name}`)
          .join('\n');
      }
    },

    search: {
      description: 'Search text in workspace files. Returns matching file names and line numbers.',
      parameters: {
        type: 'object',
        properties: {
          query: { type: 'string', description: 'Text to find' },
          path: { type: 'string', description: 'Folder to search. Default "."' }
        },
        required: ['query']
      },
      run: async ({ query, path: searchPath }) => {
        const needle = String(query ?? '');
        if (!needle) throw new Error('query is required');
        const abs = resolveInside(searchPath ?? '.');
        const hits = [];
        const walk = (dir, depth) => {
          if (hits.length >= 200 || depth > 8) return;
          for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
            if (entry.name === 'node_modules' || entry.name.startsWith('.git')) continue;
            const full = path.join(dir, entry.name);
            if (entry.isDirectory()) {
              walk(full, depth + 1);
              continue;
            }
            let text;
            try {
              const stat = fs.statSync(full);
              if (stat.size > 512000) continue;
              text = fs.readFileSync(full, 'utf8');
            } catch {
              continue;
            }
            if (text.includes(needle)) {
              text.split(/\r?\n/).forEach((line, index) => {
                if (hits.length < 200 && line.includes(needle)) {
                  hits.push(`${relative(full)}:${index + 1}: ${line.trim().slice(0, 200)}`);
                }
              });
            }
          }
        };
        walk(abs, 0);
        return hits.length ? hits.join('\n') : 'No matches';
      }
    },

    Bash: {
      description:
        'Run a shell command on the server inside the workspace. Use it for git, builds, package managers and tests.',
      parameters: {
        type: 'object',
        properties: { command: { type: 'string', description: 'Command to run with bash -lc' } },
        required: ['command']
      },
      run: async ({ command }) => {
        const cmd = String(command ?? '').trim();
        if (!cmd) throw new Error('command is required');
        return await new Promise((resolve, reject) => {
          execFile(
            '/bin/bash',
            ['-lc', cmd],
            {
              cwd: root,
              timeout: config.tools.shell.timeoutMs,
              maxBuffer: 8 * 1024 * 1024,
              env: { ...process.env, HOME: root }
            },
            (error, stdout, stderr) => {
              const body = [stdout, stderr].filter(Boolean).join('\n').trim();
              if (error && !body) {
                reject(new Error(error.killed ? 'Command timed out' : error.message));
                return;
              }
              const text = clip(body || '(no output)', config.tools.shell.maxOutputChars);
              resolve(error ? `${text}\n(exit code ${error.code ?? 1})` : text);
            }
          );
        });
      }
    },

    webfetch: {
      description: 'Fetch a web page and return its text. Use it to read documentation.',
      parameters: {
        type: 'object',
        properties: { url: { type: 'string', description: 'http or https URL' } },
        required: ['url']
      },
      run: async ({ url }) => {
        const target = String(url ?? '');
        if (!/^https?:\/\//i.test(target)) throw new Error('url must start with http:// or https://');
        const response = await fetch(target, {
          headers: { 'user-agent': config.tools.web.userAgent },
          signal: AbortSignal.timeout(config.tools.web.timeoutMs)
        });
        const html = await response.text();
        const text = html
          .replace(/<script[\s\S]*?<\/script>/gi, ' ')
          .replace(/<style[\s\S]*?<\/style>/gi, ' ')
          .replace(/<[^>]+>/g, ' ')
          .replace(/&nbsp;/g, ' ')
          .replace(/&amp;/g, '&')
          .replace(/&lt;/g, '<')
          .replace(/&gt;/g, '>')
          .replace(/\s+/g, ' ')
          .trim();
        return clip(`HTTP ${response.status}\n\n${text}`, config.tools.web.maxChars);
      }
    }
  };

  const enabled = config.tools.enabled.length ? config.tools.enabled : Object.keys(all);
  const tools = enabled.filter((name) => all[name]).map((name) => ({ name, ...all[name] }));

  return {
    list: tools,
    schemas: tools.map((tool) => ({
      name: tool.name,
      description: tool.description,
      parameters: tool.parameters
    })),
    async run(name, args) {
      const tool = tools.find((item) => item.name === name);
      if (!tool) {
        return { isError: true, content: `Unknown or disabled tool: ${name}` };
      }
      try {
        const content = await tool.run(args ?? {});
        return { isError: false, content: clip(content, config.agent.maxToolResultChars) };
      } catch (error) {
        return { isError: true, content: `Error: ${error.message}` };
      }
    }
  };
}
