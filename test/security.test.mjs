import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { EventEmitter, once } from 'node:events';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import readline from 'node:readline';
import { PassThrough } from 'node:stream';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { createAuditLog, verifyAuditChain } from '../daemon/audit-log.mjs';
import { createAndroidTools, parseUiTreeXml } from '../daemon/android-tools.mjs';
import { createDaemon, evaluatePolicy, safeTokenEqual } from '../daemon/turbo-android-d.mjs';
import { callDaemonInternalTool } from '../mcp/android-mcp.mjs';

function tempDir(t, cleanup = true) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-security-'));
  if (cleanup) t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
}

async function fixture(t, options = {}) {
  const dir = tempDir(t, false);
  const children = [];
  const calls = [];
  const appToken = 'app-test-secret';
  const auditPath = path.join(dir, 'audit.jsonl');
  const daemon = createDaemon({
    appToken, auditPath, sessionsDir: path.join(dir, 'sessions'),
    agents: [], approvalTimeoutMs: 1000,
    androidTools: {
      async executeTool(name, args) {
        calls.push({ name, args });
        return { content: [{ type: 'text', text: 'done' }], isError: false };
      }
    },
    spawn(command, args, opts) {
      const child = new EventEmitter();
      Object.assign(child, {
        stdin: new PassThrough(), stdout: new PassThrough(), stderr: new PassThrough(),
        exitCode: null, killed: false, command, args, opts,
        kill() { this.killed = true; this.exitCode = 0; this.emit('close', 0, 'SIGINT'); }
      });
      children.push(child);
      return child;
    },
    ...options
  });
  const server = http.createServer(daemon.handleRequest);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  t.after(async () => {
    for (const child of children) {
      child.kill();
      child.stdin.destroy(); child.stdout.destroy(); child.stderr.destroy();
    }
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
    fs.rmSync(dir, { recursive: true, force: true });
  });
  async function request(route, { method = 'GET', token = appToken, session, body } = {}) {
    const response = await fetch(baseUrl + route, {
      method,
      headers: {
        Authorization: `Bearer ${token}`, 'Content-Type': 'application/json',
        ...(session === undefined ? {} : { 'X-Turbo-Session': session })
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) })
    });
    return { status: response.status, body: await response.json() };
  }
  async function newSession() {
    const { body: session } = await request('/api/sessions', { method: 'POST', body: { cwd: dir } });
    assert.equal((await request(`/api/sessions/${session.id}/messages`, {
      method: 'POST', body: { text: 'test' }
    })).status, 202);
    return session.id;
  }
  const sessionId = await newSession();
  const mcpToken = children[0].opts.env.TURBO_ANDROID_TOKEN;
  return { dir, auditPath, appToken, mcpToken, sessionId, baseUrl, children, calls, daemon,
    request, newSession, audit: () => fs.readFileSync(auditPath, 'utf8').trim().split('\n').filter(Boolean).map(JSON.parse) };
}

test('MCP token is restricted to POST /internal/tool; app token retains API access', async (t) => {
  const f = await fixture(t);
  assert.match(f.mcpToken, /^[0-9a-f]{64}$/);
  assert.notEqual(f.mcpToken, f.appToken);
  for (const [method, route] of [
    ['POST', '/api/approvals/x'], ['GET', '/api/approvals'], ['GET', '/api/audit/verify'],
    ['GET', '/api/sessions'], ['GET', '/api/screen.png'], ['GET', '/internal/tool'], ['POST', '/other']
  ]) {
    assert.equal((await f.request(route, { method, token: f.mcpToken })).status, 403);
  }
  assert.equal((await f.request('/api/approvals/x', { method: 'POST' })).status, 404);
  assert.equal((await f.request('/api/approvals')).status, 200);
  assert.equal((await f.request('/api/health', { token: 'wrong' })).status, 401);
  assert.deepEqual((await f.request('/api/audit/verify')).body, { valid: true });
  assert.equal(f.audit().filter((row) => row.type === 'mcp_token_forbidden').length, 7);
  assert.ok(!fs.readFileSync(f.auditPath, 'utf8').includes(f.mcpToken));
  const second = await fixture(t);
  assert.notEqual(f.mcpToken, second.mcpToken, 'token rotates on daemon restart');
});

