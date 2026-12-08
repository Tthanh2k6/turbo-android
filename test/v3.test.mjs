import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import http from 'node:http';
import { execFileSync } from 'node:child_process';
import { EventEmitter } from 'node:events';
import { PassThrough } from 'node:stream';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import { operation } from '../daemon/v3-worker.mjs';
import { assertKnownRoot, projectRoot, confined } from '../daemon/v3-files.mjs';
import { codexEvents, claudeEvents, agyEvents, usageCard, parseOpenCodeStats } from '../daemon/v3-usage.mjs';
import { parseStatus } from '../daemon/v3-git.mjs';
import { userFileOperation } from '../daemon/user-files.mjs';
import { parseOwnPorts } from '../daemon/v3-system.mjs';

const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
function fakeChild(command, args, opts) {
  const child = new EventEmitter();
  Object.assign(child, { command, args, opts, stdin: new PassThrough(), stdout: new PassThrough(), stderr: new PassThrough(), exitCode: null,
    close(code = 0) { if (this.exitCode !== null) return; this.exitCode = code; this.emit('close', code); },
    kill(signal) { this.signal = signal; this.close(1); }
  });
  return child;
}
async function fixture(t, extra = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-v3-'));
  const home = path.join(dir, 'home'), root = path.join(home, 'project'); fs.mkdirSync(root, { recursive: true });
  const children = [], calls = [];
  const options = { token: 'secret', home, sessionsDir: path.join(dir, 'sessions'), auditPath: path.join(dir, 'audit.jsonl'), agents: [], userFiles: userFileOperation,
    async v3Operation(request) { calls.push(request); return operation(request); },
    spawn(command, args, opts) { const child = fakeChild(command, args, opts); children.push(child); return child; }, ...extra };
  const daemon = createDaemon(options), server = http.createServer(daemon.handleRequest);
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  const headers = { Authorization: 'Bearer secret', 'Content-Type': 'application/json' };
  async function request(route, method = 'GET', body, token = 'secret') {
    const res = await fetch(base + route, { method, headers: { ...headers, Authorization: `Bearer ${token}` }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) });
    return { status: res.status, body: await res.json() };
  }
  const query = (route, values = {}) => `${route}?${new URLSearchParams({ root, ...values })}`;
  t.after(async () => {
    daemon.shutdown(); children.forEach(child => { child.close(); child.stdin.destroy(); child.stdout.destroy(); child.stderr.destroy(); });
    server.closeAllConnections(); await new Promise(resolve => server.close(resolve));
    fs.rmSync(dir, { recursive: true, force: true });
  });
  return { dir, home, root, base, headers, daemon, options, request, query, children, calls };
}
function git(root, ...args) {
  return execFileSync('git', ['-c', 'safe.directory=*', '-C', root, ...args], { encoding: 'utf8', env: { ...process.env, GIT_CONFIG_NOSYSTEM: '1', GIT_CONFIG_GLOBAL: process.platform === 'win32' ? 'NUL' : '/dev/null', GIT_AUTHOR_NAME: 'Test', GIT_AUTHOR_EMAIL: 'test@example.test', GIT_COMMITTER_NAME: 'Test', GIT_COMMITTER_EMAIL: 'test@example.test' } }).trim();
}
function repo(root) { git(root, 'init', '-b', 'main'); git(root, 'config', 'core.autocrlf', 'false'); git(root, 'config', 'user.name', 'Test'); git(root, 'config', 'user.email', 'test@example.test'); }
function writeJson(file, value) { fs.mkdirSync(path.dirname(file), { recursive: true }); fs.writeFileSync(file, JSON.stringify(value)); }
function writeJsonl(file, rows) { fs.mkdirSync(path.dirname(file), { recursive: true }); fs.writeFileSync(file, rows.map(row => JSON.stringify(row)).join('\n') + '\n'); }

test('v3 routes require app auth and reject unsupported methods/invalid bodies', async t => {
  const f = await fixture(t);
  for (const [route, method] of [['/api/files/tree', 'GET'], ['/api/files/content', 'PUT'], ['/api/files/raw', 'GET'], ['/api/files', 'POST'], ['/api/files/rename', 'POST'], ['/api/files', 'DELETE'], ['/api/files/search', 'GET'], ...['repos', 'status', 'diff', 'log', 'show', 'branches'].map(action => [`/api/git/${action}`, 'GET']), ...['stage', 'unstage', 'discard', 'commit', 'checkout', 'fetch', 'pull', 'push'].map(action => [`/api/git/${action}`, 'POST']), ['/api/terminals', 'GET'], ['/api/terminals', 'POST'], ['/api/terminals/nope/input', 'POST'], ['/api/terminals/nope/resize', 'POST'], ['/api/terminals/nope', 'DELETE'], ['/api/terminals/nope/stream', 'GET'], ['/api/usage', 'GET']]) {
    assert.equal((await f.request(route, method, method === 'POST' || method === 'PUT' ? {} : undefined, 'bad')).status, 401, route);
  }
  assert.equal((await f.request('/api/terminals', 'POST', [])).status, 400);
  assert.equal((await f.request('/api/files/content', 'POST', {})).status, 404);
  assert.equal((await f.request('/api/terminals/nope/stream')).status, 404);
  assert.equal((await f.request('/api/usage?range=forever')).status, 400);
});

