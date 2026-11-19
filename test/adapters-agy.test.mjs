import assert from 'node:assert/strict';
import { spawn as realSpawn } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { createDaemon, agentLoggedIn } from '../daemon/turbo-android-d.mjs';
import { SYSTEM_PROMPT_APPEND } from '../daemon/adapters/base.mjs';
import { resetCachedAgyModels, getCachedAgyModels } from '../daemon/adapters/agy.mjs';

const FAKE_ACP_SCRIPT = `
import fs from 'node:fs';
import readline from 'node:readline';

const logFile = process.env.FAKE_ACP_LOG;
const noSysAppend = process.env.FAKE_ACP_NO_SYS_APPEND === '1';
function record(entry) {
  if (logFile) fs.appendFileSync(logFile, JSON.stringify(entry) + '\\n');
}
function send(obj) {
  record({ dir: '<-', msg: obj });
  process.stdout.write(JSON.stringify({ jsonrpc: '2.0', ...obj }) + '\\n');
}

const pending = new Map();
let nextServerId = 900;
function askPermission(sessionId, toolCall) {
  return new Promise((resolve) => {
    const id = ++nextServerId;
    pending.set(id, resolve);
    send({
      id,
      method: 'session/request_permission',
      params: {
        sessionId,
        toolCall,
        options: [
          { optionId: 'opt_allow_once', name: 'Allow once', kind: 'allow_once' },
          { optionId: 'opt_allow_always', name: 'Allow always', kind: 'allow_always' },
          { optionId: 'opt_reject_once', name: 'Reject once', kind: 'reject_once' },
          { optionId: 'opt_reject_always', name: 'Reject always', kind: 'reject_always' }
        ]
      }
    });
  });
}

const AVAILABLE_MODELS = [
  { modelId: 'gemini-4-neon-high', name: 'Gemini 4 Neon (High)' },
  { modelId: 'gemini-4-carbon-medium', name: 'Gemini 4 Carbon (Medium)' },
  { modelId: 'gemini-4-argon-medium', name: 'Gemini 4 Argon (Medium)' },
  { modelId: 'gemini-4-hydrogen-medium', name: 'Gemini 4 Hydrogen (Medium)' },
  { modelId: 'claude-opus-5-5-high', name: 'Claude Opus 5.5 (High)' },
  { modelId: 'claude-sonnet-5-5-medium', name: 'Claude Sonnet 5.5 (Medium)' },
  { modelId: 'gpt-oss-120b-medium', name: 'GPT-OSS 120B (Medium)' }
];

let currentSessionId = 'df41db9c-2816-463a-ab2e-6258a6f26871';
let currentCwd = process.cwd();

const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
rl.on('line', async (raw) => {
  if (!raw.trim()) return;
  let msg;
  try { msg = JSON.parse(raw); } catch { return; }
  record({ dir: '->', msg });

  if (!msg.method && msg.id !== undefined && pending.has(msg.id)) {
    const resolve = pending.get(msg.id);
    pending.delete(msg.id);
    resolve(msg.result);
    return;
  }

  const { id, method, params = {} } = msg;

  if (method === 'initialize') {
    send({
      id,
      result: {
        protocolVersion: 1,
        agentCapabilities: {
          loadSession: true,
          load_session: true,
          promptCapabilities: { image: true, audio: false, embeddedContext: true },
          sessionCapabilities: { resume: {}, close: {}, load: {}, list: {} },
          ...(noSysAppend ? {} : { _meta: { antigravity: { tier: true, systemPrompt: { append: true } } } })
        },
        agentInfo: { name: 'Antigravity ACP Server', version: '1.5.12' },
        authMethods: [{ id: 'oauth-personal', name: 'Log in with Google' }]
      }
    });
    return;
  }

  if (method === 'session/new') {
    currentCwd = params.cwd || currentCwd;
    send({
      id,
      result: {
        sessionId: currentSessionId,
        models: { availableModels: AVAILABLE_MODELS, currentModelId: 'gemini-4-neon-high' },
        modes: {
          currentModeId: 'default',
          availableModes: [
            { id: 'default', name: 'Default' },
            { id: 'accept-edits', name: 'Accept edits' },
            { id: 'auto', name: 'Auto' },
            { id: 'plan', name: 'Plan' }
          ]
        }
      }
    });
    return;
  }

  if (method === 'session/load' || method === 'session/resume') {
    currentSessionId = params.sessionId || currentSessionId;
    currentCwd = params.cwd || currentCwd;
    send({
      id,
      result: {
        sessionId: currentSessionId,
        models: { availableModels: AVAILABLE_MODELS, currentModelId: 'gemini-4-argon-medium' },
        modes: { currentModeId: 'default', availableModes: [{ id: 'default', name: 'Default' }] }
      }
    });
    return;
  }

  if (method === 'session/set_model') {
    if (params.modelId === 'method-not-found-model') {
      send({ id, error: { code: -32601, message: 'Method not found: session/set_model' } });
      return;
    }
    send({ id, result: { currentModelId: params.modelId } });
    return;
  }

  if (method === 'session/set_mode') {
    send({ id, result: { currentModeId: params.modeId } });
    return;
  }

  if (method === 'session/cancel') {
    process.exit(0);
    return;
  }

  if (method === 'session/prompt') {
    const text = params.prompt?.[0]?.text || '';
    const sid = params.sessionId || currentSessionId;

    if (text.includes('hang-for-cancel')) {
      await askPermission(sid, {
        toolCallId: 'call_hang',
        name: 'run_command',
        kind: 'execute',
        args: { CommandLine: 'git push origin main' }
      });
      return;
    }

    if (text.includes('ask-command')) {
      const perm = await askPermission(sid, {
        toolCallId: 'call_cmd_1',
        name: 'run_command',
        kind: 'execute',
        args: { CommandLine: 'git push origin main' }
      });
      const allowed = perm?.outcome?.optionId === 'opt_allow_once' || perm?.outcome?.optionId === 'opt_allow_always';
      send({
        method: 'session/update',
        params: {
          sessionId: sid,
          update: {
            sessionUpdate: 'tool_call',
            toolCallId: 'call_cmd_1',
            name: 'run_command',
            kind: 'execute',
            args: { CommandLine: 'git push origin main' },
            status: 'in_progress'
          }
        }
      });
      send({
        method: 'session/update',
        params: {
          sessionId: sid,
          update: {
            sessionUpdate: 'tool_call_update',
            toolCallId: 'call_cmd_1',
            name: 'run_command',
            kind: 'execute',
            args: { CommandLine: 'git push origin main' },
            status: allowed ? 'completed' : 'failed',
            content: [{ type: 'text', text: allowed ? 'cmd ok' : 'cmd rejected' }]
          }
        }
      });
      send({
        method: 'session/update',
        params: {
          sessionId: sid,
          update: {
            sessionUpdate: 'agent_message_chunk',
            content: { type: 'text', text: allowed ? 'Đã chạy lệnh' : 'Đã huỷ lệnh' }
          }
        }
      });
      send({
        id,
        result: {
          stopReason: 'end_turn',
          usage: { inputTokens: 120, outputTokens: 30, cachedReadTokens: 40, thoughtTokens: 10, totalTokens: 150 }
        }
      });
      return;
    }

    if (text.includes('edit-inside-and-hard-deny')) {
      const insideFile = currentCwd + '/inside.txt';
      const editPerm = await askPermission(sid, {
        toolCallId: 'call_edit_in',
        name: 'write_file',
        kind: 'edit',
        args: { Path: insideFile, Content: 'ok' },
        locations: [{ path: insideFile }]
      });
      const denyPerm = await askPermission(sid, {
        toolCallId: 'call_rm_root',
        name: 'run_command',
        kind: 'execute',
        args: { CommandLine: 'rm -rf /' }
      });
      send({
        method: 'session/update',
        params: {
          sessionId: sid,
          update: {
            sessionUpdate: 'agent_message_chunk',
            content: {
              type: 'text',
              text: \`edit=\${editPerm?.outcome?.optionId};rm=\${denyPerm?.outcome?.optionId}\`
            }
          }
        }
      });
      send({
        id,
        result: {
          stopReason: 'end_turn',
          usage: { inputTokens: 50, outputTokens: 15 }
        }
      });
      return;
    }

    // Default full turn matching docs/cli-help/agy-acp/transcript.jsonl
    send({
      method: 'session/update',
      params: {
        sessionId: sid,
        update: {
          sessionUpdate: 'available_commands_update',
          availableCommands: [
            { name: 'goal', description: 'Run until the specified goal is completely finished.' },
            { name: 'compact', description: 'Compact the conversation now.' }
          ]
        }
      }
    });
    send({
      method: 'session/update',
      params: {
        sessionId: sid,
        update: { sessionUpdate: 'usage_update', used: 0, size: 1048576 }
      }
    });
    send({
      method: 'session/update',
      params: {
        sessionId: sid,
        update: { sessionUpdate: 'session_info_update', title: 'Create File Hello.txt' }
      }
    });
    send({
      method: 'session/update',
      params: {
        sessionId: sid,
        update: {
          sessionUpdate: 'agent_thought_chunk',
          content: { type: 'text', text: 'File creation requested. Attempting to create hello.txt.' }
        }
      }
    });
    send({
      method: 'session/update',
      params: {
        sessionId: sid,
        update: { sessionUpdate: 'usage_update', used: 24345, size: 1048576 }
      }
    });
    const targetFile = currentCwd + '/hello.txt';
    send({
      method: 'session/update',
      params: {
        sessionId: sid,
        update: {
          sessionUpdate: 'tool_call',
          toolCallId: 'call_16125576352256398441',
          name: 'write_file',
          args: { Content: 'hi', Overwrite: true, Path: targetFile },
          status: 'in_progress',
          kind: 'edit',
          title: 'File hello.txt',
          locations: [{ path: targetFile }],
          rawInput: { Content: 'hi', Overwrite: true, Path: targetFile }
        }
      }
    });
    send({
      method: 'session/update',
      params: {
        sessionId: sid,
        update: {
          sessionUpdate: 'tool_call_update',
          toolCallId: 'call_16125576352256398441',
          name: 'write_file',
          args: { Content: 'hi', Overwrite: true, Path: targetFile },
          status: 'completed',
          kind: 'edit',
          title: 'File ' + targetFile,
          locations: [{ path: targetFile }],
          rawInput: { Content: 'hi', Overwrite: true, Path: targetFile },
          rawOutput: {},
          content: [{ type: 'diff', path: targetFile, newText: 'hi' }]
        }
      }
    });
    send({
      method: 'session/update',
      params: {
        sessionId: sid,
        update: {
          sessionUpdate: 'agent_message_chunk',
          content: { type: 'text', text: 'do' }
        }
      }
    });
    send({
      method: 'session/update',
      params: {
        sessionId: sid,
        update: {
          sessionUpdate: 'agent_message_chunk',
          content: { type: 'text', text: 'ne' }
        }
      }
    });
    send({
      method: 'session/update',
      params: {
        sessionId: sid,
        update: { sessionUpdate: 'usage_update', used: 24450, size: 1048576 }
      }
    });
    send({
      id,
      result: {
        stopReason: 'end_turn',
        usage: {
          inputTokens: 26485,
          outputTokens: 243,
          cachedReadTokens: 22067,
          cachedWriteTokens: 0,
          thoughtTokens: 141,
          totalTokens: 48795
        }
      }
    });
  }
});
`;

