import readline from 'node:readline';
import {
  spawnAsThanh,
  sessionMcpToken,
  stopProcess,
  findBinaryInPath,
  SYSTEM_PROMPT_APPEND,
  normalizeTodoItems,
  emitTodosIfChanged
} from './base.mjs';
import { evaluatePolicy, summarizeToolUse, normalizeToolName } from '../agent-policy.mjs';

export const CLAUDE_EFFORTS = ['low', 'medium', 'high', 'xhigh', 'max'];

export const DEFAULT_CLAUDE_MODELS = [
  { id: 'default', label: 'Mặc định (theo tài khoản)', efforts: ['low', 'medium', 'high', 'xhigh', 'max'], defaultEffort: 'high', isDefault: true },
  { id: 'opus', label: 'Claude Opus 5.5', efforts: ['low', 'medium', 'high', 'xhigh', 'max'], defaultEffort: 'xhigh', isDefault: false },
  { id: 'sonnet', label: 'Claude Sonnet 5.5', efforts: ['low', 'medium', 'high', 'xhigh', 'max'], defaultEffort: 'high', isDefault: false },
  { id: 'haiku', label: 'Claude Haiku 5.5', efforts: ['low', 'medium', 'high'], defaultEffort: 'medium', isDefault: false },
  { id: 'claude-opus-5-5', label: 'claude-opus-5-5', efforts: ['low', 'medium', 'high', 'xhigh', 'max'], defaultEffort: 'xhigh', isDefault: false },
  { id: 'claude-sonnet-5-5', label: 'claude-sonnet-5-5', efforts: ['low', 'medium', 'high', 'xhigh', 'max'], defaultEffort: 'high', isDefault: false },
  { id: 'claude-haiku-5-5', label: 'claude-haiku-5-5', efforts: ['low', 'medium', 'high'], defaultEffort: 'medium', isDefault: false },
  { id: 'claude-fable-5-2', label: 'Claude Fable 5.2', efforts: ['low', 'medium', 'high', 'xhigh', 'max'], defaultEffort: 'high', isDefault: false }
];

export function claudePermissionMode(mode = 'auto') {
  // Keep native gate in default for non-plan modes so the daemon owns live mode switches;
  // use native 'plan' mode so Claude actually plans and invokes ExitPlanMode.
  return mode === 'plan' ? 'plan' : 'default';
}

export function formatClaudeQuestionAnswers(questions = [], rawAnswers = {}) {
  const answers = {};
  const input = rawAnswers && typeof rawAnswers === 'object' && !Array.isArray(rawAnswers) ? rawAnswers : {};
  for (const [k, v] of Object.entries(input)) {
    answers[k] = Array.isArray(v)
      ? v.map((x) => String(x ?? '')).filter(Boolean).join(', ')
      : String(v ?? '');
  }
  if (Array.isArray(questions)) {
    for (const q of questions) {
      if (!q || typeof q !== 'object' || !q.question) continue;
      if (!Object.hasOwn(answers, q.question)) {
        const fallback = (q.id && Object.hasOwn(input, q.id) ? input[q.id] : undefined)
          ?? (q.header && Object.hasOwn(input, q.header) ? input[q.header] : undefined);
        if (fallback !== undefined) {
          answers[q.question] = Array.isArray(fallback)
            ? fallback.map((x) => String(x ?? '')).filter(Boolean).join(', ')
            : String(fallback ?? '');
        }
      }
    }
  }
  return answers;
}

export function extractExitPlanText(input = {}, fallbackText = '') {
  const obj = input && typeof input === 'object' ? input : {};
  for (const key of ['plan', 'text', 'content', 'markdown']) {
    if (typeof obj[key] === 'string' && obj[key].trim()) return obj[key];
  }
  return String(fallbackText || '');
}

export function resolveClaudeAutoCompact(session, settings = {}) {
  const ac = session?.autoCompact ?? settings?.autoCompactByAgent?.claude ?? settings?.autoCompact ?? { enabled: true, percent: 75 };
  const enabled = ac?.enabled !== false;
  const percent = Number(ac?.percent) || 75;
  return { enabled, percent };
}

export function buildClaudeAutoCompactEnv(session, ctx = {}) {
  const ac = ctx?.effectiveAutoCompact?.(session) || resolveClaudeAutoCompact(session, ctx?.settings?.() || {});
  const env = { CLAUDE_AUTOCOMPACT_PCT_OVERRIDE: String(ac.percent ?? 75) };
  if (ac.enabled === false) env.DISABLE_AUTO_COMPACT = '1';
  return env;
}