test('files: lazy sorted tree, text/binary/raw, create/save/conflict/rename/trash/permanent delete', async t => {
  const f = await fixture(t);
  for (const name of ['z-dir', '.hidden-dir']) fs.mkdirSync(path.join(f.root, name));
  for (const name of ['a.txt', '.hidden']) fs.writeFileSync(path.join(f.root, name), 'hello\n');
  let result = await f.request(f.query('/api/files/tree'));
  assert.deepEqual(result.body.entries.map(e => e.name), ['z-dir', '.hidden-dir', 'a.txt', '.hidden']);
  assert.ok(result.body.entries.every(e => typeof e.mtime === 'number' && typeof e.size === 'number'));
  result = await f.request(f.query('/api/files/content', { path: 'a.txt' }));
  assert.equal(result.body.text, 'hello\n'); const mtime = result.body.mtime;
  assert.equal((await f.request('/api/files/content', 'PUT', { root: f.root, path: 'a.txt', text: 'new', expectedMtime: mtime - 1 })).status, 409);
  const saved = await f.request('/api/files/content', 'PUT', { root: f.root, path: 'a.txt', text: 'new', expectedMtime: mtime });
  assert.equal(saved.status, 200); assert.equal(saved.body.text, 'new');
  assert.equal((await f.request('/api/files/content', 'PUT', { root: f.root, path: 'a.txt', text: 'new' })).status, 400);
  for (const [name, bytes] of [['binary.bin', Buffer.from([0, 1])], ['invalid.txt', Buffer.from([255])], ['large.txt', Buffer.alloc(2 * 1024 * 1024 + 1, 65)]]) {
    fs.writeFileSync(path.join(f.root, name), bytes);
    const content = (await f.request(f.query('/api/files/content', { path: name }))).body;
    assert.equal(content.encoding, 'binary'); assert.equal(content.size, bytes.length); assert.equal(content.text, undefined);
  }
  const png = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]); fs.writeFileSync(path.join(f.root, 'image.png'), png);
  const raw = await fetch(f.base + f.query('/api/files/raw', { path: 'image.png' }), { headers: f.headers });
  assert.equal(raw.headers.get('content-type'), 'image/png'); assert.deepEqual(Buffer.from(await raw.arrayBuffer()), png);
  assert.equal((await f.request(f.query('/api/files/raw', { path: 'a.txt' }))).status, 415);
  assert.equal((await f.request('/api/files', 'POST', { root: f.root, path: 'new-dir', type: 'dir' })).status, 201);
  assert.equal((await f.request('/api/files', 'POST', { root: f.root, path: 'new-dir/new.txt', type: 'file' })).status, 201);
  assert.equal((await f.request('/api/files', 'POST', { root: f.root, path: 'a.txt', type: 'file' })).status, 409);
  assert.equal((await f.request('/api/files/rename', 'POST', { root: f.root, from: 'new-dir/new.txt', to: 'a.txt' })).status, 409);
  assert.deepEqual((await f.request('/api/files/rename', 'POST', { root: f.root, from: 'new-dir/new.txt', to: 'renamed.txt' })).body, { ok: true, path: 'renamed.txt' });
  const deleted = await f.request(f.query('/api/files', { path: 'renamed.txt' }), 'DELETE');
  assert.match(deleted.body.trashedTo, /^\.turbo-trash\//); assert.ok(fs.existsSync(path.join(f.root, deleted.body.trashedTo)));
  assert.equal((await f.request(f.query('/api/files', { path: 'new-dir', permanent: 'true' }), 'DELETE')).body.trashedTo, null);
  assert.equal(fs.existsSync(path.join(f.root, 'new-dir')), false);
});

