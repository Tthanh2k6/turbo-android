import fs from 'node:fs';
import readline from 'node:readline';
import { spawnAsThanh, stopProcess, findBinaryInPath, SYSTEM_PROMPT_APPEND } from './base.mjs';
import { evaluatePolicy, summarizeToolUse } from '../agent-policy.mjs';

export const LOGIN_ERROR = 'Codex chưa đăng nhập, mở terminal chạy `codex login` bằng user thanh rồi thử lại.';

export const CODEX_EFFORTS = ['none', 'minimal', 'low', 'medium', 'high', 'xhigh'];

export const DEFAULT_CODEX_MODELS = [
  { id: 'default', label: 'Mặc định (theo config.toml)', efforts: ['low', 'medium', 'high', 'xhigh'], defaultEffort: 'medium', isDefault: true, hidden: false },
  { id: 'gpt-6-astra', label: 'GPT-6 Astra', efforts: ['low', 'medium', 'high', 'xhigh'], defaultEffort: 'medium', isDefault: false, hidden: false },
  { id: 'gpt-5.4', label: 'GPT-5.4', efforts: ['low', 'medium', 'high', 'xhigh'], defaultEffort: 'medium', isDefault: false, hidden: false },
  { id: 'gpt-5.4-mini', label: 'GPT-5.4 Mini', efforts: ['low', 'medium', 'high'], defaultEffort: 'medium', isDefault: false, hidden: false },
  { id: 'gpt-5.3-codex', label: 'GPT-5.3 Codex', efforts: ['low', 'medium', 'high', 'xhigh'], defaultEffort: 'medium', isDefault: false, hidden: false }
];

export function parseCodexModelList(response, { includeHidden = false } = {}) {
  const raw = Array.isArray(response)
    ? response
    : Array.isArray(response?.data)
      ? response.data
      : Array.isArray(response?.result?.data)
        ? response.result.data
        : [];
  const out = [];
  for (const item of raw) {
    if (!item || typeof item !== 'object') continue;
    const id = String(item.id || item.model || '').trim();
    if (!id) continue;
    const hidden = Boolean(item.hidden);
    if (hidden && !includeHidden) continue;
    const supported = Array.isArray(item.supportedReasoningEfforts)
      ? item.supportedReasoningEfforts
          .map((e) => (typeof e === 'string' ? e : e?.reasoningEffort))
          .filter((e) => typeof e === 'string' && e)
      : Array.isArray(item.efforts)
        ? item.efforts.filter((e) => typeof e === 'string' && e)
        : ['low', 'medium', 'high', 'xhigh'];
    const defaultEffort = String(item.defaultReasoningEffort || item.defaultEffort || supported[0] || '');
    out.push({
      id,
      label: String(item.displayName || item.label || id),
      efforts: supported,
      defaultEffort,
      isDefault: Boolean(item.isDefault),
      hidden
    });
  }
  return out;
}

export function codexPermissionConfig(mode = 'auto') {
  switch (mode) {
    case 'plan':
      return { approvalPolicy: 'untrusted', sandbox: 'read-only', execArgs: ['--sandbox', 'read-only'] };
    case 'bypass':
      return { approvalPolicy: 'never', sandbox: 'danger-full-access', execArgs: ['--dangerously-bypass-approvals-and-sandbox'] };
    case 'manual':
    case 'accept-edits':
    case 'auto':
    default:
      return { approvalPolicy: 'on-request', sandbox: 'danger-full-access', execArgs: ['--sandbox', 'danger-full-access'] };
  }
}

