import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { PassThrough } from 'node:stream';
import test from 'node:test';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import { AUTOCOMPACT_STOPS, DEFAULT_AUTOCOMPACT } from '../daemon/v2.mjs';
import { userFileOperation } from '../daemon/user-files.mjs';

const tick = (ms = 10) => new Promise((resolve) => setTimeout(resolve, ms));
async function until(predicate, timeoutMs = 2500) {
  const deadline = Date.now() + timeoutMs;
  while (!predicate()) {
    if (Date.now() > deadline) throw new Error('Timed out waiting for condition in autocompact.test.mjs');
    await tick(10);
  }
}

test('autoCompact settings validation, per-agent overrides, session override and _meta persistence', async (t) => {
  assert.deepEqual(AUTOCOMPACT_STOPS, [50, 60, 70, 75, 80, 85, 90, 95]);
  assert.deepEqual(DEFAULT_AUTOCOMPACT, { enabled: true, percent: 75 });

  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-autocompact-settings-'));
  const home = path.join(dir, 'home');
  fs.mkdirSync(home, { recursive: true });

  const options = {
    token: 'secret',
    home,
    sessionsDir: path.join(dir, 'sessions'),
    auditPath: path.join(dir, 'audit.jsonl'),
    mcpConfigPath: path.join(dir, 'builtin.json'),
    agents: ['claude', 'codex', 'agy', 'opencode'].map((id) => ({ id, available: true, version: '1.0.0' })),
    isAgentLoggedIn: () => true,
    userFiles: userFileOperation,
    spawn() {
      const child = new EventEmitter();
      Object.assign(child, {
        stdin: new PassThrough(),
        stdout: new PassThrough(),
        stderr: new PassThrough(),
        exitCode: null,
        kill() { this.exitCode = 0; this.emit('close', 0); }
      });
      return child;
    }
  };

  const daemon = createDaemon(options);
  const server = http.createServer(daemon.handleRequest);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;

  async function request(route, method = 'GET', body) {
    const res = await fetch(base + route, {
      method,
      headers: { Authorization: 'Bearer secret', 'Content-Type': 'application/json' },
      ...(body !== undefined ? { body: JSON.stringify(body) } : {})
    });
    return { status: res.status, body: await res.json() };
  }

  t.after(async () => {
    daemon.shutdown();
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
    fs.rmSync(dir, { recursive: true, force: true });
  });

  // 1. Default settings
  const initial = await request('/api/settings');
  assert.equal(initial.status, 200);
  assert.deepEqual(initial.body.autoCompact, { enabled: true, percent: 75 });
  assert.deepEqual(initial.body.autoCompactByAgent, {});

  // 2. Valid stops succeed; invalid stops return 400
  for (const pct of AUTOCOMPACT_STOPS) {
    const res = await request('/api/settings', 'PATCH', { autoCompact: { enabled: true, percent: pct } });
    assert.equal(res.status, 200);
    assert.deepEqual(res.body.autoCompact, { enabled: true, percent: pct });
  }
  for (const badVal of [
    null,
    { enabled: true, percent: 45 },
    { enabled: true, percent: 77 },
    { enabled: true, percent: 100 },
    { enabled: 'true', percent: 75 }
  ]) {
    const res = await request('/api/settings', 'PATCH', { autoCompact: badVal });
    assert.equal(res.status, 400);
  }

  // 3. Per-agent overrides in autoCompactByAgent
  const byAgentRes = await request('/api/settings', 'PATCH', {
    autoCompactByAgent: {
      claude: { enabled: true, percent: 80 },
      codex: { enabled: false, percent: 90 }
    }
  });
  assert.equal(byAgentRes.status, 200);
  assert.deepEqual(byAgentRes.body.autoCompactByAgent, {
    claude: { enabled: true, percent: 80 },
    codex: { enabled: false, percent: 90 }
  });
  assert.equal((await request('/api/settings', 'PATCH', { autoCompactByAgent: { unknown: { enabled: true, percent: 75 } } })).status, 400);
  assert.equal((await request('/api/settings', 'PATCH', { autoCompactByAgent: { claude: { enabled: true, percent: 73 } } })).status, 400);

  // 4. Per-session override and _meta persistence
  const created = await request('/api/sessions', 'POST', {
    agent: 'claude',
    cwd: home,
    autoCompact: { enabled: false, percent: 60 }
  });
  assert.equal(created.status, 200);
  assert.deepEqual(created.body.autoCompact, { enabled: false, percent: 60 });

  const patched = await request(`/api/sessions/${created.body.id}`, 'PATCH', {
    autoCompact: { enabled: true, percent: 85 }
  });
  assert.equal(patched.status, 200);
  assert.deepEqual(patched.body.autoCompact, { enabled: true, percent: 85 });

  const reloaded = createDaemon(options);
  assert.deepEqual(reloaded.sessions.get(created.body.id).autoCompact, { enabled: true, percent: 85 });
  reloaded.shutdown();

  const cleared = await request(`/api/sessions/${created.body.id}`, 'PATCH', { autoCompact: null });
  assert.equal(cleared.status, 200);
  assert.equal(cleared.body.autoCompact, null);
});

