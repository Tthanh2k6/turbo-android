import assert from 'node:assert/strict';
import test from 'node:test';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { PassThrough } from 'node:stream';
import http from 'node:http';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import {
  mapClaudeStreamLine,
  normalizeClaudeTaskStatus,
  shouldEmitClaudeTaskEvent,
  TASK_PROGRESS_THROTTLE_MS
} from '../daemon/adapters/claude.mjs';

const tick = () => new Promise((resolve) => setImmediate(resolve));

async function claudeFixture(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-claude-tasks-'));
  const children = [];
  const options = {
    token: 'app-secret',
    sessionsDir: path.join(dir, 'sessions'),
    auditPath: path.join(dir, 'audit'),
    mcpConfigPath: path.join(dir, 'missing.json'),
    agents: [{ id: 'claude', available: true }],
    isAgentLoggedIn: () => true,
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
        kill(signal) {
          this.signal = signal;
          this.killed = true;
          this.close(0);
        },
        close(code) {
          if (this.exitCode !== null) return;
          this.exitCode = code;
          this.emit('close', code);
        },
        receive(obj) {
          this.stdout.write(`${JSON.stringify(obj)}\n`);
        }
      });
      let buffer = '';
      child.stdin.on('data', (data) => {
        buffer += data.toString();
        while (buffer.includes('\n')) {
          const end = buffer.indexOf('\n');
          const line = buffer.slice(0, end);
          buffer = buffer.slice(end + 1);
          try {
            child.sent.push(JSON.parse(line));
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
  const url = `http://127.0.0.1:${server.address().port}`;

  async function request(route, body) {
    const res = await fetch(url + route, {
      method: body ? 'POST' : 'GET',
      headers: {
        Authorization: 'Bearer app-secret',
        'Content-Type': 'application/json'
      },
      ...(body ? { body: JSON.stringify(body) } : {})
    });
    return { status: res.status, body: await res.json() };
  }

  t.after(async () => {
    daemon.shutdown?.();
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

  const { body: created } = await request('/api/sessions', { agent: 'claude', cwd: dir });
  const session = daemon.sessions.get(created.id);
  const send = (text) => request(`/api/sessions/${session.id}/messages`, { text });

  return { dir, options, daemon, session, children, request, send };
}

test('mapClaudeStreamLine maps all 4 system task subtypes and omits empty fields', () => {
  // 1. task_started
  const started = mapClaudeStreamLine({
    type: 'system',
    subtype: 'task_started',
    session_id: 'claude-sess-1',
    task_id: 'task-1',
    tool_use_id: 'toolu_agent_1',
    description: 'Scan daemon adapters',
    subagent_type: 'Explore',
    is_backgrounded: true
  });
  assert.equal(started.claudeSessionId, 'claude-sess-1');
  assert.deepEqual(started.events, [
    {
      type: 'task',
      phase: 'started',
      taskId: 'task-1',
      toolUseId: 'toolu_agent_1',
      description: 'Scan daemon adapters',
      subagentType: 'Explore',
      background: true,
      status: 'running'
    }
  ]);
  for (const omitted of ['tokens', 'toolUses', 'durationMs', 'lastTool', 'summary']) {
    assert.equal(Object.hasOwn(started.events[0], omitted), false);
  }

  // task_started with minimal fields omits undefined background/subagentType
  const startedMinimal = mapClaudeStreamLine({
    type: 'system',
    subtype: 'task_started',
    task_id: 'task-bg-cmd',
    tool_use_id: 'toolu_bash_1',
    description: 'npm test',
    is_backgrounded: false
  });
  assert.deepEqual(startedMinimal.events, [
    {
      type: 'task',
      phase: 'started',
      taskId: 'task-bg-cmd',
      toolUseId: 'toolu_bash_1',
      description: 'npm test',
      background: false,
      status: 'running'
    }
  ]);
  assert.equal(Object.hasOwn(startedMinimal.events[0], 'subagentType'), false);

  // 2. task_progress
  const progress = mapClaudeStreamLine({
    type: 'system',
    subtype: 'task_progress',
    task_id: 'task-1',
    tool_use_id: 'toolu_agent_1',
    usage: {
      total_tokens: 52100,
      tool_uses: 14,
      duration_ms: 48200
    },
    last_tool_name: 'Read',
    summary: 'Inspecting daemon/adapters/claude.mjs'
  });
  assert.deepEqual(progress.events, [
    {
      type: 'task',
      phase: 'progress',
      taskId: 'task-1',
      toolUseId: 'toolu_agent_1',
      tokens: 52100,
      toolUses: 14,
      durationMs: 48200,
      lastTool: 'Read',
      summary: 'Inspecting daemon/adapters/claude.mjs'
    }
  ]);
  for (const omitted of ['description', 'subagentType', 'background', 'status']) {
    assert.equal(Object.hasOwn(progress.events[0], omitted), false);
  }

  // task_progress keeps valid zero counters
  const progressZero = mapClaudeStreamLine({
    type: 'system',
    subtype: 'task_progress',
    task_id: 'task-1',
    usage: { total_tokens: 0, tool_uses: 0, duration_ms: 0 },
    last_tool_name: '',
    summary: '   '
  });
  assert.deepEqual(progressZero.events, [
    {
      type: 'task',
      phase: 'progress',
      taskId: 'task-1',
      tokens: 0,
      toolUses: 0,
      durationMs: 0
    }
  ]);

  // 3. task_updated (uses patch.status and patch.description)
  const updated = mapClaudeStreamLine({
    type: 'system',
    subtype: 'task_updated',
    task_id: 'task-1',
    patch: {
      status: 'running',
      description: 'Updated description',
      endTime: 1733456789000
    }
  });
  assert.deepEqual(updated.events, [
    {
      type: 'task',
      phase: 'updated',
      taskId: 'task-1',
      description: 'Updated description',
      status: 'running'
    }
  ]);
  assert.equal(Object.hasOwn(updated.events[0], 'toolUseId'), false);
  assert.equal(Object.hasOwn(updated.events[0], 'endTime'), false);

  // task_updated with only endTime omits description/status
  const updatedEmptyPatch = mapClaudeStreamLine({
    type: 'system',
    subtype: 'task_updated',
    task_id: 'task-1',
    patch: { endTime: 1733456799000 }
  });
  assert.deepEqual(updatedEmptyPatch.events, [
    {
      type: 'task',
      phase: 'updated',
      taskId: 'task-1'
    }
  ]);

  // 4. task_notification (completed / failed / stopped)
  const notifCompleted = mapClaudeStreamLine({
    type: 'system',
    subtype: 'task_notification',
    task_id: 'task-1',
    tool_use_id: 'toolu_agent_1',
    status: 'completed',
    summary: 'Found 4 files to change.',
    output_file: '/tmp/task-1.out',
    usage: {
      total_tokens: 61000,
      tool_uses: 18,
      duration_ms: 90500
    }
  });
  assert.deepEqual(notifCompleted.events, [
    {
      type: 'task',
      phase: 'done',
      taskId: 'task-1',
      toolUseId: 'toolu_agent_1',
      status: 'completed',
      tokens: 61000,
      toolUses: 18,
      durationMs: 90500,
      summary: 'Found 4 files to change.'
    }
  ]);
  assert.equal(Object.hasOwn(notifCompleted.events[0], 'output_file'), false);

  const notifFailed = mapClaudeStreamLine({
    type: 'system',
    subtype: 'task_notification',
    task_id: 'task-2',
    tool_use_id: 'toolu_agent_2',
    status: 'error',
    summary: 'Command exited with code 1'
  });
  assert.equal(notifFailed.events[0].status, 'failed');

  const notifStopped = mapClaudeStreamLine({
    type: 'system',
    subtype: 'task_notification',
    task_id: 'task-3',
    tool_use_id: 'toolu_agent_3',
    status: 'cancelled'
  });
  assert.equal(notifStopped.events[0].status, 'stopped');

  const notifKilled = mapClaudeStreamLine({
    type: 'system',
    subtype: 'task_notification',
    task_id: 'task-4',
    status: 'killed'
  });
  assert.equal(notifKilled.events[0].status, 'stopped');

  // Other system subtypes stay ignored (not unknown)
  const otherSystem = mapClaudeStreamLine({
    type: 'system',
    subtype: 'compact_boundary',
    session_id: 'claude-sess-1'
  });
  assert.deepEqual(otherSystem.events, []);
  assert.equal(otherSystem.unknown, undefined);
});

test('normalizeClaudeTaskStatus handles variants and allowRunning option', () => {
  assert.equal(normalizeClaudeTaskStatus('completed'), 'completed');
  assert.equal(normalizeClaudeTaskStatus('done'), 'completed');
  assert.equal(normalizeClaudeTaskStatus('success'), 'completed');
  assert.equal(normalizeClaudeTaskStatus('failed'), 'failed');
  assert.equal(normalizeClaudeTaskStatus('error'), 'failed');
  assert.equal(normalizeClaudeTaskStatus('stopped'), 'stopped');
  assert.equal(normalizeClaudeTaskStatus('cancelled'), 'stopped');
  assert.equal(normalizeClaudeTaskStatus('killed'), 'stopped');
  assert.equal(normalizeClaudeTaskStatus('running'), 'running');
  assert.equal(normalizeClaudeTaskStatus('in_progress'), 'running');
  assert.equal(normalizeClaudeTaskStatus('running', { allowRunning: false }), undefined);
  assert.equal(normalizeClaudeTaskStatus('', { allowRunning: true }), undefined);
  assert.equal(normalizeClaudeTaskStatus(null), undefined);
});

test('shouldEmitClaudeTaskEvent throttles task_progress to <=1/sec per taskId without delaying', () => {
  const session = {};
  assert.equal(TASK_PROGRESS_THROTTLE_MS, 1000);

  // task_started never throttled and does not block first progress
  assert.equal(shouldEmitClaudeTaskEvent(session, { type: 'task', taskId: 't1', phase: 'started' }, 1000), true);
  assert.equal(shouldEmitClaudeTaskEvent(session, { type: 'task', taskId: 't1', phase: 'progress', tokens: 10 }, 1050), true);

  // Rapid progress within 1s dropped for t1, allowed for t2
  assert.equal(shouldEmitClaudeTaskEvent(session, { type: 'task', taskId: 't1', phase: 'progress', tokens: 20 }, 1500), false);
  assert.equal(shouldEmitClaudeTaskEvent(session, { type: 'task', taskId: 't1', phase: 'progress', tokens: 30 }, 2049), false);
  assert.equal(shouldEmitClaudeTaskEvent(session, { type: 'task', taskId: 't2', phase: 'progress', tokens: 5 }, 1500), true);
  assert.equal(shouldEmitClaudeTaskEvent(session, { type: 'task', taskId: 't2', phase: 'progress', tokens: 8 }, 2499), false);

  // At >=1000ms after last emitted progress for t1, latest progress passes
  assert.equal(shouldEmitClaudeTaskEvent(session, { type: 'task', taskId: 't1', phase: 'progress', tokens: 40 }, 2050), true);

  // updated & done are never throttled
  assert.equal(shouldEmitClaudeTaskEvent(session, { type: 'task', taskId: 't1', phase: 'updated', description: 'New' }, 2100), true);
  assert.equal(shouldEmitClaudeTaskEvent(session, { type: 'task', taskId: 't1', phase: 'done', status: 'completed' }, 2150), true);

  // After done, throttle state for t1 is cleared
  assert.equal(shouldEmitClaudeTaskEvent(session, { type: 'task', taskId: 't1', phase: 'progress', tokens: 1 }, 2200), true);
});

test('Claude adapter emits throttled task events, persists to JSONL history, and replays over SSE', async (t) => {
  const f = await claudeFixture(t);
  await f.send('Inspect project');
  const child = f.children.at(-1);

  t.mock.timers.enable({ apis: ['Date'], now: 1_700_000_000_000 });

  child.receive({ type: 'system', subtype: 'init', session_id: 'claude-task-sess' });
  child.receive({
    type: 'system',
    subtype: 'task_started',
    task_id: 't-alpha',
    tool_use_id: 'toolu_a',
    description: 'Explore codebase',
    subagent_type: 'Explore',
    is_backgrounded: false
  });
  child.receive({
    type: 'system',
    subtype: 'task_started',
    task_id: 't-beta',
    tool_use_id: 'toolu_b',
    description: 'Run tests in background',
    is_backgrounded: true
  });
  await tick();

  // First progress for t-alpha at t=0 -> emitted
  child.receive({
    type: 'system',
    subtype: 'task_progress',
    task_id: 't-alpha',
    tool_use_id: 'toolu_a',
    usage: { total_tokens: 1000, tool_uses: 1, duration_ms: 500 },
    last_tool_name: 'Glob'
  });
  await tick();

  // Rapid progress for t-alpha at t=300ms and t=700ms -> dropped (no delayed emit)
  t.mock.timers.tick(300);
  child.receive({
    type: 'system',
    subtype: 'task_progress',
    task_id: 't-alpha',
    tool_use_id: 'toolu_a',
    usage: { total_tokens: 2000, tool_uses: 2, duration_ms: 800 },
    last_tool_name: 'Grep'
  });
  // Independent task t-beta at t=300ms -> emitted
  child.receive({
    type: 'system',
    subtype: 'task_progress',
    task_id: 't-beta',
    tool_use_id: 'toolu_b',
    usage: { total_tokens: 500, tool_uses: 1, duration_ms: 300 },
    last_tool_name: 'Bash'
  });
  await tick();

  t.mock.timers.tick(400); // t=700ms
  child.receive({
    type: 'system',
    subtype: 'task_progress',
    task_id: 't-alpha',
    tool_use_id: 'toolu_a',
    usage: { total_tokens: 3000, tool_uses: 3, duration_ms: 1200 },
    last_tool_name: 'Read'
  });
  await tick();

  // At t=1050ms (>=1000ms since t=0) -> latest progress for t-alpha emitted
  t.mock.timers.tick(350);
  child.receive({
    type: 'system',
    subtype: 'task_progress',
    task_id: 't-alpha',
    tool_use_id: 'toolu_a',
    usage: { total_tokens: 4500, tool_uses: 5, duration_ms: 1550 },
    last_tool_name: 'Read',
    summary: 'Reading claude.mjs'
  });
  await tick();

  // task_updated & task_notification never throttled (even immediately at t=1100ms)
  t.mock.timers.tick(50);
  child.receive({
    type: 'system',
    subtype: 'task_updated',
    task_id: 't-alpha',
    patch: { description: 'Explore Claude adapter', status: 'running' }
  });
  child.receive({
    type: 'system',
    subtype: 'task_notification',
    task_id: 't-alpha',
    tool_use_id: 'toolu_a',
    status: 'completed',
    summary: 'Done exploring',
    usage: { total_tokens: 5000, tool_uses: 6, duration_ms: 1600 }
  });
  child.receive({
    type: 'system',
    subtype: 'task_notification',
    task_id: 't-beta',
    tool_use_id: 'toolu_b',
    status: 'failed',
    summary: 'Test failed'
  });
  await tick();

  t.mock.timers.reset();

  const taskEvents = f.session.events.filter((e) => e.type === 'task');
  assert.equal(taskEvents.length, 8);

  const alphaEvents = taskEvents.filter((e) => e.taskId === 't-alpha');
  assert.deepEqual(
    alphaEvents.map((e) => ({ phase: e.phase, status: e.status, tokens: e.tokens, description: e.description })),
    [
      { phase: 'started', status: 'running', tokens: undefined, description: 'Explore codebase' },
      { phase: 'progress', status: undefined, tokens: 1000, description: undefined },
      { phase: 'progress', status: undefined, tokens: 4500, description: undefined },
      { phase: 'updated', status: 'running', tokens: undefined, description: 'Explore Claude adapter' },
      { phase: 'done', status: 'completed', tokens: 5000, description: undefined }
    ]
  );

  const betaEvents = taskEvents.filter((e) => e.taskId === 't-beta');
  assert.deepEqual(
    betaEvents.map((e) => ({ phase: e.phase, background: e.background, status: e.status, tokens: e.tokens })),
    [
      { phase: 'started', background: true, status: 'running', tokens: undefined },
      { phase: 'progress', background: undefined, status: undefined, tokens: 500 },
      { phase: 'done', background: undefined, status: 'failed', tokens: undefined }
    ]
  );

  // Persisted to JSONL and reloaded by a fresh daemon instance
  const reloaded = createDaemon(f.options);
  const reloadedTasks = reloaded.sessions.get(f.session.id).events.filter((e) => e.type === 'task');
  assert.equal(reloadedTasks.length, 8);
  assert.equal(reloadedTasks.at(-2).summary, 'Done exploring');
  assert.equal(reloadedTasks.at(-1).status, 'failed');

  // Replayed over SSE
  const sseChunks = [];
  const req = new EventEmitter();
  Object.assign(req, {
    headers: { authorization: 'Bearer app-secret', host: 'localhost' },
    url: `/api/sessions/${f.session.id}/events?after=0`,
    method: 'GET'
  });
  const res = {
    writeHead() {},
    write(chunk) {
      sseChunks.push(chunk);
      return true;
    }
  };
  await f.daemon.handleRequest(req, res);
  req.emit('close');
  const replayedTasks = sseChunks
    .map((chunk) => JSON.parse(chunk.slice(6)))
    .filter((ev) => ev.type === 'task');
  assert.equal(replayedTasks.length, 8);
});
