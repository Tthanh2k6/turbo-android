import http from 'node:http';
import crypto from 'node:crypto';
import readline from 'node:readline';
import { spawnAsThanh, sessionMcpToken, stopProcess, findBinaryInPath, SYSTEM_PROMPT_APPEND, emitTodosIfChanged } from './base.mjs';
import { evaluatePolicy, summarizeToolUse, normalizeToolName as canonicalToolName } from '../agent-policy.mjs';

export const FREE_MODEL = 'deepseek-v4.1-flash-free';
export const LOGIN_ERROR =
  'OpenCode chưa đăng nhập, mở terminal chạy `opencode auth` bằng user thanh rồi thử lại.';
export const DEFAULT_OPENCODE_PORT = 4096;
export const DEFAULT_OPENCODE_IDLE_MS = 15 * 60 * 1000;
export const OPENCODE_EFFORTS = ['minimal', 'low', 'medium', 'high', 'max'];

export function opencodePermissionConfig(mode = 'auto') {
  return { '*': 'ask', edit: 'ask', bash: 'ask' };
}

export function opencodeAgentForPermissionMode(mode = 'auto') {
  return mode === 'plan' ? 'plan' : undefined;
}

export function opencodePermissionRuleset(mode = 'auto') {
  const cfg = opencodePermissionConfig(mode);
  return [
    { permission: '*', pattern: '*', action: 'ask' },
    { permission: 'edit', pattern: '*', action: cfg.edit },
    { permission: 'bash', pattern: '*', action: cfg.bash }
  ];
}

export function parseOpenCodeModelsOutput(output = '') {
  const ids = String(output || '')
    .split('\n')
    .map((s) => s.trim())
    .filter((s) => s.includes('/'));
  const list = ids.length ? ids : [`opencode/${FREE_MODEL}`];
  const seen = new Set();
  const models = [];
  for (const id of list) {
    if (seen.has(id)) continue;
    seen.add(id);
    models.push({
      id,
      label: id,
      efforts: [...OPENCODE_EFFORTS],
      defaultEffort: '',
      isDefault: models.length === 0
    });
  }
  return models;
}

function normalizeToolName(raw) {
  const name = canonicalToolName(raw).trim();
  const lower = name.toLowerCase();
  if (lower === 'bash' || lower === 'shell' || lower === 'command') return 'Bash';
  if (lower === 'edit' || lower === 'patch' || lower === 'multiedit') return 'Edit';
  if (lower === 'write') return 'Write';
  if (lower === 'read') return 'Read';
  if (lower === 'glob') return 'Glob';
  if (lower === 'grep') return 'Grep';
  if (lower === 'ls' || lower === 'list') return 'LS';
  if (lower === 'webfetch') return 'WebFetch';
  if (lower === 'websearch') return 'WebSearch';
  return name || 'tool';
}

function mapPermissionToPolicyInput(props) {
  const perm = props.permission && typeof props.permission === 'object' ? props.permission : props;
  const permId = String(perm.id || props.id || props.permissionID || props.permissionId || '');
  const rawType = String((typeof props.permission === 'string' ? props.permission : '') || perm.type || perm.tool || props.type || props.tool || '');
  const metadata =
    (perm.metadata && typeof perm.metadata === 'object' ? perm.metadata : null) ||
    (props.metadata && typeof props.metadata === 'object' ? props.metadata : null) ||
    (perm.input && typeof perm.input === 'object' ? perm.input : null) ||
    (props.input && typeof props.input === 'object' ? props.input : null) ||
    {};
  const pattern = perm.patterns ?? props.patterns ?? perm.pattern ?? props.pattern;
  const patternStr = Array.isArray(pattern) ? pattern.join(' ') : String(pattern ?? '');
  const tool = normalizeToolName(rawType || (metadata.command ? 'Bash' : metadata.file_path || metadata.filePath || metadata.path ? 'Edit' : 'tool'));

  if (tool === 'Bash') {
    const command = String(metadata.command ?? (patternStr || perm.title || props.title || ''));
    return { permId, tool, input: { ...metadata, command } };
  }

  if (tool === 'Edit' || tool === 'Write') {
    const filePath = String(
      metadata.file_path ??
        metadata.filePath ??
        metadata.path ??
        (Array.isArray(pattern) ? pattern[0] : pattern) ??
        ''
    );
    return { permId, tool, input: { ...metadata, file_path: filePath } };
  }

  return {
    permId,
    tool,
    input: Object.keys(metadata).length > 0 ? metadata : pattern ? { pattern } : {}
  };
}

