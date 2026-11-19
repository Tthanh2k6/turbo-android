import readline from 'node:readline';
import { spawnAsThanh, stopProcess, findBinaryInPath } from './base.mjs';
import { extractToolResultInfo } from './claude.mjs';
import { evaluatePolicy, summarizeToolUse } from '../agent-policy.mjs';

export const LOGIN_ERROR =
  'Gemini CLI chưa đăng nhập, mở terminal chạy `gemini` bằng user thanh để đăng nhập rồi thử lại.';

export function buildGeminiArgs(session, text) {
  const args = [
    '-p',
    String(text ?? ''),
    '--output-format',
    'stream-json',
    '--approval-mode',
    'auto_edit',
    '--allowed-mcp-server-names',
    'android'
  ];
  if (session.model) {
    args.push('-m', String(session.model));
  }
  if (session.vendorSessionIds?.gemini) {
    args.push('--resume', String(session.vendorSessionIds.gemini));
  }
  return args;
}

function extractStats(obj) {
  const stats = obj.stats || obj.usage || {};
  let modelInput = 0;
  let modelOutput = 0;
  let modelCached = 0;
  let hasModelStats = false;

  if (stats.models && typeof stats.models === 'object') {
    for (const m of Object.values(stats.models)) {
      const t = m?.tokens || m || {};
      if (typeof t === 'object') {
        modelInput += Number(t.prompt ?? t.input ?? t.input_tokens ?? 0);
        modelOutput += Number(t.candidates ?? t.output ?? t.output_tokens ?? 0);
        modelCached += Number(t.cached ?? t.cached_input_tokens ?? 0);
        hasModelStats = true;
      }
    }
  }

  const inputTokens = Number(
    stats.input_tokens ??
      stats.inputTokens ??
      stats.prompt_tokens ??
      (hasModelStats ? modelInput : undefined) ??
      obj.inputTokens ??
      0
  );
  const outputTokens = Number(
    stats.output_tokens ??
      stats.outputTokens ??
      stats.candidate_tokens ??
      stats.candidates_tokens ??
      (hasModelStats ? modelOutput : undefined) ??
      obj.outputTokens ??
      0
  );
  const cachedInputTokens = Number(
    stats.cached_input_tokens ??
      stats.cachedInputTokens ??
      stats.cached ??
      (hasModelStats ? modelCached : undefined) ??
      obj.cachedInputTokens ??
      0
  );
  const durationMs = Number(
    stats.duration_ms ?? stats.durationMs ?? obj.duration_ms ?? obj.durationMs ?? 0
  );
  const costUsd = Number(
    stats.total_cost_usd ?? stats.cost_usd ?? obj.total_cost_usd ?? obj.costUsd ?? 0
  );
  const numTurns = Number(stats.num_turns ?? obj.num_turns ?? obj.numTurns ?? 1);

  return {
    costUsd,
    durationMs,
    numTurns,
    inputTokens,
    outputTokens,
    ...(cachedInputTokens ? { cachedInputTokens } : {})
  };
}