test('files: 2 MB saves including JSON escaping, concurrent stale save, bounded name/content search', async t => {
  const f = await fixture(t), target = path.join(f.root, 'text.txt');
  fs.writeFileSync(target, 'initial');
  const initial = (await f.request(f.query('/api/files/content', { path: 'text.txt' }))).body;
  const results = await Promise.all(['first', 'second'].map(text => f.request('/api/files/content', 'PUT', { root: f.root, path: 'text.txt', text, expectedMtime: initial.mtime })));
  assert.deepEqual(results.map(r => r.status).sort(), [200, 409]);
  const text = '\u0001'.repeat(2 * 1024 * 1024);
  assert.equal((await f.request('/api/files/content', 'PUT', { root: f.root, path: 'text.txt', text, expectedMtime: results.find(r => r.status === 200).body.mtime })).status, 200);
  fs.writeFileSync(target, Array.from({ length: 250 }, (_, i) => `find me ${i}`).join('\n'));
  const search = (await f.request(f.query('/api/files/search', { q: 'FIND', mode: 'content' }))).body;
  assert.equal(search.hits.length, 200); assert.equal(search.truncated, true);
  assert.deepEqual(search.hits[0], { path: 'text.txt', line: 1, column: 1, text: 'find me 0' });
  assert.deepEqual((await f.request(f.query('/api/files/search', { q: '.txt' }))).body.hits, [{ path: 'text.txt' }]);
  assert.equal((await f.request(f.query('/api/files/search', { q: 'x', mode: 'invalid' }))).status, 400);
});

test('project confinement rejects traversal, absolute paths, symlinks and hardlink writes', async t => {
  const f = await fixture(t), outside = path.join(f.dir, 'outside'); fs.mkdirSync(outside); fs.writeFileSync(path.join(outside, 'secret.txt'), 'secret');
  for (const value of ['../outside/secret.txt', 'safe/../../outside', '/etc/passwd', 'C:/Windows/win.ini', '\\server\\share', 'folder\\..\\secret', path.join(outside, 'secret.txt')]) {
    assert.ok((await f.request(f.query('/api/files/content', { path: value }))).status >= 400, value);
    assert.ok((await f.request('/api/files', 'POST', { root: f.root, path: value, type: 'file' })).status >= 400, value);
    assert.ok((await f.request('/api/terminals', 'POST', { root: f.root, cwd: value })).status >= 400, value);
  }
  assert.equal((await f.request(f.query('/api/files', { path: '.' }), 'DELETE')).status, 400);
  assert.equal((await f.request('/api/terminals', 'POST', { cwd: outside })).status, 403);
  fs.symlinkSync(outside, path.join(f.root, 'link'), process.platform === 'win32' ? 'junction' : 'dir');
  assert.equal((await f.request(f.query('/api/files/content', { path: 'link/secret.txt' }))).status, 403);
  assert.equal((await f.request('/api/files', 'POST', { root: f.root, path: 'link/new', type: 'file' })).status, 403);
  assert.equal((await f.request('/api/files/rename', 'POST', { root: f.root, from: 'link', to: 'elsewhere' })).status, 403);
  assert.equal((await f.request('/api/terminals', 'POST', { root: f.root, cwd: 'link' })).status, 403);
  assert.equal((await f.request(f.query('/api/files/tree'))).body.entries.find(e => e.name === 'link').type, 'symlink');
  assert.deepEqual((await f.request(f.query('/api/files/search', { q: 'secret', mode: 'content' }))).body.hits, []);
  await assert.rejects(projectRoot(path.join(f.root, 'link')), /Symlink/);
  await assert.rejects(confined(f.root, 'link/secret.txt'), /Symlink/);
  fs.linkSync(path.join(outside, 'secret.txt'), path.join(f.root, 'hard.txt'));
  const hard = (await f.request(f.query('/api/files/content', { path: 'hard.txt' }))).body;
  assert.equal((await f.request('/api/files/content', 'PUT', { root: f.root, path: 'hard.txt', text: 'oops', expectedMtime: hard.mtime })).status, 403);
  assert.equal(fs.readFileSync(path.join(outside, 'secret.txt'), 'utf8'), 'secret');
});

test('explicit root must resolve inside a known project root', async t => {
  const f = await fixture(t), outside = path.join(f.dir, 'outside'); fs.mkdirSync(outside); fs.writeFileSync(path.join(outside, 'secret.txt'), 'secret');
  const before = f.calls.length;
  for (const root of [outside, f.dir, path.parse(f.dir).root, path.join(f.home, '..', 'outside')]) {
    const status = (await f.request(`/api/files/content?${new URLSearchParams({ root, path: 'secret.txt' })}`)).status;
    assert.ok(status === 403 || status === 400, `${root}: ${status}`);
    assert.ok((await f.request('/api/files', 'POST', { root, path: 'planted.txt', type: 'file' })).status >= 400, root);
    assert.ok((await f.request('/api/terminals', 'POST', { root })).status >= 400, root);
  }
  assert.equal(f.calls.length, before, 'rejected roots never reach the worker');
  assert.ok(!fs.existsSync(path.join(outside, 'planted.txt')));
  // The default cwd and folders inside it stay usable.
  assert.equal((await f.request(f.query('/api/files/tree'))).status, 200);
  assert.equal((await f.request(`/api/files/tree?${new URLSearchParams({ root: f.home })}`)).status, 200);
  assert.throws(() => assertKnownRoot(outside, [f.home]), /known project/);
  assert.throws(() => assertKnownRoot(`${f.home}-evil`, [f.home]), /known project/);
  assert.equal(assertKnownRoot(f.root, [f.home]), f.root);
});

