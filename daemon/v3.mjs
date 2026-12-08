import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnAsThanh, stopProcess, THANH_HOME } from './adapters/base.mjs';
import { operation } from './v3-worker.mjs';
import { assertKnownRoot, fail, relativePath } from './v3-files.mjs';
import { createTerminals, terminalSize } from './terminals.mjs';
import { turboUsage, claudeLimitsFrom, agyLimitsFrom } from './v3-usage.mjs';
import fs from 'node:fs';

const worker = fileURLToPath(new URL('./v3-worker.mjs', import.meta.url));
function bool(value, fallback = false) {
  if (value === undefined || value === null) return fallback;
  if (value === true || value === 'true') return true;
  if (value === false || value === 'false') return false;
  throw fail('Expected true or false');
}
export function createV3({ options, v2, sessionsDir, readBody, sendJson, auditLog }) {
  const home = options.home || THANH_HOME, pending = new Set(), cache = new Map();
  const terminals = createTerminals({ spawn: options.terminalSpawn || options.spawn, home, auditLog, idleMs: options.terminalIdleMs });
  let mutations = Promise.resolve();
  let agyProbe = null;
  async function call(request) {
    try {
      if (options.v3Operation) return await options.v3Operation(request);
      // Same explicit Windows development exception as user-files.mjs. The
      // Linux daemon always launches a privilege-dropped, fail-closed worker.
      if (process.platform === 'win32' && !options.managementSpawn) return await operation(request);
      return await new Promise((resolve, reject) => {
        const child = spawnAsThanh(process.execPath, [worker], { id: 'v3', cwd: home }, '', options.managementSpawn, { HOME: home });
        const holder = { proc: child, stopTimer: null }; pending.add(holder);
        let output = '', error = '', settled = false;
        const finish = (err, value) => { if (settled) return; settled = true; clearTimeout(timer); pending.delete(holder); err ? reject(err) : resolve(value); };
        const timer = setTimeout(() => { stopProcess(holder); finish(fail('Operation timed out', 504)); }, 60000);
        child.stdout.on('data', data => { output += data; if (output.length > 48 * 1024 * 1024) { stopProcess(holder); finish(fail('Output too large', 413)); } });
        child.stderr.on('data', data => { error = (error + data).slice(-4096); });
        child.on('error', finish); child.stdin.on('error', finish);
        child.on('close', code => {
          if (code) return finish(fail(error || 'Worker failed', 400));
          try { const result = JSON.parse(output); finish(result.error ? fail(result.error, result.status) : null, result.value); } catch (err) { finish(err); }
        });
        child.stdin.end(JSON.stringify(request));
      });
    } catch (err) { if (!err.status) err.status = { ENOENT: 404, EEXIST: 409, EACCES: 403, EPERM: 403 }[err.code] || 400; throw err; }
  }
  function mutate(request) {
    // Serialise save/check/rename pairs across worker processes.
    const result = mutations.then(() => call(request)); mutations = result.catch(() => {}); return result;
  }
  function scope(values, field) {
    let root = values.root;
    let value = field ? values[field] : undefined;
    if (root === undefined || root === null || root === '') {
      // Absolute repo/cwd selects an existing project, never an arbitrary new
      // root. Explicit root is the project selector used by the Explorer.
      root = v2.settings.defaultCwd;
      if (typeof value === 'string' && path.isAbsolute(value)) {
        const known = v2.projectRoots.filter(candidate => value === candidate || value.startsWith(candidate + path.sep) || value.startsWith(candidate + '/')).sort((a, b) => b.length - a.length);
        if (!known.length) throw fail('Absolute repo/cwd must belong to a known project', 403);
        root = known[0];
      }
    }
    if (typeof root !== 'string' || !path.isAbsolute(root) || root.split(/[\\/]/).includes('..')) throw fail('root must be an absolute project directory');
    assertKnownRoot(root, v2.projectRoots);
    if (field && typeof value === 'string' && path.isAbsolute(value)) {
      if (value.split(/[\\/]/).includes('..')) throw fail('Traversal is forbidden');
      value = path.relative(root, value).split(path.sep).join('/');
    }
    return { root, ...(field ? { [field]: relativePath(value ?? '') } : {}) };
  }
  async function handle(req, res, url) {
    const route = url.pathname, method = req.method || 'GET';
    if (!/^\/api\/(files|git|terminals|usage|system|ports)(?:\/|$)/.test(route)) return false;
    const reply = (value, code = 200) => { sendJson(res, code, value); return true; };
    const query = Object.fromEntries(url.searchParams);
    if (method === 'GET' && ['/api/system', '/api/ports'].includes(route)) return reply(await call({ kind: route.slice(5) }));
    if (route.startsWith('/api/files')) {
      const action = { 'GET /api/files/tree': 'tree', 'GET /api/files/content': 'content', 'GET /api/files/raw': 'raw', 'PUT /api/files/content': 'save', 'POST /api/files': 'create', 'POST /api/files/rename': 'rename', 'DELETE /api/files': 'delete', 'GET /api/files/search': 'search' }[`${method} ${route}`];
      if (!action) return false;
      const values = ['PUT', 'POST'].includes(method) ? { ...query, ...await readBody(req, 13 * 1024 * 1024) } : query;
      // The app may send absolute paths (and may omit root for single-file calls): map them to
      // the project that contains them and to a project-relative path, like repo/cwd above.
      const target = action === 'rename' ? values.from : values.path;
      const scoped = action === 'search' ? scope(values) : scope({ ...values, path: target }, 'path');
      const request = { ...values, ...scoped, kind: 'files', action };
      if (action === 'rename' && typeof values.to === 'string' && path.isAbsolute(values.to)) {
        if (values.to.split(/[\/]/).includes('..')) throw fail('Traversal is forbidden');
        request.to = path.relative(scoped.root, values.to).split(path.sep).join('/');
      }
      if (action === 'delete') request.permanent = bool(values.permanent);
      if (action === 'search') { request.mode ||= 'name'; request.path = ''; }
      if (!['tree', 'search'].includes(action) && (typeof target !== 'string' || !target || !request.path)) throw fail('path is required');
      let value = await (['save', 'create', 'rename', 'delete'].includes(action) ? mutate(request) : call(request));
      if (action === 'tree') {
        try {
          const status = await call({ kind: 'git', action: 'status', root: request.root, repo: '' });
          const states = new Map([...status.untracked, ...status.staged, ...status.unstaged, ...status.conflicts].map(item => [item.path, item.status]));
          value.entries = value.entries.map(entry => ({ ...entry, ...(states.has(entry.path) ? { gitStatus: states.get(entry.path) } : {}) }));
        } catch { /* A project need not be a Git repository. */ }
      }
      if (action === 'raw') {
        const bytes = Buffer.from(value.data, 'base64');
        res.writeHead(200, { 'Content-Type': value.mime, 'Content-Length': bytes.length, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', 'Content-Security-Policy': "sandbox; default-src 'none'" }); res.end(bytes); return true;
      }
      return reply(value, action === 'create' ? 201 : 200);
    }
    const git = route.match(/^\/api\/git\/(repos|status|diff|stage|unstage|discard|commit|log|show|branches|checkout|fetch|pull|push)$/);
    if (git) {
      const action = git[1], read = ['repos', 'status', 'diff', 'log', 'show', 'branches'].includes(action);
      if (method !== (read ? 'GET' : 'POST')) return false;
      const values = read ? query : await readBody(req), request = { ...values, ...scope(values, 'repo'), kind: 'git', action };
      if (action === 'diff') request.staged = bool(values.staged);
      if (action === 'checkout') request.create = bool(values.create);
      if (['fetch', 'pull', 'push'].includes(action)) {
        await call({ ...request, action: 'validate' });
        return reply(v2.jobs.start(`git.${action}`, process.execPath, [worker, '--git-job', Buffer.from(JSON.stringify(request)).toString('base64url')], { cwd: home }), 202);
      }
      return reply(await (read ? call(request) : mutate(request)));
    }
    if (route === '/api/terminals') {
      if (method === 'GET') return reply(terminals.list({ all: url.searchParams.get('all') === '1' }));
      if (method === 'POST') {
        const values = await readBody(req), scoped = scope(values, 'cwd'), size = terminalSize(values.cols, values.rows);
        const { cwd } = await call({ kind: 'directory', root: scoped.root, path: scoped.cwd });
        return reply(terminals.start({ root: scoped.root, path: scoped.cwd, cwd, ...size }), 201);
      }
    }
    const terminal = route.match(/^\/api\/terminals\/([^/]+)(?:\/(stream|input|resize))?$/);
    if (terminal) {
      const [, id, action] = terminal;
      if (method === 'DELETE' && !action) return reply(terminals.stop(id));
      if (method === 'GET' && action === 'stream') { terminals.stream(id, Number(query.since ?? req.headers['last-event-id'] ?? 0), res); return true; }
      if (method === 'POST' && ['input', 'resize'].includes(action)) {
        const body = await readBody(req);
        return reply(action === 'input' ? terminals.input(id, body.data) : terminals.resize(id, body.cols, body.rows));
      }
    }
    const limitsFile = path.join(path.dirname(sessionsDir), 'claude-limits.json');
    const readClaudeLimits = () => { try { return JSON.parse(fs.readFileSync(limitsFile, 'utf8')); } catch { return null; } };
    const agyLimitsFile = path.join(path.dirname(sessionsDir), 'agy-limits.json');
    const readAgyLimits = () => { try { return JSON.parse(fs.readFileSync(agyLimitsFile, 'utf8')); } catch { return null; } };
    // agy has no machine-readable quota command; its own "/usage" screen shows the Ultra quota.
    // Run agy in a pty (as thanh, in a private trusted folder), type /usage, read the screen, quit.
    // Reading the quota does not spend any of it.
    // agyProbe lives in createV3 (not per request) so concurrent requests share one probe.
    const probeAgy = () => agyProbe || (agyProbe = new Promise(resolve => {
      const dir = path.join(home, '.turbo-android', 'agy-probe');
      try { fs.mkdirSync(dir, { recursive: true }); } catch {}
      const child = spawnAsThanh('script', ['-qefc', 'agy', '/dev/null'], { id: 'agy-limits', cwd: dir }, '', options.managementSpawn,
        { HOME: home, TERM: 'xterm-256color', COLUMNS: '150', LINES: '60', PATH: '/home/thanh/.local/bin:/usr/local/bin:/usr/bin:/bin' });
      const holder = { proc: child, stopTimer: null }; pending.add(holder);
      let out = '';
      const keys = [[9000, '\r'], [11000, '\x1b'], [12000, '/'], [12300, 'u'], [12600, 's'], [12900, 'a'], [13200, 'g'], [13500, 'e'], [15500, '\r'], [27000, '\x1b'], [28000, '\x03'], [29000, '\x03']];
      const timers = keys.map(([ms, k]) => setTimeout(() => { try { child.stdin?.write(k); } catch {} }, ms));
      const kill = setTimeout(() => stopProcess(holder), 34000);
      child.stdout?.on('data', c => { out += c; if (out.length > 400000) out = out.slice(-200000); });
      const done = () => {
        timers.forEach(clearTimeout); clearTimeout(kill); pending.delete(holder);
        const plain = out.replace(/\x1b\[[0-9;?<>=]*[a-zA-Z~$]/g, '').replace(/\x1b\][^\x07]*\x07/g, '').replace(/\r/g, '\n');
        const limits = agyLimitsFrom(plain.slice(plain.lastIndexOf('Models & Quota')));
        if (limits.length) {
          try { fs.writeFileSync(agyLimitsFile, JSON.stringify({ capturedAt: new Date().toISOString(), limits }), { mode: 0o600 }); } catch {}
          cache.clear();
        }
        agyProbe = null; resolve(limits);
      };
      child.on('close', done); child.on('error', done);
    }).catch(err => { agyProbe = null; throw err; })); // e.g. spawn threw: do not cache the rejection
    if (route === '/api/usage/agy/refresh' && method === 'POST') {
      const limits = await probeAgy();
      if (!limits.length) throw fail('Antigravity did not show its quota', 502);
      return reply({ capturedAt: readAgyLimits()?.capturedAt, limits });
    }
    if (route === '/api/usage/claude/refresh' && method === 'POST') {
      // Owner-triggered: one tiny Haiku turn, only to read the rate_limit_event Claude Code
      // prints. It spends a little of the subscription, so it never runs on its own.
      const snapshot = await new Promise(resolve => {
        const child = spawnAsThanh('claude', ['-p', 'Reply with: ok', '--model', 'haiku', '--max-turns', '1', '--output-format', 'stream-json', '--verbose'], { id: 'claude-limits', cwd: home }, '', options.managementSpawn, { HOME: home });
        const holder = { proc: child, stopTimer: null }; pending.add(holder);
        let buf = '', found = null;
        const timer = setTimeout(() => stopProcess(holder), 90000);
        child.stdin?.end();
        child.stdout?.on('data', chunk => {
          buf += chunk; let i;
          while ((i = buf.indexOf('\n')) >= 0) {
            const line = buf.slice(0, i); buf = buf.slice(i + 1);
            try { const o = JSON.parse(line); if (o.type === 'rate_limit_event' && o.rate_limit_info) found = o.rate_limit_info; } catch {}
          }
        });
        child.on('close', () => { clearTimeout(timer); pending.delete(holder); resolve(found); });
        child.on('error', () => { clearTimeout(timer); pending.delete(holder); resolve(null); });
      });
      if (!snapshot) throw fail('Claude Code did not report its limits', 502);
      const record = { capturedAt: new Date().toISOString(), info: snapshot };
      try { fs.writeFileSync(limitsFile, JSON.stringify(record), { mode: 0o600 }); } catch {}
      cache.clear();
      return reply({ capturedAt: record.capturedAt, limits: claudeLimitsFrom(snapshot) });
    }
    if (route === '/api/usage' && method === 'GET') {
      const range = query.range || '7d';
      if (!['today', '7d', '30d'].includes(range)) throw fail('Invalid usage range');
      let entry = cache.get(range);
      if (!entry || entry.expires <= Date.now()) {
        const generatedAt = new Date().toISOString();
        const promise = Promise.all([call({ kind: 'usage', home, range, now: generatedAt }), turboUsage(sessionsDir, range, generatedAt)]).then(([agents, own]) => {
          const snap = readClaudeLimits();
          if (snap?.info) for (const card of agents) if (card.id === 'claude') {
            card.limits = claudeLimitsFrom(snap.info);
            card.limitsCapturedAt = snap.capturedAt;
            card.note = `Hạn mức gói lấy từ rate_limit_event của Claude Code lúc ${snap.capturedAt}. Token: ~/.claude/projects. UTC days.`;
          }
          const agySnap = readAgyLimits();
          if (agySnap?.limits?.length) for (const card of agents) if (card.id === 'agy') {
            card.limits = agySnap.limits;
            card.limitsCapturedAt = agySnap.capturedAt;
            card.note = `Hạn mức Antigravity (gói Ultra) đọc từ lệnh /usage của agy lúc ${agySnap.capturedAt}. Token: phiên Turbo Android.`;
          }
          // Refresh in the background when the snapshot is older than 10 minutes (free: it only reads the quota).
          if (!agySnap || Date.now() - Date.parse(agySnap.capturedAt) > 600000) probeAgy().catch(() => {});
          const agyOwn = own.find(c => c.id === 'turbo-android:agy');
          if (agyOwn) for (const card of agents) if (card.id === 'agy') {
            Object.assign(card, {
              tokens: agyOwn.tokens,
              turns: agyOwn.turns,
              byDay: agyOwn.byDay,
              byModel: agyOwn.byModel,
              ...(agyOwn.costUsd !== undefined ? { costUsd: agyOwn.costUsd } : {})
            });
          }
          return { generatedAt, agents: [...agents, ...own] };
        });
        entry = { promise, expires: Date.now() + 60000 }; cache.set(range, entry);
        promise.catch(() => { if (cache.get(range) === entry) cache.delete(range); });
      }
      return reply(await entry.promise);
    }
    return false;
  }
  return { handle, shutdown() { terminals.shutdown(); for (const holder of pending) stopProcess(holder); } };
}
