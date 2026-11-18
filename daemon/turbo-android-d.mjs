#!/usr/bin/env node
import { spawn, execFileSync } from 'node:child_process';
import crypto from 'node:crypto';
import fsSync from 'node:fs';
import { promises as fs } from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import readline from 'node:readline';
import { fileURLToPath } from 'node:url';
import { createAuditLog, DEFAULT_AUDIT_PATH } from './audit-log.mjs';
import {
  createAndroidTools,
  isHardDeniedCommand,
  isHardDeniedPackage
} from './android-tools.mjs';

export const DAEMON_VERSION = '0.1.0';
export const DEFAULT_PORT = 8765;
export const DEFAULT_HOST = '127.0.0.1';
export const DEFAULT_TOKEN_PATH = '/etc/turbo-android/token';
export const DEFAULT_SESSIONS_DIR = '/var/lib/turbo-android/sessions';
export const DEFAULT_MCP_CONFIG_PATH = '/opt/turbo-android/mcp.json';
export const THANH_UID = 10297;
export const THANH_GID = 10297;
export const THANH_HOME = '/home/thanh';
export const THANH_PATH = '/usr/local/bin:/usr/bin:/bin:/home/thanh/.local/bin';
export const APPROVAL_TIMEOUT_MS = 10 * 60 * 1000; // 10 minutes

export const SYSTEM_PROMPT_APPEND =
  'Bạn đang chạy trên chính máy tính bảng Android của người dùng (có root). Dùng các công cụ mcp__android__* để nhìn và thao tác màn hình: gọi ui_tree trước, chỉ chụp screenshot khi cây giao diện không đủ. Mở trang Cài đặt bằng open_settings, mở app bằng open_app; chỉ dùng root_shell khi không công cụ nào làm được (root_shell luôn phải chờ người dùng duyệt). Trả lời ngắn bằng tiếng Việt.';

export const AUTO_ALLOW_CLAUDE_TOOLS = new Set([
  'Read',
  'Glob',
  'Grep',
  'LS',
  'WebFetch',
  'WebSearch',
  'TodoWrite'
]);

export const AUTO_ALLOW_ANDROID_TOOLS = new Set([
  'ui_tree',
  'screenshot',
  'current_app',
  'list_apps',
  'tap',
  'swipe',
  'type_text',
  'open_app',
  'open_settings',
  'wait'
]);

export const READ_ONLY_BASH_PREFIXES = [
  'git status',
  'git log',
  'git diff',
  'ls',
  'cat',
  'head',
  'tail',
  'pwd',
  'echo',
  'df',
  'du',
  'free',
  'uname',
  'whoami',
  'date',
  'find'
];

function oneLine(str, maxLen = 160) {
  const cleaned = String(str ?? '').replace(/\s+/g, ' ').trim();
  if (cleaned.length <= maxLen) return cleaned;
  return `${cleaned.slice(0, maxLen - 1)}…`;
}