async function until(predicate, timeoutMs = 4000) {
  const deadline = Date.now() + timeoutMs;
  while (!predicate()) {
    if (Date.now() > deadline) throw new Error('Timed out waiting for condition');
    await new Promise((r) => setTimeout(r, 10));
  }
}

async function fixture(t, { loggedIn = true, noSysAppend = false } = {}) {
  resetCachedAgyModels();
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-agy-'));
  const home = path.join(dir, 'home');
  fs.mkdirSync(home, { recursive: true });
  const scriptPath = path.join(dir, 'fake-agy-acp.mjs');
  const logPath = path.join(dir, 'acp-log.jsonl');
  fs.writeFileSync(scriptPath, FAKE_ACP_SCRIPT, 'utf8');

  if (loggedIn) {
    const tokenFile = path.join(home, '.gemini/antigravity-cli/antigravity-oauth-token');
    fs.mkdirSync(path.dirname(tokenFile), { recursive: true });
    fs.writeFileSync(tokenFile, 'oauth-token', 'utf8');
  }

  const children = [];
  const options = {
    token: 'app-secret',
    home,
    sessionsDir: path.join(dir, 'sessions'),
    auditPath: path.join(dir, 'audit.jsonl'),
    mcpConfigPath: path.join(dir, 'missing.json'),
    agents: [{ id: 'agy', name: 'Antigravity (agy)', available: true, version: '1.5.12' }],
    spawn(command, args, opts) {
      const child = realSpawn(process.execPath, [scriptPath, ...args], {
        ...opts,
        env: {
          ...process.env,
          ...opts.env,
          FAKE_ACP_LOG: logPath,
          ...(noSysAppend ? { FAKE_ACP_NO_SYS_APPEND: '1' } : {})
        }
      });
      child.spawnCommand = command;
      child.spawnArgs = args;
      child.spawnOpts = opts;
      children.push(child);
      return child;
    }
  };

  const daemon = createDaemon(options);
  const server = http.createServer(daemon.handleRequest);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const url = `http://127.0.0.1:${server.address().port}`;

  async function request(route, body, method = body ? 'POST' : 'GET') {
    const res = await fetch(url + route, {
      method,
      headers: {
        Authorization: 'Bearer app-secret',
        'Content-Type': 'application/json'
      },
      ...(body !== undefined ? { body: JSON.stringify(body) } : {})
    });
    return { status: res.status, body: await res.json() };
  }

  function readLog() {
    if (!fs.existsSync(logPath)) return [];
    return fs
      .readFileSync(logPath, 'utf8')
      .split(/\r?\n/)
      .filter(Boolean)
      .map((line) => JSON.parse(line));
  }

  t.after(async () => {
    daemon.shutdown();
    for (const c of children) {
      try { c.kill('SIGKILL'); } catch {}
    }
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
    // Windows keeps the fake agent's cwd busy for a moment after kill.
    try { fs.rmSync(dir, { recursive: true, force: true, maxRetries: 10, retryDelay: 100 }); } catch {}
  });

  const { body: created } = await request('/api/sessions', { agent: 'agy', cwd: dir });
  const s = daemon.sessions.get(created.id);
  const send = (text) => request(`/api/sessions/${s.id}/messages`, { text });

  return { dir, home, options, daemon, s, children, request, send, readLog };
}