// Context in use after this turn (prompt incl. cache) and the model's window, like CloudCLI's meter.
function contextOf(obj) {
  const u = obj.usage || {};
  const used = Number(u.input_tokens || 0) + Number(u.cache_read_input_tokens || 0) + Number(u.cache_creation_input_tokens || 0) + Number(u.output_tokens || 0);
  const windows = Object.values(obj.modelUsage || {}).map(m => Number(m?.contextWindow || 0)).filter(n => n > 0);
  return used > 0 && windows.length ? { contextTokens: used, contextWindow: Math.max(...windows) } : {};
}

// Context in use right now = the prompt of the latest API call (input + cache read + cache write).
// result.usage adds up every call of the turn, so it overstates the context many times over.
export function contextFromAssistant(obj) {
  const u = obj?.message?.usage;
  if (!u) return undefined;
  const used = Number(u.input_tokens || 0) + Number(u.cache_read_input_tokens || 0) + Number(u.cache_creation_input_tokens || 0);
  return used > 0 ? used : undefined;
}

// Claude Code's total_cost_usd is the running total of the whole conversation (a resumed
// conversation carries the cost it had on the laptop). Turn it into the cost of this turn.
// Returns null when the turn's share cannot be known (first turn seen of an imported conversation).
export function turnCostFrom(cumulative, previous) {
  const cum = Number(cumulative);
  if (!Number.isFinite(cum) || cum < 0) return null;
  if (Number.isFinite(previous) && previous >= 0) return cum >= previous ? Math.round((cum - previous) * 1e6) / 1e6 : cum;
  return cum < 5 ? cum : null;
}

// Older records stored the running total as costUsd. Rewrite them in place to per-turn costs.
export function normalizeClaudeResultCosts(rows) {
  let previous;
  for (const row of rows) {
    if (row?.type !== 'result') continue;
    if (row.costCumulative === undefined) {
      const cum = Number(row.costUsd);
      if (!Number.isFinite(cum)) continue;
      row.costCumulative = cum;
      row.costUsd = turnCostFrom(cum, previous);
      if (row.contextWindow && row.contextTokens > row.contextWindow) delete row.contextTokens;
    }
    previous = Number(row.costCumulative);
  }
  return previous;
}

export function extractToolResultInfo(block) {
  const toolUseId = String(block.tool_use_id || block.toolUseId || '');
  const ok = !block.is_error;
  const rawContent = block.content;

  let text = '';
  let hasImage = false;

  if (typeof rawContent === 'string') {
    text = rawContent;
  } else if (Array.isArray(rawContent)) {
    const textParts = [];
    for (const part of rawContent) {
      if (!part || typeof part !== 'object') continue;
      if (part.type === 'text' && typeof part.text === 'string') {
        textParts.push(part.text);
      } else if (
        part.type === 'image' ||
        part.source?.type === 'base64' ||
        (typeof part.mimeType === 'string' && part.mimeType.startsWith('image/'))
      ) {
        hasImage = true;
      }
    }
    text = textParts.join('\n');
  } else if (rawContent && typeof rawContent === 'object') {
    if (typeof rawContent.text === 'string') {
      text = rawContent.text;
    }
    if (rawContent.type === 'image') {
      hasImage = true;
    }
  }

  return {
    type: 'tool_result',
    toolUseId,
    ok,
    text: text.slice(0, 500),
    hasImage
  };
}

export function parseClaudeInitMetadata(obj = {}) {
  if (!obj || typeof obj !== 'object') return null;
  const hasAny = Array.isArray(obj.slash_commands)
    || Array.isArray(obj.skills)
    || Array.isArray(obj.agents)
    || Array.isArray(obj.terminal_slash_commands);
  if (!hasAny) return null;

  const normalizeList = (raw) => {
    if (!Array.isArray(raw)) return [];
    const seen = new Set();
    const out = [];
    for (const item of raw) {
      let name = '';
      let description = '';
      if (typeof item === 'string') {
        name = item.replace(/^\/+/, '').trim();
      } else if (item && typeof item === 'object') {
        name = String(item.name || item.command || item.id || '').replace(/^\/+/, '').trim();
        if (typeof item.description === 'string') description = item.description.trim();
      }
      if (!name) continue;
      const key = name.toLowerCase();
      if (seen.has(key)) continue;
      seen.add(key);
      out.push(description ? { name, description } : { name });
    }
    return out;
  };

  const agents = Array.isArray(obj.agents)
    ? [...new Set(
        obj.agents
          .map((a) => (typeof a === 'string' ? a.trim() : String(a?.name || a?.id || '').trim()))
          .filter(Boolean)
      )]
    : [];

  const terminalSlashCommands = Array.isArray(obj.terminal_slash_commands)
    ? [...new Set(
        obj.terminal_slash_commands
          .map((c) => String(c || '').replace(/^\/+/, '').trim())
          .filter(Boolean)
      )]
    : [];

  return {
    slashCommands: normalizeList(obj.slash_commands),
    skills: normalizeList(obj.skills),
    agents,
    ...(terminalSlashCommands.length ? { terminalSlashCommands } : {})
  };
}