export function generateCodexRules(mode = 'auto') {
  const basicReadAllow = [
    'prefix_rule(pattern = ["pwd"], decision = "allow")',
    'prefix_rule(pattern = ["ls"], decision = "allow")',
    'prefix_rule(pattern = ["cat"], decision = "allow")',
    'prefix_rule(pattern = ["head"], decision = "allow")',
    'prefix_rule(pattern = ["tail"], decision = "allow")',
    'prefix_rule(pattern = ["wc"], decision = "allow")',
    'prefix_rule(pattern = ["which"], decision = "allow")',
    'prefix_rule(pattern = ["echo"], decision = "allow")'
  ];
  const standardReadAllow = [
    'prefix_rule(pattern = ["rg"], decision = "allow")',
    'prefix_rule(pattern = ["grep"], decision = "allow")',
    'prefix_rule(pattern = ["find"], decision = "allow")',
    'prefix_rule(pattern = ["sort"], decision = "allow")',
    'prefix_rule(pattern = ["uniq"], decision = "allow")',
    'prefix_rule(pattern = ["git", "status"], decision = "allow")',
    'prefix_rule(pattern = ["git", "diff"], decision = "allow")',
    'prefix_rule(pattern = ["git", "log"], decision = "allow")'
  ];
  const expandedAutoAllow = [
    'prefix_rule(pattern = ["date"], decision = "allow")',
    'prefix_rule(pattern = ["uname"], decision = "allow")',
    'prefix_rule(pattern = ["whoami"], decision = "allow")',
    'prefix_rule(pattern = ["id"], decision = "allow")',
    'prefix_rule(pattern = ["hostname"], decision = "allow")',
    'prefix_rule(pattern = ["df"], decision = "allow")',
    'prefix_rule(pattern = ["du"], decision = "allow")',
    'prefix_rule(pattern = ["free"], decision = "allow")',
    'prefix_rule(pattern = ["ps"], decision = "allow")',
    'prefix_rule(pattern = ["top"], decision = "allow")',
    'prefix_rule(pattern = ["env"], decision = "allow")',
    'prefix_rule(pattern = ["printenv"], decision = "allow")',
    'prefix_rule(pattern = ["realpath"], decision = "allow")',
    'prefix_rule(pattern = ["dirname"], decision = "allow")',
    'prefix_rule(pattern = ["basename"], decision = "allow")',
    'prefix_rule(pattern = ["stat"], decision = "allow")',
    'prefix_rule(pattern = ["file"], decision = "allow")',
    'prefix_rule(pattern = ["md5sum"], decision = "allow")',
    'prefix_rule(pattern = ["sha256sum"], decision = "allow")',
    'prefix_rule(pattern = ["xxd"], decision = "allow")',
    'prefix_rule(pattern = ["jq"], decision = "allow")',
    'prefix_rule(pattern = ["yq"], decision = "allow")',
    'prefix_rule(pattern = ["sed", "-n"], decision = "allow")',
    'prefix_rule(pattern = ["awk"], decision = "allow")',
    'prefix_rule(pattern = ["cut"], decision = "allow")',
    'prefix_rule(pattern = ["tr"], decision = "allow")',
    'prefix_rule(pattern = ["tee"], decision = "allow")',
    'prefix_rule(pattern = ["xargs"], decision = "allow")',
    'prefix_rule(pattern = ["git", "show"], decision = "allow")',
    'prefix_rule(pattern = ["git", "rev-parse"], decision = "allow")',
    'prefix_rule(pattern = ["git", "branch"], decision = "allow")',
    'prefix_rule(pattern = ["git", "remote"], decision = "allow")',
    'prefix_rule(pattern = ["git", "tag"], decision = "allow")',
    'prefix_rule(pattern = ["git", "config", "--get"], decision = "allow")',
    'prefix_rule(pattern = ["git", "config", "--list"], decision = "allow")',
    'prefix_rule(pattern = ["git", "ls-files"], decision = "allow")',
    'prefix_rule(pattern = ["git", "blame"], decision = "allow")',
    'prefix_rule(pattern = ["npm", "test"], decision = "allow")',
    'prefix_rule(pattern = ["npm", "run"], decision = "allow")',
    'prefix_rule(pattern = ["npx"], decision = "allow")',
    'prefix_rule(pattern = ["node", "--test"], decision = "allow")',
    'prefix_rule(pattern = ["node", "-v"], decision = "allow")',
    'prefix_rule(pattern = ["node", "--version"], decision = "allow")',
    'prefix_rule(pattern = ["node", "-p"], decision = "allow")',
    'prefix_rule(pattern = ["node", "-e"], decision = "allow")',
    'prefix_rule(pattern = ["python3", "-c"], decision = "allow")',
    'prefix_rule(pattern = ["python3", "-m", "py_compile"], decision = "allow")',
    'prefix_rule(pattern = ["python3", "-m", "unittest"], decision = "allow")',
    'prefix_rule(pattern = ["pytest"], decision = "allow")',
    'prefix_rule(pattern = ["cargo", "check"], decision = "allow")',
    'prefix_rule(pattern = ["cargo", "test"], decision = "allow")',
    'prefix_rule(pattern = ["go", "test"], decision = "allow")',
    'prefix_rule(pattern = ["go", "vet"], decision = "allow")',
    'prefix_rule(pattern = ["tsc"], decision = "allow")'
  ];
  const promptRules = [
    'prefix_rule(pattern = ["rm"], decision = "prompt")',
    'prefix_rule(pattern = ["mv"], decision = "prompt")',
    'prefix_rule(pattern = ["chmod"], decision = "prompt")',
    'prefix_rule(pattern = ["chown"], decision = "prompt")',
    'prefix_rule(pattern = ["curl"], decision = "prompt")',
    'prefix_rule(pattern = ["wget"], decision = "prompt")',
    'prefix_rule(pattern = ["ssh"], decision = "prompt")',
    'prefix_rule(pattern = ["scp"], decision = "prompt")',
    'prefix_rule(pattern = ["git", "push"], decision = "prompt")',
    'prefix_rule(pattern = ["git", "reset"], decision = "prompt")',
    'prefix_rule(pattern = ["git", "clean"], decision = "prompt")'
  ];
  const manualExtraPrompts = [
    'prefix_rule(pattern = ["git"], decision = "prompt")',
    'prefix_rule(pattern = ["npm"], decision = "prompt")',
    'prefix_rule(pattern = ["npx"], decision = "prompt")',
    'prefix_rule(pattern = ["node"], decision = "prompt")',
    'prefix_rule(pattern = ["python3"], decision = "prompt")',
    'prefix_rule(pattern = ["pytest"], decision = "prompt")',
    'prefix_rule(pattern = ["cargo"], decision = "prompt")',
    'prefix_rule(pattern = ["go"], decision = "prompt")',
    'prefix_rule(pattern = ["tsc"], decision = "prompt")',
    'prefix_rule(pattern = ["cp"], decision = "prompt")',
    'prefix_rule(pattern = ["mkdir"], decision = "prompt")',
    'prefix_rule(pattern = ["touch"], decision = "prompt")'
  ];
  const forbiddenRules = [
    'prefix_rule(pattern = ["su"], decision = "forbidden")',
    'prefix_rule(pattern = ["sudo"], decision = "forbidden")',
    'prefix_rule(pattern = ["tsu"], decision = "forbidden")',
    'prefix_rule(pattern = ["magisk"], decision = "forbidden")',
    'prefix_rule(pattern = ["ksud"], decision = "forbidden")',
    'prefix_rule(pattern = ["apd"], decision = "forbidden")',
    'prefix_rule(pattern = ["nsenter"], decision = "forbidden")',
    'prefix_rule(pattern = ["chroot"], decision = "forbidden")',
    'prefix_rule(pattern = ["mount"], decision = "forbidden")',
    'prefix_rule(pattern = ["umount"], decision = "forbidden")',
    'prefix_rule(pattern = ["dd"], decision = "forbidden")',
    'prefix_rule(pattern = ["mkfs"], decision = "forbidden")',
    'prefix_rule(pattern = ["reboot"], decision = "forbidden")',
    'prefix_rule(pattern = ["shutdown"], decision = "forbidden")',
    'prefix_rule(pattern = ["setenforce"], decision = "forbidden")',
    'prefix_rule(pattern = ["iptables"], decision = "forbidden")',
    'prefix_rule(pattern = ["nft"], decision = "forbidden")',
    'prefix_rule(pattern = ["rm", "-rf", "/"], decision = "forbidden")',
    'prefix_rule(pattern = ["rm", "-rf", "/home/thanh"], decision = "forbidden")'
  ];

  let allows = basicReadAllow;
  let prompts = promptRules;
  if (mode === 'manual') {
    allows = basicReadAllow;
    prompts = [...promptRules, ...manualExtraPrompts];
  } else if (mode === 'plan') {
    allows = [...basicReadAllow, ...standardReadAllow];
    prompts = promptRules;
  } else {
    // auto, accept-edits, bypass
    allows = [...basicReadAllow, ...standardReadAllow, ...expandedAutoAllow];
    prompts = promptRules;
  }

  return [...allows, '', ...prompts, '', ...forbiddenRules, ''].join('\n');
}

