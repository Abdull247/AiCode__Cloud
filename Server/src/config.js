import fs from 'node:fs';
import path from 'node:path';
import { serverRoot } from './env.js';

const configDir = path.join(serverRoot, 'config');

function readJson(name, fallback) {
  const file = path.join(configDir, name);
  if (!fs.existsSync(file)) return fallback;
  try {
    return JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch (error) {
    throw new Error(`Config file ${name} is not valid JSON: ${error.message}`);
  }
}

export function loadConfig() {
  const server = readJson('server.json', {});
  const provider = readJson('provider.json', { providers: [] });
  const agent = readJson('agent.json', {});
  const tools = readJson('tools.json', {});

  const dataDir = process.env.AICODE_DATA_DIR
    ? path.resolve(process.env.AICODE_DATA_DIR)
    : path.join(serverRoot, 'data');

  const fsRoot = path.resolve(dataDir, tools.fs?.root ?? 'workspace');

  const config = {
    server: {
      name: server.name ?? 'AiCode Server',
      port: Number(process.env.PORT ?? server.port ?? 8787),
      host: process.env.HOST ?? server.host ?? '0.0.0.0',
      maxIterations: Number(server.maxIterations ?? 12),
      deltaThrottleMs: Number(server.deltaThrottleMs ?? 60),
      maxBodyBytes: Number(server.maxBodyBytes ?? 2 * 1024 * 1024),
      sessionHistoryLimit: Number(server.sessionHistoryLimit ?? 80)
    },
    agent: {
      systemPromptFile: agent.systemPromptFile ?? 'prompts/system.md',
      maxOutputTokens: Number(agent.maxOutputTokens ?? 4096),
      temperature: agent.temperature ?? null,
      reasoningEffort: agent.reasoningEffort ?? null,
      maxToolResultChars: Number(agent.maxToolResultChars ?? 20000),
      maxHistoryMessages: Number(agent.maxHistoryMessages ?? 80),
      shellTimeoutMs: Number(agent.shellTimeoutMs ?? 120000)
    },
    tools: {
      enabled: Array.isArray(tools.enabled) ? tools.enabled : [],
      fs: {
        root: fsRoot,
        maxReadBytes: Number(tools.fs?.maxReadBytes ?? 262144)
      },
      shell: {
        timeoutMs: Number(tools.shell?.timeoutMs ?? 120000),
        maxOutputChars: Number(tools.shell?.maxOutputChars ?? 20000)
      },
      web: {
        timeoutMs: Number(tools.web?.timeoutMs ?? 20000),
        maxChars: Number(tools.web?.maxChars ?? 20000),
        userAgent: tools.web?.userAgent ?? 'AiCode-Server/0.1'
      }
    },
    data: {
      dir: dataDir,
      chats: path.join(dataDir, 'chats'),
      workspace: fsRoot
    },
    providers: Array.isArray(provider.providers) ? provider.providers : [],
    activeProvider: provider.active ?? 'main',
    configDir
  };

  fs.mkdirSync(config.data.chats, { recursive: true });
  fs.mkdirSync(config.data.workspace, { recursive: true });
  return config;
}

/** Config with secrets removed. Safe to send to the mobile app. */
export function publicConfig(config) {
  return {
    name: config.server.name,
    activeProvider: config.activeProvider,
    agent: {
      maxOutputTokens: config.agent.maxOutputTokens,
      maxToolResultChars: config.agent.maxToolResultChars
    },
    providers: config.providers.map((item) => ({
      id: item.id,
      name: item.name,
      type: item.type,
      model: item.model,
      models: item.models ?? [item.model],
      hasApiKey: Boolean(process.env[item.apiKeyEnv]?.trim())
    })),
    tools: config.tools.enabled,
    workspace: 'server'
  };
}

export function resolveProvider(config, requestedId) {
  const id = requestedId || config.activeProvider;
  const provider = config.providers.find((item) => item.id === id) ?? config.providers[0];
  if (!provider) throw new Error('No provider is configured in config/provider.json');
  const apiKey = (process.env[provider.apiKeyEnv] ?? '').trim();
  if (!apiKey) {
    throw new Error(
      `Provider "${provider.name}" has no API key. Set ${provider.apiKeyEnv} in the server .env file.`
    );
  }
  return { ...provider, apiKey };
}

export function systemPrompt(config) {
  const file = path.isAbsolute(config.agent.systemPromptFile)
    ? config.agent.systemPromptFile
    : path.join(config.configDir, config.agent.systemPromptFile);
  try {
    return fs.readFileSync(file, 'utf8');
  } catch {
    return 'You are AiCode, a coding agent on a remote server.';
  }
}