test('git: discovery, status, stage/unstage/discard, diff, commits/log/show and branches', async t => {
  const f = await fixture(t); repo(f.root);
  fs.writeFileSync(path.join(f.root, 'file with spaces.txt'), 'one\n');
  const request = (action, method = 'GET', body = {}) => method === 'GET' ? f.request(f.query(`/api/git/${action}`, { repo: '', ...body })) : f.request(`/api/git/${action}`, method, { root: f.root, repo: '', ...body });
  assert.equal((await request('status')).body.branch, 'main');
  assert.deepEqual((await request('log')).body, []);
  assert.equal((await request('status')).body.untracked[0].path, 'file with spaces.txt');
  assert.equal((await request('stage', 'POST', { paths: ['file with spaces.txt'] })).status, 200);
  assert.equal((await request('status')).body.staged[0].status, 'A');
  assert.equal((await request('unstage', 'POST', { paths: ['file with spaces.txt'] })).status, 200);
  assert.equal((await request('status')).body.staged.length, 0);
  await request('stage', 'POST', { paths: ['file with spaces.txt'] });
  const commit = await request('commit', 'POST', { message: 'First commit\n\nDescription' });
  assert.equal(commit.status, 200, JSON.stringify(commit)); assert.match(commit.body.hash, /^[a-f0-9]{40}$/);
  fs.writeFileSync(path.join(f.root, 'file with spaces.txt'), 'two\n');
  assert.match((await request('diff', 'GET', { path: 'file with spaces.txt' })).body, /\+two/);
  assert.equal((await request('status')).body.unstaged[0].status, 'M');
  assert.equal((await f.request(f.query('/api/files/tree'))).body.entries.find(e => e.name === 'file with spaces.txt').gitStatus, 'M');
  await request('stage', 'POST', { paths: ['file with spaces.txt'] });
  assert.match((await request('diff', 'GET', { staged: 'true' })).body, /\+two/);
  await request('unstage', 'POST', { paths: ['file with spaces.txt'] });
  assert.equal((await request('discard', 'POST', { paths: ['file with spaces.txt'] })).status, 200);
  assert.equal(fs.readFileSync(path.join(f.root, 'file with spaces.txt'), 'utf8'), 'one\n');
  const log = (await request('log', 'GET', { limit: 50 })).body;
  assert.equal(log[0].subject, 'First commit'); assert.equal(log[0].author, 'Test'); assert.ok(log[0].date); assert.equal(typeof log[0].refs, 'string');
  assert.match((await request('show', 'GET', { hash: commit.body.hash })).body, /\+one/);
  assert.equal((await request('checkout', 'POST', { branch: 'topic', create: true })).status, 200);
  assert.equal((await request('branches')).body.find(b => b.current).name, 'topic');
  assert.equal((await request('checkout', 'POST', { branch: 'main' })).status, 200);
  fs.mkdirSync(path.join(f.root, 'nested')); repo(path.join(f.root, 'nested'));
  assert.deepEqual((await request('repos')).body.repos.map(r => r.path), ['', 'nested']);
  for (const paths of [['../bad'], ['/etc/passwd'], [':(glob)*'], ['.git/config'], []]) assert.ok((await request('stage', 'POST', { paths })).status >= 400);
  assert.equal((await request('show', 'GET', { hash: '--output=/tmp/nope' })).status, 400);
  assert.equal((await request('checkout', 'POST', { branch: '--orphan=bad' })).status, 400);
  assert.equal((await request('diff', 'GET', { staged: 'wrong' })).status, 400);
  assert.equal((await request('log', 'GET', { limit: 100000 })).status, 400);
});

test('git: nul status parsing preserves renamed paths and conflicts, network actions use unprivileged v2 jobs', async t => {
  const parsed = parseStatus(['# branch.head main', '# branch.upstream origin/main', '# branch.ab +2 -3', '2 R. N... 100644 100644 100644 abc def R100 new name', 'old name', 'u UU N... 100644 100644 100644 100644 a b c conflict.txt', ''].join('\0'));
  assert.equal(parsed.ahead, 2); assert.equal(parsed.behind, 3); assert.equal(parsed.upstream, 'origin/main');
  assert.deepEqual(parsed.staged[0], { path: 'new name', status: 'R', originalPath: 'old name' });
  assert.deepEqual(parsed.conflicts[0], { path: 'conflict.txt', status: 'U' });
  const f = await fixture(t); repo(f.root);
  for (const action of ['fetch', 'pull', 'push']) {
    const result = await f.request(`/api/git/${action}`, 'POST', { root: f.root, repo: '' });
    assert.equal(result.status, 202); assert.equal(result.body.kind, `git.${action}`); assert.equal(result.body.state, 'running');
    const child = f.children.at(-1);
    assert.equal(child.opts.env.USER, 'thanh'); assert.equal(child.opts.env.HOME, f.home); assert.equal(child.opts.env.TURBO_ANDROID_TOKEN, '');
    assert.ok(child.args.includes('--git-job'));
    child.stdout.write('working\n');
    assert.ok((await f.request(`/api/jobs/${result.body.id}`)).body.lines.includes('working'));
    assert.equal((await f.request(`/api/jobs/${result.body.id}`, 'DELETE')).body.state, 'error');
  }
  fs.mkdirSync(path.join(f.root, 'bad')); fs.writeFileSync(path.join(f.root, 'bad/.git'), `gitdir: ${f.root}/.git`);
  assert.equal((await f.request(f.query('/api/git/status', { repo: 'bad' }))).status, 400);
  fs.symlinkSync(f.root, path.join(f.home, 'repo-link'), process.platform === 'win32' ? 'junction' : 'dir');
  assert.equal((await f.request(`/api/git/status?root=${encodeURIComponent(f.home)}&repo=repo-link`)).status, 403);
});

