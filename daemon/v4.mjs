import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnAsThanh, stopProcess, THANH_HOME, THANH_UID } from './adapters/base.mjs';
import { AGENT_IDS } from './mcp-registry.mjs';
import { assertKnownRoot, fail, relativePath, projectRoot, confined, readRegular, utf8 } from './v3-files.mjs';
import { gitRepo } from './v3-git.mjs';

const self = fileURLToPath(import.meta.url);
const COMMAND_AGENTS = [...new Set([...AGENT_IDS, 'gemini'])];
export const MAX_ATTACHMENT_BYTES = 20 * 1024 * 1024;
const COMMAND_LIMIT = 256 * 1024;
const EVENT_RING_LIMIT = 500;

function bool(value, fallback = false) {
  if (value === undefined || value === null) return fallback;
  if (value === true || value === 'true') return true;
  if (value === false || value === 'false') return false;
  throw fail('Expected true or false');
}

export function validateAttachmentName(name) {
  if (typeof name !== 'string' || !name.trim() || name.length > 255 || /[\0\r\n\\/]/.test(name)) {
    throw fail('Invalid attachment name');
  }
  const trimmed = name.trim();
  if (trimmed === '.' || trimmed === '..' || trimmed.includes('..') || path.isAbsolute(trimmed) || path.win32.isAbsolute(trimmed)) {
    throw fail('Attachment name must not contain traversal or path separators');
  }
  const safe = trimmed.replace(/[^A-Za-z0-9._-]+/g, '_').replace(/^[._-]+|[._-]+$/g, '');
  if (!safe || safe.includes('..')) throw fail('Invalid attachment name');
  return safe;
}

function decodeBase64Attachment(dataBase64) {
  if (typeof dataBase64 !== 'string') throw fail('dataBase64 is required');
  const stripped = dataBase64.replace(/^data:[^;]+;base64,/i, '').replace(/\s+/g, '');
  if (stripped.length % 4 !== 0 || !/^[A-Za-z0-9+/_-]*={0,2}$/.test(stripped)) {
    throw fail('Invalid base64 payload');
  }
  const estimated = Math.floor((stripped.length * 3) / 4);
  if (estimated > MAX_ATTACHMENT_BYTES + 4) throw fail('Attachment exceeds 20 MB', 413);
  const bytes = Buffer.from(stripped, 'base64');
  if (bytes.length > MAX_ATTACHMENT_BYTES) throw fail('Attachment exceeds 20 MB', 413);
  return bytes;
}

function formatUploadTimestamp(now = new Date()) {
  return now.toISOString().replace(/[-:]/g, '').replace(/\.\d+Z$/, '').replace('T', '-');
}