export const TASK_PROGRESS_THROTTLE_MS = 1000;

const CLAUDE_TASK_PHASES = {
  task_started: 'started',
  task_progress: 'progress',
  task_updated: 'updated',
  task_notification: 'done'
};

function nonEmptyTaskString(value) {
  if (typeof value !== 'string') return undefined;
  const trimmed = value.trim();
  return trimmed ? trimmed : undefined;
}

function nonNegativeTaskNumber(value) {
  if (typeof value === 'number' && Number.isFinite(value) && value >= 0) return value;
  if (typeof value === 'string' && value.trim() !== '') {
    const n = Number(value);
    if (Number.isFinite(n) && n >= 0) return n;
  }
  return undefined;
}

export function normalizeClaudeTaskStatus(raw, { allowRunning = true } = {}) {
  if (typeof raw !== 'string') return undefined;
  const s = raw.trim().toLowerCase();
  if (!s) return undefined;
  if (s === 'completed' || s === 'complete' || s === 'done' || s === 'success' || s === 'succeeded') {
    return 'completed';
  }
  if (s === 'failed' || s === 'fail' || s === 'error' || s === 'errored') {
    return 'failed';
  }
  if (
    s === 'stopped' ||
    s === 'stop' ||
    s === 'cancelled' ||
    s === 'canceled' ||
    s === 'aborted' ||
    s === 'killed' ||
    s === 'interrupted' ||
    s === 'terminated'
  ) {
    return 'stopped';
  }
  if (
    allowRunning &&
    (s === 'running' || s === 'in_progress' || s === 'in-progress' || s === 'started' || s === 'active' || s === 'pending')
  ) {
    return 'running';
  }
  return undefined;
}

export function mapClaudeTaskSystemEvent(obj) {
  if (!obj || typeof obj !== 'object') return null;
  const phase = CLAUDE_TASK_PHASES[obj.subtype];
  if (!phase) return null;

  const patch = obj.subtype === 'task_updated' && obj.patch && typeof obj.patch === 'object' ? obj.patch : null;
  const usage = (patch?.usage && typeof patch.usage === 'object' ? patch.usage : null)
    || (obj.usage && typeof obj.usage === 'object' ? obj.usage : null);

  const taskId = nonEmptyTaskString(obj.task_id) ?? nonEmptyTaskString(patch?.task_id);
  const toolUseId = nonEmptyTaskString(obj.tool_use_id) ?? nonEmptyTaskString(patch?.tool_use_id);
  const description = nonEmptyTaskString(patch?.description) ?? nonEmptyTaskString(obj.description);
  const subagentType = nonEmptyTaskString(patch?.subagent_type) ?? nonEmptyTaskString(obj.subagent_type);
  const background = typeof patch?.is_backgrounded === 'boolean'
    ? patch.is_backgrounded
    : typeof obj.is_backgrounded === 'boolean'
      ? obj.is_backgrounded
      : undefined;

  let status;
  if (obj.subtype === 'task_started') {
    status = 'running';
  } else if (obj.subtype === 'task_notification') {
    status = normalizeClaudeTaskStatus(obj.status, { allowRunning: false });
  } else if (obj.subtype === 'task_updated') {
    status = normalizeClaudeTaskStatus(patch?.status ?? obj.status, { allowRunning: true });
  } else if (obj.subtype === 'task_progress') {
    status = normalizeClaudeTaskStatus(obj.status, { allowRunning: true });
  }

  const tokens = nonNegativeTaskNumber(usage?.total_tokens);
  const toolUses = nonNegativeTaskNumber(usage?.tool_uses);
  const durationMs = nonNegativeTaskNumber(usage?.duration_ms);
  const lastTool = nonEmptyTaskString(patch?.last_tool_name) ?? nonEmptyTaskString(obj.last_tool_name);
  const summary = nonEmptyTaskString(patch?.summary) ?? nonEmptyTaskString(obj.summary);

  const event = { type: 'task', phase };
  if (taskId !== undefined) event.taskId = taskId;
  if (toolUseId !== undefined) event.toolUseId = toolUseId;
  if (description !== undefined) event.description = description;
  if (subagentType !== undefined) event.subagentType = subagentType;
  if (background !== undefined) event.background = background;
  if (status !== undefined) event.status = status;
  if (tokens !== undefined) event.tokens = tokens;
  if (toolUses !== undefined) event.toolUses = toolUses;
  if (durationMs !== undefined) event.durationMs = durationMs;
  if (lastTool !== undefined) event.lastTool = lastTool;
  if (summary !== undefined) event.summary = summary;

  return event;
}

