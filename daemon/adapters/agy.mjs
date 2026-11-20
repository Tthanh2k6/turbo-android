import fs from 'node:fs';
import readline from 'node:readline';
import { spawnAsThanh, stopProcess, findBinaryInPath, SYSTEM_PROMPT_APPEND } from './base.mjs';
import { evaluatePolicy, summarizeToolUse, oneLine, normalizeToolName } from '../agent-policy.mjs';

export const LOGIN_ERROR = 'Antigravity chưa đăng nhập, mở terminal chạy `agy` bằng user thanh để đăng nhập rồi thử lại.';
export const DEFAULT_AGY_MODEL = 'gemini-4-argon-medium';
export const AGY_EFFORTS = ['low', 'medium', 'high', 'xhigh'];
export const DEFAULT_AGY_MODELS = [
  'gemini-4-argon-medium',
  'gemini-4-argon-high',
  'gemini-4-argon-low',
  'gemini-4-neon-high',
  'gemini-4-neon-xhigh',
  'gemini-4-neon-medium',
  'gemini-4-neon-low',
  'gemini-4-carbon-medium',
  'gemini-4-carbon-high',
  'gemini-4-carbon-low',
  'gemini-4-hydrogen-high',
  'gemini-4-hydrogen-xhigh',
  'gemini-4-hydrogen-medium',
  'gemini-4-hydrogen-low',
  'gemini-pro-orchestrator-argon',
  'gemini-pro-orchestrator-neon',
  'gemini-pro-orchestrator',
  'gemini-3.8-flash-high',
  'gemini-3.8-flash-medium',
  'gemini-3.8-flash-low',
  'claude-opus-5-5-high',
  'claude-opus-5-5-medium',
  'claude-opus-5-5-low',
  'claude-sonnet-5-5-high',
  'claude-sonnet-5-5-medium',
  'claude-sonnet-5-5-low',
  'gpt-oss-120b-medium'
];

const AGY_BASE_METADATA = {
  'gemini-4-argon': { label: 'Gemini 4 Argon (Khuyên dùng)', defaultEffort: 'medium', isDefault: true },
  'gemini-4-neon': { label: 'Gemini 4 Neon', defaultEffort: 'high', isDefault: false },
  'gemini-4-carbon': { label: 'Gemini 4 Carbon (3D / Suy luận sâu)', defaultEffort: 'medium', isDefault: false },
  'gemini-4-hydrogen': { label: 'Gemini 4 Hydrogen (Nhanh)', defaultEffort: 'medium', isDefault: false },
  'gemini-pro-orchestrator-argon': { label: 'Gemini Pro Orchestrator (Argon)', defaultEffort: '', isDefault: false },
  'gemini-pro-orchestrator-neon': { label: 'Gemini Pro Orchestrator (Neon)', defaultEffort: '', isDefault: false },
  'gemini-pro-orchestrator': { label: 'Gemini Pro Orchestrator', defaultEffort: '', isDefault: false },
  'gemini-3.8-flash': { label: 'Gemini 3.8 Flash', defaultEffort: 'medium', isDefault: false },
  'claude-opus-5-5': { label: 'Claude Opus 5.5 (qua Agy)', defaultEffort: 'high', isDefault: false },
  'claude-sonnet-5-5': { label: 'Claude Sonnet 5.5 (qua Agy)', defaultEffort: 'medium', isDefault: false },
  'gpt-oss-120b': { label: 'GPT-OSS 120B (qua Agy)', defaultEffort: 'medium', isDefault: false }
};

export function agyModeForPermissionMode(mode = 'auto') {
  return 'default';
}

export function splitAgyModelId(modelId) {
  const raw = String(modelId || '').trim();
  const m = raw.match(/^(.*)-(low|medium|high|xhigh)$/);
  if (m && m[1]) {
    return { baseId: m[1], effort: m[2] };
  }
  return { baseId: raw, effort: '' };
}

