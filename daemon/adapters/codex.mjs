import fs from 'node:fs';
import readline from 'node:readline';
import { spawnAsThanh, stopProcess, findBinaryInPath, SYSTEM_PROMPT_APPEND } from './base.mjs';
import { evaluatePolicy, summarizeToolUse } from '../agent-policy.mjs';

export const LOGIN_ERROR = 'Codex chưa đăng nhập, mở terminal chạy `codex login` bằng user thanh rồi thử lại.';

export function codexConfigArgs(configPath) {
  let android = {};
  if (fs.existsSync(configPath)) android = JSON.parse(fs.readFileSync(configPath, 'utf8')).mcpServers?.android || {};
  // Credentials are inherited by name, never placed in argv or persisted configuration.
  const config = {
    'mcp_servers.android.command': android.command || 'node',
    'mcp_servers.android.args': android.args || ['/opt/turbo-android/mcp/android-mcp.mjs'],
    'mcp_servers.android.env.TURBO_ANDROID_URL': android.env?.TURBO_ANDROID_URL || 'http://127.0.0.1:8765',
    'mcp_servers.android.env_vars': ['TURBO_ANDROID_TOKEN', 'TURBO_SESSION_ID'],
    developer_instructions: SYSTEM_PROMPT_APPEND,
    sandbox_mode: 'danger-full-access', approval_policy: 'on-request'
  };
  let servers = {};
  try { servers = JSON.parse(fs.readFileSync(configPath, 'utf8')).mcpServers || {}; } catch {}
  for (const [name, server] of Object.entries(servers)) {
    if (name === 'android') continue;
    for (const key of ['command', 'args', 'env', 'url']) if (server[key] !== undefined) {
      if (key === 'env') { for (const [k, v] of Object.entries(server.env)) config[`mcp_servers.${JSON.stringify(name)}.env.${JSON.stringify(k)}`] = v; }
      else config[`mcp_servers.${JSON.stringify(name)}.${key}`] = server[key];
    }
  }
  return Object.entries(config).flatMap(([key, value]) => ['-c', `${key}=${JSON.stringify(value)}`]);
}

function toolInfo(item) {
  const type = item.type;
  if (['commandExecution', 'command_execution'].includes(type)) return { tool: 'Bash', input: { command: item.command || '' } };
  if (['fileChange', 'file_change'].includes(type)) return { tool: 'Edit', input: { changes: item.changes || [] } };
  if (['mcpToolCall', 'mcp_tool_call'].includes(type)) return { tool: `mcp__${item.server}__${item.tool}`, input: item.arguments || {} };
  return null;
}

// Supports app-server v2 camelCase items and exec JSONL snake_case items.
export function mapCodexItem(item, completed = false) {
  if (['agentMessage', 'agent_message'].includes(item.type)) return completed ? [{ type: 'assistant_text', text: item.text || '', partial: false }] : [];
  const info = toolInfo(item);
  if (!info) return [];
  if (!completed) return [{ type: 'tool_use', toolUseId: item.id, ...info, summary: summarizeToolUse(info.tool, info.input) }];
  const result = item.result || {};
  return [{ type: 'tool_result', toolUseId: item.id,
    ok: !item.error && !['failed', 'declined'].includes(item.status) && (item.exitCode ?? item.exit_code ?? 0) === 0,
    text: String(item.aggregatedOutput ?? item.aggregated_output ?? JSON.stringify(result)).slice(0, 500),
    hasImage: Boolean(result.content?.some((part) => part.type === 'image')) }];
}

