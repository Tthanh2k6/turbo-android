import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { PassThrough } from 'node:stream';
import test from 'node:test';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import { evaluatePolicy, PERMISSION_MODES, READ_LIKE_CLAUDE_TOOLS } from '../daemon/agent-policy.mjs';
import { claudePermissionMode, formatClaudeQuestionAnswers, extractExitPlanText } from '../daemon/adapters/claude.mjs';
import { formatCodexUserInputAnswers } from '../daemon/adapters/codex.mjs';
import { agyModeForPermissionMode } from '../daemon/adapters/agy.mjs';
import { opencodeAgentForPermissionMode } from '../daemon/adapters/opencode.mjs';
import { userFileOperation } from '../daemon/user-files.mjs';

const tick = (ms = 15) => new Promise((r) => setTimeout(r, ms));

async function until(check, timeoutMs = 4000) {
  const deadline = Date.now() + timeoutMs;
  while (!check()) {
    if (Date.now() > deadline) throw new Error('Timed out waiting for condition');
    await tick(10);
  }
}

function makeFakeChild() {
  const child = new EventEmitter();
  Object.assign(child, {
    stdin: new PassThrough(),
    stdout: new PassThrough(),
    stderr: new PassThrough(),
    exitCode: null,
    killed: false,
    sent: [],
    kill(sig) {
      this.signal = sig;
      this.killed = true;
      this.close(0);
    },
    close(code = 0) {
      if (this.exitCode !== null) return;
      this.exitCode = code;
      this.emit('close', code);
    },
    receive(obj) {
      this.stdout.write(`${JSON.stringify(obj)}\n`);
    }
  });
  let buf = '';
  child.stdin.on('data', (chunk) => {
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

async function setupFixture(t, extraOptions = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-d1-a1-'));
  const home = path.join(dir, 'home');
  fs.mkdirSync(home, { recursive: true });
  const children = [];

  const daemon = createDaemon({
    token: 'secret',
    home,
    sessionsDir: path.join(dir, 'sessions'),
    auditPath: path.join(dir, 'audit.jsonl'),
    mcpConfigPath: path.join(dir, 'builtin.json'),
    agents: ['claude', 'codex', 'agy', 'opencode'].map((id) => ({ id, available: true, version: '1.0.0' })),
    isAgentLoggedIn: () => true,
    userFiles: userFileOperation,
    spawn(command, args, opts) {
      const child = makeFakeChild();
      Object.assign(child, { command, args, opts });
      children.push(child);
      return child;
    },
    ...extraOptions
  });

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
    for (const c of children) {
      c.close();
      c.stdin.destroy();
      c.stdout.destroy();
      c.stderr.destroy();
    }
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
    fs.rmSync(dir, { recursive: true, force: true });
  });

  return { dir, home, daemon, server, base, children, request };
}

test('policy & helper unit tests for D1 and A1', () => {
  assert.equal(READ_LIKE_CLAUDE_TOOLS.has('AskUserQuestion'), false);
  assert.equal(READ_LIKE_CLAUDE_TOOLS.has('ExitPlanMode'), false);
  for (const mode of PERMISSION_MODES) {
    assert.equal(evaluatePolicy('AskUserQuestion', {}, { mode }).decision, 'ask');
    assert.equal(evaluatePolicy('ExitPlanMode', {}, { mode }).decision, 'ask');
  }

  assert.equal(claudePermissionMode('plan'), 'plan');
  assert.equal(claudePermissionMode('auto'), 'default');
  assert.equal(agyModeForPermissionMode('plan'), 'plan');
  assert.equal(agyModeForPermissionMode('auto'), 'default');
  assert.equal(opencodeAgentForPermissionMode('plan'), 'plan');
  assert.equal(opencodeAgentForPermissionMode('auto'), undefined);

  const claudeAns = formatClaudeQuestionAnswers(
    [{ question: 'Pick features?', header: 'Features', multiSelect: true }],
    { 'Pick features?': ['Auth', 'Cache'] }
  );
  assert.deepEqual(claudeAns, { 'Pick features?': 'Auth, Cache' });

  const codexAns = formatCodexUserInputAnswers(
    [
      { id: 'q_db', question: 'Which DB?', header: 'DB' },
      { id: 'q_tags', question: 'Which tags?', header: 'Tags' }
    ],
    { 'Which DB?': 'Postgres', q_tags: ['fast', 'typed'] }
  );
  assert.deepEqual(codexAns, {
    answers: {
      q_db: { answers: ['Postgres'] },
      q_tags: { answers: ['fast', 'typed'] }
    }
  });

  assert.equal(extractExitPlanText({ plan: '# My Plan' }, 'fallback'), '# My Plan');
  assert.equal(extractExitPlanText({}, 'fallback assistant plan'), 'fallback assistant plan');
});

test('D1 Claude AskUserQuestion emits question event, waits, returns updatedInput.answers, and cancels on stop', async (t) => {
  const { home, daemon, children, request } = await setupFixture(t);
  const created = await request('/api/sessions', 'POST', { agent: 'claude', cwd: home, permissionMode: 'auto' });
  assert.equal(created.status, 200);
  const sessionId = created.body.id;
  const session = daemon.sessions.get(sessionId);

  await request(`/api/sessions/${sessionId}/messages`, 'POST', { text: 'help me configure' });
  await until(() => children.length === 1);
  const child = children[0];

  const askInput = {
    questions: [
      {
        question: 'Which library should we use?',
        header: 'Library',
        options: [
          { label: 'dayjs', description: 'Lightweight' },
          { label: 'date-fns', description: 'Modular' }
        ],
        multiSelect: false
      },
      {
        question: 'Which features to enable?',
        header: 'Features',
        options: [
          { label: 'Auth', description: 'OAuth login' },
          { label: 'Cache', description: 'Redis cache' }
        ],
        multiSelect: true
      }
    ]
  };

  child.receive({
    type: 'control_request',
    request_id: 'req_ask_1',
    request: { subtype: 'can_use_tool', tool_name: 'AskUserQuestion', input: askInput }
  });

  await until(() => daemon.pendingQuestions.size === 1);
  // Must NOT auto-allow!
  assert.equal(child.sent.find((m) => m.response?.request_id === 'req_ask_1'), undefined);

  const qEv = session.events.find((e) => e.type === 'question');
  assert.ok(qEv);
  assert.equal(typeof qEv.seq, 'number');
  assert.equal(qEv.questions.length, 2);
  assert.equal(qEv.questions[0].question, 'Which library should we use?');
  assert.equal(qEv.questions[0].header, 'Library');
  assert.equal(qEv.questions[0].multiSelect, false);
  assert.equal(qEv.questions[1].multiSelect, true);

  // Validation errors
  assert.equal((await request(`/api/sessions/${sessionId}/questions/${qEv.id}`, 'POST', { answers: 'bad' })).status, 400);
  assert.equal((await request(`/api/sessions/${sessionId}/questions/missing`, 'POST', { answers: {} })).status, 404);

  // Answer the question
  const answerRes = await request(`/api/sessions/${sessionId}/questions/${qEv.id}`, 'POST', {
    answers: {
      'Which library should we use?': 'dayjs',
      'Which features to enable?': ['Auth', 'Cache']
    }
  });
  assert.equal(answerRes.status, 200);
  assert.equal(answerRes.body.ok, true);
  assert.equal(daemon.pendingQuestions.size, 0);

  // Resolved event emitted without cancelled
  const resolvedEv = session.events.find((e) => e.type === 'question_resolved' && e.id === qEv.id);
  assert.ok(resolvedEv);
  assert.equal(resolvedEv.cancelled, undefined);

  // Claude received allow with updatedInput.answers
  await until(() => child.sent.some((m) => m.response?.request_id === 'req_ask_1'));
  const ctrlReply = child.sent.find((m) => m.response?.request_id === 'req_ask_1');
  assert.equal(ctrlReply.response.response.behavior, 'allow');
  assert.deepEqual(ctrlReply.response.response.updatedInput.answers, {
    'Which library should we use?': 'dayjs',
    'Which features to enable?': 'Auth, Cache'
  });
  assert.deepEqual(ctrlReply.response.response.updatedInput.questions, askInput.questions);

  // Second answer to same qid returns 404
  assert.equal((await request(`/api/sessions/${sessionId}/questions/${qEv.id}`, 'POST', { answers: {} })).status, 404);

  // Verify persisted to session jsonl
  const jsonl = fs.readFileSync(path.join(path.dirname(home), 'sessions', `${sessionId}.jsonl`), 'utf8');
  assert.ok(jsonl.includes('"type":"question"'));
  assert.ok(jsonl.includes('"type":"question_resolved"'));

  // Test cancellation on session stop
  child.receive({
    type: 'control_request',
    request_id: 'req_ask_2',
    request: {
      subtype: 'can_use_tool',
      tool_name: 'AskUserQuestion',
      input: { questions: [{ question: 'Proceed?', options: [{ label: 'Yes' }], multiSelect: false }] }
    }
  });
  await until(() => daemon.pendingQuestions.size === 1);
  const qEv2 = session.events.findLast((e) => e.type === 'question');
  await request(`/api/sessions/${sessionId}/stop`, 'POST');
  assert.equal(daemon.pendingQuestions.size, 0);
  const cancelledEv = session.events.find((e) => e.type === 'question_resolved' && e.id === qEv2.id);
  assert.ok(cancelledEv);
  assert.equal(cancelledEv.cancelled, true);
});

test('D1 Codex item/tool/requestUserInput emits question, maps answers to Codex schema, and cancels on stop', async (t) => {
  const { home, daemon, children, request } = await setupFixture(t);
  const created = await request('/api/sessions', 'POST', { agent: 'codex', cwd: home, permissionMode: 'auto' });
  const sessionId = created.body.id;
  const session = daemon.sessions.get(sessionId);

  await request(`/api/sessions/${sessionId}/messages`, 'POST', { text: 'ask me something' });
  await until(() => children.length === 1);
  const child = children[0];

  const initReq = await (async () => {
    await until(() => child.sent.some((m) => m.method === 'initialize'));
    return child.sent.find((m) => m.method === 'initialize');
  })();
  child.receive({ id: initReq.id, result: {} });
  await until(() => child.sent.some((m) => m.method === 'thread/start'));
  const threadReq = child.sent.find((m) => m.method === 'thread/start');
  child.receive({ id: threadReq.id, result: { thread: { id: 'thr_1' } } });
  await until(() => child.sent.some((m) => m.method === 'turn/start'));
  const turnReq = child.sent.find((m) => m.method === 'turn/start');
  child.receive({ id: turnReq.id, result: { turn: { id: 'turn_1' } } });

  // Codex sends item/tool/requestUserInput
  child.receive({
    id: 77,
    method: 'item/tool/requestUserInput',
    params: {
      threadId: 'thr_1',
      turnId: 'turn_1',
      itemId: 'item_1',
      isBlocking: true,
      questions: [
        {
          id: 'auth_choice',
          header: 'Auth',
          question: 'Which auth flow?',
          options: [
            { label: 'OAuth', description: 'Recommended' },
            { label: 'API Key', description: 'Static key' }
          ]
        }
      ]
    }
  });

  await until(() => daemon.pendingQuestions.size === 1);
  // Must NOT reply -32601
  assert.equal(child.sent.find((m) => m.id === 77), undefined);

  const qEv = session.events.find((e) => e.type === 'question');
  assert.ok(qEv);
  assert.equal(qEv.questions[0].question, 'Which auth flow?');
  assert.equal(qEv.questions[0].header, 'Auth');
  assert.equal(qEv.questions[0].options.length, 2);

  // Answer keyed by question text
  const ansRes = await request(`/api/sessions/${sessionId}/questions/${qEv.id}`, 'POST', {
    answers: { 'Which auth flow?': 'OAuth' }
  });
  assert.equal(ansRes.status, 200);
  await until(() => child.sent.some((m) => m.id === 77));
  const codexReply = child.sent.find((m) => m.id === 77);
  assert.deepEqual(codexReply.result, {
    answers: {
      auth_choice: { answers: ['OAuth'] }
    }
  });
  const resolvedEv = session.events.find((e) => e.type === 'question_resolved' && e.id === qEv.id);
  assert.ok(resolvedEv);
  assert.equal(resolvedEv.cancelled, undefined);

  // Second request cancelled by STOP
  child.receive({
    id: 78,
    method: 'item/tool/requestUserInput',
    params: {
      threadId: 'thr_1',
      turnId: 'turn_1',
      itemId: 'item_2',
      isBlocking: true,
      questions: [{ id: 'confirm', header: 'Confirm', question: 'Continue?', options: null }]
    }
  });
  await until(() => daemon.pendingQuestions.size === 1);
  const qEv2 = session.events.findLast((e) => e.type === 'question');
  await request(`/api/sessions/${sessionId}/stop`, 'POST');
  assert.equal(daemon.pendingQuestions.size, 0);
  const cancelledEv = session.events.find((e) => e.type === 'question_resolved' && e.id === qEv2.id);
  assert.ok(cancelledEv);
  assert.equal(cancelledEv.cancelled, true);
});

test('A1 Claude ExitPlanMode: approve switches mode & allows edits, reject sends feedback, stop cancels', async (t) => {
  const { home, daemon, children, request } = await setupFixture(t);
  const created = await request('/api/sessions', 'POST', { agent: 'claude', cwd: home, permissionMode: 'plan' });
  const sessionId = created.body.id;
  const session = daemon.sessions.get(sessionId);

  await request(`/api/sessions/${sessionId}/messages`, 'POST', { text: 'plan a refactor' });
  await until(() => children.length === 1);
  const child = children[0];
  const pmIdx = child.args.indexOf('--permission-mode');
  assert.equal(child.args[pmIdx + 1], 'plan');

  // 1. Reject with feedback (and test fallback to lastAssistantText when input.plan is omitted)
  child.receive({
    type: 'assistant',
    message: { content: [{ type: 'text', text: 'Plan from assistant text' }] }
  });
  await tick();

  child.receive({
    type: 'control_request',
    request_id: 'req_plan_reject',
    request: { subtype: 'can_use_tool', tool_name: 'ExitPlanMode', input: {} }
  });
  await until(() => daemon.pendingPlans.size === 1);
  assert.equal(child.sent.find((m) => m.response?.request_id === 'req_plan_reject'), undefined);

  const pEv1 = session.events.find((e) => e.type === 'plan_proposed');
  assert.ok(pEv1);
  assert.equal(pEv1.text, 'Plan from assistant text');

  // Invalid decision / mode validation
  assert.equal((await request(`/api/sessions/${sessionId}/plans/${pEv1.id}`, 'POST', { decision: 'maybe' })).status, 400);
  assert.equal((await request(`/api/sessions/${sessionId}/plans/${pEv1.id}`, 'POST', { decision: 'approve', mode: 'bogus' })).status, 400);
  assert.equal((await request(`/api/sessions/${sessionId}/plans/missing`, 'POST', { decision: 'approve' })).status, 404);

  const rejectRes = await request(`/api/sessions/${sessionId}/plans/${pEv1.id}`, 'POST', {
    decision: 'reject',
    feedback: 'Thêm bước kiểm tra rollback'
  });
  assert.equal(rejectRes.status, 200);
  assert.equal(rejectRes.body.decision, 'reject');
  assert.equal(session.permissionMode, 'plan');

  await until(() => child.sent.some((m) => m.response?.request_id === 'req_plan_reject'));
  const rejectReply = child.sent.find((m) => m.response?.request_id === 'req_plan_reject');
  assert.equal(rejectReply.response.response.behavior, 'deny');
  assert.match(rejectReply.response.response.message, /Thêm bước kiểm tra rollback/);

  const pRes1 = session.events.find((e) => e.type === 'plan_resolved' && e.id === pEv1.id);
  assert.ok(pRes1);
  assert.equal(pRes1.decision, 'reject');

  // 2. Approve with mode: 'acceptEdits' -> transitions session to 'accept-edits' & allows tool
  const planInput = {
    plan: '1. Update daemon\n2. Add tests',
    steps: [
      { text: 'Update daemon', status: 'pending' },
      { text: 'Add tests', status: 'pending' }
    ]
  };
  child.receive({
    type: 'control_request',
    request_id: 'req_plan_approve',
    request: { subtype: 'can_use_tool', tool_name: 'ExitPlanMode', input: planInput }
  });
  await until(() => daemon.pendingPlans.size === 1);
  const pEv2 = session.events.findLast((e) => e.type === 'plan_proposed');
  assert.equal(pEv2.text, planInput.plan);
  assert.equal(pEv2.steps.length, 2);

  const approveRes = await request(`/api/sessions/${sessionId}/plans/${pEv2.id}`, 'POST', {
    decision: 'approve',
    mode: 'acceptEdits'
  });
  assert.equal(approveRes.status, 200);
  assert.equal(approveRes.body.decision, 'approve');
  assert.equal(approveRes.body.mode, 'accept-edits');
  assert.equal(session.permissionMode, 'accept-edits');

  await until(() => child.sent.some((m) => m.response?.request_id === 'req_plan_approve'));
  const approveReply = child.sent.find((m) => m.response?.request_id === 'req_plan_approve');
  assert.equal(approveReply.response.response.behavior, 'allow');
  assert.deepEqual(approveReply.response.response.updatedInput, planInput);

  const pRes2 = session.events.find((e) => e.type === 'plan_resolved' && e.id === pEv2.id);
  assert.ok(pRes2);
  assert.equal(pRes2.decision, 'approve');
  assert.equal(pRes2.mode, 'accept-edits');

  // Subsequent Edit inside cwd is now auto-allowed under 'accept-edits'
  child.receive({
    type: 'control_request',
    request_id: 'req_edit_after_plan',
    request: { subtype: 'can_use_tool', tool_name: 'Edit', input: { file_path: path.join(home, 'app.js') } }
  });
  await until(() => child.sent.some((m) => m.response?.request_id === 'req_edit_after_plan'));
  const editReply = child.sent.find((m) => m.response?.request_id === 'req_edit_after_plan');
  assert.equal(editReply.response.response.behavior, 'allow');

  // 3. Cancel pending plan on stop
  child.receive({
    type: 'control_request',
    request_id: 'req_plan_cancel',
    request: { subtype: 'can_use_tool', tool_name: 'ExitPlanMode', input: { plan: 'Cancel me' } }
  });
  await until(() => daemon.pendingPlans.size === 1);
  const pEv3 = session.events.findLast((e) => e.type === 'plan_proposed');
  await request(`/api/sessions/${sessionId}/stop`, 'POST');
  assert.equal(daemon.pendingPlans.size, 0);
  const pRes3 = session.events.find((e) => e.type === 'plan_resolved' && e.id === pEv3.id);
  assert.ok(pRes3);
  assert.equal(pRes3.cancelled, true);
});

test('A1 Claude plan approval syncs the live mode (no respawn mid-turn); replacement clears pending cards', async (t) => {
  const { home, daemon, children, request } = await setupFixture(t);
  const created = await request('/api/sessions', 'POST', { agent: 'claude', cwd: home, permissionMode: 'plan' });
  const sessionId = created.body.id;
  await request(`/api/sessions/${sessionId}/messages`, 'POST', { text: 'plan it' });
  await until(() => children.length === 1);
  const child = children[0];

  child.receive({ type: 'control_request', request_id: 'req_plan', request: { subtype: 'can_use_tool', tool_name: 'ExitPlanMode', input: { plan: 'P' } } });
  await until(() => daemon.pendingPlans.size === 1);
  const planId = [...daemon.pendingPlans.keys()][0];
  assert.equal((await request(`/api/sessions/${sessionId}/plans/${planId}`, 'POST', { decision: 'approve', mode: 'acceptEdits' })).status, 200);
  await until(() => child.sent.some((m) => m.response?.request_id === 'req_plan'));
  const setMode = child.sent.find((m) => m.type === 'control_request' && m.request?.subtype === 'set_permission_mode');
  assert.ok(setMode, 'running CLI is told to leave plan mode');
  assert.equal(setMode.request.mode, 'default');

  // The turn is still running; a follow-up message must reach the same process.
  assert.equal((await request(`/api/sessions/${sessionId}/messages`, 'POST', { text: 'tiếp tục' })).status, 202);
  await until(() => child.sent.some((m) => m.type === 'user' && m.message?.content?.[0]?.text === 'tiếp tục'));
  assert.equal(children.length, 1, 'no respawn after plan approval');
  assert.equal(child.killed, false);

  // A real config change replaces the process: the old process's pending question and plan are
  // cancelled, answered on the old process, and never sent to the new one.
  child.receive({ type: 'control_request', request_id: 'req_q_old', request: { subtype: 'can_use_tool', tool_name: 'AskUserQuestion', input: { questions: [{ question: 'A?', header: 'A' }] } } });
  child.receive({ type: 'control_request', request_id: 'req_plan_old', request: { subtype: 'can_use_tool', tool_name: 'ExitPlanMode', input: { plan: 'Q' } } });
  await until(() => daemon.pendingQuestions.size === 1 && daemon.pendingPlans.size === 1);
  assert.equal((await request(`/api/sessions/${sessionId}`, 'PATCH', { model: 'opus' })).status, 200);
  assert.equal((await request(`/api/sessions/${sessionId}/messages`, 'POST', { text: 'model mới' })).status, 202);
  await until(() => children.length === 2);
  assert.equal(daemon.pendingQuestions.size, 0);
  assert.equal(daemon.pendingPlans.size, 0);
  const session = daemon.sessions.get(sessionId);
  assert.ok(session.events.some((e) => e.type === 'plan_resolved' && e.cancelled));
  assert.ok(session.events.some((e) => e.type === 'question_resolved' && e.cancelled));
  const newChild = children[1];
  for (const id of ['req_q_old', 'req_plan_old']) {
    assert.ok(!newChild.sent.some((m) => m.response?.request_id === id), `${id} not sent to the new process`);
  }
  // A late request from the dying process is refused on that process, without a new card.
  child.receive({ type: 'control_request', request_id: 'req_late', request: { subtype: 'can_use_tool', tool_name: 'ExitPlanMode', input: { plan: 'late' } } });
  await until(() => child.sent.some((m) => m.response?.request_id === 'req_late'));
  assert.equal(child.sent.find((m) => m.response?.request_id === 'req_late').response.response.behavior, 'deny');
  assert.equal(daemon.pendingPlans.size, 0);
});

test('A1 OpenCode sends agent:"plan" in plan mode and Agy sends session/set_mode plan', async (t) => {
  const ocRequests = [];
  let sseRes = null;
  const ocServer = http.createServer(async (req, res) => {
    const u = new URL(req.url, 'http://127.0.0.1');
    let raw = '';
    for await (const chunk of req) raw += chunk;
    const body = raw ? JSON.parse(raw) : null;
    ocRequests.push({ method: req.method, path: u.pathname, body });
    if (u.pathname === '/event') {
      sseRes = res;
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      res.write(': ready\n\n');
      return;
    }
    if (u.pathname === '/global/health') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ healthy: true }));
      return;
    }
    if (u.pathname === '/session' && req.method === 'POST') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id: 'oc_plan_1' }));
      return;
    }
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ ok: true }));
  });
  await new Promise((r) => ocServer.listen(0, '127.0.0.1', r));
  t.after(async () => {
    sseRes?.end();
    ocServer.closeAllConnections();
    await new Promise((r) => ocServer.close(r));
  });

  const { home, children, request } = await setupFixture(t, {
    opencodePort: ocServer.address().port
  });

  // OpenCode in plan mode -> prompt_async has agent: 'plan'
  const sOc = (await request('/api/sessions', 'POST', { agent: 'opencode', cwd: home, permissionMode: 'plan' })).body;
  await request(`/api/sessions/${sOc.id}/messages`, 'POST', { text: 'make a plan' });
  await until(() => ocRequests.some((r) => r.path === '/session/oc_plan_1/prompt_async'));
  const planPrompt = ocRequests.find((r) => r.path === '/session/oc_plan_1/prompt_async');
  assert.equal(planPrompt.body.agent, 'plan');

  // Complete turn, switch to auto, send again -> agent omitted
  sseRes.write(`data: ${JSON.stringify({ type: 'session.idle', properties: { sessionID: 'oc_plan_1' } })}\n\n`);
  await tick(30);
  await request(`/api/sessions/${sOc.id}`, 'PATCH', { permissionMode: 'auto' });
  await request(`/api/sessions/${sOc.id}/messages`, 'POST', { text: 'execute' });
  await until(() => ocRequests.filter((r) => r.path === '/session/oc_plan_1/prompt_async').length === 2);
  const autoPrompt = ocRequests.filter((r) => r.path === '/session/oc_plan_1/prompt_async')[1];
  assert.equal(autoPrompt.body.agent, undefined);

  // Agy in plan mode -> sends session/set_mode { modeId: 'plan' }, then switching to auto sends { modeId: 'default' }
  const sAgy = (await request('/api/sessions', 'POST', { agent: 'agy', cwd: home, permissionMode: 'plan' })).body;
  await request(`/api/sessions/${sAgy.id}/messages`, 'POST', { text: 'plan with agy' });
  await until(() => children.some((c) => c.args.includes('acp')));
  const agyChild = children.find((c) => c.args.includes('acp'));
  await until(() => agyChild.sent.some((m) => m.method === 'initialize'));
  agyChild.receive({ jsonrpc: '2.0', id: agyChild.sent.find((m) => m.method === 'initialize').id, result: { protocolVersion: 1, agentCapabilities: {} } });
  await until(() => agyChild.sent.some((m) => m.method === 'session/new'));
  agyChild.receive({ jsonrpc: '2.0', id: agyChild.sent.find((m) => m.method === 'session/new').id, result: { sessionId: 'agy_plan_1' } });
  await until(() => agyChild.sent.some((m) => m.method === 'session/set_mode'));
  const setModePlan = agyChild.sent.find((m) => m.method === 'session/set_mode');
  assert.equal(setModePlan.params.modeId, 'plan');
  for (const m of agyChild.sent.filter((x) => x.method === 'session/set_model' || x.method === 'session/set_mode')) {
    agyChild.receive({ jsonrpc: '2.0', id: m.id, result: {} });
  }
  await until(() => agyChild.sent.some((m) => m.method === 'session/prompt'));
  agyChild.receive({ jsonrpc: '2.0', id: agyChild.sent.find((m) => m.method === 'session/prompt').id, result: { text: 'planned' } });
  await tick(20);

  const patchPromise = request(`/api/sessions/${sAgy.id}`, 'PATCH', { permissionMode: 'auto' });
  await until(() => agyChild.sent.filter((m) => m.method === 'session/set_mode').length === 2);
  const setModeDefault = agyChild.sent.filter((m) => m.method === 'session/set_mode')[1];
  assert.equal(setModeDefault.params.modeId, 'default');
  agyChild.receive({ jsonrpc: '2.0', id: setModeDefault.id, result: {} });
  await patchPromise;
});
