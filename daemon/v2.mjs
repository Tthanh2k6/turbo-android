import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnAsThanh, stopProcess, THANH_HOME, findBinaryInPath } from './adapters/base.mjs';
import { DEFAULT_CLAUDE_MODELS, CLAUDE_EFFORTS } from './adapters/claude.mjs';
import { DEFAULT_CODEX_MODELS, CODEX_EFFORTS, parseCodexModelList } from './adapters/codex.mjs';
import { DEFAULT_AGY_MODEL, AGY_EFFORTS, getCachedAgyModels, getGroupedAgyModels, resetCachedAgyModels, splitAgyModelId } from './adapters/agy.mjs';
import { OPENCODE_EFFORTS, parseOpenCodeModelsOutput } from './adapters/opencode.mjs';
import { PERMISSION_MODES } from './agent-policy.mjs';
import { DEFAULT_CDP_PORT, validateCdpPort } from './cdp-bridge.mjs';
import { createJobs } from './jobs.mjs';
import { userFileOperation } from './user-files.mjs';
import { AGENT_IDS, BUILTIN_ANDROID, buildRuntimeMcpServers, validateServer, mergedServers, writeAdapterConfig, testMcpServer } from './mcp-registry.mjs';

export const AUTOCOMPACT_STOPS = [50, 60, 70, 75, 80, 85, 90, 95];
export const DEFAULT_AUTOCOMPACT = { enabled: true, percent: 75 };

const PACKAGES = { claude: '@anthropic-ai/claude-code', codex: '@openai/codex', opencode: 'opencode-ai' };
// Global npm prefix of the binary that is first on the user's PATH, e.g. /usr/local for
// /usr/local/bin/claude -> ../lib/node_modules/@anthropic-ai/claude-code/bin/claude.exe.
export function npmPrefixFor(id, lookup = findBinaryInPath, realpath = fs.realpathSync) {
  try {
    if (!PACKAGES[id]) return '';
    const bin = lookup(id);
    if (!bin) return '';
    const marker = `/lib/node_modules/${PACKAGES[id]}/`; // the device is Linux
    const real = realpath(bin);
    const at = real.indexOf(marker);
    return at > 0 ? real.slice(0, at) : '';
  } catch { return ''; }
}

const NAMES = { claude: 'Claude Code', codex: 'Codex', agy: 'Antigravity (agy)', opencode: 'OpenCode' };
// 'default' = let the CLI use its own configured model (no --model flag). Model ids change often;
// the owner can type any id in the app, so only list names the CLI is known to accept.
const MODELS = { claude: ['default', 'sonnet', 'opus', 'haiku'], codex: ['default'], agy: getCachedAgyModels(), opencode: ['opencode/deepseek-v4.1-flash-free'] };
const AGENT_EFFORTS = { claude: CLAUDE_EFFORTS, codex: CODEX_EFFORTS, agy: AGY_EFFORTS, opencode: OPENCODE_EFFORTS };
const bad = message => Object.assign(new Error(message), { status: 400 });
const missing = message => Object.assign(new Error(message), { status: 404 });
function string(value, label, max = 4096) {
  if (typeof value !== 'string' || !value.trim() || value.length > max || /[\0\r\n]/.test(value)) throw bad(`Invalid ${label}`);
  return value;
}
function boolean(value, label) { if (typeof value !== 'boolean') throw bad(`${label} must be boolean`); return value; }
export function validateAutoCompact(value, label = 'autoCompact') {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw bad(`Invalid ${label}`);
  if (typeof value.enabled !== 'boolean') throw bad(`Invalid ${label}.enabled`);
  if (!AUTOCOMPACT_STOPS.includes(value.percent)) throw bad(`Invalid ${label}.percent`);
  return { enabled: value.enabled, percent: value.percent };
}
function readJson(file, fallback) { try { return JSON.parse(fs.readFileSync(file, 'utf8')); } catch (err) { if (err.code === 'ENOENT') return fallback; throw err; } }
function writeJson(file, value) {
  fs.mkdirSync(path.dirname(file), { recursive: true, mode: 0o700 });
  const temp = `${file}.${process.pid}.tmp`;
  fs.writeFileSync(temp, `${JSON.stringify(value, null, 2)}\n`, { mode: 0o600 });
  fs.renameSync(temp, file);
}
export function sessionSummary(s) {
  return { id: s.id, agent: s.agent, title: s.title, cwd: s.cwd, model: s.model || '',
    effort: s.effort || '', permissionMode: s.permissionMode ?? null,
    autoCompact: s.autoCompact ?? null, state: s.state,
    pinned: Boolean(s.pinned), createdAt: s.createdAt, updatedAt: s.updatedAt || s.createdAt, messageCount: s.messageCount || 0 };
}
export const sortSessions = (a, b) => Number(b.pinned) - Number(a.pinned) || b.updatedAt.localeCompare(a.updatedAt) || a.id.localeCompare(b.id);

