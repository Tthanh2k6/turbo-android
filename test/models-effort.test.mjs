import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { PassThrough } from 'node:stream';
import test from 'node:test';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import { userFileOperation } from '../daemon/user-files.mjs';
import { parseCodexModelList } from '../daemon/adapters/codex.mjs';
import { splitAgyModelId, groupAgyModels, resolveAgyModelId, resetCachedAgyModels } from '../daemon/adapters/agy.mjs';
import { parseOpenCodeModelsOutput } from '../daemon/adapters/opencode.mjs';

const tick = (ms = 10) => new Promise((resolve) => setTimeout(resolve, ms));

test('agy model grouping, Codex model/list parser, and OpenCode models parser', () => {
  resetCachedAgyModels();
  assert.deepEqual(splitAgyModelId('gemini-4-argon-high'), { baseId: 'gemini-4-argon', effort: 'high' });
  assert.deepEqual(splitAgyModelId('gemini-4-neon-xhigh'), { baseId: 'gemini-4-neon', effort: 'xhigh' });
  assert.deepEqual(splitAgyModelId('gemini-pro-orchestrator-argon'), { baseId: 'gemini-pro-orchestrator-argon', effort: '' });

  const grouped = groupAgyModels([
    { modelId: 'gemini-4-argon-medium', name: 'Gemini 4 Argon (Medium)' },
    { modelId: 'gemini-4-argon-high', name: 'Gemini 4 Argon (High)' },
    { modelId: 'gemini-4-argon-low', name: 'Gemini 4 Argon (Low)' },
    { modelId: 'gemini-4-neon-low', name: 'Gemini 4 Neon (Low)' },
    { modelId: 'gemini-4-neon-medium', name: 'Gemini 4 Neon (Medium)' },
    { modelId: 'gemini-4-neon-high', name: 'Gemini 4 Neon (High)' },
    { modelId: 'gemini-4-neon-xhigh', name: 'Gemini 4 Neon (XHigh)' },
    { modelId: 'gemini-pro-orchestrator-argon', name: 'Gemini Pro Orchestrator (Argon)' },
    { modelId: 'gpt-oss-120b-medium', name: 'GPT-OSS 120B (Medium)' },
    { modelId: 'future-model-7-high', name: 'Future Model 7 (High)' },
    { modelId: 'future-model-7-low', name: 'Future Model 7 (Low)' }
  ]);

  const argon = grouped.find((m) => m.id === 'gemini-4-argon');
  assert.deepEqual(argon, {
    id: 'gemini-4-argon',
    label: 'Gemini 4 Argon (Khuyên dùng)',
    efforts: ['low', 'medium', 'high'],
    defaultEffort: 'medium',
    isDefault: true
  });

  const neon = grouped.find((m) => m.id === 'gemini-4-neon');
  assert.deepEqual(neon.efforts, ['low', 'medium', 'high', 'xhigh']);
  assert.equal(neon.defaultEffort, 'high');

  const orch = grouped.find((m) => m.id === 'gemini-pro-orchestrator-argon');
  assert.deepEqual(orch.efforts, []);
  assert.equal(orch.defaultEffort, '');

  const gptOss = grouped.find((m) => m.id === 'gpt-oss-120b');
  assert.deepEqual(gptOss.efforts, ['medium']);
  assert.equal(gptOss.defaultEffort, 'medium');

  const future = grouped.find((m) => m.id === 'future-model-7');
  assert.deepEqual(future.efforts, ['low', 'high']);
  assert.equal(future.label, 'Future Model 7');

  assert.equal(resolveAgyModelId('gemini-4-argon', 'high'), 'gemini-4-argon-high');
  assert.equal(resolveAgyModelId('gemini-4-argon', ''), 'gemini-4-argon-medium');
  assert.equal(resolveAgyModelId('gemini-4-argon-medium', 'low'), 'gemini-4-argon-low');
  assert.equal(resolveAgyModelId('gemini-pro-orchestrator-argon', ''), 'gemini-pro-orchestrator-argon');

  // Codex ModelListResponse parser
  const codexParsed = parseCodexModelList({
    data: [
      {
        id: 'gpt-6-astra',
        model: 'gpt-6-astra',
        displayName: 'GPT-6 Astra',
        isDefault: true,
        hidden: false,
        defaultReasoningEffort: 'medium',
        supportedReasoningEfforts: [
          { reasoningEffort: 'low', description: 'Low' },
          { reasoningEffort: 'medium', description: 'Medium' },
          { reasoningEffort: 'high', description: 'High' },
          { reasoningEffort: 'xhigh', description: 'XHigh' }
        ]
      },
      {
        id: 'hidden-internal',
        model: 'hidden-internal',
        displayName: 'Hidden',
        hidden: true,
        defaultReasoningEffort: 'low',
        supportedReasoningEfforts: [{ reasoningEffort: 'low', description: 'Low' }]
      }
    ]
  });
  assert.equal(codexParsed.length, 1);
  assert.deepEqual(codexParsed[0], {
    id: 'gpt-6-astra',
    label: 'GPT-6 Astra',
    efforts: ['low', 'medium', 'high', 'xhigh'],
    defaultEffort: 'medium',
    isDefault: true,
    hidden: false
  });
  assert.equal(parseCodexModelList({ data: [{ id: 'h', hidden: true }] }, { includeHidden: true }).length, 1);

  // OpenCode models parser
  const ocModels = parseOpenCodeModelsOutput('opencode/deepseek-v4.1-flash-free\nopencode/qwen3.6-plus-free\n');
  assert.equal(ocModels.length, 2);
  assert.deepEqual(ocModels[0], {
    id: 'opencode/deepseek-v4.1-flash-free',
    label: 'opencode/deepseek-v4.1-flash-free',
    efforts: ['minimal', 'low', 'medium', 'high', 'max'],
    defaultEffort: '',
    isDefault: true
  });
});

