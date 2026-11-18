import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { PassThrough } from 'node:stream';
import test from 'node:test';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import { DEFAULT_OPENCODE_IDLE_MS } from '../daemon/adapters/opencode.mjs';

const tick = (ms = 10) => new Promise((resolve) => setTimeout(resolve, ms));

async function createFakeOpenCodeServer(t) {
  const sseClients = new Set();
  const requests = [];
  let sessionCounter = 0;

  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url || '/', 'http://127.0.0.1');
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    const raw = Buffer.concat(chunks).toString('utf8').trim();
    let body = {};
    if (raw) {
      try {
        body = JSON.parse(raw);
      } catch {
        body = { raw };
      }
    }

    requests.push({
      method: req.method,
      pathname: url.pathname,
      headers: req.headers,
      body
    });

    if (req.method === 'GET' && url.pathname === '/event') {
      res.writeHead(200, {
        'Content-Type': 'text/event-stream; charset=utf-8',
        'Cache-Control': 'no-cache',
        Connection: 'keep-alive'
      });
      res.write(`data: ${JSON.stringify({ type: 'server.connected', properties: {} })}\n\n`);
      sseClients.add(res);
      req.on('close', () => sseClients.delete(res));
      return;
    }

    if (req.method === 'POST' && url.pathname === '/session') {
      const id = `ses_test_${++sessionCounter}`;
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id, directory: body.directory }));
      return;
    }

    if (req.method === 'POST' && /^\/session\/[^/]+\/(prompt_async|message|abort)$/.test(url.pathname)) {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ ok: true }));
      return;
    }

    if (req.method === 'POST' && /^\/session\/[^/]+\/permissions?\/[^/]+$/.test(url.pathname)) {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ ok: true }));
      return;
    }

    res.writeHead(404, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ error: 'not found' }));
  });

  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const port = server.address().port;

  function emitSse(obj, eventName = '') {
    const frame =
      (eventName ? `event: ${eventName}\n` : '') + `data: ${JSON.stringify(obj)}\n\n`;
    for (const res of sseClients) {
      res.write(frame);
    }
  }

  t.after(async () => {
    for (const res of sseClients) {
      try {
        res.end();
      } catch {}
    }
    sseClients.clear();
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
  });

  return { server, port, requests, emitSse, sseClients };
}

async function fixture(t, { agent = 'gemini', loggedIn = true, opencodePort, opencodeIdleMs } = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-gemini-opencode-'));
  const children = [];
  const toolCalls = [];

  const options = {
    token: 'app-secret',
    sessionsDir: path.join(dir, 'sessions'),
    auditPath: path.join(dir, 'audit.jsonl'),
    mcpConfigPath: path.join(dir, 'missing.json'),
    agents: [
      { id: 'gemini', name: 'Gemini CLI', available: true },
      { id: 'opencode', name: 'OpenCode', available: true }
    ],
    isAgentLoggedIn: () => loggedIn,
    opencodePort,
    opencodeIdleMs,
    androidTools: {
      async executeTool(name, args) {
        toolCalls.push({ name, args });
        return { content: [{ type: 'text', text: `ran ${name}` }], isError: false };
      }
    },
    spawn(command, args, opts) {
      const child = new EventEmitter();
      Object.assign(child, {
        command,
        args,
        opts,
        stdin: new PassThrough(),
        stdout: new PassThrough(),
        stderr: new PassThrough(),
        exitCode: null,
        killed: false,
        signal: null,
        kill(signal = 'SIGINT') {
          this.signal = signal;
          this.killed = true;
          this.close(0, signal);
        },
        close(code = 0, signal = null) {
          if (this.exitCode !== null) return;
          this.exitCode = code;
          this.emit('close', code, signal);
        },
        receive(obj) {
          this.stdout.write(JSON.stringify(obj) + '\n');
        }
      });
      children.push(child);
      return child;
    }
  };

  const daemon = createDaemon(options);
  const server = http.createServer(daemon.handleRequest);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const url = `http://127.0.0.1:${server.address().port}`;

  async function request(route, body, extraHeaders = {}) {
    const res = await fetch(url + route, {
      method: body ? 'POST' : 'GET',
      headers: {
        Authorization: 'Bearer app-secret',
        'Content-Type': 'application/json',
        ...extraHeaders
      },
      ...(body ? { body: JSON.stringify(body) } : {})
    });
    return { status: res.status, body: await res.json() };
  }

  t.after(async () => {
    for (const c of children) {
      if (c.exitCode === null) c.kill('SIGINT');
      c.stdin.destroy();
      c.stdout.destroy();
      c.stderr.destroy();
    }
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
    fs.rmSync(dir, { recursive: true, force: true });
  });

  const { body: created } = await request('/api/sessions', { agent, cwd: dir });
  const s = daemon.sessions.get(created.id);
  const send = (text) => request(`/api/sessions/${s.id}/messages`, { text });

  return { dir, options, daemon, s, children, toolCalls, url, request, send };
}