export function summarizeToolUse(tool, input = {}) {
  const rawName = String(tool || '');
  const shortAndroid = rawName.startsWith('mcp__android__')
    ? rawName.slice('mcp__android__'.length)
    : null;
  const args = input && typeof input === 'object' ? input : {};

  if (shortAndroid || AUTO_ALLOW_ANDROID_TOOLS.has(rawName) || ['key', 'root_shell', 'settings_put'].includes(rawName)) {
    const name = shortAndroid || rawName;
    switch (name) {
      case 'tap':
        return oneLine(`Chạm (${args.x ?? '?'}, ${args.y ?? '?'})`);
      case 'swipe':
        return oneLine(
          `Vuốt (${args.x1 ?? '?'}, ${args.y1 ?? '?'}) -> (${args.x2 ?? '?'}, ${args.y2 ?? '?'})`
        );
      case 'ui_tree':
        return 'Đọc cây giao diện màn hình';
      case 'screenshot':
        return 'Chụp ảnh màn hình';
      case 'type_text':
        return oneLine(`Nhập chữ: ${args.text ?? ''}`);
      case 'key':
        return oneLine(`Nhấn phím ${args.key ?? ''}`);
      case 'open_app':
        return oneLine(`Mở app ${args.package ?? ''}`);
      case 'open_settings':
        return oneLine(`Mở trang cài đặt ${args.page ?? ''}${args.package ? ' của ' + args.package : ''}`);
      case 'list_apps':
        return args.filter
          ? oneLine(`Liệt kê ứng dụng (lọc: ${args.filter})`)
          : 'Liệt kê danh sách ứng dụng';
      case 'current_app':
        return 'Kiểm tra ứng dụng hiện tại';
      case 'wait':
        return oneLine(`Đợi ${args.ms ?? 1000}ms`);
      case 'root_shell':
        return oneLine(`Chạy lệnh root: ${args.command ?? ''}`);
      case 'settings_put':
        return oneLine(
          `Đổi cài đặt ${args.namespace ?? ''}.${args.key ?? ''} = ${args.value ?? ''}`
        );
      default:
        break;
    }
  }

  switch (rawName) {
    case 'Bash':
      return oneLine(`Chạy lệnh: ${args.command ?? ''}`);
    case 'Read':
      return oneLine(`Đọc file ${args.file_path || args.path || ''}`);
    case 'Write':
      return oneLine(`Ghi file ${args.file_path || args.path || ''}`);
    case 'Edit':
    case 'MultiEdit':
      return oneLine(`Sửa file ${args.file_path || args.path || ''}`);
    case 'NotebookEdit':
      return oneLine(`Sửa notebook ${args.notebook_path || args.file_path || ''}`);
    case 'Glob':
      return oneLine(`Tìm file: ${args.pattern ?? ''}`);
    case 'Grep':
      return oneLine(`Tìm chữ: ${args.pattern ?? ''}`);
    case 'LS':
      return oneLine(`Xem thư mục ${args.path || '.'}`);
    case 'WebFetch':
      return oneLine(`Tải trang: ${args.url ?? ''}`);
    case 'WebSearch':
      return oneLine(`Tìm kiếm web: ${args.query ?? ''}`);
    case 'TodoWrite':
      return 'Cập nhật danh sách công việc';
    default:
      return oneLine(`Gọi công cụ ${rawName}`);
  }
}

export function isPathInsideCwd(targetPath, cwd = THANH_HOME) {
  if (typeof targetPath !== 'string' || !targetPath.trim()) return false;
  if (typeof cwd !== 'string' || !cwd.trim()) return false;

  function resolveExistingParent(candidate) {
    const missing = [];
    while (true) {
      try {
        return path.join(fsSync.realpathSync(candidate), ...missing);
      } catch (err) {
        if (err.code !== 'ENOENT') throw err;
        // A dangling symlink is not a safe nonexistent parent.
        try {
          if (fsSync.lstatSync(candidate).isSymbolicLink()) throw new Error('Dangling symlink');
        } catch (statError) {
          if (statError.code !== 'ENOENT') throw statError;
        }
        const parent = path.dirname(candidate);
        if (parent === candidate) throw err;
        missing.unshift(path.basename(candidate));
        candidate = parent;
      }
    }
  }
  function resolvePath(candidate, base) {
    const normalized = candidate.replace(/\\/g, '/');
    const absolute = path.isAbsolute(normalized) ? normalized : `${base}/${normalized}`;
    const root = path.parse(absolute).root;
    let resolved = resolveExistingParent(root);
    // Resolve each component before processing '..': link/../file follows the
    // symlink's real parent, not its lexical parent inside the workspace.
    for (const component of absolute.slice(root.length).split(/[\\/]+/).filter(Boolean)) {
      resolved = resolveExistingParent(path.join(resolved, component));
    }
    return resolved;
  }
  try {
    const normCwd = resolvePath(cwd, process.cwd());
    const normTarget = resolvePath(targetPath, normCwd);
    const relative = path.relative(normCwd, normTarget);
    return relative !== '..' && !relative.startsWith(`..${path.sep}`) && !path.isAbsolute(relative);
  } catch {
    return false;
  }
}