export function mapGeminiStreamLine(lineOrObj) {
  let obj = lineOrObj;
  const rawLine = typeof lineOrObj === 'string' ? lineOrObj : '';

  if (typeof lineOrObj === 'string') {
    const trimmed = lineOrObj.trim();
    if (!trimmed) {
      return { events: [], empty: true };
    }
    try {
      obj = JSON.parse(trimmed);
    } catch {
      return { events: [], unknown: true, raw: lineOrObj };
    }
  }

  if (!obj || typeof obj !== 'object') {
    return { events: [], unknown: true, raw: rawLine };
  }

  const events = [];
  const geminiSessionId =
    typeof obj.session_id === 'string' && obj.session_id
      ? obj.session_id
      : typeof obj.sessionId === 'string' && obj.sessionId
        ? obj.sessionId
        : undefined;

  switch (obj.type) {
    case 'init':
    case 'system': {
      return { events, geminiSessionId };
    }

    case 'message':
    case 'assistant':
    case 'content': {
      if (obj.role === 'user') {
        const content = obj.content ?? obj.message?.content;
        if (Array.isArray(content)) {
          for (const block of content) {
            if (block && typeof block === 'object' && block.type === 'tool_result') {
              events.push(extractToolResultInfo(block));
            }
          }
        }
        return { events, geminiSessionId };
      }

      const partial = Boolean(
        obj.delta === true || obj.partial === true || typeof obj.delta === 'string'
      );
      const rawContent =
        typeof obj.delta === 'string'
          ? obj.delta
          : obj.content ?? obj.text ?? obj.message?.content;

      if (typeof rawContent === 'string' && rawContent) {
        events.push({
          type: 'assistant_text',
          text: rawContent,
          partial
        });
      } else if (Array.isArray(rawContent)) {
        for (const block of rawContent) {
          if (!block || typeof block !== 'object') continue;
          if (block.type === 'text' && typeof block.text === 'string' && block.text) {
            events.push({
              type: 'assistant_text',
              text: block.text,
              partial
            });
          } else if (block.type === 'tool_use') {
            const toolName = String(block.name || block.tool_name || '');
            const toolInput =
              block.input && typeof block.input === 'object' ? block.input : {};
            events.push({
              type: 'tool_use',
              toolUseId: String(block.id || block.tool_id || ''),
              tool: toolName,
              input: toolInput,
              summary: summarizeToolUse(toolName, toolInput)
            });
          }
        }
      }
      return { events, geminiSessionId };
    }

    case 'tool_use':
    case 'tool_call': {
      const toolName = String(obj.tool_name || obj.name || obj.tool || '');
      const toolUseId = String(obj.tool_id || obj.tool_use_id || obj.toolUseId || obj.id || '');
      const rawInput = obj.parameters ?? obj.input ?? obj.args ?? obj.arguments;
      const toolInput = rawInput && typeof rawInput === 'object' ? rawInput : {};
      events.push({
        type: 'tool_use',
        toolUseId,
        tool: toolName,
        input: toolInput,
        summary: summarizeToolUse(toolName, toolInput)
      });
      return { events, geminiSessionId };
    }

    case 'tool_result': {
      const toolUseId = String(obj.tool_id || obj.tool_use_id || obj.toolUseId || obj.id || '');
      const isError = Boolean(
        obj.is_error || obj.status === 'error' || obj.status === 'failed' || obj.error
      );
      const rawOutput =
        obj.output ??
        obj.content ??
        obj.result ??
        obj.text ??
        (typeof obj.error === 'string' ? obj.error : obj.error?.message) ??
        '';
      const extracted = extractToolResultInfo({
        tool_use_id: toolUseId,
        is_error: isError,
        content: rawOutput
      });
      events.push({
        ...extracted,
        ok: obj.ok !== undefined ? Boolean(obj.ok) : extracted.ok
      });
      return { events, geminiSessionId };
    }

    case 'control_request':
    case 'approval_request':
    case 'permission_request': {
      const req = obj.request || obj;
      const rawInput = req.input ?? req.parameters ?? req.args;
      return {
        events,
        geminiSessionId,
        controlRequest: {
          requestId: String(obj.request_id || obj.id || ''),
          toolName: String(req.tool_name || req.tool || req.name || 'Bash'),
          input: rawInput && typeof rawInput === 'object' ? rawInput : {}
        }
      };
    }

    case 'error': {
      const msg =
        typeof obj.message === 'string'
          ? obj.message
          : typeof obj.error === 'string'
            ? obj.error
            : typeof obj.error?.message === 'string'
              ? obj.error.message
              : 'Lỗi từ Gemini CLI';
      events.push({ type: 'error', message: msg });
      return { events, geminiSessionId };
    }

    case 'result': {
      events.push({
        type: 'result',
        ...extractStats(obj)
      });
      const isError = Boolean(obj.is_error || obj.status === 'error' || obj.error);
      if (isError) {
        const errMsg =
          typeof obj.error === 'string' && obj.error
            ? obj.error
            : typeof obj.error?.message === 'string' && obj.error.message
              ? obj.error.message
              : typeof obj.result === 'string' && obj.result
                ? obj.result
                : 'Phiên Gemini CLI kết thúc với lỗi.';
        events.push({ type: 'error', message: errMsg });
      }
      return { events, geminiSessionId, isResult: true, isErrorResult: isError };
    }

    default:
      return {
        events: [],
        geminiSessionId,
        unknown: true,
        raw: rawLine || JSON.stringify(obj)
      };
  }
}