for (const decision of ['allow', 'deny']) {
  test(`Gemini CLI full turn, ${decision} approval, session persistence and resume`, async (t) => {
    const f = await fixture(t, { agent: 'gemini' });
    const sendRes = await f.send('Kiểm tra pin');
    assert.equal(sendRes.status, 202);
    assert.equal(f.children.length, 1);

    const c = f.children[0];
    assert.equal(c.opts.env.HOME, '/home/thanh');
    assert.equal(c.opts.env.TMPDIR, '/tmp');
    assert.equal(c.opts.env.TURBO_SESSION_ID, f.s.id);
    assert.equal(c.stdin.writableEnded, true);
    assert.ok(c.args.includes('-p'));
    assert.ok(c.args.includes('--output-format'));
    assert.ok(c.args.includes('stream-json'));
    assert.ok(c.args.includes('--approval-mode'));
    assert.ok(c.args.includes('auto_edit'));
    assert.ok(c.args.includes('--allowed-mcp-server-names'));
    assert.ok(c.args.includes('android'));
    assert.ok(!c.args.includes('--yolo') && !c.args.includes('-y') && !c.args.includes('yolo'));
    assert.ok(!c.args.join(' ').includes(c.opts.env.TURBO_ANDROID_TOKEN));
    assert.ok(!Object.values(c.opts.env).includes('app-secret'));

    c.receive({ type: 'init', session_id: 'gemini-sess-42', model: 'gemini-2.5-pro' });
    c.receive({ type: 'message', role: 'assistant', content: 'Đang kiểm ', delta: true });
    c.receive({ type: 'message', role: 'assistant', content: 'tra...', delta: true });
    c.receive({
      type: 'tool_use',
      tool_id: 'tool-1',
      tool_name: 'mcp__android__root_shell',
      parameters: { command: 'dumpsys battery' }
    });
    await tick();

    // Trigger approval through the daemon's MCP /internal/tool endpoint using the child's scoped env
    const mcpPromise = fetch(`${f.url}/internal/tool`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${c.opts.env.TURBO_ANDROID_TOKEN}`,
        'Content-Type': 'application/json',
        'X-Turbo-Session': c.opts.env.TURBO_SESSION_ID
      },
      body: JSON.stringify({ name: 'root_shell', args: { command: 'dumpsys battery' } })
    }).then((r) => r.json());

    await tick();
    const approval = f.s.events.find((e) => e.type === 'approval_request');
    assert.ok(approval);
    assert.equal(approval.tool, 'mcp__android__root_shell');

    await f.request(`/api/approvals/${approval.approvalId}`, { decision });
    const mcpResult = await mcpPromise;
    assert.equal(mcpResult.isError, decision !== 'allow');

    c.receive({
      type: 'tool_result',
      tool_id: 'tool-1',
      status: decision === 'allow' ? 'success' : 'error',
      output: decision === 'allow' ? 'level: 85' : 'rejected'
    });
    c.receive({
      type: 'result',
      status: 'success',
      stats: { input_tokens: 25, output_tokens: 10, cached_input_tokens: 5, duration_ms: 420 }
    });
    await tick();
    c.close(0);
    await tick();

    assert.equal(f.s.state, 'idle');
    assert.equal(f.s.vendorSessionIds.gemini, 'gemini-sess-42');
    assert.equal(f.s.events.find((e) => e.type === 'tool_result').ok, decision === 'allow');
    assert.equal(f.s.events.find((e) => e.type === 'result').inputTokens, 25);
    assert.equal(f.s.events.find((e) => e.type === 'result').outputTokens, 10);
    assert.deepEqual(
      f.s.events.filter((e) => e.type === 'assistant_text').map((e) => e.partial),
      [true, true, false]
    );

    const reloaded = createDaemon(f.options);
    assert.equal(reloaded.sessions.get(f.s.id).vendorSessionIds.gemini, 'gemini-sess-42');

    await f.send('Lượt 2');
    const c2 = f.children.at(-1);
    assert.ok(c2.args.includes('--resume'));
    assert.ok(c2.args.includes('gemini-sess-42'));
  });
}

test('Gemini CLI STOP cancels pending approval, kills process with SIGINT and ignores late output', async (t) => {
  const f = await fixture(t, { agent: 'gemini' });
  await f.send('Chạy lệnh');
  const c = f.children[0];
  c.receive({
    type: 'control_request',
    request_id: 'req-1',
    request: { tool_name: 'Bash', input: { command: 'touch test.txt' } }
  });
  await tick();
  assert.equal(f.daemon.pendingApprovals.size, 1);

  await f.request(`/api/sessions/${f.s.id}/stop`, {});
  await tick();
  assert.equal(f.daemon.pendingApprovals.size, 0);
  assert.equal(c.signal, 'SIGINT');
  assert.equal(f.s.state, 'idle');

  c.receive({ type: 'message', role: 'assistant', content: 'muộn', delta: true });
  await tick();
  assert.ok(!f.s.events.some((e) => e.text === 'muộn'));
});

test('Gemini CLI not logged in emits one Vietnamese error event and never spawns', async (t) => {
  const f = await fixture(t, { agent: 'gemini', loggedIn: false });
  const res = await f.send('Xin chào');
  assert.equal(res.status, 202);
  assert.equal(f.children.length, 0);
  const errors = f.s.events.filter((e) => e.type === 'error');
  assert.equal(errors.length, 1);
  assert.match(errors[0].message, /Gemini CLI chưa đăng nhập.*gemini/);
  assert.equal(f.s.state, 'error');
});

for (const decision of ['allow', 'deny']) {
  test(`OpenCode HTTP+SSE full turn, ${decision} permission approval, single server and resume`, async (t) => {
    const oc = await createFakeOpenCodeServer(t);
    const f = await fixture(t, {
      agent: 'opencode',
      opencodePort: oc.port,
      opencodeIdleMs: 60000
    });

    const sendRes = await f.send('Xin chào OpenCode');
    assert.equal(sendRes.status, 202);
    await tick(40);

    assert.equal(f.children.length, 1);
    const srvChild = f.children[0];
    assert.deepEqual(srvChild.args.slice(-5), [
      'serve',
      '--hostname',
      '127.0.0.1',
      '--port',
      String(oc.port)
    ]);

    assert.ok(oc.requests.some((r) => r.method === 'GET' && r.pathname === '/event'));
    assert.ok(oc.requests.some((r) => r.method === 'POST' && r.pathname === '/session'));
    assert.ok(
      oc.requests.some(
        (r) => r.method === 'POST' && r.pathname === '/session/ses_test_1/prompt_async'
      )
    );
    assert.equal(f.s.vendorSessionIds.opencode, 'ses_test_1');

    oc.emitSse({
      type: 'message.part.updated',
      properties: {
        sessionID: 'ses_test_1',
        part: { id: 'p1', sessionID: 'ses_test_1', type: 'text', text: 'Chào bạn' },
        delta: 'Chào bạn'
      }
    });
    oc.emitSse({
      type: 'message.part.updated',
      properties: {
        sessionID: 'ses_test_1',
        part: {
          id: 'p2',
          sessionID: 'ses_test_1',
          type: 'tool',
          callID: 'call-1',
          tool: 'bash',
          state: { status: 'running', input: { command: 'touch hello.txt' } }
        }
      }
    });
    oc.emitSse({
      type: 'permission.updated',
      properties: {
        id: 'perm-1',
        sessionID: 'ses_test_1',
        type: 'bash',
        metadata: { command: 'touch hello.txt' }
      }
    });
    await tick(30);

    const approval = f.s.events.find((e) => e.type === 'approval_request');
    assert.ok(approval);
    assert.equal(approval.tool, 'Bash');

    await f.request(`/api/approvals/${approval.approvalId}`, { decision });
    await tick(30);

    const permReply = oc.requests.find(
      (r) => r.method === 'POST' && r.pathname === '/session/ses_test_1/permissions/perm-1'
    );
    assert.ok(permReply);
    assert.equal(permReply.body.response, decision === 'allow' ? 'once' : 'reject');

    oc.emitSse({
      type: 'message.part.updated',
      properties: {
        sessionID: 'ses_test_1',
        part: {
          id: 'p2',
          sessionID: 'ses_test_1',
          type: 'tool',
          callID: 'call-1',
          tool: 'bash',
          state: {
            status: decision === 'allow' ? 'completed' : 'error',
            input: { command: 'touch hello.txt' },
            output: decision === 'allow' ? 'ok' : 'denied'
          }
        }
      }
    });
    oc.emitSse({
      type: 'message.updated',
      properties: {
        sessionID: 'ses_test_1',
        info: {
          sessionID: 'ses_test_1',
          role: 'assistant',
          tokens: { input: 30, output: 12, cache: { read: 4 } },
          cost: 0.002
        }
      }
    });
    oc.emitSse({
      type: 'session.status',
      properties: {
        sessionID: 'ses_test_1',
        status: { type: 'idle' }
      }
    });
    await tick(30);

    assert.equal(f.s.state, 'idle');
    assert.equal(f.s.events.find((e) => e.type === 'tool_result').ok, decision === 'allow');
    assert.equal(f.s.events.find((e) => e.type === 'result').inputTokens, 30);
    assert.equal(f.s.events.find((e) => e.type === 'result').outputTokens, 12);
    assert.deepEqual(
      f.s.events.filter((e) => e.type === 'assistant_text').map((e) => e.partial),
      [true, false]
    );

    // Second turn reuses the same opencode serve process and existing session ID
    await f.send('Tiếp tục');
    await tick(30);
    assert.equal(f.children.length, 1);
    assert.equal(oc.requests.filter((r) => r.pathname === '/session').length, 1);
    assert.equal(
      oc.requests.filter((r) => r.pathname === '/session/ses_test_1/prompt_async').length,
      2
    );
  });
}

test('OpenCode STOP aborts turn, cancels approval, and idle timer stops server after idle timeout', async (t) => {
  assert.equal(DEFAULT_OPENCODE_IDLE_MS, 15 * 60 * 1000);
  const oc = await createFakeOpenCodeServer(t);
  const f = await fixture(t, {
    agent: 'opencode',
    opencodePort: oc.port,
    opencodeIdleMs: 80
  });

  await f.send('Chạy việc dài');
  await tick(40);
  const srvChild = f.children[0];

  oc.emitSse({
    type: 'permission.updated',
    properties: {
      id: 'perm-stop',
      sessionID: 'ses_test_1',
      type: 'bash',
      metadata: { command: 'npm test' }
    }
  });
  await tick(30);
  assert.equal(f.daemon.pendingApprovals.size, 1);

  await f.request(`/api/sessions/${f.s.id}/stop`, {});
  await tick(30);

  assert.equal(f.daemon.pendingApprovals.size, 0);
  assert.equal(f.s.state, 'idle');
  assert.ok(
    oc.requests.some((r) => r.method === 'POST' && r.pathname === '/session/ses_test_1/abort')
  );

  // Late SSE event after STOP is ignored
  oc.emitSse({
    type: 'message.part.updated',
    properties: {
      sessionID: 'ses_test_1',
      part: { id: 'late', type: 'text', text: 'muộn' },
      delta: 'muộn'
    }
  });
  await tick(20);
  assert.ok(!f.s.events.some((e) => e.text === 'muộn'));

  // Wait for idle timeout to stop opencode serve
  await tick(100);
  assert.equal(srvChild.killed, true);
  assert.equal(srvChild.signal, 'SIGINT');
});

test('OpenCode not logged in emits one Vietnamese error event and never starts opencode serve', async (t) => {
  const oc = await createFakeOpenCodeServer(t);
  const f = await fixture(t, {
    agent: 'opencode',
    loggedIn: false,
    opencodePort: oc.port
  });
  const res = await f.send('Xin chào');
  assert.equal(res.status, 202);
  assert.equal(f.children.length, 0);
  assert.equal(oc.requests.length, 0);
  const errors = f.s.events.filter((e) => e.type === 'error');
  assert.equal(errors.length, 1);
  assert.match(errors[0].message, /OpenCode chưa đăng nhập.*opencode auth/);
  assert.equal(f.s.state, 'error');
});