test('native spawn config and daemon fallback auto-compaction across Claude, Codex, Agy and OpenCode', async (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-autocompact-run-'));
  const home = path.join(dir, 'home');
  fs.mkdirSync(home, { recursive: true });
  const children = [];
  const ocRequests = [];

  const ocServer = http.createServer(async (req, res) => {
    const u = new URL(req.url, 'http://127.0.0.1');
    const chunks = [];
    for await (const c of req) chunks.push(c);
    const raw = Buffer.concat(chunks).toString('utf8');
    const body = raw ? JSON.parse(raw) : null;
    ocRequests.push({ method: req.method, path: u.pathname, body });

    if (u.pathname === '/global/health') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ healthy: true }));
      return;
    }
    if (u.pathname === '/event') {
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      res.write(': connected\n\n');
      return;
    }
    if (u.pathname === '/session/oc_1/summarize' && req.method === 'POST') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ ok: true, contextTokens: 28000 }));
      return;
    }
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ ok: true }));
  });
  await new Promise((resolve) => ocServer.listen(0, '127.0.0.1', resolve));
  const ocBaseUrl = `http://127.0.0.1:${ocServer.address().port}`;

  const options = {
    token: 'secret',
    home,
    sessionsDir: path.join(dir, 'sessions'),
    auditPath: path.join(dir, 'audit.jsonl'),
    mcpConfigPath: path.join(dir, 'builtin.json'),
    agents: ['claude', 'codex', 'agy', 'opencode'].map((id) => ({ id, available: true, version: '1.0.0' })),
    isAgentLoggedIn: () => true,
    userFiles: userFileOperation,
    opencodeBaseUrl: ocBaseUrl,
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
        sent: [],
        kill(sig) { this.signal = sig; this.killed = true; this.close(0); },
        close(code = 0) { if (this.exitCode !== null) return; this.exitCode = code; this.emit('close', code); },
        receive(obj) { this.stdout.write(JSON.stringify(obj) + '\n'); }
      });
      let buf = '';
      child.stdin.on('data', (chunk) => {
        buf += chunk.toString('utf8');
        while (buf.includes('\n')) {
          const idx = buf.indexOf('\n');
          const line = buf.slice(0, idx);
          buf = buf.slice(idx + 1);
          try {
            const parsed = JSON.parse(line);
            child.sent.push(parsed);
            if (child.onMessage) child.onMessage(parsed);
          } catch {}
        }
      });
      children.push(child);
      return child;
    }
  };

  const daemon = createDaemon(options);
  const server = http.createServer(daemon.handleRequest);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;

  async function request(route, method = 'GET', body) {
    const res = await fetch(base + route, {
      method,
      headers: { Authorization: 'Bearer secret', 'Content-Type': 'application/json' },
      ...(body !== undefined ? { body: JSON.stringify(body) } : {})
    });
    return { status: res.status, body: await res.json() };
  }

  t.after(async () => {
    daemon.shutdown();
    for (const c of children) { c.close(); c.stdin.destroy(); c.stdout.destroy(); c.stderr.destroy(); }
    ocServer.closeAllConnections();
    await new Promise((resolve) => ocServer.close(resolve));
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
    fs.rmSync(dir, { recursive: true, force: true });
  });

  // 1. Claude native env vars + fallback /compact when contextTokens / contextWindow >= percent
  const sClaude = (await request('/api/sessions', 'POST', {
    agent: 'claude',
    cwd: home,
    autoCompact: { enabled: true, percent: 75 }
  })).body;
  await request(`/api/sessions/${sClaude.id}/messages`, 'POST', { text: 'fill context' });
  await tick();
  const claudeChild = children.at(-1);
  assert.equal(claudeChild.opts.env.CLAUDE_AUTOCOMPACT_PCT_OVERRIDE, '75');
  assert.equal(claudeChild.opts.env.DISABLE_AUTO_COMPACT, undefined);

  // When /compact arrives on stdin, fake Claude replies with compacted usage (42,000 / 200,000)
  claudeChild.onMessage = (msg) => {
    if (msg?.type === 'user' && msg?.message?.content?.[0]?.text === '/compact') {
      setImmediate(() => {
        claudeChild.receive({
          type: 'result',
          total_cost_usd: 0.01,
          duration_ms: 10,
          num_turns: 1,
          usage: { input_tokens: 42000, output_tokens: 0 },
          modelUsage: { sonnet: { contextWindow: 200000 } }
        });
      });
    }
  };

  // Emit result at 82% (164,000 / 200,000 >= 75%)
  claudeChild.receive({
    type: 'result',
    total_cost_usd: 0.01,
    duration_ms: 20,
    num_turns: 1,
    usage: { input_tokens: 164000, output_tokens: 0 },
    modelUsage: { sonnet: { contextWindow: 200000 } }
  });

  const liveClaude = daemon.sessions.get(sClaude.id);
  await until(() => liveClaude.events.some((e) => e.type === 'compacted') && liveClaude.state === 'idle');

  const compactingStatus = liveClaude.events.find((e) => e.type === 'status' && e.state === 'compacting');
  assert.ok(compactingStatus);
  assert.equal(compactingStatus.detail, 'Đang thu gọn ngữ cảnh (82% ≥ 75%)');

  const compactedEv = liveClaude.events.find((e) => e.type === 'compacted');
  assert.ok(compactedEv);
  assert.equal(compactedEv.before, 164000);
  assert.equal(compactedEv.after, 42000);
  assert.equal(liveClaude.compactedSinceLastTurn, true);

  // Verify it does NOT compact twice in a row without a new turn in between
  const compactCountBefore = liveClaude.events.filter((e) => e.type === 'compacted').length;
  daemon.emitEvent(liveClaude, {
    type: 'result',
    costUsd: 0,
    durationMs: 5,
    numTurns: 1,
    inputTokens: 180000,
    outputTokens: 0,
    contextTokens: 180000,
    contextWindow: 200000
  });
  await tick(30);
  assert.equal(liveClaude.events.filter((e) => e.type === 'compacted').length, compactCountBefore);

  // Verify DISABLE_AUTO_COMPACT=1 when enabled === false
  await request(`/api/sessions/${sClaude.id}`, 'PATCH', { autoCompact: { enabled: false, percent: 80 } });
  await request(`/api/sessions/${sClaude.id}/messages`, 'POST', { text: 'turn with disabled autoCompact' });
  await tick();
  const claudeChildDisabled = children.at(-1);
  assert.equal(claudeChildDisabled.opts.env.CLAUDE_AUTOCOMPACT_PCT_OVERRIDE, '80');
  assert.equal(claudeChildDisabled.opts.env.DISABLE_AUTO_COMPACT, '1');

  // 2. Codex fallback thread/compact/start and model_auto_compact_token_limit on subsequent spawn
  const sCodex = (await request('/api/sessions', 'POST', {
    agent: 'codex',
    cwd: home,
    autoCompact: { enabled: true, percent: 80 }
  })).body;
  await request(`/api/sessions/${sCodex.id}/messages`, 'POST', { text: 'codex turn 1' });
  await tick();
  const codexChild = children.at(-1);
  codexChild.onMessage = (msg) => {
    if (msg.method === 'initialize') codexChild.receive({ id: msg.id, result: {} });
    else if (msg.method === 'thread/start') codexChild.receive({ id: msg.id, result: { thread: { id: 'codex_t1' } } });
    else if (msg.method === 'turn/start') codexChild.receive({ id: msg.id, result: { turn: { id: 'turn_1' } } });
    else if (msg.method === 'thread/compact/start') {
      codexChild.receive({
        method: 'thread/tokenUsage/updated',
        params: { tokenUsage: { modelContextWindow: 100000, last: { totalTokens: 30000, inputTokens: 30000, outputTokens: 0 } } }
      });
      codexChild.receive({ id: msg.id, result: {} });
    }
  };
  for (const m of [...codexChild.sent]) codexChild.onMessage(m);
  await until(() => codexChild.sent.some((m) => m.method === 'turn/start'));

  // Emit tokenUsage at 85% (85,000 / 100,000 >= 80%) and complete turn
  codexChild.receive({
    method: 'thread/tokenUsage/updated',
    params: { tokenUsage: { modelContextWindow: 100000, last: { totalTokens: 85000, inputTokens: 80000, outputTokens: 5000 } } }
  });
  codexChild.receive({ method: 'turn/completed', params: { turn: { id: 'turn_1', status: 'completed' } } });

  const liveCodex = daemon.sessions.get(sCodex.id);
  await until(() => liveCodex.events.some((e) => e.type === 'compacted') && liveCodex.state === 'idle');
  assert.ok(codexChild.sent.some((m) => m.method === 'thread/compact/start' && m.params?.threadId === 'codex_t1'));
  const codexCompacted = liveCodex.events.find((e) => e.type === 'compacted');
  assert.equal(codexCompacted.before, 85000);
  assert.equal(codexCompacted.after, 30000);

  // When autoCompact percent is updated to 70%, next Codex turn respawns with model_auto_compact_token_limit=70000
  await request(`/api/sessions/${sCodex.id}`, 'PATCH', { autoCompact: { enabled: true, percent: 70 } });
  await request(`/api/sessions/${sCodex.id}/messages`, 'POST', { text: 'codex turn 2' });
  await tick();
  const codexChild2 = children.at(-1);
  assert.notEqual(codexChild2, codexChild);
  assert.ok(codexChild2.args.includes('model_auto_compact_token_limit=70000'));

  // 3. Agy skips auto-compact if available_commands_update does not list compact, and compacts when it does
  const sAgy = (await request('/api/sessions', 'POST', {
    agent: 'agy',
    cwd: home,
    autoCompact: { enabled: true, percent: 75 }
  })).body;
  const liveAgy = daemon.sessions.get(sAgy.id);
  await request(`/api/sessions/${sAgy.id}/messages`, 'POST', { text: 'agy turn 1' });
  await tick();
  const agyChild = children.at(-1);
  agyChild.onMessage = (msg) => {
    if (msg.method === 'initialize') agyChild.receive({ jsonrpc: '2.0', id: msg.id, result: { protocolVersion: 1, agentCapabilities: {} } });
    else if (msg.method === 'session/new') agyChild.receive({ jsonrpc: '2.0', id: msg.id, result: { sessionId: 'agy_ac_1' } });
    else if (msg.method === 'session/set_model' || msg.method === 'session/set_mode') agyChild.receive({ jsonrpc: '2.0', id: msg.id, result: {} });
    else if (msg.method === 'session/prompt') {
      const text = msg.params?.prompt?.[0]?.text || '';
      if (text === '/compact') {
        agyChild.receive({
          jsonrpc: '2.0',
          method: 'session/update',
          params: { sessionId: 'agy_ac_1', update: { sessionUpdate: 'usage_update', used: 20000, size: 100000 } }
        });
        agyChild.receive({ jsonrpc: '2.0', id: msg.id, result: { text: 'Compacted' } });
      }
    }
  };
  for (const m of [...agyChild.sent]) agyChild.onMessage(m);
  await until(() => agyChild.sent.some((m) => m.method === 'session/prompt'));
  const firstPrompt = agyChild.sent.find((m) => m.method === 'session/prompt');

  // Advertise commands WITHOUT compact -> should skip compaction even at 90%
  agyChild.receive({
    jsonrpc: '2.0',
    method: 'session/update',
    params: { sessionId: 'agy_ac_1', update: { sessionUpdate: 'available_commands_update', availableCommands: [{ name: 'help' }] } }
  });
  agyChild.receive({
    jsonrpc: '2.0',
    method: 'session/update',
    params: { sessionId: 'agy_ac_1', update: { sessionUpdate: 'usage_update', used: 90000, size: 100000 } }
  });
  agyChild.receive({ jsonrpc: '2.0', id: firstPrompt.id, result: { text: 'Turn 1 done' } });
  await until(() => liveAgy.state === 'idle');
  await tick(30);
  assert.equal(liveAgy.events.some((e) => e.type === 'compacted'), false);

  // Now advertise compact in available_commands_update and trigger manual POST /api/sessions/:id/compact
  agyChild.receive({
    jsonrpc: '2.0',
    method: 'session/update',
    params: { sessionId: 'agy_ac_1', update: { sessionUpdate: 'available_commands_update', availableCommands: [{ name: 'help' }, { name: 'compact' }] } }
  });
  await tick();
  const manualAgyCompact = await request(`/api/sessions/${sAgy.id}/compact`, 'POST', {});
  assert.equal(manualAgyCompact.status, 200);
  assert.equal(manualAgyCompact.body.ok, true);
  assert.equal(manualAgyCompact.body.before, 90000);
  assert.equal(manualAgyCompact.body.after, 20000);
  assert.ok(liveAgy.events.some((e) => e.type === 'compacted' && e.before === 90000 && e.after === 20000));

  // 4. OpenCode manual and auto summarize via POST /session/:id/summarize
  const sOc = (await request('/api/sessions', 'POST', {
    agent: 'opencode',
    cwd: home,
    model: 'opencode/deepseek-v4.1-flash-free'
  })).body;
  const liveOc = daemon.sessions.get(sOc.id);
  liveOc.vendorSessionIds.opencode = 'oc_1';
  liveOc.lastContextTokens = 96000;
  liveOc.lastContextWindow = 128000;

  const manualOcCompact = await request(`/api/sessions/${sOc.id}/compact`, 'POST', {});
  assert.equal(manualOcCompact.status, 200);
  assert.equal(manualOcCompact.body.ok, true);
  assert.equal(manualOcCompact.body.before, 96000);
  assert.equal(manualOcCompact.body.after, 28000);
  const sumReq = ocRequests.find((r) => r.path === '/session/oc_1/summarize');
  assert.ok(sumReq);
  assert.deepEqual(sumReq.body, {
    providerID: 'opencode',
    modelID: 'deepseek-v4.1-flash-free',
    auto: false
  });
});
