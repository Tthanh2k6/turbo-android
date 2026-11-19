import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { PassThrough } from 'node:stream';
import test from 'node:test';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import { createJobs } from '../daemon/jobs.mjs';
import { userFileOperation } from '../daemon/user-files.mjs';
import { testMcpServer } from '../daemon/mcp-registry.mjs';
import { createOpenCodeAdapter, parseModel } from '../daemon/adapters/opencode.mjs';

const tick = ms => new Promise(resolve => setTimeout(resolve, ms));
async function until(predicate) {
  const deadline = Date.now() + 3000;
  while (!predicate()) { if (Date.now() > deadline) throw new Error('Timed out waiting for test condition'); await tick(5); }
}
function fakeChild(command, args, opts) {
  const child = new EventEmitter();
  Object.assign(child, { command, args, opts, stdin: new PassThrough(), stdout: new PassThrough(), stderr: new PassThrough(), exitCode: null,
    close(code = 0) { if (this.exitCode !== null) return; this.exitCode = code; this.emit('close', code); },
    kill(signal) { this.signal = signal; this.close(1); }
  });
  return child;
}
async function fixture(t, extra = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-v2-'));
  const home = path.join(dir, 'home'); fs.mkdirSync(home);
  const children = [], commands = [];
  const options = { token: 'secret', home, sessionsDir: path.join(dir, 'sessions'), auditPath: path.join(dir, 'audit.jsonl'),
    mcpConfigPath: path.join(dir, 'builtin.json'),
    agents: ['claude', 'codex', 'agy', 'opencode'].map(id => ({ id, available: true, version: '1.0.0' })),
    isAgentLoggedIn: () => true,
    spawn(command, args, opts) { const child = fakeChild(command, args, opts); children.push(child); return child; },
    async runCommand(bin, args, config) {
      commands.push({ bin, args, config });
      if (args.includes('--help')) return 'install enable disable remove uninstall';
      if (bin === 'opencode' && args[0] === 'models') return 'opencode/deepseek-v4.1-flash-free\nprovider/model-2';
      if (args.includes('plugin') || args.includes('mcp')) return '[]';
      if (bin === 'git') return args.at(-1) === 'user.name' ? 'Thanh' : 'thanh@example.test';
      if (bin === 'gh' && args[0] === 'api') return 'thanh';
      return '1.0.0';
    },
    userFiles: userFileOperation,
    ...extra
  };
  const daemon = createDaemon(options);
  const server = http.createServer(daemon.handleRequest);
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  async function request(route, method = 'GET', body, token = 'secret') {
    const res = await fetch(base + route, { method, headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' }, ...(body !== undefined ? { body: JSON.stringify(body) } : {}) });
    return { status: res.status, body: await res.json() };
  }
  t.after(async () => {
    daemon.shutdown();
    for (const child of children) { child.close(); child.stdin.destroy(); child.stdout.destroy(); child.stderr.destroy(); }
    server.closeAllConnections(); await new Promise(resolve => server.close(resolve));
    fs.rmSync(dir, { recursive: true, force: true });
  });
  return { dir, home, options, daemon, request, children, commands };
}

test('v2 management routes require app credentials, reject malformed values, and keep secrets scoped', async t => {
  const f = await fixture(t);
  for (const route of ['/api/projects', '/api/fs/dirs', '/api/agents', '/api/jobs/nope', '/api/github', '/api/mcp', '/api/skills', '/api/plugins', '/api/settings']) {
    assert.equal((await f.request(route, 'GET', undefined, 'wrong')).status, 401, route);
  }
  assert.equal((await f.request('/api/settings', 'PATCH', null)).status, 400);
  assert.equal((await f.request('/api/settings', 'PATCH', { approvalLevel: 'anything' })).status, 400);
  assert.equal((await f.request('/api/settings', 'PATCH', { notifyOnDone: 'false' })).status, 400);
  assert.equal((await f.request('/api/agents/nope/install', 'POST', {})).status, 404);
  assert.equal((await f.request('/api/sessions', 'POST', { agent: '__proto__' })).status, 400);
  const s = (await f.request('/api/sessions', 'POST', { cwd: f.home })).body;
  await f.request(`/api/sessions/${s.id}/messages`, 'POST', { text: 'hello' });
  const token = f.children[0].opts.env.TURBO_ANDROID_TOKEN;
  for (const route of ['/api/settings', '/api/agents', '/api/mcp', '/api/skills', '/api/projects']) assert.equal((await f.request(route, 'GET', undefined, token)).status, 403);
});

test('projects, directory picker, session metadata/search/delete and persistence', async t => {
  const f = await fixture(t);
  for (const name of ['zebra', '.hidden', 'alpha']) fs.mkdirSync(path.join(f.home, name));
  fs.writeFileSync(path.join(f.home, 'not-a-directory'), 'keep');
  const dirs = await f.request(`/api/fs/dirs?path=${encodeURIComponent(f.home)}`);
  assert.deepEqual(dirs.body.dirs.map(d => d.name), ['alpha', 'zebra', '.hidden']);
  assert.deepEqual(dirs.body.roots, [f.home, '/sdcard', '/']);
  const cwd = path.join(f.home, 'alpha');
  assert.equal((await f.request('/api/projects', 'POST', { path: cwd })).status, 200);
  assert.equal((await f.request('/api/projects', 'POST', { path: path.join(f.home, 'not-a-directory') })).status >= 400, true);
  const first = (await f.request('/api/sessions', 'POST', { cwd, agent: 'claude', model: 'sonnet' })).body;
  const second = (await f.request('/api/sessions', 'POST', { cwd, title: 'other' })).body;
  await f.request(`/api/sessions/${first.id}/messages`, 'POST', { text: 'a'.repeat(70) });
  assert.equal(f.daemon.sessions.get(first.id).title, 'a'.repeat(60));
  f.daemon.emitEvent(f.daemon.sessions.get(first.id), { type: 'assistant_text', text: 'ancient searchable text', partial: false });
  for (let i = 0; i < 505; i++) f.daemon.emitEvent(f.daemon.sessions.get(first.id), { type: 'status', state: 'idle' });
  assert.equal((await f.request('/api/sessions?query=ANCIENT')).body[0].id, first.id);
  await f.request(`/api/sessions/${first.id}`, 'PATCH', { pinned: true, title: 'Pinned title' });
  await f.request('/api/projects', 'PATCH', { path: cwd, pinned: true });
  const groups = (await f.request('/api/projects')).body;
  assert.equal(groups[0].pinned, true);
  assert.deepEqual(groups[0].sessions.map(s => s.id), [first.id, second.id]);
  assert.equal(groups[0].sessions[0].messageCount, 2);
  const reloaded = createDaemon(f.options);
  assert.equal(reloaded.sessions.get(first.id).pinned, true);
  assert.equal(reloaded.sessions.get(first.id).title, 'Pinned title');
  assert.equal(reloaded.sessions.get(first.id).model, 'sonnet');
  assert.equal(reloaded.sessions.get(first.id).messageCount, 2);
  assert.ok(reloaded.sessions.get(first.id).updatedAt);
  reloaded.shutdown();
  await f.request(`/api/projects?path=${encodeURIComponent(cwd)}`, 'DELETE');
  assert.deepEqual((await f.request('/api/projects')).body, []);
  assert.equal(fs.existsSync(cwd), true);
  await f.request('/api/projects', 'POST', { path: cwd });
  const live = f.daemon.sessions.get(first.id);
  live.vendorSessionIds.claude = 'vendor-history';
  await f.request(`/api/sessions/${first.id}`, 'DELETE');
  assert.deepEqual(live.vendorSessionIds, {});
  assert.equal(fs.existsSync(path.join(f.dir, 'sessions', `${first.id}.jsonl`)), false);
  f.daemon.emitEvent(live, { type: 'assistant_text', text: 'late' });
  f.children[0].stdout.write('{"type":"unknown-late-vendor-event"}\n');
  await tick(5);
  assert.equal(fs.existsSync(path.join(f.dir, 'sessions', `${first.id}.jsonl`)), false);
  assert.equal((await f.request(`/api/sessions/${first.id}`, 'DELETE')).status, 404);
});

test('settings, cached agents and per-agent models survive restart and affect new sessions', async t => {
  const f = await fixture(t);
  await f.request('/api/settings', 'PATCH', { defaultAgent: 'agy', defaultCwd: f.home, approvalLevel: 'strict', notifyOnDone: false, browserEnabled: true });
  await f.request('/api/agents/agy', 'PATCH', { defaultModel: 'gemini-4-carbon-medium' });
  const agentList = (await f.request('/api/agents')).body;
  await f.request('/api/agents');
  assert.equal(f.commands.filter(c => c.bin === 'opencode' && c.args[0] === 'models').length, 1);
  assert.equal(agentList.find(a => a.id === 'opencode').authKind, 'free');
  assert.ok(agentList.every(a => a.installed && a.name && a.version && a.models.length));
  const s = (await f.request('/api/sessions', 'POST', {})).body;
  assert.equal(s.agent, 'agy'); assert.equal(s.cwd, f.home); assert.equal(s.model, 'gemini-4-carbon-medium');
  await f.request(`/api/sessions/${s.id}/messages`, 'POST', { text: 'hello' });
  assert.deepEqual(f.children[0].args, ['acp']);
  const reload = createDaemon(f.options); reload.shutdown();
  assert.equal(JSON.parse(fs.readFileSync(path.join(f.dir, 'settings.json'))).browserEnabled, true);
});

test('agent install/update/login jobs, input, completion, cancellation and GitHub commands', async t => {
  const f = await fixture(t);
  const install = await f.request('/api/agents/codex/install', 'POST', {});
  assert.equal(install.status, 202);
  assert.deepEqual(f.children.at(-1).args, ['install', '-g', '@openai/codex@latest']);
  assert.equal(f.children.at(-1).opts.env.HOME, '/root');
  f.children.at(-1).close(0);
  assert.equal((await f.request(`/api/jobs/${install.body.id}`)).body.state, 'done');
  const agyUpdate = await f.request('/api/agents/agy/update', 'POST', {});
  assert.equal(agyUpdate.status, 202);
  assert.equal(f.children.at(-1).command.endsWith('agy'), true);
  assert.deepEqual(f.children.at(-1).args, ['update']);
  assert.equal(f.children.at(-1).opts.env.HOME, f.home);
  f.children.at(-1).close(0);
  await f.request('/api/agents/opencode/update', 'POST', {});
  assert.ok(f.children.at(-1).args.includes('opencode-ai@latest'));
  const login = (await f.request('/api/agents/codex/login', 'POST', {})).body;
  const child = f.children.at(-1);
  assert.match(child.args.join(' '), /login.*--device-auth/);
  assert.equal(child.opts.env.NO_BROWSER, 'true');
  assert.equal(Object.values(child.opts.env).includes('secret'), false);
  child.stdout.write('Visit https://example.test/device\nCode: AB');
  child.stdout.write('CD-EFGH\n');
  child.stderr.write('Verification code: ABCDEFGH\n');
  await tick(5);
  let job = (await f.request(`/api/jobs/${login.id}`)).body;
  assert.ok(job.urls.includes('https://example.test/device'));
  assert.ok(job.codes.includes('ABCD-EFGH'));
  assert.ok(job.codes.includes('ABCDEFGH'));
  await f.request(`/api/jobs/${login.id}/input`, 'POST', { text: 'verification-code' });
  assert.equal(child.stdin.read().toString(), 'verification-code\n');
  await f.request(`/api/jobs/${login.id}`, 'DELETE');
  assert.equal(child.signal, 'SIGINT');
  job = (await f.request(`/api/jobs/${login.id}`)).body;
  assert.equal(job.state, 'error');
  assert.equal((await f.request(`/api/jobs/${login.id}/input`, 'POST', { text: 'late' })).status, 409);
  const github = (await f.request('/api/github')).body;
  assert.deepEqual(github, { ghInstalled: true, loggedIn: true, user: 'thanh', gitName: 'Thanh', gitEmail: 'thanh@example.test' });
  await f.request('/api/github/login', 'POST', {});
  assert.match(f.children.at(-1).args.join(' '), /auth.*login.*github.com.*https.*--web/);
  await f.request('/api/github', 'PATCH', { gitName: 'Thanh $(no shell)', gitEmail: 'test@example.test' });
  assert.ok(f.commands.some(c => c.args.at(-1) === 'Thanh $(no shell)'));
  await f.request('/api/github/logout', 'POST', {});
  assert.ok(f.commands.some(c => c.bin === 'gh' && c.args[1] === 'logout'));
});

test('job output uses UTF-8 decoding, bounded history and reports spawn/exit errors', async () => {
  const children = [];
  const manager = createJobs({ spawn(...args) { const child = fakeChild(...args); children.push(child); return child; } });
  const job = manager.start('test', 'fake', []);
  const bytes = Buffer.from('Tiếng Việt\n');
  children[0].stdout.write(bytes.subarray(0, 3)); children[0].stdout.write(bytes.subarray(3));
  for (let i = 0; i < 250; i++) children[0].stdout.write(`line ${i}\n`);
  children[0].close(2);
  assert.equal(job.state, 'error'); assert.ok(job.lines.length <= 200);
  assert.ok(job.lines.every(line => !line.includes('\ufffd')));
  const failed = manager.start('test', 'missing', []);
  children[1].emit('error', new Error('ENOENT'));
  assert.equal(failed.state, 'error'); assert.ok(failed.lines.includes('ENOENT'));
  manager.shutdown();
});

test('MCP registry preserves built-in server, discovers vendor configs and merges into each adapter', async t => {
  const f = await fixture(t);
  fs.mkdirSync(path.join(f.home, '.gemini'));
  fs.writeFileSync(path.join(f.home, '.gemini/settings.json'), JSON.stringify({ mcpServers: { native: { command: 'native-server' } } }));
  assert.equal((await f.request('/api/mcp', 'POST', { name: 'android', command: 'evil' })).status, 403);
  assert.equal((await f.request('/api/mcp', 'POST', { name: '__proto__', command: 'evil' })).status, 400);
  assert.equal((await f.request('/api/mcp', 'POST', { name: 'extra', command: 'node', args: ['extra.mjs'], env: { HELLO: 'world' }, agents: ['claude', 'codex', 'agy'] })).status, 200);
  await f.request('/api/mcp', 'POST', { name: 'off', command: 'off', enabled: false });
  await f.request('/api/mcp', 'POST', { name: 'remote', url: 'https://example.test/mcp' });
  const registry = (await f.request('/api/mcp')).body;
  assert.equal(registry.servers.android.enabled, true);
  assert.equal(registry.found[0].readOnly, true);
  assert.equal(registry.found[0].name, 'native');
  for (const agent of ['claude', 'agy', 'codex']) {
    const s = (await f.request('/api/sessions', 'POST', { agent, cwd: f.home, model: 'custom' })).body;
    await f.request(`/api/sessions/${s.id}/messages`, 'POST', { text: 'hello' });
    const child = f.children.at(-1);
    const file = path.join(f.dir, 'adapter-config', `${agent}-${s.id}.json`);
    const config = JSON.parse(fs.readFileSync(file, 'utf8'));
    assert.ok(config.mcpServers.android); assert.ok(config.mcpServers.extra); assert.equal(config.mcpServers.off, undefined);
    if (agent === 'claude') assert.deepEqual(config.mcpServers.remote, { type: 'http', url: 'https://example.test/mcp' });
    if (agent === 'agy') assert.deepEqual(config.mcpServers.remote, { url: 'https://example.test/mcp' });
    assert.ok(!fs.readFileSync(file, 'utf8').includes('secret'));
    if (agent === 'codex') assert.ok(child.args.some(arg => arg.includes('mcp_servers."extra".command')));
    else if (agent === 'agy') assert.deepEqual(child.args, ['acp']);
    else assert.ok(child.args.includes('custom'));
    await f.request(`/api/sessions/${s.id}/stop`, 'POST', {});
  }
  await f.request('/api/mcp/extra', 'PATCH', { enabled: false });
  assert.equal((await f.request('/api/mcp')).body.servers.extra.enabled, false);
  await f.request('/api/mcp/extra', 'DELETE');
  assert.equal((await f.request('/api/mcp')).body.servers.extra, undefined);
});

test('concurrent MCP additions persist together and disabled entries stay excluded', async t => {
  const f = await fixture(t);
  const results = await Promise.all(['one', 'two', 'three'].map(name => f.request('/api/mcp', 'POST', { name, command: 'node' })));
  assert.ok(results.every(r => r.status === 200));
  assert.deepEqual(Object.keys((await f.request('/api/mcp')).body.servers).sort(), ['android', 'one', 'three', 'two']);
});

test('STOP during asynchronous turn preparation never launches an adapter', async t => {
  let release, reading = false;
  const f = await fixture(t, { userFiles: async request => {
    if (request.operation === 'read' && request.target.endsWith('mcp.json')) {
      reading = true; await new Promise(resolve => { release = resolve; });
    }
    return userFileOperation(request);
  } });
  fs.mkdirSync(path.join(f.home, '.turbo-android'));
  fs.writeFileSync(path.join(f.home, '.turbo-android/mcp.json'), '{"servers":{}}');
  const s = (await f.request('/api/sessions', 'POST', { agent: 'agy', cwd: f.home })).body;
  const sending = f.request(`/api/sessions/${s.id}/messages`, 'POST', { text: 'do not launch' });
  await until(() => reading);
  await f.request(`/api/sessions/${s.id}/stop`, 'POST', {});
  release();
  assert.equal((await sending).status, 409);
  assert.equal(f.children.length, 0);
});

test('MCP test initializes, lists paginated tools, reports errors, and stops its process', async () => {
  let child;
  const result = await testMcpServer({ command: 'mcp', args: [] }, { spawn(...args) {
    child = fakeChild(...args);
    child.stdin.on('data', chunk => {
      const request = JSON.parse(chunk);
      if (request.id === undefined) return;
      const result = request.method === 'initialize' ? { protocolVersion: '2024-11-05' } : request.params.cursor ? { tools: [{ name: 'second' }] } : { tools: [{ name: 'first' }], nextCursor: 'next' };
      queueMicrotask(() => child.stdout.write(`${JSON.stringify({ jsonrpc: '2.0', id: request.id, result })}\n`));
    });
    return child;
  } });
  assert.deepEqual(result, { ok: true, tools: ['first', 'second'] });
  assert.equal(child.signal, 'SIGINT');
  const timeout = await testMcpServer({ command: 'hung' }, { timeoutMs: 20, spawn: fakeChild });
  assert.equal(timeout.ok, false); assert.match(timeout.error, /timed out/);
});

test('skills list/toggle/delete confines paths, rejects symlink escapes and clones only as user', async t => {
  const f = await fixture(t);
  const root = path.join(f.home, '.claude/skills');
  const skill = path.join(root, 'demo'); fs.mkdirSync(skill, { recursive: true });
  fs.writeFileSync(path.join(skill, 'SKILL.md'), '---\nname: Demo\ndescription: >\n  A test\n  skill\n---\nBody');
  assert.deepEqual((await f.request('/api/skills')).body, [{ name: 'Demo', description: 'A test skill', agent: 'claude', path: skill, enabled: true }]);
  const disabled = await f.request('/api/skills', 'PATCH', { path: skill, enabled: false });
  assert.equal(disabled.body.path, `${skill}.disabled`);
  assert.equal((await f.request('/api/skills')).body[0].enabled, false);
  await f.request('/api/skills', 'PATCH', { path: `${skill}.disabled`, enabled: true });
  assert.equal((await f.request(`/api/skills?path=${encodeURIComponent(f.home)}`, 'DELETE')).status >= 400, true);
  const outside = path.join(f.dir, 'outside'); fs.mkdirSync(outside); fs.writeFileSync(path.join(outside, 'SKILL.md'), 'keep');
  fs.symlinkSync(outside, path.join(root, 'escape'), process.platform === 'win32' ? 'junction' : 'dir');
  assert.equal((await f.request(`/api/skills?path=${encodeURIComponent(path.join(root, 'escape'))}`, 'DELETE')).status >= 400, true);
  assert.equal(fs.existsSync(path.join(outside, 'SKILL.md')), true);
  await f.request(`/api/skills?path=${encodeURIComponent(skill)}`, 'DELETE');
  assert.equal(fs.existsSync(skill), false);
  const installed = await f.request('/api/skills/install', 'POST', { gitUrl: 'https://example.test/team/new-skill.git' });
  assert.equal(installed.status, 202);
  assert.ok(f.children.at(-1).args.includes('clone'));
  assert.equal(f.children.at(-1).opts.env.HOME, f.home);
  assert.equal((await f.request('/api/skills/install', 'POST', { gitUrl: '--upload-pack=evil' })).status, 400);
  const agySkill = path.join(f.home, '.gemini/antigravity-cli/builtin/skills/demo-agy');
  fs.mkdirSync(agySkill, { recursive: true });
  fs.writeFileSync(path.join(agySkill, 'SKILL.md'), '---\nname: AgySkill\ndescription: Builtin agy skill\n---\nBody');
  assert.deepEqual((await f.request('/api/skills')).body, [{ name: 'AgySkill', description: 'Builtin agy skill', agent: 'agy', path: agySkill, enabled: true, readOnly: true }]);
  assert.equal((await f.request('/api/skills', 'PATCH', { path: agySkill, enabled: false })).status, 400);
  assert.equal((await f.request(`/api/skills?path=${encodeURIComponent(agySkill)}`, 'DELETE')).status, 400);
});

test('plugin listing and supported CLI actions return jobs and reject option injection', async t => {
  const f = await fixture(t);
  const list = (await f.request('/api/plugins')).body;
  assert.deepEqual(list.map(p => p.agent), ['claude', 'codex']);
  assert.ok(f.commands.some(c => c.args.join(' ') === 'plugin marketplace list --json'));
  for (const action of ['install', 'enable', 'disable', 'uninstall']) {
    const result = await f.request(`/api/plugins/${action}`, 'POST', { agent: 'claude', name: 'example@market' });
    assert.equal(result.status, 202); assert.deepEqual(f.children.at(-1).args, ['plugin', action, 'example@market']);
  }
  assert.equal((await f.request('/api/plugins/install', 'POST', { name: '--evil' })).status, 400);
});

test('Codex plugin install/uninstall use documented add/remove aliases when required', async t => {
  const f = await fixture(t, { runCommand: async () => 'Commands:\n  add <plugin>\n  list\n  remove <plugin>\n  marketplace' });
  for (const [route, command] of [['install', 'add'], ['uninstall', 'remove']]) {
    assert.equal((await f.request(`/api/plugins/${route}`, 'POST', { agent: 'codex', name: 'demo@market' })).status, 202);
    assert.deepEqual(f.children.at(-1).args, ['plugin', command, 'demo@market']);
  }
  assert.equal((await f.request('/api/plugins/enable', 'POST', { agent: 'codex', name: 'demo@market' })).status, 422);
});

const openapi = JSON.parse(fs.readFileSync(new URL('../docs/cli-help/opencode-openapi.json', import.meta.url), 'utf8'));
function validateShape(schema, value) {
  if (schema.$ref) return validateShape(openapi.components.schemas[schema.$ref.split('/').pop()], value);
  if (schema.type === 'object') {
    assert.equal(typeof value, 'object');
    for (const key of schema.required || []) assert.ok(Object.hasOwn(value, key), `required ${key}`);
    for (const [key, val] of Object.entries(value)) {
      if (schema.additionalProperties === false) assert.ok(Object.hasOwn(schema.properties || {}, key), `unexpected ${key}`);
      if (schema.properties?.[key]) validateShape(schema.properties[key], val);
    }
  }
  if (schema.type === 'string') assert.equal(typeof value, 'string');
  if (schema.enum) assert.ok(schema.enum.includes(value));
}
async function openCodeFixture(t, { timeout = 10000 } = {}) {
  const requests = [], streams = new Map(), errors = [];
  let counter = 0;
  const server = http.createServer(async (req, res) => {
    try {
      const url = new URL(req.url, 'http://localhost');
      const chunks = []; for await (const chunk of req) chunks.push(chunk);
      const body = chunks.length ? JSON.parse(Buffer.concat(chunks)) : undefined;
      const template = Object.keys(openapi.paths).find(p => new RegExp(`^${p.replace(/\{[^}]+\}/g, '[^/]+')}$`).test(url.pathname));
      assert.ok(template, `Undocumented route ${url.pathname}`);
      const operation = openapi.paths[template][req.method.toLowerCase()]; assert.ok(operation);
      const schema = operation.requestBody?.content?.['application/json']?.schema;
      if (schema && body) validateShape(schema, body);
      requests.push({ route: url.pathname, method: req.method, directory: url.searchParams.get('directory'), body });
      if (url.pathname !== '/global/health') assert.ok(url.searchParams.get('directory'), 'directory query is required for scoped routes');
      if (url.pathname === '/event') {
        res.writeHead(200, { 'Content-Type': 'text/event-stream' }); res.write(': connected\n\n');
        streams.set(url.searchParams.get('directory'), res); return;
      }
      if (url.pathname.includes('/permissions/')) { res.writeHead(404); res.end('{}'); return; }
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify(url.pathname === '/global/health' ? { healthy: true, version: '1.19.6' } : url.pathname === '/session' ? { id: `ses_${++counter}` } : {}));
    } catch (err) { errors.push(err); res.writeHead(500); res.end(JSON.stringify({ error: err.message })); }
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const events = [], sessions = [];
  const adapter = createOpenCodeAdapter({ opencodeBaseUrl: `http://127.0.0.1:${server.address().port}`, opencodeTurnTimeoutMs: timeout,
    mcpToken: 'mcp-only', isLoggedIn: () => true, spawnImpl() { throw new Error('Must reuse existing serve'); },
    emitEvent(s, e) { events.push({ id: s.id, ...e }); if (e.type === 'status') s.state = e.state; },
    saveSessionMeta() {}, cancelSessionApprovals() {}, markRecentlyApproved() {}, auditLog: { append() {} },
    requestUserApproval: async () => ({ decision: 'allow' }),
    adapterConfig: () => ({ servers: { android: { command: 'node', args: ['android.mjs'] } } })
  });
  function session(cwd = '/home/thanh/project') { const s = { id: `local-${sessions.length}`, cwd, title: 'test', vendorSessionIds: {}, state: 'running' }; sessions.push(s); return s; }
  function event(cwd, schemaName, properties) {
    const schema = openapi.components.schemas[schemaName];
    assert.ok(schema, schemaName);
    const obj = { id: 'evt_test', type: schema.properties.type.enum[0], properties };
    validateShape(schema, obj);
    streams.get(cwd).write(`data: ${JSON.stringify(obj)}\n\n`);
  }
  t.after(async () => {
    adapter.shutdown(); for (const stream of streams.values()) stream.end();
    server.closeAllConnections(); await new Promise(resolve => server.close(resolve));
    assert.deepEqual(errors, []);
  });
  return { adapter, events, requests, session, event, streams };
}

test('OpenCode 1.19.6 request/event schemas: existing serve, scoped SSE, free model, permission and completion', async t => {
  const f = await openCodeFixture(t);
  const s = f.session('/home/thanh/dự án');
  await f.adapter.send(s, 'hello');
  const prompt = f.requests.find(r => r.route.endsWith('/prompt_async'));
  assert.deepEqual(prompt.body.model, { providerID: 'opencode', modelID: 'deepseek-v4.1-flash-free' });
  assert.equal(prompt.directory, s.cwd);
  assert.ok(f.requests.some(r => r.route === '/mcp' && r.body.config.environment.TURBO_SESSION_ID === s.id));
  f.event(s.cwd, 'EventMessagePartDelta', { sessionID: 'ses_1', messageID: prompt.body.messageID, partID: 'prt_user', field: 'text', delta: 'user echo' });
  f.event(s.cwd, 'EventMessagePartDelta', { sessionID: 'ses_1', messageID: 'msg_assistant', partID: 'prt_text', field: 'text', delta: 'Xin chào' });
  f.event(s.cwd, 'EventPermissionAsked', { id: 'per_test', sessionID: 'ses_1', permission: 'bash', patterns: ['touch hello'], metadata: { command: 'touch hello' }, always: [] });
  await until(() => f.requests.some(r => r.route === '/permission/per_test/reply'));
  assert.deepEqual(f.requests.find(r => r.route === '/permission/per_test/reply').body, { reply: 'once' });
  f.event(s.cwd, 'EventSessionStatus', { sessionID: 'ses_1', status: { type: 'idle' } });
  await until(() => s.state === 'idle');
  assert.deepEqual(f.events.filter(e => e.type === 'assistant_text').map(e => [e.text, e.partial]), [['Xin chào', true], ['Xin chào', false]]);
  assert.equal(f.events.filter(e => e.type === 'result').length, 1);
  assert.deepEqual(parseModel('provider/custom'), { providerID: 'provider', modelID: 'custom' });
});

test('OpenCode isolates directories and unknown sessions; disconnected streams fail instead of hanging', async t => {
  const f = await openCodeFixture(t);
  const a = f.session('/project/a'), b = f.session('/project/b');
  await Promise.all([f.adapter.send(a, 'a'), f.adapter.send(b, 'b')]);
  assert.equal(f.streams.size, 2);
  f.event(a.cwd, 'EventSessionIdle', { sessionID: 'ses_unrelated' });
  await tick(20); assert.equal(a.state, 'running'); assert.equal(b.state, 'running');
  f.streams.get(a.cwd).destroy();
  await until(() => a.state === 'error'); assert.equal(b.state, 'running');
  f.event(b.cwd, 'EventSessionIdle', { sessionID: b.vendorSessionIds.opencode });
  await until(() => b.state === 'idle');
});

test('OpenCode watchdog and STOP abort external server turns, with no late completion', async t => {
  const f = await openCodeFixture(t, { timeout: 100 });
  const s = f.session();
  await f.adapter.send(s, 'will time out');
  await until(() => s.state === 'error');
  await until(() => f.requests.some(r => r.route.endsWith('/abort')));
  f.event(s.cwd, 'EventSessionIdle', { sessionID: s.vendorSessionIds.opencode });
  await tick(10); assert.equal(s.state, 'error');
  s.state = 'running'; await f.adapter.send(s, 'stop'); f.adapter.stop(s);
  assert.equal(s.state, 'idle');
  await until(() => f.requests.filter(r => r.route.endsWith('/abort')).length === 2);
  assert.equal(f.events.filter(e => e.type === 'result').length, 0);
});

test('agent update targets the npm prefix of the binary first on PATH', async () => {
  const { npmPrefixFor } = await import('../daemon/v2.mjs');
  const real = '/usr/local/lib/node_modules/@anthropic-ai/claude-code/bin/claude.exe';
  assert.equal(npmPrefixFor('claude', () => '/usr/local/bin/claude', () => real), '/usr/local');
  assert.equal(npmPrefixFor('claude', () => null, () => real), '');
  assert.equal(npmPrefixFor('claude', () => '/opt/x/claude', () => '/opt/x/claude'), '');
});
