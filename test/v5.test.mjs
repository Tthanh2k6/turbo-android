import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import http from 'node:http';
import { EventEmitter } from 'node:events';
import { PassThrough } from 'node:stream';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import { operation, computeUnifiedDiff, cronMatches, parseCronExpression } from '../daemon/v5.mjs';
import { userFileOperation } from '../daemon/user-files.mjs';

const tick = (ms = 0) => new Promise(resolve => (ms > 0 ? setTimeout(resolve, ms) : setImmediate(resolve)));
async function until(predicate, timeoutMs = 4000) {
  const deadline = Date.now() + timeoutMs;
  while (!predicate()) {
    if (Date.now() > deadline) throw new Error('Timed out waiting for condition');
    await tick(10);
  }
}

function fakeChild(command, args, opts) {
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
    close(code = 0) {
      if (this.exitCode !== null) return;
      this.exitCode = code;
      this.emit('close', code);
    },
    kill(signal) {
      this.signal = signal;
      this.killed = true;
      this.close(1);
    },
    receive(obj) {
      this.stdout.write(JSON.stringify(obj) + '\n');
    }
  });
  let buf = '';
  child.stdin.on('data', chunk => {
    buf += chunk.toString('utf8');
    while (buf.includes('\n')) {
      const idx = buf.indexOf('\n');
      const line = buf.slice(0, idx);
      buf = buf.slice(idx + 1);
      try {
        child.sent.push(JSON.parse(line));
      } catch {}
    }
  });
  return child;
}

async function fixture(t, extra = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-v5-'));
  const home = path.join(dir, 'home');
  const root = path.join(home, 'project');
  fs.mkdirSync(root, { recursive: true });
  const children = [];
  const calls = [];
  let fakeNow = extra.initialNow ?? Date.parse('2026-11-19T08:00:00.000Z');
  let ownedPorts = extra.ownedPorts || [];

  const options = {
    token: 'secret',
    home,
    sessionsDir: path.join(dir, 'sessions'),
    auditPath: path.join(dir, 'audit.jsonl'),
    mcpConfigPath: path.join(dir, 'builtin.json'),
    scheduleTickMs: 0,
    now: () => fakeNow,
    agents: ['claude', 'codex', 'agy', 'opencode'].map(id => ({ id, available: true, version: '1.0.0' })),
    isAgentLoggedIn: () => true,
    userFiles: userFileOperation,
    async v5Operation(request) {
      calls.push(request);
      if (request.kind === 'ports') {
        return { ports: ownedPorts, source: 'fixture', note: '' };
      }
      return operation(request);
    },
    spawn(command, args, opts) {
      const child = fakeChild(command, args, opts);
      children.push(child);
      extra.onSpawn?.(child);
      return child;
    },
    ...extra
  };

  const daemon = createDaemon(options);
  const server = http.createServer(daemon.handleRequest);
  server.on('upgrade', daemon.handleUpgrade);
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  const headers = { Authorization: 'Bearer secret', 'Content-Type': 'application/json' };

  async function request(route, method = 'GET', body, token = 'secret') {
    const res = await fetch(base + route, {
      method,
      headers: { ...headers, Authorization: `Bearer ${token}` },
      ...(body === undefined ? {} : { body: JSON.stringify(body) })
    });
    const text = await res.text();
    let parsed;
    try {
      parsed = JSON.parse(text);
    } catch {
      parsed = text;
    }
    return { status: res.status, headers: res.headers, body: parsed };
  }

  t.after(async () => {
    daemon.shutdown();
    children.forEach(child => {
      child.close();
      child.stdin.destroy();
      child.stdout.destroy();
      child.stderr.destroy();
    });
    server.closeAllConnections();
    await new Promise(resolve => server.close(resolve));
    fs.rmSync(dir, { recursive: true, force: true });
  });

  return {
    dir,
    home,
    root,
    base,
    server,
    headers,
    daemon,
    options,
    request,
    children,
    calls,
    setNow(val) {
      fakeNow = typeof val === 'string' ? Date.parse(val) : val instanceof Date ? val.getTime() : Number(val);
    },
    setOwnedPorts(list) {
      ownedPorts = list;
    }
  };
}

test('v5 routes require app auth and reject unsupported methods', async t => {
  const f = await fixture(t);
  const routes = [
    ['/api/sessions/nope/changes/chg_1/revert', 'POST'],
    ['/api/sessions/nope/queue', 'GET'],
    ['/api/sessions/nope/queue', 'POST'],
    ['/api/sessions/nope/queue', 'PATCH'],
    ['/api/sessions/nope/queue/q_1', 'DELETE'],
    ['/api/sessions/nope/queue/pause', 'POST'],
    ['/api/sessions/nope/queue/resume', 'POST'],
    ['/api/schedules', 'GET'],
    ['/api/schedules', 'POST'],
    ['/api/schedules/sched_1', 'GET'],
    ['/api/schedules/sched_1', 'PATCH'],
    ['/api/schedules/sched_1', 'DELETE'],
    ['/api/schedules/sched_1/run', 'POST'],
    ['/api/preview/5173/index.html', 'GET']
  ];
  for (const [route, method] of routes) {
    const res = await f.request(route, method, ['POST', 'PATCH'].includes(method) ? {} : undefined, 'wrong-token');
    assert.equal(res.status, 401, route);
  }
  assert.equal((await f.request('/api/sessions/nope/changes/chg_1/revert', 'GET')).status, 404);
  assert.equal((await f.request('/api/schedules', 'PUT', {})).status, 404);
  assert.equal((await f.request('/api/schedules/sched_1/run', 'GET')).status, 404);
});

