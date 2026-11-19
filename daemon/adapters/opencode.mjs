import fsSync from 'node:fs';
import http from 'node:http';
import readline from 'node:readline';
import { spawnAsThanh, stopProcess, findBinaryInPath, SYSTEM_PROMPT_APPEND } from './base.mjs';
import { evaluatePolicy, summarizeToolUse } from '../agent-policy.mjs';

const THANH_HOME_OC = '/home/thanh';
export const FREE_MODEL = 'deepseek-v4.1-flash-free';
export const LOGIN_ERROR =
  'OpenCode chưa đăng nhập, mở terminal chạy `opencode auth` bằng user thanh rồi thử lại.';
export const DEFAULT_OPENCODE_PORT = 4096;
export const DEFAULT_OPENCODE_IDLE_MS = 15 * 60 * 1000;

function normalizeToolName(raw) {
  const name = String(raw || '').trim();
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
  const rawType = String(perm.type || perm.tool || props.type || props.tool || '');
  const metadata =
    (perm.metadata && typeof perm.metadata === 'object' ? perm.metadata : null) ||
    (props.metadata && typeof props.metadata === 'object' ? props.metadata : null) ||
    (perm.input && typeof perm.input === 'object' ? perm.input : null) ||
    (props.input && typeof props.input === 'object' ? props.input : null) ||
    {};
  const pattern = perm.pattern ?? props.pattern;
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

export function createOpenCodeAdapter(ctx) {
  const emit = ctx.emitEvent;
  const states = new Map();
  const byVendorId = new Map();

  const port = Number(
    ctx.opencodePort ||
      (ctx.opencodeBaseUrl ? new URL(ctx.opencodeBaseUrl).port : 0) ||
      DEFAULT_OPENCODE_PORT
  );
  const baseUrl = ctx.opencodeBaseUrl || `http://127.0.0.1:${port}`;
  const idleTimeoutMs = Number(ctx.opencodeIdleMs ?? DEFAULT_OPENCODE_IDLE_MS);

  let serverProc = null;
  let serverHolder = { proc: null, stopTimer: null };
  let sseReq = null;
  let sseConnected = false;
  let sseConnectPromise = null;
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
    if (sseReq) {
      try {
        sseReq.destroy();
      } catch {}
      sseReq = null;
    }
    sseConnected = false;
    sseConnectPromise = null;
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
        : {})
    });
    emit(session, { type: 'status', state: 'idle', detail: 'Hoàn tất' });
    ctx.cancelSessionApprovals(session.id, 'Lượt OpenCode đã kết thúc');
    scheduleIdleShutdown();
  }

  function httpJson(method, pathname, body, cwd) {
    return new Promise((resolve, reject) => {
      const url = new URL(pathname, baseUrl);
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
            ...(cwd ? { 'x-opencode-directory': cwd } : {})
          },
          timeout: 30000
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
    const payload = { response: responseVal, decision: decision === 'allow' ? 'allow' : 'deny' };
    const primary = await httpJson(
      'POST',
      `/session/${encodeURIComponent(opencodeId)}/permissions/${encodeURIComponent(permId)}`,
      payload,
      session.cwd
    );
    if (primary.status === 404) {
      await httpJson(
        'POST',
        `/session/${encodeURIComponent(opencodeId)}/permission/${encodeURIComponent(permId)}`,
        payload,
        session.cwd
      );
    }
  }

  async function handlePermissionEvent(session, st, props) {
    const { permId, tool, input } = mapPermissionToPolicyInput(props);
    if (!permId) return;

    const policy = evaluatePolicy(tool, input, { cwd: session.cwd });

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
    for (const [sessionId, st] of states.entries()) {
      if (st.busy && !st.stopped && !st.finished && !st.failed) {
        return st.session;
      }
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

    const props =
      obj.properties && typeof obj.properties === 'object'
        ? { ...obj, ...obj.properties }
        : obj;
    const type = String(sseEventName || obj.type || '');

    const session = resolveSessionForEvent(props);
    if (!session) return;
    const st = states.get(session.id);
    if (!st || st.stopped || st.finished || st.failed) return;

    if (type === 'message.part.updated' || type === 'message.delta' || type === 'assistant_text') {
      const part = props.part && typeof props.part === 'object' ? props.part : props;
      const partType = String(part.type || (type === 'assistant_text' ? 'text' : ''));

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

      const delta = props.delta ?? part.delta;
      if (typeof delta === 'string' && delta) {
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

    if (type === 'tool_use' || type === 'tool.started') {
      const toolUseId = String(props.toolUseId || props.tool_id || props.callID || props.id || 'tool-1');
      const tool = normalizeToolName(props.tool || props.tool_name || props.name || '');
      const rawInput = props.input ?? props.parameters ?? props.args ?? {};
      const input = rawInput && typeof rawInput === 'object' ? rawInput : {};
      flushPartialText(session, st);
      st.emittedTools.add(toolUseId);
      const summary = summarizeToolUse(tool, input);
      if (!tool.startsWith('mcp__android__')) {
        st.nativeTools.set(toolUseId, { tool, summary });
      }
      emit(session, { type: 'tool_use', toolUseId, tool, input, summary });
      return;
    }

    if (type === 'tool_result' || type === 'tool.completed') {
      const toolUseId = String(props.toolUseId || props.tool_id || props.callID || props.id || 'tool-1');
      const ok = props.ok !== undefined ? Boolean(props.ok) : !props.is_error && !props.error && props.status !== 'error';
      const text = String(props.output ?? props.text ?? props.content ?? props.error ?? '').slice(0, 500);
      st.completedTools.add(toolUseId);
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
      emit(session, { type: 'tool_result', toolUseId, ok, text, hasImage: false });
      return;
    }

    if (type === 'message.updated' || type === 'message.completed') {
      const info = props.info && typeof props.info === 'object' ? props.info : props;
      updateUsageFrom(st, info);
      if ((info.role === 'assistant' || !info.role) && typeof info.text === 'string' && info.text) {
        st.partialText = '';
        emit(session, { type: 'assistant_text', text: info.text, partial: false });
      }
      return;
    }

    if (
      type === 'permission.updated' ||
      type === 'permission.asked' ||
      type === 'permission.requested' ||
      type === 'permission_request'
    ) {
      handlePermissionEvent(session, st, props).catch((err) => {
        failTurn(session, st, err);
      });
      return;
    }

    if (
      type === 'session.status' ||
      type === 'session.idle' ||
      type === 'turn.completed' ||
      type === 'result'
    ) {
      updateUsageFrom(st, props);
      if (type === 'session.status') {
        const statusType =
          typeof props.status === 'string' ? props.status : props.status?.type;
        if (statusType === 'error') {
          failTurn(session, st, new Error(props.status?.message || 'OpenCode báo lỗi'));
          return;
        }
        if (statusType && statusType !== 'idle') return;
      }
      completeTurn(session, st);
      return;
    }

    if (type === 'session.error' || type === 'error') {
      const errMsg =
        props.error?.data?.message ||
        props.error?.message ||
        (typeof props.error === 'string' ? props.error : '') ||
        props.message ||
        'Lỗi từ OpenCode';
      failTurn(session, st, new Error(String(errMsg)));
    }
  }

  function connectSseOnce() {
    return new Promise((resolve, reject) => {
      const url = new URL('/event', baseUrl);
      const req = http.request(
        url,
        {
          method: 'GET',
          headers: { Accept: 'text/event-stream', 'Cache-Control': 'no-cache' }
        },
        (res) => {
          if ((res.statusCode || 500) >= 400) {
            res.resume();
            reject(new Error(`OpenCode SSE /event trả mã ${res.statusCode}`));
            return;
          }
          sseReq = req;
          sseConnected = true;

          const rl = readline.createInterface({ input: res, crlfDelay: Infinity });
          // readline re-emits input stream errors; an aborted SSE stream must not become an uncaught exception.
          rl.on('error', () => {});
          let eventName = '';
          let dataLines = [];

          rl.on('line', (line) => {
            if (line === '') {
              if (dataLines.length > 0) {
                const payload = dataLines.join('\n');
                const ev = eventName;
                dataLines = [];
                eventName = '';
                handleSsePayload(payload, ev);
              }
              return;
            }
            if (line.startsWith(':')) return;
            if (line.startsWith('event:')) {
              eventName = line.slice('event:'.length).trim();
            } else if (line.startsWith('data:')) {
              dataLines.push(line.slice('data:'.length).trimStart());
            }
          });

          // Without this listener an "aborted" stream (opencode serve stopped or restarted) is an uncaught
          // exception that takes the whole daemon down. Treat it like a close.
          res.on('error', () => {});
          res.on('close', () => {
            if (sseReq === req) {
              sseConnected = false;
              sseReq = null;
              sseConnectPromise = null;
            }
          });

          resolve();
        }
      );

      req.on('error', (err) => {
        if (sseReq === req) {
          sseConnected = false;
          sseReq = null;
          sseConnectPromise = null;
        }
        reject(err);
      });

      req.end();
    });
  }

  async function ensureServer(session) {
    clearIdleTimer();

    if (!serverProc || serverProc.exitCode !== null || serverProc.killed) {
      const child = spawnAsThanh(
        findBinaryInPath('opencode') || 'opencode',
        ['serve', '--hostname', '127.0.0.1', '--port', String(port)],
        session,
        ctx.mcpToken,
        ctx.spawnImpl
      );
      serverProc = child;
      serverHolder = { proc: child, stopTimer: null };
      child.stdin?.end();

      let stderrBuf = '';
      child.stderr?.on('data', (chunk) => {
        stderrBuf = (stderrBuf + chunk.toString('utf8')).slice(-8192);
      });

      child.on('error', (err) => {
        for (const st of states.values()) {
          if (st.busy) failTurn(st.session, st, err);
        }
      });

      child.on('close', (code) => {
        clearIdleTimer();
        if (sseReq) {
          try {
            sseReq.destroy();
          } catch {}
          sseReq = null;
        }
        sseConnected = false;
        sseConnectPromise = null;
        if (serverProc === child) {
          serverProc = null;
        }
        for (const st of states.values()) {
          if (st.busy && !st.stopped && !st.finished && !st.failed) {
            const detail = stderrBuf.trim().slice(-400) || `opencode serve thoát với mã ${code}`;
            failTurn(st.session, st, new Error(detail));
          }
        }
      });
    }

    if (sseConnected) return;
    if (sseConnectPromise) return sseConnectPromise;

    sseConnectPromise = (async () => {
      const deadline = Date.now() + 5000;
      let lastErr;
      while (Date.now() < deadline) {
        if (!serverProc || serverProc.exitCode !== null) {
          throw lastErr || new Error('opencode serve đã thoát trước khi mở cổng HTTP');
        }
        try {
          await connectSseOnce();
          return;
        } catch (err) {
          lastErr = err;
          await new Promise((r) => setTimeout(r, 30));
        }
      }
      throw lastErr || new Error('Không thể kết nối tới opencode serve /event');
    })();

    try {
      await sseConnectPromise;
    } finally {
      sseConnectPromise = null;
    }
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
      usage: {}
    };
    states.set(session.id, st);

    try {
      await ensureServer(session);
      if (st.stopped) return;

      let opencodeId = session.vendorSessionIds?.opencode;
      if (!opencodeId) {
        const created = await httpJson(
          'POST',
          '/session',
          { directory: session.cwd, title: session.title },
          session.cwd
        );
        if (st.stopped) return;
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

      const promptBody = {
        parts: [{ type: 'text', text: String(text ?? '') }],
        // Without an OpenCode account, default to a free Zen model (works with no login).
        model: session.model || (fsSync.existsSync(`${THANH_HOME_OC}/.local/share/opencode/auth.json`)
          ? undefined : { providerID: 'opencode', modelID: FREE_MODEL }),
        system: SYSTEM_PROMPT_APPEND
      };

      let promptRes = await httpJson(
        'POST',
        `/session/${encodeURIComponent(opencodeId)}/prompt_async`,
        promptBody,
        session.cwd
      );
      if (promptRes.status === 404 && !st.stopped) {
        promptRes = await httpJson(
          'POST',
          `/session/${encodeURIComponent(opencodeId)}/message`,
          promptBody,
          session.cwd
        );
      }
      if (st.stopped) return;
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

  function stop(session) {
    const st = states.get(session.id);
    if (st) {
      st.stopped = true;
      st.busy = false;
      st.partialText = '';
    }
    ctx.cancelSessionApprovals(session.id, 'Người dùng đã bấm Dừng');
    const opencodeId = session.vendorSessionIds?.opencode;
    if (opencodeId && serverProc && serverProc.exitCode === null) {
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
    stop,
    answerApproval: handlePermissionEvent,
    shutdown: shutdownServer
  };
}