export function groupAgyModels(availableModels = DEFAULT_AGY_MODELS, configOptions = null) {
  const items = [];
  if (Array.isArray(availableModels)) items.push(...availableModels);
  if (Array.isArray(configOptions)) {
    for (const optGroup of configOptions) {
      if (Array.isArray(optGroup?.options)) items.push(...optGroup.options);
    }
  }
  const map = new Map();
  for (const item of items) {
    const rawId = typeof item === 'string'
      ? item.trim()
      : String(item?.modelId || item?.value || item?.id || '').trim();
    if (!rawId) continue;
    const rawName = typeof item === 'object' && item
      ? String(item.name || item.label || '').trim()
      : '';
    const { baseId, effort } = splitAgyModelId(rawId);
    let entry = map.get(baseId);
    if (!entry) {
      entry = { baseId, effortsSet: new Set(), rawLabel: '' };
      map.set(baseId, entry);
    }
    if (effort) entry.effortsSet.add(effort);
    if (rawName && !entry.rawLabel) {
      entry.rawLabel = rawName.replace(/\s*\((?:low|medium|high|xhigh)\)\s*$/i, '').trim();
    }
  }

  const baseOrder = Object.keys(AGY_BASE_METADATA);
  const keys = [...map.keys()].sort((a, b) => {
    const ia = baseOrder.indexOf(a);
    const ib = baseOrder.indexOf(b);
    if (ia !== -1 && ib !== -1) return ia - ib;
    if (ia !== -1) return -1;
    if (ib !== -1) return 1;
    return 0;
  });

  return keys.map((baseId) => {
    const entry = map.get(baseId);
    const meta = AGY_BASE_METADATA[baseId];
    const efforts = AGY_EFFORTS.filter((e) => entry.effortsSet.has(e));
    let defaultEffort = '';
    if (efforts.length > 0) {
      if (meta?.defaultEffort && efforts.includes(meta.defaultEffort)) {
        defaultEffort = meta.defaultEffort;
      } else if (efforts.includes('medium')) {
        defaultEffort = 'medium';
      } else if (efforts.includes('high')) {
        defaultEffort = 'high';
      } else {
        defaultEffort = efforts[0];
      }
    }
    return {
      id: baseId,
      label: meta?.label || entry.rawLabel || baseId,
      efforts,
      defaultEffort,
      isDefault: baseId === 'gemini-4-argon'
    };
  });
}

const MODELS_CACHE_TTL_MS = 10 * 60 * 1000;
let cachedModels = null;
let cachedRawEntries = null;
let cachedConfigOptions = null;
let cachedModelsAt = 0;

export function setCachedAgyModels(availableModels, configOptions = null) {
  if (!Array.isArray(availableModels) || !availableModels.length) return;
  const ids = availableModels
    .map((m) => (typeof m === 'string' ? m : m?.modelId || m?.value || m?.id))
    .filter((id) => typeof id === 'string' && id.trim());
  if (!ids.length) return;
  const ordered = [DEFAULT_AGY_MODEL, ...ids.filter((id) => id !== DEFAULT_AGY_MODEL)];
  cachedModels = ordered;
  cachedRawEntries = availableModels;
  cachedConfigOptions = configOptions;
  cachedModelsAt = Date.now();
}

export function getCachedAgyModels() {
  if (cachedModels && Date.now() - cachedModelsAt < MODELS_CACHE_TTL_MS) {
    return [...cachedModels];
  }
  return [...DEFAULT_AGY_MODELS];
}

export function getGroupedAgyModels() {
  if (cachedModels && Date.now() - cachedModelsAt < MODELS_CACHE_TTL_MS) {
    return groupAgyModels(cachedRawEntries || cachedModels, cachedConfigOptions);
  }
  return groupAgyModels(DEFAULT_AGY_MODELS);
}

export function resolveAgyModelId(model, effort = '') {
  const rawModel = String(model || '').trim();
  const eff = String(effort || '').trim();
  if (!rawModel || rawModel === 'default') {
    return eff ? `gemini-4-argon-${eff}` : DEFAULT_AGY_MODEL;
  }
  const { baseId, effort: suffixEffort } = splitAgyModelId(rawModel);
  const grouped = getGroupedAgyModels();
  const found = grouped.find((g) => g.id === baseId);
  if (found) {
    if (found.efforts.length === 0) return found.id;
    const chosenEffort = eff || suffixEffort || found.defaultEffort || found.efforts[0];
    return chosenEffort ? `${found.id}-${chosenEffort}` : found.id;
  }
  if (eff) {
    return `${baseId}-${eff}`;
  }
  return rawModel;
}

