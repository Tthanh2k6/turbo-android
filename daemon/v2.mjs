import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnAsThanh, stopProcess, THANH_HOME, findBinaryInPath } from './adapters/base.mjs';
import { getCachedAgyModels } from './adapters/agy.mjs';
import { PERMISSION_MODES } from './agent-policy.mjs';
import { createJobs } from './jobs.mjs';
import { userFileOperation } from './user-files.mjs';
import { AGENT_IDS, BUILTIN_ANDROID, validateServer, mergedServers, writeAdapterConfig, testMcpServer } from './mcp-registry.mjs';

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
const bad = message => Object.assign(new Error(message), { status: 400 });
const missing = message => Object.assign(new Error(message), { status: 404 });
function string(value, label, max = 4096) {
  if (typeof value !== 'string' || !value.trim() || value.length > max || /[\0\r\n]/.test(value)) throw bad(`Invalid ${label}`);
  return value;
}
function boolean(value, label) { if (typeof value !== 'boolean') throw bad(`${label} must be boolean`); return value; }
function readJson(file, fallback) { try { return JSON.parse(fs.readFileSync(file, 'utf8')); } catch (err) { if (err.code === 'ENOENT') return fallback; throw err; } }
function writeJson(file, value) {
  fs.mkdirSync(path.dirname(file), { recursive: true, mode: 0o700 });
  const temp = `${file}.${process.pid}.tmp`;
  fs.writeFileSync(temp, `${JSON.stringify(value, null, 2)}\n`, { mode: 0o600 });
  fs.renameSync(temp, file);
}
export function sessionSummary(s) {
  return { id: s.id, agent: s.agent, title: s.title, cwd: s.cwd, model: s.model || '',
    permissionMode: s.permissionMode ?? null, state: s.state,
    pinned: Boolean(s.pinned), createdAt: s.createdAt, updatedAt: s.updatedAt || s.createdAt, messageCount: s.messageCount || 0 };
}
export const sortSessions = (a, b) => Number(b.pinned) - Number(a.pinned) || b.updatedAt.localeCompare(a.updatedAt) || a.id.localeCompare(b.id);

export function createV2(ctx) {
  const { options, sessions, sessionsDir, readBody, sendJson } = ctx;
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
  let settings = {
    approvalLevel: 'easy',
    permissionMode: 'auto',
    browserEnabled: false,
    defaultAgent: 'claude',
    defaultCwd: home,
    notifyOnDone: true,
    ...rawSettings,
    approvalLevel: initialApprovalLevel,
    permissionMode: initialPermissionMode
  };
  let projects = readJson(projectsPath, {});
  let agentSettings = readJson(agentPath, {});
  let agentsCache, agentsUntil = 0;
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
  async function agents() {
    if (agentsCache && Date.now() < agentsUntil) return agentsCache.map(a => {
      const models = a.id === 'agy' ? getCachedAgyModels() : a.models;
      return { ...a, models, defaultModel: agentSettings[a.id]?.defaultModel || models[0] || '' };
    });
    const detected = options.agents || null;
    agentsCache = await Promise.all(AGENT_IDS.map(async id => {
      let installed = false, version = null;
      if (detected) { const a = detected.find(a => a.id === id); installed = Boolean(a?.installed ?? a?.available); version = a?.version || null; }
      else { try { version = (await run(id, ['--version'])).match(/\d+\.\d+\.\d+[^\s]*/)?.[0] || null; installed = true; } catch {} }
      let models = id === 'agy' ? getCachedAgyModels() : MODELS[id];
      if (id === 'opencode' && installed) {
        try { const found = (await run(id, ['models'])).split(/\r?\n/).filter(line => /^[\w.-]+\/[\w./:-]+$/.test(line)); if (found.length) models = [...new Set([...MODELS[id], ...found])]; } catch {}
      }
      const loggedIn = installed && ctx.isLoggedIn(id);
      return { id, name: NAMES[id], installed, available: installed, version, loggedIn, authKind: !loggedIn ? 'none' : id === 'opencode' ? 'free' : 'subscription', models, defaultModel: agentSettings[id]?.defaultModel || models[0] || '' };
    }));
    agentsUntil = Date.now() + 600000;
    return agentsCache;
  }
  function invalidateAgents() { agentsUntil = 0; }
  function modelFor(id) { const list = id === 'agy' ? getCachedAgyModels() : MODELS[id]; const m = agentSettings[id]?.defaultModel || list?.[0] || ''; return m === 'default' ? '' : m; }
  function adapterConfig(agent, session) {
    const servers = mergedServers(registrySnapshot, ctx.mcpConfigPath, agent);
    const native = Object.fromEntries(Object.entries(servers).map(([name, server]) => [name,
      server.url && agent === 'claude' ? { type: 'http', url: server.url } : server]));
    const file = writeAdapterConfig(generatedDir, `${agent}-${session.id}`, { mcpServers: native });
    return { servers, file };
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
          else if (key === 'permissionMode') {
            if (!PERMISSION_MODES.includes(body[key])) throw bad('Invalid permissionMode');
            next.permissionMode = body[key];
            if (!Object.hasOwn(body, 'approvalLevel')) next.approvalLevel = body[key] === 'manual' ? 'strict' : 'easy';
          } else if (key === 'approvalLevel') {
            if (!['easy', 'strict'].includes(body[key])) throw bad('Invalid approvalLevel');
            next.approvalLevel = body[key];
            if (!Object.hasOwn(body, 'permissionMode')) next.permissionMode = body[key] === 'strict' ? 'manual' : 'auto';
          } else if (key === 'defaultAgent') { if (!AGENT_IDS.includes(body[key])) throw bad('Invalid defaultAgent'); next[key] = body[key]; }
          else if (key === 'defaultCwd') next[key] = await checkDirectory(body[key]);
        }
        writeJson(settingsPath, next); settings = next; return reply(settings);
      }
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
        Object.assign(s, { title, pinned, permissionMode, updatedAt: new Date().toISOString() });
        ctx.saveSessionMeta(s); return reply(sessionSummary(s));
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
    const agentMatch = route.match(/^\/api\/agents\/([^/]+)(?:\/(install|update|login))?$/);
    if (agentMatch) {
      const [, id, action] = agentMatch;
      if (!AGENT_IDS.includes(id)) throw missing('Agent not found');
      if (method === 'PATCH' && !action) {
        const body = await readBody(req);
        agentSettings[id] = { defaultModel: string(body.defaultModel, 'defaultModel', 200) };
        writeJson(agentPath, agentSettings); invalidateAgents(); return reply({ id, ...agentSettings[id] });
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
  return { handle, listSessions, checkDirectory, modelFor, adapterConfig, prepareSession, run, jobs,
    get projectRoots() { return [...new Set([settings.defaultCwd, ...Object.entries(projects).filter(([, value]) => !value.hidden).map(([cwd]) => cwd), ...[...sessions.values()].map(s => s.cwd)])]; },
    get settings() { return settings; }, shutdown: jobs.shutdown };
}
