import { canonicalAndroidShortName, normalizeToolName } from './tool-names.mjs';
export { normalizeToolName } from './tool-names.mjs';
import crypto from 'node:crypto';
import { parseShell, shellRisk } from './bash-risk.mjs';
import fsSync from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { THANH_HOME } from './adapters/base.mjs';
import {
  extractPackageFromDataPath,
  isHardDeniedAppManagePackage,
  isHardDeniedCommand,
  isHardDeniedDumpsysService,
  isHardDeniedPackage,
  isHardDeniedPowerPackage,
  isHardDeniedRootFilePath,
  isHardDeniedSettingsKey,
  isSafeRootReadPath,
  normalizePosixPath
} from './android-tools.mjs';
import { isDenyZonePackage } from './deny-zones.mjs';

export const PERMISSION_MODES = ['manual', 'accept-edits', 'plan', 'auto', 'bypass'];
export const DEFAULT_PERMISSION_MODE = 'auto';

export function normalizePermissionMode(mode) {
  if (PERMISSION_MODES.includes(mode)) return mode;
  if (mode === 'strict') return 'manual';
  if (mode === 'easy' || mode === 'default') return 'auto';
  if (mode === 'acceptEdits') return 'accept-edits';
  if (mode === 'bypassPermissions') return 'bypass';
  return DEFAULT_PERMISSION_MODE;
}

export const PURE_READ_CLAUDE_TOOLS = new Set([
  'Read',
  'Glob',
  'Grep',
  'LS'
]);

export const AUTO_ALLOW_CLAUDE_TOOLS = new Set([
  'Read',
  'Glob',
  'Grep',
  'LS',
  'WebFetch',
  'WebSearch',
  'TodoWrite'
]);

export const READ_LIKE_CLAUDE_TOOLS = new Set([
  ...AUTO_ALLOW_CLAUDE_TOOLS,
  'Task',
  'TodoRead', 'ToolSearch', 'Skill', 'TaskOutput', 'BashOutput',
  'KillShell', 'KillBash', 'Monitor', 'ExitPlanMode', 'AskUserQuestion',
  'ListMcpResourcesTool', 'ReadMcpResourceTool'
]);