test('Claude child gets scoped credentials and session; installer stores only URL in config', async (t) => {
  const f = await fixture(t);
  const child = f.children[0];
  assert.equal(child.opts.env.TURBO_SESSION_ID, f.sessionId);
  assert.ok(!Object.values(child.opts.env).includes(f.appToken));
  assert.ok(!child.args.join(' ').includes(f.mcpToken));
  const installer = fs.readFileSync(new URL('../scripts/install.sh', import.meta.url), 'utf8');
  const config = JSON.parse(installer.match(/cat > "\$MCP_JSON" <<EOF\n([^\n]+)\nEOF/)[1]);
  assert.deepEqual(config.mcpServers.android.env, { TURBO_ANDROID_URL: 'http://127.0.0.1:8765' });

  // Run the real MCP process with the same env passed to Claude, no Claude/device invocation.
  const mcp = spawn(process.execPath, [fileURLToPath(new URL('../mcp/android-mcp.mjs', import.meta.url))], {
    env: { ...process.env, ...child.opts.env, TURBO_ANDROID_URL: f.baseUrl },
    stdio: ['pipe', 'pipe', 'pipe']
  });
  t.after(() => mcp.kill());
  const lines = readline.createInterface({ input: mcp.stdout });
  t.after(() => lines.close());
  const response = once(lines, 'line');
  mcp.stdin.write(JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call',
    params: { name: 'tap', arguments: { x: 1, y: 2 } } }) + '\n');
  const [line] = await response;
  assert.equal(JSON.parse(line).result.isError, false);
  assert.equal(f.audit().at(-1).session, f.sessionId);
  const closed = once(mcp, 'close');
  mcp.stdin.end();
  await closed;
});

test('MCP session header routes concurrent sessions, rejects missing/unknown IDs, scopes approvals', async (t) => {
  const f = await fixture(t);
  const second = await f.newSession();
  const secondToken = f.children.at(-1).opts.env.TURBO_ANDROID_TOKEN;
  assert.equal(f.children.at(-1).opts.env.TURBO_SESSION_ID, second);
  assert.notEqual(secondToken, f.mcpToken, 'each session gets its own MCP token');
  const tokens = { [f.sessionId]: f.mcpToken, [second]: secondToken };
  const tool = (session, name = 'tap', args = { x: 1, y: 2 }) => f.request('/internal/tool', {
    method: 'POST', token: tokens[session] || f.mcpToken, session, body: { name, args }
  });
  assert.equal((await tool(undefined)).status, 400);
  assert.equal((await tool('missing')).status, 404);
  assert.equal(f.calls.length, 0);
  assert.equal((await callDaemonInternalTool('tap', { x: 1, y: 2 }, {
    baseUrl: f.baseUrl, token: secondToken, sessionId: second
  })).isError, false);
  assert.equal(f.audit().at(-1).session, second);

  const input = { command: 'id' };
  const waitForApproval = async () => {
    for (let i = 0; i < 100 && f.daemon.pendingApprovals.size === 0; i++) {
      await new Promise((resolve) => setTimeout(resolve, 5));
    }
    const approval = [...f.daemon.pendingApprovals.values()][0];
    assert.ok(approval, 'approval must be pending');
    return approval;
  };
  f.children[0].stdout.write(JSON.stringify({ type: 'control_request', request_id: 'permission-1',
    request: { subtype: 'can_use_tool', tool_name: 'mcp__android__root_shell', input } }) + '\n');
  const firstApproval = await waitForApproval();
  await f.request(`/api/approvals/${firstApproval.approvalId}`, { method: 'POST', body: { decision: 'allow' } });
  const otherCall = tool(second, 'root_shell', input);
  const otherApproval = await waitForApproval();
  assert.equal(otherApproval.session, second, 'cannot consume first session approval');
  await f.request(`/api/approvals/${otherApproval.approvalId}`, { method: 'POST', body: { decision: 'deny' } });
  assert.equal((await otherCall).body.isError, true);
  assert.equal((await tool(f.sessionId, 'root_shell', input)).body.isError, false);
  const repeatedCall = tool(f.sessionId, 'root_shell', input);
  const repeatedApproval = await waitForApproval();
  await f.request(`/api/approvals/${repeatedApproval.approvalId}`, { method: 'POST', body: { decision: 'allow' } });
  assert.equal((await repeatedCall).body.isError, false);
  const replay = tool(f.sessionId, 'root_shell', input);
  const replayApproval = await waitForApproval();
  await f.request(`/api/approvals/${replayApproval.approvalId}`, { method: 'POST', body: { decision: 'deny' } });
  assert.equal((await replay).body.isError, true, 'HTTP approvals cannot be replayed');
  assert.ok(f.audit().some((row) => row.type === 'approval_requested' && row.decision === 'ask'));
  assert.ok(f.audit().some((row) => row.type === 'approval_resolved' && row.decision === 'allow' && row.by === 'user'));
  assert.ok(f.audit().some((row) => row.type === 'approval_resolved' && row.decision === 'deny' && row.by === 'user'));
  assert.deepEqual(verifyAuditChain(f.auditPath), { valid: true });
});

