#!/usr/bin/env node
import { cleanupStaleTerminals, installShutdown } from './lifecycle.mjs';
import { createV2, sessionSummary } from './v2.mjs';
import { createV3 } from './v3.mjs';
import { createV4 } from './v4.mjs';
import { createV5 } from './v5.mjs';
import { normalizeClaudeResultCosts } from './adapters/claude.mjs';
import { spawn, execFileSync } from 'node:child_process';
import crypto from 'node:crypto';
import fsSync from 'node:fs';
import { promises as fs } from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { createClaudeAdapter } from './adapters/claude.mjs';
import { createCodexAdapter } from './adapters/codex.mjs';
import { createAgyAdapter, agySupportsCompact } from './adapters/agy.mjs';
import { createOpenCodeAdapter } from './adapters/opencode.mjs';
import { createBrowserTools, isBrowserTool } from './browser-tools.mjs';
import { oneLine, normalizeToolName, evaluatePolicy, summarizeToolUse, PERMISSION_MODES } from './agent-policy.mjs';
export * from './agent-policy.mjs';
export { extractToolResultInfo, mapClaudeStreamLine, parseClaudeInitMetadata, buildControlResponse, buildUserStreamInput } from './adapters/claude.mjs';
import { DAEMON_VERSION, DEFAULT_PORT, DEFAULT_HOST, DEFAULT_TOKEN_PATH, DEFAULT_SESSIONS_DIR, DEFAULT_MCP_CONFIG_PATH, THANH_HOME, THANH_PATH, APPROVAL_TIMEOUT_MS, findBinaryInPath } from './adapters/base.mjs';
export * from './adapters/base.mjs';
import { fileURLToPath } from 'node:url';
import { createAuditLog, DEFAULT_AUDIT_PATH } from './audit-log.mjs';
import { createAndroidTools } from './android-tools.mjs';

export function formatSseEvent(eventObj) {
  return `data: ${JSON.stringify(eventObj)}\n\n`;
}

export function formatSseComment(comment = 'heartbeat') {
  return `: ${String(comment).replace(/[\r\n]+/g, ' ')}\n\n`;
}

function detectBinaryVersion(binPath) {
  if (!binPath) return undefined;
  try {
    const out = execFileSync(binPath, ['--version'], {
      timeout: 3000,
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'ignore']
    });
    const m = String(out).match(/(\d+\.\d+\.\d+(?:-[a-zA-Z0-9._]+)?)/);
    return m ? m[1] : String(out).trim().split(/\s+/)[0] || undefined;
  } catch {
    return undefined;
  }
}

export function agentLoggedIn(agent, home = THANH_HOME) {
 // OpenCode has free "opencode/*-free" models that need no account (owner uses them since 03/11), so it is always usable.
 if (agent === 'opencode') return true;
 const files = {claude:'.claude/.credentials.json',codex:'.codex/auth.json',agy:'.gemini/antigravity-cli/antigravity-oauth-token',opencode:'.local/share/opencode/auth.json'};
 return Boolean(files[agent] && fsSync.existsSync(path.join(home, files[agent])));
}

export function detectAgents(searchPath = THANH_PATH) {
  const specs = [
    { id: 'claude', bin: 'claude', name: 'Claude Code' },
    { id: 'codex', bin: 'codex', name: 'Codex' },
    { id: 'agy', bin: 'agy', name: 'Antigravity (agy)' },
    { id: 'opencode', bin: 'opencode', name: 'OpenCode' }
  ];

  return specs.map((s) => {
    const found = findBinaryInPath(s.bin, searchPath);
    if (!found) {
      return s.id === 'claude'
        ? { id: s.id, name: s.name, available: false, loggedIn: agentLoggedIn(s.id) }
        : { id: s.id, available: false };
    }
    const version = detectBinaryVersion(found);
    return {
      id: s.id,
      name: s.name,
      available: true,
      loggedIn: agentLoggedIn(s.id),
      ...(version ? { version } : {})
    };
  });
}

async function readJsonBody(req, maxBytes = 1024 * 1024) {
  const chunks = [];
  let total = 0;
  for await (const chunk of req) {
    total += chunk.length;
    if (total > maxBytes) {
      throw Object.assign(new Error('Payload too large'), { status: 413 });
    }
    chunks.push(chunk);
  }
  const raw = Buffer.concat(chunks).toString('utf8').trim();
  if (!raw) return {};
  const body = JSON.parse(raw);
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw Object.assign(new Error('JSON object required'), { status: 400 });
  return body;
}

const MIN_FILE_TOKEN_LENGTH = 32;

// Constant-time string comparison; hashing first makes length differences non-observable.
export function safeTokenEqual(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || !a || !b) return false;
  const da = crypto.createHash('sha256').update(a, 'utf8').digest();
  const db = crypto.createHash('sha256').update(b, 'utf8').digest();
  return crypto.timingSafeEqual(da, db);
}

function bearerToken(authHeader) {
  const match = /^Bearer ([^\s]+)$/.exec(String(authHeader || ''));
  return match ? match[1] : '';
}

function sendJson(res, statusCode, payload) {
  const body = Buffer.from(JSON.stringify(payload), 'utf8');
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': body.length,
    'Cache-Control': 'no-store'
  });
  res.end(body);
}