test('terminals: round trip raw/control input, base64 SSE replay, resizing, capacity, lifecycle and audit privacy', async t => {
  const f = await fixture(t);
  const created = await f.request('/api/terminals', 'POST', { root: f.root, cwd: '', cols: 100, rows: 40 });
  assert.equal(created.status, 201); const id = created.body.id, child = f.children[0];
  assert.equal(child.opts.env.USER, 'thanh'); assert.equal(child.opts.env.TERM, 'xterm-256color'); assert.equal(child.opts.env.COLUMNS, '100');
  assert.ok(child.args.includes('--terminal'));
  let pending = '', messages = [];
  child.stdin.on('data', chunk => { pending += chunk; let end; while ((end = pending.indexOf('\n')) >= 0) { const message = JSON.parse(pending.slice(0, end)); pending = pending.slice(end + 1); messages.push(message); if (message.type === 'input') child.stdout.write(Buffer.from(message.data)); } });
  const data = 'echo bí mật\r\n\u0003\u001b[A';
  assert.equal((await f.request(`/api/terminals/${id}/input`, 'POST', { data })).status, 200);
  assert.deepEqual(messages[0], { type: 'input', data });
  assert.equal((await f.request(`/api/terminals/${id}/resize`, 'POST', { cols: 120, rows: 50 })).status, 200);
  assert.deepEqual(messages[1], { type: 'resize', cols: 120, rows: 50 });
  const listing = (await f.request('/api/terminals')).body[0]; assert.equal(listing.cwd, f.root); assert.equal(listing.cols, 120);
  const controller = new AbortController();
  const stream = await fetch(`${f.base}/api/terminals/${id}/stream?since=0`, { headers: f.headers, signal: controller.signal });
  assert.equal(stream.headers.get('content-type'), 'text/event-stream');
  const reader = stream.body.getReader(); let text = '';
  while (!text.includes('"type":"output"')) text += new TextDecoder().decode((await reader.read()).value);
  const event = JSON.parse(text.split('\n').find(line => line.startsWith('data: ')).slice(6));
  assert.equal(Buffer.from(event.data, 'base64').toString('utf8'), data); assert.equal(event.seq, 1);
  controller.abort(); await reader.cancel().catch(() => {});
  assert.equal((await f.request(`/api/terminals/${id}/resize`, 'POST', { cols: '80', rows: 24 })).status, 400);
  assert.equal((await f.request(`/api/terminals/${id}/stream?since=999`)).status, 400);
  for (let i = 0; i < 3; i++) assert.equal((await f.request('/api/terminals', 'POST', { root: f.root })).status, 201);
  assert.equal((await f.request('/api/terminals', 'POST', { root: f.root })).status, 409);
  assert.equal((await f.request(`/api/terminals/${id}`, 'DELETE')).status, 200);
  assert.equal((await f.request(`/api/terminals/${id}/input`, 'POST', { data: 'x' })).status, 409);
  const replay = await fetch(`${f.base}/api/terminals/${id}/stream?since=1`, { headers: f.headers });
  const replayText = await replay.text(); assert.match(replayText, /"type":"exit"/); assert.doesNotMatch(replayText, /"type":"output"/);
  assert.equal((await f.request('/api/terminals', 'POST', { root: f.root })).status, 201);
  const audit = fs.readFileSync(path.join(f.dir, 'audit.jsonl'), 'utf8');
  assert.match(audit, /terminal_start/); assert.match(audit, /terminal_stop/); assert.doesNotMatch(audit, /bí mật|echo|\\u0003/);
});