export function shouldEmitClaudeTaskEvent(session, ev, now = Date.now(), intervalMs = TASK_PROGRESS_THROTTLE_MS) {
  if (!ev || ev.type !== 'task') return true;
  if (!session._claudeTaskProgressAt) {
    session._claudeTaskProgressAt = new Map();
  }
  const key = ev.taskId || ev.toolUseId || '';
  if (ev.phase === 'done') {
    if (key) session._claudeTaskProgressAt.delete(key);
    return true;
  }
  if (ev.phase !== 'progress') {
    return true;
  }
  const lastAt = session._claudeTaskProgressAt.get(key);
  if (lastAt !== undefined && now >= lastAt && now - lastAt < intervalMs) {
    return false;
  }
  session._claudeTaskProgressAt.set(key, now);
  return true;
}

/**
 * Pure mapper from one Claude Code stream-json stdout line (or parsed object)
 * to normalized event payloads (without seq/ts/session wrapper) and control metadata.
 */
export function mapClaudeStreamLine(lineOrObj) {
  let obj = lineOrObj;
  let rawLine = typeof lineOrObj === 'string' ? lineOrObj : '';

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
  let claudeSessionId;
  let controlRequest;
  const rawParent = obj.parent_tool_use_id ?? obj.event?.parent_tool_use_id;
  const parentToolUseId = typeof rawParent === 'string' && rawParent.trim() ? rawParent.trim() : undefined;
  const parentField = parentToolUseId ? { parentToolUseId } : {};

  if (typeof obj.session_id === 'string' && obj.session_id) {
    claudeSessionId = obj.session_id;
  }

  switch (obj.type) {
    case 'system': {
      if (obj.subtype === 'init') {
        if (typeof obj.session_id === 'string') {
          claudeSessionId = obj.session_id;
        }
        const claudeInit = parseClaudeInitMetadata(obj);
        return claudeInit ? { events, claudeSessionId, claudeInit } : { events, claudeSessionId };
      }
      const taskEvent = mapClaudeTaskSystemEvent(obj);
      if (taskEvent) {
        events.push(taskEvent);
      }
      return { events, claudeSessionId };
    }

    case 'rate_limit_event': {
      // Claude Code reports the subscription windows (five_hour, seven_day...) with
      // utilization 0..1 in its own stream; keep the snapshot for the usage page.
      if (obj.rate_limit_info && typeof obj.rate_limit_info === 'object') {
        events.push({ type: 'rate_limit', info: obj.rate_limit_info });
      }
      return { events, claudeSessionId };
    }

    case 'stream_event': {
      const inner = obj.event || obj;
      const delta = inner.delta || obj.delta;
      if (delta && delta.type === 'text_delta' && typeof delta.text === 'string' && delta.text) {
        events.push({
          type: 'assistant_text',
          text: delta.text,
          partial: true,
          ...parentField
        });
      }
      return { events, claudeSessionId };
    }

    case 'assistant': {
      const contextNow = contextFromAssistant(obj);
      const content = obj.message?.content;
      if (typeof content === 'string' && content) {
        events.push({
          type: 'assistant_text',
          text: content,
          partial: false,
          ...parentField
        });
      } else if (Array.isArray(content)) {
        for (const block of content) {
          if (!block || typeof block !== 'object') continue;
          if (block.type === 'text' && typeof block.text === 'string' && block.text) {
            events.push({
              type: 'assistant_text',
              text: block.text,
              partial: false,
              ...parentField
            });
          } else if (block.type === 'tool_use') {
            const toolName = normalizeToolName(block.name);
            const toolInput =
              block.input && typeof block.input === 'object' ? block.input : {};
            events.push({
              type: 'tool_use',
              toolUseId: String(block.id || ''),
              tool: toolName,
              input: toolInput,
              summary: summarizeToolUse(toolName, toolInput),
              ...parentField
            });
            if (toolName === 'TodoWrite' && Array.isArray(toolInput.todos)) {
              const items = normalizeTodoItems(toolInput.todos);
              if (items) {
                events.push({
                  type: 'todos',
                  items
                });
              }
            }
          }
        }
      }
      return { events, claudeSessionId, contextNow };
    }

    case 'user': {
      const content = obj.message?.content;
      if (Array.isArray(content)) {
        for (const block of content) {
          if (block && typeof block === 'object' && block.type === 'tool_result') {
            events.push({
              ...extractToolResultInfo(block),
              ...parentField
            });
          }
        }
      }
      return { events, claudeSessionId };
    }

    case 'result': {
      const usage = obj.usage || {};
      events.push({
        type: 'result',
        costUsd: Number(obj.total_cost_usd ?? obj.cost_usd ?? obj.costUsd ?? 0),
        costCumulative: Number(obj.total_cost_usd ?? obj.cost_usd ?? obj.costUsd ?? 0),
        durationMs: Number(obj.duration_ms ?? obj.durationMs ?? 0),
        numTurns: Number(obj.num_turns ?? obj.numTurns ?? 1),
        inputTokens: Number(usage.input_tokens ?? obj.inputTokens ?? 0),
        outputTokens: Number(usage.output_tokens ?? obj.outputTokens ?? 0),
        ...contextOf(obj)
      });
      if (obj.is_error) {
        const errMsg =
          typeof obj.result === 'string' && obj.result
            ? obj.result
            : typeof obj.error === 'string' && obj.error
              ? obj.error
              : 'Phiên Claude Code kết thúc với lỗi.';
        events.push({
          type: 'error',
          message: errMsg
        });
      }
      return { events, claudeSessionId, isResult: true };
    }

    case 'control_request': {
      const req = obj.request || {};
      controlRequest = {
        requestId: String(obj.request_id || ''),
        subtype: String(req.subtype || ''),
        toolName: normalizeToolName(req.tool_name),
        input: req.input && typeof req.input === 'object' ? req.input : {},
        raw: obj
      };
      return { events, claudeSessionId, controlRequest };
    }

    case 'error': {
      const msg =
        typeof obj.message === 'string'
          ? obj.message
          : typeof obj.error?.message === 'string'
            ? obj.error.message
            : 'Lỗi từ Claude Code';
      events.push({ type: 'error', message: msg });
      return { events, claudeSessionId };
    }

    default:
      return {
        events: [],
        claudeSessionId,
        unknown: true,
        raw: rawLine || JSON.stringify(obj)
      };
  }
}