test('MCP token cannot impersonate another session via X-Turbo-Session; weak/empty tokens rejected', async (t) => {
  const f = await fixture(t);
  const second = await f.newSession();
  const before = f.calls.length;
  // Session 1's token claiming session 2 (the old privilege-escalation path) is refused.
  const spoof = await f.request('/internal/tool', {
    method: 'POST', token: f.mcpToken, session: second, body: { name: 'tap', args: { x: 1, y: 2 } }
  });
  assert.equal(spoof.status, 403);
  assert.equal(f.calls.length, before);
  assert.ok(f.audit().some((row) => row.type === 'mcp_token_forbidden' && row.session === f.sessionId));
  // Near-miss, empty and malformed bearers are 401.
  const flipped = f.mcpToken.slice(0, -1) + (f.mcpToken.endsWith('0') ? '1' : '0');
  for (const token of [flipped, '', ' ', f.mcpToken.toUpperCase()]) {
    assert.equal((await f.request('/internal/tool', {
      method: 'POST', token, session: f.sessionId, body: { name: 'tap', args: {} }
    })).status, 401, `token ${JSON.stringify(token)}`);
  }
  // A deleted session's token stops working.
  assert.equal((await f.request(`/api/sessions/${f.sessionId}`, { method: 'DELETE' })).status, 200);
  assert.equal((await f.request('/internal/tool', {
    method: 'POST', token: f.mcpToken, session: f.sessionId, body: { name: 'tap', args: {} }
  })).status, 401);
});

test('SSE replay reads history before headers: unreadable file is JSON 500, missing file falls back', async (t) => {
  const f = await fixture(t);
  const session = f.daemon.sessions.get(f.sessionId);
  assert.ok(session.events.length >= 2);
  const lastSeq = session.events.at(-1).seq;
  session.events = session.events.slice(-1); // keep only the tail in memory, so after=0 replays from disk
  const file = path.join(f.dir, 'sessions', `${f.sessionId}.jsonl`);
  fs.rmSync(file, { force: true });
  fs.mkdirSync(file); // EISDIR on read: used to throw after writeHead(200) and crash the daemon
  const bad = await f.request(`/api/sessions/${f.sessionId}/events?after=0`);
  assert.equal(bad.status, 500);
  assert.match(bad.body.error, /unreadable/);
  fs.rmSync(file, { recursive: true, force: true });
  const controller = new AbortController();
  const res = await fetch(`${f.baseUrl}/api/sessions/${f.sessionId}/events?after=0`, {
    headers: { Authorization: `Bearer ${f.appToken}` }, signal: controller.signal
  });
  assert.equal(res.status, 200);
  const { value } = await res.body.getReader().read();
  assert.match(Buffer.from(value).toString('utf8'), new RegExp(`"seq":${lastSeq}\\b`));
  controller.abort();
  assert.equal((await f.request('/api/approvals')).status, 200, 'daemon still serving');
});