test('terminals: idle expiry, bounded replay gap and shutdown stop children', async t => {
  const f = await fixture(t, { terminalIdleMs: 80 });
  const id = (await f.request('/api/terminals', 'POST', { root: f.root })).body.id;
  const child = f.children[0];
  for (let i = 0; i < 1100; i++) child.stdout.write('x');
  await delay(120);
  assert.deepEqual((await f.request('/api/terminals')).body, []);
  assert.equal((await f.request('/api/terminals?all=1')).body[0].state, 'exited'); assert.ok(child.signal);
  const stream = await fetch(`${f.base}/api/terminals/${id}/stream`, { headers: f.headers });
  assert.match(await stream.text(), /"type":"reset"/);
  await f.request('/api/terminals', 'POST', { root: f.root }); f.daemon.shutdown(); assert.ok(f.children[1].signal);
});

test('usage: fixture parsers, ranges, model/day aggregation, no auth data and 60-second cache', async t => {
  const f = await fixture(t), now = new Date().toISOString(), yesterday = new Date(Date.now() - 86400000).toISOString();
  const tokenRow = (input, output, cache) => ({ timestamp: now, type: 'event_msg', payload: { type: 'token_count', info: { total_token_usage: { input_tokens: input, output_tokens: output, cached_input_tokens: cache } }, rate_limits: { primary: { used_percent: 20, resets_at: 1800000000, window_minutes: 300 } } } });
  writeJsonl(path.join(f.home, '.codex/sessions/2026/rollout-test.jsonl'), [tokenRow(10, 2, 3), tokenRow(10, 2, 3), tokenRow(15, 4, 5)]);
  writeJson(path.join(f.home, '.codex/auth.json'), { access_token: 'NEVER_RETURN_ME' });
  const claude = (id, date, count) => ({ type: 'assistant', timestamp: date, message: { id, model: 'test-model', usage: { input_tokens: count, output_tokens: 2, cache_read_input_tokens: 3, cache_creation_input_tokens: 1 } } });
  writeJsonl(path.join(f.home, '.claude/projects/p/log.jsonl'), [claude('a', now, 7), claude('a', now, 9), claude('b', yesterday, 4)]);
  writeJson(path.join(f.home, '.local/share/opencode/storage/message/s/m.json'), { role: 'assistant', time: { created: Date.now() }, modelID: 'free', tokens: { input: 6, output: 3, cache: { read: 2, write: 1 } }, cost: 0 });
  writeJsonl(path.join(f.dir, 'sessions/own.jsonl'), [{ _meta: true, agent: 'claude', model: 'test-model' }, { type: 'result', ts: now, inputTokens: 5, outputTokens: 8, costUsd: 0.12, numTurns: 1 }]);
  writeJsonl(path.join(f.dir, 'sessions/agy.jsonl'), [{ _meta: true, agent: 'agy', model: 'gemini-4-argon-medium' }, { type: 'result', ts: now, inputTokens: 4, outputTokens: 8, cachedInputTokens: 2, costUsd: 0, numTurns: 1 }]);
  const usage = await f.request('/api/usage?range=7d'); assert.equal(usage.status, 200);
  const cards = Object.fromEntries(usage.body.agents.map(card => [card.id, card]));
  assert.deepEqual(cards.codex.tokens, { input: 15, output: 4, cache: 5 }); assert.equal(cards.codex.limits[0].usedPercent, 20);
  assert.deepEqual(cards.claude.tokens, { input: 13, output: 4, cache: 8 }); assert.equal(cards.claude.byDay.length, 2); assert.equal(cards.claude.byModel[0].model, 'test-model');
  assert.deepEqual(cards.agy.tokens, { input: 4, output: 8, cache: 2 }); assert.deepEqual(cards.agy.limits, []); assert.equal(cards.opencode.costUsd, 0);
  assert.equal(cards['turbo-android:claude'].costUsd, 0.12); assert.equal(cards['turbo-android:claude'].turns, 1);
  assert.doesNotMatch(JSON.stringify(usage.body), /NEVER_RETURN_ME|access_token/);
  assert.deepEqual((await f.request('/api/usage?range=7d')).body, usage.body);
  assert.equal(f.calls.filter(c => c.kind === 'usage').length, 1);
  const today = (await f.request('/api/usage?range=today')).body.agents.find(c => c.id === 'claude'); assert.equal(today.tokens.input, 9);
  assert.equal((await f.request('/api/usage?range=30d')).status, 200);
  assert.equal(codexEvents([tokenRow(5, 1, 2), tokenRow(5, 1, 2)]).events.length, 1);
  assert.equal(claudeEvents([claude('a', now, 1), claude('a', now, 2)]).length, 1);
  assert.deepEqual(agyEvents([]), []);
  assert.equal(usageCard('x', 'fixture', [{ date: now, tokens: { input: -1, output: Infinity } }], 'today', now).tokens.input, 0);
  assert.deepEqual(parseOpenCodeStats('│ Input Tokens 1.2K │\n│ Output Tokens 300 │\n│ Cache Read 10 │\n│ Cache Write 2 │\n│ Total Cost $0.00 │'), { tokens: { input: 1200, output: 300, cache: 12 }, cost: 0 });
  assert.equal(parseOpenCodeStats('unrecognised output'), null);
});