export function createGeminiAdapter(ctx) {
  const states = new Map();
  const emit = ctx.emitEvent;

  function remember(session, id) {
    if (!id || session.vendorSessionIds.gemini === id) return;
    session.vendorSessionIds.gemini = id;
    ctx.saveSessionMeta(session);
  }

  function flushPartialText(session, st) {
    if (st.partialText) {
      const fullText = st.partialText;
      st.partialText = '';
      emit(session, { type: 'assistant_text', text: fullText, partial: false });
    }
  }

  async function handleControlRequest(session, st, ctrl) {
    const { toolName, input } = ctrl;
    const policy = evaluatePolicy(toolName, input, { cwd: session.cwd });

    if (policy.decision === 'allow') {
      ctx.markRecentlyApproved(session.id, toolName, input);
      return { decision: 'allow' };
    }

    if (policy.decision === 'deny') {
      ctx.auditLog.append({
        type: 'policy_deny',
        session: session.id,
        tool: toolName,
        decision: 'deny',
        by: 'policy',
        summary: policy.summary
      });
      return { decision: 'deny', message: policy.reason };
    }

    const resolution = await ctx.requestUserApproval(session, {
      tool: toolName,
      input,
      summary: policy.summary,
      risk: policy.risk || 'medium'
    });
    if (st.stopped) return { decision: 'deny' };
    return resolution;
  }

  function send(session, text) {
    if (!ctx.isLoggedIn('gemini')) {
      emit(session, { type: 'error', message: LOGIN_ERROR });
      emit(session, { type: 'status', state: 'error', detail: 'Gemini CLI chưa đăng nhập' });
      return;
    }

    const prev = states.get(session.id);
    if (prev?.busy && !prev.closed && !prev.stopped && !prev.finished) return;

    const st = {
      busy: true,
      stopped: false,
      closed: false,
      finished: false,
      failed: false,
      startedAt: Date.now(),
      stderr: '',
      partialText: '',
      nativeTools: new Map()
    };
    states.set(session.id, st);

    const config = ctx.adapterConfig?.('gemini', session);
    const args = buildGeminiArgs(session, text);
    if (config) args.splice(args.indexOf('android'), 1, ...Object.keys(config.servers));
    const child = spawnAsThanh(
      findBinaryInPath('gemini') || 'gemini',
      args,
      session,
      ctx.mcpToken,
      ctx.spawnImpl,
      config ? { GEMINI_CLI_SYSTEM_SETTINGS_PATH: config.file } : {}
    );
    st.child = child;
    session.proc = child;
    child.stdin.end();

    const rl = readline.createInterface({
      input: child.stdout,
      crlfDelay: Infinity
    });

    rl.on('line', (line) => {
      if (st.stopped || st.closed) return;
      const mapped = mapGeminiStreamLine(line);
      if (mapped.empty) return;

      if (mapped.geminiSessionId) {
        remember(session, mapped.geminiSessionId);
      }

      if (mapped.unknown) {
        ctx.appendJsonlLine(session.id, {
          _raw: true,
          ts: new Date().toISOString(),
          line: mapped.raw
        });
        return;
      }

      for (const ev of mapped.events) {
        if (ev.type === 'assistant_text') {
          if (ev.partial) {
            st.partialText += ev.text;
          } else {
            st.partialText = '';
          }
          emit(session, ev);
          continue;
        }

        if (ev.type === 'tool_use' || ev.type === 'result') {
          flushPartialText(session, st);
        }

        if (ev.type === 'tool_use' && !ev.tool.startsWith('mcp__android__')) {
          st.nativeTools.set(ev.toolUseId, { tool: ev.tool, summary: ev.summary });
        } else if (ev.type === 'tool_result' && st.nativeTools.has(ev.toolUseId)) {
          ctx.auditLog.append({
            type: 'tool_executed',
            session: session.id,
            ...st.nativeTools.get(ev.toolUseId),
            decision: ev.ok ? 'allow' : 'error',
            by: 'agent'
          });
          st.nativeTools.delete(ev.toolUseId);
        }

        if (ev.type === 'result' && !ev.durationMs) {
          ev.durationMs = Date.now() - st.startedAt;
        }

        emit(session, ev);
      }

      if (mapped.controlRequest) {
        handleControlRequest(session, st, mapped.controlRequest).catch((err) => {
          process.stderr.write(`[turbo-android-d] gemini approval error: ${err?.stack || err}\n`);
        });
      }

      if (mapped.isResult) {
        st.finished = true;
        st.busy = false;
        ctx.cancelSessionApprovals(session.id, 'Lượt Gemini CLI đã kết thúc');
        if (mapped.isErrorResult) {
          st.failed = true;
          emit(session, { type: 'status', state: 'error', detail: 'Gemini CLI gặp lỗi' });
        } else {
          emit(session, { type: 'status', state: 'idle', detail: 'Hoàn tất' });
        }
      }
    });

    child.stderr.on('data', (chunk) => {
      st.stderr = (st.stderr + chunk.toString('utf8')).slice(-8192);
    });

    child.on('error', (err) => {
      if (st.failed || st.stopped) return;
      st.failed = true;
      st.busy = false;
      emit(session, { type: 'error', message: `Không thể chạy Gemini CLI: ${err.message}` });
      emit(session, { type: 'status', state: 'error', detail: err.message });
      ctx.cancelSessionApprovals(session.id, 'Gemini CLI gặp lỗi');
    });

    child.on('close', (code, signal) => {
      st.closed = true;
      st.busy = false;
      if (session.stopTimer) {
        clearTimeout(session.stopTimer);
        session.stopTimer = null;
      }
      if (session.proc === child) {
        session.proc = null;
      }
      ctx.cancelSessionApprovals(session.id, 'Tiến trình Gemini CLI đã kết thúc');

      if (st.stopped || session.state === 'stopping') {
        st.partialText = '';
        emit(session, { type: 'status', state: 'idle', detail: 'Đã dừng' });
        return;
      }

      if (!st.finished && !st.failed) {
        flushPartialText(session, st);
        if (code !== 0 && signal !== 'SIGINT' && signal !== 'SIGTERM') {
          st.failed = true;
          const msg = st.stderr.trim().slice(-400) || `Gemini CLI thoát với mã ${code}`;
          emit(session, { type: 'error', message: msg });
          emit(session, { type: 'status', state: 'error', detail: msg });
        } else {
          st.finished = true;
          emit(session, { type: 'status', state: 'idle', detail: 'Hoàn tất' });
        }
      }
    });

    return child;
  }

  function stop(session) {
    const st = states.get(session.id);
    if (st) {
      st.stopped = true;
      st.busy = false;
      st.partialText = '';
    }
    ctx.cancelSessionApprovals(session.id, 'Người dùng đã bấm Dừng');
    stopProcess(session);
  }

  return {
    start: send,
    resume: send,
    send,
    stop,
    answerApproval: handleControlRequest
  };
}