export function agySupportsCompact(s) {
  if (!Array.isArray(s?.availableCommands)) return false;
  return s.availableCommands.some((cmd) => {
    const name = typeof cmd === 'string' ? cmd : (cmd?.name || cmd?.id || cmd?.command || '');
    return String(name).replace(/^\//, '').toLowerCase() === 'compact';
  });
}

export function resetCachedAgyModels() {
  cachedModels = null;
  cachedRawEntries = null;
  cachedConfigOptions = null;
  cachedModelsAt = 0;
}

export function agyMcpServers(session, ctx = {}) {
  const cfg = ctx.adapterConfig?.('agy', session);
  let servers = cfg?.servers;
  if (!servers || typeof servers !== 'object') {
    servers = {};
    const cfgPath = cfg?.file || ctx.mcpConfigPath;
    if (cfgPath && fs.existsSync(cfgPath)) {
      try { servers = JSON.parse(fs.readFileSync(cfgPath, 'utf8')).mcpServers || {}; } catch {}
    }
  }
  const androidCfg = servers.android || {};
  const merged = {
    ...servers,
    android: {
      command: androidCfg.command || 'node',
      args: Array.isArray(androidCfg.args) ? androidCfg.args : ['/opt/turbo-android/mcp/android-mcp.mjs'],
      env: {
        TURBO_ANDROID_URL: 'http://127.0.0.1:8765',
        ...(androidCfg.env || {}),
        ...(ctx.mcpToken ? { TURBO_ANDROID_TOKEN: ctx.mcpToken } : {}),
        ...(session?.id ? { TURBO_SESSION_ID: session.id } : {})
      }
    }
  };
  const list = [];
  for (const [name, srv] of Object.entries(merged)) {
    if (!srv || typeof srv !== 'object') continue;
    if (srv.command) {
      list.push({
        name,
        command: String(srv.command),
        args: Array.isArray(srv.args) ? srv.args.map(String) : [],
        env: Object.entries(srv.env || {}).map(([k, v]) => ({ name: String(k), value: String(v ?? '') }))
      });
    } else if (srv.url) {
      list.push({
        name,
        url: String(srv.url),
        env: Object.entries(srv.env || {}).map(([k, v]) => ({ name: String(k), value: String(v ?? '') }))
      });
    }
  }
  return list;
}

export function normalizeAgyToolCall(tc = {}) {
  const rawArgs = (tc.args && typeof tc.args === 'object' ? tc.args : null)
    || (tc.rawInput && typeof tc.rawInput === 'object' ? tc.rawInput : null)
    || (tc.input && typeof tc.input === 'object' ? tc.input : null)
    || {};
  const rawName = normalizeToolName(tc.name || tc.tool || tc.title || '');
  if (/^mcp_/.test(rawName)) return { tool: rawName, rawName, input: rawArgs };
  const kind = String(tc.kind || '').toLowerCase();
  const locPath = Array.isArray(tc.locations) && tc.locations[0]?.path ? String(tc.locations[0].path) : '';
  const targetPath = String(rawArgs.file_path ?? rawArgs.Path ?? rawArgs.path ?? rawArgs.TargetFile ?? locPath ?? '');
  const command = String(rawArgs.command ?? rawArgs.CommandLine ?? rawArgs.cmd ?? '');

  if (rawName === 'write_file' || rawName === 'Write') {
    return { tool: 'Write', rawName: rawName || 'Write', input: { ...rawArgs, ...(targetPath ? { file_path: targetPath } : {}) } };
  }
  if (['edit_file', 'replace_file_content', 'multi_replace_file_content', 'Edit', 'MultiEdit'].includes(rawName) || kind === 'edit') {
    return { tool: 'Edit', rawName: rawName || 'Edit', input: { ...rawArgs, ...(targetPath ? { file_path: targetPath } : {}) } };
  }
  if (['read_file', 'view_file_outline', 'view_code_item', 'Read'].includes(rawName) || kind === 'read') {
    return { tool: 'Read', rawName: rawName || 'Read', input: { ...rawArgs, ...(targetPath ? { file_path: targetPath } : {}) } };
  }
  if (rawName === 'list_dir' || rawName === 'LS') {
    return { tool: 'LS', rawName: rawName || 'LS', input: { ...rawArgs, ...(targetPath ? { path: targetPath } : {}) } };
  }
  if (rawName === 'find_by_name' || rawName === 'Glob') {
    return { tool: 'Glob', rawName: rawName || 'Glob', input: { ...rawArgs, pattern: rawArgs.pattern ?? rawArgs.Pattern ?? '' } };
  }
  if (rawName === 'grep_search' || rawName === 'Grep') {
    return { tool: 'Grep', rawName: rawName || 'Grep', input: { ...rawArgs, pattern: rawArgs.pattern ?? rawArgs.Query ?? '' } };
  }
  if (rawName === 'search_web' || rawName === 'WebSearch') {
    return { tool: 'WebSearch', rawName: rawName || 'WebSearch', input: { ...rawArgs, query: rawArgs.query ?? '' } };
  }
  if (rawName === 'read_url_content' || rawName === 'WebFetch') {
    return { tool: 'WebFetch', rawName: rawName || 'WebFetch', input: { ...rawArgs, url: rawArgs.url ?? rawArgs.Url ?? '' } };
  }
  if (['run_command', 'bash', 'Bash'].includes(rawName) || kind === 'execute' || kind === 'command' || command) {
    return { tool: 'Bash', rawName: rawName || 'Bash', input: { ...rawArgs, command } };
  }
  if (rawName === 'call_mcp_tool' && rawArgs.ServerName && rawArgs.ToolName) {
    const mcpTool = `mcp__${rawArgs.ServerName}__${rawArgs.ToolName}`;
    const mcpArgs = (rawArgs.Arguments && typeof rawArgs.Arguments === 'object') ? rawArgs.Arguments : {};
    return { tool: mcpTool, rawName: mcpTool, input: mcpArgs };
  }
  return { tool: rawName || 'tool', rawName: rawName || 'tool', input: rawArgs };
}

function pickPermissionOption(options = [], allow = false) {
  const list = Array.isArray(options) ? options : [];
  if (allow) {
    const chosen = list.find((o) => o?.kind === 'allow_once')
      || list.find((o) => o?.kind === 'allow_always')
      || list.find((o) => String(o?.kind || '').startsWith('allow'))
      || list[0];
    return chosen?.optionId || 'allow_once';
  }
  const chosen = list.find((o) => o?.kind === 'reject_once')
    || list.find((o) => o?.kind === 'reject_always')
    || list.find((o) => String(o?.kind || '').startsWith('reject'))
    || list[list.length - 1];
  return chosen?.optionId || 'reject_once';
}

function extractToolUpdateOutput(u = {}) {
  let hasImage = false;
  const textParts = [];
  if (Array.isArray(u.content)) {
    for (const part of u.content) {
      if (!part || typeof part !== 'object') continue;
      if (part.type === 'image' || part.content?.type === 'image') hasImage = true;
      if (typeof part.text === 'string') textParts.push(part.text);
      else if (typeof part.content?.text === 'string') textParts.push(part.content.text);
      else if (part.type === 'diff' && part.path) textParts.push(`${part.path}: ${String(part.newText ?? '').slice(0, 200)}`);
    }
  } else if (typeof u.content === 'string') {
    textParts.push(u.content);
  }
  if (!textParts.length) {
    if (typeof u.text === 'string') textParts.push(u.text);
    else if (typeof u.output === 'string') textParts.push(u.output);
    else if (typeof u.error === 'string') textParts.push(u.error);
    else if (typeof u.error?.message === 'string') textParts.push(u.error.message);
    else if (u.rawOutput && typeof u.rawOutput === 'object' && Object.keys(u.rawOutput).length > 0) textParts.push(JSON.stringify(u.rawOutput));
    else if (typeof u.title === 'string') textParts.push(u.title);
  }
  return { text: textParts.join('\n').slice(0, 500), hasImage };
}

export function createAgyAdapter(ctx) {
  const states = new Map();
  const emit = ctx.emitEvent;

  function effectiveMode(s) {
    return ctx.effectivePermissionMode?.(s) || s?.permissionMode || ctx.settings?.()?.permissionMode || 'auto';
  }

  function remember(s, id) {
    if (!id || s.vendorSessionIds.agy === id) return;
    s.vendorSessionIds.agy = id;
    ctx.saveSessionMeta(s);
  }

  function fail(s, st, error) {
    if (st.failed || st.stopped) return;
    st.failed = true;
    st.busy = false;
    emit(s, { type: 'error', message: error?.message || String(error) });
    emit(s, { type: 'status', state: 'error', detail: 'Antigravity gặp lỗi' });
    ctx.cancelSessionApprovals(s.id, 'Antigravity gặp lỗi');
    stopProcess(s);
  }

  function write(st, data) {
    if (st.child?.stdin && !st.child.stdin.destroyed) {
      st.child.stdin.write(JSON.stringify({ jsonrpc: '2.0', ...data }) + '\n');
    }
  }

  function rpc(st, method, params, timeoutMs = 30000) {
    return new Promise((resolve, reject) => {
      const id = ++st.nextId;
      const timer = timeoutMs > 0
        ? setTimeout(() => {
            st.pending.delete(id);
            reject(new Error(`Antigravity không trả lời ${method}`));
          }, timeoutMs)
        : null;
      timer?.unref?.();
      st.pending.set(id, { resolve, reject, timer });
      write(st, { id, method, params });
    });
  }

  function clearPending(st) {
    for (const p of st.pending.values()) {
      if (p.timer) clearTimeout(p.timer);
      p.reject(new Error('Antigravity đã dừng'));
    }
    st.pending.clear();
  }

  async function handlePermissionRequest(s, st, msg) {
    const p = msg.params || {};
    const rawTc = { ...(st.toolCalls.get(p.toolCall?.toolCallId) || {}), ...(p.toolCall || {}) };
    if (rawTc.toolCallId) st.toolCalls.set(rawTc.toolCallId, rawTc);
    const info = normalizeAgyToolCall(rawTc);
    ctx.beforeFileEdit?.(s, { toolUseId: String(rawTc.toolCallId || ''), tool: info.tool, input: info.input });
    const mode = effectiveMode(s);
    const policy = evaluatePolicy(info.tool, info.input, { cwd: s.cwd, mode });

    if (policy.decision === 'allow' || (mode === 'bypass' && policy.decision !== 'deny')) {
      ctx.markRecentlyApproved?.(s.id, info.tool, info.input);
      if (!st.closed) {
        write(st, {
          id: msg.id,
          result: { outcome: { outcome: 'selected', optionId: pickPermissionOption(p.options, true) } }
        });
      }
      return;
    }

    if (policy.decision === 'deny') {
      if (policy.denyZone) {
        ctx.auditLog.append({
          type: 'deny_zone_blocked',
          session: s.id,
          tool: info.tool,
          decision: 'deny',
          by: 'policy',
          summary: policy.reason || policy.summary,
          args: info.input
        });
      }
      ctx.auditLog.append({
        type: 'policy_deny',
        session: s.id,
        tool: info.tool,
        decision: 'deny',
        by: 'policy',
        summary: policy.summary,
        args: info.input
      });
      if (!st.closed) {
        write(st, {
          id: msg.id,
          result: { outcome: { outcome: 'selected', optionId: pickPermissionOption(p.options, false) } }
        });
      }
      return;
    }

    const resolution = await ctx.requestUserApproval(s, {
      tool: info.tool,
      input: info.input,
      summary: policy.summary,
      risk: policy.risk || 'medium'
    });

    if (st.closed) return;
    if (st.stopped) {
      write(st, { id: msg.id, result: { outcome: { outcome: 'cancelled' } } });
      return;
    }
    const allow = resolution.decision === 'allow';
    write(st, {
      id: msg.id,
      result: { outcome: { outcome: 'selected', optionId: pickPermissionOption(p.options, allow) } }
    });
  }

  function handleSessionUpdate(s, st, params = {}) {
    const u = params.update || params;
    const kind = u.sessionUpdate || u.type;
    if (!kind) return;

    if (kind === 'agent_message_chunk') {
      const chunkText = typeof u.content?.text === 'string'
        ? u.content.text
        : (typeof u.text === 'string' ? u.text : '');
      if (chunkText) {
        st.turnText += chunkText;
        emit(s, { type: 'assistant_text', text: chunkText, partial: true });
      }
      return;
    }

    if (kind === 'agent_thought_chunk') {
      const thought = typeof u.content?.text === 'string'
        ? u.content.text
        : (typeof u.text === 'string' ? u.text : '');
      const lineText = oneLine(thought, 120);
      if (lineText) {
        emit(s, { type: 'status', state: 'running', detail: `Đang suy nghĩ: ${lineText}` });
      }
      return;
    }

    if (kind === 'tool_call') {
      const id = String(u.toolCallId || '');
      const merged = { ...(st.toolCalls.get(id) || {}), ...u };
      if (id) st.toolCalls.set(id, merged);
      const info = normalizeAgyToolCall(merged);
      if (!id || !st.emittedToolUses.has(id)) {
        if (id) st.emittedToolUses.add(id);
        emit(s, {
          type: 'tool_use',
          toolUseId: id,
          tool: info.tool,
          input: info.input,
          summary: summarizeToolUse(info.tool, info.input)
        });
        ctx.beforeFileEdit?.(s, { toolUseId: id, tool: info.tool, input: info.input });
      }
      return;
    }

    if (kind === 'tool_call_update') {
      const id = String(u.toolCallId || '');
      const merged = { ...(st.toolCalls.get(id) || {}), ...u };
      if (id) st.toolCalls.set(id, merged);
      const info = normalizeAgyToolCall(merged);
      if (id && !st.emittedToolUses.has(id)) {
        st.emittedToolUses.add(id);
        emit(s, {
          type: 'tool_use',
          toolUseId: id,
          tool: info.tool,
          input: info.input,
          summary: summarizeToolUse(info.tool, info.input)
        });
        ctx.beforeFileEdit?.(s, { toolUseId: id, tool: info.tool, input: info.input });
      }
      const status = String(u.status || 'completed').toLowerCase();
      if (status === 'in_progress' || status === 'pending') return;
      if (id && st.emittedToolResults.has(id)) return;
      if (id) st.emittedToolResults.add(id);

      const ok = !u.error && !['failed', 'error', 'cancelled', 'rejected', 'declined'].includes(status);
      const { text, hasImage } = extractToolUpdateOutput(merged);
      emit(s, { type: 'tool_result', toolUseId: id, ok, text, hasImage });
      if (ok) {
        const fc = ctx.afterFileEdit?.(s, { toolUseId: id, ok });
        if (fc) st.pendingFileChange = fc;
      }
      if (!info.tool.startsWith('mcp__android__')) {
        ctx.auditLog.append({
          type: 'tool_executed',
          session: s.id,
          tool: info.tool,
          summary: summarizeToolUse(info.tool, info.input),
          decision: ok ? 'allow' : 'error',
          by: 'agent'
        });
      }
      return;
    }

    if (kind === 'usage_update') {
      if (typeof u.used === 'number') st.contextUsed = u.used;
      if (typeof u.size === 'number') st.contextSize = u.size;
      return;
    }

    if (kind === 'session_info_update') {
      if (typeof u.title === 'string' && u.title.trim()) {
        s.agyTitle = u.title.trim();
      }
      return;
    }

    if (kind === 'available_commands_update') {
      if (Array.isArray(u.availableCommands)) {
        s.availableCommands = u.availableCommands;
      }
    }
  }

  function handleLine(s, st, raw) {
    if (st.stopped || st.closed) return;
    let msg;
    try { msg = JSON.parse(raw); } catch { return; }
    if (!msg || typeof msg !== 'object' || Array.isArray(msg)) return;

    if (!msg.method && msg.id !== undefined && st.pending.has(msg.id)) {
      const pending = st.pending.get(msg.id);
      st.pending.delete(msg.id);
      if (pending.timer) clearTimeout(pending.timer);
      if (msg.error) {
        const err = new Error(msg.error.message || 'Antigravity RPC thất bại');
        err.code = msg.error.code;
        pending.reject(err);
      } else {
        pending.resolve(msg.result);
      }
      return;
    }

    const method = msg.method || msg.type;
    if (msg.method && msg.id !== undefined) {
      if (method === 'session/request_permission') {
        handlePermissionRequest(s, st, msg).catch((e) => fail(s, st, e));
      } else {
        write(st, { id: msg.id, error: { code: -32601, message: `Unsupported request: ${method}` } });
      }
      return;
    }

    if (method === 'session/update') {
      handleSessionUpdate(s, st, msg.params || {});
    }
  }

  function launch(s, st) {
    const child = spawnAsThanh(findBinaryInPath('agy') || 'agy', ['acp'], s, ctx.mcpToken, ctx.spawnImpl);
    st.child = child;
    s.proc = child;
    readline.createInterface({ input: child.stdout, crlfDelay: Infinity }).on('line', (raw) => handleLine(s, st, raw));
    child.stdin.on('error', (e) => fail(s, st, e));
    child.stderr.on('data', (chunk) => { st.stderr = (st.stderr + chunk.toString('utf8')).slice(-8192); });
    child.on('error', (e) => { fail(s, st, e); clearPending(st); });
    child.on('close', (code) => {
      st.closed = true;
      clearPending(st);
      if (s.proc === child) s.proc = null;
      clearTimeout(s.stopTimer);
      s.stopTimer = null;
      ctx.cancelSessionApprovals(s.id, 'Tiến trình Antigravity đã kết thúc');
      if (st.stopped) {
        emit(s, { type: 'status', state: 'idle', detail: 'Đã dừng' });
      } else if (!st.finished && !st.failed) {
        fail(s, st, new Error(st.stderr.trim().slice(-400) || `Antigravity thoát trước khi hoàn tất (mã ${code})`));
      }
    });
    return child;
  }

  function newState(s) {
    const st = {
      nextId: 0,
      pending: new Map(),
      toolCalls: new Map(),
      emittedToolUses: new Set(),
      emittedToolResults: new Set(),
      stderr: '',
      turnText: '',
      startedAt: Date.now(),
      busy: true,
      finished: false,
      failed: false,
      stopped: false,
      closed: false,
      initialized: false,
      canAppendSystemPrompt: false,
      systemPromptSent: false,
      currentModel: null,
      currentMode: 'default',
      contextUsed: undefined,
      contextSize: undefined
    };
    states.set(s.id, st);
    return st;
  }

  async function applyModelAndMode(s, st) {
    const sessionId = s.vendorSessionIds.agy;
    if (!sessionId) return;
    const tasks = [];
    const targetModel = ((s.model && s.model !== 'default') || s.effort)
      ? resolveAgyModelId(s.model, s.effort)
      : '';
    if (targetModel && targetModel !== st.currentModel) {
      st.currentModel = targetModel;
      tasks.push(
        rpc(st, 'session/set_model', { sessionId, modelId: targetModel }).catch(() => {
          // Fall back gracefully if agy answers method-not-found
        })
      );
    }
    const targetMode = agyModeForPermissionMode(effectiveMode(s));
    if (targetMode && targetMode !== st.currentMode) {
      st.currentMode = targetMode;
      tasks.push(
        rpc(st, 'session/set_mode', { sessionId, modeId: targetMode }).catch(() => {
          // Fall back gracefully if agy answers method-not-found
        })
      );
    }
    if (tasks.length) await Promise.all(tasks);
  }

  async function applyLiveConfig(s) {
    const st = states.get(s.id);
    if (!st || st.closed || st.stopped || !st.initialized) return;
    await applyModelAndMode(s, st);
  }

  async function compact(s) {
    if (!agySupportsCompact(s)) {
      return { skipped: true };
    }
    let st = states.get(s.id);
    if (!st || st.closed || st.stopped || !st.initialized) {
      st = await start(s);
    }
    if (st.stopped || !s.vendorSessionIds?.agy) return { skipped: true };
    const prevUsed = st.contextUsed;
    await rpc(st, 'session/prompt', {
      sessionId: s.vendorSessionIds.agy,
      prompt: [{ type: 'text', text: '/compact' }]
    }, 0);
    const after = typeof st.contextUsed === 'number' && st.contextUsed !== prevUsed
      ? st.contextUsed
      : st.contextUsed;
    return typeof after === 'number' ? { after } : {};
  }

  async function start(s) {
    const browserMcpSig = ctx.browserMcpSig?.() || '';
    let st = states.get(s.id);
    if (st && !st.closed && !st.stopped && st.initialized) {
      if ((st.browserMcpSig || '') === browserMcpSig) return st;
      st.stopped = true;
      clearPending(st);
      stopProcess(s);
    }
    st = newState(s);
    st.browserMcpSig = browserMcpSig;
    const mcpServers = agyMcpServers(s, ctx);
    launch(s, st);

    const initRes = await rpc(st, 'initialize', {
      protocolVersion: 1,
      clientCapabilities: {
        fs: { readTextFile: false, writeTextFile: false },
        terminal: false
      }
    });
    if (st.stopped) return st;

    const caps = initRes?.agentCapabilities || {};
    st.canAppendSystemPrompt = Boolean(
      caps?._meta?.antigravity?.systemPrompt?.append || caps?.systemPrompt?.append
    );
    const sysMeta = st.canAppendSystemPrompt
      ? { _meta: { antigravity: { systemPrompt: { append: SYSTEM_PROMPT_APPEND } } } }
      : {};
    if (st.canAppendSystemPrompt) st.systemPromptSent = true;

    const existingId = s.vendorSessionIds.agy;
    const canLoad = Boolean(caps.loadSession || caps.load_session || caps.sessionCapabilities?.load || caps.session_capabilities?.load);
    const canResume = Boolean(caps.sessionCapabilities?.resume || caps.session_capabilities?.resume);

    let sessionRes = null;
    if (existingId && (canLoad || canResume)) {
      const method = canLoad ? 'session/load' : 'session/resume';
      try {
        sessionRes = await rpc(st, method, { sessionId: existingId, cwd: s.cwd, mcpServers, ...sysMeta });
      } catch {
        sessionRes = null;
      }
    }
    if (!sessionRes) {
      sessionRes = await rpc(st, 'session/new', { cwd: s.cwd, mcpServers, ...sysMeta });
    }

    const sessionId = sessionRes?.sessionId || existingId;
    remember(s, sessionId);
    if (sessionRes?.models?.availableModels) {
      setCachedAgyModels(sessionRes.models.availableModels, sessionRes.configOptions);
    }
    st.currentModel = sessionRes?.models?.currentModelId || null;
    st.currentMode = sessionRes?.modes?.currentModeId || 'default';
    st.initialized = true;
    return st;
  }

  async function send(s, text, images) {
    if (!ctx.isLoggedIn('agy')) {
      emit(s, { type: 'error', message: LOGIN_ERROR });
      emit(s, { type: 'status', state: 'error', detail: 'Antigravity chưa đăng nhập' });
      return;
    }
    try {
      let st = states.get(s.id);
      if (st?.busy && !st.closed && !st.stopped && !st.finished && st.initialized) return;
      st = await start(s);
      if (st.stopped) return;

      st.busy = true;
      st.finished = false;
      st.failed = false;
      st.startedAt = Date.now();
      st.turnText = '';
      st.toolCalls.clear();
      st.emittedToolUses.clear();
      st.emittedToolResults.clear();

      await applyModelAndMode(s, st);
      if (st.stopped) return;

      let promptText = String(text ?? '');
      if (!st.systemPromptSent) {
        promptText = `${SYSTEM_PROMPT_APPEND}\n\n${promptText}`;
        st.systemPromptSent = true;
      }
      const prompt = [{ type: 'text', text: promptText }];
      if (Array.isArray(images)) {
        for (const img of images) {
          if (img?.data) prompt.push({ type: 'image', mimeType: img.mimeType || 'image/png', data: img.data });
        }
      }

      const response = await rpc(st, 'session/prompt', {
        sessionId: s.vendorSessionIds.agy,
        prompt
      }, 0);
      if (st.pendingFileChange) await st.pendingFileChange;
      if (st.stopped || st.failed) return;

      st.finished = true;
      st.busy = false;
      const fullText = st.turnText || (typeof response?.text === 'string' ? response.text : '');
      if (fullText) {
        emit(s, { type: 'assistant_text', text: fullText, partial: false });
      }
      const usage = response?.usage || {};
      const hasContext = st.contextUsed !== undefined || st.contextSize !== undefined;
      emit(s, {
        type: 'result',
        costUsd: 0,
        durationMs: Math.max(0, Date.now() - st.startedAt),
        numTurns: 1,
        inputTokens: Number(usage.inputTokens ?? usage.input_tokens ?? 0),
        outputTokens: Number(usage.outputTokens ?? usage.output_tokens ?? 0),
        ...(usage.cachedReadTokens !== undefined ? { cachedInputTokens: Number(usage.cachedReadTokens) } : {}),
        ...(hasContext ? { contextTokens: Number(st.contextUsed ?? 0), contextWindow: Number(st.contextSize ?? 0) } : {})
      });
      emit(s, { type: 'status', state: 'idle', detail: 'Hoàn tất' });
      ctx.cancelSessionApprovals(s.id, 'Lượt Antigravity đã kết thúc');
    } catch (e) {
      const st = states.get(s.id);
      if (st && !st.stopped) {
        fail(s, st, e);
      }
    }
  }

  function stop(s) {
    const st = states.get(s.id);
    if (!st) {
      stopProcess(s);
      return;
    }
    st.stopped = true;
    st.busy = false;
    ctx.cancelSessionApprovals(s.id, 'Người dùng đã bấm Dừng');
    clearPending(st);
    if (s.vendorSessionIds?.agy && !st.closed) {
      // Let agy end the turn on its own (it keeps the session on disk), then make sure it is gone.
      write(st, { method: 'session/cancel', params: { sessionId: s.vendorSessionIds.agy } });
      const proc = s.proc;
      const t = setTimeout(() => { if (s.proc === proc) stopProcess(s); }, 1500);
      t.unref?.();
      return;
    }
    stopProcess(s);
  }

  function forget(s) {
    stop(s);
    states.delete(s.id);
  }

  return { start, resume: start, send, compact, applyLiveConfig, stop, forget, answerApproval: handlePermissionRequest };
}
