import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { PassThrough } from 'node:stream';
import test from 'node:test';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import { normalizeTodoStatus, normalizeTodoItems } from '../daemon/adapters/base.mjs';
import { mapClaudeStreamLine, parseClaudeInitMetadata } from '../daemon/adapters/claude.mjs';
import { v4Operation, mergeSessionCommands } from '../daemon/v4.mjs';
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
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-f1-c1-e1-'));
  const home = path.join(dir, 'home');
  const root = path.join(dir, 'project');
  fs.mkdirSync(home, { recursive: true });
  fs.mkdirSync(root, { recursive: true });
  const children = [];

  const settingsPath = path.join(dir, 'settings.json');
  fs.writeFileSync(settingsPath, JSON.stringify({ defaultCwd: root, projects: [{ name: 'project', path: root }] }));

  const daemon = createDaemon({
    token: 'secret',
    home,
    settingsPath,
    sessionsDir: path.join(dir, 'sessions'),
    auditPath: path.join(dir, 'audit.jsonl'),
    mcpConfigPath: path.join(dir, 'builtin.json'),
    agents: ['claude', 'codex', 'agy', 'opencode'].map((id) => ({ id, available: true, version: '1.0.0' })),
    isAgentLoggedIn: () => true,
    userFiles: userFileOperation,
    v4Operation,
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

  return { dir, home, root, daemon, server, base, children, request };
}

test('unit tests: todo normalization, Claude parent_tool_use_id, and init metadata parsing', () => {
  // F1 status normalization
  assert.equal(normalizeTodoStatus('pending'), 'pending');
  assert.equal(normalizeTodoStatus('in_progress'), 'in_progress');
  assert.equal(normalizeTodoStatus('inProgress'), 'in_progress');
  assert.equal(normalizeTodoStatus('in-progress'), 'in_progress');
  assert.equal(normalizeTodoStatus('completed'), 'done');
  assert.equal(normalizeTodoStatus('done'), 'done');
  assert.equal(normalizeTodoStatus('cancelled'), 'done');
  assert.equal(normalizeTodoStatus('unknown'), 'pending');

  // F1 items normalization
  assert.equal(normalizeTodoItems(null), null);
  assert.deepEqual(
    normalizeTodoItems([
      { content: 'Read docs', status: 'completed', activeForm: 'Reading docs' },
      { content: '', status: 'in_progress', activeForm: 'Writing tests' },
      { step: 'Run test suite', status: 'inProgress' },
      { content: '   ', status: 'pending' }
    ]),
    [
      { text: 'Read docs', status: 'done' },
      { text: 'Writing tests', status: 'in_progress' },
      { text: 'Run test suite', status: 'in_progress' }
    ]
  );

  // F1 Claude TodoWrite keeps tool_use AND emits todos
  const todoMapped = mapClaudeStreamLine({
    type: 'assistant',
    parent_tool_use_id: null,
    message: {
      role: 'assistant',
      content: [
        {
          type: 'tool_use',
          id: 'toolu_todo_1',
          name: 'TodoWrite',
          input: {
            todos: [
              { content: 'Step 1', status: 'completed', activeForm: 'Doing step 1' },
              { content: 'Step 2', status: 'in_progress', activeForm: 'Doing step 2' }
            ]
          }
        }
      ]
    }
  });
  assert.equal(todoMapped.events.length, 2);
  assert.equal(todoMapped.events[0].type, 'tool_use');
  assert.equal(todoMapped.events[0].tool, 'TodoWrite');
  assert.equal(Object.hasOwn(todoMapped.events[0], 'parentToolUseId'), false);
  assert.deepEqual(todoMapped.events[1], {
    type: 'todos',
    items: [
      { text: 'Step 1', status: 'done' },
      { text: 'Step 2', status: 'in_progress' }
    ]
  });

  // C1 parent_tool_use_id attached only when non-null
  const subDelta = mapClaudeStreamLine({
    type: 'stream_event',
    parent_tool_use_id: 'toolu_agent_1',
    event: { type: 'content_block_delta', delta: { type: 'text_delta', text: 'Scanning...' } }
  });
  assert.deepEqual(subDelta.events, [
    { type: 'assistant_text', text: 'Scanning...', partial: true, parentToolUseId: 'toolu_agent_1' }
  ]);

  const mainDelta = mapClaudeStreamLine({
    type: 'stream_event',
    parent_tool_use_id: null,
    event: { type: 'content_block_delta', delta: { type: 'text_delta', text: 'Main...' } }
  });
  assert.deepEqual(mainDelta.events, [
    { type: 'assistant_text', text: 'Main...', partial: true }
  ]);
  assert.equal(Object.hasOwn(mainDelta.events[0], 'parentToolUseId'), false);

  const subAssistant = mapClaudeStreamLine({
    type: 'assistant',
    parent_tool_use_id: 'toolu_agent_1',
    message: {
      role: 'assistant',
      content: [
        { type: 'text', text: 'Found 3 files' },
        { type: 'tool_use', id: 'toolu_grep_1', name: 'Grep', input: { pattern: 'createV4' } }
      ]
    }
  });
  assert.equal(subAssistant.events[0].parentToolUseId, 'toolu_agent_1');
  assert.equal(subAssistant.events[1].parentToolUseId, 'toolu_agent_1');

  const subResult = mapClaudeStreamLine({
    type: 'user',
    parent_tool_use_id: 'toolu_agent_1',
    message: {
      role: 'user',
      content: [{ type: 'tool_result', tool_use_id: 'toolu_grep_1', is_error: false, content: 'daemon/v4.mjs' }]
    }
  });
  assert.equal(subResult.events[0].type, 'tool_result');
  assert.equal(subResult.events[0].parentToolUseId, 'toolu_agent_1');

  // C1 Task / Agent tool preserves subagent_type and description
  const spawnAgent = mapClaudeStreamLine({
    type: 'assistant',
    parent_tool_use_id: null,
    message: {
      role: 'assistant',
      content: [
        {
          type: 'tool_use',
          id: 'toolu_agent_1',
          name: 'Agent',
          input: { subagent_type: 'Explore', description: 'Find command routes', prompt: 'Locate /api/commands' }
        }
      ]
    }
  });
  assert.equal(spawnAgent.events[0].tool, 'Agent');
  assert.equal(spawnAgent.events[0].input.subagent_type, 'Explore');
  assert.equal(spawnAgent.events[0].input.description, 'Find command routes');
  assert.equal(Object.hasOwn(spawnAgent.events[0], 'parentToolUseId'), false);

  // E1 system/init metadata parsing
  assert.equal(parseClaudeInitMetadata({ type: 'system', subtype: 'init', session_id: 's1' }), null);
  const initMeta = parseClaudeInitMetadata({
    type: 'system',
    subtype: 'init',
    session_id: 's1',
    slash_commands: ['clear', 'humanizer', 'review', 'doctor'],
    skills: ['humanizer'],
    agents: ['Explore', 'Plan'],
    terminal_slash_commands: ['doctor']
  });
  assert.deepEqual(initMeta, {
    slashCommands: [{ name: 'clear' }, { name: 'humanizer' }, { name: 'review' }, { name: 'doctor' }],
    skills: [{ name: 'humanizer' }],
    agents: ['Explore', 'Plan'],
    terminalSlashCommands: ['doctor']
  });

  // mergeSessionCommands classifies skills before slash_commands and preserves legacy fields
  const merged = mergeSessionCommands(
    [{ name: 'clear', description: 'New chat', builtin: true, source: 'builtin' }],
    { agent: 'claude', claudeInit: initMeta },
    'claude'
  );
  assert.deepEqual(merged.commands.find((c) => c.name === 'clear'), {
    name: 'clear',
    description: 'New chat',
    builtin: true,
    source: 'builtin',
    kind: 'app'
  });
  assert.deepEqual(merged.commands.find((c) => c.name === 'humanizer'), {
    name: 'humanizer',
    description: '',
    builtin: false,
    kind: 'skill',
    source: 'claude'
  });
  assert.deepEqual(merged.commands.find((c) => c.name === 'review'), {
    name: 'review',
    description: '',
    builtin: false,
    kind: 'agent',
    source: 'claude'
  });
  assert.deepEqual(merged.commands.find((c) => c.name === 'doctor'), {
    name: 'doctor',
    description: '',
    builtin: false,
    kind: 'agent',
    source: 'claude',
    terminalOnly: true
  });
  assert.deepEqual(merged.agents, ['Explore', 'Plan']);
});

test('F1 todos: Claude TodoWrite, Codex turn/plan/updated, OpenCode todo.updated, and agy plan emit deduplicated todos', async (t) => {
  // Mock OpenCode HTTP+SSE server
  const sseClients = new Set();
  const ocServer = http.createServer((req, res) => {
    const u = new URL(req.url, 'http://127.0.0.1');
    if (u.pathname === '/global/health') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ healthy: true }));
      return;
    }
    if (u.pathname === '/event') {
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      res.write(': connected\n\n');
      sseClients.add(res);
      req.on('close', () => sseClients.delete(res));
      return;
    }
    if (u.pathname === '/command' && req.method === 'GET') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify([]));
      return;
    }
    if (u.pathname === '/mcp' && req.method === 'POST') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ ok: true }));
      return;
    }
    if (u.pathname === '/session' && req.method === 'POST') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id: 'ses_oc_todos' }));
      return;
    }
    if (u.pathname === '/session/ses_oc_todos/prompt_async' && req.method === 'POST') {
      res.writeHead(204);
      res.end();
      return;
    }
    res.writeHead(404);
    res.end();
  });
  await new Promise((resolve) => ocServer.listen(0, '127.0.0.1', resolve));
  const ocPort = ocServer.address().port;
  t.after(async () => {
    for (const c of sseClients) c.end();
    ocServer.closeAllConnections();
    await new Promise((resolve) => ocServer.close(resolve));
  });

  const { root, daemon, children, request } = await setupFixture(t, {
    opencodeBaseUrl: `http://127.0.0.1:${ocPort}`
  });

  // 1. Claude TodoWrite + deduplication + clear
  const sClaude = (await request('/api/sessions', 'POST', { agent: 'claude', cwd: root })).body;
  const liveClaude = daemon.sessions.get(sClaude.id);
  await request(`/api/sessions/${sClaude.id}/messages`, 'POST', { text: 'track tasks' });
  await until(() => children.length === 1);
  const claudeChild = children[0];

  const writeTodos = (id, todos) => claudeChild.receive({
    type: 'assistant',
    message: {
      role: 'assistant',
      content: [{ type: 'tool_use', id, name: 'TodoWrite', input: { todos } }]
    }
  });

  writeTodos('t1', [
    { content: 'Analyze code', status: 'in_progress', activeForm: 'Analyzing code' },
    { content: 'Add tests', status: 'pending', activeForm: 'Adding tests' }
  ]);
  // Identical repeat must NOT emit a second todos event (tool_use still emits)
  writeTodos('t2', [
    { content: 'Analyze code', status: 'in_progress', activeForm: 'Analyzing code' },
    { content: 'Add tests', status: 'pending', activeForm: 'Adding tests' }
  ]);
  // Status change emits new todos
  writeTodos('t3', [
    { content: 'Analyze code', status: 'completed', activeForm: 'Analyzing code' },
    { content: 'Add tests', status: 'in_progress', activeForm: 'Adding tests' }
  ]);
  // Clearing emits empty todos
  writeTodos('t4', []);

  await until(() => liveClaude.events.filter((e) => e.type === 'todos').length === 3);
  assert.equal(liveClaude.events.filter((e) => e.type === 'tool_use' && e.tool === 'TodoWrite').length, 4);
  const claudeTodos = liveClaude.events.filter((e) => e.type === 'todos');
  assert.deepEqual(claudeTodos[0].items, [
    { text: 'Analyze code', status: 'in_progress' },
    { text: 'Add tests', status: 'pending' }
  ]);
  assert.deepEqual(claudeTodos[1].items, [
    { text: 'Analyze code', status: 'done' },
    { text: 'Add tests', status: 'in_progress' }
  ]);
  assert.deepEqual(claudeTodos[2].items, []);

  // 2. Codex turn/plan/updated
  const sCodex = (await request('/api/sessions', 'POST', { agent: 'codex', cwd: root })).body;
  const liveCodex = daemon.sessions.get(sCodex.id);
  await request(`/api/sessions/${sCodex.id}/messages`, 'POST', { text: 'codex plan' });
  await until(() => children.length === 2);
  const codexChild = children[1];

  await until(() => codexChild.sent.some((m) => m.method === 'initialize'));
  codexChild.receive({ id: codexChild.sent.find((m) => m.method === 'initialize').id, result: {} });
  await until(() => codexChild.sent.some((m) => m.method === 'thread/start'));
  codexChild.receive({ id: codexChild.sent.find((m) => m.method === 'thread/start').id, result: { thread: { id: 'thr_1' } } });
  await until(() => codexChild.sent.some((m) => m.method === 'turn/start'));
  codexChild.receive({ id: codexChild.sent.find((m) => m.method === 'turn/start').id, result: { turn: { id: 'trn_1' } } });

  const plan1 = [
    { step: 'Inspect daemon', status: 'completed' },
    { step: 'Implement F1', status: 'inProgress' },
    { step: 'Verify tests', status: 'pending' }
  ];
  codexChild.receive({ method: 'turn/plan/updated', params: { threadId: 'thr_1', turnId: 'trn_1', plan: plan1 } });
  codexChild.receive({ method: 'turn/plan/updated', params: { threadId: 'thr_1', turnId: 'trn_1', plan: plan1 } });
  await tick(30);

  const codexTodos = liveCodex.events.filter((e) => e.type === 'todos');
  assert.equal(codexTodos.length, 1);
  assert.deepEqual(codexTodos[0].items, [
    { text: 'Inspect daemon', status: 'done' },
    { text: 'Implement F1', status: 'in_progress' },
    { text: 'Verify tests', status: 'pending' }
  ]);

  // 3. OpenCode todo.updated
  const sOc = (await request('/api/sessions', 'POST', { agent: 'opencode', cwd: root })).body;
  const liveOc = daemon.sessions.get(sOc.id);
  await request(`/api/sessions/${sOc.id}/messages`, 'POST', { text: 'oc todos' });
  await until(() => liveOc.vendorSessionIds.opencode === 'ses_oc_todos' && sseClients.size > 0);
  await tick(20);

  const emitOc = (payload) => {
    const chunk = `data: ${JSON.stringify(payload)}\n\n`;
    for (const c of sseClients) c.write(chunk);
  };
  emitOc({
    type: 'todo.updated',
    properties: {
      sessionID: 'ses_oc_todos',
      todos: [
        { content: 'Fetch schema', status: 'completed', priority: 'high' },
        { content: 'Wire SSE', status: 'in_progress', priority: 'medium' },
        { content: 'Obsolete step', status: 'cancelled', priority: 'low' }
      ]
    }
  });
  // Duplicate via durable data envelope should be ignored
  emitOc({
    type: 'todo.updated',
    data: {
      sessionID: 'ses_oc_todos',
      todos: [
        { content: 'Fetch schema', status: 'completed', priority: 'high' },
        { content: 'Wire SSE', status: 'in_progress', priority: 'medium' },
        { content: 'Obsolete step', status: 'cancelled', priority: 'low' }
      ]
    }
  });
  await until(() => liveOc.events.some((e) => e.type === 'todos'));
  await tick(25);
  const ocTodos = liveOc.events.filter((e) => e.type === 'todos');
  assert.equal(ocTodos.length, 1);
  assert.deepEqual(ocTodos[0].items, [
    { text: 'Fetch schema', status: 'done' },
    { text: 'Wire SSE', status: 'in_progress' },
    { text: 'Obsolete step', status: 'done' }
  ]);

  // 4. agy ACP sessionUpdate: 'plan'
  const sAgy = (await request('/api/sessions', 'POST', { agent: 'agy', cwd: root })).body;
  const liveAgy = daemon.sessions.get(sAgy.id);
  await request(`/api/sessions/${sAgy.id}/messages`, 'POST', { text: 'agy plan' });
  await until(() => children.length === 3);
  const agyChild = children[2];

  await until(() => agyChild.sent.some((m) => m.method === 'initialize'));
  agyChild.receive({
    id: agyChild.sent.find((m) => m.method === 'initialize').id,
    result: { protocolVersion: 1, agentCapabilities: {} }
  });
  await until(() => agyChild.sent.some((m) => m.method === 'session/new'));
  agyChild.receive({
    id: agyChild.sent.find((m) => m.method === 'session/new').id,
    result: { sessionId: 'agy_sess_1', models: { currentModelId: 'gemini-4-argon-medium' }, modes: { currentModeId: 'default' } }
  });
  await until(() => agyChild.sent.some((m) => m.method === 'session/prompt' || m.method === 'session/set_model'));
  const setModel1 = agyChild.sent.find((m) => m.method === 'session/set_model');
  if (setModel1) agyChild.receive({ id: setModel1.id, result: {} });
  await until(() => agyChild.sent.some((m) => m.method === 'session/prompt'));

  const acpEntries = [
    { content: 'Check ACP spec', priority: 'high', status: 'completed' },
    { content: 'Emit todos', priority: 'medium', status: 'in_progress' }
  ];
  agyChild.receive({
    method: 'session/update',
    params: { sessionId: 'agy_sess_1', update: { sessionUpdate: 'plan', entries: acpEntries } }
  });
  agyChild.receive({
    method: 'session/update',
    params: { sessionId: 'agy_sess_1', update: { sessionUpdate: 'plan', entries: acpEntries } }
  });
  await until(() => liveAgy.events.some((e) => e.type === 'todos'));
  await tick(25);

  const agyTodos = liveAgy.events.filter((e) => e.type === 'todos');
  assert.equal(agyTodos.length, 1);
  assert.deepEqual(agyTodos[0].items, [
    { text: 'Check ACP spec', status: 'done' },
    { text: 'Emit todos', status: 'in_progress' }
  ]);
});