export function codexConfigArgs(configPath, options = {}) {
  let android = {};
  if (configPath && fs.existsSync(configPath)) android = JSON.parse(fs.readFileSync(configPath, 'utf8')).mcpServers?.android || {};
  const perm = codexPermissionConfig(options.mode || 'auto');
  // Credentials are inherited by name, never placed in argv or persisted configuration.
  const config = {
    'mcp_servers.android.command': android.command || 'node',
    'mcp_servers.android.args': android.args || ['/opt/turbo-android/mcp/android-mcp.mjs'],
    'mcp_servers.android.env.TURBO_ANDROID_URL': android.env?.TURBO_ANDROID_URL || 'http://127.0.0.1:8765',
    'mcp_servers.android.env_vars': ['TURBO_ANDROID_TOKEN', 'TURBO_SESSION_ID'],
    developer_instructions: SYSTEM_PROMPT_APPEND,
    sandbox_mode: perm.sandbox,
    approval_policy: perm.approvalPolicy
  };
  let servers = {};
  try { if (configPath) servers = JSON.parse(fs.readFileSync(configPath, 'utf8')).mcpServers || {}; } catch {}
  for (const [name, server] of Object.entries(servers)) {
    if (name === 'android') continue;
    for (const key of ['command', 'args', 'env', 'url']) if (server[key] !== undefined) {
      if (key === 'env') { for (const [k, v] of Object.entries(server.env)) config[`mcp_servers.${JSON.stringify(name)}.env.${JSON.stringify(k)}`] = v; }
      else config[`mcp_servers.${JSON.stringify(name)}.${key}`] = server[key];
    }
  }
  if (options.model && options.model !== 'default') {
    config.model = options.model;
  }
  if (options.effort) {
    config.model_reasoning_effort = options.effort;
  }
  if (options.autoCompact && options.autoCompact.enabled !== false && Number(options.contextWindow) > 0) {
    const pct = Number(options.autoCompact.percent) || 75;
    config.model_auto_compact_token_limit = Math.floor((pct * Number(options.contextWindow)) / 100);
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

  function effectiveMode(s) {
    return ctx.effectivePermissionMode?.(s) || s?.permissionMode || ctx.settings?.()?.permissionMode || 'auto';
  }

  function effectiveAutoCompact(s) {
    if (ctx.effectiveAutoCompact) return ctx.effectiveAutoCompact(s);
    const settings = ctx.settings?.() || {};
    const ac = s?.autoCompact ?? settings?.autoCompactByAgent?.codex ?? settings?.autoCompact ?? { enabled: true, percent: 75 };
    return { enabled: ac?.enabled !== false, percent: Number(ac?.percent) || 75 };
  }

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
    const changes = Array.isArray(p.changes) ? p.changes : (item?.changes || []);
    const input = command
      ? { command: p.command ?? item?.command ?? '', reason: p.reason }
      : { changes, ...(p.file_path || p.path ? { file_path: p.file_path || p.path } : {}), reason: p.reason, grantRoot: p.grantRoot };
    const mode = effectiveMode(s);
    const policy = evaluatePolicy(tool, input, { cwd: s.cwd, mode });
    let decision = policy.decision;
    if (decision === 'deny') {
      ctx.auditLog.append({ type: 'policy_deny', session: s.id, tool, decision: 'deny', by: 'policy', summary: policy.summary });
    } else if (mode === 'bypass' && decision === 'allow') {
      decision = 'allow';
    } else if (!command && (mode === 'accept-edits' || mode === 'auto') && decision === 'allow') {
      decision = 'allow';
    } else {
      // An explicit server escalation must be shown even when the command looks read-only.
      const resolution = await ctx.requestUserApproval(s, { tool, input, summary: summarizeToolUse(tool, input), risk: policy.risk || 'medium' });
      decision = resolution.decision;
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
      const mode = effectiveMode(s);
      const tool = `mcp__${p.serverName}__${meta.tool_name}`;
      const input = meta.tool_params || {};
      const policy = evaluatePolicy(tool, input, { cwd: s.cwd, mode });
      if (policy.decision === 'deny') {
        ctx.auditLog.append({ type: 'policy_deny', session: s.id, tool, decision: 'deny', by: 'policy', summary: policy.summary });
        decision = 'deny';
      } else if (policy.decision === 'allow') {
        decision = 'allow';
      } else {
        const resolution = await ctx.requestUserApproval(s, { tool, input, summary: summarizeToolUse(tool, input), risk: policy.risk || 'medium' });
        decision = resolution.decision;
      }
    }
    if (!st.closed) write(st, { id: msg.id, result: { action: !st.stopped && decision === 'allow' ? 'accept' : 'decline', content: {} } });
  }
  function complete(s, st, usage = {}, error) {
    if (st.finished || st.stopped) return;
    st.finished = true; st.busy = false;
    const finish = () => {
      const resultEv = {
        type: 'result',
        costUsd: 0,
        durationMs: Date.now() - st.startedAt,
        numTurns: 1,
        inputTokens: usage.inputTokens ?? usage.input_tokens ?? 0,
        outputTokens: usage.outputTokens ?? usage.output_tokens ?? 0,
        cachedInputTokens: usage.cachedInputTokens ?? usage.cached_input_tokens ?? 0,
        ...(st.contextTokens ? { contextTokens: st.contextTokens } : {}),
        ...(st.contextWindow ? { contextWindow: st.contextWindow } : {})
      };
      emit(s, resultEv);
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
    if (method === 'thread/tokenUsage/updated') {
      const last = p.tokenUsage?.last || {};
      st.usage = last;
      if (Number(p.tokenUsage?.modelContextWindow) > 0) {
        st.contextWindow = Number(p.tokenUsage.modelContextWindow);
        s.lastContextWindow = st.contextWindow;
      }
      const used = Number(
        last.totalTokens ??
        last.total_tokens ??
        (Number(last.inputTokens ?? last.input_tokens ?? 0) +
         Number(last.cachedInputTokens ?? last.cached_input_tokens ?? 0) +
         Number(last.outputTokens ?? last.output_tokens ?? 0))
      );
      if (used > 0) st.contextTokens = used;
    }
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
    const mode = effectiveMode(s);
    const ac = effectiveAutoCompact(s);
    const contextWindow = Number(s.lastContextWindow || st.contextWindow || 0);
    const cfgArgs = codexConfigArgs(ctx.adapterConfig?.('codex', s).file || ctx.mcpConfigPath, {
      mode,
      model: s.model,
      effort: s.effort,
      autoCompact: ac,
      contextWindow
    });
    const child = spawnAsThanh(findBinaryInPath('codex') || 'codex', [...cfgArgs, ...args], s, ctx.mcpToken, ctx.spawnImpl);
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
    const st = { nextId: 0, pending: new Map(), items: new Map(), stderr: '', startedAt: Date.now(), busy: true, contextWindow: s.lastContextWindow };
    states.set(s.id, st); return st;
  }
  function execTurn(s, text) {
    const st = newState(s); st.exec = true;
    emit(s, { type: 'status', state: 'running', detail: 'Codex exec dự phòng: không hỏi duyệt được; lệnh cần duyệt theo codex.rules sẽ bị từ chối.' });
    const perm = codexPermissionConfig(effectiveMode(s));
    const id = s.vendorSessionIds.codex;
    const args = id ? ['exec', 'resume', '--json', '--skip-git-repo-check', id, '-'] : ['exec', '--json', ...perm.execArgs, '--skip-git-repo-check', '-'];
    // Approval policy never prevents exec from blocking on an unavailable UI.
    const child = launch(s, st, ['-c', 'approval_policy="never"', ...args]);
    child.stdin.end(text);
  }
  function buildRespawnSig(s) {
    const mode = effectiveMode(s);
    const ac = effectiveAutoCompact(s);
    return JSON.stringify({
      mode,
      model: (s.model && s.model !== 'default') ? s.model : '',
      effort: s.effort || '',
      acEnabled: Boolean(ac.enabled),
      acPercent: Number(ac.percent) || 75
    });
  }
  async function start(s) {
    let st = states.get(s.id);
    const sig = buildRespawnSig(s);
    if (st && !st.closed && !st.stopped && st.initialized) {
      if (!st.configSig || st.configSig === sig) return st;
      st.stopped = true;
      clearPending(st);
      stopProcess(s);
    }
    st = newState(s);
    st.configSig = sig;
    launch(s, st, ['app-server']);
    await rpc(st, 'initialize', { clientInfo: { name: 'turbo_android', title: 'Turbo Android', version: '0.1.0' } });
    if (st.stopped) return st;
    write(st, { method: 'initialized', params: {} }); st.initialized = true;
    const threadId = s.vendorSessionIds.codex;
    const perm = codexPermissionConfig(effectiveMode(s));
    const model = (s.model && s.model !== 'default') ? s.model : undefined;
    const result = await rpc(st, threadId ? 'thread/resume' : 'thread/start', {
      ...(threadId ? { threadId } : {}),
      cwd: s.cwd,
      approvalPolicy: perm.approvalPolicy,
      sandbox: perm.sandbox,
      ...(model ? { model } : {}),
      developerInstructions: SYSTEM_PROMPT_APPEND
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
      const model = (s.model && s.model !== 'default') ? s.model : undefined;
      const response = await rpc(st, 'turn/start', {
        threadId: s.vendorSessionIds.codex,
        ...(model ? { model } : {}),
        ...(s.effort ? { effort: s.effort } : {}),
        input: [{ type: 'text', text, text_elements: [] }]
      });
      st.turnId = response.turn?.id;
    } catch (e) {
      const st = states.get(s.id);
      if (st?.fallback && !st.stopped) execTurn(s, text);
      else if (st) { fail(s, st, e); stopProcess(s); }
    }
  }
  async function compact(s) {
    let st = states.get(s.id);
    const prevTokens = st?.contextTokens;
    if (!st || st.closed || st.stopped || !st.initialized) {
      if (!s.vendorSessionIds?.codex) return {};
      st = await start(s);
    }
    const threadId = s.vendorSessionIds?.codex;
    if (!threadId) return {};
    await rpc(st, 'thread/compact/start', { threadId });
    const after = st.contextTokens && st.contextTokens !== prevTokens ? st.contextTokens : undefined;
    return after ? { after } : {};
  }
  function stop(s) {
    const st = states.get(s.id); if (!st) return;
    st.stopped = true;
    ctx.cancelSessionApprovals(s.id, 'Người dùng đã bấm Dừng');
    if (!st.exec && st.turnId) write(st, { id: ++st.nextId, method: 'turn/interrupt', params: { threadId: s.vendorSessionIds.codex, turnId: st.turnId } });
    clearPending(st); stopProcess(s);
  }
  return { start, resume: start, send, compact, stop, answerApproval: approval };
}