export function createCodexAdapter(ctx) {
  const states = new Map();
  const emit = ctx.emitEvent;
  function remember(s, id) {
    if (!id || s.vendorSessionIds.codex === id) return;
    s.vendorSessionIds.codex = id; ctx.saveSessionMeta(s);
  }
  function fail(s, st, error) {
    if (st.failed || st.stopped) return;
    st.failed = true; st.busy = false;
    emit(s, { type: 'error', message: error.message || String(error) });
    emit(s, { type: 'status', state: 'error', detail: 'Codex gặp lỗi' });
    ctx.cancelSessionApprovals(s.id, 'Codex gặp lỗi');
    stopProcess(s);
  }
  function write(st, data) {
    if (st.child?.stdin && !st.child.stdin.destroyed) st.child.stdin.write(JSON.stringify(data) + '\n');
  }
  function rpc(st, method, params) {
    return new Promise((resolve, reject) => {
      const id = ++st.nextId;
      const timer = setTimeout(() => { st.pending.delete(id); reject(new Error(`Codex không trả lời ${method}`)); }, 30000);
      timer.unref?.();
      st.pending.set(id, { resolve, reject, timer });
      write(st, { id, method, params });
    });
  }
  function clearPending(st) {
    for (const p of st.pending.values()) { clearTimeout(p.timer); p.reject(new Error('Codex đã dừng')); }
    st.pending.clear();
  }
  async function approval(s, st, msg) {
    const p = msg.params || {};
    const item = st.items.get(p.itemId);
    const command = msg.method === 'item/commandExecution/requestApproval';
    const tool = command ? 'Bash' : 'Edit';
    const input = command ? { command: p.command ?? item?.command ?? '', reason: p.reason } : { changes: item?.changes || [], reason: p.reason, grantRoot: p.grantRoot };
    // An explicit server escalation must be shown even when the command looks read-only.
    const policy = evaluatePolicy(tool, input, { cwd: s.cwd });
    let decision = policy.decision;
    if (decision !== 'deny') {
      const resolution = await ctx.requestUserApproval(s, { tool, input, summary: summarizeToolUse(tool, input), risk: 'medium' });
      decision = resolution.decision;
    } else {
      ctx.auditLog.append({ type: 'policy_deny', session: s.id, tool, decision: 'deny', by: 'policy', summary: policy.summary });
    }
    if (!st.closed) write(st, { id: msg.id, result: { decision: !st.stopped && decision === 'allow' ? 'accept' : 'decline' } });
  }
  // Codex asks before every MCP tool call (mcpServer/elicitation/request, _meta.codex_approval_kind = "mcp_tool_call").
  // Our android server is accepted here because the daemon's /internal/tool already applies the policy, the
  // approval sheet for risky tools and the deny zones. Tools of any other MCP server go to the owner's approval sheet.
  async function mcpApproval(s, st, msg) {
    const p = msg.params || {};
    const meta = p._meta || {};
    if (meta.codex_approval_kind !== 'mcp_tool_call') {
      if (!st.closed) write(st, { id: msg.id, result: { action: 'decline' } });
      return;
    }
    let decision = 'allow';
    if (p.serverName !== 'android') {
      const tool = `mcp__${p.serverName}__${meta.tool_name}`;
      const input = meta.tool_params || {};
      const resolution = await ctx.requestUserApproval(s, { tool, input, summary: summarizeToolUse(tool, input), risk: 'medium' });
      decision = resolution.decision;
    }
    if (!st.closed) write(st, { id: msg.id, result: { action: !st.stopped && decision === 'allow' ? 'accept' : 'decline', content: {} } });
  }
  function complete(s, st, usage = {}, error) {
    if (st.finished || st.stopped) return;
    st.finished = true; st.busy = false;
    const finish = () => {
      emit(s, { type: 'result', costUsd: 0, durationMs: Date.now() - st.startedAt, numTurns: 1,
        inputTokens: usage.inputTokens ?? usage.input_tokens ?? 0,
        outputTokens: usage.outputTokens ?? usage.output_tokens ?? 0,
        cachedInputTokens: usage.cachedInputTokens ?? usage.cached_input_tokens ?? 0 });
      if (error) fail(s, st, error);
      else emit(s, { type: 'status', state: 'idle', detail: 'Hoàn tất' });
      ctx.cancelSessionApprovals(s.id, 'Lượt Codex đã kết thúc');
    };
    if (st.pendingFileChange) st.pendingFileChange.finally(finish);
    else finish();
  }
  function line(s, st, raw) {
    if (st.stopped || st.closed) return;
    let msg;
    try { msg = JSON.parse(raw); } catch { return; }
    if (!msg.method && msg.id !== undefined && st.pending.has(msg.id)) {
      const pending = st.pending.get(msg.id); st.pending.delete(msg.id); clearTimeout(pending.timer);
      if (msg.error) pending.reject(new Error(msg.error.message || 'Codex RPC thất bại'));
      else pending.resolve(msg.result);
      return;
    }
    const method = msg.method || msg.type;
    const p = msg.params || msg;
    if (msg.method && msg.id !== undefined) {
      if (['item/commandExecution/requestApproval', 'item/fileChange/requestApproval'].includes(method)) {
        approval(s, st, msg).catch((e) => fail(s, st, e));
      } else if (method === 'mcpServer/elicitation/request') {
        mcpApproval(s, st, msg).catch((e) => fail(s, st, e));
      } else {
        console.error(`[codex] unsupported server request ${method}: ${JSON.stringify(msg.params || {}).slice(0, 800)}`);
        write(st, { id: msg.id, error: { code: -32601, message: 'Unsupported request' } });
      }
      return;
    }
    if (method === 'thread/started' || method === 'thread.started') remember(s, p.thread?.id || p.thread_id);
    if (method === 'turn/started') st.turnId = p.turn?.id;
    if (method === 'thread/tokenUsage/updated') st.usage = p.tokenUsage?.last || {};
    if (method === 'item/agentMessage/delta') emit(s, { type: 'assistant_text', text: p.delta || '', partial: true });
    if (['item/started', 'item/completed', 'item.started', 'item.completed'].includes(method) && p.item) {
      st.items.set(p.item.id, p.item);
      const done = method.endsWith('completed');
      const isFileChange = ['fileChange', 'file_change'].includes(p.item.type);
      for (const ev of mapCodexItem(p.item, done)) {
        emit(s, ev);
        if (ev.type === 'tool_use' && isFileChange) {
          ctx.beforeCodexFileChange?.(s, p.item);
        }
        if (ev.type === 'tool_result') {
          if (!toolInfo(p.item)?.tool.startsWith('mcp__android__')) ctx.auditLog.append({ type: 'tool_executed', session: s.id, tool: toolInfo(p.item)?.tool, decision: ev.ok ? 'allow' : 'error', by: 'agent' });
          if (isFileChange && ev.ok) {
            const fc = ctx.afterCodexFileChange?.(s, p.item, ev.ok);
            if (fc) {
              st.pendingFileChange = fc;
              fc.finally(() => { if (st.pendingFileChange === fc) st.pendingFileChange = null; });
            }
          }
        }
      }
    }
    if (method === 'turn/completed') complete(s, st, st.usage, p.turn?.error || (p.turn?.status === 'failed' ? { message: 'Lượt Codex thất bại' } : null));
    if (method === 'turn.completed') complete(s, st, p.usage);
    if (method === 'turn.failed' || (method === 'error' && !p.willRetry)) fail(s, st, p.error || { message: p.message || 'Lỗi từ Codex' });
  }
  function launch(s, st, args) {
    const child = spawnAsThanh(findBinaryInPath('codex') || 'codex', [...codexConfigArgs(ctx.adapterConfig?.('codex', s).file || ctx.mcpConfigPath), ...(s.model ? ['-c', `model=${JSON.stringify(s.model)}`] : []), ...args], s, ctx.mcpToken, ctx.spawnImpl);
    st.child = child; s.proc = child;
    readline.createInterface({ input: child.stdout, crlfDelay: Infinity }).on('line', (raw) => line(s, st, raw));
    child.stdin.on('error', (e) => fail(s, st, e));
    child.stderr.on('data', (chunk) => { st.stderr = (st.stderr + chunk.toString('utf8')).slice(-8192); });
    child.on('error', (e) => { fail(s, st, e); clearPending(st); });
    child.on('close', (code) => {
      st.closed = true; clearPending(st);
      if (s.proc === child) s.proc = null;
      clearTimeout(s.stopTimer); s.stopTimer = null;
      ctx.cancelSessionApprovals(s.id, 'Tiến trình Codex đã kết thúc');
      if (st.stopped) emit(s, { type: 'status', state: 'idle', detail: 'Đã dừng' });
      else if (!st.initialized && !st.exec && /(?:unrecognized|unknown|invalid).*app-server|app-server.*(?:unavailable|not supported)/i.test(st.stderr)) {
        st.fallback = true;
      } else if (!st.finished && !st.failed) fail(s, st, new Error(st.stderr.trim().slice(-400) || `Codex thoát trước khi hoàn tất (mã ${code})`));
    });
    return child;
  }
  function newState(s) {
    const st = { nextId: 0, pending: new Map(), items: new Map(), stderr: '', startedAt: Date.now(), busy: true };
    states.set(s.id, st); return st;
  }
  function execTurn(s, text) {
    const st = newState(s); st.exec = true;
    emit(s, { type: 'status', state: 'running', detail: 'Codex exec dự phòng: không hỏi duyệt được; lệnh cần duyệt theo codex.rules sẽ bị từ chối.' });
    const id = s.vendorSessionIds.codex;
    const args = id ? ['exec', 'resume', '--json', '--skip-git-repo-check', id, '-'] : ['exec', '--json', '--sandbox', 'danger-full-access', '--skip-git-repo-check', '-'];
    // Approval policy never prevents exec from blocking on an unavailable UI.
    const child = launch(s, st, ['-c', 'approval_policy="never"', ...args]);
    child.stdin.end(text);
  }
  async function start(s) {
    let st = states.get(s.id);
    if (st && !st.closed && !st.stopped && st.initialized) return st;
    st = newState(s);
    launch(s, st, ['app-server']);
    await rpc(st, 'initialize', { clientInfo: { name: 'turbo_android', title: 'Turbo Android', version: '0.1.0' } });
    if (st.stopped) return st;
    write(st, { method: 'initialized', params: {} }); st.initialized = true;
    const threadId = s.vendorSessionIds.codex;
    const result = await rpc(st, threadId ? 'thread/resume' : 'thread/start', {
      ...(threadId ? { threadId } : {}), cwd: s.cwd, approvalPolicy: 'on-request', sandbox: 'danger-full-access',
      ...(s.model ? { model: s.model } : {}), developerInstructions: SYSTEM_PROMPT_APPEND
    });
    remember(s, result.thread.id);
    return st;
  }
  async function send(s, text) {
    if (!ctx.isLoggedIn('codex')) {
      emit(s, { type: 'error', message: LOGIN_ERROR });
      emit(s, { type: 'status', state: 'error', detail: 'Codex chưa đăng nhập' }); return;
    }
    try {
      let st = states.get(s.id);
      if (st?.busy && !st.closed && !st.stopped && !st.finished) return;
      if (st?.exec || st?.fallback) { execTurn(s, text); return; }
      st = await start(s);
      if (st.stopped) return;
      st.busy = true; st.finished = false; st.failed = false; st.startedAt = Date.now(); st.usage = {}; st.items.clear();
      const response = await rpc(st, 'turn/start', { threadId: s.vendorSessionIds.codex, ...(s.model ? { model: s.model } : {}), input: [{ type: 'text', text, text_elements: [] }] });
      st.turnId = response.turn?.id;
    } catch (e) {
      const st = states.get(s.id);
      if (st?.fallback && !st.stopped) execTurn(s, text);
      else if (st) { fail(s, st, e); stopProcess(s); }
    }
  }
  function stop(s) {
    const st = states.get(s.id); if (!st) return;
    st.stopped = true;
    ctx.cancelSessionApprovals(s.id, 'Người dùng đã bấm Dừng');
    if (!st.exec && st.turnId) write(st, { id: ++st.nextId, method: 'turn/interrupt', params: { threadId: s.vendorSessionIds.codex, turnId: st.turnId } });
    clearPending(st); stopProcess(s);
  }
  return { start, resume: start, send, stop, answerApproval: approval };
}
