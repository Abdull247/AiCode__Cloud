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

/** One model inside a vendor. A plain string is also accepted. */
function normalizeModel(raw, index) {
  if (typeof raw === 'string') {
    return { id: raw, name: raw, enabled: true, contextWindow: null, description: '' };
  }
  const id = String(raw?.id ?? raw?.name ?? `model-${index + 1}`);
  return {
    id,
    name: String(raw?.name ?? id),
    enabled: raw?.enabled !== false,
    contextWindow: Number(raw?.contextWindow) > 0 ? Number(raw.contextWindow) : null,
    description: String(raw?.description ?? '')
  };
}

/**
 * One vendor. Every entry has a stable id the app uses to ask for details and models.
 * The old flat `providers` file is still accepted and gets an id from its index.
 */
function normalizeVendor(raw, index) {
  const models = (Array.isArray(raw?.models) ? raw.models : []).map(normalizeModel);
  if (!models.length && raw?.model) models.push(normalizeModel(raw.model, 0));
  const defaultModel = String(raw?.defaultModel ?? raw?.model ?? models[0]?.id ?? '');
  return {
    id: String(raw?.id ?? `vendor-${index + 1}`),
    name: String(raw?.name ?? raw?.id ?? `Vendor ${index + 1}`),
    type: String(raw?.type ?? 'openai').toLowerCase(),
    enabled: raw?.enabled !== false,
    baseUrl: String(raw?.baseUrl ?? ''),
    apiPath: String(raw?.apiPath ?? 'v1/chat/completions'),
    apiKeyEnv: String(raw?.apiKeyEnv ?? ''),
    websiteUrl: raw?.websiteUrl ? String(raw.websiteUrl) : null,
    description: String(raw?.description ?? ''),
    tags: Array.isArray(raw?.tags) ? raw.tags.map(String) : [],
    defaultModel,
    // Kept for the agent loop, which reads `model` and `models` as strings.
    model: defaultModel,
    models,
    temperature: raw?.temperature ?? null,
    maxOutputTokens: Number(raw?.maxOutputTokens ?? 4096),
    customHeaders: raw?.customHeaders ?? {}
  };
}

export function loadConfig() {
  const server = readJson('server.json', {});
  const provider = readJson('provider.json', { providers: [] });
  const agent = readJson('agent.json', {});
  const tools = readJson('tools.json', {});
  const rawVendors = Array.isArray(provider.vendors)
    ? provider.vendors
    : Array.isArray(provider.providers)
      ? provider.providers
      : [];
  const vendors = rawVendors.map(normalizeVendor);

  const dataDir = process.env.AICODE_DATA_DIR
    ? path.resolve(process.env.AICODE_DATA_DIR)
    : path.join(serverRoot, 'data');

  const fsRoot = path.resolve(dataDir, tools.fs?.root ?? 'workspace');

  const config = {
    server: {
      name: server.name ?? 'AiCode Server',
      port: Number(process.env.PORT ?? server.port ?? 8787),
      host: process.env.HOST ?? server.host ?? '0.0.0.0',
      maxIterations: Number(server.maxIterations ?? 100),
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
    vendors,
    providers: vendors,
    activeProvider: provider.active ?? vendors[0]?.id ?? 'main',
    configDir
  };

  fs.mkdirSync(config.data.chats, { recursive: true });
  fs.mkdirSync(config.data.workspace, { recursive: true });
  return config;
}

function hasApiKey(vendor) {
  return Boolean(vendor.apiKeyEnv && process.env[vendor.apiKeyEnv]?.trim());
}

/** Vendor summary for the list. No key values, only whether a key is set. */
export function publicVendor(vendor) {
  return {
    id: vendor.id,
    name: vendor.name,
    type: vendor.type,
    enabled: vendor.enabled,
    baseUrl: vendor.baseUrl,
    websiteUrl: vendor.websiteUrl,
    description: vendor.description,
    tags: vendor.tags,
    defaultModel: vendor.defaultModel,
    modelCount: vendor.models.length,
    hasApiKey: hasApiKey(vendor)
  };
}

/** Vendor details, including every model. No key values. */
export function publicVendorDetail(vendor) {
  return {
    ...publicVendor(vendor),
    apiPath: vendor.apiPath,
    apiKeyEnv: vendor.apiKeyEnv,
    models: vendor.models
  };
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
    providers: config.vendors.map((item) => ({
      id: item.id,
      name: item.name,
      type: item.type,
      enabled: item.enabled,
      model: item.model,
      // Kept as strings so older app builds keep working.
      models: item.models.map((model) => model.id),
      hasApiKey: hasApiKey(item)
    })),
    tools: config.tools.enabled,
    workspace: 'server'
  };
}

export function resolveProvider(config, requestedId) {
  const id = requestedId || config.activeProvider;
  const provider = config.vendors.find((item) => item.id === id && item.enabled)
    ?? config.vendors.find((item) => item.enabled);
  if (!provider) throw new Error('No enabled provider is configured in config/provider.json');
  if (requestedId && provider.id !== requestedId) {
    throw new Error(`Provider "${requestedId}" is disabled or unknown on the server.`);
  }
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