test('C1 subagent: Claude parent_tool_use_id propagates to tool_use, tool_result, assistant_text without affecting root events', async (t) => {
  const { root, daemon, children, request } = await setupFixture(t);
  const created = await request('/api/sessions', 'POST', { agent: 'claude', cwd: root });
  const session = daemon.sessions.get(created.body.id);

  await request(`/api/sessions/${session.id}/messages`, 'POST', { text: 'investigate codebase' });
  await until(() => children.length === 1);
  const child = children[0];

  // Root agent text + Task/Agent tool call
  child.receive({
    type: 'assistant',
    parent_tool_use_id: null,
    message: {
      role: 'assistant',
      content: [
        { type: 'text', text: 'Main agent plan text' },
        {
          type: 'tool_use',
          id: 'toolu_sub_1',
          name: 'Task',
          input: { subagent_type: 'Explore', description: 'Inspect routes', prompt: 'Check /api/commands' }
        }
      ]
    }
  });

  // Subagent partial text, full text + tool_use, and tool_result
  child.receive({
    type: 'stream_event',
    parent_tool_use_id: 'toolu_sub_1',
    event: { type: 'content_block_delta', delta: { type: 'text_delta', text: 'Searching...' } }
  });
  child.receive({
    type: 'assistant',
    parent_tool_use_id: 'toolu_sub_1',
    message: {
      role: 'assistant',
      content: [
        { type: 'text', text: 'Subagent summary text' },
        { type: 'tool_use', id: 'toolu_read_1', name: 'Read', input: { file_path: 'daemon/v4.mjs' } }
      ]
    }
  });
  child.receive({
    type: 'user',
    parent_tool_use_id: 'toolu_sub_1',
    message: {
      role: 'user',
      content: [{ type: 'tool_result', tool_use_id: 'toolu_read_1', is_error: false, content: 'export function createV4' }]
    }
  });
  // Root tool_result for Task itself (no parent)
  child.receive({
    type: 'user',
    parent_tool_use_id: null,
    message: {
      role: 'user',
      content: [{ type: 'tool_result', tool_use_id: 'toolu_sub_1', is_error: false, content: 'Done exploring' }]
    }
  });

  await until(() => session.events.some((e) => e.type === 'tool_result' && e.toolUseId === 'toolu_sub_1'));

  const taskUse = session.events.find((e) => e.type === 'tool_use' && e.toolUseId === 'toolu_sub_1');
  assert.equal(taskUse.tool, 'Task');
  assert.equal(taskUse.input.subagent_type, 'Explore');
  assert.equal(taskUse.input.description, 'Inspect routes');
  assert.equal(Object.hasOwn(taskUse, 'parentToolUseId'), false);

  const taskResult = session.events.find((e) => e.type === 'tool_result' && e.toolUseId === 'toolu_sub_1');
  assert.equal(Object.hasOwn(taskResult, 'parentToolUseId'), false);

  const subEvents = session.events.filter((e) => e.parentToolUseId === 'toolu_sub_1');
  assert.deepEqual(
    subEvents.map((e) => [e.type, e.partial ?? null, e.toolUseId ?? null]),
    [
      ['assistant_text', true, null],
      ['assistant_text', false, null],
      ['tool_use', null, 'toolu_read_1'],
      ['tool_result', null, 'toolu_read_1']
    ]
  );

  // Subagent text did not clobber main lastAssistantText
  assert.equal(session.lastAssistantText, 'Main agent plan text');
});