export function isReadOnlyBashCommand(command) {
  if (typeof command !== 'string') return false;
  const trimmed = command.trim();
  if (!trimmed) return false;

  // Reject shell chaining, pipes, redirects, command substitution, or multiline scripts
  if (/[;&|><`\r\n]/.test(trimmed) || trimmed.includes('$(')) {
    return false;
  }

  let matchedPrefix = null;
  for (const prefix of READ_ONLY_BASH_PREFIXES) {
    if (
      trimmed === prefix ||
      trimmed.startsWith(`${prefix} `) ||
      trimmed.startsWith(`${prefix}\t`)
    ) {
      matchedPrefix = prefix;
      break;
    }
  }

  if (!matchedPrefix) return false;

  if (matchedPrefix === 'find') {
    if (/(?:^|\s)-(delete|exec|execdir|ok|okdir|fprint|fprint0|fprintf|fls)(?:\s|$)/.test(trimmed)) {
      return false;
    }
  }

  return true;
}

function collectInputStrings(val, out = []) {
  if (typeof val === 'string') {
    out.push(val);
  } else if (Array.isArray(val)) {
    for (const item of val) collectInputStrings(item, out);
  } else if (val && typeof val === 'object') {
    for (const v of Object.values(val)) collectInputStrings(v, out);
  }
  return out;
}

/**
 * Approval policy "easy" (default).
 * Returns { decision: 'allow' | 'deny' | 'ask', risk?: 'medium' | 'high', reason?: string, summary: string, by?: 'policy' }
 */
export function evaluatePolicy(tool, input = {}, options = {}) {
  const cwd = options.cwd || THANH_HOME;
  const rawName = String(tool || '');
  const shortAndroid = rawName.startsWith('mcp__android__')
    ? rawName.slice('mcp__android__'.length)
    : null;
  const args = input && typeof input === 'object' ? input : {};
  const summary = summarizeToolUse(rawName, args);

  // 1. Hard deny checks across all tools and arguments
  const allStrings = collectInputStrings(args);
  for (const str of allStrings) {
    const matchedCmd = isHardDeniedCommand(str);
    if (matchedCmd) {
      return {
        decision: 'deny',
        by: 'policy',
        reason: `Bị chặn bởi chính sách an toàn (hard-deny: ${matchedCmd})`,
        summary
      };
    }
  }

  const isOpenApp = rawName === 'mcp__android__open_app' || rawName === 'open_app';
  if (isOpenApp || typeof args.package === 'string') {
    const matchedPkg = isHardDeniedPackage(String(args.package || ''));
    if (matchedPkg) {
      return {
        decision: 'deny',
        by: 'policy',
        reason: `Bị chặn mở ứng dụng ngân hàng/thanh toán (hard-deny: ${matchedPkg})`,
        summary
      };
    }
  }

  // Also block launching banking packages via Bash or root_shell
  if (rawName === 'Bash' || rawName === 'mcp__android__root_shell' || rawName === 'root_shell') {
    const cmdText = String(args.command || '');
    if (/\b(monkey|am\s+start)\b/i.test(cmdText)) {
      const matchedPkg = isHardDeniedPackage(cmdText);
      if (matchedPkg) {
        return {
          decision: 'deny',
          by: 'policy',
          reason: `Bị chặn mở ứng dụng ngân hàng/thanh toán qua lệnh shell (${matchedPkg})`,
          summary
        };
      }
    }
  }

  // 2. High-risk Android tools that ALWAYS ask
  const androidName = shortAndroid || rawName;
  if (androidName === 'root_shell' || androidName === 'settings_put') {
    return {
      decision: 'ask',
      risk: 'high',
      summary
    };
  }

  // 3. Android key tool: POWER asks, other keys auto-allow
  if (androidName === 'key') {
    const k = String(args.key || '').trim().toUpperCase();
    if (k === 'POWER') {
      return {
        decision: 'ask',
        risk: 'medium',
        summary
      };
    }
    return {
      decision: 'allow',
      by: 'policy',
      summary
    };
  }

  // 4. Auto-allow Android tools
  if (AUTO_ALLOW_ANDROID_TOOLS.has(androidName)) {
    return {
      decision: 'allow',
      by: 'policy',
      summary
    };
  }

  // 5. Auto-allow read-only Claude tools
  if (AUTO_ALLOW_CLAUDE_TOOLS.has(rawName)) {
    return {
      decision: 'allow',
      by: 'policy',
      summary
    };
  }

  // 6. Bash: auto-allow read-only prefix list, ask for anything else
  if (rawName === 'Bash') {
    const command = String(args.command ?? '');
    if (isReadOnlyBashCommand(command)) {
      return {
        decision: 'allow',
        by: 'policy',
        summary
      };
    }
    return {
      decision: 'ask',
      risk: 'medium',
      summary
    };
  }

  // 7. Edit / Write / MultiEdit / NotebookEdit: allow inside session cwd, ask outside
  if (
    rawName === 'Edit' ||
    rawName === 'Write' ||
    rawName === 'MultiEdit' ||
    rawName === 'NotebookEdit'
  ) {
    const targetPath = args.file_path || args.notebook_path || args.path || '';
    if (isPathInsideCwd(targetPath, cwd)) {
      return {
        decision: 'allow',
        by: 'policy',
        summary
      };
    }
    return {
      decision: 'ask',
      risk: 'medium',
      summary
    };
  }

  // 8. Any other tool -> ask
  return {
    decision: 'ask',
    risk: 'medium',
    summary
  };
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

  if (typeof obj.session_id === 'string' && obj.session_id) {
    claudeSessionId = obj.session_id;
  }

  switch (obj.type) {
    case 'system': {
      if (obj.subtype === 'init' && typeof obj.session_id === 'string') {
        claudeSessionId = obj.session_id;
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
          partial: true
        });
      }
      return { events, claudeSessionId };
    }

    case 'assistant': {
      const content = obj.message?.content;
      if (typeof content === 'string' && content) {
        events.push({
          type: 'assistant_text',
          text: content,
          partial: false
        });
      } else if (Array.isArray(content)) {
        for (const block of content) {
          if (!block || typeof block !== 'object') continue;
          if (block.type === 'text' && typeof block.text === 'string' && block.text) {
            events.push({
              type: 'assistant_text',
              text: block.text,
              partial: false
            });
          } else if (block.type === 'tool_use') {
            const toolName = String(block.name || '');
            const toolInput =
              block.input && typeof block.input === 'object' ? block.input : {};
            events.push({
              type: 'tool_use',
              toolUseId: String(block.id || ''),
              tool: toolName,
              input: toolInput,
              summary: summarizeToolUse(toolName, toolInput)
            });
          }
        }
      }
      return { events, claudeSessionId };
    }

    case 'user': {
      const content = obj.message?.content;
      if (Array.isArray(content)) {
        for (const block of content) {
          if (block && typeof block === 'object' && block.type === 'tool_result') {
            events.push(extractToolResultInfo(block));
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
        durationMs: Number(obj.duration_ms ?? obj.durationMs ?? 0),
        numTurns: Number(obj.num_turns ?? obj.numTurns ?? 1),
        inputTokens: Number(usage.input_tokens ?? obj.inputTokens ?? 0),
        outputTokens: Number(usage.output_tokens ?? obj.outputTokens ?? 0)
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
        toolName: String(req.tool_name || ''),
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

export function formatSseEvent(eventObj) {
  return `data: ${JSON.stringify(eventObj)}\n\n`;
}

export function formatSseComment(comment = 'heartbeat') {
  return `: ${String(comment).replace(/[\r\n]+/g, ' ')}\n\n`;
}

function findBinaryInPath(binName, searchPath = THANH_PATH) {
  const dirs = searchPath.split(':').filter(Boolean);
  for (const dir of dirs) {
    const full = path.join(dir, binName);
    try {
      fsSync.accessSync(full, fsSync.constants.X_OK);
      return full;
    } catch {
      // continue
    }
  }
  return null;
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

export function detectAgents(searchPath = THANH_PATH) {
  const specs = [
    { id: 'claude', bin: 'claude', name: 'Claude Code' },
    { id: 'codex', bin: 'codex', name: 'Codex' },
    { id: 'gemini', bin: 'gemini', name: 'Gemini CLI' },
    { id: 'opencode', bin: 'opencode', name: 'OpenCode' }
  ];

  return specs.map((s) => {
    const found = findBinaryInPath(s.bin, searchPath);
    if (!found) {
      return s.id === 'claude'
        ? { id: s.id, name: s.name, available: false }
        : { id: s.id, available: false };
    }
    const version = detectBinaryVersion(found);
    return {
      id: s.id,
      name: s.name,
      available: true,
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
      throw new Error('Payload too large');
    }
    chunks.push(chunk);
  }
  const raw = Buffer.concat(chunks).toString('utf8').trim();
  if (!raw) return {};
  return JSON.parse(raw);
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
  const spawnImpl = options.spawn || spawn;
  const approvalTimeoutMs = options.approvalTimeoutMs ?? APPROVAL_TIMEOUT_MS;
  const appToken = String(options.appToken || options.token || fsSync.readFileSync(
    options.tokenPath || process.env.TURBO_ANDROID_TOKEN_FILE || DEFAULT_TOKEN_PATH, 'utf8'
  )).trim();
  if (!appToken) throw new Error('App token must not be empty');
  const mcpToken = crypto.randomBytes(32).toString('hex');
  const auditLog = createAuditLog(options.auditPath || DEFAULT_AUDIT_PATH);

  let cachedAgents = options.agents || null;
  let usePermissionPromptsHostFlag = false;

  const sessions = new Map();
  // pendingApprovals: approvalId -> { approvalId, session, tool, input, summary, risk, ts, resolve, timer }
  const pendingApprovals = new Map();
  // recentlyApproved: key -> expiry timestamp (prevents double-asking when control_request + /internal/tool both run)
  const recentlyApproved = new Map();

  function sessionFilePath(sessionId) {
    return path.join(sessionsDir, `${sessionId}.jsonl`);
  }

  async function ensureSessionsDir() {
    await fs.mkdir(sessionsDir, { recursive: true });
  }

  function appendJsonlLine(sessionId, obj) {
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
          state: 'idle',
          createdAt: new Date().toISOString(),
          claudeSessionId: null,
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
              if (parsed.agent) session.agent = parsed.agent;
              if (parsed.title) session.title = parsed.title;
              if (parsed.cwd) session.cwd = parsed.cwd;
              if (parsed.createdAt) session.createdAt = parsed.createdAt;
              if (parsed.claudeSessionId) session.claudeSessionId = parsed.claudeSessionId;
            } else if (typeof parsed.seq === 'number' && typeof parsed.type === 'string') {
              session.events.push(parsed);
              if (parsed.seq >= session.nextSeq) {
                session.nextSeq = parsed.seq + 1;
              }
            }
          } catch {
            // ignore corrupted line
          }
        }

        sessions.set(id, session);
      }
    } catch (err) {
      process.stderr.write(`[turbo-android-d] Error loading sessions: ${err.message}\n`);
    }
  }

  function emitEvent(session, payload) {
    const event = {
      seq: session.nextSeq++,
      ts: new Date().toISOString(),
      session: session.id,
      ...payload
    };
    session.events.push(event);
    appendJsonlLine(session.id, event);

    if (event.type === 'status' && event.state) {
      session.state = event.state;
    }

    const sseChunk = formatSseEvent(event);
    for (const res of session.subscribers) {
      try {
        res.write(sseChunk);
      } catch {
        session.subscribers.delete(res);
      }
    }
    return event;
  }

  function saveSessionMeta(session) {
    appendJsonlLine(session.id, {
      _meta: true,
      id: session.id,
      agent: session.agent,
      title: session.title,
      cwd: session.cwd,
      createdAt: session.createdAt,
      claudeSessionId: session.claudeSessionId
    });
  }

  function markRecentlyApproved(sessionId, tool, input) {
    const normTool = String(tool || '').replace(/^mcp__android__/, '');
    const key = `${sessionId}:${normTool}:${JSON.stringify(input ?? {})}`;
    recentlyApproved.set(key, Date.now() + 30000);
  }

  function consumeRecentlyApproved(sessionId, tool, input) {
    const normTool = String(tool || '').replace(/^mcp__android__/, '');
    const key = `${sessionId}:${normTool}:${JSON.stringify(input ?? {})}`;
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
    auditLog.append({ type: 'approval_requested', session: session.id, tool,
      decision: 'ask', by: 'policy', summary: summary || summarizeToolUse(tool, input) });

    emitEvent(session, {
      type: 'approval_request',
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

  function cancelSessionApprovals(sessionId, reason = 'Phiên đã dừng') {
    for (const [, entry] of pendingApprovals.entries()) {
      if (entry.session === sessionId) {
        entry.resolve('deny', 'policy', reason);
      }
    }
  }

  function writeToClaudeStdin(session, payloadObj) {
    if (!session.proc || !session.proc.stdin || session.proc.stdin.destroyed) {
      return false;
    }
    try {
      session.proc.stdin.write(`${JSON.stringify(payloadObj)}\n`);
      return true;
    } catch (err) {
      process.stderr.write(`[turbo-android-d] stdin write failed: ${err.message}\n`);
      return false;
    }
  }

  async function handleControlRequest(session, ctrl) {
    const { requestId, subtype, toolName, input } = ctrl;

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

    const policy = evaluatePolicy(toolName, input, { cwd: session.cwd });

    if (policy.decision === 'allow') {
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

    const args = [
      '-p',
      '--input-format',
      'stream-json',
      '--output-format',
      'stream-json',
      '--verbose',
      '--include-partial-messages',
      ...permFlag,
      '--mcp-config',
      mcpConfigPath,
      '--append-system-prompt',
      SYSTEM_PROMPT_APPEND
    ];

    if (session.claudeSessionId) {
      args.push('--resume', session.claudeSessionId);
    }

    return args;
  }

  function ensureClaudeProcess(session, initialMessagePayload = null) {
    if (session.proc && session.proc.exitCode === null && !session.proc.killed) {
      return session.proc;
    }

    const args = buildClaudeArgs(session);
    const spawnOpts = {
      cwd: fsSync.existsSync(session.cwd) ? session.cwd : process.cwd(),
      // Clean env: the daemon is started from Android `su`, whose env (TMPDIR=/data/local/tmp, ANDROID_*) breaks Claude Code inside the chroot.
      env: {
        TMPDIR: '/tmp',
        TERM: 'xterm-256color',
        HOME: THANH_HOME,
        USER: 'thanh',
        LOGNAME: 'thanh',
        PATH: THANH_PATH,
        LANG: 'C.UTF-8',
        // Claude Code inherits its environment for stdio MCP servers by default:
        // https://code.claude.com/docs/en/env-vars (CLAUDE_CODE_MCP_ALLOWLIST_ENV).
        // Keep the clean env and pass only the scoped token, never appToken.
        // mcp.json supplies the URL only; no credential file is needed/readable by thanh.
        TURBO_ANDROID_TOKEN: mcpToken,
        TURBO_SESSION_ID: session.id
      },
      stdio: ['pipe', 'pipe', 'pipe']
    };

    const claudeBin = findBinaryInPath('claude', THANH_PATH) || 'claude';
    let child;
    if (typeof process.getuid === 'function' && process.getuid() === 0 && fsSync.existsSync('/usr/sbin/runuser')) {
      // runuser calls initgroups, so thanh keeps supplementary groups such as aid_inet (3003); Android needs it for network sockets.
      // Plain spawn({uid,gid}) drops supplementary groups and Claude Code would lose network access.
      child = spawnImpl('/usr/sbin/runuser', ['-u', 'thanh', '--', claudeBin, ...args], spawnOpts);
    } else {
      if (typeof process.getuid === 'function' && process.getuid() === 0) {
        spawnOpts.uid = THANH_UID;
        spawnOpts.gid = THANH_GID;
      }
      child = spawnImpl(claudeBin, args, spawnOpts);
    }
    session.proc = child;
    const spawnedAt = Date.now();
    let stderrBuf = '';
    const nativeTools = new Map();

    const rl = readline.createInterface({
      input: child.stdout,
      crlfDelay: Infinity
    });

    rl.on('line', (line) => {
      const mapped = mapClaudeStreamLine(line);
      if (mapped.empty) return;

      if (mapped.claudeSessionId && mapped.claudeSessionId !== session.claudeSessionId) {
        session.claudeSessionId = mapped.claudeSessionId;
        saveSessionMeta(session);
      }

      if (mapped.unknown) {
        appendJsonlLine(session.id, {
          _raw: true,
          ts: new Date().toISOString(),
          line: mapped.raw
        });
        return;
      }

      for (const ev of mapped.events) {
        if (ev.type === 'tool_use' && !ev.tool.startsWith('mcp__android__')) {
          nativeTools.set(ev.toolUseId, { tool: ev.tool, summary: ev.summary });
        } else if (ev.type === 'tool_result' && nativeTools.has(ev.toolUseId)) {
          auditLog.append({ type: 'tool_executed', session: session.id,
            ...nativeTools.get(ev.toolUseId), decision: ev.ok ? 'allow' : 'error', by: 'agent' });
          nativeTools.delete(ev.toolUseId);
        }
        emitEvent(session, ev);
      }

      if (mapped.controlRequest) {
        handleControlRequest(session, mapped.controlRequest).catch((err) => {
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
    });

    child.stderr.on('data', (chunk) => {
      const text = chunk.toString('utf8');
      stderrBuf += text;
      if (stderrBuf.length > 8192) {
        stderrBuf = stderrBuf.slice(-8192);
      }
    });

    child.on('error', (err) => {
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
      if (session.stopTimer) {
        clearTimeout(session.stopTimer);
        session.stopTimer = null;
      }
      if (session.proc === child) {
        session.proc = null;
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

  function stopSession(session) {
    cancelSessionApprovals(session.id, 'Người dùng đã bấm Dừng');
    for (const key of recentlyApproved.keys()) {
      if (key.startsWith(`${session.id}:`)) recentlyApproved.delete(key);
    }

    if (!session.proc || session.proc.exitCode !== null) {
      if (session.state !== 'idle') {
        emitEvent(session, {
          type: 'status',
          state: 'idle',
          detail: 'Đã dừng'
        });
      }
      return;
    }

    emitEvent(session, {
      type: 'status',
      state: 'stopping',
      detail: 'Đang dừng...'
    });

    const proc = session.proc;
    try {
      proc.kill('SIGINT');
    } catch {
      // ignore
    }

    if (session.stopTimer) {
      clearTimeout(session.stopTimer);
    }

    session.stopTimer = setTimeout(() => {
      session.stopTimer = null;
      if (proc.exitCode === null) {
        try {
          proc.kill('SIGKILL');
        } catch {
          // ignore
        }
      }
    }, 3000);

    if (typeof session.stopTimer.unref === 'function') {
      session.stopTimer.unref();
    }
  }

  async function handleRequest(req, res) {
    const authHeader = String(req.headers.authorization || '');
    const url = new URL(req.url || '/', `http://${req.headers.host || '127.0.0.1'}`);
    const pathname = url.pathname;
    const method = req.method || 'GET';

    try {
      if (authHeader === `Bearer ${mcpToken}`) {
        if (method !== 'POST' || pathname !== '/internal/tool') {
          auditLog.append({ type: 'mcp_token_forbidden',
            session: req.headers['x-turbo-session'] || null, decision: 'deny', by: 'policy',
            summary: oneLine(`${method} ${pathname}`) });
          sendJson(res, 403, { error: 'Forbidden: MCP token is restricted to POST /internal/tool' });
          return;
        }
      } else if (authHeader !== `Bearer ${appToken}`) {
        sendJson(res, 401, { error: 'Unauthorized' });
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
          agents: cachedAgents
        });
        return;
      }

      // GET /api/sessions
      if (method === 'GET' && pathname === '/api/sessions') {
        const list = Array.from(sessions.values())
          .map((s) => ({
            id: s.id,
            agent: s.agent,
            title: s.title,
            cwd: s.cwd,
            state: s.state,
            createdAt: s.createdAt
          }))
          .sort((a, b) => (a.createdAt < b.createdAt ? 1 : -1));
        sendJson(res, 200, list);
        return;
      }

      // POST /api/sessions
      if (method === 'POST' && pathname === '/api/sessions') {
        const body = await readJsonBody(req);
        const id = crypto.randomUUID();
        const session = {
          id,
          agent: String(body.agent || 'claude'),
          title: String(body.title || 'Phiên mới'),
          cwd: String(body.cwd || THANH_HOME),
          state: 'idle',
          createdAt: new Date().toISOString(),
          claudeSessionId: null,
          events: [],
          nextSeq: 1,
          subscribers: new Set(),
          proc: null,
          stopTimer: null
        };
        await ensureSessionsDir();
        sessions.set(id, session);
        saveSessionMeta(session);
        sendJson(res, 200, {
          id: session.id,
          agent: session.agent,
          title: session.title,
          cwd: session.cwd,
          state: session.state,
          createdAt: session.createdAt
        });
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
        const text = String(body.text ?? '').trim();
        if (!text) {
          sendJson(res, 400, { error: 'text is required' });
          return;
        }

        if (session.title === 'Phiên mới') {
          session.title = oneLine(text, 48);
          saveSessionMeta(session);
        }

        const userEv = emitEvent(session, {
          type: 'user_text',
          text
        });

        emitEvent(session, {
          type: 'status',
          state: 'running',
          detail: 'Đang chạy Claude Code...'
        });

        const stdinPayload = buildUserStreamInput(text);
        ensureClaudeProcess(session, stdinPayload);
        writeToClaudeStdin(session, stdinPayload);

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

        res.writeHead(200, {
          'Content-Type': 'text/event-stream; charset=utf-8',
          'Cache-Control': 'no-cache, no-transform',
          Connection: 'keep-alive',
          'X-Accel-Buffering': 'no'
        });

        for (const ev of session.events) {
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
        if (!activeSession) {
          sendJson(res, sessionId ? 404 : 400, { error: 'X-Turbo-Session must identify an existing session' });
          return;
        }
        const body = await readJsonBody(req);
        const name = String(body.name || '');
        const args = body.args && typeof body.args === 'object' ? body.args : {};
        const fullToolName = name.startsWith('mcp__android__')
          ? name
          : `mcp__android__${name}`;

        const policy = evaluatePolicy(fullToolName, args, {
          cwd: activeSession.cwd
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

        const result = await androidTools.executeTool(name, args);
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
      sendJson(res, err?.code === 'POLICY_DENY' ? 403 : 500, { error: err?.message || String(err) });
    }
  }

  loadSessionsFromDisk();

  return {
    sessions,
    pendingApprovals,
    handleRequest,
    emitEvent,
    loadSessionsFromDisk
  };
}

export function startDaemonServer(options = {}) {
  const port = Number(options.port ?? process.env.PORT ?? DEFAULT_PORT);
  const host = options.host || process.env.HOST || DEFAULT_HOST;
  const daemon = createDaemon(options);
  const server = http.createServer((req, res) => {
    daemon.handleRequest(req, res);
  });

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