export function createDaemon(options = {}) {
  const sessionsDir =
    options.sessionsDir || process.env.TURBO_ANDROID_SESSIONS_DIR || DEFAULT_SESSIONS_DIR;
  const mcpConfigPath =
    options.mcpConfigPath || process.env.TURBO_ANDROID_MCP_CONFIG || DEFAULT_MCP_CONFIG_PATH;
  const androidTools = options.androidTools || createAndroidTools(options.runner);
  const browserTools = options.browserTools || createBrowserTools();
  const spawnImpl = options.spawn || spawn;
  const approvalTimeoutMs = options.approvalTimeoutMs ?? APPROVAL_TIMEOUT_MS;
  const tokenFromFile = !(options.appToken || options.token);
  const appToken = String(options.appToken || options.token || fsSync.readFileSync(
    options.tokenPath || process.env.TURBO_ANDROID_TOKEN_FILE || DEFAULT_TOKEN_PATH, 'utf8'
  )).trim();
  if (!appToken) throw new Error('App token must not be empty');
  // install.sh writes 32 hex chars; refuse a truncated or hand-edited weak token file.
  if (tokenFromFile && appToken.length < MIN_FILE_TOKEN_LENGTH) {
    throw new Error(`App token file must hold at least ${MIN_FILE_TOKEN_LENGTH} characters`);
  }
  // MCP credentials are derived per session (HMAC of the session id with a per-start secret),
  // so an MCP process holding one session's token cannot act for another session.
  const mcpSecret = crypto.randomBytes(32);
  const mcpTokenFor = (sessionId) =>
    crypto.createHmac('sha256', mcpSecret).update(`mcp-session:${sessionId}`).digest('hex');
  // Returns the live session a bearer MCP token belongs to, or null.
  function mcpTokenSession(token) {
    if (!/^[0-9a-f]{64}$/.test(token)) return null;
    for (const [id, s] of sessions) {
      if (!s.deleted && safeTokenEqual(token, mcpTokenFor(id))) return id;
    }
    return null;
  }
  const auditLog = createAuditLog(options.auditPath || DEFAULT_AUDIT_PATH);

  let cachedAgents = options.agents || null;


  const sessions = new Map();
  // pendingApprovals: approvalId -> { approvalId, session, tool, input, summary, risk, ts, resolve, timer }
  const pendingApprovals = new Map();
  // pendingQuestions: questionId -> { id, session, questions, ts, resolve, timer }
  const pendingQuestions = new Map();
  // pendingPlans: planId -> { id, session, text, steps?, ts, resolve, timer }
  const pendingPlans = new Map();
  // recentlyApproved: key -> expiry timestamp (prevents double-asking when control_request + /internal/tool both run)
  const recentlyApproved = new Map();

  function sessionFilePath(sessionId) {
    return path.join(sessionsDir, `${sessionId}.jsonl`);
  }

  async function ensureSessionsDir() {
    await fs.mkdir(sessionsDir, { recursive: true });
  }

  function appendJsonlLine(sessionId, obj) {
    if (!sessions.has(sessionId) || sessions.get(sessionId).deleted) return;
    try {
      fsSync.mkdirSync(sessionsDir, { recursive: true });
      fsSync.appendFileSync(sessionFilePath(sessionId), `${JSON.stringify(obj)}\n`, 'utf8');
    } catch (err) {
      process.stderr.write(`[turbo-android-d] Failed writing session jsonl: ${err.message}\n`);
    }
  }

  function loadSessionsFromDisk() {
    try {
      if (!fsSync.existsSync(sessionsDir)) return;
      const files = fsSync.readdirSync(sessionsDir).filter((f) => f.endsWith('.jsonl'));
      for (const file of files) {
        const id = file.slice(0, -'.jsonl'.length);
        const fullPath = path.join(sessionsDir, file);
        const content = fsSync.readFileSync(fullPath, 'utf8');
        const lines = content.split(/\r?\n/).filter(Boolean);

        const session = {
          id,
          agent: 'claude',
          title: 'Phiên mới',
          cwd: THANH_HOME,
          model: '',
          effort: '',
          permissionMode: null,
          autoCompact: null,
          state: 'idle',
          createdAt: new Date().toISOString(),
          claudeSessionId: null,
          vendorSessionIds: {},
          events: [],
          nextSeq: 1,
          subscribers: new Set(),
          proc: null,
          stopTimer: null
        };

        for (const line of lines) {
          try {
            const parsed = JSON.parse(line);
            if (parsed._meta) {
              for (const key of ['updatedAt', 'pinned', 'model', 'effort', 'permissionMode', 'autoCompact']) {
                if (parsed[key] !== undefined) session[key] = parsed[key];
              }
              if (parsed.agent) session.agent = parsed.agent;
              if (parsed.title) session.title = parsed.title;
              if (parsed.cwd) session.cwd = parsed.cwd;
              if (parsed.createdAt) session.createdAt = parsed.createdAt;
              if (parsed.vendorSessionIds) Object.assign(session.vendorSessionIds, parsed.vendorSessionIds);
              if (parsed.claudeSessionId) session.vendorSessionIds.claude = parsed.claudeSessionId;
              session.claudeSessionId = session.vendorSessionIds.claude || null;
            } else if (typeof parsed.seq === 'number' && typeof parsed.type === 'string') {
              session.updatedAt = parsed.ts || session.updatedAt;
              if (parsed.type === 'user_text' || (parsed.type === 'assistant_text' && !parsed.partial)) session.messageCount = (session.messageCount || 0) + 1;
              if (parsed.type === 'result') {
                if (Number(parsed.contextTokens) > 0) session.lastContextTokens = Number(parsed.contextTokens);
                if (Number(parsed.contextWindow) > 0) session.lastContextWindow = Number(parsed.contextWindow);
              }
              if (parsed.type === 'todos' && Array.isArray(parsed.items)) {
                session._lastTodosSig = JSON.stringify(parsed.items);
              }
              session.events.push(parsed);
              if (session.events.length > 500) session.events.shift();
              if (parsed.seq >= session.nextSeq) {
                session.nextSeq = parsed.seq + 1;
              }
            }
          } catch {
            // ignore corrupted line
          }
        }

        if (session.agent === 'claude') session.claudeCostCumulative = normalizeClaudeResultCosts(session.events);
        sessions.set(id, session);
      }
    } catch (err) {
      process.stderr.write(`[turbo-android-d] Error loading sessions: ${err.message}\n`);
    }
  }

  function saveClaudeLimits(info) {
    try {
      const file = path.join(path.dirname(sessionsDir), 'claude-limits.json');
      fsSync.writeFileSync(file, JSON.stringify({ capturedAt: new Date().toISOString(), info }), { mode: 0o600 });
    } catch { /* usage page falls back to "no snapshot yet" */ }
  }

  function hasPendingApproval(sessionId) {
    for (const entry of pendingApprovals.values()) {
      if (entry.session === sessionId) return true;
    }
    return false;
  }

  function hasPendingInteraction(sessionId) {
    if (hasPendingApproval(sessionId)) return true;
    for (const entry of pendingQuestions.values()) {
      if (entry.session === sessionId) return true;
    }
    for (const entry of pendingPlans.values()) {
      if (entry.session === sessionId) return true;
    }
    return false;
  }

  function emitEvent(session, payload) {
    if (session.deleted) return;
    if (payload.type === 'user_text') {
      session.compactedSinceLastTurn = false;
    }
    if (payload.type === 'status' && payload.state === 'idle' && session._pendingAutoCompact) {
      const pending = session._pendingAutoCompact;
      session._pendingAutoCompact = null;
      runSessionCompact(session, { auto: true, ...pending }).catch(() => {});
      return session.events.at(-1);
    }
    session.updatedAt = new Date().toISOString();
    if (payload.type === 'user_text' || (payload.type === 'assistant_text' && !payload.partial)) session.messageCount = (session.messageCount || 0) + 1;
    const event = {
      seq: session.nextSeq++,
      ts: new Date().toISOString(),
      session: session.id,
      ...payload
    };
    session.events.push(event);
    if (session.events.length > 500) session.events.shift();
    if (payload.type === 'rate_limit' && payload.info) saveClaudeLimits(payload.info);
    appendJsonlLine(session.id, event);

    if (event.type === 'status' && event.state) {
      session.state = event.state;
    }
    v4?.notify(session, event);
    v5?.notify(session, event);

    const sseChunk = formatSseEvent(event);
    for (const res of session.subscribers) {
      try {
        if (!res.write(sseChunk)) { res.destroy(); session.subscribers.delete(res); }
      } catch {
        session.subscribers.delete(res);
      }
    }

    if (event.type === 'result') {
      if (Number(event.contextTokens) > 0) session.lastContextTokens = Number(event.contextTokens);
      if (Number(event.contextWindow) > 0) session.lastContextWindow = Number(event.contextWindow);
      if (
        !session._compacting &&
        !session.compactedSinceLastTurn &&
        !hasPendingInteraction(session.id) &&
        Number(event.contextTokens) > 0 &&
        Number(event.contextWindow) > 0 &&
        (session.agent !== 'agy' || agySupportsCompact(session))
      ) {
        const ac = effectiveAutoCompact(session);
        const ratio = (Number(event.contextTokens) / Number(event.contextWindow)) * 100;
        if (ac.enabled && ratio >= ac.percent) {
          session._pendingAutoCompact = {
            before: Number(event.contextTokens),
            ratio: Math.round(ratio),
            percent: ac.percent
          };
          queueMicrotask(() => {
            if (session._pendingAutoCompact && !session.deleted) {
              const p = session._pendingAutoCompact;
              session._pendingAutoCompact = null;
              runSessionCompact(session, { auto: true, ...p }).catch(() => {});
            }
          });
        }
      }
    }

    return event;
  }

  function saveSessionMeta(session) {
    if (session.deleted) return;
    appendJsonlLine(session.id, {
      _meta: true,
      id: session.id,
      agent: session.agent,
      title: session.title,
      cwd: session.cwd,
      createdAt: session.createdAt,
      updatedAt: session.updatedAt || session.createdAt,
      pinned: Boolean(session.pinned),
      model: session.model || '',
      effort: session.effort || '',
      permissionMode: session.permissionMode ?? null,
      autoCompact: session.autoCompact ?? null,
      claudeSessionId: session.claudeSessionId,
      vendorSessionIds: session.vendorSessionIds
    });
  }

  function markRecentlyApproved(sessionId, tool, input) {
    const normTool = normalizeToolName(tool).replace(/^mcp__android__/, '');
    const key = `${sessionId}:${effectivePermissionMode(sessions.get(sessionId))}:${normTool}:${JSON.stringify(input ?? {})}`;
    for (const [oldKey, expires] of recentlyApproved) if (expires <= Date.now()) recentlyApproved.delete(oldKey);
    if (recentlyApproved.size >= 1024) recentlyApproved.delete(recentlyApproved.keys().next().value);
    recentlyApproved.set(key, Date.now() + 30000);
  }

  function consumeRecentlyApproved(sessionId, tool, input) {
    const normTool = normalizeToolName(tool).replace(/^mcp__android__/, '');
    const key = `${sessionId}:${effectivePermissionMode(sessions.get(sessionId))}:${normTool}:${JSON.stringify(input ?? {})}`;
    for (const [oldKey, expires] of recentlyApproved) if (expires <= Date.now()) recentlyApproved.delete(oldKey);
    const exp = recentlyApproved.get(key);
    if (exp && exp > Date.now()) {
      recentlyApproved.delete(key);
      return true;
    }
    return false;
  }

  function requestUserApproval(session, { tool, input, summary, risk = 'medium' }) {
    const approvalId = `appr_${crypto.randomUUID().replace(/-/g, '').slice(0, 12)}`;
    const ts = new Date().toISOString();
    const mode = effectivePermissionMode(session);
    auditLog.append({ type: 'approval_requested', session: session.id, tool,
      decision: 'ask', by: 'policy', summary: summary || summarizeToolUse(tool, input) });

    emitEvent(session, {
      type: 'approval_request',
      mode,
      approvalId,
      tool,
      input,
      summary: summary || summarizeToolUse(tool, input),
      risk
    });

    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        if (!pendingApprovals.has(approvalId)) return;
        auditLog.append({ type: 'approval_resolved', session: session.id, tool,
          decision: 'deny', by: 'policy', summary: summary || summarizeToolUse(tool, input) });
        pendingApprovals.delete(approvalId);
        emitEvent(session, {
          type: 'approval_resolved',
          approvalId,
          decision: 'deny',
          by: 'policy'
        });
        resolve({
          decision: 'deny',
          by: 'policy',
          message: 'Người dùng không trả lời'
        });
      }, approvalTimeoutMs);

      if (typeof timer.unref === 'function') {
        timer.unref();
      }

      pendingApprovals.set(approvalId, {
        approvalId,
        session: session.id,
        tool,
        input,
        summary: summary || summarizeToolUse(tool, input),
        risk,
        mode,
        ts,
        timer,
        resolve: (decision, by = 'user', message = '') => {
          auditLog.append({ type: 'approval_resolved', session: session.id, tool,
            decision, by, summary: summary || summarizeToolUse(tool, input) });
          clearTimeout(timer);
          pendingApprovals.delete(approvalId);
          emitEvent(session, {
            type: 'approval_resolved',
            approvalId,
            decision,
            by
          });
          if (decision === 'allow') {
            markRecentlyApproved(session.id, tool, input);
          }
          resolve({
            decision,
            by,
            message:
              message ||
              (decision === 'allow' ? '' : 'Người dùng từ chối')
          });
        }
      });
    });
  }

  function normalizeQuestionList(rawQuestions) {
    if (!Array.isArray(rawQuestions)) return [];
    return rawQuestions
      .filter((q) => q && typeof q === 'object')
      .map((q, idx) => {
        const question = String(q.question || q.prompt || q.title || `Câu hỏi ${idx + 1}`);
        const header = typeof q.header === 'string' && q.header.trim() ? q.header.trim() : undefined;
        const options = Array.isArray(q.options)
          ? q.options
              .filter((o) => o && typeof o === 'object' && typeof o.label === 'string')
              .map((o) => ({
                label: o.label,
                ...(typeof o.description === 'string' && o.description ? { description: o.description } : {})
              }))
          : [];
        return {
          ...(typeof q.id === 'string' && q.id ? { id: q.id } : {}),
          question,
          ...(header ? { header } : {}),
          options,
          multiSelect: Boolean(q.multiSelect)
        };
      });
  }

  function requestUserQuestion(session, { questions = [] } = {}) {
    const id = `q_${crypto.randomUUID().replace(/-/g, '').slice(0, 12)}`;
    const ts = new Date().toISOString();
    const normalized = normalizeQuestionList(questions);

    emitEvent(session, {
      type: 'question',
      id,
      questions: normalized
    });

    return new Promise((resolve) => {
      let settled = false;
      const finish = ({ cancelled = false, answers = {}, reason = '' } = {}) => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        pendingQuestions.delete(id);
        emitEvent(session, {
          type: 'question_resolved',
          id,
          ...(cancelled ? { cancelled: true } : {})
        });
        resolve({ cancelled, answers, reason });
      };

      const timer = setTimeout(() => {
        if (!pendingQuestions.has(id)) return;
        finish({ cancelled: true, reason: 'Người dùng không trả lời' });
      }, approvalTimeoutMs);

      if (typeof timer.unref === 'function') {
        timer.unref();
      }

      pendingQuestions.set(id, {
        id,
        session: session.id,
        questions: normalized,
        ts,
        timer,
        resolve: finish
      });
    });
  }

  function cancelSessionQuestions(sessionId, reason = 'Phiên đã dừng') {
    for (const entry of Array.from(pendingQuestions.values())) {
      if (entry.session === sessionId) {
        entry.resolve({ cancelled: true, reason });
      }
    }
  }

  function parsePlanApprovalMode(rawMode) {
    if (rawMode === undefined || rawMode === null || rawMode === '') return 'accept-edits';
    if (typeof rawMode !== 'string') throw Object.assign(new Error('Invalid mode'), { status: 400 });
    const aliases = {
      acceptEdits: 'accept-edits',
      bypassPermissions: 'bypass',
      strict: 'manual',
      easy: 'auto',
      default: 'auto'
    };
    const mapped = aliases[rawMode] || rawMode;
    if (!PERMISSION_MODES.includes(mapped)) {
      throw Object.assign(new Error('Invalid mode'), { status: 400 });
    }
    return mapped;
  }

  function requestPlanDecision(session, { text = '', steps } = {}) {
    const id = `plan_${crypto.randomUUID().replace(/-/g, '').slice(0, 12)}`;
    const ts = new Date().toISOString();
    const planText = String(text ?? '');
    const normalizedSteps = Array.isArray(steps) && steps.length > 0 ? steps : undefined;

    auditLog.append({
      type: 'plan_proposed',
      session: session.id,
      tool: 'ExitPlanMode',
      decision: 'ask',
      by: 'policy',
      summary: summarizeToolUse('ExitPlanMode')
    });

    emitEvent(session, {
      type: 'plan_proposed',
      id,
      text: planText,
      ...(normalizedSteps ? { steps: normalizedSteps } : {})
    });

    return new Promise((resolve) => {
      let settled = false;
      const finish = (decision, { mode, feedback = '', cancelled = false, reason = '' } = {}) => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        pendingPlans.delete(id);

        let appliedMode;
        if (decision === 'approve' && !cancelled) {
          appliedMode = parsePlanApprovalMode(mode);
          session.permissionMode = appliedMode;
          session.updatedAt = new Date().toISOString();
          saveSessionMeta(session);
        }

        auditLog.append({
          type: 'plan_resolved',
          session: session.id,
          tool: 'ExitPlanMode',
          decision,
          by: cancelled ? 'policy' : 'user',
          summary: summarizeToolUse('ExitPlanMode')
        });

        emitEvent(session, {
          type: 'plan_resolved',
          id,
          decision,
          ...(appliedMode ? { mode: appliedMode } : {}),
          ...(cancelled ? { cancelled: true } : {})
        });

        resolve({
          decision,
          mode: appliedMode,
          feedback: String(feedback || ''),
          cancelled,
          reason
        });
      };

      const timer = setTimeout(() => {
        if (!pendingPlans.has(id)) return;
        finish('reject', { cancelled: true, reason: 'Người dùng không trả lời' });
      }, approvalTimeoutMs);

      if (typeof timer.unref === 'function') {
        timer.unref();
      }

      pendingPlans.set(id, {
        id,
        session: session.id,
        text: planText,
        ...(normalizedSteps ? { steps: normalizedSteps } : {}),
        ts,
        timer,
        resolve: finish
      });
    });
  }

  function cancelSessionPlans(sessionId, reason = 'Phiên đã dừng') {
    for (const entry of Array.from(pendingPlans.values())) {
      if (entry.session === sessionId) {
        entry.resolve('reject', { cancelled: true, reason });
      }
    }
  }

  function cancelSessionApprovals(sessionId, reason = 'Phiên đã dừng') {
    for (const [, entry] of pendingApprovals.entries()) {
      if (entry.session === sessionId) {
        entry.resolve('deny', 'policy', reason);
      }
    }
    cancelSessionQuestions(sessionId, reason);
    cancelSessionPlans(sessionId, reason);
  }

  function stopSession(session) {
    session.turnEpoch = (session.turnEpoch || 0) + 1;
    cancelSessionApprovals(session.id, 'Người dùng đã bấm Dừng');
    for (const key of recentlyApproved.keys()) {
      if (key.startsWith(`${session.id}:`)) recentlyApproved.delete(key);
    }

    const hasRunningProc = Boolean(session.proc && session.proc.exitCode === null);
    if (!hasRunningProc && session.agent !== 'opencode') {
      adapters[session.agent]?.stop(session);
      if (session.state !== 'idle') {
        emitEvent(session, {
          type: 'status',
          state: 'idle',
          detail: 'Đã dừng'
        });
      }
      return;
    }

    if (session.state !== 'idle') {
      emitEvent(session, {
        type: 'status',
        state: 'stopping',
        detail: 'Đang dừng...'
      });
    }

    adapters[session.agent]?.stop(session);
  }

  const v2 = createV2({ options, sessions, sessionsDir, mcpConfigPath, readBody: readJsonBody, sendJson, saveSessionMeta, stopSession,
    forgetSession: session => adapters[session.agent]?.forget?.(session),
    applyLiveSessionConfig: session => adapters[session.agent]?.applyLiveConfig?.(session),
    isLoggedIn: options.isAgentLoggedIn || ((agent) => agentLoggedIn(agent, options.home)) });

  function effectivePermissionMode(session) {
    return session?.permissionMode ?? v2.settings.permissionMode ?? 'auto';
  }

  function effectiveAutoCompact(session) {
    return v2.effectiveAutoCompact(session);
  }

  const v3 = createV3({ options, v2, sessionsDir, readBody: readJsonBody, sendJson, auditLog });
  const v4 = createV4({ options, v2, sessions, readBody: readJsonBody, sendJson, getAdapter: (agent) => adapters[agent] });

  async function runSessionCompact(session, { auto = false, before, ratio, percent } = {}) {
    if (!session || session.deleted) return { ok: false, skipped: true };
    if (session._compacting) return { ok: false, skipped: true };
    if (hasPendingInteraction(session.id)) {
      if (!auto) throw Object.assign(new Error('Cannot compact while an approval is pending'), { status: 409 });
      return { ok: false, skipped: true };
    }
    const adapter = adapters[session.agent];
    if (!adapter?.compact) {
      return { ok: false, skipped: true };
    }
    if (session.agent === 'agy' && !agySupportsCompact(session)) {
      return { ok: false, skipped: true };
    }

    const beforeTokens = Number(before ?? session.lastContextTokens ?? 0);
    const ac = effectiveAutoCompact(session);
    const pct = Number(percent ?? ac.percent ?? 75);
    const computedRatio = ratio !== undefined
      ? ratio
      : (beforeTokens > 0 && Number(session.lastContextWindow) > 0
          ? Math.round((beforeTokens / Number(session.lastContextWindow)) * 100)
          : null);
    const detail = computedRatio !== null
      ? `Đang thu gọn ngữ cảnh (${computedRatio}% ≥ ${pct}%)`
      : 'Đang thu gọn ngữ cảnh...';

    session._compacting = true;
    session.compactedSinceLastTurn = true;
    emitEvent(session, {
      type: 'status',
      state: 'compacting',
      detail
    });

    try {
      const res = (await adapter.compact(session, { auto })) || {};
      if (res.skipped) {
        session._compacting = false;
        emitEvent(session, {
          type: 'status',
          state: 'idle',
          detail: 'Hoàn tất'
        });
        return { ok: true, skipped: true };
      }
      const afterTokens = Number(res.after);
      const hasAfter = Number.isFinite(afterTokens) && afterTokens > 0;
      if (hasAfter) session.lastContextTokens = afterTokens;
      const compactedEvent = {
        type: 'compacted',
        before: beforeTokens,
        ...(hasAfter ? { after: afterTokens } : {})
      };
      emitEvent(session, compactedEvent);
      session._compacting = false;
      emitEvent(session, {
        type: 'status',
        state: 'idle',
        detail: 'Hoàn tất'
      });
      return { ok: true, before: beforeTokens, ...(hasAfter ? { after: afterTokens } : {}) };
    } catch (err) {
      session._compacting = false;
      emitEvent(session, { type: 'error', message: err?.message || String(err) });
      emitEvent(session, { type: 'status', state: 'idle', detail: 'Hoàn tất' });
      if (!auto) throw err;
      return { ok: false, error: err?.message || String(err) };
    }
  }

  async function startSessionTurn(session, text) {
    if (session.agent === 'gemini') {
      const msg = 'Gemini CLI đã ngừng cho tài khoản cá nhân, hãy mở phiên mới với Antigravity';
      emitEvent(session, { type: 'error', message: msg });
      throw Object.assign(new Error(msg), { status: 400 });
    }
    if (!adapters[session.agent]) {
      throw Object.assign(new Error('Unsupported agent'), { status: 400 });
    }
    if ((session.agent !== 'claude' && ['running', 'stopping'].includes(session.state)) || session.state === 'compacting' || session._compacting) {
      throw Object.assign(new Error(`${session.agent} is busy; stop or wait for the current turn`), { status: 409 });
    }
    if (session.preparing) {
      throw Object.assign(new Error('Session is preparing a turn'), { status: 409 });
    }
    session.compactedSinceLastTurn = false;
    session.preparing = true;
    const epoch = session.turnEpoch || 0;
    try { await v2.prepareSession(); } finally { session.preparing = false; }
    if (session.deleted) {
      throw Object.assign(new Error('Session was deleted'), { status: 404 });
    }
    if ((session.turnEpoch || 0) !== epoch) {
      throw Object.assign(new Error('Turn was stopped during preparation'), { status: 409 });
    }

    if (session.title === 'Phiên mới') {
      session.title = Array.from(text.replace(/\s+/g, ' ')).slice(0, 60).join('');
      saveSessionMeta(session);
    }

    const userEv = emitEvent(session, {
      type: 'user_text',
      text
    });

    const runningDetail = {
      claude: 'Đang chạy Claude Code...',
      codex: 'Đang chạy Codex...',
      agy: 'Đang chạy Antigravity...',
      opencode: 'Đang chạy OpenCode...'
    }[session.agent] || `Đang chạy ${session.agent}...`;

    emitEvent(session, {
      type: 'status',
      state: 'running',
      detail: runningDetail
    });

    try {
      Promise.resolve(adapters[session.agent].send(session, text)).catch(err => {
        emitEvent(session, { type: 'error', message: err.message });
        emitEvent(session, { type: 'status', state: 'error' });
      });
    } catch (err) {
      emitEvent(session, { type: 'error', message: err.message });
      emitEvent(session, { type: 'status', state: 'error' });
    }
    return userEv;
  }

  const v5 = createV5({
    options,
    v2,
    v4,
    sessions,
    sessionsDir,
    readBody: readJsonBody,
    sendJson,
    auditLog,
    emitEvent,
    saveSessionMeta,
    startSessionTurn
  });

  const adapterContext = { mcpConfigPath, mcpTokenFor, spawnImpl, isTestSpawn: Boolean(options.spawn), emitEvent, saveSessionMeta, appendJsonlLine,
    auditLog, cancelSessionApprovals, cancelSessionQuestions, cancelSessionPlans,
    markRecentlyApproved, requestUserApproval, requestUserQuestion, requestPlanDecision,
    effectivePermissionMode, effectiveAutoCompact, settings: () => v2.settings,
    beforeFileEdit: v5.beforeFileEdit, afterFileEdit: v5.afterFileEdit,
    beforeCodexFileChange: v5.beforeCodexFileChange, afterCodexFileChange: v5.afterCodexFileChange,
    flushSessionEdits: v5.flushSessionEdits,
    isLoggedIn: options.isAgentLoggedIn || ((agent) => agentLoggedIn(agent, options.home)),
    adapterConfig: v2.adapterConfig,
    opencodeTurnTimeoutMs: options.opencodeTurnTimeoutMs,
    opencodePort: options.opencodePort, opencodeBaseUrl: options.opencodeBaseUrl, opencodeIdleMs: options.opencodeIdleMs };
  const adapters = {
    claude: createClaudeAdapter(adapterContext),
    codex: createCodexAdapter(adapterContext),
    agy: createAgyAdapter(adapterContext),
    opencode: createOpenCodeAdapter(adapterContext)
  };

  const attachedUpgradeServers = new WeakSet();
  function handleUpgrade(req, socket, head) {
    return v5.handleUpgrade(req, socket, head, {
      isAppToken: (token) => safeTokenEqual(token, appToken),
      isMcpToken: (token) => Boolean(mcpTokenSession(token))
    });
  }

  async function handleRequest(req, res) {
    const srv = req.socket?.server;
    if (srv && !attachedUpgradeServers.has(srv)) {
      attachedUpgradeServers.add(srv);
      if (!srv.listeners('upgrade').includes(handleUpgrade)) {
        srv.on('upgrade', handleUpgrade);
      }
    }
    const presented = bearerToken(req.headers.authorization);
    // Set only when the request carries a valid per-session MCP token; /internal/tool then
    // requires X-Turbo-Session to name that same session.
    let mcpSession = null;
    try {
      // Host is untrusted and is not needed to route local API paths.
      const url = new URL(req.url || '/', 'http://127.0.0.1');
      const pathname = url.pathname;
      const method = req.method || 'GET';
      if (!safeTokenEqual(presented, appToken)) {
        mcpSession = mcpTokenSession(presented);
        if (!mcpSession) {
          sendJson(res, 401, { error: 'Unauthorized' });
          return;
        }
        if (method !== 'POST' || pathname !== '/internal/tool') {
          auditLog.append({ type: 'mcp_token_forbidden',
            session: mcpSession, decision: 'deny', by: 'policy',
            summary: oneLine(`${method} ${pathname}`) });
          sendJson(res, 403, { error: 'Forbidden: MCP token is restricted to POST /internal/tool' });
          return;
        }
      }

      if (await v2.handle(req, res, url)) return;
      if (await v3.handle(req, res, url)) return;
      if (await v4.handle(req, res, url)) return;
      if (await v5.handle(req, res, url)) return;

      if (method === 'GET' && pathname === '/api/browser') {
        sendJson(res, 200, { enabled: Boolean(v2.settings.browserEnabled), ...(await browserTools.status()) });
        return;
      }

      if (method === 'GET' && pathname === '/api/audit/verify') {
        sendJson(res, 200, auditLog.verifyAuditChain());
        return;
      }

      // GET /api/health
      if (method === 'GET' && pathname === '/api/health') {
        if (!cachedAgents) {
          cachedAgents = detectAgents(THANH_PATH);
        }
        sendJson(res, 200, {
          ok: true,
          version: DAEMON_VERSION,
          agents: cachedAgents.map((agent) => ({ ...agent, loggedIn: adapterContext.isLoggedIn(agent.id) }))
        });
        return;
      }

      // POST /api/sessions
      if (method === 'POST' && pathname === '/api/sessions') {
        const body = await readJsonBody(req);
        const agent = body.agent || v2.settings.defaultAgent;
        if (!Object.hasOwn(adapters, agent)) { sendJson(res, 400, { error: 'Unsupported agent' }); return; }
        if (body.model !== undefined && (typeof body.model !== 'string' || body.model.length > 200 || /[\0\r\n]/.test(body.model))) { sendJson(res, 400, { error: 'Invalid model' }); return; }
        if (body.cwd !== undefined && (typeof body.cwd !== 'string' || !body.cwd || /[\0\r\n]/.test(body.cwd))) { sendJson(res, 400, { error: 'Invalid cwd' }); return; }
        const model = body.model !== undefined
          ? (body.model && body.model !== 'default' ? body.model : '')
          : v2.modelFor(agent);
        const effort = body.effort !== undefined
          ? v2.validateEffortFor(agent, body.model || model || 'default', body.effort)
          : v2.effortFor(agent);
        let permissionMode = null;
        if (body.permissionMode !== undefined) {
          if (body.permissionMode === null || body.permissionMode === '' || body.permissionMode === 'default') {
            permissionMode = null;
          } else if (PERMISSION_MODES.includes(body.permissionMode)) {
            permissionMode = body.permissionMode;
          } else {
            sendJson(res, 400, { error: 'Invalid permissionMode' });
            return;
          }
        }
        let autoCompact = null;
        if (body.autoCompact !== undefined) {
          autoCompact = body.autoCompact === null ? null : v2.validateAutoCompact(body.autoCompact, 'autoCompact');
        }
        const id = crypto.randomUUID();
        const session = {
          id,
          agent,
          model,
          effort,
          permissionMode,
          autoCompact,
          pinned: false,
          updatedAt: new Date().toISOString(),
          messageCount: 0,
          title: String(body.title || 'Phiên mới'),
          cwd: String(body.cwd || v2.settings.defaultCwd),
          state: 'idle',
          createdAt: new Date().toISOString(),
          claudeSessionId: null,
          vendorSessionIds: {},
          events: [],
          nextSeq: 1,
          subscribers: new Set(),
          proc: null,
          stopTimer: null
        };
        await ensureSessionsDir();
        sessions.set(id, session);
        saveSessionMeta(session);
        sendJson(res, 200, sessionSummary(session));
        return;
      }

      // POST /api/sessions/:id/compact
      const compactMatch = pathname.match(/^\/api\/sessions\/([^/]+)\/compact$/);
      if (method === 'POST' && compactMatch) {
        const sessionId = decodeURIComponent(compactMatch[1]);
        const session = sessions.get(sessionId);
        if (!session) {
          sendJson(res, 404, { error: 'Session not found' });
          return;
        }
        if (hasPendingInteraction(session.id) || session._compacting || ['running', 'stopping', 'compacting'].includes(session.state)) {
          sendJson(res, 409, { error: 'Session is busy or waiting for approval' });
          return;
        }
        const outcome = await runSessionCompact(session, { auto: false });
        sendJson(res, 200, outcome);
        return;
      }

      // POST /api/sessions/:id/messages
      const msgMatch = pathname.match(/^\/api\/sessions\/([^/]+)\/messages$/);
      if (method === 'POST' && msgMatch) {
        const sessionId = decodeURIComponent(msgMatch[1]);
        const session = sessions.get(sessionId);
        if (!session) {
          sendJson(res, 404, { error: 'Session not found' });
          return;
        }
        const body = await readJsonBody(req);
        const text = v4.withAttachments(body);
        if (!text) {
          sendJson(res, 400, { error: 'text is required' });
          return;
        }

        const userEv = await startSessionTurn(session, text);
        sendJson(res, 202, { ok: true, seq: userEv.seq });
        return;
      }

      // GET /api/sessions/:id/events?after=<seq>
      const eventsMatch = pathname.match(/^\/api\/sessions\/([^/]+)\/events$/);
      if (method === 'GET' && eventsMatch) {
        const sessionId = decodeURIComponent(eventsMatch[1]);
        const session = sessions.get(sessionId);
        if (!session) {
          sendJson(res, 404, { error: 'Session not found' });
          return;
        }

        const afterParam = url.searchParams.get('after');
        const afterSeq = afterParam !== null ? Number(afterParam) || 0 : 0;

        // Read the replay before sending headers: a missing/unreadable JSONL must become a JSON
        // error, not a throw after writeHead (ERR_HTTP_HEADERS_SENT would take the daemon down).
        let replay = session.events;
        if (afterSeq < (session.events[0]?.seq || 1) - 1) {
          let raw;
          try {
            raw = fsSync.readFileSync(sessionFilePath(session.id), 'utf8');
          } catch (err) {
            if (err.code !== 'ENOENT') {
              sendJson(res, 500, { error: 'Session history is unreadable' });
              return;
            }
            raw = '';
          }
          const fromDisk = raw.split(/\r?\n/).flatMap((line) => {
            try { const ev = JSON.parse(line); return typeof ev?.seq === 'number' ? [ev] : []; } catch { return []; }
          });
          // Fall back to the in-memory tail when the file is gone (deleted/rotated).
          replay = fromDisk.length ? fromDisk : session.events;
        }

        res.writeHead(200, {
          'Content-Type': 'text/event-stream; charset=utf-8',
          'Cache-Control': 'no-cache, no-transform',
          Connection: 'keep-alive',
          'X-Accel-Buffering': 'no'
        });
        if (session.agent === 'claude' && replay !== session.events) normalizeClaudeResultCosts(replay);
        for (const ev of replay) {
          if (ev.seq > afterSeq) {
            res.write(formatSseEvent(ev));
          }
        }

        session.subscribers.add(res);
        const hbTimer = setInterval(() => {
          try {
            res.write(formatSseComment('heartbeat'));
          } catch {
            clearInterval(hbTimer);
            session.subscribers.delete(res);
          }
        }, 15000);

        if (typeof hbTimer.unref === 'function') {
          hbTimer.unref();
        }

        req.on('close', () => {
          clearInterval(hbTimer);
          session.subscribers.delete(res);
        });
        return;
      }

      // POST /api/sessions/:id/questions/:qid
      const questionMatch = pathname.match(/^\/api\/sessions\/([^/]+)\/questions\/([^/]+)$/);
      if (method === 'POST' && questionMatch) {
        const sessionId = decodeURIComponent(questionMatch[1]);
        const qid = decodeURIComponent(questionMatch[2]);
        const session = sessions.get(sessionId);
        if (!session) {
          sendJson(res, 404, { error: 'Session not found' });
          return;
        }
        const pending = pendingQuestions.get(qid);
        if (!pending || pending.session !== session.id) {
          sendJson(res, 404, { error: 'Question not found' });
          return;
        }
        const body = await readJsonBody(req);
        if (!body.answers || typeof body.answers !== 'object' || Array.isArray(body.answers)) {
          sendJson(res, 400, { error: 'answers object is required' });
          return;
        }
        pending.resolve({ cancelled: false, answers: body.answers });
        sendJson(res, 200, { ok: true, id: qid });
        return;
      }

      // POST /api/sessions/:id/plans/:pid
      const planMatch = pathname.match(/^\/api\/sessions\/([^/]+)\/plans\/([^/]+)$/);
      if (method === 'POST' && planMatch) {
        const sessionId = decodeURIComponent(planMatch[1]);
        const pid = decodeURIComponent(planMatch[2]);
        const session = sessions.get(sessionId);
        if (!session) {
          sendJson(res, 404, { error: 'Session not found' });
          return;
        }
        const pending = pendingPlans.get(pid);
        if (!pending || pending.session !== session.id) {
          sendJson(res, 404, { error: 'Plan not found' });
          return;
        }
        const body = await readJsonBody(req);
        const decision = body.decision;
        if (decision !== 'approve' && decision !== 'reject') {
          sendJson(res, 400, { error: 'decision must be approve or reject' });
          return;
        }
        if (body.feedback !== undefined && body.feedback !== null && (typeof body.feedback !== 'string' || body.feedback.length > 16384)) {
          sendJson(res, 400, { error: 'Invalid feedback' });
          return;
        }
        const nextMode = decision === 'approve' ? parsePlanApprovalMode(body.mode) : undefined;
        pending.resolve(decision, { mode: nextMode, feedback: body.feedback || '' });
        sendJson(res, 200, { ok: true, id: pid, decision, ...(nextMode ? { mode: nextMode } : {}) });
        return;
      }

      // POST /api/sessions/:id/stop
      const stopMatch = pathname.match(/^\/api\/sessions\/([^/]+)\/stop$/);
      if (method === 'POST' && stopMatch) {
        const sessionId = decodeURIComponent(stopMatch[1]);
        const session = sessions.get(sessionId);
        if (!session) {
          sendJson(res, 404, { error: 'Session not found' });
          return;
        }
        stopSession(session);
        sendJson(res, 200, { ok: true });
        return;
      }

      // GET /api/approvals
      if (method === 'GET' && pathname === '/api/approvals') {
        const list = Array.from(pendingApprovals.values()).map((a) => ({
          approvalId: a.approvalId,
          session: a.session,
          tool: a.tool,
          input: a.input,
          summary: a.summary,
          risk: a.risk,
          mode: a.mode,
          ts: a.ts
        }));
        sendJson(res, 200, list);
        return;
      }

      // POST /api/approvals/:approvalId
      const apprMatch = pathname.match(/^\/api\/approvals\/([^/]+)$/);
      if (method === 'POST' && apprMatch) {
        const approvalId = decodeURIComponent(apprMatch[1]);
        const pending = pendingApprovals.get(approvalId);
        if (!pending) {
          sendJson(res, 404, { error: 'Approval not found' });
          return;
        }
        const body = await readJsonBody(req);
        const decision = body.decision === 'allow' ? 'allow' : 'deny';
        pending.resolve(decision, 'user');
        sendJson(res, 200, { ok: true, approvalId, decision });
        return;
      }

      // GET /api/screen.png?max=720
      if (method === 'GET' && pathname === '/api/screen.png') {
        const maxSide = Number(url.searchParams.get('max')) || 720;
        const pngBuffer = await androidTools.captureScreenPng(maxSide);
        auditLog.append({ type: 'tool_executed', tool: 'screenshot', decision: 'allow',
          by: 'user', summary: summarizeToolUse('screenshot') });
        res.writeHead(200, {
          'Content-Type': 'image/png',
          'Content-Length': pngBuffer.length,
          'Cache-Control': 'no-store'
        });
        res.end(pngBuffer);
        return;
      }

      // POST /internal/tool
      if (method === 'POST' && pathname === '/internal/tool') {
        const sessionId = String(req.headers['x-turbo-session'] || '');
        const activeSession = sessions.get(sessionId);
        if (!activeSession || activeSession.deleted) {
          sendJson(res, sessionId ? 404 : 400, { error: 'X-Turbo-Session must identify an existing session' });
          return;
        }
        if (mcpSession && mcpSession !== sessionId) {
          auditLog.append({ type: 'mcp_token_forbidden', session: mcpSession, decision: 'deny', by: 'policy',
            summary: oneLine(`X-Turbo-Session ${sessionId} does not match token session`) });
          sendJson(res, 403, { error: 'Forbidden: MCP token belongs to a different session' });
          return;
        }
        const body = await readJsonBody(req);
        const name = normalizeToolName(body.name).replace(/^mcp__android__/, '');
        const args = body.args && typeof body.args === 'object' ? body.args : {};
        const fullToolName = name.startsWith('mcp__android__')
          ? name
          : `mcp__android__${name}`;

        // The MCP server asks which optional tool groups to list for this session.
        if (name === '__tools') {
          sendJson(res, 200, { content: [{ type: 'text', text: JSON.stringify({ browser: Boolean(v2.settings.browserEnabled) }) }] });
          return;
        }
        const browserTool = isBrowserTool(name);
        if (browserTool && !v2.settings.browserEnabled) {
          sendJson(res, 200, {
            content: [{ type: 'text', text: 'Điều khiển trình duyệt đang tắt. Người dùng bật ở Cài đặt → Trình duyệt.' }],
            isError: true
          });
          return;
        }

        const policy = evaluatePolicy(fullToolName, args, {
          cwd: activeSession.cwd,
          mode: effectivePermissionMode(activeSession)
        });

        if (policy.decision === 'deny') {
          auditLog.append({ type: 'policy_deny', session: activeSession.id, tool: fullToolName,
            decision: 'deny', by: 'policy', summary: policy.summary });
          sendJson(res, 200, {
            content: [
              {
                type: 'text',
                text: policy.reason || 'Bị chặn bởi chính sách an toàn.'
              }
            ],
            isError: true
          });
          return;
        }

        if (policy.decision === 'ask' && !consumeRecentlyApproved(activeSession.id, fullToolName, args)) {
          const resolution = await requestUserApproval(activeSession, {
            tool: fullToolName,
            input: args,
            summary: policy.summary,
            risk: policy.risk || 'high'
          });

          if (resolution.decision !== 'allow') {
            sendJson(res, 200, {
              content: [
                {
                  type: 'text',
                  text: `Đã từ chối thực thi ${name}: ${resolution.message || 'Người dùng từ chối'}`
                }
              ],
              isError: true
            });
            return;
          }
          // This approval was requested here; consume it now so a second call asks again.
          consumeRecentlyApproved(activeSession.id, fullToolName, args);
        }

        const result = browserTool
          ? await browserTools.executeTool(name, args)
          : await androidTools.executeTool(name, args);
        auditLog.append({ type: result.decision === 'deny' ? 'policy_deny' : 'tool_executed',
          session: activeSession.id, tool: fullToolName,
          decision: result.decision === 'deny' ? 'deny' : result.isError ? 'error' : 'allow',
          by: 'policy', summary: policy.summary });
        sendJson(res, 200, {
          content: result.content,
          isError: Boolean(result.isError)
        });
        return;
      }

      sendJson(res, 404, { error: `Not found: ${method} ${pathname}` });
    } catch (err) {
      if (err?.code === 'POLICY_DENY') {
        auditLog.append({ type: 'policy_deny', tool: 'screenshot', decision: 'deny',
          by: 'policy', summary: summarizeToolUse('screenshot') });
      }
      if (res.headersSent) {
        // Streaming already started: a second writeHead would throw ERR_HTTP_HEADERS_SENT.
        process.stderr.write(`[turbo-android-d] Error after headers sent: ${err?.message || err}\n`);
        try { res.end(); } catch {}
        return;
      }
      sendJson(res, err?.code === 'POLICY_DENY' ? 403 : err.status || (err instanceof SyntaxError || err instanceof URIError || err.code === 'ERR_INVALID_URL' ? 400 : 500), { error: err?.message || String(err) });
    }
  }

  loadSessionsFromDisk();
  let shuttingDown = false;

  return {
    sessions,
    pendingApprovals,
    pendingQuestions,
    pendingPlans,
    handleRequest,
    handleUpgrade,
    emitEvent,
    loadSessionsFromDisk,
    v5,
    tickSchedules: (now) => v5.tick(now),
    shutdown() { if (shuttingDown) return; shuttingDown = true; for (const session of sessions.values()) stopSession(session); adapters.opencode.shutdown(); v2.shutdown(); v3.shutdown(); v4.shutdown(); v5.shutdown(); }
  };
}

export async function startDaemonServer(options = {}) {
  if (process.platform === 'linux' && options.cleanupStaleTerminals !== false) await cleanupStaleTerminals();
  const port = Number(options.port ?? process.env.PORT ?? DEFAULT_PORT);
  const host = options.host || process.env.HOST || DEFAULT_HOST;
  const daemon = createDaemon(options);
  const server = http.createServer((req, res) => {
    daemon.handleRequest(req, res);
  });
  server.on('upgrade', daemon.handleUpgrade);
  server.on('close', () => daemon.shutdown());
  installShutdown(server, daemon);

  return new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(port, host, () => {
      const addr = server.address();
      process.stdout.write(
        `[turbo-android-d] v${DAEMON_VERSION} listening on http://${host}:${addr?.port ?? port}\n`
      );
      resolve({ server, daemon });
    });
  });
}

const isMain =
  process.argv[1] &&
  path.resolve(fileURLToPath(import.meta.url)) === path.resolve(process.argv[1]);

if (isMain) {
  startDaemonServer().catch((err) => {
    process.stderr.write(`[turbo-android-d] Fatal startup error: ${err?.stack || err}\n`);
    process.exit(1);
  });
}