test('section 7: file_change events across Claude, Codex and Antigravity, snapshots, revert, 409 conflict, confinement and pruning', async t => {
  const f = await fixture(t);
  fs.mkdirSync(path.join(f.root, 'src'), { recursive: true });
  const targetFile = path.join(f.root, 'src', 'app.js');
  const initialContent = 'const a = 1;\nconst b = 2;\n';
  const editedContent = 'const a = 1;\nconst b = 20;\nconst c = 30;\n';
  fs.writeFileSync(targetFile, initialContent, 'utf8');

  // 1. Claude Edit and Write
  const claudeSession = (await f.request('/api/sessions', 'POST', { agent: 'claude', cwd: f.root })).body;
  const liveClaude = f.daemon.sessions.get(claudeSession.id);
  await f.request(`/api/sessions/${claudeSession.id}/messages`, 'POST', { text: 'Edit app.js and create new.js' });
  const claudeChild = f.children.at(-1);

  claudeChild.receive({
    type: 'assistant',
    message: {
      content: [
        {
          type: 'tool_use',
          id: 'tu_edit_1',
          name: 'Edit',
          input: { file_path: 'src/app.js' }
        }
      ]
    }
  });
  fs.writeFileSync(targetFile, editedContent, 'utf8');
  claudeChild.receive({
    type: 'user',
    message: {
      content: [
        {
          type: 'tool_result',
          tool_use_id: 'tu_edit_1',
          content: 'File updated'
        }
      ]
    }
  });

  // Also test Write creating a brand-new file
  const createdFile = path.join(f.root, 'src', 'created.js');
  claudeChild.receive({
    type: 'assistant',
    message: {
      content: [
        {
          type: 'tool_use',
          id: 'tu_write_2',
          name: 'Write',
          input: { file_path: createdFile }
        }
      ]
    }
  });
  fs.writeFileSync(createdFile, 'export const created = true;\n', 'utf8');
  claudeChild.receive({
    type: 'user',
    message: {
      content: [
        {
          type: 'tool_result',
          tool_use_id: 'tu_write_2',
          content: 'File created'
        }
      ]
    }
  });
  claudeChild.receive({
    type: 'result',
    total_cost_usd: 0.01,
    duration_ms: 400,
    num_turns: 1,
    usage: { input_tokens: 10, output_tokens: 5 }
  });

  await until(() => liveClaude.state === 'idle' && liveClaude.events.filter(e => e.type === 'file_change').length === 2);

  const fileChanges = liveClaude.events.filter(e => e.type === 'file_change');
  const editChange = fileChanges[0];
  assert.equal(editChange.path, 'src/app.js');
  assert.equal(editChange.tool, 'Edit');
  assert.equal(editChange.added, 2);
  assert.equal(editChange.removed, 1);
  assert.match(editChange.diff, /--- a\/src\/app\.js/);
  assert.match(editChange.diff, /\+\+\+ b\/src\/app\.js/);
  assert.match(editChange.diff, /-const b = 2;/);
  assert.match(editChange.diff, /\+const b = 20;/);
  assert.match(editChange.diff, /\+const c = 30;/);

  // Verify ordering: tool_result comes before file_change
  const editResultIdx = liveClaude.events.findIndex(e => e.type === 'tool_result' && e.toolUseId === 'tu_edit_1');
  const editChangeIdx = liveClaude.events.findIndex(e => e.type === 'file_change' && e.changeId === editChange.changeId);
  assert.ok(editResultIdx >= 0 && editChangeIdx > editResultIdx);

  // Verify snapshot file exists on disk
  const snapFile = path.join(f.dir, 'snapshots', claudeSession.id, editChange.changeId);
  assert.equal(fs.existsSync(snapFile), true);

  // Revert newly created file -> removes it
  const writeChange = fileChanges[1];
  assert.equal(writeChange.path, 'src/created.js');
  assert.equal(writeChange.tool, 'Write');
  assert.equal(writeChange.added, 1);
  assert.equal(writeChange.removed, 0);
  const revertCreated = await f.request(
    `/api/sessions/${claudeSession.id}/changes/${writeChange.changeId}/revert`,
    'POST',
    {}
  );
  assert.equal(revertCreated.status, 200);
  assert.equal(fs.existsSync(createdFile), false);

  // Modify src/app.js after agent edit -> revert must refuse with 409 and current diff
  fs.writeFileSync(targetFile, 'const a = 1;\nconst b = 999;\n', 'utf8');
  const conflictRes = await f.request(
    `/api/sessions/${claudeSession.id}/changes/${editChange.changeId}/revert`,
    'POST',
    {}
  );
  assert.equal(conflictRes.status, 409);
  assert.equal(conflictRes.body.path, 'src/app.js');
  assert.match(conflictRes.body.diff, /\+const b = 999;/);
  assert.equal(fs.readFileSync(targetFile, 'utf8'), 'const a = 1;\nconst b = 999;\n');

  // Put post-change content back -> revert succeeds and restores pre-change snapshot
  fs.writeFileSync(targetFile, editedContent, 'utf8');
  const revertRes = await f.request(
    `/api/sessions/${claudeSession.id}/changes/${editChange.changeId}/revert`,
    'POST',
    {}
  );
  assert.equal(revertRes.status, 200);
  assert.equal(revertRes.body.ok, true);
  assert.equal(fs.readFileSync(targetFile, 'utf8'), initialContent);

  // Verify audit log recorded both revert attempts and chain is valid
  const auditVerify = await f.request('/api/audit/verify');
  assert.deepEqual(auditVerify.body, { valid: true });
  const auditRaw = fs.readFileSync(path.join(f.dir, 'audit.jsonl'), 'utf8');
  assert.match(auditRaw, /"type":"file_revert"/);

  // 2. Codex fileChange using Codex's reported diff
  const codexFile = path.join(f.root, 'codex.txt');
  fs.writeFileSync(codexFile, 'old codex line\n', 'utf8');
  const codexSession = (await f.request('/api/sessions', 'POST', { agent: 'codex', cwd: f.root })).body;
  const liveCodex = f.daemon.sessions.get(codexSession.id);
  await f.request(`/api/sessions/${codexSession.id}/messages`, 'POST', { text: 'Edit codex.txt' });
  const codexChild = f.children.at(-1);
  await until(() => codexChild.sent.some(x => x.method === 'initialize'));
  const initMsg = codexChild.sent.find(x => x.method === 'initialize');
  codexChild.receive({ id: initMsg.id, result: {} });
  await until(() => codexChild.sent.some(x => x.method === 'thread/start'));
  const threadMsg = codexChild.sent.find(x => x.method === 'thread/start');
  codexChild.receive({ id: threadMsg.id, result: { thread: { id: 'thr_1' } } });
  await until(() => codexChild.sent.some(x => x.method === 'turn/start'));
  const turnMsg = codexChild.sent.find(x => x.method === 'turn/start');
  codexChild.receive({ id: turnMsg.id, result: { turn: { id: 'trn_1' } } });
  await tick();

  const reportedDiff = '--- a/codex.txt\n+++ b/codex.txt\n@@ -1,1 +1,2 @@\n-old codex line\n+new codex line\n+second line';
  codexChild.receive({
    method: 'item/started',
    params: {
      item: {
        type: 'fileChange',
        id: 'fc_item_1',
        changes: [{ path: 'codex.txt', diff: reportedDiff }]
      }
    }
  });
  fs.writeFileSync(codexFile, 'new codex line\nsecond line\n', 'utf8');
  codexChild.receive({
    method: 'item/completed',
    params: {
      item: {
        type: 'fileChange',
        id: 'fc_item_1',
        status: 'completed',
        changes: [{ path: 'codex.txt', diff: reportedDiff }]
      }
    }
  });
  codexChild.receive({ method: 'turn/completed', params: { turn: { id: 'trn_1', status: 'completed' } } });
  await until(() => liveCodex.state === 'idle' && liveCodex.events.some(e => e.type === 'file_change'));

  const codexChange = liveCodex.events.find(e => e.type === 'file_change');
  assert.equal(codexChange.path, 'codex.txt');
  assert.equal(codexChange.diff, reportedDiff);
  assert.equal(codexChange.added, 2);
  assert.equal(codexChange.removed, 1);
  assert.equal(codexChange.tool, 'Edit');

  const codexRevert = await f.request(
    `/api/sessions/${codexSession.id}/changes/${codexChange.changeId}/revert`,
    'POST',
    {}
  );
  assert.equal(codexRevert.status, 200);
  assert.equal(fs.readFileSync(codexFile, 'utf8'), 'old codex line\n');

  // 3. Antigravity (agy) edit_file
  const agyFile = path.join(f.root, 'agy.txt');
  fs.writeFileSync(agyFile, 'agy before\n', 'utf8');
  const agySession = (await f.request('/api/sessions', 'POST', { agent: 'agy', cwd: f.root })).body;
  const liveAgy = f.daemon.sessions.get(agySession.id);
  await f.request(`/api/sessions/${agySession.id}/messages`, 'POST', { text: 'Edit agy.txt' });
  const agyChild = f.children.at(-1);
  await until(() => agyChild.sent.some(x => x.method === 'initialize'));
  agyChild.receive({
    jsonrpc: '2.0',
    id: agyChild.sent.find(x => x.method === 'initialize').id,
    result: { protocolVersion: 1, agentCapabilities: {} }
  });
  await until(() => agyChild.sent.some(x => x.method === 'session/new'));
  agyChild.receive({
    jsonrpc: '2.0',
    id: agyChild.sent.find(x => x.method === 'session/new').id,
    result: { sessionId: 'agy_sess_1' }
  });
  // The session's default model is applied with session/set_model before the prompt.
  await until(() => agyChild.sent.some(x => x.method === 'session/set_model' || x.method === 'session/prompt'));
  for (const m of agyChild.sent.filter(x => x.method === 'session/set_model' || x.method === 'session/set_mode')) {
    agyChild.receive({ jsonrpc: '2.0', id: m.id, result: {} });
  }
  await until(() => agyChild.sent.some(x => x.method === 'session/prompt'));
  const promptMsg = agyChild.sent.find(x => x.method === 'session/prompt');

  agyChild.receive({
    jsonrpc: '2.0',
    method: 'session/update',
    params: {
      sessionId: 'agy_sess_1',
      update: {
        sessionUpdate: 'tool_call',
        toolCallId: 'tc_agy_1',
        name: 'edit_file',
        kind: 'edit',
        args: { Path: agyFile }
      }
    }
  });
  fs.writeFileSync(agyFile, 'agy after\n', 'utf8');
  agyChild.receive({
    jsonrpc: '2.0',
    method: 'session/update',
    params: {
      sessionId: 'agy_sess_1',
      update: {
        sessionUpdate: 'tool_call_update',
        toolCallId: 'tc_agy_1',
        name: 'edit_file',
        kind: 'edit',
        args: { Path: agyFile },
        status: 'completed'
      }
    }
  });
  agyChild.receive({
    jsonrpc: '2.0',
    id: promptMsg.id,
    result: { stopReason: 'end_turn', usage: { inputTokens: 10, outputTokens: 5 } }
  });
  await until(() => liveAgy.state === 'idle' && liveAgy.events.some(e => e.type === 'file_change'));

  const agyChange = liveAgy.events.find(e => e.type === 'file_change');
  assert.equal(agyChange.path, 'agy.txt');
  assert.equal(agyChange.added, 1);
  assert.equal(agyChange.removed, 1);
  assert.equal(agyChange.tool, 'Edit');

  // Symlink confinement check on revert
  const outsideDir = path.join(f.dir, 'outside');
  fs.mkdirSync(outsideDir, { recursive: true });
  const outsideFile = path.join(outsideDir, 'secret.txt');
  fs.writeFileSync(outsideFile, 'agy after\n', 'utf8');
  fs.rmSync(agyFile, { force: true });
  let symlinkCreated = false;
  try {
    fs.symlinkSync(outsideFile, agyFile);
    symlinkCreated = true;
  } catch {}
  if (symlinkCreated) {
    const symRevert = await f.request(
      `/api/sessions/${agySession.id}/changes/${agyChange.changeId}/revert`,
      'POST',
      {}
    );
    assert.equal(symRevert.status, 403);
    fs.rmSync(agyFile, { force: true });
  }
  fs.writeFileSync(agyFile, 'agy after\n', 'utf8');

  // Hardlink confinement check on revert
  const hardlinkPartner = path.join(outsideDir, 'hard-partner.txt');
  fs.linkSync(agyFile, hardlinkPartner);
  assert.equal(
    (await f.request(`/api/sessions/${agySession.id}/changes/${agyChange.changeId}/revert`, 'POST', {})).status,
    403
  );
  fs.rmSync(hardlinkPartner, { force: true });

  // Normal revert works once hardlink is removed
  assert.equal(
    (await f.request(`/api/sessions/${agySession.id}/changes/${agyChange.changeId}/revert`, 'POST', {})).status,
    200
  );
  assert.equal(fs.readFileSync(agyFile, 'utf8'), 'agy before\n');

  // 4. Snapshot pruning (7 days age and size cap)
  const snapSessionDir = path.join(f.dir, 'snapshots', claudeSession.id);
  const oldSnapPath = path.join(snapSessionDir, 'chg_old');
  fs.writeFileSync(
    oldSnapPath,
    JSON.stringify({
      changeId: 'chg_old',
      createdAt: new Date(Date.parse('2026-11-01T00:00:00.000Z')).toISOString()
    }),
    'utf8'
  );
  f.daemon.v5.pruneSnapshots({ now: Date.parse('2026-11-19T08:00:00.000Z') });
  assert.equal(fs.existsSync(oldSnapPath), false);
  assert.equal(fs.existsSync(snapFile), true);

  // Size cap pruning
  f.daemon.v5.pruneSnapshots({ maxBytes: 10, now: Date.parse('2026-11-19T08:00:00.000Z') });
  assert.equal(fs.existsSync(snapFile), false);
});