export function buildControlResponse(requestId, behavior, options = {}) {
  if (behavior === 'allow') {
    return {
      type: 'control_response',
      response: {
        subtype: 'success',
        request_id: requestId,
        response: {
          behavior: 'allow',
          updatedInput: options.updatedInput ?? {}
        }
      }
    };
  }
  return {
    type: 'control_response',
    response: {
      subtype: 'success',
      request_id: requestId,
      response: {
        behavior: 'deny',
        message: options.message || 'Người dùng từ chối'
      }
    }
  };
}

export function buildUserStreamInput(text) {
  return {
    type: 'user',
    message: {
      role: 'user',
      content: [
        {
          type: 'text',
          text: String(text ?? '')
        }
      ]
    }
  };
}


export function createClaudeAdapter(ctx) {
  const {mcpConfigPath,spawnImpl,emitEvent,saveSessionMeta,appendJsonlLine,auditLog,cancelSessionApprovals,markRecentlyApproved,requestUserApproval}=ctx;
  let usePermissionPromptsHostFlag=false;

  function effectiveMode(session) {
    return ctx.effectivePermissionMode?.(session) || session?.permissionMode || ctx.settings?.()?.permissionMode || 'auto';
  }

  // proc defaults to the live process; control responses pass the process that asked, so a reply
  // to a replaced process never lands on its successor with a request_id it does not know.
  function writeToClaudeStdin(session, payloadObj, proc = session.proc) {
    if (!proc || !proc.stdin || proc.stdin.destroyed) {
      return false;
    }
    try {
      proc.stdin.write(`${JSON.stringify(payloadObj)}\n`);
      return true;
    } catch (err) {
      process.stderr.write(`[turbo-android-d] stdin write failed: ${err.message}\n`);
      return false;
    }
  }
  const writeToProc = writeToClaudeStdin;

  function claudeConfigSig(session, extraEnv = buildClaudeAutoCompactEnv(session, ctx)) {
    return JSON.stringify({
      permMode: claudePermissionMode(effectiveMode(session)),
      model: (session.model && session.model !== 'default') ? session.model : '',
      effort: session.effort || '',
      env: extraEnv
    });
  }

  // After a plan is approved the daemon has switched session.permissionMode. Tell the running
  // CLI the same mode and record it as the process config, so the next message does not see a
  // configSig mismatch and kill the process that is carrying out the plan.
  function syncLivePermissionMode(session, proc) {
    if (!proc || proc !== session.proc || proc.exitCode !== null || proc.killed) return;
    writeToClaudeStdin(session, {
      type: 'control_request',
      request_id: `turbo_mode_${Date.now().toString(36)}`,
      request: { subtype: 'set_permission_mode', mode: claudePermissionMode(effectiveMode(session)) }
    }, proc);
    session.procConfigSig = claudeConfigSig(session);
  }

  async function handleControlRequest(session, ctrl, proc = session.proc) {
    const { requestId, subtype, toolName, input } = ctrl;
    // Every reply below goes to the process that sent this request.
    const writeToClaudeStdin = (s, payload) => writeToProc(s, payload, proc);

    if (subtype !== 'can_use_tool') {
      process.stderr.write(
        `[turbo-android-d] Unhandled control_request subtype="${subtype}" request_id="${requestId}"\n`
      );
      writeToClaudeStdin(session, {
        type: 'control_response',
        response: {
          subtype: 'success',
          request_id: requestId,
          response: {}
        }
      });
      return;
    }

    if (toolName === 'AskUserQuestion') {
      const questions = Array.isArray(input.questions) ? input.questions : [];
      const resolution = await ctx.requestUserQuestion(session, { questions });
      if (resolution.cancelled) {
        writeToClaudeStdin(
          session,
          buildControlResponse(requestId, 'deny', {
            message: resolution.reason || 'Câu hỏi đã bị huỷ'
          })
        );
        return;
      }
      const claudeAnswers = formatClaudeQuestionAnswers(questions, resolution.answers);
      writeToClaudeStdin(
        session,
        buildControlResponse(requestId, 'allow', {
          updatedInput: { ...input, answers: claudeAnswers }
        })
      );
      return;
    }

    if (toolName === 'ExitPlanMode') {
      const text = extractExitPlanText(input, session.lastAssistantText || '');
      const steps = Array.isArray(input.steps) && input.steps.length > 0 ? input.steps : undefined;
      const resolution = await ctx.requestPlanDecision(session, {
        text,
        ...(steps ? { steps } : {})
      });
      if (resolution.decision === 'approve') {
        writeToClaudeStdin(
          session,
          buildControlResponse(requestId, 'allow', { updatedInput: input })
        );
        syncLivePermissionMode(session, proc);
      } else {
        const feedback = typeof resolution.feedback === 'string' && resolution.feedback.trim()
          ? resolution.feedback.trim()
          : '';
        const message = resolution.cancelled
          ? (resolution.reason || 'Phiên đã dừng')
          : feedback
            ? `Người dùng yêu cầu sửa kế hoạch: ${feedback}`
            : 'Người dùng từ chối kế hoạch, hãy tiếp tục lập kế hoạch.';
        writeToClaudeStdin(
          session,
          buildControlResponse(requestId, 'deny', { message })
        );
      }
      return;
    }

    const mode = effectiveMode(session);
    const policy = evaluatePolicy(toolName, input, { cwd: session.cwd, mode });

    if (policy.decision === 'allow') {
      await ctx.beforeFileEdit?.(session, { tool: toolName, input });
      markRecentlyApproved(session.id, toolName, input);
      writeToClaudeStdin(
        session,
        buildControlResponse(requestId, 'allow', { updatedInput: input })
      );
      return;
    }

    if (policy.decision === 'deny') {
      auditLog.append({ type: 'policy_deny', session: session.id, tool: toolName,
        decision: 'deny', by: 'policy', summary: policy.summary });
      writeToClaudeStdin(
        session,
        buildControlResponse(requestId, 'deny', {
          message: policy.reason || 'Bị chặn bởi chính sách an toàn'
        })
      );
      return;
    }

    // policy.decision === 'ask'
    const resolution = await requestUserApproval(session, {
      tool: toolName,
      input,
      summary: policy.summary,
      risk: policy.risk || 'medium'
    });

    if (resolution.decision === 'allow') {
      await ctx.beforeFileEdit?.(session, { tool: toolName, input });
      writeToClaudeStdin(
        session,
        buildControlResponse(requestId, 'allow', { updatedInput: input })
      );
    } else {
      writeToClaudeStdin(
        session,
        buildControlResponse(requestId, 'deny', {
          message: resolution.message || 'Người dùng từ chối'
        })
      );
    }
  }

  function buildClaudeArgs(session) {
    const permFlag = usePermissionPromptsHostFlag
      ? ['--permission-prompts', 'host']
      : ['--permission-prompt-tool', 'stdio'];
    const permMode = claudePermissionMode(effectiveMode(session));

    const args = [
      '-p',
      '--input-format',
      'stream-json',
      '--output-format',
      'stream-json',
      '--verbose',
      '--include-partial-messages',
      ...permFlag,
      '--permission-mode',
      permMode,
      '--mcp-config',
      ctx.adapterConfig?.('claude', session).file || mcpConfigPath,
      '--append-system-prompt',
      SYSTEM_PROMPT_APPEND
    ];

    if (session.model && session.model !== 'default') args.push('--model', session.model);
    if (session.effort) args.push('--effort', session.effort);
    if (session.claudeSessionId) {
      args.push('--resume', session.claudeSessionId);
    }

    return args;
  }

  function ensureClaudeProcess(session, initialMessagePayload = null) {
    const extraEnv = buildClaudeAutoCompactEnv(session, ctx);
    const configSig = claudeConfigSig(session, extraEnv);

    if (session.proc && session.proc.exitCode === null && !session.proc.killed) {
      if (!session.procConfigSig || session.procConfigSig === configSig) {
        return session.proc;
      }
      const oldProc = session.proc;
      oldProc._replaced = true;
      session.proc = null;
      // Questions, plans and approvals belong to the old process's request_ids; the new
      // process cannot answer them, so clear them (and their cards) now.
      cancelSessionApprovals?.(session.id, 'Claude được khởi động lại với cấu hình mới');
      stopProcess({ proc: oldProc, stopTimer: null });
    }

    const args = buildClaudeArgs(session);
    const child = spawnAsThanh(findBinaryInPath('claude') || 'claude', args, session, sessionMcpToken(ctx, session), spawnImpl, extraEnv);
    session.proc = child;
    session.procConfigSig = configSig;
    const spawnedAt = Date.now();
    let stderrBuf = '';
    const nativeTools = new Map();
    let pendingFileChange = null;

    const rl = readline.createInterface({
      input: child.stdout,
      crlfDelay: Infinity
    });

    rl.on('line', (line) => {
      const mapped = mapClaudeStreamLine(line);
      if (mapped.empty) return;
      if (mapped.contextNow) session.claudeContextNow = mapped.contextNow;
      for (const ev of mapped.events || []) {
        if (ev.type !== 'result') continue;
        if (session.claudeCostCumulative === undefined) {
          session.claudeCostCumulative = normalizeClaudeResultCosts((session.events || []).filter(e => e.type === 'result').map(e => ({ ...e })));
        }
        ev.costUsd = turnCostFrom(ev.costCumulative, session.claudeCostCumulative);
        session.claudeCostCumulative = ev.costCumulative;
        if (session.claudeContextNow) ev.contextTokens = session.claudeContextNow;
        else if (ev.contextWindow && ev.contextTokens > ev.contextWindow) delete ev.contextTokens;
        session.claudeContextNow = undefined;
      }

      if (mapped.claudeSessionId && mapped.claudeSessionId !== session.claudeSessionId) {
        session.claudeSessionId = mapped.claudeSessionId;
        session.vendorSessionIds.claude = mapped.claudeSessionId;
        saveSessionMeta(session);
      }

      if (mapped.claudeInit) {
        session.claudeInit = mapped.claudeInit;
      }

      if (mapped.unknown) {
        appendJsonlLine(session.id, {
          _raw: true,
          ts: new Date().toISOString(),
          line: mapped.raw
        });
        return;
      }

      const emitMappedEvents = () => {
        if (session._claudeCompactResolve && mapped.isResult) {
          const resultEv = (mapped.events || []).find(e => e.type === 'result');
          const resolve = session._claudeCompactResolve;
          session._claudeCompactResolve = null;
          resolve({ after: resultEv?.contextTokens });
          return;
        }
        for (const ev of mapped.events) {
          // A turn the owner stopped ends with is_error=true from Claude Code; that is not an error to show.
          if (ev.type === 'error' && session.state === 'stopping') continue;
          if (ev.type === 'todos') {
            emitTodosIfChanged(session, ev.items, emitEvent);
            continue;
          }
          if (ev.type === 'task') {
            const now = typeof ctx.now === 'function' ? ctx.now() : Date.now();
            if (!shouldEmitClaudeTaskEvent(session, ev, now)) continue;
          }
          if (ev.type === 'tool_use' && !ev.tool.startsWith('mcp__android__')) {
            nativeTools.set(ev.toolUseId, { tool: ev.tool, summary: ev.summary });
          } else if (ev.type === 'tool_result' && nativeTools.has(ev.toolUseId)) {
            auditLog.append({ type: 'tool_executed', session: session.id,
              ...nativeTools.get(ev.toolUseId), decision: ev.ok ? 'allow' : 'error', by: 'agent' });
            nativeTools.delete(ev.toolUseId);
          }
          if (ev.type === 'assistant_text' && !ev.partial && !ev.parentToolUseId && typeof ev.text === 'string' && ev.text) {
            session.lastAssistantText = ev.text;
          }
          emitEvent(session, ev);
          if (ev.type === 'tool_use') {
            ctx.beforeFileEdit?.(session, ev);
          } else if (ev.type === 'tool_result') {
            const fc = ctx.afterFileEdit?.(session, ev);
            if (fc) {
              pendingFileChange = fc;
              fc.finally(() => {
                if (pendingFileChange === fc) pendingFileChange = null;
              });
            }
          }
        }

        if (mapped.controlRequest && child._replaced) {
          // A process being replaced must not open new cards; refuse straight back to it.
          writeToClaudeStdin(session, buildControlResponse(mapped.controlRequest.requestId, 'deny', {
            message: 'Tiến trình đang được thay thế'
          }), child);
        } else if (mapped.controlRequest) {
          handleControlRequest(session, mapped.controlRequest, child).catch((err) => {
            process.stderr.write(
              `[turbo-android-d] control_request error: ${err?.stack || err}\n`
            );
          });
        }

        if (mapped.isResult) {
          emitEvent(session, {
            type: 'status',
            state: 'idle',
            detail: 'Hoàn tất'
          });
        }
      };

      if (mapped.isResult && pendingFileChange) {
        pendingFileChange.finally(emitMappedEvents);
      } else {
        emitMappedEvents();
      }
    });

    child.stderr.on('data', (chunk) => {
      const text = chunk.toString('utf8');
      stderrBuf += text;
      if (stderrBuf.length > 8192) {
        stderrBuf = stderrBuf.slice(-8192);
      }
    });

    child.on('error', (err) => {
      if (session._claudeCompactResolve) {
        const resolve = session._claudeCompactResolve;
        session._claudeCompactResolve = null;
        resolve({});
      }
      emitEvent(session, {
        type: 'error',
        message: `Không thể chạy Claude Code: ${err.message}`
      });
      emitEvent(session, {
        type: 'status',
        state: 'error',
        detail: err.message
      });
    });

    child.on('close', (code, signal) => {
      const wasReplaced = Boolean(child._replaced || (session.proc && session.proc !== child));
      if (!wasReplaced && session.stopTimer) {
        clearTimeout(session.stopTimer);
        session.stopTimer = null;
      }
      if (session.proc === child) {
        session.proc = null;
      }
      if (wasReplaced) {
        return;
      }
      session._claudeTaskProgressAt?.clear();
      if (session._claudeCompactResolve) {
        const resolve = session._claudeCompactResolve;
        session._claudeCompactResolve = null;
        resolve({});
      }

      // Automatic fallback if CLI rejected --permission-prompt-tool in favor of --permission-prompts host
      if (
        !usePermissionPromptsHostFlag &&
        Date.now() - spawnedAt < 4000 &&
        /unknown option.*permission-prompt-tool/i.test(stderrBuf)
      ) {
        usePermissionPromptsHostFlag = true;
        process.stderr.write(
          '[turbo-android-d] Retrying claude with --permission-prompts host\n'
        );
        ensureClaudeProcess(session, initialMessagePayload);
        if (initialMessagePayload) {
          writeToClaudeStdin(session, initialMessagePayload);
        }
        return;
      }

      cancelSessionApprovals(session.id, 'Tiến trình Claude đã kết thúc');

      if (session.state === 'stopping') {
        emitEvent(session, {
          type: 'status',
          state: 'idle',
          detail: 'Đã dừng'
        });
      } else if (session.state === 'running') {
        if (code !== 0 && signal !== 'SIGINT' && signal !== 'SIGTERM') {
          const msg = stderrBuf.trim().slice(-400) || `Claude thoát với mã ${code}`;
          emitEvent(session, {
            type: 'error',
            message: msg
          });
          emitEvent(session, {
            type: 'status',
            state: 'error',
            detail: msg
          });
        } else {
          emitEvent(session, {
            type: 'status',
            state: 'idle',
            detail: 'Hoàn tất'
          });
        }
      }
    });

    return child;
  }

  async function compact(session) {
    const payload = buildUserStreamInput('/compact');
    ensureClaudeProcess(session, payload);
    const timeoutMs = ctx.isTestSpawn ? 50 : 60000;
    return new Promise((resolve) => {
      const done = (res = {}) => {
        clearTimeout(timer);
        if (session._claudeCompactResolve === done) {
          session._claudeCompactResolve = null;
        }
        resolve(res);
      };
      const timer = setTimeout(() => done({}), timeoutMs);
      timer.unref?.();
      session._claudeCompactResolve = done;
      if (!writeToClaudeStdin(session, payload)) {
        done({});
      }
    });
  }

  return {
    start: ensureClaudeProcess,
    resume: ensureClaudeProcess,
    stop: stopProcess,
    send(session, text) {
      session.lastAssistantText = '';
      const payload = buildUserStreamInput(text);
      ensureClaudeProcess(session, payload);
      writeToClaudeStdin(session, payload);
    },
    compact,
    answerApproval: writeToClaudeStdin
  };
}