export function parseModel(value) {
  if (!value || value === 'default') return { providerID: 'opencode', modelID: FREE_MODEL };
  if (typeof value === 'object' && value.providerID && value.modelID) return value;
  const split = String(value).indexOf('/');
  if (split < 1 || split === value.length - 1) throw new Error('OpenCode model must be provider/model');
  return { providerID: value.slice(0, split), modelID: value.slice(split + 1) };
}

export function createOpenCodeAdapter(ctx) {
  const emit = ctx.emitEvent;
  const states = new Map();
  const byVendorId = new Map();
  const configuredMcp = new Map();
  const commandsInFlight = new Map();

  function effectiveMode(session) {
    return ctx.effectivePermissionMode?.(session) || session?.permissionMode || ctx.settings?.()?.permissionMode || 'auto';
  }

  function effectiveAutoCompact(session) {
    if (ctx.effectiveAutoCompact) return ctx.effectiveAutoCompact(session);
    const settings = ctx.settings?.() || {};
    const ac = session?.autoCompact ?? settings?.autoCompactByAgent?.opencode ?? settings?.autoCompact ?? { enabled: true, percent: 75 };
    return { enabled: ac?.enabled !== false, percent: Number(ac?.percent) || 75 };
  }

  const port = Number(
    ctx.opencodePort ||
      (ctx.opencodeBaseUrl ? new URL(ctx.opencodeBaseUrl).port : 0) ||
      DEFAULT_OPENCODE_PORT
  );
  const baseUrl = ctx.opencodeBaseUrl || `http://127.0.0.1:${port}`;
  const idleTimeoutMs = Number(ctx.opencodeIdleMs ?? DEFAULT_OPENCODE_IDLE_MS);

  let serverProc = null;
  let serverHolder = { proc: null, stopTimer: null };
  const streams = new Map();
  let startup = null;
  let externalServer = false;
  let idleTimer = null;

  function hasBusySession() {
    for (const st of states.values()) {
      if (st.busy && !st.stopped && !st.finished && !st.failed) return true;
    }
    return false;
  }

  function clearIdleTimer() {
    if (idleTimer) {
      clearTimeout(idleTimer);
      idleTimer = null;
    }
  }

  function shutdownServer() {
    clearIdleTimer();
    for (const stream of streams.values()) { stream.closing = true; stream.req?.destroy(); }
    streams.clear();
    for (const st of states.values()) clearTimeout(st.watchdog);
    externalServer = false;
    if (serverProc && serverProc.exitCode === null) {
      serverHolder.proc = serverProc;
      stopProcess(serverHolder);
    }
    serverProc = null;
  }

  function scheduleIdleShutdown() {
    clearIdleTimer();
    if (hasBusySession() || !serverProc || serverProc.exitCode !== null) return;
    idleTimer = setTimeout(() => {
      if (!hasBusySession()) {
        shutdownServer();
      }
    }, idleTimeoutMs);
    idleTimer.unref?.();
  }

  function remember(session, id) {
    if (!id) return;
    byVendorId.set(id, session);
    if (session.vendorSessionIds.opencode === id) return;
    session.vendorSessionIds.opencode = id;
    ctx.saveSessionMeta(session);
  }

  function flushPartialText(session, st) {
    if (st.partialText) {
      const fullText = st.partialText;
      st.partialText = '';
      emit(session, { type: 'assistant_text', text: fullText, partial: false });
    }
  }

  function failTurn(session, st, err) {
    if (!st || st.failed || st.stopped || st.finished) return;
    clearTimeout(st.watchdog);
    st.failed = true;
    st.busy = false;
    st.partialText = '';
    const msg = err?.message || String(err);
    emit(session, { type: 'error', message: msg });
    emit(session, { type: 'status', state: 'error', detail: 'OpenCode gặp lỗi' });
    ctx.cancelSessionApprovals(session.id, 'OpenCode gặp lỗi');
    scheduleIdleShutdown();
  }

  function completeTurn(session, st) {
    if (!st || st.finished || st.stopped || st.failed) return;
    flushPartialText(session, st);
    clearTimeout(st.watchdog);
    st.finished = true;
    st.busy = false;
    emit(session, {
      type: 'result',
      costUsd: Number(st.usage.costUsd ?? 0),
      durationMs: Math.max(0, Date.now() - st.startedAt),
      numTurns: 1,
      inputTokens: Number(st.usage.inputTokens ?? 0),
      outputTokens: Number(st.usage.outputTokens ?? 0),
      ...(st.usage.cachedInputTokens
        ? { cachedInputTokens: Number(st.usage.cachedInputTokens) }
        : {}),
      ...(st.usage.contextTokens && st.usage.contextWindow
        ? {
            contextTokens: Number(st.usage.contextTokens),
            contextWindow: Number(st.usage.contextWindow)
          }
        : {})
    });
    emit(session, { type: 'status', state: 'idle', detail: 'Hoàn tất' });
    ctx.cancelSessionApprovals(session.id, 'Lượt OpenCode đã kết thúc');
    scheduleIdleShutdown();
  }

  function httpJson(method, pathname, body, cwd, timeout = 30000) {
    return new Promise((resolve, reject) => {
      const url = new URL(pathname, baseUrl);
      if (cwd) url.searchParams.set('directory', cwd);
      const payload = body !== undefined ? Buffer.from(JSON.stringify(body), 'utf8') : null;
      const req = http.request(
        url,
        {
          method,
          headers: {
            Accept: 'application/json',
            ...(payload
              ? {
                  'Content-Type': 'application/json; charset=utf-8',
                  'Content-Length': payload.length
                }
              : {}),
            ...(cwd ? { 'x-opencode-directory': encodeURIComponent(cwd) } : {})
          },
          timeout
        },
        (res) => {
          const chunks = [];
          res.on('error', reject);
          res.on('data', (chunk) => chunks.push(chunk));
          res.on('end', () => {
            const raw = Buffer.concat(chunks).toString('utf8').trim();
            let parsed = {};
            if (raw) {
              try {
                parsed = JSON.parse(raw);
              } catch {
                parsed = { text: raw };
              }
            }
            resolve({ status: res.statusCode || 200, body: parsed, raw });
          });
        }
      );
      req.on('timeout', () => {
        req.destroy(new Error(`OpenCode HTTP timeout: ${method} ${pathname}`));
      });
      req.on('error', reject);
      if (payload) req.write(payload);
      req.end();
    });
  }

  async function replyPermission(session, permId, decision) {
    const opencodeId = session.vendorSessionIds.opencode;
    if (!opencodeId || !permId) return;
    const responseVal = decision === 'allow' ? 'once' : 'reject';
    const payload = { response: responseVal };
    const primary = await httpJson(
      'POST',
      `/session/${encodeURIComponent(opencodeId)}/permissions/${encodeURIComponent(permId)}`,
      payload,
      session.cwd
    );
    if (primary.status === 404) {
      const fallback = await httpJson(
        'POST',
        `/permission/${encodeURIComponent(permId)}/reply`,
        { reply: responseVal },
        session.cwd
      );
      if (fallback.status >= 400) throw new Error(`OpenCode permission reply HTTP ${fallback.status}: ${fallback.raw}`);
    } else if (primary.status >= 400) throw new Error(`OpenCode permission reply HTTP ${primary.status}: ${primary.raw}`);
  }

  async function handlePermissionEvent(session, st, props) {
    const { permId, tool, input } = mapPermissionToPolicyInput(props);
    if (!permId) return;

    const mode = effectiveMode(session);
    const policy = evaluatePolicy(tool, input, { cwd: session.cwd, mode });

    if (policy.decision === 'allow') {
      ctx.markRecentlyApproved(session.id, tool, input);
      if (!st.stopped) await replyPermission(session, permId, 'allow');
      return;
    }

    if (policy.decision === 'deny') {
      ctx.auditLog.append({
        type: 'policy_deny',
        session: session.id,
        tool,
        decision: 'deny',
        by: 'policy',
        summary: policy.summary
      });
      if (!st.stopped) await replyPermission(session, permId, 'deny');
      return;
    }

    const resolution = await ctx.requestUserApproval(session, {
      tool,
      input,
      summary: policy.summary,
      risk: policy.risk || 'medium'
    });
    if (st.stopped) return;
    await replyPermission(session, permId, resolution.decision === 'allow' ? 'allow' : 'deny');
  }

  function resolveSessionForEvent(props) {
    const vendorId =
      props.sessionID ||
      props.sessionId ||
      props.session_id ||
      props.info?.sessionID ||
      props.info?.sessionId ||
      props.part?.sessionID ||
      props.part?.sessionId ||
      props.permission?.sessionID ||
      props.permission?.sessionId;
    if (vendorId && byVendorId.has(vendorId)) {
      return byVendorId.get(vendorId);
    }
    return null;
  }

  function updateUsageFrom(st, source) {
    if (!source || typeof source !== 'object') return;
    const tokens = source.tokens || source.usage || source.stats || source;
    if (tokens && typeof tokens === 'object') {
      if (tokens.input !== undefined || tokens.input_tokens !== undefined || tokens.inputTokens !== undefined) {
        st.usage.inputTokens = Number(tokens.input ?? tokens.input_tokens ?? tokens.inputTokens ?? 0);
      }
      if (tokens.output !== undefined || tokens.output_tokens !== undefined || tokens.outputTokens !== undefined) {
        st.usage.outputTokens = Number(tokens.output ?? tokens.output_tokens ?? tokens.outputTokens ?? 0);
      }
      const cached =
        tokens.cache?.read ??
        tokens.cached ??
        tokens.cached_input_tokens ??
        tokens.cachedInputTokens;
      if (cached !== undefined) {
        st.usage.cachedInputTokens = Number(cached);
      }
      const ctxTokens =
        source.contextTokens ??
        tokens.contextTokens ??
        tokens.total ??
        (st.usage.inputTokens
          ? st.usage.inputTokens + (st.usage.cachedInputTokens || 0) + (st.usage.outputTokens || 0)
          : undefined);
      const ctxWindow = source.contextWindow ?? tokens.contextWindow ?? tokens.limit;
      if (Number(ctxTokens) > 0) st.usage.contextTokens = Number(ctxTokens);
      if (Number(ctxWindow) > 0) st.usage.contextWindow = Number(ctxWindow);
    }
    if (source.cost !== undefined || source.costUsd !== undefined || source.total_cost_usd !== undefined) {
      st.usage.costUsd = Number(source.cost ?? source.costUsd ?? source.total_cost_usd ?? 0);
    }
  }

  function handleSsePayload(rawJson, sseEventName = '') {
    let obj;
    try {
      obj = JSON.parse(rawJson);
    } catch {
      return;
    }
    if (!obj || typeof obj !== 'object') return;
    if (obj.payload) obj = obj.payload;

    const props =
      obj.properties && typeof obj.properties === 'object'
        ? { ...obj, ...obj.properties }
        : obj.data && typeof obj.data === 'object'
          ? { ...obj, ...obj.data }
          : obj;
    const type = String(obj.type || sseEventName || '');

    const session = resolveSessionForEvent(props);
    if (!session) return;
    const st = states.get(session.id);
    if (!st || !st.promptSent || st.stopped || st.finished || st.failed) return;

    if (type === 'todo.updated') {
      const rawList = Array.isArray(props.todos)
        ? props.todos
        : Array.isArray(props.items)
          ? props.items
          : null;
      if (rawList) emitTodosIfChanged(session, rawList, emit);
      return;
    }

    if (type === 'message.part.delta') {
      if (props.field !== 'text' || st.userMessages.has(props.messageID)) return;
      const delta = String(props.delta || '');
      st.partTexts.set(props.partID, (st.partTexts.get(props.partID) || '') + delta);
      st.partialText += delta;
      if (delta) emit(session, { type: 'assistant_text', text: delta, partial: true });
      return;
    }

    if (type === 'message.part.updated') {
      const part = props.part && typeof props.part === 'object' ? props.part : props;
      const partType = String(part.type || '');
      if (st.userMessages.has(part.messageID)) return;

      if (partType === 'tool' || partType === 'tool_use') {
        const toolUseId = String(part.callID || part.toolUseId || part.tool_id || part.id || 'tool-1');
        const tool = normalizeToolName(part.tool || part.name || part.tool_name || '');
        const state = part.state && typeof part.state === 'object' ? part.state : {};
        const rawInput = state.input ?? part.input ?? part.parameters ?? {};
        const input = rawInput && typeof rawInput === 'object' ? rawInput : {};
        const status = String(state.status || part.status || 'running');

        if (!st.emittedTools.has(toolUseId)) {
          flushPartialText(session, st);
          st.emittedTools.add(toolUseId);
          const summary = summarizeToolUse(tool, input);
          if (!tool.startsWith('mcp__android__')) {
            st.nativeTools.set(toolUseId, { tool, summary });
          }
          emit(session, {
            type: 'tool_use',
            toolUseId,
            tool,
            input,
            summary
          });
        }

        if (['completed', 'error', 'failed'].includes(status) && !st.completedTools.has(toolUseId)) {
          st.completedTools.add(toolUseId);
          const ok = status === 'completed' && !part.is_error && !state.error;
          const text = String(
            state.output ?? state.error ?? part.output ?? part.text ?? ''
          ).slice(0, 500);
          if (st.nativeTools.has(toolUseId)) {
            ctx.auditLog.append({
              type: 'tool_executed',
              session: session.id,
              ...st.nativeTools.get(toolUseId),
              decision: ok ? 'allow' : 'error',
              by: 'agent'
            });
            st.nativeTools.delete(toolUseId);
          }
          emit(session, {
            type: 'tool_result',
            toolUseId,
            ok,
            text,
            hasImage: false
          });
        }
        return;
      }

      if (partType !== 'text') return;
      const delta = props.delta ?? part.delta;
      if (typeof delta === 'string' && delta) {
        st.partTexts.set(part.id, (st.partTexts.get(part.id) || '') + delta);
        st.partialText += delta;
        emit(session, { type: 'assistant_text', text: delta, partial: true });
        return;
      }

      const text = part.text ?? props.text ?? props.content;
      if (typeof text === 'string' && text) {
        const isFinal =
          part.partial === false || props.partial === false || Boolean(part.time?.end);
        if (isFinal) {
          st.partialText = '';
          emit(session, { type: 'assistant_text', text, partial: false });
        } else {
          const partId = String(part.id || 'default');
          const prev = st.partTexts.get(partId) || '';
          const chunk = text.startsWith(prev) ? text.slice(prev.length) : text;
          st.partTexts.set(partId, text);
          if (chunk) {
            st.partialText += chunk;
            emit(session, { type: 'assistant_text', text: chunk, partial: true });
          }
        }
      }
      return;
    }

    if (type === 'message.updated') {
      const info = props.info && typeof props.info === 'object' ? props.info : props;
      if (info.role === 'user') { st.userMessages.add(info.id); return; }
      if (info.error) { failTurn(session, st, new Error(info.error.data?.message || info.error.message || 'OpenCode message error')); return; }
      updateUsageFrom(st, info);
      if ((info.role === 'assistant' || !info.role) && typeof info.text === 'string' && info.text) {
        st.partialText = '';
        emit(session, { type: 'assistant_text', text: info.text, partial: false });
      }
      return;
    }

    if (
      type === 'permission.updated' || // Compatibility with older servers; 1.19.6 emits permission.asked.
      type === 'permission.asked'
    ) {
      handlePermissionEvent(session, st, props).catch((err) => {
        failTurn(session, st, err);
      });
      return;
    }

    if (
      type === 'session.status' ||
      type === 'session.idle'
    ) {
      updateUsageFrom(st, props);
      if (type === 'session.status') {
        const statusType =
          typeof props.status === 'string' ? props.status : props.status?.type;
        if (statusType === 'error') {
          failTurn(session, st, new Error(props.status?.message || 'OpenCode báo lỗi'));
          return;
        }
        if (statusType !== 'idle') return;
      }
      completeTurn(session, st);
      return;
    }

    if (type === 'session.error') {
      const errMsg =
        props.error?.data?.message ||
        props.error?.message ||
        (typeof props.error === 'string' ? props.error : '') ||
        props.message ||
        'Lỗi từ OpenCode';
      failTurn(session, st, new Error(String(errMsg)));
    }
  }

  function connectSseOnce(cwd) {
    const previous = streams.get(cwd);
    if (previous) return previous.promise;
    const stream = { req: null, closing: false };
    streams.set(cwd, stream);
    stream.promise = new Promise((resolve, reject) => {
      const url = new URL('/event', baseUrl);
      url.searchParams.set('directory', cwd);
      let connected = false;
      const req = http.request(url, { headers: { Accept: 'text/event-stream' } }, res => {
        if (res.statusCode !== 200 || !res.headers['content-type']?.includes('text/event-stream')) {
          res.resume(); reject(new Error(`OpenCode SSE HTTP ${res.statusCode}`)); return;
        }
        connected = true;
        clearTimeout(connectTimer);
        const rl = readline.createInterface({ input: res, crlfDelay: Infinity });
        rl.on('error', () => {});
        let eventName = '', lines = [];
        rl.on('line', line => {
          if (!line) {
            if (lines.length) handleSsePayload(lines.join('\n'), eventName);
            lines = []; eventName = ''; return;
          }
          if (line.startsWith('event:')) eventName = line.slice(6).trim();
          else if (line.startsWith('data:')) lines.push(line.slice(5).trimStart());
        });
        res.on('error', () => {});
        res.on('close', () => {
          const current = streams.get(cwd) === stream;
          if (current) streams.delete(cwd);
          if (current && !stream.closing) for (const st of states.values()) {
            if (st.busy && st.session.cwd === cwd) failTurn(st.session, st, new Error('OpenCode event stream disconnected; retry the turn'));
          }
        });
        resolve();
      });
      stream.req = req;
      const connectTimer = setTimeout(() => req.destroy(new Error('OpenCode SSE connection timed out')), ctx.opencodeSseConnectMs ?? 15000);
      req.on('error', err => {
        clearTimeout(connectTimer);
        const current = streams.get(cwd) === stream;
        if (current) streams.delete(cwd);
        if (current && connected && !stream.closing) for (const st of states.values()) if (st.busy && st.session.cwd === cwd) failTurn(st.session, st, err);
        reject(err);
      });
      req.end();
    }).catch(err => { if (streams.get(cwd) === stream) streams.delete(cwd); stream.req?.destroy(); throw err; });
    return stream.promise;
  }

  async function ensureServer(session) {
    clearIdleTimer();
    if (!externalServer && (!serverProc || serverProc.exitCode !== null || serverProc.killed)) {
      if (!startup) startup = (async () => {
        // Reuse a healthy server already listening on the device; never kill it.
        try {
          const health = await httpJson('GET', '/global/health', undefined, undefined, 1000);
          if (health.status === 200 && health.body.healthy === true) { externalServer = true; return; }
        } catch {}
        const config = ctx.adapterConfig?.('opencode', session);
        const mcp = {};
        for (const [name, server] of Object.entries(config?.servers || {})) mcp[name] = server.url
          ? { type: 'remote', url: server.url, enabled: true }
          : { type: 'local', command: [server.command, ...(server.args || [])], environment: server.env || {}, enabled: true };
        const mode = effectiveMode(session);
        const ac = effectiveAutoCompact(session);
        const opencodeConfig = {
          mcp,
          permission: opencodePermissionConfig(mode),
          compaction: { auto: Boolean(ac.enabled) }
        };
        const child = spawnAsThanh(findBinaryInPath('opencode') || 'opencode',
          ['serve', '--hostname', '127.0.0.1', '--port', String(port)], session, sessionMcpToken(ctx, session), ctx.spawnImpl,
          { OPENCODE_CONFIG_CONTENT: JSON.stringify(opencodeConfig) });
        serverProc = child; serverHolder = { proc: child, stopTimer: null };
        child.stdin?.end();
        let stderr = '';
        child.stdout?.resume();
        child.stderr?.on('data', chunk => { stderr = (stderr + chunk).slice(-8192); });
        const fail = error => { for (const st of states.values()) if (st.busy) failTurn(st.session, st, error); };
        child.on('error', fail);
        child.on('close', code => {
          if (serverProc !== child) return;
          serverProc = null;
          for (const stream of streams.values()) { stream.closing = true; stream.req?.destroy(); }
          streams.clear();
          fail(new Error(stderr.trim().slice(-400) || `opencode serve exited ${code}`));
        });
      })().finally(() => { startup = null; });
      await startup;
    }
    // A cold `opencode serve` on the tablet can take tens of seconds before it answers
    // (it loads providers and starts MCP servers), so wait for /global/health first.
    const deadline = Date.now() + (ctx.opencodeStartupMs ?? 90000);
    while (!externalServer) {
      try {
        // Any HTTP answer means the server is listening and serving requests.
        await httpJson('GET', '/global/health', undefined, undefined, 2000);
        break;
      } catch {}
      if (Date.now() >= deadline || !serverProc || serverProc.exitCode !== null) break;
      await new Promise(resolve => setTimeout(resolve, 250));
    }
    while (true) {
      try { await connectSseOnce(session.cwd); return; }
      catch (err) {
        if (Date.now() >= deadline || (!externalServer && (!serverProc || serverProc.exitCode !== null))) throw err;
        await new Promise(resolve => setTimeout(resolve, 30));
      }
    }
  }

  async function configureMcp(session) {
    const config = ctx.adapterConfig?.('opencode', session);
    if (!config) return;
    for (const name of configuredMcp.get(session.cwd) || []) {
      if (!Object.hasOwn(config.servers, name)) {
        const result = await httpJson('POST', `/mcp/${encodeURIComponent(name)}/disconnect`, undefined, session.cwd);
        if (result.status >= 400) throw new Error(`OpenCode MCP disconnect ${name}: HTTP ${result.status}`);
      }
    }
    for (const [name, server] of Object.entries(config.servers)) {
      const native = server.url ? { type: 'remote', url: server.url, enabled: true }
        : { type: 'local', command: [server.command, ...(server.args || [])], environment: {
          ...server.env, ...(name === 'android' ? { TURBO_ANDROID_TOKEN: sessionMcpToken(ctx, session), TURBO_SESSION_ID: session.id } : {})
        }, enabled: true };
      // /mcp is a runtime add, not a write to the vendor's config file.
      const result = await httpJson('POST', '/mcp', { name, config: native }, session.cwd);
      if (result.status === 404 && !externalServer) continue; // Older serve versions use the spawn config.
      if (result.status >= 400) throw new Error(`OpenCode MCP ${name}: HTTP ${result.status}`);
    }
    configuredMcp.set(session.cwd, new Set(Object.keys(config.servers)));
  }

  async function fetchCommands(session, { force = false } = {}) {
    if (!session) return [];
    if (!force && Array.isArray(session.opencodeCommands)) {
      return session.opencodeCommands;
    }
    if (!force && commandsInFlight.has(session.id)) {
      return commandsInFlight.get(session.id);
    }
    const promise = (async () => {
      try {
        const res = await httpJson('GET', '/command', undefined, session.cwd, 3000);
        if (res.status >= 200 && res.status < 300) {
          const list = Array.isArray(res.body)
            ? res.body
            : Array.isArray(res.body?.commands)
              ? res.body.commands
              : Array.isArray(res.body?.data)
                ? res.body.data
                : null;
          if (list) {
            session.opencodeCommands = list
              .filter((c) => c && typeof c === 'object')
              .map((c) => ({
                name: String(c.name || c.command || '').replace(/^\/+/, '').trim(),
                description: typeof c.description === 'string' ? c.description.trim() : '',
                source: typeof c.source === 'string' ? c.source.trim().toLowerCase() : 'command'
              }))
              .filter((c) => c.name);
            return session.opencodeCommands;
          }
        }
      } catch {
        // Server may not be listening yet or may not expose GET /command.
      }
      return Array.isArray(session.opencodeCommands) ? session.opencodeCommands : [];
    })().finally(() => {
      commandsInFlight.delete(session.id);
    });
    commandsInFlight.set(session.id, promise);
    return promise;
  }

  async function send(session, text) {
    if (!ctx.isLoggedIn('opencode')) {
      emit(session, { type: 'error', message: LOGIN_ERROR });
      emit(session, { type: 'status', state: 'error', detail: 'OpenCode chưa đăng nhập' });
      return;
    }

    const prev = states.get(session.id);
    if (prev?.busy && !prev.stopped && !prev.finished && !prev.failed) return;

    const st = {
      session,
      busy: true,
      stopped: false,
      finished: false,
      failed: false,
      startedAt: Date.now(),
      partialText: '',
      partTexts: new Map(),
      emittedTools: new Set(),
      completedTools: new Set(),
      nativeTools: new Map(),
      usage: {},
      userMessages: new Set()
    };
    for (const other of states.values()) {
      if (other.busy && other.session.cwd === session.cwd && other.session.id !== session.id) {
        failTurn(session, st, new Error('Another OpenCode turn is using this project; wait for it to finish')); return;
      }
    }
    states.set(session.id, st);
    st.watchdog = setTimeout(() => {
      failTurn(session, st, new Error('OpenCode turn timed out without completion'));
      const id = session.vendorSessionIds?.opencode;
      if (id) httpJson('POST', `/session/${encodeURIComponent(id)}/abort`, {}, session.cwd).catch(() => {});
    }, ctx.opencodeTurnTimeoutMs ?? 30 * 60 * 1000);
    st.watchdog.unref?.();

    try {
      await ensureServer(session);
      if (st.stopped || st.failed) return;
      if (!Array.isArray(session.opencodeCommands)) {
        fetchCommands(session).catch(() => {});
      }
      await configureMcp(session);
      if (st.stopped || st.failed) return;

      let opencodeId = session.vendorSessionIds?.opencode;
      const mode = effectiveMode(session);
      if (!opencodeId) {
        const created = await httpJson(
          'POST',
          '/session',
          { title: session.title, permission: opencodePermissionRuleset(mode) },
          session.cwd
        );
        if (st.stopped || st.failed) return;
        if (created.status >= 400) {
          throw new Error(
            created.body?.error || created.raw || `OpenCode POST /session trả mã ${created.status}`
          );
        }
        opencodeId =
          created.body?.id || created.body?.sessionID || created.body?.data?.id || '';
        if (!opencodeId) {
          throw new Error('OpenCode không trả về session ID từ POST /session');
        }
        remember(session, opencodeId);
      } else {
        byVendorId.set(opencodeId, session);
      }

      const ocAgent = opencodeAgentForPermissionMode(mode);
      const promptBody = {
        messageID: `msg_${crypto.randomUUID().replace(/-/g, '')}`,
        parts: [{ type: 'text', text: String(text ?? '') }],
        model: parseModel(session.model),
        ...(session.effort ? { variant: String(session.effort) } : {}),
        ...(ocAgent ? { agent: ocAgent } : {}),
        system: SYSTEM_PROMPT_APPEND
      };
      st.userMessages.add(promptBody.messageID);
      st.promptSent = true;

      const promptRes = await httpJson(
        'POST',
        `/session/${encodeURIComponent(opencodeId)}/prompt_async`,
        promptBody,
        session.cwd
      );
      if (st.stopped || st.failed) return;
      if (promptRes.status >= 400) {
        throw new Error(
          promptRes.body?.error ||
            promptRes.raw ||
            `OpenCode gửi tin nhắn thất bại (HTTP ${promptRes.status})`
        );
      }
    } catch (err) {
      failTurn(session, st, err);
    }
  }

  async function compact(session, { auto = false } = {}) {
    const opencodeId = session.vendorSessionIds?.opencode;
    if (!opencodeId) return {};
    await ensureServer(session);
    const { providerID, modelID } = parseModel(session.model);
    const res = await httpJson(
      'POST',
      `/session/${encodeURIComponent(opencodeId)}/summarize`,
      { providerID, modelID, auto: Boolean(auto) },
      session.cwd
    );
    if (res.status >= 400) {
      throw new Error(res.body?.error || res.raw || `OpenCode POST /session/:id/summarize trả mã ${res.status}`);
    }
    const after = Number(res.body?.contextTokens ?? res.body?.tokens?.total ?? 0);
    return after > 0 ? { after } : {};
  }

  function stop(session) {
    const st = states.get(session.id);
    if (st) {
      clearTimeout(st.watchdog);
      st.stopped = true;
      st.busy = false;
      st.partialText = '';
    }
    ctx.cancelSessionApprovals(session.id, 'Người dùng đã bấm Dừng');
    const opencodeId = session.vendorSessionIds?.opencode;
    if (opencodeId && (externalServer || (serverProc && serverProc.exitCode === null))) {
      httpJson(
        'POST',
        `/session/${encodeURIComponent(opencodeId)}/abort`,
        {},
        session.cwd
      ).catch(() => {});
    }
    if (session.state !== 'idle') {
      emit(session, { type: 'status', state: 'idle', detail: 'Đã dừng' });
    }
    scheduleIdleShutdown();
  }

  return {
    start: send,
    resume: send,
    send,
    compact,
    stop,
    fetchCommands,
    answerApproval: handlePermissionEvent,
    forget(session) {
      states.delete(session.id);
      commandsInFlight.delete(session.id);
      for (const [id, owner] of byVendorId) if (owner === session) byVendorId.delete(id);
    },
    shutdown: shutdownServer
  };
}