test('section 8.1: per-session queue ordering, deletion, pause/resume and auto-run on idle', async t => {
  const f = await fixture(t);
  const s = (await f.request('/api/sessions', 'POST', { agent: 'claude', cwd: f.root })).body;
  const live = f.daemon.sessions.get(s.id);

  // Start initial turn so session is running
  await f.request(`/api/sessions/${s.id}/messages`, 'POST', { text: 'Initial running turn' });
  assert.equal(live.state, 'running');
  const child = f.children.at(-1);

  // Enqueue 3 items while session is busy
  const q1 = (await f.request(`/api/sessions/${s.id}/queue`, 'POST', { text: 'First prompt' })).body;
  const q2 = (await f.request(`/api/sessions/${s.id}/queue`, 'POST', {
    text: 'Second prompt',
    attachments: ['docs/note.md']
  })).body;
  const q3 = (await f.request(`/api/sessions/${s.id}/queue`, 'POST', { text: 'Third prompt' })).body;

  assert.equal(q3.items.length, 3);
  assert.deepEqual(
    (await f.request(`/api/sessions/${s.id}/queue`)).body.items.map(i => i.id),
    [q1.id, q2.id, q3.id]
  );

  // Reject invalid attachments or reorder payloads
  assert.equal(
    (await f.request(`/api/sessions/${s.id}/queue`, 'POST', { text: 'bad', attachments: ['../escape.txt'] })).status,
    400
  );
  assert.equal(
    (await f.request(`/api/sessions/${s.id}/queue`, 'PATCH', { order: [q1.id, q2.id] })).status,
    400
  );
  assert.equal(
    (await f.request(`/api/sessions/${s.id}/queue`, 'PATCH', { order: [q1.id, q1.id, q2.id] })).status,
    400
  );

  // Reorder to [q3, q2, q1]
  const reordered = await f.request(`/api/sessions/${s.id}/queue`, 'PATCH', {
    order: [q3.id, q2.id, q1.id]
  });
  assert.equal(reordered.status, 200);
  assert.deepEqual(reordered.body.items.map(i => i.id), [q3.id, q2.id, q1.id]);

  // Delete q1
  const afterDel = await f.request(`/api/sessions/${s.id}/queue/${q1.id}`, 'DELETE');
  assert.equal(afterDel.status, 200);
  assert.deepEqual(afterDel.body.items.map(i => i.id), [q3.id, q2.id]);
  assert.equal((await f.request(`/api/sessions/${s.id}/queue/${q1.id}`, 'DELETE')).status, 404);

  // Pause queue, then complete initial turn -> queue must NOT drain while paused
  assert.equal((await f.request(`/api/sessions/${s.id}/queue/pause`, 'POST', {})).body.paused, true);
  child.receive({ type: 'result', total_cost_usd: 0, duration_ms: 10, num_turns: 1 });
  await tick(30);
  assert.equal(live.state, 'idle');
  assert.equal((await f.request(`/api/sessions/${s.id}/queue`)).body.items.length, 2);

  // Resume queue -> q3 runs immediately
  const resumed = await f.request(`/api/sessions/${s.id}/queue/resume`, 'POST', {});
  assert.equal(resumed.status, 200);
  assert.equal(resumed.body.paused, false);
  await until(() => live.state === 'running' && live.events.some(e => e.type === 'user_text' && e.text === 'Third prompt'));
  assert.deepEqual((await f.request(`/api/sessions/${s.id}/queue`)).body.items.map(i => i.id), [q2.id]);

  // Complete q3 turn -> q2 (with @docs/note.md) runs automatically
  child.receive({ type: 'result', total_cost_usd: 0, duration_ms: 10, num_turns: 1 });
  await until(() =>
    live.events.some(e => e.type === 'user_text' && e.text === 'Second prompt\n@docs/note.md')
  );
  assert.deepEqual((await f.request(`/api/sessions/${s.id}/queue`)).body.items, []);
});

