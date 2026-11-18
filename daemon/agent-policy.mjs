import fsSync from 'node:fs';
import path from 'node:path';
import { THANH_HOME } from './adapters/base.mjs';
import { isHardDeniedCommand, isHardDeniedPackage } from './android-tools.mjs';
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

export function oneLine(str, maxLen = 160) {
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