test('token file shorter than 32 characters is refused; safeTokenEqual is exact', (t) => {
  const dir = tempDir(t);
  const tokenPath = path.join(dir, 'token');
  fs.writeFileSync(tokenPath, 'short\n');
  assert.throws(() => createDaemon({ tokenPath, auditPath: path.join(dir, 'audit'), sessionsDir: path.join(dir, 's'), agents: [] }), /at least 32/);
  fs.writeFileSync(tokenPath, '\n');
  assert.throws(() => createDaemon({ tokenPath, auditPath: path.join(dir, 'audit'), sessionsDir: path.join(dir, 's'), agents: [] }), /empty/);
  assert.equal(safeTokenEqual('abc', 'abc'), true);
  assert.equal(safeTokenEqual('abc', 'abcd'), false);
  assert.equal(safeTokenEqual('', ''), false);
  assert.equal(safeTokenEqual(undefined, 'x'), false);
});

test('Write through a symlink escaping cwd asks, including nonexistent descendants', (t) => {
  const dir = tempDir(t);
  const cwd = path.join(dir, 'repo');
  const outside = path.join(dir, 'outside');
  fs.mkdirSync(cwd); fs.mkdirSync(outside);
  fs.writeFileSync(path.join(outside, 'existing.txt'), 'outside');
  try {
    fs.symlinkSync(outside, path.join(cwd, 'escape'), 'dir');
    fs.symlinkSync(cwd, path.join(dir, 'repo-alias'), 'dir');
    fs.symlinkSync(path.join(dir, 'missing'), path.join(cwd, 'dangling'), 'dir');
  } catch (err) {
    if (process.platform === 'win32') return t.skip(`Windows symlink creation unavailable: ${err.code}`);
    throw err;
  }
  for (const target of ['escape/existing.txt', 'escape/new/deep/file.txt', 'dangling/new.txt']) {
    assert.equal(evaluatePolicy('Write', { file_path: path.join(cwd, target) }, { cwd }).decision, 'ask');
  }
  assert.equal(evaluatePolicy('Write', { file_path: `${cwd}/escape/../outside-file.txt` }, { cwd }).decision, 'ask');
  assert.equal(evaluatePolicy('Write', { file_path: 'new/deep/file.txt' }, { cwd }).decision, 'allow');
  assert.equal(evaluatePolicy('Edit', { file_path: path.join(cwd, 'inside.txt') }, {
    cwd: path.join(dir, 'repo-alias')
  }).decision, 'allow');
});

test('Windows junction escape also asks without requiring symlink privileges', { skip: process.platform !== 'win32' }, (t) => {
  const dir = tempDir(t);
  const cwd = path.join(dir, 'repo');
  const outside = path.join(dir, 'outside');
  fs.mkdirSync(cwd); fs.mkdirSync(outside);
  fs.symlinkSync(outside, path.join(cwd, 'escape'), 'junction');
  assert.equal(evaluatePolicy('Write', { file_path: 'escape/new/deep/file.txt' }, { cwd }).decision, 'ask');
  assert.equal(evaluatePolicy('Write', { file_path: 'escape/../outside-file.txt' }, { cwd }).decision, 'ask');
  assert.equal(evaluatePolicy('Write', { file_path: 'new/deep/file.txt' }, { cwd }).decision, 'allow');
});

function runnerFor(pkg = 'com.android.settings', xml = '<hierarchy/>') {
  const commands = [];
  return { commands, async hostShell(command) {
    commands.push(command);
    if (command.startsWith('dumpsys window')) return `mCurrentFocus=Window{123 u0 ${pkg}/.Main}`;
    if (command.includes('uiautomator dump')) return xml;
    return '';
  }, async downscalePng() { return Buffer.from('image'); } };
}

test('password XML text is masked and type_text refuses focused password from last tree', async () => {
  const xml = '<hierarchy><node package="com.android.settings" text="private-password" content-desc="private-description" password="true" focused="true" class="android.widget.EditText" bounds="[0,0][20,20]"/></hierarchy>';
  const masked = parseUiTreeXml(xml);
  assert.match(masked, /"••••"/);
  assert.ok(!masked.includes('private-'));
  const runner = runnerFor('com.android.settings', xml);
  const tools = createAndroidTools(runner);
  assert.equal((await tools.executeTool('ui_tree')).isError, false);
  const result = await tools.executeTool('type_text', { text: 'secret' });
  assert.equal(result.isError, true);
  assert.equal(result.decision, 'deny');
  assert.match(result.content[0].text, /mật khẩu/);
  assert.ok(!runner.commands.some((command) => command.startsWith('input text')));
});