test('GET /api/agents, PATCH /api/agents/:id, session model+effort validation, persistence and spawn/RPC args', async (t) => {
  resetCachedAgyModels();
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-models-effort-'));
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
    if (u.pathname === '/mcp') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ ok: true }));
      return;
    }
    if (u.pathname === '/session' && req.method === 'POST') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id: 'oc_sess_1' }));
      return;
    }
    if (u.pathname === '/session/oc_sess_1/prompt_async' && req.method === 'POST') {
      res.writeHead(204);
      res.end();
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
    async runCommand(bin, args) {
      if (bin === 'opencode' && args[0] === 'models') {
        return 'opencode/deepseek-v4.1-flash-free\nopencode/qwen3.6-plus-free';
      }
      return '1.0.0';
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
          try { child.sent.push(JSON.parse(line)); } catch {}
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

  // 1. GET /api/agents returns rich models + modelIds + defaultModel + defaultEffort
  const agentsRes = await request('/api/agents');
  assert.equal(agentsRes.status, 200);
  for (const agent of agentsRes.body) {
    assert.ok(Array.isArray(agent.models) && agent.models.length > 0, `models for ${agent.id}`);
    assert.ok(Array.isArray(agent.modelIds) && agent.modelIds.length > 0, `modelIds for ${agent.id}`);
    for (const m of agent.models) {
      assert.equal(typeof m.id, 'string');
      assert.equal(typeof m.label, 'string');
      assert.ok(Array.isArray(m.efforts));
      assert.equal(typeof m.defaultEffort, 'string');
      assert.equal(typeof m.isDefault, 'boolean');
    }
  }

  // Refresh endpoint invalidates cache and returns the refreshed agent entry
  const refreshRes = await request('/api/agents/agy/models/refresh', 'POST', {});
  assert.equal(refreshRes.status, 200);
  assert.equal(refreshRes.body.id, 'agy');
  assert.ok(refreshRes.body.models.some((m) => m.id === 'gemini-4-argon'));

  // 2. PATCH /api/agents/:id validates defaultEffort against model efforts
  const badClaudeAgentEffort = await request('/api/agents/claude', 'PATCH', {
    defaultModel: 'haiku',
    defaultEffort: 'xhigh'
  });
  assert.equal(badClaudeAgentEffort.status, 400);

  const okClaudeAgentEffort = await request('/api/agents/claude', 'PATCH', {
    defaultModel: 'sonnet',
    defaultEffort: 'high'
  });
  assert.equal(okClaudeAgentEffort.status, 200);
  assert.equal(okClaudeAgentEffort.body.defaultModel, 'sonnet');
  assert.equal(okClaudeAgentEffort.body.defaultEffort, 'high');

  // 3. POST /api/sessions inherits agent defaultModel + defaultEffort, and validates explicit effort
  const inheritedClaude = (await request('/api/sessions', 'POST', { agent: 'claude', cwd: home })).body;
  assert.equal(inheritedClaude.model, 'sonnet');
  assert.equal(inheritedClaude.effort, 'high');

  const badSessionEffort = await request('/api/sessions', 'POST', {
    agent: 'claude',
    cwd: home,
    model: 'haiku',
    effort: 'max'
  });
  assert.equal(badSessionEffort.status, 400);

  const badAgyOrchEffort = await request('/api/sessions', 'POST', {
    agent: 'agy',
    cwd: home,
    model: 'gemini-pro-orchestrator-argon',
    effort: 'high'
  });
  assert.equal(badAgyOrchEffort.status, 400);

  // Unknown user-typed model allows any valid effort for that agent
  const customClaude = await request('/api/sessions', 'POST', {
    agent: 'claude',
    cwd: home,
    model: 'claude-custom-preview',
    effort: 'xhigh'
  });
  assert.equal(customClaude.status, 200);
  assert.equal(customClaude.body.model, 'claude-custom-preview');
  assert.equal(customClaude.body.effort, 'xhigh');

  // 4. Persistence of model + effort in _meta and restoration on daemon restart
  const reloaded = createDaemon(options);
  const restored = reloaded.sessions.get(customClaude.body.id);
  assert.equal(restored.model, 'claude-custom-preview');
  assert.equal(restored.effort, 'xhigh');
  reloaded.shutdown();

  // 5. Claude passes --model and --effort at spawn, and respawns when PATCH changes model/effort
  await request(`/api/sessions/${inheritedClaude.id}/messages`, 'POST', { text: 'turn 1' });
  await tick();
  const claudeChild1 = children.at(-1);
  assert.equal(claudeChild1.args[claudeChild1.args.indexOf('--model') + 1], 'sonnet');
  assert.equal(claudeChild1.args[claudeChild1.args.indexOf('--effort') + 1], 'high');
  claudeChild1.receive({ type: 'system', subtype: 'init', session_id: 'claude-sess-99' });
  claudeChild1.receive({ type: 'result', total_cost_usd: 0, duration_ms: 5, num_turns: 1 });
  await tick();

  const patchedClaude = await request(`/api/sessions/${inheritedClaude.id}`, 'PATCH', {
    model: 'opus',
    effort: 'max'
  });
  assert.equal(patchedClaude.status, 200);
  assert.equal(patchedClaude.body.model, 'opus');
  assert.equal(patchedClaude.body.effort, 'max');

  await request(`/api/sessions/${inheritedClaude.id}/messages`, 'POST', { text: 'turn 2' });
  await tick();
  const claudeChild2 = children.at(-1);
  assert.notEqual(claudeChild2, claudeChild1);
  assert.equal(claudeChild2.args[claudeChild2.args.indexOf('--model') + 1], 'opus');
  assert.equal(claudeChild2.args[claudeChild2.args.indexOf('--effort') + 1], 'max');
  assert.equal(claudeChild2.args[claudeChild2.args.indexOf('--resume') + 1], 'claude-sess-99');

  // 6. Codex passes -c model=..., -c model_reasoning_effort=..., thread/start model, and turn/start model + effort
  const codexSession = (await request('/api/sessions', 'POST', {
    agent: 'codex',
    cwd: home,
    model: 'gpt-6-astra',
    effort: 'high'
  })).body;
  await request(`/api/sessions/${codexSession.id}/messages`, 'POST', { text: 'codex turn' });
  await tick();
  const codexChild = children.at(-1);
  assert.ok(codexChild.args.includes('model="gpt-6-astra"'));
  assert.ok(codexChild.args.includes('model_reasoning_effort="high"'));
  const codexInit = codexChild.sent.find((m) => m.method === 'initialize');
  codexChild.receive({ id: codexInit.id, result: {} });
  await tick();
  const codexThread = codexChild.sent.find((m) => m.method === 'thread/start');
  assert.equal(codexThread.params.model, 'gpt-6-astra');
  codexChild.receive({ id: codexThread.id, result: { thread: { id: 'codex-thread-1' } } });
  await tick();
  const codexTurn = codexChild.sent.find((m) => m.method === 'turn/start');
  assert.equal(codexTurn.params.model, 'gpt-6-astra');
  assert.equal(codexTurn.params.effort, 'high');

  // 7. Agy joins base model + effort into session/set_model and updates live on PATCH
  const agySession = (await request('/api/sessions', 'POST', {
    agent: 'agy',
    cwd: home,
    model: 'gemini-4-carbon',
    effort: 'high'
  })).body;
  await request(`/api/sessions/${agySession.id}/messages`, 'POST', { text: '3d scene' });
  await tick();
  const agyChild = children.at(-1);
  const agyInit = agyChild.sent.find((m) => m.method === 'initialize');
  agyChild.receive({ jsonrpc: '2.0', id: agyInit.id, result: { protocolVersion: 1, agentCapabilities: {} } });
  await tick();
  const agyNew = agyChild.sent.find((m) => m.method === 'session/new');
  agyChild.receive({ jsonrpc: '2.0', id: agyNew.id, result: { sessionId: 'agy-me-1' } });
  await tick();
  const setModel1 = agyChild.sent.find((m) => m.method === 'session/set_model');
  assert.ok(setModel1);
  assert.equal(setModel1.params.modelId, 'gemini-4-carbon-high');
  for (const m of agyChild.sent.filter((x) => x.method === 'session/set_model' || x.method === 'session/set_mode')) {
    agyChild.receive({ jsonrpc: '2.0', id: m.id, result: {} });
  }
  await tick();
  const agyPrompt = agyChild.sent.find((m) => m.method === 'session/prompt');
  agyChild.receive({ jsonrpc: '2.0', id: agyPrompt.id, result: { text: 'done' } });
  await tick();

  // Live PATCH of effort on agy sends session/set_model with new effort
  const patchAgyPromise = request(`/api/sessions/${agySession.id}`, 'PATCH', { effort: 'low' });
  await tick();
  const setModels = agyChild.sent.filter((m) => m.method === 'session/set_model');
  assert.equal(setModels.at(-1).params.modelId, 'gemini-4-carbon-low');
  agyChild.receive({ jsonrpc: '2.0', id: setModels.at(-1).id, result: {} });
  const patchedAgy = await patchAgyPromise;
  assert.equal(patchedAgy.status, 200);
  assert.equal(patchedAgy.body.effort, 'low');

  // 8. OpenCode passes variant: session.effort on POST /session/:id/prompt_async
  const ocSession = (await request('/api/sessions', 'POST', {
    agent: 'opencode',
    cwd: home,
    model: 'opencode/deepseek-v4.1-flash-free',
    effort: 'high'
  })).body;
  await request(`/api/sessions/${ocSession.id}/messages`, 'POST', { text: 'hello opencode' });
  for (let i = 0; i < 20 && !ocRequests.some((r) => r.path.endsWith('/prompt_async')); i++) {
    await tick(15);
  }
  const promptReq = ocRequests.find((r) => r.path === '/session/oc_sess_1/prompt_async');
  assert.ok(promptReq);
  assert.equal(promptReq.body.variant, 'high');
  assert.deepEqual(promptReq.body.model, { providerID: 'opencode', modelID: 'deepseek-v4.1-flash-free' });
});