test('Antigravity ACP full turn: initialize, session/new with android MCP, thoughts, tool calls, usage_update and final result', async (t) => {
  const f = await fixture(t);
  assert.equal(f.s.model, 'gemini-4-argon-medium');
  assert.equal(agentLoggedIn('agy', f.home), true);

  const res = await f.send('Create a file hello.txt containing hi, then reply done.');
  assert.equal(res.status, 202);
  await until(() => f.s.state === 'idle' && f.s.events.some((e) => e.type === 'result'));

  assert.equal(f.children.length, 1);
  assert.deepEqual(f.children[0].spawnArgs, ['acp']);
  assert.equal(f.children[0].spawnOpts.env.TURBO_SESSION_ID, f.s.id);

  // Check JSON-RPC messages sent to agy acp
  const log = f.readLog();
  const initReq = log.find((e) => e.dir === '->' && e.msg.method === 'initialize')?.msg;
  assert.ok(initReq);
  assert.equal(initReq.params.protocolVersion, 1);

  const newReq = log.find((e) => e.dir === '->' && e.msg.method === 'session/new')?.msg;
  assert.ok(newReq);
  assert.equal(newReq.params.cwd, f.dir);
  assert.equal(newReq.params._meta?.antigravity?.systemPrompt?.append, SYSTEM_PROMPT_APPEND);
  const androidMcp = newReq.params.mcpServers.find((m) => m.name === 'android');
  assert.ok(androidMcp);
  assert.ok(androidMcp.env.some((e) => e.name === 'TURBO_ANDROID_TOKEN' && e.value));
  assert.ok(androidMcp.env.some((e) => e.name === 'TURBO_SESSION_ID' && e.value === f.s.id));

  // Verify models cached from session/new
  assert.ok(getCachedAgyModels().includes('gemini-4-neon-high'));
  assert.equal(getCachedAgyModels()[0], 'gemini-4-argon-medium');

  // Verify session ID stored and events mapped
  assert.equal(f.s.vendorSessionIds.agy, 'df41db9c-2816-463a-ab2e-6258a6f26871');
  assert.equal(f.s.availableCommands?.length, 2);

  // Thoughts must NOT be emitted as assistant_text
  const textEvents = f.s.events.filter((e) => e.type === 'assistant_text');
  assert.deepEqual(
    textEvents.map((e) => ({ text: e.text, partial: e.partial })),
    [
      { text: 'do', partial: true },
      { text: 'ne', partial: true },
      { text: 'done', partial: false }
    ]
  );

  const toolUse = f.s.events.find((e) => e.type === 'tool_use');
  assert.ok(toolUse);
  assert.equal(toolUse.tool, 'Write');
  assert.match(toolUse.summary, /hello\.txt/);

  const toolResult = f.s.events.find((e) => e.type === 'tool_result');
  assert.ok(toolResult);
  assert.equal(toolResult.ok, true);

  const resultEv = f.s.events.find((e) => e.type === 'result');
  assert.ok(resultEv);
  assert.equal(resultEv.costUsd, 0);
  assert.equal(resultEv.numTurns, 1);
  assert.equal(resultEv.inputTokens, 26485);
  assert.equal(resultEv.outputTokens, 243);
  assert.equal(resultEv.cachedInputTokens, 22067);
  assert.equal(resultEv.contextTokens, 24450);
  assert.equal(resultEv.contextWindow, 1048576);
});