export function createV2(ctx) {
  const { options, sessions, sessionsDir, readBody, sendJson, cdpBridge = null } = ctx;
  const home = options.home || THANH_HOME;
  const stateDir = options.stateDir || path.dirname(sessionsDir);
  const settingsPath = options.settingsPath || path.join(stateDir, 'settings.json');
  const projectsPath = path.join(stateDir, 'projects.json');
  const agentPath = path.join(stateDir, 'agents.json');
  const registryPath = options.registryPath || path.join(home, '.turbo-android', 'mcp.json');
  const generatedDir = path.join(stateDir, 'adapter-config');
  const roots = [
    { path: path.join(home, '.claude/skills'), agent: 'claude' },
    { path: path.join(home, '.codex/skills'), agent: 'codex' },
    { path: path.join(home, '.gemini/antigravity-cli/builtin'), agent: 'agy', readOnly: true },
    { path: path.join(home, '.gemini/antigravity-cli/plugins'), agent: 'agy', readOnly: true },
    { path: path.join(home, '.turbo-android/skills'), agent: 'all' }
  ];
  const rawSettings = readJson(settingsPath, {});
  const initialPermissionMode = PERMISSION_MODES.includes(rawSettings.permissionMode)
    ? rawSettings.permissionMode
    : rawSettings.approvalLevel === 'strict'
      ? 'manual'
      : 'auto';
  const initialApprovalLevel = ['easy', 'strict'].includes(rawSettings.approvalLevel)
    ? rawSettings.approvalLevel
    : initialPermissionMode === 'manual'
      ? 'strict'
      : 'easy';
  let initialAutoCompact = { ...DEFAULT_AUTOCOMPACT };
  try {
    if (rawSettings.autoCompact) initialAutoCompact = validateAutoCompact(rawSettings.autoCompact);
  } catch {}
  const initialAutoCompactByAgent = {};
  if (rawSettings.autoCompactByAgent && typeof rawSettings.autoCompactByAgent === 'object' && !Array.isArray(rawSettings.autoCompactByAgent)) {
    for (const [aid, val] of Object.entries(rawSettings.autoCompactByAgent)) {
      if (!AGENT_IDS.includes(aid) || !val) continue;
      try { initialAutoCompactByAgent[aid] = validateAutoCompact(val); } catch {}
    }
  }
  let initialCdpPort = DEFAULT_CDP_PORT;
  try {
    if (rawSettings.cdpPort !== undefined) {
      initialCdpPort = validateCdpPort(rawSettings.cdpPort, { allowZero: false });
    }
  } catch {}
  let settings = {
    approvalLevel: 'easy',
    permissionMode: 'auto',
    autoCompact: initialAutoCompact,
    autoCompactByAgent: initialAutoCompactByAgent,
    browserEnabled: false,
    cdpPort: initialCdpPort,
    defaultAgent: 'claude',
    defaultCwd: home,
    notifyOnDone: true,
    ...rawSettings,
    approvalLevel: initialApprovalLevel,
    permissionMode: initialPermissionMode,
    autoCompact: initialAutoCompact,
    autoCompactByAgent: initialAutoCompactByAgent,
    cdpPort: initialCdpPort
  };
  if (cdpBridge && options.cdpPort === undefined) {
    try { cdpBridge.setPort(settings.cdpPort); } catch {}
  }
  let projects = readJson(projectsPath, {});
  let agentSettings = readJson(agentPath, {});
  let agentsCache, agentsUntil = 0;
  let opencodeModelsCache = parseOpenCodeModelsOutput(MODELS.opencode.join('\n'));
  let codexModelsCache = options.codexModels
    ? parseCodexModelList(options.codexModels)
    : DEFAULT_CODEX_MODELS;
  let registrySnapshot = { servers: {} };
  let registryQueue = Promise.resolve();
  const jobs = createJobs({ spawn: options.jobSpawn || options.spawn, home });

  async function run(bin, args, config = {}) {
    if (options.runCommand) return options.runCommand(bin, args, config);
    return new Promise((resolve, reject) => {
      const child = spawnAsThanh(bin, args, { id: 'management', cwd: home }, '', options.managementSpawn, { HOME: home, NO_BROWSER: 'true', BROWSER: 'false' });
      const holder = { proc: child, stopTimer: null };
      let out = '', err = '', settled = false;
      const timer = setTimeout(() => { stopProcess(holder); finish(new Error(`${bin} timed out`)); }, config.timeout || 5000);
      function finish(error) { if (settled) return; settled = true; clearTimeout(timer); error ? reject(error) : resolve(out.trim()); }
      child.stdout?.on('data', chunk => { out += chunk; if (out.length > 2 * 1024 * 1024) { stopProcess(holder); finish(new Error('Command output too large')); } });
      child.stderr?.on('data', chunk => { err = (err + chunk).slice(-4096); });
      child.on('error', finish);
      child.on('close', code => finish(code === 0 ? null : new Error(err || `${bin} exited ${code}`)));
      child.stdin?.end(config.input || '');
    });
  }
  async function userFiles(request) {
    try {
      if (options.userFiles) return await options.userFiles(request);
      // On the Android/Linux daemon always drop privileges. Local tests running
      // as a normal Windows user use the same operations without a child.
      if (process.platform === 'win32') return await userFileOperation(request);
      return JSON.parse(await run(process.execPath, [fileURLToPath(new URL('./user-files.mjs', import.meta.url))], { input: JSON.stringify(request), timeout: 10000 }));
    } catch (err) { throw Object.assign(err, { status: 400 }); }
  }
  async function readUserJson(target, fallback = {}) {
    const text = await userFiles({ operation: 'read', target });
    return text ? JSON.parse(text) : fallback;
  }
  async function registry() {
    const value = await readUserJson(registryPath, { servers: {} });
    if (!value || typeof value.servers !== 'object' || Array.isArray(value.servers) || !value.servers) throw bad('Invalid MCP registry');
    return value;
  }
  async function saveRegistry(value) { await userFiles({ operation: 'write', target: registryPath, value: `${JSON.stringify(value, null, 2)}\n` }); }
  function mutateRegistry(update) {
    const operation = registryQueue.then(async () => {
      const value = await registry();
      const result = update(value);
      await saveRegistry(value);
      registrySnapshot = value;
      return result;
    });
    registryQueue = operation.catch(() => {});
    return operation;
  }
  const checkDirectory = target => userFiles({ operation: 'directory', target: string(target, 'path') });
  function listSessions(query = '') {
    const needle = query.toLocaleLowerCase();
    return [...sessions.values()].filter(s => {
      if (!needle || s.title.toLocaleLowerCase().includes(needle)) return true;
      // Search the persisted transcript, including text older than the SSE ring.
      try { return fs.readFileSync(path.join(sessionsDir, `${s.id}.jsonl`), 'utf8').split('\n').some(line => {
        try { const e = JSON.parse(line); return ['user_text', 'assistant_text'].includes(e.type) && String(e.text).toLocaleLowerCase().includes(needle); } catch { return false; }
      }); } catch { return false; }
    }).map(sessionSummary).sort(sortSessions);
  }
  function modelsForAgent(id) {
    if (id === 'claude') return DEFAULT_CLAUDE_MODELS.map((m) => ({ ...m, efforts: [...m.efforts] }));
    if (id === 'codex') return codexModelsCache.map((m) => ({ ...m, efforts: [...m.efforts] }));
    if (id === 'agy') return getGroupedAgyModels();
    if (id === 'opencode') return opencodeModelsCache.map((m) => ({ ...m, efforts: [...m.efforts] }));
    return [];
  }
  function modelIdsForAgent(id, richModels = modelsForAgent(id)) {
    if (id === 'agy') return getCachedAgyModels();
    return richModels.map((m) => m.id);
  }
  function findModelSpec(agent, modelId, richModels = modelsForAgent(agent)) {
    const raw = String(modelId || '').trim() || 'default';
    let found = richModels.find((m) => m.id === raw);
    if (!found && agent === 'agy') {
      const { baseId } = splitAgyModelId(raw);
      found = richModels.find((m) => m.id === baseId);
    }
    return found || null;
  }
  function defaultEffortFor(agent, modelId, richModels = modelsForAgent(agent)) {
    const saved = agentSettings[agent]?.defaultEffort;
    if (saved !== undefined) return saved;
    const spec = findModelSpec(agent, modelId || agentSettings[agent]?.defaultModel || richModels[0]?.id, richModels);
    return spec?.defaultEffort ?? '';
  }
  function validateEffortFor(agent, modelId, effort) {
    if (effort === undefined || effort === null || effort === '') return '';
    const clean = string(effort, 'effort', 50);
    const richModels = modelsForAgent(agent);
    const spec = findModelSpec(agent, modelId || agentSettings[agent]?.defaultModel || richModels[0]?.id, richModels);
    if (spec) {
      if (!spec.efforts.includes(clean)) {
        throw bad(`Unsupported effort "${clean}" for model "${modelId || spec.id}"`);
      }
      return clean;
    }
    const allowed = AGENT_EFFORTS[agent] || [];
    if (!allowed.includes(clean)) {
      throw bad(`Unsupported effort "${clean}" for agent "${agent}"`);
    }
    return clean;
  }
  function effectiveAutoCompact(s) {
    const ac = s?.autoCompact ?? settings.autoCompactByAgent?.[s?.agent] ?? settings.autoCompact ?? DEFAULT_AUTOCOMPACT;
    return {
      enabled: ac?.enabled !== false,
      percent: AUTOCOMPACT_STOPS.includes(Number(ac?.percent)) ? Number(ac.percent) : 75
    };
  }
  async function agents() {
    if (agentsCache && Date.now() < agentsUntil) return agentsCache.map(a => {
      const models = a.id === 'agy' ? getGroupedAgyModels() : modelsForAgent(a.id);
      const modelIds = modelIdsForAgent(a.id, models);
      const defaultModel = agentSettings[a.id]?.defaultModel || models[0]?.id || '';
      const defaultEffort = defaultEffortFor(a.id, defaultModel, models);
      return { ...a, models, modelIds, defaultModel, defaultEffort };
    });
    const detected = options.agents || null;
    agentsCache = await Promise.all(AGENT_IDS.map(async id => {
      let installed = false, version = null;
      if (detected) { const a = detected.find(a => a.id === id); installed = Boolean(a?.installed ?? a?.available); version = a?.version || null; }
      else { try { version = (await run(id, ['--version'])).match(/\d+\.\d+\.\d+[^\s]*/)?.[0] || null; installed = true; } catch {} }
      if (id === 'opencode' && installed) {
        try {
          const out = await run(id, ['models']);
          const found = String(out || '').split(/\r?\n/).filter(line => /^[\w.-]+\/[\w./:-]+$/.test(line.trim()));
          if (found.length) {
            const combined = [...new Set([...MODELS.opencode, ...found.map(s => s.trim())])];
            opencodeModelsCache = parseOpenCodeModelsOutput(combined.join('\n'));
          }
        } catch {}
      }
      if (id === 'codex' && options.codexModels) {
        codexModelsCache = parseCodexModelList(options.codexModels);
      }
      const models = modelsForAgent(id);
      const modelIds = modelIdsForAgent(id, models);
      const loggedIn = installed && ctx.isLoggedIn(id);
      const defaultModel = agentSettings[id]?.defaultModel || models[0]?.id || '';
      const defaultEffort = defaultEffortFor(id, defaultModel, models);
      return {
        id,
        name: NAMES[id],
        installed,
        available: installed,
        version,
        loggedIn,
        authKind: !loggedIn ? 'none' : id === 'opencode' ? 'free' : 'subscription',
        models,
        modelIds,
        defaultModel,
        defaultEffort
      };
    }));
    agentsUntil = Date.now() + 600000;
    return agentsCache;
  }
  function invalidateAgents() { agentsUntil = 0; }
  function modelFor(id) {
    const saved = agentSettings[id]?.defaultModel;
    if (saved) return saved === 'default' ? '' : saved;
    if (id === 'agy') return DEFAULT_AGY_MODEL;
    if (id === 'opencode') return opencodeModelsCache?.[0]?.id || MODELS.opencode[0] || '';
    return '';
  }
  function effortFor(id) {
    return agentSettings[id]?.defaultEffort || '';
  }
  function adapterConfig(agent, session) {
    const runtimeServers = buildRuntimeMcpServers({
      browserEnabled: Boolean(settings.browserEnabled),
      cdpBridge
    });
    const servers = mergedServers(registrySnapshot, ctx.mcpConfigPath, agent, runtimeServers);
    const native = Object.fromEntries(Object.entries(servers).map(([name, server]) => [name,
      server.url && agent === 'claude' ? { type: 'http', url: server.url } : server]));
    const file = writeAdapterConfig(generatedDir, `${agent}-${session.id}`, { mcpServers: native });
    return { servers, file };
  }
  function browserMcpSig() {
    if (!settings.browserEnabled || !cdpBridge?.running) return '';
    return cdpBridge.getConfigSignature?.() || '';
  }
  async function prepareSession() {
    // Read user configuration under the user's identity before root creates a
    // generated config. A registry symlink cannot disclose a root-only file.
    registrySnapshot = fs.existsSync(registryPath) ? await registry() : { servers: {} };
  }
  async function discoveredMcp() {
    const found = [];
    for (const [agent, relative, key] of [['claude', '.claude.json', 'mcpServers'], ['agy', '.gemini/antigravity-cli/mcp_config.json', 'mcpServers'], ['agy', '.gemini/settings.json', 'mcpServers'], ['opencode', '.config/opencode/opencode.json', 'mcp']]) {
      try {
        const config = await readUserJson(path.join(home, relative));
        for (const [name, server] of Object.entries(config[key] || {})) found.push({ name, ...server, agent, readOnly: true, source: `found in ${agent} config` });
        if (agent === 'claude') for (const [cwd, project] of Object.entries(config.projects || {})) for (const [name, server] of Object.entries(project.mcpServers || {})) found.push({ name, ...server, agent, cwd, readOnly: true, source: 'found in claude config' });
      } catch {}
    }
    try {
      const value = JSON.parse(await run('codex', ['mcp', 'list', '--json']));
      for (const entry of Array.isArray(value) ? value : []) found.push({ ...entry, agent: 'codex', readOnly: true, source: 'found in codex config' });
    } catch {}
    return found;
  }
  function startJob(kind, bin, args, config = {}) { return jobs.start(kind, bin, args, { ...config, onDone: invalidateAgents }); }
  async function handle(req, res, url) {
    const route = url.pathname, method = req.method || 'GET';
    const reply = (value, code = 200) => { sendJson(res, code, value); return true; };
    if (route === '/api/settings') {
      if (method === 'GET') return reply(settings);
      if (method === 'PATCH') {
        const body = await readBody(req), next = { ...settings };
        for (const key of Object.keys(body)) {
          if (!Object.hasOwn(next, key)) throw bad(`Unknown setting ${key}`);
          if (['browserEnabled', 'notifyOnDone'].includes(key)) next[key] = boolean(body[key], key);
          else if (key === 'cdpPort') next.cdpPort = validateCdpPort(body[key], { allowZero: false });
          else if (key === 'permissionMode') {
            if (!PERMISSION_MODES.includes(body[key])) throw bad('Invalid permissionMode');
            next.permissionMode = body[key];
            if (!Object.hasOwn(body, 'approvalLevel')) next.approvalLevel = body[key] === 'manual' ? 'strict' : 'easy';
          } else if (key === 'approvalLevel') {
            if (!['easy', 'strict'].includes(body[key])) throw bad('Invalid approvalLevel');
            next.approvalLevel = body[key];
            if (!Object.hasOwn(body, 'permissionMode')) next.permissionMode = body[key] === 'strict' ? 'manual' : 'auto';
          } else if (key === 'autoCompact') {
            next.autoCompact = validateAutoCompact(body.autoCompact, 'autoCompact');
          } else if (key === 'autoCompactByAgent') {
            if (body.autoCompactByAgent === null) {
              next.autoCompactByAgent = {};
            } else if (typeof body.autoCompactByAgent !== 'object' || Array.isArray(body.autoCompactByAgent)) {
              throw bad('Invalid autoCompactByAgent');
            } else {
              const updated = { ...(next.autoCompactByAgent || {}) };
              for (const [aid, val] of Object.entries(body.autoCompactByAgent)) {
                if (!AGENT_IDS.includes(aid)) throw bad(`Invalid agent in autoCompactByAgent: ${aid}`);
                if (val === null) delete updated[aid];
                else updated[aid] = validateAutoCompact(val, `autoCompactByAgent.${aid}`);
              }
              next.autoCompactByAgent = updated;
            }
          } else if (key === 'defaultAgent') { if (!AGENT_IDS.includes(body[key])) throw bad('Invalid defaultAgent'); next[key] = body[key]; }
          else if (key === 'defaultCwd') next[key] = await checkDirectory(body[key]);
        }
        writeJson(settingsPath, next); settings = next;
        if (cdpBridge) {
          if (Object.hasOwn(body, 'cdpPort')) {
            cdpBridge.setPort(next.cdpPort);
          }
          if (Object.hasOwn(body, 'browserEnabled')) {
            if (!next.browserEnabled && cdpBridge.running) {
              await cdpBridge.stop();
            } else if (next.browserEnabled && !cdpBridge.running) {
              await cdpBridge.start().catch(() => {});
            }
          }
        }
        return reply(settings);
      }
    }
    if (route === '/api/browser/status' && method === 'GET') {
      if (!cdpBridge) throw missing('CDP bridge unavailable');
      return reply(await cdpBridge.getStatus());
    }
    if (route === '/api/browser/start' && method === 'POST') {
      if (!cdpBridge) throw missing('CDP bridge unavailable');
      const body = await readBody(req);
      return reply(await cdpBridge.start({ socket: body.socket, pkg: body.pkg, port: body.port }));
    }
    if (route === '/api/browser/stop' && method === 'POST') {
      if (!cdpBridge) throw missing('CDP bridge unavailable');
      return reply(await cdpBridge.stop());
    }
    if (route === '/api/fs/dirs' && method === 'GET') return reply(await userFiles({ operation: 'dirs', target: url.searchParams.get('path') || home, roots: [home, '/sdcard', '/'] }));
    if (route === '/api/projects') {
      if (method === 'GET') {
        const groups = new Map();
        for (const [cwd, entry] of Object.entries(projects)) if (!entry.hidden) groups.set(cwd, { path: cwd, name: path.basename(cwd) || cwd, pinned: Boolean(entry.pinned), sessions: [] });
        for (const s of listSessions()) {
          if (projects[s.cwd]?.hidden) continue;
          if (!groups.has(s.cwd)) groups.set(s.cwd, { path: s.cwd, name: path.basename(s.cwd) || s.cwd, pinned: false, sessions: [] });
          groups.get(s.cwd).sessions.push(s);
        }
        return reply([...groups.values()].sort((a, b) => Number(b.pinned) - Number(a.pinned) || (b.sessions[0]?.updatedAt || '').localeCompare(a.sessions[0]?.updatedAt || '') || a.name.localeCompare(b.name)));
      }
      if (method === 'DELETE') {
        const cwd = path.resolve(string(url.searchParams.get('path'), 'path'));
        projects[cwd] = { ...projects[cwd], hidden: true }; writeJson(projectsPath, projects); return reply({ ok: true });
      }
      if (['POST', 'PATCH'].includes(method)) {
        const body = await readBody(req), cwd = await checkDirectory(body.path);
        projects[cwd] = { pinned: method === 'PATCH' ? boolean(body.pinned, 'pinned') : Boolean(projects[cwd]?.pinned), hidden: false };
        writeJson(projectsPath, projects); return reply({ path: cwd, name: path.basename(cwd), pinned: projects[cwd].pinned });
      }
    }
    if (route === '/api/sessions' && method === 'GET') return reply(listSessions(url.searchParams.get('query') || ''));
    const sessionMatch = route.match(/^\/api\/sessions\/([^/]+)$/);
    if (sessionMatch && ['PATCH', 'DELETE'].includes(method)) {
      const s = sessions.get(decodeURIComponent(sessionMatch[1]));
      if (!s) throw missing('Session not found');
      if (method === 'PATCH') {
        const body = await readBody(req);
        const title = body.title === undefined ? s.title : string(body.title, 'title', 200);
        const pinned = body.pinned === undefined ? Boolean(s.pinned) : boolean(body.pinned, 'pinned');
        let permissionMode = s.permissionMode ?? null;
        if (Object.hasOwn(body, 'permissionMode')) {
          if (body.permissionMode === null || body.permissionMode === '' || body.permissionMode === 'default') {
            permissionMode = null;
          } else if (PERMISSION_MODES.includes(body.permissionMode)) {
            permissionMode = body.permissionMode;
          } else {
            throw bad('Invalid permissionMode');
          }
        }
        let model = s.model || '';
        if (Object.hasOwn(body, 'model')) {
          if (body.model === null || body.model === '') {
            model = '';
          } else {
            const m = string(body.model, 'model', 200);
            model = m === 'default' ? '' : m;
          }
        }
        let effort = s.effort || '';
        if (Object.hasOwn(body, 'effort')) {
          effort = validateEffortFor(s.agent, model || 'default', body.effort);
        } else if (Object.hasOwn(body, 'model') && effort) {
          const spec = findModelSpec(s.agent, model || 'default');
          if (spec && !spec.efforts.includes(effort)) {
            effort = spec.defaultEffort || '';
          }
        }
        let autoCompact = s.autoCompact ?? null;
        if (Object.hasOwn(body, 'autoCompact')) {
          autoCompact = body.autoCompact === null ? null : validateAutoCompact(body.autoCompact, 'autoCompact');
        }
        Object.assign(s, { title, pinned, permissionMode, model, effort, autoCompact, updatedAt: new Date().toISOString() });
        ctx.saveSessionMeta(s);
        if (s.agent === 'agy' && (Object.hasOwn(body, 'permissionMode') || Object.hasOwn(body, 'model') || Object.hasOwn(body, 'effort'))) {
          await ctx.applyLiveSessionConfig?.(s);
        }
        return reply(sessionSummary(s));
      }
      ctx.stopSession(s);
      ctx.forgetSession(s);
      s.deleted = true; s.vendorSessionIds = {}; s.claudeSessionId = null;
      for (const subscriber of s.subscribers) subscriber.end();
      s.subscribers.clear();
      sessions.delete(s.id);
      fs.rmSync(path.join(sessionsDir, `${s.id}.jsonl`), { force: true });
      for (const agent of AGENT_IDS) fs.rmSync(path.join(generatedDir, `${agent}-${s.id}.json`), { force: true });
      return reply({ ok: true });
    }
    if (route === '/api/agents' && method === 'GET') return reply(await agents());
    const agentRefreshMatch = route.match(/^\/api\/agents\/([^/]+)\/models\/refresh$/);
    if (agentRefreshMatch && method === 'POST') {
      const id = decodeURIComponent(agentRefreshMatch[1]);
      if (!AGENT_IDS.includes(id)) throw missing('Agent not found');
      if (id === 'agy') resetCachedAgyModels();
      invalidateAgents();
      const list = await agents();
      return reply(list.find(a => a.id === id));
    }
    const agentMatch = route.match(/^\/api\/agents\/([^/]+)(?:\/(install|update|login))?$/);
    if (agentMatch) {
      const [, id, action] = agentMatch;
      if (!AGENT_IDS.includes(id)) throw missing('Agent not found');
      if (method === 'PATCH' && !action) {
        const body = await readBody(req);
        if (!Object.hasOwn(body, 'defaultModel') && !Object.hasOwn(body, 'defaultEffort')) {
          throw bad('Missing defaultModel or defaultEffort');
        }
        const current = agentSettings[id] || {};
        const nextModel = Object.hasOwn(body, 'defaultModel')
          ? (body.defaultModel === null || body.defaultModel === '' ? '' : string(body.defaultModel, 'defaultModel', 200))
          : (current.defaultModel || '');
        let nextEffort = current.defaultEffort;
        if (Object.hasOwn(body, 'defaultEffort')) {
          nextEffort = validateEffortFor(id, nextModel || 'default', body.defaultEffort);
        } else if (Object.hasOwn(body, 'defaultModel') && nextEffort) {
          const spec = findModelSpec(id, nextModel || 'default');
          if (spec && !spec.efforts.includes(nextEffort)) {
            nextEffort = spec.defaultEffort || '';
          }
        }
        agentSettings[id] = {
          ...(nextModel ? { defaultModel: nextModel } : {}),
          ...(nextEffort !== undefined ? { defaultEffort: nextEffort } : {})
        };
        writeJson(agentPath, agentSettings);
        invalidateAgents();
        const defaultEffort = defaultEffortFor(id, nextModel || 'default');
        return reply({ id, defaultModel: nextModel, defaultEffort });
      }
      if (method === 'POST' && ['install', 'update'].includes(action)) {
        if (id === 'agy') {
          return reply(startJob(`${id}.${action}`, 'agy', ['update']), 202);
        }
        // Update the copy the CLI actually runs from: the tablet had one install under /usr/local and
        // another under /usr, and a plain `npm -g` only updated the one that is not first on PATH.
        const args = ['install', '-g', `${PACKAGES[id]}@latest`];
        const prefix = npmPrefixFor(id);
        if (prefix) args.push('--prefix', prefix);
        return reply(startJob(`${id}.${action}`, 'npm', args, { root: true, cwd: '/' }), 202);
      }
      if (method === 'POST' && action === 'login') {
        const args = { claude: ['setup-token'], codex: ['login', '--device-auth'], agy: [], opencode: ['auth', 'login'] }[id];
        return reply(startJob(`${id}.login`, id, args, { tty: true }), 202);
      }
    }
    const jobMatch = route.match(/^\/api\/jobs\/([^/]+)(?:\/(input))?$/);
    if (jobMatch) {
      const [, id, action] = jobMatch;
      const job = jobs.jobs.get(id); if (!job) throw missing('Job not found');
      if (method === 'GET' && !action) return reply(job);
      if (method === 'DELETE' && !action) return reply(jobs.stop(id));
      if (method === 'POST' && action === 'input') {
        const body = await readBody(req);
        if (typeof body.text !== 'string' || body.text.length > 16384 || /[\r\n\0]/.test(body.text)) throw bad('Invalid job input');
        return reply(jobs.input(id, body.text));
      }
    }
    if (route === '/api/github' && method === 'GET') {
      const result = { ghInstalled: false, loggedIn: false, user: null, gitName: '', gitEmail: '' };
      await Promise.all([
        (async () => { try { await run('gh', ['--version']); result.ghInstalled = true; await run('gh', ['auth', 'status', '--hostname', 'github.com']); result.loggedIn = true; result.user = await run('gh', ['api', 'user', '--jq', '.login']); } catch {} })(),
        ...[['gitName', 'user.name'], ['gitEmail', 'user.email']].map(async ([key, config]) => { try { result[key] = await run('git', ['config', '--global', '--get', config]); } catch {} })
      ]); return reply(result);
    }
    if (route === '/api/github/login' && method === 'POST') return reply(startJob('github.login', 'gh', ['auth', 'login', '--hostname', 'github.com', '--git-protocol', 'https', '--web'], { tty: true }), 202);
    if (route === '/api/github/logout' && method === 'POST') { await run('gh', ['auth', 'logout', '--hostname', 'github.com'], { input: 'Y\n' }); return reply({ ok: true }); }
    if (route === '/api/github' && method === 'PATCH') {
      const body = await readBody(req);
      for (const key of ['gitName', 'gitEmail']) if (body[key] !== undefined) string(body[key], key, 320);
      for (const [key, config] of [['gitName', 'user.name'], ['gitEmail', 'user.email']]) if (body[key] !== undefined) await run('git', ['config', '--global', config, body[key]]);
      return reply({ ok: true });
    }
    if (route === '/api/mcp' && method === 'GET') {
      const value = await registry();
      return reply({ servers: { ...value.servers, android: { ...BUILTIN_ANDROID, enabled: true, agents: AGENT_IDS, builtin: true, readOnly: true } }, found: await discoveredMcp() });
    }
    const mcpMatch = route.match(/^\/api\/mcp\/([^/]+)(?:\/(test))?$/);
    if ((route === '/api/mcp' && method === 'POST') || mcpMatch) {
      const body = ['POST', 'PATCH'].includes(method) ? await readBody(req) : {};
      const name = mcpMatch ? decodeURIComponent(mcpMatch[1]) : body.name;
      if (name === 'android') {
        if (method === 'POST' && mcpMatch?.[2] === 'test') return reply(await testMcpServer(BUILTIN_ANDROID, { spawn: options.managementSpawn, home }));
        throw Object.assign(new Error('Built-in android server is locked'), { status: 403 });
      }
      if (method === 'POST' && mcpMatch?.[2] === 'test') {
        const value = await registry();
        if (!Object.hasOwn(value.servers, name)) throw missing('MCP server not found');
        return reply(await testMcpServer(validateServer(name, value.servers[name]), { spawn: options.managementSpawn, home }));
      }
      if (!['POST', 'PATCH', 'DELETE'].includes(method) || mcpMatch?.[2]) return false;
      return reply(await mutateRegistry(value => {
        if (mcpMatch && !Object.hasOwn(value.servers, name)) throw missing('MCP server not found');
        if (method === 'DELETE') delete value.servers[name];
        else {
          if (!mcpMatch && Object.hasOwn(value.servers, name)) throw Object.assign(new Error('MCP name already exists'), { status: 409 });
          value.servers[name] = validateServer(name, { ...(method === 'PATCH' ? value.servers[name] : {}), ...(body.server || body) });
        }
        return { ok: true, name, server: value.servers[name] };
      }));
    }
    if (route === '/api/skills' && method === 'GET') return reply(await userFiles({ operation: 'skills', roots }));
    if (route === '/api/skills' && ['PATCH', 'DELETE'].includes(method)) {
      const body = method === 'PATCH' ? await readBody(req) : {};
      return reply(await userFiles({ operation: method === 'PATCH' ? 'skill-toggle' : 'skill-delete', target: string(body.path || url.searchParams.get('path'), 'path'), roots, value: method === 'PATCH' ? boolean(body.enabled, 'enabled') : undefined }));
    }
    if (route === '/api/skills/install' && method === 'POST') {
      const body = await readBody(req), gitUrl = string(body.gitUrl, 'gitUrl');
      if (!/^(https:\/\/|ssh:\/\/|git@[\w.-]+:)/.test(gitUrl)) throw bad('Use an HTTPS or SSH git URL');
      const name = gitUrl.split('/').pop().replace(/\.git$/, '');
      if (!/^[A-Za-z0-9_-][A-Za-z0-9_.-]*$/.test(name) || name.includes('..')) throw bad('Invalid repository name');
      const destination = await userFiles({ operation: 'skill-destination', roots: [roots[0]], target: path.join(roots[0].path, name) });
      return reply(startJob('skills.install', 'git', ['clone', '--depth', '1', '--', gitUrl, destination]), 202);
    }
    if (route === '/api/plugins' && method === 'GET') {
      const results = await Promise.all(['claude', 'codex'].map(async agent => {
        try {
          const raw = await run(agent, ['plugin', 'list', '--json']);
          let marketplaces = [];
          try { marketplaces = JSON.parse(await run(agent, ['plugin', 'marketplace', 'list', '--json'])); } catch {}
          return { agent, plugins: JSON.parse(raw), marketplaces };
        } catch (err) { return { agent, plugins: [], marketplaces: [], error: err.message }; }
      })); return reply(results);
    }
    const pluginMatch = route.match(/^\/api\/plugins\/(install|enable|disable|uninstall)$/);
    if (pluginMatch && method === 'POST') {
      const body = await readBody(req), agent = body.agent || 'claude';
      if (!['claude', 'codex'].includes(agent)) throw bad('Unsupported plugin agent');
      const name = string(body.name || body.plugin, 'plugin', 300);
      if (name.startsWith('-')) throw bad('Invalid plugin name');
      let action = pluginMatch[1];
      // CLI versions differ: verify supported subcommands before starting a job.
      const help = await run(agent, ['plugin', '--help']);
      if (action === 'install' && agent === 'codex' && !/\binstall\s+</.test(help) && /\badd\b/.test(help)) action = 'add';
      if (action === 'uninstall' && agent === 'codex' && !/\buninstall\b/.test(help)) action = 'remove';
      if (!new RegExp(`\\b${action}\\b`).test(help)) throw Object.assign(new Error(`${agent} plugin ${action} is not supported by the installed CLI`), { status: 422 });
      return reply(startJob(`plugins.${action}`, agent, ['plugin', action, name]), 202);
    }
    return false;
  }
  return { handle, listSessions, checkDirectory, modelFor, effortFor, validateEffortFor, validateAutoCompact, effectiveAutoCompact, adapterConfig, browserMcpSig, prepareSession, run, jobs,
    get projectRoots() { return [...new Set([settings.defaultCwd, ...Object.entries(projects).filter(([, value]) => !value.hidden).map(([cwd]) => cwd), ...[...sessions.values()].map(s => s.cwd)])]; },
    get settings() { return settings; }, shutdown() { jobs.shutdown(); cdpBridge?.stop?.({ silent: true }).catch?.(() => {}); } };
}