test('E1 commands: /api/commands?session=<id> merges Claude system/init, agy available_commands_update, and OpenCode GET /command while keeping legacy format', async (t) => {
  // Mock OpenCode server exposing GET /command
  let ocCommandHits = 0;
  const ocServer = http.createServer((req, res) => {
    const u = new URL(req.url, 'http://127.0.0.1');
    if (u.pathname === '/command' && req.method === 'GET') {
      ocCommandHits++;
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify([
        { name: 'init', description: 'Generate AGENTS.md', source: 'command', template: 'init', hints: [] },
        { name: 'refactor-skill', description: 'Structured refactor skill', source: 'skill', template: 'refactor', hints: [] }
      ]));
      return;
    }
    res.writeHead(404);
    res.end();
  });
  await new Promise((resolve) => ocServer.listen(0, '127.0.0.1', resolve));
  const ocPort = ocServer.address().port;
  t.after(async () => {
    ocServer.closeAllConnections();
    await new Promise((resolve) => ocServer.close(resolve));
  });

  const { home, root, daemon, children, request } = await setupFixture(t, {
    opencodeBaseUrl: `http://127.0.0.1:${ocPort}`
  });

  // Create user and project .claude/commands
  const userCmdDir = path.join(home, '.claude', 'commands');
  const projCmdDir = path.join(root, '.claude', 'commands');
  fs.mkdirSync(userCmdDir, { recursive: true });
  fs.mkdirSync(projCmdDir, { recursive: true });
  fs.writeFileSync(path.join(userCmdDir, 'my-user-cmd.md'), '---\nname: my-user-cmd\ndescription: User cmd\n---\nHi');
  fs.writeFileSync(path.join(projCmdDir, 'my-proj-cmd.md'), '---\nname: my-proj-cmd\ndescription: Proj cmd\n---\nHi');

  // Legacy call without ?session= preserves exact old shape (no kind field)
  const legacyRes = await request(`/api/commands?agent=claude&cwd=${encodeURIComponent(root)}`);
  assert.equal(legacyRes.status, 200);
  assert.deepEqual(legacyRes.body.commands.find((c) => c.name === 'my-user-cmd'), {
    name: 'my-user-cmd',
    description: 'User cmd',
    builtin: false,
    source: 'user'
  });

  // Unknown session -> 404
  assert.equal((await request('/api/commands?session=does-not-exist')).status, 404);

  // 1. Claude session with system/init
  const sClaude = (await request('/api/sessions', 'POST', { agent: 'claude', cwd: root })).body;
  const liveClaude = daemon.sessions.get(sClaude.id);
  await request(`/api/sessions/${sClaude.id}/messages`, 'POST', { text: 'hello' });
  await until(() => children.length === 1);
  children[0].receive({
    type: 'system',
    subtype: 'init',
    session_id: 'cl_sess_e1',
    slash_commands: ['clear', 'compact', 'my-proj-cmd', 'frontend-design', 'security-review', 'doctor'],
    skills: ['frontend-design'],
    agents: ['claude', 'Explore', 'Plan'],
    terminal_slash_commands: ['doctor']
  });
  await until(() => Boolean(liveClaude.claudeInit));

  const claudeCmdsRes = await request(`/api/commands?session=${encodeURIComponent(sClaude.id)}`);
  assert.equal(claudeCmdsRes.status, 200);
  const byName = (res, name) => res.body.commands.find((c) => c.name === name);
  assert.deepEqual(byName(claudeCmdsRes, 'clear'), {
    name: 'clear',
    description: 'Tạo phiên trò chuyện mới',
    builtin: true,
    source: 'builtin',
    kind: 'app'
  });
  assert.deepEqual(byName(claudeCmdsRes, 'my-user-cmd'), {
    name: 'my-user-cmd',
    description: 'User cmd',
    builtin: false,
    source: 'user',
    kind: 'user'
  });
  assert.deepEqual(byName(claudeCmdsRes, 'my-proj-cmd'), {
    name: 'my-proj-cmd',
    description: 'Proj cmd',
    builtin: false,
    source: 'project',
    kind: 'project'
  });
  assert.deepEqual(byName(claudeCmdsRes, 'frontend-design'), {
    name: 'frontend-design',
    description: '',
    builtin: false,
    kind: 'skill',
    source: 'claude'
  });
  assert.deepEqual(byName(claudeCmdsRes, 'security-review'), {
    name: 'security-review',
    description: '',
    builtin: false,
    kind: 'agent',
    source: 'claude'
  });
  assert.deepEqual(byName(claudeCmdsRes, 'doctor'), {
    name: 'doctor',
    description: '',
    builtin: false,
    kind: 'agent',
    source: 'claude',
    terminalOnly: true
  });
  assert.deepEqual(claudeCmdsRes.body.agents, ['claude', 'Explore', 'Plan']);

  // 2. agy session with available_commands_update
  const sAgy = (await request('/api/sessions', 'POST', { agent: 'agy', cwd: root })).body;
  const liveAgy = daemon.sessions.get(sAgy.id);
  await request(`/api/sessions/${sAgy.id}/messages`, 'POST', { text: 'hello agy' });
  await until(() => children.length === 2);
  const agyChild = children[1];
  await until(() => agyChild.sent.some((m) => m.method === 'initialize'));
  agyChild.receive({ id: agyChild.sent.find((m) => m.method === 'initialize').id, result: { protocolVersion: 1, agentCapabilities: {} } });
  await until(() => agyChild.sent.some((m) => m.method === 'session/new'));
  agyChild.receive({
    id: agyChild.sent.find((m) => m.method === 'session/new').id,
    result: { sessionId: 'agy_e1', models: { currentModelId: 'gemini-4-argon-medium' }, modes: { currentModeId: 'default' } }
  });
  await until(() => agyChild.sent.some((m) => m.method === 'session/prompt' || m.method === 'session/set_model'));
  const setModel2 = agyChild.sent.find((m) => m.method === 'session/set_model');
  if (setModel2) agyChild.receive({ id: setModel2.id, result: {} });
  await until(() => agyChild.sent.some((m) => m.method === 'session/prompt'));

  agyChild.receive({
    method: 'session/update',
    params: {
      sessionId: 'agy_e1',
      update: {
        sessionUpdate: 'available_commands_update',
        availableCommands: [
          { name: 'goal', description: 'Run until goal completes' },
          { name: 'compact', description: 'Compact agy context' },
          { name: 'humanizer', description: 'Humanize prose', kind: 'skill' }
        ]
      }
    }
  });
  await until(() => Array.isArray(liveAgy.availableCommands));

  const agyCmdsRes = await request(`/api/commands?session=${encodeURIComponent(sAgy.id)}`);
  assert.equal(agyCmdsRes.status, 200);
  assert.deepEqual(byName(agyCmdsRes, 'goal'), {
    name: 'goal',
    description: 'Run until goal completes',
    builtin: false,
    kind: 'agent',
    source: 'agy'
  });
  assert.deepEqual(byName(agyCmdsRes, 'compact'), {
    name: 'compact',
    description: 'Compact agy context',
    builtin: false,
    kind: 'agent',
    source: 'agy'
  });
  assert.deepEqual(byName(agyCmdsRes, 'humanizer'), {
    name: 'humanizer',
    description: 'Humanize prose',
    builtin: false,
    kind: 'skill',
    source: 'agy'
  });

  // 3. OpenCode session fetching GET /command
  const sOc = (await request('/api/sessions', 'POST', { agent: 'opencode', cwd: root })).body;
  const ocCmdsRes = await request(`/api/commands?session=${encodeURIComponent(sOc.id)}`);
  assert.equal(ocCmdsRes.status, 200);
  assert.equal(ocCommandHits, 1);
  assert.deepEqual(byName(ocCmdsRes, 'init'), {
    name: 'init',
    description: 'Generate AGENTS.md',
    builtin: false,
    kind: 'agent',
    source: 'opencode'
  });
  assert.deepEqual(byName(ocCmdsRes, 'refactor-skill'), {
    name: 'refactor-skill',
    description: 'Structured refactor skill',
    builtin: false,
    kind: 'skill',
    source: 'opencode'
  });

  // Cached on session: second call does not re-hit GET /command
  const ocCmdsRes2 = await request(`/api/commands?session=${encodeURIComponent(sOc.id)}`);
  assert.equal(ocCmdsRes2.status, 200);
  assert.equal(ocCommandHits, 1);
});