for (const decision of ['allow', 'deny']) {
  test(`Antigravity ACP permission request (${decision}) routes through approval sheet and returns selected optionId`, async (t) => {
    const f = await fixture(t);
    await f.send('ask-command');
    await until(() => f.s.events.some((e) => e.type === 'approval_request'));

    const approval = f.s.events.find((e) => e.type === 'approval_request');
    assert.equal(approval.tool, 'Bash');
    assert.equal(approval.input.command, 'git push origin main');

    const apprRes = await f.request(`/api/approvals/${approval.approvalId}`, { decision });
    assert.equal(apprRes.status, 200);

    await until(() => f.s.state === 'idle' && f.s.events.some((e) => e.type === 'result'));

    const toolResult = f.s.events.find((e) => e.type === 'tool_result');
    assert.equal(toolResult.ok, decision === 'allow');

    const finalMsg = f.s.events.find((e) => e.type === 'assistant_text' && !e.partial);
    assert.equal(finalMsg.text, decision === 'allow' ? 'Đã chạy lệnh' : 'Đã huỷ lệnh');

    const log = f.readLog();
    const permReply = log.find((e) => e.dir === '->' && e.msg.result?.outcome)?.msg;
    assert.deepEqual(permReply.result, {
      outcome: {
        outcome: 'selected',
        optionId: decision === 'allow' ? 'opt_allow_once' : 'opt_reject_once'
      }
    });
  });
}