test('section 8.2: schedules (at ISO & Asia/Ho_Chi_Minh cron, persistence across restart, run now, limit gating for Claude/Antigravity/Codex)', async t => {
  const f = await fixture(t, { initialNow: Date.parse('2026-11-19T08:00:00.000Z') });
  const existingSession = (await f.request('/api/sessions', 'POST', { agent: 'claude', cwd: f.root })).body;

  // Validation errors
  assert.equal((await f.request('/api/schedules', 'POST', { text: 'missing target', at: '2026-11-19T10:00:00Z' })).status, 400);
  assert.equal((await f.request('/api/schedules', 'POST', { sessionId: existingSession.id, text: 'bad cron', cron: 'invalid cron' })).status, 400);
  assert.equal((await f.request('/api/schedules', 'POST', { sessionId: existingSession.id, text: 'both', at: '2026-11-19T10:00:00Z', cron: '0 2 * * *' })).status, 400);

  // 1. Create one-shot `at` schedule on existing session
  const atSched = (await f.request('/api/schedules', 'POST', {
    sessionId: existingSession.id,
    text: 'Chạy đúng hẹn 10:00 UTC',
    at: '2026-11-19T10:00:00.000Z',
    enabled: true
  })).body;
  assert.ok(atSched.id);

  // 2. Create 5-field cron schedule (02:00 Asia/Ho_Chi_Minh = 19:00 UTC previous day) with newSession
  const cronSched = (await f.request('/api/schedules', 'POST', {
    newSession: { agent: 'claude', cwd: f.root, model: 'sonnet' },
    text: 'Tổng hợp báo cáo mỗi đêm 02:00',
    cron: '0 2 * * *',
    enabled: true
  })).body;
  assert.ok(cronSched.id);

  // Verify persistence in schedules.json across daemon restart
  const reloaded = createDaemon(f.options);
  t.after(() => reloaded.shutdown());
  assert.equal(reloaded.v5.schedules.length, 2);
  reloaded.shutdown();

  // Fake clock: 09:59 UTC -> neither schedule fires
  f.setNow('2026-11-19T09:59:00.000Z');
  await f.daemon.tickSchedules();
  assert.equal((await f.request(`/api/schedules/${atSched.id}`)).body.lastStatus, null);

  // Fake clock: 10:00:05 UTC -> atSched fires once and disables itself
  f.setNow('2026-11-19T10:00:05.000Z');
  await f.daemon.tickSchedules();
  const afterAt = (await f.request(`/api/schedules/${atSched.id}`)).body;
  assert.equal(afterAt.lastStatus, 'ran');
  assert.equal(afterAt.lastSessionId, existingSession.id);
  assert.equal(afterAt.enabled, false);

  // Fake clock: 2026-11-19T19:00:00.000Z (which is 2026-11-20 02:00:00 in Asia/Ho_Chi_Minh) -> cronSched fires and creates a new session
  f.setNow('2026-11-19T19:00:10.000Z');
  await f.daemon.tickSchedules();
  const afterCron = (await f.request(`/api/schedules/${cronSched.id}`)).body;
  assert.equal(afterCron.lastStatus, 'ran');
  assert.ok(afterCron.lastSessionId);
  assert.notEqual(afterCron.lastSessionId, existingSession.id);
  const createdSession = f.daemon.sessions.get(afterCron.lastSessionId);
  assert.equal(createdSession.agent, 'claude');
  assert.equal(createdSession.model, 'sonnet');
  assert.equal(createdSession.cwd, f.root);

  // Ticking again within the same minute does not double-fire
  const prevRunAt = afterCron.lastRunAt;
  f.setNow('2026-11-19T19:00:45.000Z');
  await f.daemon.tickSchedules();
  assert.equal((await f.request(`/api/schedules/${cronSched.id}`)).body.lastRunAt, prevRunAt);

  // 3. Limit gating: Claude (claude-limits.json)
  const claudeLimitsFile = path.join(f.dir, 'claude-limits.json');
  fs.writeFileSync(
    claudeLimitsFile,
    JSON.stringify({
      capturedAt: '2026-11-19T19:00:00.000Z',
      info: {
        unifiedWindows: {
          five_hour: { utilization: 0.85, resetsAt: 1800000000, status: 'allowed' }
        }
      }
    }),
    'utf8'
  );
  const gatedClaude = (await f.request('/api/schedules', 'POST', {
    newSession: { agent: 'claude', cwd: f.root },
    text: 'Chạy khi hạn mức Claude thấp',
    cron: '30 3 * * *',
    enabled: true,
    onlyIfLimitBelow: { agent: 'claude', percent: 80 }
  })).body;

  const skippedClaude = (await f.request(`/api/schedules/${gatedClaude.id}/run`, 'POST', {})).body;
  assert.equal(skippedClaude.lastStatus, 'skipped');
  assert.match(skippedClaude.lastReason, /85%.*80%/);

  // Lower Claude utilization to 40% -> run succeeds
  fs.writeFileSync(
    claudeLimitsFile,
    JSON.stringify({
      capturedAt: '2026-11-19T19:05:00.000Z',
      info: {
        unifiedWindows: {
          five_hour: { utilization: 0.4, resetsAt: 1800000000, status: 'allowed' }
        }
      }
    }),
    'utf8'
  );
  const ranClaude = (await f.request(`/api/schedules/${gatedClaude.id}/run`, 'POST', {})).body;
  assert.equal(ranClaude.lastStatus, 'ran');

  // 4. Limit gating: Antigravity (agy-limits.json)
  const agyLimitsFile = path.join(f.dir, 'agy-limits.json');
  fs.writeFileSync(
    agyLimitsFile,
    JSON.stringify({
      capturedAt: '2026-11-19T19:00:00.000Z',
      limits: [{ label: 'Gemini · 5 giờ', usedPercent: 72.5, resetsAt: null }]
    }),
    'utf8'
  );
  const gatedAgy = (await f.request('/api/schedules', 'POST', {
    newSession: { agent: 'agy', cwd: f.root },
    text: 'Chạy khi hạn mức Antigravity thấp',
    cron: '0 4 * * *',
    enabled: true,
    onlyIfLimitBelow: { agent: 'agy', percent: 50 }
  })).body;
  const skippedAgy = (await f.request(`/api/schedules/${gatedAgy.id}/run`, 'POST', {})).body;
  assert.equal(skippedAgy.lastStatus, 'skipped');
  assert.match(skippedAgy.lastReason, /72\.5%.*50%/);

  await f.request(`/api/schedules/${gatedAgy.id}`, 'PATCH', {
    onlyIfLimitBelow: { agent: 'agy', percent: 80 }
  });
  const ranAgy = (await f.request(`/api/schedules/${gatedAgy.id}/run`, 'POST', {})).body;
  assert.equal(ranAgy.lastStatus, 'ran');

  // 5. Limit gating: Codex (~/.codex/sessions/**/rollout-*.jsonl)
  const codexRollout = path.join(f.home, '.codex', 'sessions', '2026', 'rollout-1.jsonl');
  fs.mkdirSync(path.dirname(codexRollout), { recursive: true });
  fs.writeFileSync(
    codexRollout,
    JSON.stringify({
      timestamp: '2026-11-19T19:00:00.000Z',
      type: 'event_msg',
      payload: {
        type: 'token_count',
        info: { total_token_usage: { input_tokens: 100, output_tokens: 50 } },
        rate_limits: { primary: { used_percent: 65, resets_at: 1800000000, window_minutes: 300 } }
      }
    }) + '\n',
    'utf8'
  );
  const gatedCodex = (await f.request('/api/schedules', 'POST', {
    newSession: { agent: 'codex', cwd: f.root },
    text: 'Chạy khi hạn mức Codex thấp',
    cron: '0 5 * * *',
    enabled: true,
    onlyIfLimitBelow: { agent: 'codex', percent: 60 }
  })).body;
  const skippedCodex = (await f.request(`/api/schedules/${gatedCodex.id}/run`, 'POST', {})).body;
  assert.equal(skippedCodex.lastStatus, 'skipped');
  assert.match(skippedCodex.lastReason, /65%.*60%/);

  await f.request(`/api/schedules/${gatedCodex.id}`, 'PATCH', {
    onlyIfLimitBelow: { agent: 'codex', percent: 70 }
  });
  const ranCodex = (await f.request(`/api/schedules/${gatedCodex.id}/run`, 'POST', {})).body;
  assert.equal(ranCodex.lastStatus, 'ran');

  // Delete schedule
  assert.equal((await f.request(`/api/schedules/${gatedCodex.id}`, 'DELETE')).status, 200);
  assert.equal((await f.request(`/api/schedules/${gatedCodex.id}`)).status, 404);
});