test('audit chain detects a middle-line edit at its sequence and continues across restarts', (t) => {
  const auditPath = path.join(tempDir(t), 'audit.jsonl');
  const log = createAuditLog(auditPath);
  log.append({ type: 'approval_requested', summary: 'one' });
  log.append({ type: 'approval_resolved', summary: 'two' });
  const restarted = createAuditLog(auditPath);
  restarted.append({ type: 'tool_executed', summary: 'three', tool: 'screenshot',
    content: [{ type: 'image', data: 'must-not-be-logged' }] });
  assert.deepEqual(verifyAuditChain(auditPath), { valid: true });
  const raw = fs.readFileSync(auditPath, 'utf8');
  assert.ok(!raw.includes('must-not-be-logged'));
  const lines = raw.trimEnd().split('\n');
  assert.equal(JSON.parse(lines[2]).seq, 3);
  const middle = JSON.parse(lines[1]);
  middle.summary = 'tampered';
  lines[1] = JSON.stringify(middle);
  fs.writeFileSync(auditPath, lines.join('\n') + '\n');
  assert.deepEqual(verifyAuditChain(auditPath), { valid: false, brokenAtSeq: 2 });
  assert.throws(() => createAuditLog(auditPath), /seq 2/);
  if (process.platform !== 'win32') assert.equal(fs.statSync(auditPath).mode & 0o777, 0o600);
});

test('deny zones block tap and all specified screen tools before input/capture/dump', async () => {
  for (const pkg of ['com.example.bank', 'com.momo.wallet', 'com.vnid', 'vn.gov.eid',
    'com.example.vneid', 'me.weishu.kernelsu', 'com.rifsxd.ksunext']) {
    const runner = runnerFor(pkg);
    const tools = createAndroidTools(runner);
    for (const name of ['tap', 'swipe', 'type_text', 'screenshot', 'ui_tree']) {
      const result = await tools.executeTool(name, { x: 1, y: 2, text: 'hello' });
      assert.equal(result.isError, true, `${pkg}: ${name}`);
      assert.match(result.content[0].text, /vùng cấm/);
    }
    await assert.rejects(tools.captureScreenPng(), /vùng cấm/);
    assert.ok(runner.commands.every((command) => command.startsWith('dumpsys window')));
  }
});

test('daemon audits policy denial, tool execution, approvals and thumbnail refusal without images', async (t) => {
  const runner = runnerFor('com.example.bank');
  const f = await fixture(t, { androidTools: createAndroidTools(runner) });
  const result = await callDaemonInternalTool('tap', { x: 1, y: 2 }, {
    baseUrl: f.baseUrl, token: f.mcpToken, sessionId: f.sessionId
  });
  assert.equal(result.isError, true);
  assert.equal(f.audit().at(-1).type, 'policy_deny');
  assert.equal((await f.request('/api/screen.png')).status, 403);
  assert.equal(f.audit().at(-1).tool, 'screenshot');
  const hardDeny = await callDaemonInternalTool('root_shell', { command: 'reboot' }, {
    baseUrl: f.baseUrl, token: f.mcpToken, sessionId: f.sessionId
  });
  assert.equal(hardDeny.isError, true);
  assert.equal(f.audit().at(-1).type, 'policy_deny');
  f.children[0].stdout.write(JSON.stringify({ type: 'assistant', message: { content: [
    { type: 'tool_use', id: 'read-1', name: 'Read', input: { file_path: 'README.md' } }
  ] } }) + '\n');
  f.children[0].stdout.write(JSON.stringify({ type: 'user', message: { content: [
    { type: 'tool_result', tool_use_id: 'read-1', content: 'file-contents-must-not-be-audited' }
  ] } }) + '\n');
  assert.equal(f.audit().at(-1).type, 'tool_executed');
  assert.equal(f.audit().at(-1).tool, 'Read');
  assert.ok(!fs.readFileSync(f.auditPath, 'utf8').includes('file-contents-must-not-be-audited'));
  assert.deepEqual((await f.request('/api/audit/verify')).body, { valid: true });
  const rows = f.audit();
  rows[1].summary = 'edited';
  fs.writeFileSync(f.auditPath, rows.map(JSON.stringify).join('\n') + '\n');
  assert.deepEqual((await f.request('/api/audit/verify')).body, { valid: false, brokenAtSeq: 2 });
});