test('Antigravity ACP policy auto-allows file edits inside project cwd and auto-denies hard-denied commands', async (t) => {
  const f = await fixture(t);
  await f.send('edit-inside-and-hard-deny');
  await until(() => f.s.state === 'idle' && f.s.events.some((e) => e.type === 'result'));

  assert.equal(f.daemon.pendingApprovals.size, 0);
  const finalMsg = f.s.events.find((e) => e.type === 'assistant_text' && !e.partial);
  assert.equal(finalMsg.text, 'edit=opt_allow_once;rm=opt_reject_once');
});

test('Antigravity ACP STOP sends session/cancel, cancels pending approvals and returns session to idle', async (t) => {
  const f = await fixture(t);
  await f.send('hang-for-cancel');
  await until(() => f.daemon.pendingApprovals.size === 1);

  const stopRes = await f.request(`/api/sessions/${f.s.id}/stop`, {});
  assert.equal(stopRes.status, 200);
  await until(() => f.s.state === 'idle');
  assert.equal(f.daemon.pendingApprovals.size, 0);

  await until(() => {
    const log = f.readLog();
    return log.some((e) => e.dir === '->' && e.msg.method === 'session/cancel');
  });
  const cancelMsg = f.readLog().find((e) => e.dir === '->' && e.msg.method === 'session/cancel').msg;
  assert.equal(cancelMsg.params.sessionId, 'df41db9c-2816-463a-ab2e-6258a6f26871');
});