test('section 9: preview reverse proxy allow/deny rules, auth header stripping, WebSocket HMR passthrough and worker boundary', async t => {
  const receivedRequests = [];
  const wsUpgrades = [];
  const upgradedSockets = [];

  const targetServer = http.createServer((req, res) => {
    receivedRequests.push({
      method: req.method,
      url: req.url,
      headers: { ...req.headers }
    });
    if (req.url.startsWith('/assets/app.js')) {
      res.writeHead(200, { 'Content-Type': 'application/javascript; charset=utf-8' });
      res.end('console.log("hello preview");');
      return;
    }
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
    res.end('<!doctype html><html><body><h1>Live Preview</h1></body></html>');
  });

  targetServer.on('upgrade', (req, socket, head) => {
    upgradedSockets.push(socket);
    wsUpgrades.push({ url: req.url, headers: { ...req.headers } });
    socket.write(
      'HTTP/1.1 101 Switching Protocols\r\n' +
      'Upgrade: websocket\r\n' +
      'Connection: Upgrade\r\n' +
      '\r\n'
    );
    if (head && head.length) socket.write(head);
    socket.on('data', chunk => {
      socket.write(Buffer.from(`hmr:${chunk.toString('utf8')}`));
    });
  });

  await new Promise(resolve => targetServer.listen(0, '127.0.0.1', resolve));
  t.after(async () => {
    targetServer.closeAllConnections();
    upgradedSockets.forEach(sock => sock.destroy());
    await new Promise(resolve => targetServer.close(resolve));
  });
  const appPort = targetServer.address().port;

  const f = await fixture(t, {
    ownedPorts: [
      { host: '127.0.0.1', port: appPort, pids: [4321], url: `http://127.0.0.1:${appPort}` },
      // Even if a fixture returned 8765/9222/9224 in ports, the proxy must hard-reject them
      { host: '127.0.0.1', port: 8765, pids: [1], url: 'http://127.0.0.1:8765' },
      { host: '127.0.0.1', port: 9222, pids: [2], url: 'http://127.0.0.1:9222' },
      { host: '127.0.0.1', port: 9224, pids: [3], url: 'http://127.0.0.1:9224' }
    ]
  });

  // 1. Blocked ports 8765, 9222, 9224 are always rejected with 403
  for (const blockedPort of [8765, 9222, 9224]) {
    const res = await f.request(`/api/preview/${blockedPort}/`);
    assert.equal(res.status, 403, `Port ${blockedPort} must be forbidden`);
  }

  // 2. Unowned / root-owned port is rejected with 403; invalid port with 400
  assert.equal((await f.request('/api/preview/65000/')).status, 403);
  assert.equal((await f.request('/api/preview/not-a-port/')).status, 400);

  // 3. Allowed thanh-owned port proxies HTML and JS and strips all auth headers
  const htmlRes = await fetch(`${f.base}/api/preview/${appPort}/index.html?theme=dark`, {
    headers: {
      Authorization: 'Bearer secret',
      Cookie: 'session=top-secret',
      'X-Turbo-Session': 'sess-123',
      'X-Custom-Header': 'kept'
    }
  });
  assert.equal(htmlRes.status, 200);
  assert.match(htmlRes.headers.get('content-type') || '', /text\/html/);
  assert.match(await htmlRes.text(), /<h1>Live Preview<\/h1>/);

  const jsRes = await fetch(`${f.base}/api/preview/${appPort}/assets/app.js?v=42`, {
    headers: { Authorization: 'Bearer secret' }
  });
  assert.equal(jsRes.status, 200);
  assert.equal(await jsRes.text(), 'console.log("hello preview");');

  assert.equal(receivedRequests.length, 2);
  assert.equal(receivedRequests[0].url, '/index.html?theme=dark');
  assert.equal(receivedRequests[0].headers.authorization, undefined);
  assert.equal(receivedRequests[0].headers.cookie, undefined);
  assert.equal(receivedRequests[0].headers['x-turbo-session'], undefined);
  assert.equal(receivedRequests[0].headers['x-custom-header'], 'kept');
  assert.equal(receivedRequests[1].url, '/assets/app.js?v=42');

  // 4. WebSocket (HMR) upgrade passthrough & auth stripping
  const wsResult = await new Promise((resolve, reject) => {
    const req = http.request({
      host: '127.0.0.1',
      port: f.server.address().port,
      path: `/api/preview/${appPort}/__vite_hmr`,
      headers: {
        Authorization: 'Bearer secret',
        Cookie: 'secret=1',
        Connection: 'Upgrade',
        Upgrade: 'websocket',
        'Sec-WebSocket-Key': 'dGhlIHNhbXBsZSBub25jZQ==',
        'Sec-WebSocket-Version': '13'
      }
    });
    req.on('upgrade', (res, socket) => {
      socket.once('data', chunk => {
        socket.end();
        resolve({ statusCode: res.statusCode, message: chunk.toString('utf8') });
      });
      socket.write('ping');
    });
    req.on('response', res => {
      reject(new Error(`Unexpected non-upgrade response: ${res.statusCode}`));
    });
    req.on('error', reject);
    req.end();
  });
  assert.equal(wsResult.statusCode, 101);
  assert.equal(wsResult.message, 'hmr:ping');
  assert.equal(wsUpgrades.length, 1);
  assert.equal(wsUpgrades[0].url, '/__vite_hmr');
  assert.equal(wsUpgrades[0].headers.authorization, undefined);
  assert.equal(wsUpgrades[0].headers.cookie, undefined);

  // WebSocket upgrade on blocked port 8765 is rejected with 403
  const blockedWsStatus = await new Promise((resolve, reject) => {
    const req = http.request({
      host: '127.0.0.1',
      port: f.server.address().port,
      path: '/api/preview/8765/__vite_hmr',
      headers: {
        Authorization: 'Bearer secret',
        Connection: 'Upgrade',
        Upgrade: 'websocket'
      }
    });
    req.on('response', res => {
      res.resume();
      resolve(res.statusCode);
    });
    req.on('error', reject);
    req.end();
  });
  assert.equal(blockedWsStatus, 403);

  // 5. Worker boundary check: spawns v5.mjs as user thanh with cleared TURBO_ANDROID_TOKEN
  const workers = [];
  const wf = await fixture(t, {
    v5Operation: undefined,
    managementSpawn(command, args, opts) {
      const child = fakeChild(command, args, opts);
      workers.push(child);
      let input = '';
      child.stdin.on('data', chunk => {
        input += chunk;
      });
      child.stdin.on('end', async () => {
        try {
          child.stdout.write(JSON.stringify({ value: await operation(JSON.parse(input)) }));
        } catch (err) {
          child.stdout.write(JSON.stringify({ error: err.message, status: err.status || 400 }));
        }
        child.close(0);
      });
      return child;
    }
  });
  t.after(() => workers.forEach(c => { c.stdin.destroy(); c.stdout.destroy(); c.stderr.destroy(); }));

  const sched = (await wf.request('/api/schedules', 'POST', {
    newSession: { agent: 'codex', cwd: wf.root },
    text: 'Check worker boundary for codex limits',
    cron: '0 2 * * *',
    enabled: true,
    onlyIfLimitBelow: { agent: 'codex', percent: 90 }
  })).body;
  const runRes = await wf.request(`/api/schedules/${sched.id}/run`, 'POST', {});
  assert.equal(runRes.status, 200);
  assert.ok(workers.length >= 1);
  assert.equal(workers[0].opts.env.USER, 'thanh');
  assert.equal(workers[0].opts.env.TURBO_ANDROID_TOKEN, '');
  assert.ok(workers[0].args.some(arg => arg.endsWith('v5.mjs')));

  // Direct unit tests for diff and cron helpers
  const d = computeUnifiedDiff('a.txt', '1\n2\n3\n', '1\n20\n3\n');
  assert.equal(d.added, 1);
  assert.equal(d.removed, 1);
  assert.ok(parseCronExpression('*/15 0-6 1,15 * 1-5'));
  assert.equal(cronMatches('0 2 * * *', Date.parse('2026-11-19T19:00:00.000Z')), true);
  assert.equal(cronMatches('0 2 * * *', Date.parse('2026-11-19T02:00:00.000Z')), false);
});