export const READ_ONLY_ANDROID_TOOLS = new Set([
  'ui_tree',
  'screenshot',
  'current_app',
  'list_apps',
  'wait'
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
  'wait',
  'batch_actions'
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

const HARD_DENY_BINARIES = new Set([
  'su',
  'sudo',
  'runuser',
  'chroot',
  'mount',
  'umount',
  'reboot',
  'shutdown',
  'poweroff',
  'halt',
  'setenforce',
  'fastboot',
  'mkfs',
  'fdisk',
  'sfdisk',
  'parted',
  'wipefs',
  'insmod',
  'rmmod',
  'modprobe'
]);

const DANGEROUS_ENV_VARS = new Set([
  'PATH',
  'LD_PRELOAD',
  'LD_LIBRARY_PATH',
  'NODE_OPTIONS',
  'PYTHONPATH',
  'PYTHONSTARTUP',
  'BASH_ENV',
  'ENV',
  'GIT_SSH_COMMAND',
  'GIT_EXEC_PATH',
  'GIT_EXTERNAL_DIFF'
]);

export function oneLine(str, maxLen = 160) {
  const cleaned = String(str ?? '').replace(/\s+/g, ' ').trim();
  if (cleaned.length <= maxLen) return cleaned;
  return `${cleaned.slice(0, maxLen - 1)}…`;
}

export function summarizeToolUse(tool, input = {}) {
  const rawName = normalizeToolName(tool);
  const shortAndroid = rawName.startsWith('mcp__android__')
    ? rawName.slice('mcp__android__'.length)
    : null;
  const args = input && typeof input === 'object' ? input : {};

  if (
    shortAndroid ||
    AUTO_ALLOW_ANDROID_TOOLS.has(rawName) ||
    [
      'key',
      'root_shell',
      'settings_put',
      'settings_get',
      'app_manage',
      'root_file',
      'system_diagnostics',
      'power_saver'
    ].includes(rawName)
  ) {
    const name = canonicalAndroidShortName(shortAndroid || rawName);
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
      case 'batch_actions': {
        const count = Array.isArray(args.steps) ? args.steps.length : 0;
        return oneLine(`Chạy chuỗi ${count} thao tác Android`);
      }
      case 'root_shell':
        return oneLine(`Chạy lệnh root: ${args.command ?? ''}`);
      case 'settings_get':
        return oneLine(`Đọc cài đặt ${args.namespace ?? ''}.${args.key ?? ''}`);
      case 'settings_put':
        return oneLine(
          `Đổi cài đặt ${args.namespace ?? ''}.${args.key ?? ''} = ${args.value ?? ''}`
        );
      case 'app_manage':
        return oneLine(
          `Quản lý app ${args.action ?? ''} ${args.package ?? ''}${args.permission ? ` (${args.permission})` : ''}`
        );
      case 'root_file': {
        if (String(args.action || '').toLowerCase() === 'write' && typeof args.content === 'string') {
          const enc = args.encoding === 'base64' ? 'base64' : 'utf8';
          let buf;
          try { buf = Buffer.from(args.content, enc); } catch { buf = Buffer.from(args.content, 'utf8'); }
          const hash = crypto.createHash('sha256').update(buf).digest('hex').slice(0, 12);
          return oneLine(`Tệp root write ${args.path ?? ''} (${buf.length}B, sha256:${hash})`);
        }
        return oneLine(`Tệp root ${args.action ?? ''} ${args.path ?? ''}`);
      }
      case 'system_diagnostics':
        return oneLine(
          `Chẩn đoán hệ thống ${args.kind ?? ''}${args.service ? ` (${args.service})` : ''}`
        );
      case 'power_saver':
        return oneLine(
          `Tiết kiệm pin ${args.action ?? ''}${args.package ? ` ${args.package}` : ''}${args.bucket ? ` -> ${args.bucket}` : ''}`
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

function getTempFixtureRoot(cwd) {
  if (typeof cwd !== 'string' || !cwd.trim()) return null;
  try {
    const tmp = fsSync.realpathSync(os.tmpdir());
    if (!isPathInsideCwd(cwd, tmp)) return null;
    let resolvedCwd;
    try {
      resolvedCwd = fsSync.realpathSync(cwd);
    } catch {
      resolvedCwd = path.resolve(cwd);
    }
    const rel = path.relative(tmp, resolvedCwd);
    const firstSeg = rel.split(/[\\/]+/).filter(Boolean)[0];
    return firstSeg ? path.join(tmp, firstSeg) : resolvedCwd;
  } catch {
    return null;
  }
}

function expandTilde(p) {
  if (p === '~') return THANH_HOME;
  if (p.startsWith('~/') || p.startsWith('~\\')) return `${THANH_HOME}/${p.slice(2)}`;
  return p;
}

function isDanglingSymlinkInsideRoots(candidatePath, baseCwd, allowedRoots) {
  try {
    const normalized = candidatePath.replace(/\\/g, '/');
    const absolute = path.isAbsolute(normalized) ? normalized : `${baseCwd.replace(/\\/g, '/')}/${normalized}`;
    const root = path.parse(absolute).root;
    let cursor = root;
    const parts = absolute.slice(root.length).split(/[\\/]+/).filter(Boolean);
    for (let i = 0; i < parts.length; i++) {
      cursor = path.join(cursor, parts[i]);
      try {
        const st = fsSync.lstatSync(cursor);
        if (st.isSymbolicLink()) {
          try {
            fsSync.realpathSync(cursor);
          } catch {
            const linkTarget = fsSync.readlinkSync(cursor);
            const resolvedTarget = path.resolve(path.dirname(cursor), linkTarget, ...parts.slice(i + 1));
            return allowedRoots.some((r) => isPathInsideCwd(resolvedTarget, r));
          }
        }
      } catch (err) {
        if (err.code === 'ENOENT') break;
      }
    }
  } catch {
    return false;
  }
  return false;
}

export function isWriteOutsideAllowedRoots(targetPath, currentCwd = THANH_HOME, rootCwd = currentCwd) {
  if (typeof targetPath !== 'string' || !targetPath.trim()) return false;
  const trimmed = targetPath.trim();
  if (trimmed.startsWith('~') && trimmed !== '~' && !trimmed.startsWith('~/') && !trimmed.startsWith('~\\')) {
    return true;
  }
  const expanded = expandTilde(trimmed);
  const normBase = String(currentCwd || THANH_HOME).replace(/\\/g, '/');
  const combined = (path.posix.isAbsolute(expanded) || path.isAbsolute(expanded))
    ? expanded
    : `${normBase}/${expanded}`;

  const allowedRoots = [THANH_HOME, '/sdcard', '/storage/emulated', '/tmp', '/var/tmp'];
  const tempRoot = getTempFixtureRoot(rootCwd);
  if (tempRoot) allowedRoots.push(tempRoot);

  if (allowedRoots.some((root) => isPathInsideCwd(combined, root))) {
    return false;
  }
  if (isDanglingSymlinkInsideRoots(combined, normBase, allowedRoots)) {
    return false;
  }
  return true;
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

/**
 * Split a shell command on &&, ||, ;, | while respecting single/double quotes and backslash escapes.
 * Returns null if quotes are unbalanced or unsafe constructs (subshells, command substitution, newlines, background &) appear.
 */
export function splitShellSegments(command, { allowUnsafeConstructs = false } = {}) {
  if (typeof command !== 'string') return null;
  const str = command.trim();
  if (!str) return null;

  const segments = [];
  let current = '';
  let inSingle = false;
  let inDouble = false;

  for (let i = 0; i < str.length; i++) {
    const ch = str[i];
    const next = str[i + 1];

    if (inSingle) {
      if (ch === "'") inSingle = false;
      current += ch;
      continue;
    }

    if (inDouble) {
      if (ch === '\\') {
        if (i + 1 >= str.length) return null;
        current += ch + next;
        i++;
        continue;
      }
      if (ch === '"') {
        inDouble = false;
        current += ch;
        continue;
      }
      if (!allowUnsafeConstructs && (ch === '`' || (ch === '$' && (next === '(' || next === '{')))) {
        return null;
      }
      current += ch;
      continue;
    }

    if (ch === '\\') {
      if (i + 1 >= str.length) return null;
      if (!allowUnsafeConstructs && (next === '\r' || next === '\n')) return null;
      current += ch + next;
      i++;
      continue;
    }

    if (ch === "'") {
      inSingle = true;
      current += ch;
      continue;
    }

    if (ch === '"') {
      inDouble = true;
      current += ch;
      continue;
    }

    if (ch === '\r' || ch === '\n') {
      if (!allowUnsafeConstructs) return null;
      if (current.trim()) segments.push(current.trim());
      current = '';
      continue;
    }

    if (!allowUnsafeConstructs) {
      if (ch === '`' || ch === '(' || ch === ')') return null;
      if (ch === '$' && (next === '(' || next === '{')) return null;
      if ((ch === '<' || ch === '>') && next === '(') return null;
    }

    if ((ch === '&' && next === '&') || (ch === '|' && next === '|')) {
      if (!current.trim()) return null;
      segments.push(current.trim());
      current = '';
      i++;
      continue;
    }

    if (ch === ';' || ch === '|') {
      if (!current.trim()) return null;
      segments.push(current.trim());
      current = '';
      continue;
    }

    if (ch === '&') {
      const prev = str[i - 1];
      if (prev === '>' || next === '>') {
        current += ch;
        continue;
      }
      if (!allowUnsafeConstructs) return null;
      if (current.trim()) segments.push(current.trim());
      current = '';
      continue;
    }

    current += ch;
  }

  if (inSingle || inDouble) return null;
  if (!current.trim()) return null;
  segments.push(current.trim());
  return segments;
}

function stripSafeRedirections(segment) {
  // Remove harmless redirections like 2>&1, 1>&2, >&2, 2>/dev/null, >/dev/null, &>/dev/null
  return segment
    .replace(/(?:^|\s)(?:[12]?>&[12]|(?:[12]|&)?>\s*\/dev\/null)(?=\s|$)/g, ' ')
    .trim();
}

function extractWriteRedirectionTargets(segment) {
  const cleaned = stripSafeRedirections(segment);
  const targets = [];
  let inSingle = false;
  let inDouble = false;

  for (let i = 0; i < cleaned.length; i++) {
    const ch = cleaned[i];
    if (inSingle) {
      if (ch === "'") inSingle = false;
      continue;
    }
    if (inDouble) {
      if (ch === '\\') { i++; continue; }
      if (ch === '"') inDouble = false;
      continue;
    }
    if (ch === '\\') { i++; continue; }
    if (ch === "'") { inSingle = true; continue; }
    if (ch === '"') { inDouble = true; continue; }

    if (ch === '>') {
      if (cleaned[i + 1] === '>' || cleaned[i + 1] === '|') i++;
      let j = i + 1;
      while (j < cleaned.length && /\s/.test(cleaned[j])) j++;
      let token = '';
      let qSingle = false;
      let qDouble = false;
      while (j < cleaned.length) {
        const c = cleaned[j];
        if (qSingle) {
          if (c === "'") qSingle = false;
          else token += c;
          j++;
        } else if (qDouble) {
          if (c === '\\' && j + 1 < cleaned.length) { token += cleaned[j + 1]; j += 2; }
          else if (c === '"') { qDouble = false; j++; }
          else { token += c; j++; }
        } else if (c === "'") {
          qSingle = true; j++;
        } else if (c === '"') {
          qDouble = true; j++;
        } else if (c === '\\' && j + 1 < cleaned.length) {
          token += cleaned[j + 1]; j += 2;
        } else if (/\s|[;&|><]/.test(c)) {
          break;
        } else {
          token += c; j++;
        }
      }
      if (token && token !== '/dev/null' && !token.startsWith('&')) {
        targets.push(token);
      }
      i = j - 1;
    }
  }
  return targets;
}

function hasAnyUnquotedRedirection(segment) {
  const cleaned = stripSafeRedirections(segment);
  let inSingle = false;
  let inDouble = false;
  for (let i = 0; i < cleaned.length; i++) {
    const ch = cleaned[i];
    if (inSingle) { if (ch === "'") inSingle = false; continue; }
    if (inDouble) {
      if (ch === '\\') { i++; continue; }
      if (ch === '"') inDouble = false;
      continue;
    }
    if (ch === '\\') { i++; continue; }
    if (ch === "'") { inSingle = true; continue; }
    if (ch === '"') { inDouble = true; continue; }
    if (ch === '>' || ch === '<') return true;
  }
  return false;
}

function tokenizeSegment(segment) {
  const cleaned = stripSafeRedirections(segment);
  const tokens = [];
  let cur = '';
  let hasToken = false;
  let inSingle = false;
  let inDouble = false;

  for (let i = 0; i < cleaned.length; i++) {
    const ch = cleaned[i];
    if (inSingle) {
      if (ch === "'") inSingle = false;
      else cur += ch;
      hasToken = true;
      continue;
    }
    if (inDouble) {
      if (ch === '\\') {
        if (i + 1 >= cleaned.length) return null;
        cur += cleaned[++i];
      } else if (ch === '"') {
        inDouble = false;
      } else {
        cur += ch;
      }
      hasToken = true;
      continue;
    }
    if (ch === '\\') {
      if (i + 1 >= cleaned.length) return null;
      cur += cleaned[++i];
      hasToken = true;
      continue;
    }
    if (ch === "'") {
      inSingle = true;
      hasToken = true;
      continue;
    }
    if (ch === '"') {
      inDouble = true;
      hasToken = true;
      continue;
    }
    if (/\s/.test(ch)) {
      if (hasToken) {
        tokens.push(cur);
        cur = '';
        hasToken = false;
      }
      continue;
    }
    cur += ch;
    hasToken = true;
  }

  if (inSingle || inDouble) return null;
  if (hasToken) tokens.push(cur);
  return tokens;
}

function stripLeadingEnvAssignments(tokens) {
  let idx = 0;
  const envVars = [];
  while (idx < tokens.length && /^[A-Za-z_][A-Za-z0-9_]*=/.test(tokens[idx])) {
    const eq = tokens[idx].indexOf('=');
    envVars.push(tokens[idx].slice(0, eq));
    idx++;
  }
  return { envVars, rest: tokens.slice(idx) };
}

function unwrapCommandTokens(tokens) {
  let { envVars, rest } = stripLeadingEnvAssignments(tokens);
  const wrappers = new Set(['command', 'exec', 'builtin', 'nohup', 'time', 'nice', 'busybox', 'toybox']);
  while (rest.length > 0) {
    const base = path.posix.basename(rest[0].replace(/\\/g, '/'));
    if (wrappers.has(base)) {
      rest = rest.slice(1);
      while (rest.length > 0 && rest[0].startsWith('-')) rest = rest.slice(1);
      const more = stripLeadingEnvAssignments(rest);
      envVars = envVars.concat(more.envVars);
      rest = more.rest;
    } else if (base === 'env') {
      let i = 1;
      while (i < rest.length && (rest[i].startsWith('-') || /^[A-Za-z_][A-Za-z0-9_]*=/.test(rest[i]))) {
        if (/^[A-Za-z_][A-Za-z0-9_]*=/.test(rest[i])) {
          envVars.push(rest[i].slice(0, rest[i].indexOf('=')));
        }
        i++;
      }
      if (i < rest.length) {
        rest = rest.slice(i);
      } else {
        break;
      }
    } else {
      break;
    }
  }
  return { envVars, rest };
}

function isHardDeniedRmTarget(target) {
  const norm = String(target || '').replace(/\\/g, '/').trim().replace(/\/+$/, '');
  const critical = new Set([
    '',
    '/',
    '/*',
    '/system',
    '/data',
    '/proc',
    '/sys',
    '/dev',
    '/etc',
    '/var',
    '/usr',
    '/bin',
    '/sbin',
    '/lib',
    '/lib64',
    '/root',
    '/boot',
    '/opt',
    '/apex',
    '/vendor'
  ]);
  return critical.has(norm);
}

function findHardDeniedShellReason(command, cwd = THANH_HOME) {
  if (typeof command !== 'string' || !command.trim()) return null;
  if (/:\(\)\s*\{\s*:\s*\|\s*:\s*&\s*\}\s*;\s*:/.test(command)) {
    return 'fork bomb';
  }
  const segments = splitShellSegments(command, { allowUnsafeConstructs: true }) || [command];
  let currentCwd = cwd;

  for (const seg of segments) {
    for (const redirectTarget of extractWriteRedirectionTargets(seg)) {
      if (isWriteOutsideAllowedRoots(redirectTarget, currentCwd, cwd)) {
        return `write outside allowed roots (${redirectTarget})`;
      }
    }

    const rawTokens = tokenizeSegment(seg);
    if (!rawTokens || rawTokens.length === 0) continue;
    const { rest } = unwrapCommandTokens(rawTokens);
    if (rest.length === 0) continue;

    const rawCmd = rest[0];
    const baseCmd = path.posix.basename(rawCmd.replace(/\\/g, '/')).toLowerCase();
    const args = rest.slice(1);

    if (HARD_DENY_BINARIES.has(baseCmd) || baseCmd.startsWith('mkfs.')) {
      return baseCmd;
    }

    if (baseCmd === 'cd' && args.length === 1 && !args[0].startsWith('-')) {
      const nextDir = expandTilde(args[0]);
      currentCwd = (path.posix.isAbsolute(nextDir) || path.isAbsolute(nextDir))
        ? nextDir
        : `${currentCwd.replace(/\\/g, '/')}/${nextDir}`;
      continue;
    }

    if (baseCmd === 'dd') {
      for (const a of args) {
        if (a.startsWith('if=')) return 'dd if=';
        if (a.startsWith('of=')) {
          const outPath = a.slice(3);
          if (outPath !== '/dev/null' && isWriteOutsideAllowedRoots(outPath, currentCwd, cwd)) {
            return `write outside allowed roots (${outPath})`;
          }
        }
      }
    }

    if (baseCmd === 'rm' || baseCmd === 'rmdir') {
      for (const a of args) {
        if (a === '--no-preserve-root') return 'rm --no-preserve-root';
        if (a.startsWith('-')) continue;
        if (isHardDeniedRmTarget(a) || isWriteOutsideAllowedRoots(a, currentCwd, cwd)) {
          return `write outside allowed roots (${a})`;
        }
      }
    }

    if (['mkdir', 'touch', 'truncate', 'shred', 'mktemp'].includes(baseCmd)) {
      for (const a of args) {
        if (a.startsWith('-')) continue;
        if (isWriteOutsideAllowedRoots(a, currentCwd, cwd)) {
          return `write outside allowed roots (${a})`;
        }
      }
    }

    if (baseCmd === 'tee') {
      for (const a of args) {
        if (a.startsWith('-') || a === '/dev/null') continue;
        if (isWriteOutsideAllowedRoots(a, currentCwd, cwd)) {
          return `write outside allowed roots (${a})`;
        }
      }
    }

    if (['chmod', 'chown', 'chgrp'].includes(baseCmd)) {
      const positional = args.filter((a) => !a.startsWith('-'));
      // First positional is mode/owner, rest are target paths
      for (const target of positional.slice(1)) {
        if (isWriteOutsideAllowedRoots(target, currentCwd, cwd)) {
          return `write outside allowed roots (${target})`;
        }
      }
    }

    if (['cp', 'mv', 'ln', 'install'].includes(baseCmd)) {
      const positional = [];
      for (let i = 0; i < args.length; i++) {
        if (args[i] === '-t' || args[i] === '--target-directory') {
          if (args[i + 1] && isWriteOutsideAllowedRoots(args[i + 1], currentCwd, cwd)) {
            return `write outside allowed roots (${args[i + 1]})`;
          }
          i++;
          continue;
        }
        if (args[i].startsWith('-')) continue;
        positional.push(args[i]);
      }
      if (baseCmd === 'mv') {
        for (const p of positional) {
          if (isWriteOutsideAllowedRoots(p, currentCwd, cwd)) {
            return `write outside allowed roots (${p})`;
          }
        }
      } else if (positional.length >= 2) {
        const dest = positional[positional.length - 1];
        if (isWriteOutsideAllowedRoots(dest, currentCwd, cwd)) {
          return `write outside allowed roots (${dest})`;
        }
      }
    }

    if ((baseCmd === 'sed' || baseCmd === 'perl') && args.some((a) => a === '-i' || a.startsWith('-i'))) {
      const positional = args.filter((a) => !a.startsWith('-'));
      // Last positional args after script expression are files
      for (const fileArg of positional.slice(1)) {
        if (isWriteOutsideAllowedRoots(fileArg, currentCwd, cwd)) {
          return `write outside allowed roots (${fileArg})`;
        }
      }
    }
  }

  return null;
}

function isArgPathInsideCwd(arg, currentCwd, rootCwd) {
  if (typeof arg !== 'string' || !arg.trim()) return false;
  const trimmed = arg.trim();
  if (trimmed.startsWith('~')) {
    if (trimmed !== '~' && !trimmed.startsWith('~/') && !trimmed.startsWith('~\\')) return false;
  }
  const expanded = expandTilde(trimmed);
  const normCur = String(currentCwd || THANH_HOME).replace(/\\/g, '/');
  const candidate = (path.posix.isAbsolute(expanded) || path.isAbsolute(expanded))
    ? expanded
    : `${normCur}/${expanded}`;
  return isPathInsideCwd(candidate, rootCwd);
}

function isInsideDisposableBuildDir(arg, currentCwd, rootCwd) {
  if (!isArgPathInsideCwd(arg, currentCwd, rootCwd)) return false;
  const expanded = expandTilde(arg.trim()).replace(/\\/g, '/');
  const normCur = String(currentCwd || THANH_HOME).replace(/\\/g, '/');
  const normRoot = String(rootCwd || THANH_HOME).replace(/\\/g, '/');
  const full = path.posix.isAbsolute(expanded) ? expanded : `${normCur}/${expanded}`;
  const normalizedFull = path.posix.normalize(full).replace(/\/+$/, '');
  const normalizedRoot = path.posix.normalize(normRoot).replace(/\/+$/, '');
  if (!normalizedFull.startsWith(`${normalizedRoot}/`)) return false;
  const rel = normalizedFull.slice(normalizedRoot.length + 1);
  if (!rel || rel.startsWith('..')) return false;
  const parts = rel.split('/').filter(Boolean);
  return parts.some((p) => p === 'node_modules' || p === 'dist' || p === 'build');
}

function looksLikePathToken(arg, currentCwd, rootCwd) {
  if (typeof arg !== 'string' || !arg) return false;
  if (
    arg === '..' ||
    arg.startsWith('/') ||
    arg.startsWith('~') ||
    arg.startsWith('../') ||
    arg.startsWith('..\\') ||
    arg.includes('/../') ||
    /^[A-Za-z]:[\\/]/.test(arg)
  ) {
    return true;
  }
  if (arg.includes('/') || arg.includes('\\')) {
    return !isArgPathInsideCwd(arg, currentCwd, rootCwd);
  }
  return false;
}

function isSafeGitSegment(args, currentCwd, rootCwd) {
  let i = 0;
  let effectiveCwd = currentCwd;
  while (i < args.length && args[i].startsWith('-')) {
    const flag = args[i];
    if (flag === '-C') {
      const dir = args[i + 1];
      if (!dir || !isArgPathInsideCwd(dir, effectiveCwd, rootCwd)) return false;
      effectiveCwd = path.posix.isAbsolute(dir) ? dir : `${effectiveCwd.replace(/\\/g, '/')}/${dir}`;
      i += 2;
      continue;
    }
    if (flag === '--git-dir' || flag === '--work-tree') {
      const dir = args[i + 1];
      if (!dir || !isArgPathInsideCwd(dir, effectiveCwd, rootCwd)) return false;
      i += 2;
      continue;
    }
    if (flag.startsWith('--git-dir=') || flag.startsWith('--work-tree=')) {
      const dir = flag.slice(flag.indexOf('=') + 1);
      if (!dir || !isArgPathInsideCwd(dir, effectiveCwd, rootCwd)) return false;
      i++;
      continue;
    }
    if (flag === '-c') {
      const cfg = String(args[i + 1] || '').toLowerCase();
      if (!cfg || cfg.includes('core.sshcommand') || cfg.includes('core.fsmonitor') || cfg.includes('alias.') || cfg.includes('filter.')) {
        return false;
      }
      i += 2;
      continue;
    }
    i++;
  }

  if (i >= args.length) return false;
  const sub = args[i];
  const subArgs = args.slice(i + 1);

  // Risky git commands always ask
  if (['push', 'reset', 'clean', 'rebase', 'pull', 'fetch', 'merge', 'clone', 'am', 'apply', 'bisect', 'filter-branch', 'submodule', 'worktree', 'config', 'remote'].includes(sub)) {
    if (sub === 'remote') {
      return subArgs.length === 0 || (subArgs.length === 1 && (subArgs[0] === '-v' || subArgs[0] === '--verbose'));
    }
    return false;
  }

  // Disallow --force / -f on any git command
  if (subArgs.some((a) => a === '-f' || a === '--force' || a === '--force-with-lease' || a === '--hard')) {
    return false;
  }

  if (['status', 'log', 'diff', 'show', 'rev-parse'].includes(sub)) {
    for (let j = 0; j < subArgs.length; j++) {
      const a = subArgs[j];
      if (a.startsWith('--output=')) {
        if (!isArgPathInsideCwd(a.slice('--output='.length), effectiveCwd, rootCwd)) return false;
      } else if (a === '--output' || a === '-o') {
        if (!subArgs[j + 1] || !isArgPathInsideCwd(subArgs[j + 1], effectiveCwd, rootCwd)) return false;
        j++;
      } else if (looksLikePathToken(a, effectiveCwd, rootCwd) && !isArgPathInsideCwd(a, effectiveCwd, rootCwd)) {
        return false;
      }
    }
    return true;
  }

  if (sub === 'branch') {
    // Allow listing/showing current branch, disallow deleting (-d/-D) or moving (-m/-M/-C)
    if (subArgs.some((a) => /^-[dDmMcCf]/.test(a) || ['--delete', '--move', '--copy', '--force'].includes(a))) {
      return false;
    }
    return true;
  }

  if (sub === 'blame') {
    const paths = subArgs.filter((a) => !a.startsWith('-'));
    return paths.length > 0 && paths.every((p) => isArgPathInsideCwd(p, effectiveCwd, rootCwd));
  }

  if (sub === 'add') {
    for (const a of subArgs) {
      if (a === '--') continue;
      if (a.startsWith('-')) continue;
      if (!isArgPathInsideCwd(a, effectiveCwd, rootCwd)) return false;
    }
    return subArgs.length > 0;
  }

  if (sub === 'commit') {
    for (let j = 0; j < subArgs.length; j++) {
      const a = subArgs[j];
      if (a === '-m' || a === '--message' || a === '--author') {
        j++;
        continue;
      }
      if (a === '-F' || a === '--file') {
        if (!subArgs[j + 1] || !isArgPathInsideCwd(subArgs[j + 1], effectiveCwd, rootCwd)) return false;
        j++;
        continue;
      }
      if (a.startsWith('-')) continue;
      if (!isArgPathInsideCwd(a, effectiveCwd, rootCwd)) return false;
    }
    return true;
  }

  if (sub === 'stash') {
    return true;
  }

  if (sub === 'checkout') {
    // Brief: git checkout -b inside cwd is safe
    const hasB = subArgs.includes('-b') || subArgs.includes('-B');
    if (!hasB) return false;
    return !subArgs.some((a) => looksLikePathToken(a, effectiveCwd, rootCwd) && !isArgPathInsideCwd(a, effectiveCwd, rootCwd));
  }

  if (sub === 'switch') {
    if (subArgs.some((a) => a === '--discard-changes' || a === '-f' || a === '--force')) return false;
    return true;
  }

  return false;
}

function isPureReadSegment(rawSegment, currentCwd, rootCwd) {
  if (hasAnyUnquotedRedirection(rawSegment)) return false;
  const rawTokens = tokenizeSegment(rawSegment);
  if (!rawTokens || rawTokens.length === 0) return false;
  const { envVars, rest } = stripLeadingEnvAssignments(rawTokens);
  if (envVars.some((v) => DANGEROUS_ENV_VARS.has(v))) return false;
  if (rest.length === 0) return false;

  const cmd = rest[0];
  if (cmd.includes('/') || cmd.includes('\\')) return false;

  const args = rest.slice(1);

  if (['pwd', 'whoami', 'date', 'uname', 'free', 'ps', 'echo'].includes(cmd)) {
    return true;
  }

  if (cmd === 'env' || cmd === 'printenv') {
    return args.every((a) => !a.startsWith('-') && !a.includes('=') && !a.includes('/'));
  }

  if (cmd === 'which') {
    return args.length > 0 && args.every((a) => !a.startsWith('-') || a === '-a');
  }

  if (['ls', 'cat', 'head', 'tail', 'wc', 'tree', 'stat', 'file', 'du', 'df'].includes(cmd)) {
    const valueFlags = new Set(['-n', '-c', '-L', '-d', '--max-depth', '--lines', '--bytes']);
    for (let i = 0; i < args.length; i++) {
      const a = args[i];
      if (valueFlags.has(a)) {
        i++;
        continue;
      }
      if (a.startsWith('-')) continue;
      if (!isArgPathInsideCwd(a, currentCwd, rootCwd)) return false;
    }
    return true;
  }

  if (cmd === 'grep' || cmd === 'rg') {
    const valueFlags = new Set([
      '-e', '--regexp', '-A', '-B', '-C', '-m', '--max-count',
      '-g', '--glob', '-t', '--type', '--type-not', '--include', '--exclude', '--exclude-dir'
    ]);
    let hasExplicitPattern = false;
    const positional = [];
    for (let i = 0; i < args.length; i++) {
      const a = args[i];
      if (a === '-f' || a === '--file' || a.startsWith('--file=') || a === '--pre') {
        return false;
      }
      if (a === '-e' || a === '--regexp' || a.startsWith('-e') || a.startsWith('--regexp=')) {
        hasExplicitPattern = true;
      }
      if (valueFlags.has(a)) {
        i++;
        continue;
      }
      if (a === '--') {
        positional.push(...args.slice(i + 1));
        break;
      }
      if (a.startsWith('-')) continue;
      positional.push(a);
    }
    const pathArgs = hasExplicitPattern ? positional : positional.slice(1);
    return pathArgs.every((p) => isArgPathInsideCwd(p, currentCwd, rootCwd));
  }

  if (cmd === 'find') {
    const forbidden = new Set(['-delete', '-exec', '-execdir', '-ok', '-okdir', '-fprint', '-fprint0', '-fprintf', '-fls']);
    if (args.some((a) => forbidden.has(a))) return false;
    let i = 0;
    while (i < args.length && !args[i].startsWith('-') && args[i] !== '(' && args[i] !== '!') {
      if (!isArgPathInsideCwd(args[i], currentCwd, rootCwd)) return false;
      i++;
    }
    return true;
  }

  if (cmd === 'git') {
    const sub = args.find((a) => !a.startsWith('-'));
    if (!['status', 'log', 'diff', 'show', 'branch', 'remote', 'rev-parse', 'blame'].includes(sub)) {
      return false;
    }
    return isSafeGitSegment(args, currentCwd, rootCwd);
  }

  return false;
}

function classifyAutoSegment(rawSegment, currentCwd, rootCwd) {
  if (hasAnyUnquotedRedirection(rawSegment)) return { safe: false, nextCwd: currentCwd };
  const rawTokens = tokenizeSegment(rawSegment);
  if (!rawTokens || rawTokens.length === 0) return { safe: false, nextCwd: currentCwd };

  const { envVars, rest } = stripLeadingEnvAssignments(rawTokens);
  if (envVars.some((v) => DANGEROUS_ENV_VARS.has(v))) return { safe: false, nextCwd: currentCwd };
  if (rest.length === 0) return { safe: false, nextCwd: currentCwd };

  const cmd = rest[0];
  const args = rest.slice(1);

  if (cmd === 'cd') {
    if (args.length !== 1 || args[0].startsWith('-')) return { safe: false, nextCwd: currentCwd };
    const target = args[0];
    if (!isArgPathInsideCwd(target, currentCwd, rootCwd)) return { safe: false, nextCwd: currentCwd };
    const expanded = expandTilde(target);
    const nextCwd = (path.posix.isAbsolute(expanded) || path.isAbsolute(expanded))
      ? expanded
      : `${currentCwd.replace(/\\/g, '/')}/${expanded}`;
    return { safe: true, nextCwd };
  }

  if (isPureReadSegment(rawSegment, currentCwd, rootCwd)) {
    return { safe: true, nextCwd: currentCwd };
  }

  // Allow ./gradlew in cwd, reject other slash-invoked binaries
  if (cmd.includes('/') || cmd.includes('\\')) {
    if (cmd !== './gradlew') return { safe: false, nextCwd: currentCwd };
  }

  if (cmd === 'git') {
    return { safe: isSafeGitSegment(args, currentCwd, rootCwd), nextCwd: currentCwd };
  }

  if (['npm', 'pnpm', 'yarn'].includes(cmd)) {
    if (args.some((a) => a === '-g' || a === '--global' || a === 'global' || a === 'dlx' || a === 'exec' || a === 'publish' || a === 'login' || a === 'adduser')) {
      return { safe: false, nextCwd: currentCwd };
    }
    for (let i = 0; i < args.length; i++) {
      const a = args[i];
      if (a === '--prefix' || a === '-C' || a === '--cwd' || a === '--dir') {
        if (!args[i + 1] || !isArgPathInsideCwd(args[i + 1], currentCwd, rootCwd)) {
          return { safe: false, nextCwd: currentCwd };
        }
        i++;
      } else if (a.startsWith('--prefix=') || a.startsWith('--cwd=') || a.startsWith('--dir=')) {
        const dir = a.slice(a.indexOf('=') + 1);
        if (!dir || !isArgPathInsideCwd(dir, currentCwd, rootCwd)) {
          return { safe: false, nextCwd: currentCwd };
        }
      }
    }
    const sub = args.find((a) => !a.startsWith('-'));
    if (!sub) return { safe: cmd === 'yarn', nextCwd: currentCwd };
    const allowedSubs = new Set(['run', 'test', 't', 'lint', 'build', 'ci', 'install', 'i', 'typecheck', 'check']);
    if (!allowedSubs.has(sub)) return { safe: false, nextCwd: currentCwd };
    const subIdx = args.indexOf(sub);
    for (const a of args.slice(subIdx + 1)) {
      if (a.startsWith('-')) continue;
      if (looksLikePathToken(a, currentCwd, rootCwd) && !isArgPathInsideCwd(a, currentCwd, rootCwd)) {
        return { safe: false, nextCwd: currentCwd };
      }
    }
    return { safe: true, nextCwd: currentCwd };
  }

  if (cmd === 'npx') {
    if (args.some((a) => a === '-y' || a === '--yes' || a === '-p' || a === '--package' || a === '-c' || a === '--call')) {
      return { safe: false, nextCwd: currentCwd };
    }
    const toolIdx = args.findIndex((a) => !a.startsWith('-'));
    if (toolIdx === -1) return { safe: false, nextCwd: currentCwd };
    const toolName = args[toolIdx];
    const toolArgs = args.slice(toolIdx + 1);
    const allowedNpx = new Set(['tsc', 'eslint', 'prettier', 'vitest', 'jest']);
    if (!allowedNpx.has(toolName)) return { safe: false, nextCwd: currentCwd };
    if (toolName === 'prettier' && !toolArgs.includes('--check') && !toolArgs.includes('-c') && !toolArgs.includes('--list-different')) {
      return { safe: false, nextCwd: currentCwd };
    }
    for (const a of toolArgs) {
      if (a.startsWith('-')) continue;
      if (looksLikePathToken(a, currentCwd, rootCwd) && !isArgPathInsideCwd(a, currentCwd, rootCwd)) {
        return { safe: false, nextCwd: currentCwd };
      }
    }
    return { safe: true, nextCwd: currentCwd };
  }

  if (cmd === 'node') {
    if (args.length === 0) return { safe: false, nextCwd: currentCwd };
    const evalFlags = new Set(['-e', '--eval', '-p', '--print', '-r', '--require', '--import', '--loader']);
    if (args.some((a) => evalFlags.has(a) || a.startsWith('--eval=') || a.startsWith('--print=') || a.startsWith('--require=') || a.startsWith('--import='))) {
      return { safe: false, nextCwd: currentCwd };
    }
    const isTestRunner = args.includes('--test');
    const positional = args.filter((a) => !a.startsWith('-'));
    if (!isTestRunner && positional.length === 0) return { safe: false, nextCwd: currentCwd };
    if (!isTestRunner && !isArgPathInsideCwd(positional[0], currentCwd, rootCwd)) {
      return { safe: false, nextCwd: currentCwd };
    }
    for (const p of positional) {
      if (!isArgPathInsideCwd(p, currentCwd, rootCwd)) {
        return { safe: false, nextCwd: currentCwd };
      }
    }
    return { safe: true, nextCwd: currentCwd };
  }

  if (cmd === 'python' || cmd === 'python3') {
    if (args.length === 0) return { safe: false, nextCwd: currentCwd };
    if (args.includes('-c') || args.includes('--command')) return { safe: false, nextCwd: currentCwd };
    if (args[0] === '-m') {
      const mod = args[1];
      const modArgs = args.slice(2);
      if (mod === 'pytest' || mod === 'unittest') {
        const ok = modArgs.every((a) => a.startsWith('-') || isArgPathInsideCwd(a, currentCwd, rootCwd));
        return { safe: ok, nextCwd: currentCwd };
      }
      if (mod === 'pip') {
        return { safe: modArgs[0] === 'list' && modArgs.slice(1).every((a) => a.startsWith('-')), nextCwd: currentCwd };
      }
      return { safe: false, nextCwd: currentCwd };
    }
    const positional = args.filter((a) => !a.startsWith('-'));
    if (positional.length === 0 || !isArgPathInsideCwd(positional[0], currentCwd, rootCwd)) {
      return { safe: false, nextCwd: currentCwd };
    }
    const allInside = positional.slice(1).every((a) => !looksLikePathToken(a, currentCwd, rootCwd) || isArgPathInsideCwd(a, currentCwd, rootCwd));
    return { safe: allInside, nextCwd: currentCwd };
  }

  if (cmd === 'pip' || cmd === 'pip3') {
    return { safe: args[0] === 'list' && args.slice(1).every((a) => a.startsWith('-')), nextCwd: currentCwd };
  }

  if (cmd === 'pytest') {
    for (let i = 0; i < args.length; i++) {
      const a = args[i];
      if (a === '--rootdir' || a === '-c') {
        if (!args[i + 1] || !isArgPathInsideCwd(args[i + 1], currentCwd, rootCwd)) return { safe: false, nextCwd: currentCwd };
        i++;
        continue;
      }
      if (a.startsWith('-')) continue;
      if (!isArgPathInsideCwd(a, currentCwd, rootCwd)) return { safe: false, nextCwd: currentCwd };
    }
    return { safe: true, nextCwd: currentCwd };
  }

  if (cmd === 'go') {
    const sub = args[0];
    if (!['test', 'build', 'vet'].includes(sub)) return { safe: false, nextCwd: currentCwd };
    const subArgs = args.slice(1);
    for (let i = 0; i < subArgs.length; i++) {
      const a = subArgs[i];
      if (a === '-o') {
        if (!subArgs[i + 1] || !isArgPathInsideCwd(subArgs[i + 1], currentCwd, rootCwd)) return { safe: false, nextCwd: currentCwd };
        i++;
        continue;
      }
      if (a === '-exec') return { safe: false, nextCwd: currentCwd };
      if (a.startsWith('-')) continue;
      const pkgPath = a.replace(/\/\.\.\.$/, '') || '.';
      if (!isArgPathInsideCwd(pkgPath, currentCwd, rootCwd)) return { safe: false, nextCwd: currentCwd };
    }
    return { safe: true, nextCwd: currentCwd };
  }

  if (cmd === 'cargo') {
    const sub = args[0];
    if (!['build', 'test', 'check', 'clippy'].includes(sub)) return { safe: false, nextCwd: currentCwd };
    const subArgs = args.slice(1);
    for (let i = 0; i < subArgs.length; i++) {
      const a = subArgs[i];
      if (a === '--manifest-path' || a === '--target-dir' || a === '--out-dir') {
        if (!subArgs[i + 1] || !isArgPathInsideCwd(subArgs[i + 1], currentCwd, rootCwd)) return { safe: false, nextCwd: currentCwd };
        i++;
        continue;
      }
      if (a.startsWith('--manifest-path=') || a.startsWith('--target-dir=') || a.startsWith('--out-dir=')) {
        const p = a.slice(a.indexOf('=') + 1);
        if (!p || !isArgPathInsideCwd(p, currentCwd, rootCwd)) return { safe: false, nextCwd: currentCwd };
      }
    }
    return { safe: true, nextCwd: currentCwd };
  }

  if (cmd === 'gradle' || cmd === './gradlew') {
    for (let i = 0; i < args.length; i++) {
      const a = args[i];
      if (a === '-p' || a === '--project-dir' || a === '-b' || a === '--build-file' || a === '-c' || a === '--settings-file' || a === '-I' || a === '--init-script') {
        if (!args[i + 1] || !isArgPathInsideCwd(args[i + 1], currentCwd, rootCwd)) return { safe: false, nextCwd: currentCwd };
        i++;
        continue;
      }
      if (a.startsWith('-')) continue;
      if (looksLikePathToken(a, currentCwd, rootCwd) && !isArgPathInsideCwd(a, currentCwd, rootCwd)) {
        return { safe: false, nextCwd: currentCwd };
      }
    }
    return { safe: args.length > 0, nextCwd: currentCwd };
  }

  if (cmd === 'make') {
    for (let i = 0; i < args.length; i++) {
      const a = args[i];
      if (a === '-C' || a === '-f' || a === '--file' || a === '--makefile' || a === '--directory') {
        if (!args[i + 1] || !isArgPathInsideCwd(args[i + 1], currentCwd, rootCwd)) return { safe: false, nextCwd: currentCwd };
        i++;
        continue;
      }
      if (a.startsWith('-')) continue;
      if (a.includes('=') || (looksLikePathToken(a, currentCwd, rootCwd) && !isArgPathInsideCwd(a, currentCwd, rootCwd))) {
        return { safe: false, nextCwd: currentCwd };
      }
    }
    return { safe: true, nextCwd: currentCwd };
  }

  if (cmd === 'mkdir' || cmd === 'touch') {
    const paths = args.filter((a) => !a.startsWith('-'));
    return {
      safe: paths.length > 0 && paths.every((p) => isArgPathInsideCwd(p, currentCwd, rootCwd)),
      nextCwd: currentCwd
    };
  }

  if (cmd === 'cp' || cmd === 'mv') {
    const paths = [];
    for (let i = 0; i < args.length; i++) {
      const a = args[i];
      if (a === '-t' || a === '--target-directory') {
        if (!args[i + 1] || !isArgPathInsideCwd(args[i + 1], currentCwd, rootCwd)) return { safe: false, nextCwd: currentCwd };
        paths.push(args[i + 1]);
        i++;
        continue;
      }
      if (a.startsWith('-')) continue;
      paths.push(a);
    }
    return {
      safe: paths.length >= 2 && paths.every((p) => isArgPathInsideCwd(p, currentCwd, rootCwd)),
      nextCwd: currentCwd
    };
  }

  if (cmd === 'rm' || cmd === 'rmdir') {
    const paths = args.filter((a) => !a.startsWith('-'));
    return {
      safe: paths.length > 0 && paths.every((p) => isInsideDisposableBuildDir(p, currentCwd, rootCwd)),
      nextCwd: currentCwd
    };
  }

  return { safe: false, nextCwd: currentCwd };
}

export function isSafeBashCommand(command, cwd = THANH_HOME) {
  if (typeof command !== 'string') return false;
  if (isHardDeniedCommand(command) || findHardDeniedShellReason(command, cwd)) return false;

  const segments = splitShellSegments(command);
  if (!segments || segments.length === 0) return false;

  let currentCwd = cwd;
  for (const seg of segments) {
    const { safe, nextCwd } = classifyAutoSegment(seg, currentCwd, cwd);
    if (!safe) return false;
    currentCwd = nextCwd;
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

function findDenyZonePackageInText(text) {
  if (typeof text !== 'string' || !text) return null;
  const hard = isHardDeniedPackage(text);
  if (hard) return hard;
  const tokens = text.toLowerCase().split(/[^a-z0-9_.]+/).filter(Boolean);
  return tokens.find((tok) => isDenyZonePackage(tok)) || null;
}

/**
 * Evaluate permission policy for a tool invocation under one of the five permission modes:
 * - manual: only pure reads run alone (Read/Grep/Glob/LS, read-only shell); edits and other commands ask.
 * - accept-edits: edits inside session cwd run alone; commands ask unless read-only.
 * - plan: read-only exploration allowed; edits and commands with side effects are denied.
 * - auto (default): edits inside cwd + safe commands run alone; risky actions ask.
 * - bypass: nothing asks except the hard safety rules that stay on in every mode.
 *
 * Returns { decision: 'allow' | 'deny' | 'ask', risk?: 'medium' | 'high', reason?: string, summary: string, by?: 'policy' }
 */
export function evaluatePolicy(tool, input = {}, options = {}) {
  const cwd = options.cwd || THANH_HOME;
  const mode = normalizePermissionMode(options.mode);
  const rawName = normalizeToolName(tool);
  const shortAndroid = rawName.startsWith('mcp__android__')
    ? rawName.slice('mcp__android__'.length)
    : null;
  const args = input && typeof input === 'object' ? input : {};
  const summary = summarizeToolUse(rawName, args);

  // 1. Hard deny checks across all tools and arguments (stay ON in EVERY mode including bypass)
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
    const pkgStr = String(args.package || '');
    const matchedPkg = isHardDeniedPackage(pkgStr) || (isDenyZonePackage(pkgStr) ? pkgStr : null);
    if (matchedPkg) {
      return {
        decision: 'deny',
        by: 'policy',
        denyZone: true,
        reason: `Bị chặn mở ứng dụng ngân hàng/thanh toán/vùng cấm (hard-deny: ${matchedPkg})`,
        summary
      };
    }
  }

  const androidName = canonicalAndroidShortName(shortAndroid || rawName);
  if (androidName === 'type_text' && (args.password === true || args.isPassword === true)) {
    return {
      decision: 'deny',
      by: 'policy',
      reason: 'Bị chặn nhập văn bản vào ô mật khẩu (hard-deny: password)',
      summary
    };
  }

  if (androidName === 'batch_actions' && Array.isArray(args.steps)) {
    let highestAsk = null;
    for (const step of args.steps) {
      if (!step || typeof step !== 'object') continue;
      const stepTool = canonicalAndroidShortName(String(step.action || step.tool || step.type || step.op || '').trim());
      if (!stepTool || stepTool === 'batch_actions') continue;
      const stepArgs = (step.args && typeof step.args === 'object') ? step.args : step;
      const stepEval = evaluatePolicy(`mcp__android__${stepTool}`, stepArgs, options);
      if (stepEval.decision === 'deny') {
        return { ...stepEval, summary };
      }
      if (stepEval.decision === 'ask') {
        if (!highestAsk || stepEval.risk === 'high') {
          highestAsk = stepEval;
        }
      }
    }
    if (highestAsk) {
      return { ...highestAsk, summary };
    }
  }

  if (androidName === 'settings_put' && isHardDeniedSettingsKey(args.key)) {
    return {
      decision: 'deny',
      by: 'policy',
      reason: `Bị chặn thay đổi khóa cài đặt bảo mật (${args.key})`,
      summary
    };
  }

  if (androidName === 'app_manage' && isHardDeniedAppManagePackage(args.package)) {
    const denyZone = isDenyZonePackage(args.package);
    return {
      decision: 'deny',
      by: 'policy',
      denyZone,
      reason: `Bị chặn quản lý ứng dụng bảo vệ/hệ thống/vùng cấm (${args.package})`,
      summary
    };
  }

  if (androidName === 'power_saver' && String(args.action || '').toLowerCase() === 'app_standby_bucket' && isHardDeniedPowerPackage(args.package)) {
    const denyZone = isDenyZonePackage(args.package);
    return {
      decision: 'deny',
      by: 'policy',
      denyZone,
      reason: `Bị chặn thay đổi app standby bucket cho ứng dụng được bảo vệ (${args.package})`,
      summary
    };
  }

  if (androidName === 'root_file') {
    const deniedPath = isHardDeniedRootFilePath(args.path);
    if (deniedPath) {
      const dataPkg = extractPackageFromDataPath(normalizePosixPath(args.path));
      return {
        decision: 'deny',
        by: 'policy',
        denyZone: Boolean(dataPkg && isDenyZonePackage(dataPkg)),
        reason: `Bị chặn truy cập đường dẫn hệ thống cấm (${deniedPath})`,
        summary
      };
    }
  }

  if (androidName === 'system_diagnostics' && String(args.kind || '').toLowerCase() === 'dumpsys' && isHardDeniedDumpsysService(args.service)) {
    return {
      decision: 'deny',
      by: 'policy',
      reason: `Bị chặn đọc dịch vụ dumpsys nhạy cảm (${args.service})`,
      summary
    };
  }

  // Also block launching banking/deny-zone packages or running root/system destructive commands via Bash or root_shell
  if (rawName === 'Bash' || rawName === 'mcp__android__root_shell' || rawName === 'root_shell') {
    const cmdText = String(args.command ?? '');
    if (/\b(monkey|am\s+start|am\s+broadcast)\b/i.test(cmdText)) {
      const matchedPkg = findDenyZonePackageInText(cmdText);
      if (matchedPkg) {
        return {
          decision: 'deny',
          by: 'policy',
          denyZone: true,
          reason: `Bị chặn mở ứng dụng ngân hàng/thanh toán qua lệnh shell (${matchedPkg})`,
          summary
        };
      }
    }
    const parsedShell = parseShell(cmdText);
    const nestedDeny = parsedShell && shellRisk(parsedShell, { cwd, home: THANH_HOME, inside: isPathInsideCwd, hardDeny: findHardDeniedShellReason }) === 'deny';
    const hardShellReason = findHardDeniedShellReason(cmdText, cwd) || (nestedDeny ? 'nested shell command' : null);
    if (hardShellReason) {
      return {
        decision: 'deny',
        by: 'policy',
        reason: `Bị chặn bởi chính sách an toàn (hard-deny: ${hardShellReason})`,
        summary
      };
    }
  }

  // File write tools: enforce hard rule against writes outside /home/thanh and /sdcard in EVERY mode
  const isFileWriteTool =
    rawName === 'Edit' ||
    rawName === 'Write' ||
    rawName === 'MultiEdit' ||
    rawName === 'NotebookEdit';

  if (isFileWriteTool) {
    const targetPath = args.file_path || args.notebook_path || args.path || '';
    if (targetPath && isWriteOutsideAllowedRoots(targetPath, cwd, cwd)) {
      return {
        decision: 'deny',
        by: 'policy',
        reason: `Bị chặn ghi tệp ngoài /home/thanh và /sdcard (hard-deny: ${targetPath})`,
        summary
      };
    }
    if (Array.isArray(args.changes)) {
      for (const ch of args.changes) {
        const p = String(ch?.path || '');
        if (p && isWriteOutsideAllowedRoots(p, cwd, cwd)) {
          return {
            decision: 'deny',
            by: 'policy',
            reason: `Bị chặn ghi tệp ngoài /home/thanh và /sdcard (hard-deny: ${p})`,
            summary
          };
        }
      }
    }
  }

  // Bypass never asks; all immutable hard-deny checks above still apply.
  if (mode === 'bypass') return { decision: 'allow', by: 'policy', summary };

  // 2. Android tools
  if (androidName === 'settings_get' || androidName === 'system_diagnostics') {
    return { decision: 'allow', by: 'policy', summary };
  }

  if (androidName === 'app_manage') {
    const action = String(args.action || '').toLowerCase();
    if (action === 'info') {
      return { decision: 'allow', by: 'policy', summary };
    }
    if (mode === 'plan') {
      return { decision: 'deny', by: 'policy', reason: 'Chế độ lập kế hoạch (plan) không cho phép thay đổi trạng thái ứng dụng', summary };
    }
    if (mode === 'bypass') {
      return { decision: 'allow', by: 'policy', summary };
    }
    return {
      decision: 'ask',
      risk: action === 'force_stop' ? 'medium' : 'high',
      summary
    };
  }

  if (androidName === 'root_file') {
    const action = String(args.action || '').toLowerCase();
    const normPath = normalizePosixPath(args.path);
    if (['stat', 'list', 'read'].includes(action)) {
      if (isSafeRootReadPath(normPath)) {
        return { decision: 'allow', by: 'policy', summary };
      }
      if (mode === 'bypass') {
        return { decision: 'allow', by: 'policy', summary };
      }
      return { decision: 'ask', risk: 'medium', summary };
    }
    if (mode === 'plan') {
      return { decision: 'deny', by: 'policy', reason: 'Chế độ lập kế hoạch (plan) không cho phép ghi tệp hệ thống', summary };
    }
    if (mode === 'bypass') {
      return { decision: 'allow', by: 'policy', summary };
    }
    return { decision: 'ask', risk: 'high', summary };
  }

  if (androidName === 'power_saver') {
    const action = String(args.action || '').toLowerCase();
    if (action === 'status') {
      return { decision: 'allow', by: 'policy', summary };
    }
    if (mode === 'plan') {
      return { decision: 'deny', by: 'policy', reason: 'Chế độ lập kế hoạch (plan) không cho phép thay đổi chế độ tiết kiệm pin', summary };
    }
    if (mode === 'bypass') {
      return { decision: 'allow', by: 'policy', summary };
    }
    return { decision: 'ask', risk: 'medium', summary };
  }

  if (androidName === 'root_shell' || androidName === 'settings_put') {
    if (mode === 'plan') {
      return { decision: 'deny', by: 'policy', reason: 'Chế độ lập kế hoạch (plan) không cho phép thay đổi hệ thống', summary };
    }
    if (mode === 'bypass') {
      return { decision: 'allow', by: 'policy', summary };
    }
    return {
      decision: 'ask',
      risk: 'high',
      summary
    };
  }

  if (androidName === 'key') {
    if (mode === 'plan') {
      return { decision: 'deny', by: 'policy', reason: 'Chế độ lập kế hoạch (plan) không cho phép thao tác phím', summary };
    }
    if (mode === 'bypass') {
      return { decision: 'allow', by: 'policy', summary };
    }
    if (mode === 'manual') {
      return { decision: 'ask', risk: 'medium', summary };
    }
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

  if (AUTO_ALLOW_ANDROID_TOOLS.has(androidName)) {
    if (READ_ONLY_ANDROID_TOOLS.has(androidName)) {
      return { decision: 'allow', by: 'policy', summary };
    }
    if (mode === 'plan') {
      return { decision: 'deny', by: 'policy', reason: 'Chế độ lập kế hoạch (plan) không cho phép thao tác màn hình', summary };
    }
    if (mode === 'manual') {
      return { decision: 'ask', risk: 'medium', summary };
    }
    return {
      decision: 'allow',
      by: 'policy',
      summary
    };
  }

  // 3. Pure read tools (Read, Glob, Grep, LS) -> allowed in every mode
  if (PURE_READ_CLAUDE_TOOLS.has(rawName)) {
    return {
      decision: 'allow',
      by: 'policy',
      summary
    };
  }

  // 4. Read-like non-shell tools (WebFetch, WebSearch, Task, TodoWrite, TodoRead) -> ask in manual, allow in other modes
  if (READ_LIKE_CLAUDE_TOOLS.has(rawName)) {
    if (mode === 'manual') {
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

  // 5. Bash tool
  if (rawName === 'Bash') {
    const command = String(args.command ?? '');
    if (mode === 'bypass') {
      return { decision: 'allow', by: 'policy', summary };
    }
    if (mode === 'plan') {
      const segments = splitShellSegments(command);
      if (segments && segments.every((seg) => isPureReadSegment(seg, cwd, cwd))) {
        return { decision: 'allow', by: 'policy', summary };
      }
      return {
        decision: 'deny',
        by: 'policy',
        reason: 'Chế độ lập kế hoạch (plan) không cho phép chạy lệnh có tác dụng phụ',
        summary
      };
    }
    if (mode === 'manual' || mode === 'accept-edits') {
      if (isReadOnlyBashCommand(command) && isSafeBashCommand(command, cwd)) {
        return { decision: 'allow', by: 'policy', summary };
      }
      return {
        decision: 'ask',
        risk: 'medium',
        summary
      };
    }
    // Parse failures retain the old conservative check.
    const parsed = parseShell(command);
    const result = parsed ? shellRisk(parsed, { cwd, home: THANH_HOME, inside: isPathInsideCwd, hardDeny: findHardDeniedShellReason }) : 'unknown';
    if (result === 'deny') return { decision: 'deny', by: 'policy', summary, reason: 'Hard-denied nested shell command' };
    if (result === 'allow' || result === 'unknown' && isSafeBashCommand(command, cwd)) {
      return {
        decision: 'allow',
        by: 'policy',
        summary
      };
    }
    return {
      decision: 'ask',
      risk: 'high',
      summary
    };
  }

  // 6. Edit / Write / MultiEdit / NotebookEdit
  if (isFileWriteTool) {
    if (mode === 'plan') {
      return {
        decision: 'deny',
        by: 'policy',
        reason: 'Chế độ lập kế hoạch (plan) không cho phép sửa hoặc ghi tệp',
        summary
      };
    }
    if (mode === 'manual') {
      return {
        decision: 'ask',
        risk: 'medium',
        summary
      };
    }
    const targetPath = args.file_path || args.notebook_path || args.path || '';
    const insideCwd = targetPath
      ? isPathInsideCwd(targetPath, cwd)
      : (Array.isArray(args.changes) && args.changes.length > 0 && args.changes.every((c) => isPathInsideCwd(c?.path, cwd)));
    if (insideCwd) {
      return {
        decision: 'allow',
        by: 'policy',
        summary
      };
    }
    const allowedRoots = [THANH_HOME, '/sdcard', '/storage/emulated', ...(getTempFixtureRoot(cwd) ? [getTempFixtureRoot(cwd)] : [])];
    if (mode === 'bypass') {
      if (targetPath && !isDanglingSymlinkInsideRoots(targetPath, cwd, allowedRoots)) {
        return {
          decision: 'allow',
          by: 'policy',
          summary
        };
      }
      if (
        !targetPath &&
        Array.isArray(args.changes) &&
        args.changes.length > 0 &&
        args.changes.every((c) => c?.path && !isWriteOutsideAllowedRoots(String(c.path), cwd, cwd) && !isDanglingSymlinkInsideRoots(String(c.path), cwd, allowedRoots))
      ) {
        return {
          decision: 'allow',
          by: 'policy',
          summary
        };
      }
    }
    return {
      decision: 'ask',
      risk: 'medium',
      summary
    };
  }

  if (mode === 'auto' && /^mcp[_]/.test(rawName)) {
    const action = rawName.replace(/^mcp__[^_]+__|^mcp_[^_]+_/, '').replace(/([a-z])([A-Z])/g, '$1_$2');
    if (/(?:^|[_./-])(submit|send|publish|delete|pay|upload)(?:[_./-]|$)/i.test(action)) {
      return { decision: 'ask', risk: 'high', summary };
    }
    return { decision: 'allow', by: 'policy', summary };
  }

  // 7. Any other unknown tool
  if (mode === 'bypass') {
    return { decision: 'allow', by: 'policy', summary };
  }
  if (mode === 'plan') {
    return {
      decision: 'deny',
      by: 'policy',
      reason: 'Chế độ lập kế hoạch (plan) không cho phép gọi công cụ ngoài danh sách đọc',
      summary
    };
  }
  return {
    decision: 'ask',
    risk: 'medium',
    summary
  };
}