test('worker boundary preserves HTTP errors and sends no credentials; default and registered project selection', async t => {
  const workers = [];
  const f = await fixture(t, { v3Operation: undefined, managementSpawn(command, args, opts) {
    const child = fakeChild(command, args, opts); workers.push(child);
    let input = '';
    child.stdin.on('data', chunk => { input += chunk; });
    child.stdin.on('end', async () => {
      try { child.stdout.write(JSON.stringify({ value: await operation(JSON.parse(input)) })); }
      catch (err) { child.stdout.write(JSON.stringify({ error: err.message, status: err.status || 400 })); }
      child.close(0);
    });
    return child;
  } });
  t.after(() => workers.forEach(child => { child.stdin.destroy(); child.stdout.destroy(); child.stderr.destroy(); }));
  fs.writeFileSync(path.join(f.root, 'a'), 'text');
  await f.request('/api/projects', 'POST', { path: f.root });
  await f.request('/api/settings', 'PATCH', { defaultCwd: f.root });
  assert.equal((await f.request('/api/files/content?path=a')).body.text, 'text');
  assert.equal((await f.request('/api/files/content', 'PUT', { path: 'a', text: 'oops', expectedMtime: 0 })).status, 409);
  assert.equal((await f.request('/api/terminals', 'POST', { cwd: f.root })).status, 201);
  for (const child of workers) {
    assert.equal(child.opts.env.USER, 'thanh'); assert.equal(child.opts.env.HOME, f.home);
    assert.equal(child.opts.env.TURBO_ANDROID_TOKEN, ''); assert.ok(child.args.some(arg => arg.endsWith('v3-worker.mjs')));
    assert.equal(child.opts.shell, undefined);
  }
  repo(f.root);
  assert.equal((await f.request(`/api/git/status?repo=${encodeURIComponent(f.root)}`)).body.branch, 'main');
});

test('git stages removed parent directories, uses literal pathspecs, and caps diff output', async t => {
  const f = await fixture(t); repo(f.root);
  fs.mkdirSync(path.join(f.root, 'gone')); fs.writeFileSync(path.join(f.root, 'gone/file'), 'before');
  fs.writeFileSync(path.join(f.root, '[literal].txt'), 'one'); fs.writeFileSync(path.join(f.root, 'large'), 'small\n');
  git(f.root, 'add', '.'); git(f.root, 'commit', '-m', 'base');
  fs.rmSync(path.join(f.root, 'gone'), { recursive: true });
  assert.equal((await f.request('/api/git/stage', 'POST', { root: f.root, paths: ['gone/file'] })).status, 200);
  const status = (await f.request(f.query('/api/git/status'))).body;
  assert.deepEqual(status.staged, [{ path: 'gone/file', status: 'D' }]);
  fs.writeFileSync(path.join(f.root, '[literal].txt'), 'two');
  assert.equal((await f.request('/api/git/stage', 'POST', { root: f.root, paths: ['[literal].txt'] })).status, 200);
  fs.writeFileSync(path.join(f.root, 'large'), 'large line\n'.repeat(120000));
  const diff = await f.request(f.query('/api/git/diff', { path: 'large' }));
  assert.equal(diff.status, 200); assert.equal(Buffer.byteLength(diff.body), 1024 * 1024);
  fs.symlinkSync(f.home, path.join(f.root, 'escape'), process.platform === 'win32' ? 'junction' : 'dir');
  assert.equal((await f.request('/api/git/stage', 'POST', { root: f.root, paths: ['escape'] })).status, 403);
});

test('daily tools: read-only system counters and ports filtered by process UID', async t => {
  const listing = 'LISTEN 0 128 127.0.0.1:3000 0.0.0.0:* users:(("node",pid=12,fd=4))\nLISTEN 0 128 [::]:8080 [::]:* users:(("root-server",pid=1,fd=5))\nLISTEN 0 128 0.0.0.0:4000 0.0.0.0:*\n';
  const ports = await parseOwnPorts(listing, 10297, async pid => pid === 12 ? 10297 : 0);
  assert.deepEqual(ports, [{ host: '127.0.0.1', port: 3000, pids: [12], url: 'http://127.0.0.1:3000' }]);
  assert.deepEqual(await parseOwnPorts(listing, 0, () => 0), []);
  const f = await fixture(t, { v3Operation: request => request.kind === 'ports' ? { ports, source: 'fixture', note: '' } : operation(request) });
  assert.equal((await f.request('/api/system', 'GET', undefined, 'bad')).status, 401);
  assert.equal((await f.request('/api/ports', 'GET', undefined, 'bad')).status, 401);
  const system = (await f.request('/api/system')).body;
  assert.ok(system.cpu.logicalCpus > 0); assert.ok(system.memory.totalBytes > 0); assert.ok(system.uptimeSeconds >= 0);
  assert.deepEqual(system.storage.map(item => item.path), ['/data', '/sdcard']); assert.ok(Object.hasOwn(system.battery, 'percent'));
  assert.deepEqual((await f.request('/api/ports')).body.ports, ports);
});