test('Antigravity ACP resumes via session/load after daemon restart and handles model change + method-not-found fallback', async (t) => {
  const f = await fixture(t, { noSysAppend: true });
  await f.send('First turn without systemPrompt.append capability');
  await until(() => f.s.state === 'idle' && f.s.events.some((e) => e.type === 'result'));

  // Without systemPrompt.append capability, SYSTEM_PROMPT_APPEND is prepended once to the first prompt
  const firstPrompt = f.readLog().find((e) => e.dir === '->' && e.msg.method === 'session/prompt').msg;
  assert.ok(firstPrompt.params.prompt[0].text.startsWith(SYSTEM_PROMPT_APPEND));

  // Change model to a model that triggers method-not-found fallback, then run a second turn
  f.s.model = 'method-not-found-model';
  await f.send('Second turn with fallback model');
  await until(() => f.s.events.filter((e) => e.type === 'result').length === 2);
  const prompts = f.readLog().filter((e) => e.dir === '->' && e.msg.method === 'session/prompt');
  assert.equal(prompts.length, 2);
  assert.equal(prompts[1].msg.params.prompt[0].text, 'Second turn with fallback model');

  // Simulate daemon restart and verify resume via session/load
  f.daemon.shutdown();
  const reloaded = createDaemon(f.options);
  t.after(() => reloaded.shutdown());
  const restored = reloaded.sessions.get(f.s.id);
  assert.equal(restored.vendorSessionIds.agy, 'df41db9c-2816-463a-ab2e-6258a6f26871');
  restored.model = 'gemini-4-carbon-medium';

  const srv2 = http.createServer(reloaded.handleRequest);
  await new Promise((resolve) => srv2.listen(0, '127.0.0.1', resolve));
  t.after(async () => {
    srv2.closeAllConnections();
    await new Promise((resolve) => srv2.close(resolve));
  });
  const url2 = `http://127.0.0.1:${srv2.address().port}`;
  const res = await fetch(`${url2}/api/sessions/${restored.id}/messages`, {
    method: 'POST',
    headers: { Authorization: 'Bearer app-secret', 'Content-Type': 'application/json' },
    body: JSON.stringify({ text: 'Turn after reload' })
  });
  assert.equal(res.status, 202);
  await until(() => restored.state === 'idle' && restored.events.filter((e) => e.type === 'result').length === 3);

  const log = f.readLog();
  const loadReq = log.find((e) => e.dir === '->' && e.msg.method === 'session/load')?.msg;
  assert.ok(loadReq);
  assert.equal(loadReq.params.sessionId, 'df41db9c-2816-463a-ab2e-6258a6f26871');
  const setModelReq = log.find(
    (e) => e.dir === '->' && e.msg.method === 'session/set_model' && e.msg.params.modelId === 'gemini-4-carbon-medium'
  );
  assert.ok(setModelReq);
});

test('Antigravity ACP not logged in emits Vietnamese error and never spawns; old gemini sessions stay readable but cannot send', async (t) => {
  const f = await fixture(t, { loggedIn: false });
  assert.equal(agentLoggedIn('agy', f.home), false);

  const sendRes = await f.send('Xin chào');
  assert.equal(sendRes.status, 202);
  assert.equal(f.children.length, 0);
  const errors = f.s.events.filter((e) => e.type === 'error');
  assert.equal(errors.length, 1);
  assert.match(errors[0].message, /Antigravity chưa đăng nhập.*agy/);
  assert.equal(f.s.state, 'error');

  // Persist an old gemini session on disk and reload daemon
  const oldId = 'old-gemini-session';
  fs.mkdirSync(f.options.sessionsDir, { recursive: true });
  fs.writeFileSync(
    path.join(f.options.sessionsDir, `${oldId}.jsonl`),
    [
      JSON.stringify({ _meta: true, id: oldId, agent: 'gemini', title: 'Phiên Gemini cũ', cwd: f.dir, createdAt: new Date().toISOString() }),
      JSON.stringify({ seq: 1, ts: new Date().toISOString(), session: oldId, type: 'assistant_text', text: 'Nội dung cũ', partial: false })
    ].join('\n') + '\n',
    'utf8'
  );

  f.daemon.loadSessionsFromDisk();
  const listRes = await f.request('/api/sessions');
  assert.ok(listRes.body.some((s) => s.id === oldId && s.agent === 'gemini' && s.title === 'Phiên Gemini cũ'));

  const oldSend = await f.request(`/api/sessions/${oldId}/messages`, { text: 'Thử gửi tiếp' });
  assert.equal(oldSend.status, 400);
  assert.equal(
    oldSend.body.error,
    'Gemini CLI đã ngừng cho tài khoản cá nhân, hãy mở phiên mới với Antigravity'
  );
});