export function parseFrontMatter(text) {
  const front = String(text || '').match(/^---\r?\n([\s\S]*?)\r?\n---(?:\r?\n|$)/u)?.[1] || '';
  const field = key => {
    const match = front.match(new RegExp(`^${key}:[ \\t]*(.*)(?:\\r?\\n((?:[ \\t]+[^\\r\\n]*(?:\\r?\\n|$))*))?`, 'm'));
    if (!match) return '';
    if (/^[>|][-+]?$/.test(match[1])) {
      return (match[2] || '').trim().split(/\r?\n/).map(line => line.trim()).join(match[1].startsWith('>') ? ' ' : '\n');
    }
    return match[1].trim().replace(/^["']|["']$/g, '');
  };
  return { name: field('name'), description: field('description') };
}

export function builtInCommands(agent = 'claude') {
  const list = [
    { name: 'clear', description: 'Tạo phiên trò chuyện mới', builtin: true, source: 'builtin' },
    { name: 'model', description: 'Chọn hoặc đổi model', builtin: true, source: 'builtin' }
  ];
  if (agent === 'claude') {
    list.push({ name: 'compact', description: 'Thu gọn ngữ cảnh hội thoại Claude Code', builtin: true, source: 'builtin' });
  }
  list.push({ name: 'status', description: 'Xem trạng thái phiên và kết nối daemon', builtin: true, source: 'builtin' });
  return list;
}

async function readCommandsDir(baseRoot, source) {
  let commandsDir;
  try {
    const dotClaude = await confined(baseRoot, '.claude');
    if (!(await fs.lstat(dotClaude)).isDirectory()) return [];
    commandsDir = await confined(baseRoot, '.claude/commands');
    if (!(await fs.lstat(commandsDir)).isDirectory()) return [];
  } catch (err) {
    if (err.code === 'ENOENT') return [];
    throw err;
  }
  let entries;
  try {
    entries = await fs.readdir(commandsDir, { withFileTypes: true });
  } catch (err) {
    if (err.code === 'ENOENT') return [];
    throw err;
  }
  entries.sort((a, b) => a.name.localeCompare(b.name));
  const out = [];
  for (const entry of entries) {
    if (entry.isSymbolicLink() || !entry.isFile() || entry.name.startsWith('.') || !entry.name.toLowerCase().endsWith('.md')) continue;
    try {
      const target = await confined(baseRoot, `.claude/commands/${entry.name}`);
      const { bytes } = await readRegular(target, COMMAND_LIMIT);
      const text = utf8(bytes);
      if (text === null) continue;
      const fm = parseFrontMatter(text);
      const fallbackName = entry.name.slice(0, -3).trim();
      const rawName = (fm.name || fallbackName).replace(/^\/+/, '').trim();
      if (!rawName || /[\0\r\n]/.test(rawName)) continue;
      out.push({ name: rawName, description: fm.description || '', builtin: false, source });
    } catch { /* Skip unreadable or oversized command files. */ }
  }
  return out;
}

export async function operation(request) {
  if (request.kind === 'attachment') {
    const safeName = validateAttachmentName(request.name);
    const mime = typeof request.mime === 'string' && request.mime.trim() && request.mime.length <= 200 && !/[\0\r\n]/.test(request.mime)
      ? request.mime.trim()
      : 'application/octet-stream';
    const bytes = decodeBase64Attachment(request.dataBase64);
    const root = await projectRoot(request.cwd);
    const uploadsDir = await confined(root, '.turbo-uploads', { missing: true });
    await fs.mkdir(uploadsDir, { recursive: true });
    const dirStat = await fs.lstat(uploadsDir);
    if (dirStat.isSymbolicLink() || !dirStat.isDirectory()) throw fail('Symlink paths are forbidden', 403);
    const stamp = formatUploadTimestamp();
    for (let attempt = 0; attempt < 100; attempt++) {
      const fileName = attempt === 0 ? `${stamp}-${safeName}` : `${stamp}-${attempt}-${safeName}`;
      const rel = `.turbo-uploads/${fileName}`;
      const target = await confined(root, rel, { missing: true });
      try {
        await fs.writeFile(target, bytes, { flag: 'wx', mode: 0o600 });
        return { path: rel, name: safeName, mime, size: bytes.length };
      } catch (err) {
        if (err.code !== 'EEXIST') throw err;
      }
    }
    throw fail('Could not allocate unique upload path', 409);
  }
  if (request.kind === 'commands') {
    const agent = request.agent || 'claude';
    if (!COMMAND_AGENTS.includes(agent)) throw fail('Unsupported agent');
    const merged = new Map();
    for (const cmd of builtInCommands(agent)) merged.set(cmd.name.toLowerCase(), cmd);
    let homeRoot = null;
    if (request.home) {
      try { homeRoot = await projectRoot(request.home); } catch (err) { if (err.status === 403) throw err; }
    }
    let cwdRoot = null;
    if (request.root) {
      try {
        const base = await projectRoot(request.root);
        const target = await confined(base, request.cwd || '');
        if (!(await fs.stat(target)).isDirectory()) throw fail('cwd must be a directory');
        cwdRoot = await projectRoot(target);
      } catch (err) {
        if (request.explicitCwd || err.status === 403) throw err;
      }
    }
    const custom = [];
    if (homeRoot) custom.push(...await readCommandsDir(homeRoot, 'user'));
    if (cwdRoot && cwdRoot !== homeRoot) custom.push(...await readCommandsDir(cwdRoot, 'project'));
    const byCustomName = new Map();
    for (const cmd of custom) {
      const key = cmd.name.toLowerCase();
      if (merged.has(key)) continue;
      byCustomName.set(key, cmd);
    }
    return { commands: [...merged.values(), ...byCustomName.values()] };
  }
  if (request.kind === 'repo') {
    return { repo: await gitRepo(request.root, request.repo) };
  }
  throw fail('Unknown v4 worker operation');
}

export const v4Operation = operation;

function kindForLegacyCommand(cmd) {
  if (cmd.builtin || cmd.source === 'builtin') return 'app';
  if (cmd.source === 'project') return 'project';
  if (cmd.source === 'user') return 'user';
  return 'agent';
}

export function mergeSessionCommands(baseCommands = [], session = null, agentId = '') {
  const byName = new Map();
  for (const cmd of Array.isArray(baseCommands) ? baseCommands : []) {
    if (!cmd || typeof cmd !== 'object' || !cmd.name) continue;
    const key = String(cmd.name).toLowerCase();
    byName.set(key, {
      ...cmd,
      kind: cmd.kind || kindForLegacyCommand(cmd)
    });
  }

  const effectiveAgent = (agentId || session?.agent || '').trim().toLowerCase();
  const addItem = (nameRaw, { description = '', kind = 'agent', source = effectiveAgent, terminalOnly = false } = {}) => {
    const name = String(nameRaw || '').replace(/^\/+/, '').trim();
    if (!name || /[\0\r\n]/.test(name)) return;
    const key = name.toLowerCase();
    if (byName.has(key)) return;
    const entry = {
      name,
      description: String(description || ''),
      builtin: false,
      kind,
      source: source || effectiveAgent
    };
    if (terminalOnly) entry.terminalOnly = true;
    byName.set(key, entry);
  };

  let agents;

  if (session?.claudeInit && typeof session.claudeInit === 'object') {
    const terminalSet = new Set(
      (Array.isArray(session.claudeInit.terminalSlashCommands) ? session.claudeInit.terminalSlashCommands : [])
        .map((c) => String(c || '').replace(/^\/+/, '').trim().toLowerCase())
        .filter(Boolean)
    );
    // Process skills first so entries present in both skills and slash_commands keep kind='skill'.
    for (const sk of Array.isArray(session.claudeInit.skills) ? session.claudeInit.skills : []) {
      const name = typeof sk === 'string' ? sk : sk?.name;
      const description = typeof sk === 'object' && sk ? sk.description : '';
      const key = String(name || '').replace(/^\/+/, '').trim().toLowerCase();
      addItem(name, { description, kind: 'skill', source: effectiveAgent || 'claude', terminalOnly: terminalSet.has(key) });
    }
    for (const sc of Array.isArray(session.claudeInit.slashCommands) ? session.claudeInit.slashCommands : []) {
      const name = typeof sc === 'string' ? sc : sc?.name;
      const description = typeof sc === 'object' && sc ? sc.description : '';
      const key = String(name || '').replace(/^\/+/, '').trim().toLowerCase();
      addItem(name, { description, kind: 'agent', source: effectiveAgent || 'claude', terminalOnly: terminalSet.has(key) });
    }
    if (Array.isArray(session.claudeInit.agents) && session.claudeInit.agents.length > 0) {
      agents = [...session.claudeInit.agents];
    }
  }

  if (Array.isArray(session?.availableCommands)) {
    for (const item of session.availableCommands) {
      const name = typeof item === 'string' ? item : (item?.name || item?.command || item?.id || '');
      const description = typeof item === 'object' && item ? (item.description || '') : '';
      const rawKind = typeof item === 'object' && item ? String(item.kind || item.type || '').toLowerCase() : '';
      const kind = rawKind === 'skill' ? 'skill' : 'agent';
      addItem(name, { description, kind, source: effectiveAgent || 'agy' });
    }
  }

  if (Array.isArray(session?.opencodeCommands)) {
    for (const item of session.opencodeCommands) {
      const name = typeof item === 'string' ? item : (item?.name || item?.command || '');
      const description = typeof item === 'object' && item ? (item.description || '') : '';
      const ocSource = typeof item === 'object' && item ? String(item.source || '').toLowerCase() : '';
      const kind = ocSource === 'skill' ? 'skill' : 'agent';
      addItem(name, { description, kind, source: effectiveAgent || 'opencode' });
    }
  }

  return {
    commands: [...byName.values()],
    ...(agents ? { agents } : {})
  };
}

function normalizePrChecks(raw) {
  if (Array.isArray(raw?.checks)) return raw.checks;
  if (Array.isArray(raw?.statusCheckRollup)) return raw.statusCheckRollup;
  if (Array.isArray(raw?.statusCheckRollup?.contexts)) return raw.statusCheckRollup.contexts;
  if (Array.isArray(raw?.statusCheckRollup?.nodes)) return raw.statusCheckRollup.nodes;
  return [];
}

export function createV4({ options = {}, v2, sessions, readBody, sendJson, getAdapter }) {
  const home = options.home || THANH_HOME;
  const pending = new Set();
  const subscribers = new Set();
  const events = [];
  let nextSeq = 1;

  async function call(request) {
    try {
      if (options.v4Operation) return await options.v4Operation(request);
      if (process.platform === 'win32' && !options.managementSpawn) return await operation(request);
      return await new Promise((resolve, reject) => {
        const child = spawnAsThanh(process.execPath, [self], { id: 'v4', cwd: home }, '', options.managementSpawn, { HOME: home });
        const holder = { proc: child, stopTimer: null }; pending.add(holder);
        let output = '', error = '', settled = false;
        const finish = (err, value) => {
          if (settled) return;
          settled = true; clearTimeout(timer); pending.delete(holder);
          err ? reject(err) : resolve(value);
        };
        const timer = setTimeout(() => { stopProcess(holder); finish(fail('Operation timed out', 504)); }, 60000);
        child.stdout.on('data', data => {
          output += data;
          if (output.length > 48 * 1024 * 1024) { stopProcess(holder); finish(fail('Output too large', 413)); }
        });
        child.stderr.on('data', data => { error = (error + data).slice(-4096); });
        child.on('error', finish); child.stdin.on('error', finish);
        child.on('close', code => {
          if (code) return finish(fail(error || 'Worker failed', 400));
          try {
            const result = JSON.parse(output);
            finish(result.error ? fail(result.error, result.status) : null, result.value);
          } catch (err) { finish(err); }
        });
        child.stdin.end(JSON.stringify(request));
      });
    } catch (err) {
      if (!err.status) err.status = { ENOENT: 404, EEXIST: 409, EACCES: 403, EPERM: 403 }[err.code] || 400;
      throw err;
    }
  }

  function runGh(repo, args) {
    return new Promise((resolve, reject) => {
      const spawnImpl = options.ghSpawn || options.managementSpawn || options.spawn;
      const child = spawnAsThanh('gh', args, { id: 'gh', cwd: repo }, '', spawnImpl, {
        HOME: home,
        NO_BROWSER: 'true',
        BROWSER: 'false',
        GH_PROMPT_DISABLED: '1',
        NO_COLOR: '1'
      });
      const holder = { proc: child, stopTimer: null }; pending.add(holder);
      const chunks = [];
      let size = 0, stderr = '', settled = false;
      const cap = 4 * 1024 * 1024;
      const finish = (err, value) => {
        if (settled) return;
        settled = true; clearTimeout(timer); pending.delete(holder);
        err ? reject(err) : resolve(value);
      };
      const timer = setTimeout(() => { stopProcess(holder); finish(fail('GitHub CLI timed out', 504)); }, 20000);
      child.stdout?.on('data', data => {
        const buf = Buffer.from(data);
        size += buf.length;
        if (size > cap) { stopProcess(holder); finish(fail('GitHub CLI output too large', 413)); return; }
        chunks.push(buf);
      });
      child.stderr?.on('data', data => { stderr = (stderr + data.toString('utf8')).slice(-4096); });
      child.on('error', err => finish(fail(err.message || 'Failed to run gh', 422)));
      child.stdin?.on('error', () => {});
      child.stdin?.end();
      child.on('close', code => {
        if (code) return finish(fail(stderr.trim() || `gh exited ${code}`, 422));
        const text = Buffer.concat(chunks).toString('utf8').trim();
        if (!text) return finish(null, null);
        try { finish(null, JSON.parse(text)); }
        catch { finish(fail('Invalid JSON output from gh', 502)); }
      });
    });
  }

  function scope(values, field) {
    let root = values.root;
    let value = field ? values[field] : undefined;
    if (root === undefined || root === null || root === '') {
      root = v2.settings.defaultCwd;
      if (typeof value === 'string' && path.isAbsolute(value)) {
        const known = v2.projectRoots
          .filter(candidate => value === candidate || value.startsWith(candidate + path.sep) || value.startsWith(candidate + '/'))
          .sort((a, b) => b.length - a.length);
        if (!known.length) throw fail('Absolute repo/cwd must belong to a known project', 403);
        root = known[0];
      }
    }
    if (typeof root !== 'string' || !path.isAbsolute(root) || root.split(/[\\/]/).includes('..')) {
      throw fail('root must be an absolute project directory');
    }
    assertKnownRoot(root, v2.projectRoots);
    if (field && typeof value === 'string' && path.isAbsolute(value)) {
      if (value.split(/[\\/]/).includes('..')) throw fail('Traversal is forbidden');
      value = path.relative(root, value).split(path.sep).join('/');
    }
    return { root, ...(field ? { [field]: relativePath(value ?? '') } : {}) };
  }

  function withAttachments(body = {}) {
    const base = String(body.text ?? '').trim();
    if (body.attachments === undefined || body.attachments === null) return base;
    if (!Array.isArray(body.attachments)) throw fail('attachments must be an array');
    if (body.attachments.length > 100) throw fail('Too many attachments');
    const lines = body.attachments.map(item => `@${relativePath(item, false)}`);
    return [base, ...lines].filter(Boolean).join('\n');
  }

  function emitGlobal(event) {
    const record = { seq: nextSeq++, ...event };
    events.push(record);
    while (events.length > EVENT_RING_LIMIT) events.shift();
    const chunk = `id: ${record.seq}\ndata: ${JSON.stringify(record)}\n\n`;
    for (const res of subscribers) {
      try {
        if (!res.write(chunk)) { res.destroy(); subscribers.delete(res); }
      } catch {
        subscribers.delete(res);
      }
    }
    return record;
  }

  function notify(session, event) {
    if (!session || session.deleted || !event || typeof event !== 'object') return;
    if (event.type === 'status' && event.state) {
      emitGlobal({ type: 'session_state', id: session.id, state: String(event.state), title: String(session.title || '') });
    } else if (event.type === 'session_state') {
      emitGlobal({ type: 'session_state', id: String(event.id || session.id), state: String(event.state || session.state || 'idle'), title: String(event.title || session.title || '') });
    } else if (event.type === 'approval_request' || event.type === 'approval') {
      emitGlobal({ type: 'approval', id: String(event.approvalId || event.id || ''), sessionId: session.id, summary: String(event.summary || '') });
    } else if (event.type === 'result' || event.type === 'turn_done') {
      emitGlobal({
        type: 'turn_done',
        sessionId: session.id,
        title: String(event.title || session.title || ''),
        costUsd: Number(event.costUsd ?? 0),
        durationMs: Number(event.durationMs ?? 0)
      });
    } else if (event.type === 'error') {
      emitGlobal({ type: 'error', sessionId: session.id, message: String(event.message || '') });
    }
  }

  function streamEvents(req, res, sinceParam) {
    const raw = sinceParam ?? req.headers['last-event-id'] ?? 0;
    const since = Number(raw);
    if (!Number.isSafeInteger(since) || since < 0) throw fail('Invalid since cursor');
    res.writeHead(200, {
      'Content-Type': 'text/event-stream; charset=utf-8',
      'Cache-Control': 'no-store',
      Connection: 'keep-alive',
      'X-Accel-Buffering': 'no'
    });
    res.write(': events\n\n');
    for (const record of events) {
      if (record.seq > since) res.write(`id: ${record.seq}\ndata: ${JSON.stringify(record)}\n\n`);
    }
    subscribers.add(res);
    const timer = setInterval(() => {
      try {
        if (!res.write(': heartbeat\n\n')) { clearInterval(timer); subscribers.delete(res); res.destroy(); }
      } catch {
        clearInterval(timer);
        subscribers.delete(res);
      }
    }, 15000);
    timer.unref?.();
    const cleanup = () => { clearInterval(timer); subscribers.delete(res); };
    req.on('close', cleanup);
    res.on('close', cleanup);
  }

  async function handle(req, res, url) {
    const route = url.pathname, method = req.method || 'GET';
    const reply = (value, code = 200) => { sendJson(res, code, value); return true; };
    const query = Object.fromEntries(url.searchParams);

    const attachMatch = route.match(/^\/api\/sessions\/([^/]+)\/attachments$/);
    if (attachMatch) {
      if (method !== 'POST') return false;
      const sessionId = decodeURIComponent(attachMatch[1]);
      const session = sessions.get(sessionId);
      if (!session || session.deleted) throw fail('Session not found', 404);
      const body = await readBody(req, 30 * 1024 * 1024);
      validateAttachmentName(body.name);
      if (body.mime !== undefined && body.mime !== null && (typeof body.mime !== 'string' || body.mime.length > 200 || /[\0\r\n]/.test(body.mime))) {
        throw fail('Invalid attachment mime');
      }
      const bytes = decodeBase64Attachment(body.dataBase64);
      const saved = await call({
        kind: 'attachment',
        cwd: session.cwd,
        name: body.name.trim(),
        mime: typeof body.mime === 'string' && body.mime.trim() ? body.mime.trim() : 'application/octet-stream',
        dataBase64: bytes.toString('base64')
      });
      return reply(saved, 200);
    }

    if (route === '/api/commands') {
      if (method !== 'GET') return false;
      const sessionId = typeof query.session === 'string' ? query.session.trim() : '';
      let session = null;
      if (sessionId) {
        session = sessions.get(sessionId);
        if (!session || session.deleted) throw fail('Session not found', 404);
      }
      const agent = (query.agent || session?.agent || v2.settings.defaultAgent || 'claude').trim().toLowerCase();
      if (!COMMAND_AGENTS.includes(agent)) throw fail('Unsupported agent');
      const explicitCwd = Boolean((query.cwd !== undefined && query.cwd !== '') || (query.root !== undefined && query.root !== ''));
      const scoped = (!explicitCwd && session?.cwd)
        ? { root: session.cwd, cwd: '' }
        : scope(query, 'cwd');
      const base = await call({
        kind: 'commands',
        agent,
        home,
        root: scoped.root,
        cwd: scoped.cwd,
        explicitCwd
      });
      if (!session) return reply(base);
      const adapter = getAdapter?.(session.agent);
      if (adapter?.fetchCommands && !Array.isArray(session.opencodeCommands)) {
        await adapter.fetchCommands(session);
      }
      return reply(mergeSessionCommands(base.commands, session, session.agent));
    }

    if (route === '/api/events') {
      if (method !== 'GET') return false;
      streamEvents(req, res, query.since);
      return true;
    }

    if (route === '/api/github/prs') {
      if (method !== 'GET') return false;
      const scoped = scope(query, 'repo');
      const { repo } = await call({ kind: 'repo', root: scoped.root, repo: scoped.repo });
      const raw = await runGh(repo, [
        'pr', 'list', '--json',
        'number,title,headRefName,state,isDraft,url,updatedAt,statusCheckRollup'
      ]);
      const list = (Array.isArray(raw) ? raw : []).map(item => ({
        number: Number(item.number),
        title: String(item.title ?? ''),
        headRefName: String(item.headRefName ?? ''),
        state: String(item.state ?? 'OPEN'),
        isDraft: Boolean(item.isDraft),
        url: String(item.url ?? ''),
        updatedAt: String(item.updatedAt ?? ''),
        statusCheckRollup: item.statusCheckRollup ?? []
      }));
      return reply({ prs: list });
    }

    if (route === '/api/github/pr') {
      if (method === 'GET') {
        const number = Number(query.number);
        if (!Number.isInteger(number) || number <= 0) throw fail('number must be a positive integer');
        const scoped = scope(query, 'repo');
        const { repo } = await call({ kind: 'repo', root: scoped.root, repo: scoped.repo });
        const raw = (await runGh(repo, [
          'pr', 'view', String(number), '--json',
          'number,title,body,headRefName,baseRefName,state,isDraft,url,updatedAt,author,reviews,comments,statusCheckRollup,files'
        ])) || {};
        const checks = normalizePrChecks(raw);
        return reply({
          number: Number(raw.number ?? number),
          title: String(raw.title ?? ''),
          body: String(raw.body ?? ''),
          headRefName: String(raw.headRefName ?? ''),
          baseRefName: String(raw.baseRefName ?? ''),
          state: String(raw.state ?? 'OPEN'),
          isDraft: Boolean(raw.isDraft),
          url: String(raw.url ?? ''),
          updatedAt: String(raw.updatedAt ?? ''),
          author: raw.author ?? null,
          reviews: Array.isArray(raw.reviews) ? raw.reviews : [],
          comments: Array.isArray(raw.comments) ? raw.comments : [],
          checks,
          statusCheckRollup: raw.statusCheckRollup ?? checks,
          files: Array.isArray(raw.files) ? raw.files : []
        });
      }
      if (method === 'POST') {
        const values = { ...query, ...await readBody(req) };
        const scoped = scope(values, 'repo');
        if (typeof values.title !== 'string' || !values.title.trim() || values.title.length > 500 || /[\0\r\n]/.test(values.title)) {
          throw fail('Invalid PR title');
        }
        const bodyText = values.body === undefined || values.body === null ? '' : values.body;
        if (typeof bodyText !== 'string' || bodyText.length > 65536 || bodyText.includes('\0')) {
          throw fail('Invalid PR body');
        }
        const base = values.base === undefined || values.base === null ? '' : values.base;
        if (typeof base !== 'string' || base.length > 200 || base.startsWith('-') || /[\0\r\n]/.test(base)) {
          throw fail('Invalid base branch');
        }
        const draft = bool(values.draft, false);
        const { repo } = await call({ kind: 'repo', root: scoped.root, repo: scoped.repo });
        const args = ['pr', 'create', '--title', values.title.trim(), '--body', bodyText];
        if (base.trim()) args.push('--base', base.trim());
        if (draft) args.push('--draft');
        return reply(v2.jobs.start('github.pr.create', 'gh', args, { cwd: repo }), 202);
      }
      return false;
    }

    if (route === '/api/github/pr/checkout') {
      if (method !== 'POST') return false;
      const values = { ...query, ...await readBody(req) };
      const number = Number(values.number);
      if (!Number.isInteger(number) || number <= 0) throw fail('number must be a positive integer');
      const scoped = scope(values, 'repo');
      const { repo } = await call({ kind: 'repo', root: scoped.root, repo: scoped.repo });
      return reply(v2.jobs.start('github.pr.checkout', 'gh', ['pr', 'checkout', String(number)], { cwd: repo }), 202);
    }

    return false;
  }

  return {
    handle,
    withAttachments,
    notify,
    emitGlobal,
    shutdown() {
      for (const res of subscribers) { try { res.end(); } catch {} }
      subscribers.clear();
      for (const holder of pending) stopProcess(holder);
    }
  };
}

async function main() {
  if (process.getuid && process.getuid() !== THANH_UID) throw fail('V4 worker must run as thanh, never root', 403);
  let input = '';
  for await (const chunk of process.stdin) {
    input += chunk;
    if (input.length > 32 * 1024 * 1024) throw fail('Worker input too large', 413);
  }
  try {
    process.stdout.write(JSON.stringify({ value: await operation(JSON.parse(input)) }));
  } catch (err) {
    process.stdout.write(JSON.stringify({
      error: err.message,
      status: err.status || ({ ENOENT: 404, EEXIST: 409, EACCES: 403, EPERM: 403 }[err.code] || 400)
    }));
  }
}

if (process.argv[1] && path.resolve(process.argv[1]) === self) {
  main().catch(err => { process.stderr.write(err.message); process.exitCode = 1; });
}