test('creating a file in a missing sub-folder creates the parents inside the project', async () => {
  const fsp = await import('node:fs/promises');
  const os = await import('node:os');
  const pathm = await import('node:path');
  const { fileOperation } = await import('../daemon/v3-files.mjs');
  const root = await fsp.mkdtemp(pathm.join(os.tmpdir(), 'v3-mkdir-'));
  const res = await fileOperation({ action: 'create', root, path: 'notes/deep/todo.md', type: 'file' });
  assert.equal(res.path, 'notes/deep/todo.md');
  assert.equal(await fsp.readFile(pathm.join(root, 'notes', 'deep', 'todo.md'), 'utf8'), '');
  await assert.rejects(fileOperation({ action: 'create', root, path: '../escape.md', type: 'file' }));
});


test('Claude rate_limit_event windows become usage limits with percent and reset time', async () => {
  const { claudeLimitsFrom } = await import('../daemon/v3-usage.mjs');
  const { mapClaudeStreamLine } = await import('../daemon/adapters/claude.mjs');
  const info = { status: 'allowed', unifiedWindows: { five_hour: { utilization: 0.28, resetsAt: 1795058400, status: 'allowed' }, seven_day: { utilization: 0.65, resetsAt: 1795179600, status: 'allowed' }, bogus: { utilization: 'x' } } };
  const limits = claudeLimitsFrom(info);
  assert.deepEqual(limits.map(l => [l.label, l.usedPercent]), [['5 giờ', 28], ['7 ngày', 65]]);
  assert.equal(limits[0].resetsAt, new Date(1795058400 * 1000).toISOString());
  const mapped = mapClaudeStreamLine(JSON.stringify({ type: 'rate_limit_event', rate_limit_info: info, session_id: 's1' }));
  assert.equal(mapped.events[0].type, 'rate_limit');
  const result = mapClaudeStreamLine(JSON.stringify({ type: 'result', usage: { input_tokens: 2, cache_read_input_tokens: 100, cache_creation_input_tokens: 50, output_tokens: 4 }, modelUsage: { m: { contextWindow: 1000000 } } }));
  assert.equal(result.events[0].contextTokens, 156);
  assert.equal(result.events[0].contextWindow, 1000000);
});

test('agy /usage screen text becomes per-group 5h and weekly limits', async () => {
  const { agyLimitsFrom } = await import('../daemon/v3-usage.mjs');
  const now = Date.parse('2026-11-19T05:00:00Z');
  const screen = `Models & Quota
  Account: someone
GEMINI MODELS
  Models within this group: Gemini 4 Neon
  Weekly Limit Remaining
[████░░] 85.97%
Refreshes in 138h 52m
  Five Hour Limit Remaining
[████░░] 82.01%
Refreshes in 1h 36m
CLAUDE AND GPT MODELS
  Models within this group: Claude Opus 5.5
[██████] 100.00%
Quota available`;
  const limits = agyLimitsFrom(screen, now);
  assert.deepEqual(limits.map(l => [l.label, l.usedPercent]), [['Gemini · 7 ngày', 14.03], ['Gemini · 5 giờ', 17.99], ['Claude + GPT · hạn mức', 0]]);
  assert.equal(limits[1].resetsAt, new Date(now + 96 * 60000).toISOString());
  assert.equal(limits[2].resetsAt, null);
});

test('Claude running total becomes per-turn cost; live context comes from the last API call', async () => {
  const { turnCostFrom, normalizeClaudeResultCosts, mapClaudeStreamLine } = await import('../daemon/adapters/claude.mjs');
  assert.equal(turnCostFrom(358.738, 358.428), 0.31);
  assert.equal(turnCostFrom(0.4, undefined), 0.4);
  assert.equal(turnCostFrom(356.04, undefined), null);
  assert.equal(turnCostFrom(0.2, 3), 0.2);
  const rows = [{ type: 'result', costUsd: 356.042, contextTokens: 2130000, contextWindow: 1000000 }, { type: 'user_text' }, { type: 'result', costUsd: 357.68 }];
  assert.equal(normalizeClaudeResultCosts(rows), 357.68);
  assert.equal(rows[0].costUsd, null);
  assert.equal(rows[0].contextTokens, undefined);
  assert.equal(rows[2].costUsd, 1.638);
  const mapped = mapClaudeStreamLine(JSON.stringify({ type: 'assistant', message: { content: [{ type: 'text', text: 'hi' }], usage: { input_tokens: 6, cache_read_input_tokens: 210000, cache_creation_input_tokens: 1500, output_tokens: 400 } } }));
  assert.equal(mapped.contextNow, 211506);
});
