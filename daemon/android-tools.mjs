import { canonicalAndroidShortName, normalizeToolName } from './tool-names.mjs';
import crypto from 'node:crypto';
import { execFile } from 'node:child_process';
import { promises as fs } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';
import { assertOutsideDenyZone, isDenyZonePackage, isHardDeniedPackage, policyDenied, resolveAndroidLang } from './deny-zones.mjs';
export { HARD_DENY_PACKAGE_SUBSTRINGS, isHardDeniedPackage, resolveAndroidLang } from './deny-zones.mjs';

const execFileAsync = promisify(execFile);
const __dirname = path.dirname(fileURLToPath(import.meta.url));
const SCREEN_PY_PATH = path.join(__dirname, 'screen.py');
export const DEFAULT_IME_PACKAGE = 'vn.trungthanh.turboandroid';
export const DEFAULT_CHROOT_ROOT = '/data/local/linux-debian';
const PREV_IME_FILE = '/data/local/tmp/turbo_prev_ime';

export function resolveImeConfig(explicitPkg) {
  const raw = String(explicitPkg ?? process.env.TURBO_ANDROID_IME_PACKAGE ?? DEFAULT_IME_PACKAGE).trim() || DEFAULT_IME_PACKAGE;
  if (raw.includes('/')) {
    const [pkgPart, svcPart] = raw.split('/', 2);
    const pkg = pkgPart.trim() || DEFAULT_IME_PACKAGE;
    const svc = svcPart.trim() || '.TurboImeService';
    return {
      imePackage: pkg,
      imeComponent: `${pkg}/${svc}`,
      imeAction: `${pkg}.IME_COMMIT`
    };
  }
  return {
    imePackage: raw,
    imeComponent: `${raw}/.TurboImeService`,
    imeAction: `${raw}.IME_COMMIT`
  };
}

export function getNonAsciiError(lang) {
  return resolveAndroidLang(lang) === 'vi'
    ? 'Chưa hỗ trợ gõ ký tự không phải ASCII (tiếng Việt có dấu) qua input text.'
    : 'Non-ASCII characters (such as accented Vietnamese) are not supported via plain input text without Turbo Android IME.';
}

export const HARD_DENY_SETTINGS_KEYS = new Set([
  'adb_enabled',
  'development_settings_enabled',
  'enabled_accessibility_services',
  'install_non_market_apps',
  'verifier_verify_adb_installs'
]);

export const CORE_PROTECTED_PACKAGES = new Set([
  'android',
  'com.android.systemui',
  'com.android.settings',
  'me.weishu.kernelsu',
  'com.rifsxd.ksunext',
  DEFAULT_IME_PACKAGE,
  'com.xiaoxin.tweaks'
]);

export const HARD_DENY_DUMPSYS_SERVICES = [
  'clipboard',
  'autofill',
  'passwd',
  'password',
  'lock_settings',
  'keystore'
];

export const HARD_DENY_ROOT_PATH_PREFIXES = [
  '/data/adb',
  '/etc/turbo-android',
  '/var/log/turbo-android',
  `${DEFAULT_CHROOT_ROOT}/etc/turbo-android`,
  `${DEFAULT_CHROOT_ROOT}/var/log/turbo-android`,
  '/dev/block',
  '/data/misc/keystore',
  '/data/system/users'
];

export const APP_MANAGE_ACTIONS = new Set([
  'info',
  'force_stop',
  'clear_data',
  'enable',
  'disable',
  'grant_perm',
  'revoke_perm'
]);

export const ROOT_FILE_ACTIONS = new Set(['stat', 'list', 'read', 'write']);
export const DIAGNOSTIC_KINDS = new Set(['battery', 'memory', 'storage', 'thermal', 'logcat', 'dumpsys']);
export const POWER_SAVER_ACTIONS = new Set(['status', 'set_low_power', 'app_standby_bucket']);
export const STANDBY_BUCKETS = new Set(['active', 'working_set', 'frequent', 'rare', 'restricted']);

export function isHardDeniedSettingsKey(key) {
  const clean = String(key || '').trim().toLowerCase();
  return HARD_DENY_SETTINGS_KEYS.has(clean);
}

export function isProtectedInfraPackage(pkg) {
  const lower = String(pkg || '').trim().toLowerCase();
  if (!lower) return false;
  if (CORE_PROTECTED_PACKAGES.has(lower)) return true;
  const envImePkg = resolveImeConfig().imePackage.toLowerCase();
  if (envImePkg && lower === envImePkg) return true;
  if (lower.includes('lune') || lower.includes('crosscontrol')) return true;
  return isDenyZonePackage(lower);
}

export function isHardDeniedAppManagePackage(pkg) {
  return isProtectedInfraPackage(pkg);
}

export function isHardDeniedPowerPackage(pkg) {
  return isProtectedInfraPackage(pkg);
}

export function isHardDeniedDumpsysService(service) {
  const lower = String(service || '').trim().toLowerCase();
  if (!lower) return false;
  return HARD_DENY_DUMPSYS_SERVICES.some((pat) => lower.includes(pat));
}

export function normalizePosixPath(rawPath) {
  if (typeof rawPath !== 'string') return '';
  const trimmed = rawPath.trim();
  if (!trimmed || /[\0\r\n\\]/.test(trimmed) || !trimmed.startsWith('/')) return '';
  const norm = path.posix.normalize(trimmed);
  if (norm.length > 1 && norm.endsWith('/')) return norm.slice(0, -1);
  return norm;
}

function matchesPrefix(normPath, prefix) {
  return normPath === prefix || normPath.startsWith(`${prefix}/`);
}

export function extractPackageFromDataPath(normPath) {
  const patterns = [
    /^\/data\/data\/([^/]+)(?:\/|$)/,
    /^\/data\/user\/\d+\/([^/]+)(?:\/|$)/,
    /^\/data\/user_de\/\d+\/([^/]+)(?:\/|$)/,
    /^\/sdcard\/Android\/data\/([^/]+)(?:\/|$)/i,
    /^\/storage\/emulated\/\d+\/Android\/data\/([^/]+)(?:\/|$)/i,
    /^\/storage\/self\/primary\/Android\/data\/([^/]+)(?:\/|$)/i,
    /^\/mnt\/user\/\d+\/emulated\/\d+\/Android\/data\/([^/]+)(?:\/|$)/i
  ];
  for (const re of patterns) {
    const m = normPath.match(re);
    if (m && m[1]) return m[1];
  }
  return '';
}

export function isHardDeniedRootFilePath(rawPath) {
  const raw = String(rawPath || '');
  if (/[\0\r\n\\]/.test(raw)) return 'invalid path characters';
  const norm = normalizePosixPath(raw);
  if (!norm) return null;
  const lower = norm.toLowerCase();
  const segments = lower.split('/').filter(Boolean);
  if (segments.includes('service.d')) return 'service.d';
  const chrootRoot = String(process.env.TURBO_ANDROID_CHROOT_ROOT || DEFAULT_CHROOT_ROOT).trim().toLowerCase().replace(/\/+$/, '');
  const prefixes = chrootRoot && chrootRoot !== DEFAULT_CHROOT_ROOT
    ? [...HARD_DENY_ROOT_PATH_PREFIXES, `${chrootRoot}/etc/turbo-android`, `${chrootRoot}/var/log/turbo-android`]
    : HARD_DENY_ROOT_PATH_PREFIXES;
  for (const prefix of prefixes) {
    if (matchesPrefix(lower, prefix)) return prefix;
  }
  const dataPkg = extractPackageFromDataPath(norm);
  if (dataPkg && (isDenyZonePackage(dataPkg) || isProtectedInfraPackage(dataPkg))) {
    return `denied package data (${dataPkg})`;
  }
  return null;
}

export function isSafeRootReadPath(rawPath) {
  const norm = normalizePosixPath(rawPath);
  if (!norm) return false;
  if (isHardDeniedRootFilePath(norm)) return false;
  return (
    matchesPrefix(norm, '/data/local/tmp') ||
    matchesPrefix(norm, '/sdcard/Download') ||
    /^\/storage\/emulated\/\d+\/Download(?:\/|$)/.test(norm) ||
    matchesPrefix(norm, '/storage/self/primary/Download') ||
    /^\/mnt\/user\/\d+\/emulated\/\d+\/Download(?:\/|$)/.test(norm)
  );
}

export function redactSensitiveTokens(text) {
  return String(text ?? '')
    .replace(/(Authorization:\s*(?:Bearer|Basic|Token)\s+)[^\r\n"']+/gi, '$1[REDACTED]')
    .replace(/Bearer\s+[A-Za-z0-9._~+/=-]{6,}/gi, 'Bearer [REDACTED]')
    .replace(/([?&](?:token|access_token|auth|key|secret|password|apikey|api_key)=)[^&\s"']+/gi, '$1[REDACTED]')
    .replace(/\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b/g, '[REDACTED_JWT]')
    .replace(/\b[0-9a-fA-F]{32,}\b/g, '[REDACTED_HEX]');
}

export const HARD_DENY_COMMAND_SUBSTRINGS = [
  '/data/adb',
  'service.d',
  'lune',
  'crosscontrol',
  'setenforce',
  'reboot',
  'fastboot',
  'dd if='
];

export const KEY_EVENT_MAP = {
  BACK: 'KEYCODE_BACK',
  HOME: 'KEYCODE_HOME',
  ENTER: 'KEYCODE_ENTER',
  RECENTS: 'KEYCODE_APP_SWITCH',
  VOLUME_UP: 'KEYCODE_VOLUME_UP',
  VOLUME_DOWN: 'KEYCODE_VOLUME_DOWN',
  POWER: 'KEYCODE_POWER'
};

export const ROOT_TOOL_NAMES = new Set([
  'root_shell',
  'settings_put',
  'settings_get',
  'app_manage',
  'root_file',
  'system_diagnostics',
  'power_saver'
]);

export const TOOL_DEFINITIONS = [
  {
    name: 'ui_tree',
    description: 'Dump and parse the current Android screen UI hierarchy into compact clickable/text nodes with center coordinates (cx,cy). Set onlyChanged=true to return a delta diff (+/~/-) against the previous snapshot, query to filter nodes, or maxChars to bound output length.',
    inputSchema: {
      type: 'object',
      properties: {
        onlyChanged: {
          type: 'boolean',
          default: false,
          description: 'When true, return only added (+), changed (~), and removed (-) nodes since the previous ui_tree snapshot.'
        },
        query: {
          type: 'string',
          description: 'Optional case-insensitive substring filter matching node text, content-desc, resource-id, or class.'
        },
        maxChars: {
          type: 'number',
          default: 6000,
          minimum: 500,
          maximum: 20000,
          description: 'Maximum character length of the returned UI tree snapshot (default 6000, up to 20000).'
        }
      },
      additionalProperties: false
    }
  },
  {
    name: 'screenshot',
    description: 'Capture the current Android screen as a downscaled PNG image.',
    inputSchema: {
      type: 'object',
      properties: {
        maxSide: {
          type: 'number',
          description: 'Maximum pixel length of the longest side (default 1024).',
          default: 1024
        }
      },
      additionalProperties: false
    }
  },
  {
    name: 'tap',
    description: 'Tap an element by 1-based index, text/desc, or resource-id from the latest ui_tree, or at physical screen coordinates (x, y).',
    inputSchema: {
      type: 'object',
      properties: {
        x: { type: 'number', description: 'Physical X coordinate in pixels.' },
        y: { type: 'number', description: 'Physical Y coordinate in pixels.' },
        index: { type: 'number', description: '1-based node index from the latest ui_tree (e.g. 1, 2).' },
        text: { type: 'string', description: 'Visible text or content-desc of the node from the latest ui_tree.' },
        id: { type: 'string', description: 'Resource ID (short or full) of the node from the latest ui_tree.' }
      },
      additionalProperties: false
    }
  },
  {
    name: 'swipe',
    description: 'Swipe from (x1, y1) to (x2, y2) over durationMs milliseconds.',
    inputSchema: {
      type: 'object',
      properties: {
        x1: { type: 'number' },
        y1: { type: 'number' },
        x2: { type: 'number' },
        y2: { type: 'number' },
        durationMs: { type: 'number', default: 300 }
      },
      required: ['x1', 'y1', 'x2', 'y2'],
      additionalProperties: false
    }
  },
  {
    name: 'key',
    description: 'Send a hardware/navigation key event.',
    inputSchema: {
      type: 'object',
      properties: {
        key: {
          type: 'string',
          enum: ['BACK', 'HOME', 'ENTER', 'RECENTS', 'VOLUME_UP', 'VOLUME_DOWN', 'POWER']
        }
      },
      required: ['key'],
      additionalProperties: false
    }
  },
  {
    name: 'type_text',
    description: 'Type text into the focused input field, or first tap a target field resolved by index, id, or targetText from the latest ui_tree. Unicode and special characters use Turbo Android IME.',
    inputSchema: {
      type: 'object',
      properties: {
        text: { type: 'string', description: 'Text to type (or selector text when value is also provided).' },
        value: { type: 'string', description: 'Optional text to type when text is used as a node selector.' },
        index: { type: 'number', description: 'Optional 1-based node index from the latest ui_tree to tap before typing.' },
        id: { type: 'string', description: 'Optional resource-id from the latest ui_tree to tap before typing.' },
        targetText: { type: 'string', description: 'Optional visible text or content-desc from the latest ui_tree to tap before typing.' },
        submit: { type: 'boolean', default: false, description: 'Submit after typing (default false).' }
      },
      required: ['text'],
      additionalProperties: false
    }
  },
  {
    name: 'open_app',
    description: 'Launch an Android application by package name.',
    inputSchema: {
      type: 'object',
      properties: {
        package: { type: 'string', description: 'Android package name, e.g. com.android.settings' }
      },
      required: ['package'],
      additionalProperties: false
    }
  },
  {
    name: 'list_apps',
    description: 'List installed Android package names.',
    inputSchema: {
      type: 'object',
      properties: {
        filter: { type: 'string', description: 'Optional case-insensitive substring filter.' },
        thirdPartyOnly: { type: 'boolean', default: true }
      },
      additionalProperties: false
    }
  },
  {
    name: 'current_app',
    description: 'Get the currently focused foreground Android app package.',
    inputSchema: {
      type: 'object',
      properties: {},
      additionalProperties: false
    }
  },
  {
    name: 'wait',
    description: 'Wait for a specified duration in milliseconds (max 5000ms).',
    inputSchema: {
      type: 'object',
      properties: {
        ms: { type: 'number', maximum: 5000, default: 1000 }
      },
      additionalProperties: false
    }
  },
  {
    name: 'open_settings',
    description: 'Open an Android Settings page directly (no approval needed). page: main, wifi, bluetooth, display, sound, battery, apps, app_details (needs package), location, notifications, storage, developer, date, language, accessibility, network.',
    inputSchema: {
      type: 'object',
      properties: {
        page: { type: 'string' },
        package: { type: 'string', description: 'Only for page=app_details' }
      },
      required: ['page'],
      additionalProperties: false
    }
  },
  {
    name: 'batch_actions',
    description: 'Execute a sequence of non-root Android UI actions (tap, type_text, swipe, key, wait, open_app, open_settings, current_app, list_apps, ui_tree) in one call. Stops on the first error by default.',
    inputSchema: {
      type: 'object',
      properties: {
        steps: {
          type: 'array',
          description: 'Ordered list of action steps, e.g. [{ "action": "tap", "index": 1 }, { "action": "type_text", "text": "wifi", "submit": true }, { "action": "ui_tree", "onlyChanged": true }].',
          items: {
            type: 'object'
          }
        },
        stopOnError: {
          type: 'boolean',
          default: true,
          description: 'Stop execution immediately if a step fails (default true).'
        },
        returnUiTree: {
          type: 'boolean',
          default: false,
          description: 'Append a final ui_tree snapshot after running all steps.'
        },
        onlyChanged: {
          type: 'boolean',
          default: false,
          description: 'When returnUiTree is true, return only the delta diff (+/~/-) against the previous ui_tree.'
        }
      },
      required: ['steps'],
      additionalProperties: false
    }
  },
  {
    name: 'root_shell',
    description: 'Run an arbitrary root shell command on the Android host (requires user approval).',
    inputSchema: {
      type: 'object',
      properties: {
        command: { type: 'string' }
      },
      required: ['command'],
      additionalProperties: false
    }
  },
  {
    name: 'settings_put',
    description: 'Write an Android system/secure/global setting value (requires user approval; security keys are blocked).',
    inputSchema: {
      type: 'object',
      properties: {
        namespace: { type: 'string', enum: ['system', 'secure', 'global'] },
        key: { type: 'string' },
        value: { type: 'string' }
      },
      required: ['namespace', 'key', 'value'],
      additionalProperties: false
    }
  },
  {
    name: 'settings_get',
    description: 'Read an Android system/secure/global setting value (read-only).',
    inputSchema: {
      type: 'object',
      properties: {
        namespace: { type: 'string', enum: ['system', 'secure', 'global'] },
        key: { type: 'string' }
      },
      required: ['namespace', 'key'],
      additionalProperties: false
    }
  },
  {
    name: 'app_manage',
    description: 'Inspect or manage an installed Android package (info is read-only; mutations require user approval; core system/deny-zone packages are blocked).',
    inputSchema: {
      type: 'object',
      properties: {
        action: {
          type: 'string',
          enum: ['info', 'force_stop', 'clear_data', 'enable', 'disable', 'grant_perm', 'revoke_perm']
        },
        package: { type: 'string' },
        permission: { type: 'string', description: 'Android permission name for grant_perm or revoke_perm.' }
      },
      required: ['action', 'package'],
      additionalProperties: false
    }
  },
  {
    name: 'root_file',
    description: 'Inspect, list, read, or write files on the Android host with realpath confinement.',
    inputSchema: {
      type: 'object',
      properties: {
        action: { type: 'string', enum: ['stat', 'list', 'read', 'write'] },
        path: { type: 'string' },
        content: { type: 'string' },
        encoding: { type: 'string', enum: ['utf8', 'base64'], default: 'utf8' },
        maxBytes: { type: 'number', default: 65536 }
      },
      required: ['action', 'path'],
      additionalProperties: false
    }
  },
  {
    name: 'system_diagnostics',
    description: 'Read Android host diagnostics (battery, memory, storage, thermal, logcat, or filtered dumpsys).',
    inputSchema: {
      type: 'object',
      properties: {
        kind: { type: 'string', enum: ['battery', 'memory', 'storage', 'thermal', 'logcat', 'dumpsys'] },
        service: { type: 'string', description: 'Service name for kind=dumpsys.' },
        lines: { type: 'number', default: 100 },
        filter: { type: 'string', description: 'Optional substring filter for kind=logcat.' }
      },
      required: ['kind'],
      additionalProperties: false
    }
  },
  {
    name: 'power_saver',
    description: 'Inspect or control Android Battery Saver / App Standby Bucket.',
    inputSchema: {
      type: 'object',
      properties: {
        action: { type: 'string', enum: ['status', 'set_low_power', 'app_standby_bucket'] },
        enabled: { type: 'boolean' },
        package: { type: 'string' },
        bucket: { type: 'string', enum: ['active', 'working_set', 'frequent', 'rare', 'restricted'] }
      },
      required: ['action'],
      additionalProperties: false
    }
  }
];

export const ADB_TOOL_DEFINITIONS = TOOL_DEFINITIONS.filter((tool) => !ROOT_TOOL_NAMES.has(tool.name));

export function getToolDefinitions({ includeRoot = false } = {}) {
  return includeRoot ? TOOL_DEFINITIONS : ADB_TOOL_DEFINITIONS;
}

export function isHardDeniedCommand(text) {
  if (typeof text !== 'string' || !text) return null;
  const lower = text.toLowerCase();
  for (const pat of HARD_DENY_COMMAND_SUBSTRINGS) {
    if (lower.includes(pat)) {
      return pat;
    }
  }
  // Recursive delete of / or a top-level system directory. Deleting /tmp/build or a project folder is left to the mode policy.
  const rmRf = /\brm\s+(?:-[a-z]*r[a-z]*f[a-z]*|-[a-z]*f[a-z]*r[a-z]*|-r\s+-f|-f\s+-r|--recursive\s+--force|--force\s+--recursive)\s+(?:--\s+)?["']?\/(?:\*|(?:bin|boot|data|dev|etc|home|lib|lib64|opt|proc|root|sbin|sdcard|storage|sys|system|usr|var|vendor)\/?\*?)?["']?(?=\s|$|;|&|\|)/i;
  if (rmRf.test(text)) {
    return 'rm -rf /';
  }
  return null;
}

export function decodeXmlEntities(str) {
  if (!str) return '';
  return str
    .replace(/&#(\d+);/g, (_, dec) => String.fromCodePoint(Number(dec)))
    .replace(/&#x([0-9a-fA-F]+);/g, (_, hex) => String.fromCodePoint(parseInt(hex, 16)))
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&amp;/g, '&');
}

export function parseBoundsCenter(boundsStr) {
  if (typeof boundsStr !== 'string') return null;
  const m = boundsStr.match(/\[\s*(-?\d+)\s*,\s*(-?\d+)\s*\]\s*\[\s*(-?\d+)\s*,\s*(-?\d+)\s*\]/);
  if (!m) return null;
  const x1 = Number(m[1]);
  const y1 = Number(m[2]);
  const x2 = Number(m[3]);
  const y2 = Number(m[4]);
  return {
    x1,
    y1,
    x2,
    y2,
    cx: Math.round((x1 + x2) / 2),
    cy: Math.round((y1 + y2) / 2)
  };
}

function parseUiNodes(xml) {
  const nodeTagRegex = /<node\b((?:[^>"']|"[^"]*"|'[^']*')*)>/g;
  const attrRegex = /([a-zA-Z0-9_:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')/g;

  const rawNodes = [];

  let tagMatch;
  while ((tagMatch = nodeTagRegex.exec(xml)) !== null) {
    const attrBlob = tagMatch[1];
    const attrs = {};
    let attrMatch;
    while ((attrMatch = attrRegex.exec(attrBlob)) !== null) {
      const key = attrMatch[1];
      const val = decodeXmlEntities(attrMatch[2] ?? attrMatch[3] ?? '');
      attrs[key] = val;
    }
    rawNodes.push(attrs);
  }
  return rawNodes;
}

/**
 * Parse uiautomator XML into detected foreground package and structured visible/clickable nodes
 * capped at maxChars, with optional case-insensitive substring query filtering.
 */
export function parseUiTreeNodes(xml, options = {}) {
  const rawMax = typeof options === 'number' ? options : (options.maxChars ?? 6000);
  const parsedMax = Number(rawMax);
  const maxChars =
    Number.isFinite(parsedMax) && parsedMax > 0
      ? Math.min(20000, Math.floor(parsedMax))
      : 6000;
  const explicitPkg = typeof options === 'string' ? options : options.currentPackage;
  const query =
    typeof options === 'object' && options !== null && typeof options.query === 'string'
      ? options.query.trim().toLowerCase()
      : '';
  if (typeof xml !== 'string' || !xml.trim()) {
    const pkg = (explicitPkg || 'unknown').slice(0, maxChars);
    return { package: pkg, nodes: [], formatted: pkg };
  }

  const rawNodes = parseUiNodes(xml);
  const packageCounts = new Map();
  let firstPackage = '';
  for (const attrs of rawNodes) {
    if (attrs.package) {
      if (!firstPackage) firstPackage = attrs.package;
      packageCounts.set(attrs.package, (packageCounts.get(attrs.package) || 0) + 1);
    }
  }

  let detectedPackage = explicitPkg || '';
  if (!detectedPackage) {
    let bestNonSystemPkg = '';
    let bestCount = -1;
    for (const [pkg, count] of packageCounts.entries()) {
      if (pkg !== 'com.android.systemui' && count > bestCount) {
        bestNonSystemPkg = pkg;
        bestCount = count;
      }
    }
    detectedPackage = bestNonSystemPkg || firstPackage || 'unknown';
  }

  const lines = [detectedPackage];
  const nodes = [];
  let totalLen = detectedPackage.length;
  let index = 1;

  for (const attrs of rawNodes) {
    const password = attrs.password === 'true';
    const focused = attrs.focused === 'true';
    const text = (password ? '••••' : (attrs.text || '')).replace(/\s+/g, ' ').trim();
    const desc = (password ? '' : (attrs['content-desc'] || '')).replace(/\s+/g, ' ').trim();
    const clickable = attrs.clickable === 'true';

    if (!text && !desc && !clickable) {
      continue;
    }

    const rawClass = (attrs.class || 'View').trim();
    const shortClass = rawClass.includes('.') ? rawClass.split('.').pop() : (rawClass || 'View');

    const rawResId = (attrs['resource-id'] || '').trim();
    const shortResId = rawResId.includes(':id/') ? rawResId.split(':id/')[1] : rawResId;

    if (query) {
      const matchesQuery =
        (text && text.toLowerCase().includes(query)) ||
        (desc && desc.toLowerCase().includes(query)) ||
        (shortResId && shortResId.toLowerCase().includes(query)) ||
        (rawResId && rawResId.toLowerCase().includes(query)) ||
        (shortClass && shortClass.toLowerCase().includes(query));
      if (!matchesQuery) {
        continue;
      }
    }

    const bounds = parseBoundsCenter(attrs.bounds || '');
    const cx = bounds ? bounds.cx : 0;
    const cy = bounds ? bounds.cy : 0;

    const bodyParts = [shortClass];
    if (text) {
      bodyParts.push(`"${text.replace(/"/g, '\\"')}"`);
    }
    if (desc) {
      bodyParts.push(`desc="${desc.replace(/"/g, '\\"')}"`);
    }
    if (shortResId) {
      bodyParts.push(`id=${shortResId}`);
    }
    if (clickable) {
      bodyParts.push('clickable');
    }
    bodyParts.push(`(${cx},${cy})`);

    const nodeBody = bodyParts.join(' ');
    const line = `[${index}] ${nodeBody}`;
    if (totalLen + 1 + line.length > maxChars) {
      break;
    }

    lines.push(line);
    nodes.push({
      index,
      shortClass,
      text,
      desc,
      id: shortResId,
      rawId: rawResId,
      clickable,
      password,
      focused,
      cx,
      cy,
      nodeBody,
      line
    });
    totalLen += 1 + line.length;
    index += 1;
  }

  return {
    package: detectedPackage,
    nodes,
    formatted: lines.join('\n').slice(0, maxChars)
  };
}

/**
 * Format uiautomator XML as a package line plus compact text/clickable nodes,
 * with center coordinates and masked password text; max 6000 chars.
 */
export function parseUiTreeXml(xml, options = {}) {
  return parseUiTreeNodes(xml, options).formatted;
}

/**
 * Compute a delta diff (+ added, ~ changed, - removed) between two parsed UI tree snapshots.
 */
export function computeUiTreeDelta(prevSnapshot, currSnapshot, { maxChars = 6000 } = {}) {
  if (!currSnapshot) return '';
  if (!prevSnapshot || !Array.isArray(prevSnapshot.nodes)) {
    return currSnapshot.formatted || currSnapshot.package || 'unknown';
  }

  const prevNodes = prevSnapshot.nodes;
  const currNodes = currSnapshot.nodes || [];
  const unmatchedPrev = new Set(prevNodes.map((_, i) => i));
  const unmatchedCurr = new Set(currNodes.map((_, i) => i));
  const currStatus = new Map();
  let unchangedCount = 0;

  // Pass 1a: exact unchanged match at the same index
  for (let i = 0; i < currNodes.length && i < prevNodes.length; i++) {
    if (currNodes[i].nodeBody === prevNodes[i].nodeBody) {
      unmatchedCurr.delete(i);
      unmatchedPrev.delete(i);
      unchangedCount++;
    }
  }

  // Pass 1b: exact unchanged match at shifted index
  for (const i of [...unmatchedCurr]) {
    const curr = currNodes[i];
    for (const j of unmatchedPrev) {
      if (curr.nodeBody === prevNodes[j].nodeBody) {
        unmatchedCurr.delete(i);
        unmatchedPrev.delete(j);
        unchangedCount++;
        break;
      }
    }
  }

  // Pass 2a: modified node (~) with same non-empty id and shortClass
  for (const i of [...unmatchedCurr]) {
    const curr = currNodes[i];
    if (!curr.id) continue;
    let matchedJ = -1;
    if (unmatchedPrev.has(i) && prevNodes[i].id === curr.id && prevNodes[i].shortClass === curr.shortClass) {
      matchedJ = i;
    } else {
      for (const j of unmatchedPrev) {
        if (prevNodes[j].id === curr.id && prevNodes[j].shortClass === curr.shortClass) {
          matchedJ = j;
          break;
        }
      }
    }
    if (matchedJ >= 0) {
      unmatchedCurr.delete(i);
      unmatchedPrev.delete(matchedJ);
      currStatus.set(i, '~');
    }
  }

  // Pass 2b: modified node (~) at same index with same shortClass and either same id or same (cx, cy)
  for (const i of [...unmatchedCurr]) {
    if (!unmatchedPrev.has(i)) continue;
    const curr = currNodes[i];
    const prev = prevNodes[i];
    if (
      curr.shortClass === prev.shortClass &&
      (curr.id === prev.id || (curr.cx === prev.cx && curr.cy === prev.cy))
    ) {
      unmatchedCurr.delete(i);
      unmatchedPrev.delete(i);
      currStatus.set(i, '~');
    }
  }

  // Pass 2c: modified node (~) with same shortClass and same (cx, cy)
  for (const i of [...unmatchedCurr]) {
    const curr = currNodes[i];
    for (const j of unmatchedPrev) {
      const prev = prevNodes[j];
      if (curr.shortClass === prev.shortClass && curr.cx === prev.cx && curr.cy === prev.cy) {
        unmatchedCurr.delete(i);
        unmatchedPrev.delete(j);
        currStatus.set(i, '~');
        break;
      }
    }
  }

  // Remaining unmatchedCurr are added (+)
  for (const i of unmatchedCurr) {
    currStatus.set(i, '+');
  }

  const lines = [currSnapshot.package || 'unknown'];
  let addedCount = 0;
  let changedCount = 0;

  for (let i = 0; i < currNodes.length; i++) {
    const status = currStatus.get(i);
    if (!status) continue;
    if (status === '+') addedCount++;
    else if (status === '~') changedCount++;
    lines.push(`${status} ${currNodes[i].line}`);
  }

  let removedCount = 0;
  for (const j of unmatchedPrev) {
    removedCount++;
    lines.push(`- ${prevNodes[j].line}`);
  }

  lines.push(
    `-- delta: ${addedCount} added, ${changedCount} changed, ${removedCount} removed, ${unchangedCount} unchanged`
  );
  return lines.join('\n').slice(0, maxChars);
}

export function parseCurrentAppFromDumpsys(dumpsysText) {
  if (typeof dumpsysText !== 'string' || !dumpsysText) {
    return { package: 'unknown', activity: '' };
  }

  const priorityPatterns = [
    /topResumedActivity=ActivityRecord\{[^\n}]*?\s+([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)\/([a-zA-Z0-9_.$]+)/,
    /mCurrentFocus=Window\{[^\n}]*?\s+([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)\/([a-zA-Z0-9_.$]+)/,
    /mFocusedApp=ActivityRecord\{[^\n}]*?\s+([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)\/([a-zA-Z0-9_.$]+)/,
    /(?:mResumedActivity|ResumedActivity):\s*ActivityRecord\{[^\n}]*?\s+([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)\/([a-zA-Z0-9_.$]+)/,
    /mTopFullscreenOpaqueWindowState=Window\{[^\n}]*?\s+([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)\/([a-zA-Z0-9_.$]+)/,
    /mCurrentFocus=Window\{[^\n}]*?\s+([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)\}/
  ];

  for (const re of priorityPatterns) {
    const m = dumpsysText.match(re);
    if (m) {
      return { package: m[1], activity: m[2] || '' };
    }
  }

  const generic = dumpsysText.match(/\b([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+){2,})\/([a-zA-Z0-9_.$]+)/);
  if (generic) {
    return { package: generic[1], activity: generic[2] };
  }

  return { package: 'unknown', activity: '' };
}

export function shellQuoteSingle(str) {
  return `'${String(str).replace(/'/g, `'\\''`)}'`;
}

export function escapeInputText(text, lang) {
  const isVi = resolveAndroidLang(lang) === 'vi';
  if (typeof text !== 'string' || text.length === 0) {
    return {
      ok: false,
      error: isVi ? 'Văn bản cần nhập không được rỗng.' : 'Input text must not be empty.'
    };
  }
  if (/[^\x20-\x7E]/.test(text)) {
    return {
      ok: false,
      error: getNonAsciiError(lang)
    };
  }
  // Android `input text` treats %s as space. Escape single quotes for /system/bin/sh.
  const spaceEscaped = text.replace(/ /g, '%s');
  return {
    ok: true,
    quoted: shellQuoteSingle(spaceEscaped)
  };
}

// The daemon runs with a clean Debian env. Android tools (monkey, uiautomator, am) need the Android PATH and BOOTCLASSPATH,
// captured from a real `su` shell by scripts/install.sh into this host-side file (host path, seen from the Android root).
export function getAndroidEnvFile(chrootRoot = process.env.TURBO_ANDROID_CHROOT_ROOT || DEFAULT_CHROOT_ROOT) {
  const cleanRoot = String(chrootRoot || DEFAULT_CHROOT_ROOT).trim().replace(/\/+$/, '');
  return `${cleanRoot}/etc/turbo-android/android.env`;
}

export function getAndroidEnvPrefix(chrootRoot) {
  const envFile = getAndroidEnvFile(chrootRoot);
  return (
    `export PATH=/product/bin:/apex/com.android.runtime/bin:/apex/com.android.art/bin:/system_ext/bin:/system/bin:/system/xbin:/odm/bin:/vendor/bin:/vendor/xbin; ` +
    `[ -f ${envFile} ] && . ${envFile}; `
  );
}

/**
 * Reduce a multi-window `uiautomator dump --windows` XML to the windows that matter for the agent:
 * windows whose nodes belong to the foreground package, plus the focused window (dialogs from other packages).
 * Status bar, navigation bar, launcher taskbar and the keyboard are dropped. Returns one <hierarchy> document.
 */
export function keepAppWindows(xml, currentPackage) {
  const windows = xml.match(/<window\b[\s\S]*?<\/window>/g) || [];
  if (windows.length === 0) return xml;
  const kept = windows.filter((w) => {
    const head = w.slice(0, w.indexOf('>') + 1);
    const pkg = (w.match(/<node\b[^>]*\spackage="([^"]*)"/) || [])[1] || '';
    return (currentPackage && pkg === currentPackage) || /\sfocused="true"/.test(head);
  });
  const chosen = kept.length > 0 ? kept : windows;
  const inner = chosen.map((w) => {
    const m = w.match(/<hierarchy\b[^>]*>([\s\S]*)<\/hierarchy>/);
    return m ? m[1] : '';
  }).join('');
  return `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation="0">${inner}</hierarchy>`;
}

async function runPythonDownscale(inputBufferOrPath, maxSide = 1024, execImpl = execFileAsync) {
  const pythonCandidates = process.platform === 'win32' ? ['python', 'python3'] : ['python3', 'python'];
  if (Buffer.isBuffer(inputBufferOrPath)) {
    for (const py of pythonCandidates) {
      try {
        const { stdout } = await new Promise((resolve, reject) => {
          const child = execFile(
            py,
            [SCREEN_PY_PATH, '-', String(maxSide)],
            { encoding: 'buffer', timeout: 15000, maxBuffer: 16 * 1024 * 1024 },
            (err, out) => (err ? reject(err) : resolve({ stdout: out }))
          );
          child.stdin?.on('error', () => {});
          child.stdin?.end(inputBufferOrPath);
        });
        if (stdout && stdout.length > 0) {
          return Buffer.isBuffer(stdout) ? stdout : Buffer.from(stdout);
        }
      } catch {
        // Fallback to raw PNG bytes if python/Pillow is unavailable on host
      }
    }
    return inputBufferOrPath;
  }

  for (const py of pythonCandidates) {
    try {
      const { stdout } = await execImpl(
        py,
        [SCREEN_PY_PATH, String(inputBufferOrPath), String(maxSide)],
        { encoding: 'buffer', timeout: 15000, maxBuffer: 16 * 1024 * 1024 }
      );
      return Buffer.isBuffer(stdout) ? stdout : Buffer.from(stdout);
    } catch {
      // try next candidate
    }
  }
  return fs.readFile(String(inputBufferOrPath));
}

export class AdbTransport {
  constructor(options = {}) {
    this.adbPath = String(options.adbPath ?? process.env.TURBO_ANDROID_ADB ?? 'adb').trim() || 'adb';
    this.serial = String(options.serial ?? process.env.TURBO_ANDROID_SERIAL ?? '').trim();
    this.execFile = options.execFile || execFileAsync;
    this.kind = 'adb';
  }

  buildArgs(subArgs = []) {
    return this.serial ? ['-s', this.serial, ...subArgs] : [...subArgs];
  }

  async hostShell(cmd, { timeoutMs = 20000 } = {}) {
    try {
      const { stdout, stderr } = await this.execFile(
        this.adbPath,
        this.buildArgs(['shell', cmd]),
        { timeout: timeoutMs, maxBuffer: 8 * 1024 * 1024 }
      );
      return {
        stdout: Buffer.isBuffer(stdout) ? stdout.toString('utf8') : String(stdout ?? ''),
        stderr: Buffer.isBuffer(stderr) ? stderr.toString('utf8') : String(stderr ?? ''),
        code: 0
      };
    } catch (err) {
      return {
        stdout: Buffer.isBuffer(err.stdout) ? err.stdout.toString('utf8') : String(err.stdout ?? ''),
        stderr: Buffer.isBuffer(err.stderr) ? err.stderr.toString('utf8') : String(err.stderr ?? err.message ?? ''),
        code: typeof err.code === 'number' ? err.code : 1
      };
    }
  }

  async readHostFile(hostPath, { timeoutMs = 20000 } = {}) {
    const res = await this.hostShell(`cat ${shellQuoteSingle(hostPath)}`, { timeoutMs });
    if (res.code !== 0) {
      throw new Error(res.stderr || `Failed reading ${hostPath} via adb`);
    }
    return res.stdout;
  }

  async downscalePng(hostPath, maxSide = 1024) {
    try {
      const { stdout } = await this.execFile(
        this.adbPath,
        this.buildArgs(['exec-out', `cat ${shellQuoteSingle(hostPath)}`]),
        { encoding: 'buffer', timeout: 15000, maxBuffer: 16 * 1024 * 1024 }
      );
      const rawBuf = Buffer.isBuffer(stdout) ? stdout : Buffer.from(stdout || '');
      if (rawBuf.length > 0) {
        return await runPythonDownscale(rawBuf, maxSide, this.execFile);
      }
    } catch {
      // Fall back to base64 over hostShell if exec-out is mocked or unsupported
    }
    const b64Res = await this.hostShell(`base64 ${shellQuoteSingle(hostPath)} 2>/dev/null`);
    if (b64Res.code === 0 && b64Res.stdout.trim()) {
      const rawBuf = Buffer.from(b64Res.stdout.replace(/\s+/g, ''), 'base64');
      return await runPythonDownscale(rawBuf, maxSide, this.execFile);
    }
    return DUMMY_1X1_PNG;
  }

  async sleep(ms) {
    await new Promise((resolve) => setTimeout(resolve, ms));
  }
}

export class ChrootRootTransport {
  constructor(options = {}) {
    this.chrootRoot = String(options.chrootRoot ?? process.env.TURBO_ANDROID_CHROOT_ROOT ?? DEFAULT_CHROOT_ROOT).trim() || DEFAULT_CHROOT_ROOT;
    this.hostRootView = String(options.hostRootView ?? '/proc/1/root').trim() || '/proc/1/root';
    this.execFile = options.execFile || execFileAsync;
    this.kind = 'chroot';
  }

  async hostShell(cmd, { timeoutMs = 20000 } = {}) {
    const envPrefix = getAndroidEnvPrefix(this.chrootRoot);
    try {
      const { stdout, stderr } = await this.execFile(
        'chroot',
        [this.hostRootView, '/system/bin/sh', '-c', `${envPrefix}${cmd}`],
        { timeout: timeoutMs, maxBuffer: 8 * 1024 * 1024 }
      );
      return { stdout: String(stdout ?? ''), stderr: String(stderr ?? ''), code: 0 };
    } catch (err) {
      return {
        stdout: String(err.stdout ?? ''),
        stderr: String(err.stderr ?? err.message ?? ''),
        code: typeof err.code === 'number' ? err.code : 1
      };
    }
  }

  async readHostFile(hostPath) {
    const chrootViewPath = path.posix.join(this.hostRootView, hostPath);
    return fs.readFile(chrootViewPath, 'utf8');
  }

  async downscalePng(hostPath, maxSide = 1024) {
    const chrootViewPath = path.posix.join(this.hostRootView, hostPath);
    return runPythonDownscale(chrootViewPath, maxSide, this.execFile);
  }

  async sleep(ms) {
    await new Promise((resolve) => setTimeout(resolve, ms));
  }
}

export function createAdbTransport(options = {}) {
  return new AdbTransport(options);
}

export function createChrootRootTransport(options = {}) {
  return new ChrootRootTransport(options);
}

export function createDefaultRunner(options = {}) {
  const mode = String(options.transport ?? process.env.TURBO_ANDROID_TRANSPORT ?? '').trim().toLowerCase();
  if (mode === 'chroot') return new ChrootRootTransport(options);
  if (mode === 'adb') return new AdbTransport(options);
  if (process.platform === 'linux' && typeof process.getuid === 'function' && process.getuid() === 0) {
    return new ChrootRootTransport(options);
  }
  return new AdbTransport(options);
}

function normalizeRunner(runner) {
  const defaults = createDefaultRunner();
  if (!runner) return defaults;

  if (typeof runner === 'function') {
    const callFn = async (cmd, opts) => {
      const res = await runner(cmd, opts);
      if (typeof res === 'string') {
        return { stdout: res, stderr: '', code: 0 };
      }
      return {
        stdout: String(res?.stdout ?? ''),
        stderr: String(res?.stderr ?? ''),
        code: typeof res?.code === 'number' ? res.code : 0
      };
    };
    return {
      kind: defaults.kind,
      hostShell: callFn,
      readHostFile: null,
      downscalePng: null,
      sleep: async () => {}
    };
  }

  const hostShellFn = runner.hostShell || runner.run || runner.exec || defaults.hostShell;
  return {
    kind: runner.kind || defaults.kind,
    async hostShell(cmd, opts) {
      const res = await hostShellFn.call(runner, cmd, opts);
      if (typeof res === 'string') {
        return { stdout: res, stderr: '', code: 0 };
      }
      return {
        stdout: String(res?.stdout ?? ''),
        stderr: String(res?.stderr ?? ''),
        code: typeof res?.code === 'number' ? res.code : 0
      };
    },
    readHostFile: runner.readHostFile ? runner.readHostFile.bind(runner) : null,
    resolveRealPath: runner.resolveRealPath ? runner.resolveRealPath.bind(runner) : null,
    downscalePng: runner.downscalePng ? runner.downscalePng.bind(runner) : null,
    sleep: runner.sleep ? runner.sleep.bind(runner) : defaults.sleep
  };
}

// 1x1 transparent PNG fallback for mocked tests that don't provide downscalePng
const DUMMY_1X1_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
  'base64'
);

export function createAndroidTools(customRunner, options = {}) {
  const isDefault = !customRunner;
  const runner = isDefault ? createDefaultRunner(options) : normalizeRunner(customRunner);
  const getLang = () => resolveAndroidLang(options.lang ?? customRunner?.lang);
  const t = (en, vi) => (getLang() === 'vi' ? vi : en);

  let hasFocusedPassword = false;
  let lastUiSnapshot = null;

  async function getCurrentAppInfo() {
    const res = await runner.hostShell(
      "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp|mTopFullscreenOpaqueWindowState|ResumedActivity'"
    );
    let parsed = parseCurrentAppFromDumpsys(res.stdout);
    if (parsed.package === 'unknown') {
      const actRes = await runner.hostShell(
        "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'"
      );
      parsed = parseCurrentAppFromDumpsys(actRes.stdout);
    }
    if (parsed.package === 'unknown') {
      const fullRes = await runner.hostShell('dumpsys window');
      parsed = parseCurrentAppFromDumpsys(fullRes.stdout);
    }
    return parsed;
  }

  async function checkForeground() {
    const app = await getCurrentAppInfo();
    assertOutsideDenyZone(app.package, getLang());
    if (app.package === 'unknown') {
      throw policyDenied(
        t(
          'Denied: unable to determine foreground application for deny-zone check.',
          'Từ chối: không xác định được ứng dụng đang hiển thị để kiểm tra vùng cấm.'
        )
      );
    }
    return app.package;
  }

  async function captureScreenPng(maxSide = 720) {
    await checkForeground();
    const clampedMax = Math.max(64, Math.min(2944, Math.round(Number(maxSide) || 720)));
    const dumpPath = '/data/local/tmp/turbo_screen.png';
    const capRes = await runner.hostShell(`screencap -p ${dumpPath}`);
    if (capRes.code !== 0 && !runner.downscalePng && !capRes.stdout) {
      throw new Error(
        t(
          `screencap failed: ${capRes.stderr || capRes.code}`,
          `screencap thất bại: ${capRes.stderr || capRes.code}`
        )
      );
    }
    if (runner.downscalePng) {
      return runner.downscalePng(dumpPath, clampedMax);
    }
    return DUMMY_1X1_PNG;
  }

  async function uiTree(args = {}) {
    await checkForeground();
    const dumpPath = '/data/local/tmp/turbo_uidump.xml';
    // Dump and cat in one host shell call; uiautomator fails with "could not get idle state" while an app animates, so retry.
    let xml = '';
    let lastErr = '';
    for (let attempt = 0; attempt < 3 && !xml; attempt++) {
      if (attempt > 0) await new Promise((r) => setTimeout(r, 700));
      // --windows (undocumented, Android 13+) dumps every window, so split-screen and two-pane apps (Settings on a tablet)
      // keep their left pane; plain dump only has one window. Fall back to the plain dump on the last attempt.
      const flag = attempt < 2 ? '--windows ' : '';
      const res = await runner.hostShell(`rm -f ${dumpPath}; uiautomator dump ${flag}${dumpPath} 2>&1; cat ${dumpPath} 2>/dev/null`);
      const out = res.stdout || '';
      const at = out.indexOf('<?xml') >= 0 ? out.indexOf('<?xml') : out.indexOf('<hierarchy');
      if (at >= 0) xml = out.slice(at);
      else lastErr = (out + ' ' + (res.stderr || '')).trim().slice(0, 300);
    }
    if (!xml) {
      const fallbackErr = lastErr || t('no data', 'không có dữ liệu');
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Failed to dump UI hierarchy (uiautomator: ${fallbackErr}). Retry in 1 second or use screenshot.`,
              `Không đọc được cây giao diện (uiautomator: ${fallbackErr}). Thử lại sau 1 giây hoặc dùng screenshot.`
            )
          }
        ],
        isError: true
      };
    }

    const currentPackage = await checkForeground();
    if (xml.includes('<displays')) xml = keepAppWindows(xml, currentPackage);
    const nodes = parseUiNodes(xml);
    for (const node of nodes) assertOutsideDenyZone(node.package, getLang());
    // Best effort from the last complete tree, including nodes beyond the output limit.
    // Retain only this flag, never the XML or password text.
    hasFocusedPassword = nodes.some((node) => node.password === 'true' && node.focused === 'true');

    const rawMax = args?.maxChars;
    const parsedMax = Number(rawMax);
    const maxChars =
      rawMax !== undefined && rawMax !== null && Number.isFinite(parsedMax) && parsedMax > 0
        ? Math.min(20000, Math.floor(parsedMax))
        : 6000;
    const query = typeof args?.query === 'string' ? args.query.trim() : '';

    const snapshot = parseUiTreeNodes(xml, {
      currentPackage: currentPackage || undefined,
      maxChars,
      query
    });
    const prevSnapshot = lastUiSnapshot;
    lastUiSnapshot = snapshot;

    const onlyChanged = Boolean(args && args.onlyChanged);
    const text =
      onlyChanged && prevSnapshot
        ? computeUiTreeDelta(prevSnapshot, snapshot, { maxChars })
        : snapshot.formatted;

    return {
      content: [{ type: 'text', text }],
      isError: false
    };
  }

  async function resolveNodeFromUiTree(selector = {}, { allowAutoDump = true } = {}) {
    if (!lastUiSnapshot && allowAutoDump) {
      const dumpRes = await uiTree({});
      if (dumpRes.isError) {
        return { ok: false, error: dumpRes.content[0]?.text || t('Error: Failed to dump ui_tree.', 'Lỗi: Không đọc được ui_tree.') };
      }
    }
    const nodes = lastUiSnapshot?.nodes || [];

    if (selector.index !== undefined && selector.index !== null && selector.index !== '') {
      const rawIdx = typeof selector.index === 'string'
        ? selector.index.trim().replace(/^\[|\]$/g, '')
        : selector.index;
      const idx = Number(rawIdx);
      if (!Number.isInteger(idx) || idx < 1) {
        return {
          ok: false,
          error: t(
            `Error: Invalid ui_tree index: "${selector.index}".`,
            `Lỗi: Chỉ số ui_tree không hợp lệ: "${selector.index}".`
          )
        };
      }
      const matched = nodes.find((n) => n.index === idx);
      if (!matched) {
        return {
          ok: false,
          error: t(
            `Error: Node [${idx}] not found in the latest ui_tree.`,
            `Lỗi: Không tìm thấy phần tử [${idx}] trong ui_tree gần nhất.`
          )
        };
      }
      return { ok: true, node: matched };
    }

    if (typeof selector.id === 'string' && selector.id.trim()) {
      const rawNeedle = selector.id.trim();
      const shortNeedle = rawNeedle.includes(':id/') ? rawNeedle.split(':id/')[1] : rawNeedle;
      const lowerShort = shortNeedle.toLowerCase();
      const lowerRaw = rawNeedle.toLowerCase();
      const matched =
        nodes.find((n) => n.id === shortNeedle || n.rawId === rawNeedle) ||
        nodes.find((n) => n.id.toLowerCase() === lowerShort || n.rawId.toLowerCase() === lowerRaw) ||
        nodes.find((n) => n.id && n.id.toLowerCase().includes(lowerShort));
      if (!matched) {
        return {
          ok: false,
          error: t(
            `Error: Node with id="${rawNeedle}" not found in the latest ui_tree.`,
            `Lỗi: Không tìm thấy phần tử có id="${rawNeedle}" trong ui_tree gần nhất.`
          )
        };
      }
      return { ok: true, node: matched };
    }

    if (typeof selector.matchText === 'string' && selector.matchText.trim()) {
      const needle = selector.matchText.trim();
      const lowerNeedle = needle.toLowerCase();
      const matched =
        nodes.find((n) => n.text === needle || n.desc === needle) ||
        nodes.find((n) => n.text.toLowerCase() === lowerNeedle || n.desc.toLowerCase() === lowerNeedle) ||
        nodes.find(
          (n) =>
            (n.text && n.text.toLowerCase().includes(lowerNeedle)) ||
            (n.desc && n.desc.toLowerCase().includes(lowerNeedle))
        );
      if (!matched) {
        return {
          ok: false,
          error: t(
            `Error: Node matching text "${needle}" not found in the latest ui_tree.`,
            `Lỗi: Không tìm thấy phần tử khớp văn bản "${needle}" trong ui_tree gần nhất.`
          )
        };
      }
      return { ok: true, node: matched };
    }

    return {
      ok: false,
      error: t('Error: Missing target selector (index, text, or id).', 'Lỗi: Thiếu bộ chọn phần tử (index, text, hoặc id).')
    };
  }

  async function screenshot(args = {}) {
    const maxSide = Number(args.maxSide) || 1024;
    const pngBuffer = await captureScreenPng(maxSide);
    return {
      content: [
        {
          type: 'image',
          data: pngBuffer.toString('base64'),
          mimeType: 'image/png'
        }
      ],
      isError: false
    };
  }

  async function tap(args = {}) {
    await checkForeground();
    let x;
    let y;
    const hasCoords = args.x !== undefined && args.x !== null && args.y !== undefined && args.y !== null;
    const hasSelector =
      (args.index !== undefined && args.index !== null && args.index !== '') ||
      (typeof args.id === 'string' && args.id.trim() !== '') ||
      (typeof args.text === 'string' && args.text.trim() !== '');

    if (hasCoords) {
      x = Math.round(Number(args.x));
      y = Math.round(Number(args.y));
    } else if (hasSelector) {
      const resolved = await resolveNodeFromUiTree({
        index: args.index,
        id: args.id,
        matchText: args.text
      });
      if (!resolved.ok) {
        return {
          content: [{ type: 'text', text: resolved.error }],
          isError: true
        };
      }
      x = resolved.node.cx;
      y = resolved.node.cy;
      hasFocusedPassword = Boolean(resolved.node.password);
    } else {
      x = Math.round(Number(args.x));
      y = Math.round(Number(args.y));
    }

    if (!Number.isFinite(x) || !Number.isFinite(y)) {
      return {
        content: [{ type: 'text', text: t('Error: Invalid tap coordinates (x, y).', 'Lỗi: Tọa độ tap (x, y) không hợp lệ.') }],
        isError: true
      };
    }
    const res = await runner.hostShell(`input tap ${x} ${y}`);
    if (res.code !== 0) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error tapping (${x}, ${y}): ${res.stderr || res.stdout}`,
              `Lỗi chạm (${x}, ${y}): ${res.stderr || res.stdout}`
            )
          }
        ],
        isError: true
      };
    }
    return {
      content: [{ type: 'text', text: t(`Tapped (${x}, ${y})`, `Đã chạm (${x}, ${y})`) }],
      isError: false
    };
  }

  async function swipe(args = {}) {
    await checkForeground();
    const x1 = Math.round(Number(args.x1));
    const y1 = Math.round(Number(args.y1));
    const x2 = Math.round(Number(args.x2));
    const y2 = Math.round(Number(args.y2));
    const durationMs = Math.max(10, Math.round(Number(args.durationMs ?? 300)));
    if (![x1, y1, x2, y2, durationMs].every(Number.isFinite)) {
      return {
        content: [{ type: 'text', text: t('Error: Invalid swipe parameters.', 'Lỗi: Tham số swipe không hợp lệ.') }],
        isError: true
      };
    }
    const res = await runner.hostShell(`input swipe ${x1} ${y1} ${x2} ${y2} ${durationMs}`);
    if (res.code !== 0) {
      return {
        content: [{ type: 'text', text: t(`Error swiping: ${res.stderr || res.stdout}`, `Lỗi vuốt: ${res.stderr || res.stdout}`) }],
        isError: true
      };
    }
    return {
      content: [
        {
          type: 'text',
          text: t(
            `Swiped from (${x1}, ${y1}) to (${x2}, ${y2}) in ${durationMs}ms`,
            `Đã vuốt từ (${x1}, ${y1}) đến (${x2}, ${y2}) trong ${durationMs}ms`
          )
        }
      ],
      isError: false
    };
  }

  async function key(args = {}) {
    const rawKey = String(args.key || '').trim().toUpperCase();
    const keycode = KEY_EVENT_MAP[rawKey];
    if (!keycode) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error: Unsupported key "${args.key}". Supported keys: ${Object.keys(KEY_EVENT_MAP).join(', ')}.`,
              `Lỗi: Phím không hỗ trợ "${args.key}". Chỉ hỗ trợ: ${Object.keys(KEY_EVENT_MAP).join(', ')}.`
            )
          }
        ],
        isError: true
      };
    }
    const res = await runner.hostShell(`input keyevent ${keycode}`);
    if (res.code !== 0) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error pressing key ${rawKey}: ${res.stderr || res.stdout}`,
              `Lỗi nhấn phím ${rawKey}: ${res.stderr || res.stdout}`
            )
          }
        ],
        isError: true
      };
    }
    return {
      content: [{ type: 'text', text: t(`Pressed key ${rawKey}`, `Đã nhấn phím ${rawKey}`) }],
      isError: false
    };
  }

  async function typeText(args = {}) {
    await checkForeground();

    const hasExplicitValue = typeof args.value === 'string' || typeof args.input === 'string';
    const rawInputText = hasExplicitValue ? (args.value ?? args.input) : args.text;
    const matchText =
      typeof args.targetText === 'string' && args.targetText.trim()
        ? args.targetText
        : typeof args.label === 'string' && args.label.trim()
          ? args.label
          : hasExplicitValue && typeof args.text === 'string' && args.text.trim()
            ? args.text
            : undefined;
    const hasTarget =
      (args.index !== undefined && args.index !== null && args.index !== '') ||
      (typeof args.id === 'string' && args.id.trim() !== '') ||
      (typeof matchText === 'string' && matchText.trim() !== '');

    if (hasTarget) {
      const resolved = await resolveNodeFromUiTree({
        index: args.index,
        id: args.id,
        matchText
      });
      if (!resolved.ok) {
        return {
          content: [{ type: 'text', text: resolved.error }],
          isError: true
        };
      }
      if (resolved.node.password) {
        hasFocusedPassword = true;
        throw policyDenied(
          t(
            'Denied typing text: the focused field is a password field (ô mật khẩu). Please enter the password manually.',
            'Từ chối nhập văn bản: ô đang được chọn là ô mật khẩu. Vui lòng tự nhập mật khẩu.'
          )
        );
      }
      hasFocusedPassword = false;
      if (typeof rawInputText !== 'string' || rawInputText.length === 0) {
        return {
          content: [{ type: 'text', text: t('Error: Input text must not be empty.', 'Lỗi: Văn bản cần nhập không được rỗng.') }],
          isError: true
        };
      }
      const tapRes = await runner.hostShell(`input tap ${resolved.node.cx} ${resolved.node.cy}`);
      if (tapRes.code !== 0) {
        return {
          content: [
            {
              type: 'text',
              text: t(
                `Error tapping (${resolved.node.cx}, ${resolved.node.cy}): ${tapRes.stderr || tapRes.stdout}`,
                `Lỗi chạm (${resolved.node.cx}, ${resolved.node.cy}): ${tapRes.stderr || tapRes.stdout}`
              )
            }
          ],
          isError: true
        };
      }
    } else if (hasFocusedPassword) {
      throw policyDenied(
        t(
          'Denied typing text: the focused field is a password field (ô mật khẩu). Please enter the password manually.',
          'Từ chối nhập văn bản: ô đang được chọn là ô mật khẩu. Vui lòng tự nhập mật khẩu.'
        )
      );
    }

    if (typeof rawInputText !== 'string' || rawInputText.length === 0) {
      return {
        content: [{ type: 'text', text: t('Error: Input text must not be empty.', 'Lỗi: Văn bản cần nhập không được rỗng.') }],
        isError: true
      };
    }
    const text = rawInputText.normalize('NFC');
    const submit = args.submit === true;
    if (/^[a-zA-Z0-9 .,/_-]+$/.test(text)) {
      await runInputCommand(`input text ${escapeInputText(text, getLang()).quoted}`);
      if (submit) await runInputCommand('input keyevent KEYCODE_ENTER');
    } else {
      const { imePackage, imeComponent, imeAction } = resolveImeConfig(options.imePackage);
      const installed = await runInputCommand('ime list -a -s');
      if (!installed.stdout.split(/\r?\n/).some((line) => line.trim() === imeComponent)) {
        const nonAsciiMsg = getNonAsciiError(getLang());
        return {
          content: [{ type: 'text', text: t(`Error: ${nonAsciiMsg}`, `Lỗi: ${nonAsciiMsg}`) }],
          isError: true
        };
      }
      const previous = (await runInputCommand('settings get secure default_input_method')).stdout.trim();
      if (!previous || previous === 'null') {
        throw new Error(
          t(
            'Unable to read current input method for restoration.',
            'Không đọc được bàn phím hiện tại để khôi phục.'
          )
        );
      }
      const escapedPkg = imePackage.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
      const boundRegex = new RegExp(`\\bmCurId=${escapedPkg}\\/(?:\\.TurboImeService|${escapedPkg}\\.TurboImeService)(?=\\s|$)`);
      try {
        await runInputCommand(`printf '%s\\n' ${shellQuoteSingle(previous)} > ${PREV_IME_FILE}`);
        await runInputCommand(`ime enable ${imeComponent}`);
        await runInputCommand(`ime set ${imeComponent}`);
        // Cap both real elapsed time and injected sleeps (mock runners need no clock).
        const deadline = Date.now() + 600;
        for (let elapsed = 0; elapsed < 600 && Date.now() < deadline; elapsed += 60) {
          const state = await runner.hostShell('dumpsys input_method', {
            timeoutMs: Math.max(1, deadline - Date.now())
          });
          const bound = boundRegex.test(state.stdout);
          const connected = /\bmStartedInputConnection=(?!null\b)\S+/.test(state.stdout);
          if (state.code === 0 && bound && connected && /\bmInputStarted=true\b/.test(state.stdout)) break;
          const remaining = deadline - Date.now();
          if (remaining <= 0) break;
          await runner.sleep(Math.min(60, remaining));
        }
        const b64 = Buffer.from(text, 'utf8').toString('base64');
        await runInputCommand(`am broadcast -p ${imePackage} -a ${imeAction} --es b64 ${shellQuoteSingle(b64)}${submit ? ' --ez submit true' : ''}`);
      } finally {
        try {
          await runInputCommand(`ime set ${shellQuoteSingle(previous)}`);
        } finally {
          await runInputCommand(`rm -f ${PREV_IME_FILE}`);
        }
      }
    }
    return {
      content: [{ type: 'text', text: t(`Typed text: ${text}`, `Đã nhập văn bản: ${text}`) }],
      isError: false
    };
  }

  async function runInputCommand(command) {
    const result = await runner.hostShell(command);
    if (result.code !== 0 || /(?:Error:|Exception)/.test(result.stderr + result.stdout)) {
      throw new Error(
        t(
          `Text input error: ${result.stderr || result.stdout || result.code}`,
          `Lỗi nhập văn bản: ${result.stderr || result.stdout || result.code}`
        )
      );
    }
    return result;
  }

  const SETTINGS_PAGES = {
    main: 'android.settings.SETTINGS',
    wifi: 'android.settings.WIFI_SETTINGS',
    bluetooth: 'android.settings.BLUETOOTH_SETTINGS',
    display: 'android.settings.DISPLAY_SETTINGS',
    sound: 'android.settings.SOUND_SETTINGS',
    battery: 'android.intent.action.POWER_USAGE_SUMMARY',
    apps: 'android.settings.APPLICATION_SETTINGS',
    app_details: 'android.settings.APPLICATION_DETAILS_SETTINGS',
    location: 'android.settings.LOCATION_SOURCE_SETTINGS',
    notifications: 'android.settings.ALL_APPS_NOTIFICATION_SETTINGS',
    storage: 'android.settings.INTERNAL_STORAGE_SETTINGS',
    developer: 'android.settings.APPLICATION_DEVELOPMENT_SETTINGS',
    date: 'android.settings.DATE_SETTINGS',
    language: 'android.settings.LOCALE_SETTINGS',
    accessibility: 'android.settings.ACCESSIBILITY_SETTINGS',
    network: 'android.settings.WIRELESS_SETTINGS'
  };

  async function openSettings(args = {}) {
    const page = String(args.page || 'main').trim().toLowerCase();
    const action = SETTINGS_PAGES[page];
    if (!action) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error: unsupported settings page: "${page}". Available: ${Object.keys(SETTINGS_PAGES).join(', ')}.`,
              `Lỗi: trang cài đặt không hỗ trợ: "${page}". Có: ${Object.keys(SETTINGS_PAGES).join(', ')}.`
            )
          }
        ],
        isError: true
      };
    }
    let cmd = `am start -a ${action}`;
    if (page === 'app_details') {
      const pkg = String(args.package || '').trim();
      if (!/^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+$/.test(pkg)) {
        return {
          content: [
            {
              type: 'text',
              text: t('Error: app_details requires a valid package name.', 'Lỗi: app_details cần package hợp lệ.')
            }
          ],
          isError: true
        };
      }
      cmd += ` -d package:${pkg}`;
    }
    const res = await runner.hostShell(cmd);
    const out = `${res.stdout || ''}${res.stderr || ''}`;
    if (res.code !== 0 || /Error|Exception/.test(out)) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error opening settings page ${page}: ${out.trim().slice(0, 300)}`,
              `Lỗi mở trang cài đặt ${page}: ${out.trim().slice(0, 300)}`
            )
          }
        ],
        isError: true
      };
    }
    return {
      content: [{ type: 'text', text: t(`Opened settings page: ${page}`, `Đã mở trang cài đặt: ${page}`) }],
      isError: false
    };
  }

  async function openApp(args = {}) {
    const pkg = String(args.package || '').trim();
    if (!/^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+$/.test(pkg)) {
      return {
        content: [
          {
            type: 'text',
            text: t(`Error: Invalid package name: "${pkg}".`, `Lỗi: Tên package không hợp lệ: "${pkg}".`)
          }
        ],
        isError: true
      };
    }
    const deniedPattern = isHardDeniedPackage(pkg);
    if (deniedPattern) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Blocked by safety policy: launching banking/financial application (${pkg}) is not allowed.`,
              `Bị chặn bởi chính sách an toàn: không được phép mở ứng dụng tài chính/ngân hàng (${pkg}).`
            )
          }
        ],
        isError: true
      };
    }
    const res = await runner.hostShell(
      `monkey -p ${pkg} -c android.intent.category.LAUNCHER 1`
    );
    if (res.code !== 0 || /No activities found to run/i.test(res.stdout + res.stderr)) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error launching application ${pkg}: ${(res.stderr || res.stdout).trim()}`,
              `Lỗi mở ứng dụng ${pkg}: ${(res.stderr || res.stdout).trim()}`
            )
          }
        ],
        isError: true
      };
    }
    return {
      content: [{ type: 'text', text: t(`Launched application ${pkg}`, `Đã mở ứng dụng ${pkg}`) }],
      isError: false
    };
  }

  async function listApps(args = {}) {
    const thirdPartyOnly = args.thirdPartyOnly !== undefined ? Boolean(args.thirdPartyOnly) : true;
    const filter = typeof args.filter === 'string' ? args.filter.trim().toLowerCase() : '';
    const cmd = thirdPartyOnly ? 'cmd package list packages -3' : 'cmd package list packages';
    const res = await runner.hostShell(cmd);
    if (res.code !== 0) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error listing applications: ${res.stderr || res.stdout}`,
              `Lỗi liệt kê ứng dụng: ${res.stderr || res.stdout}`
            )
          }
        ],
        isError: true
      };
    }
    const pkgs = res.stdout
      .split(/\r?\n/)
      .map((line) => line.replace(/^package:/, '').trim())
      .filter(Boolean)
      .filter((pkg) => (!filter ? true : pkg.toLowerCase().includes(filter)))
      .sort();

    return {
      content: [
        {
          type: 'text',
          text: t(
            `Listed ${pkgs.length} applications:\n${pkgs.join('\n')}`,
            `Đã liệt kê ${pkgs.length} ứng dụng:\n${pkgs.join('\n')}`
          ).trim()
        }
      ],
      isError: false
    };
  }

  async function currentApp() {
    const parsed = await getCurrentAppInfo();
    const detail = parsed.activity ? `${parsed.package}/${parsed.activity}` : parsed.package;
    return {
      content: [
        {
          type: 'text',
          text: t(`Current foreground application: ${detail}`, `Đã kiểm tra ứng dụng hiện tại: ${detail}`)
        }
      ],
      isError: false
    };
  }

  async function wait(args = {}) {
    const rawMs = Number(args.ms ?? 1000);
    if (!Number.isFinite(rawMs) || rawMs < 0) {
      return {
        content: [
          {
            type: 'text',
            text: t('Error: Invalid wait duration (ms).', 'Lỗi: Thời gian wait (ms) không hợp lệ.')
          }
        ],
        isError: true
      };
    }
    const ms = Math.min(5000, Math.round(rawMs));
    await runner.sleep(ms);
    return {
      content: [{ type: 'text', text: t(`Waited ${ms}ms`, `Đã đợi ${ms}ms`) }],
      isError: false
    };
  }

  async function rootShell(args = {}) {
    const command = String(args.command ?? '').trim();
    if (!command) {
      return {
        content: [
          {
            type: 'text',
            text: t('Error: root_shell command must not be empty.', 'Lỗi: Lệnh root_shell không được rỗng.')
          }
        ],
        isError: true
      };
    }
    const denied = isHardDeniedCommand(command);
    if (denied) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Blocked by safety policy (hard-deny: ${denied}).`,
              `Bị chặn bởi chính sách an toàn (hard-deny: ${denied}).`
            )
          }
        ],
        isError: true
      };
    }
    const res = await runner.hostShell(command);
    const combined = [res.stdout, res.stderr].filter(Boolean).join('\n').trim().slice(0, 4000);
    return {
      content: [
        {
          type: 'text',
          text: t(
            `Executed root command (${command}) [exit=${res.code}]${combined ? `:\n${combined}` : ''}`,
            `Đã chạy lệnh root (${command}) [exit=${res.code}]${combined ? `:\n${combined}` : ''}`
          )
        }
      ],
      isError: res.code !== 0
    };
  }

  async function settingsGet(args = {}) {
    const namespace = String(args.namespace ?? '').trim().toLowerCase();
    const settingKey = String(args.key ?? '').trim();

    if (!['system', 'secure', 'global'].includes(namespace)) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              'Error: namespace must be one of: system, secure, global.',
              'Lỗi: namespace phải là một trong: system, secure, global.'
            )
          }
        ],
        isError: true
      };
    }
    if (!/^[a-zA-Z0-9_.-]{1,128}$/.test(settingKey)) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error: Invalid settings key name: "${settingKey}".`,
              `Lỗi: Tên khóa settings không hợp lệ: "${settingKey}".`
            )
          }
        ],
        isError: true
      };
    }

    const res = await runner.hostShell(`settings get ${namespace} ${settingKey}`);
    if (res.code !== 0) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error reading setting ${namespace} ${settingKey}: ${res.stderr || res.stdout}`,
              `Lỗi đọc cài đặt ${namespace} ${settingKey}: ${res.stderr || res.stdout}`
            )
          }
        ],
        isError: true
      };
    }
    const val = res.stdout.trim();
    return {
      content: [{ type: 'text', text: `${namespace}.${settingKey}=${val || 'null'}` }],
      isError: false
    };
  }

  async function settingsPut(args = {}) {
    const namespace = String(args.namespace ?? '').trim().toLowerCase();
    const settingKey = String(args.key ?? '').trim();
    if (typeof args.value !== 'string' || args.value.includes('\0')) {
      return {
        content: [
          {
            type: 'text',
            text: t('Error: Setting value must be a valid string.', 'Lỗi: Giá trị cài đặt phải là chuỗi hợp lệ.')
          }
        ],
        isError: true
      };
    }
    const value = args.value;

    if (!['system', 'secure', 'global'].includes(namespace)) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              'Error: namespace must be one of: system, secure, global.',
              'Lỗi: namespace phải là một trong: system, secure, global.'
            )
          }
        ],
        isError: true
      };
    }
    if (!/^[a-zA-Z0-9_.-]{1,128}$/.test(settingKey)) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error: Invalid settings key name: "${settingKey}".`,
              `Lỗi: Tên khóa settings không hợp lệ: "${settingKey}".`
            )
          }
        ],
        isError: true
      };
    }
    if (isHardDeniedSettingsKey(settingKey)) {
      throw policyDenied(
        t(
          `Blocked by safety policy: modifying security setting ${namespace}.${settingKey} is not allowed.`,
          `Bị chặn bởi chính sách an toàn: không được thay đổi khóa bảo mật ${namespace}.${settingKey}.`
        )
      );
    }
    const denied = isHardDeniedCommand(`${settingKey} ${value}`);
    if (denied) {
      throw policyDenied(
        t(
          `Blocked by safety policy (hard-deny: ${denied}).`,
          `Bị chặn bởi chính sách an toàn (hard-deny: ${denied}).`
        )
      );
    }

    const cmd = `settings put ${namespace} ${settingKey} ${shellQuoteSingle(value)}`;
    const res = await runner.hostShell(cmd);
    if (res.code !== 0) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error writing setting ${namespace} ${settingKey}: ${res.stderr || res.stdout}`,
              `Lỗi đặt cài đặt ${namespace} ${settingKey}: ${res.stderr || res.stdout}`
            )
          }
        ],
        isError: true
      };
    }
    return {
      content: [
        {
          type: 'text',
          text: t(
            `Set setting ${namespace} ${settingKey}=${value}`,
            `Đã đặt cài đặt ${namespace} ${settingKey}=${value}`
          )
        }
      ],
      isError: false
    };
  }

  async function appManage(args = {}) {
    const action = String(args.action ?? '').trim().toLowerCase();
    const pkg = String(args.package ?? '').trim();
    if (!APP_MANAGE_ACTIONS.has(action)) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error: Invalid app_manage action: "${action}".`,
              `Lỗi: action app_manage không hợp lệ: "${action}".`
            )
          }
        ],
        isError: true
      };
    }
    if (!/^[a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)*$/.test(pkg) || pkg.length > 256) {
      return {
        content: [
          {
            type: 'text',
            text: t(`Error: Invalid package name: "${pkg}".`, `Lỗi: Tên package không hợp lệ: "${pkg}".`)
          }
        ],
        isError: true
      };
    }
    if (isHardDeniedAppManagePackage(pkg)) {
      const dz = isDenyZonePackage(pkg);
      throw policyDenied(
        t(
          `Blocked managing protected/system/deny-zone application (${pkg}).`,
          `Bị chặn quản lý ứng dụng bảo vệ/hệ thống/vùng cấm (${pkg}).`
        ),
        { denyZone: dz, deniedPackage: pkg }
      );
    }

    let permission = '';
    if (action === 'grant_perm' || action === 'revoke_perm') {
      permission = String(args.permission ?? '').trim();
      if (!/^[a-zA-Z0-9_.-]{3,200}$/.test(permission)) {
        return {
          content: [
            {
              type: 'text',
              text: t(
                `Error: Invalid permission name: "${permission}".`,
                `Lỗi: Tên quyền permission không hợp lệ: "${permission}".`
              )
            }
          ],
          isError: true
        };
      }
    }

    let cmd;
    switch (action) {
      case 'info':
        cmd = `dumpsys package ${pkg}`;
        break;
      case 'force_stop':
        cmd = `am force-stop ${pkg}`;
        break;
      case 'clear_data':
        cmd = `pm clear ${pkg}`;
        break;
      case 'enable':
        cmd = `pm enable ${pkg}`;
        break;
      case 'disable':
        cmd = `pm disable-user --user 0 ${pkg}`;
        break;
      case 'grant_perm':
        cmd = `pm grant ${pkg} ${permission}`;
        break;
      case 'revoke_perm':
        cmd = `pm revoke ${pkg} ${permission}`;
        break;
    }

    const res = await runner.hostShell(cmd);
    if (res.code !== 0) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error in app_manage (${action} ${pkg}): ${res.stderr || res.stdout}`,
              `Lỗi app_manage (${action} ${pkg}): ${res.stderr || res.stdout}`
            )
          }
        ],
        isError: true
      };
    }
    const output = (res.stdout || res.stderr || '').trim();
    if (action === 'info') {
      return {
        content: [
          {
            type: 'text',
            text: (output || t(`No information for ${pkg}`, `Không có thông tin cho ${pkg}`)).slice(0, 6000)
          }
        ],
        isError: false
      };
    }
    return {
      content: [{
        type: 'text',
        text: t(
          `Executed app_manage ${action} for ${pkg}${permission ? ` (${permission})` : ''}${output ? `: ${output.slice(0, 400)}` : ''}`,
          `Đã thực thi app_manage ${action} cho ${pkg}${permission ? ` (${permission})` : ''}${output ? `: ${output.slice(0, 400)}` : ''}`
        )
      }],
      isError: false
    };
  }

  async function resolveHostTargetPath(normPath, action) {
    if (runner.resolveRealPath) {
      const resolved = await runner.resolveRealPath(normPath, action);
      return normalizePosixPath(resolved || normPath);
    }
    if (action === 'write') {
      const linkCheck = await runner.hostShell(`test -L ${shellQuoteSingle(normPath)} && echo __TURBO_SYMLINK__`);
      if (linkCheck.stdout.includes('__TURBO_SYMLINK__')) {
        throw policyDenied(
          t(
            `Denied overwriting through symlink: ${normPath}`,
            `Từ chối ghi đè qua symlink: ${normPath}`
          )
        );
      }
      let cursor = normPath;
      const tail = [];
      for (let depth = 0; depth < 32; depth++) {
        const rp = await runner.hostShell(`realpath ${shellQuoteSingle(cursor)} 2>/dev/null`);
        const firstLine = rp.stdout.trim().split(/\r?\n/)[0]?.trim() || '';
        if (rp.code === 0 && firstLine.startsWith('/')) {
          return normalizePosixPath(tail.length ? path.posix.join(firstLine, ...tail) : firstLine);
        }
        if (rp.code === 0 && !firstLine && !rp.stderr.trim()) {
          // Mock hostShell that does not handle realpath
          return normPath;
        }
        const parent = path.posix.dirname(cursor);
        if (parent === cursor) break;
        tail.unshift(path.posix.basename(cursor));
        cursor = parent;
      }
      return normPath;
    }

    const rp = await runner.hostShell(`realpath ${shellQuoteSingle(normPath)} 2>/dev/null`);
    const firstLine = rp.stdout.trim().split(/\r?\n/)[0]?.trim() || '';
    if (rp.code === 0 && firstLine.startsWith('/')) {
      return normalizePosixPath(firstLine);
    }
    const rl = await runner.hostShell(`readlink ${shellQuoteSingle(normPath)} 2>/dev/null`);
    const linkTarget = rl.stdout.trim().split(/\r?\n/)[0]?.trim() || '';
    if (rl.code === 0 && linkTarget) {
      return linkTarget.startsWith('/')
        ? normalizePosixPath(linkTarget)
        : normalizePosixPath(path.posix.resolve(path.posix.dirname(normPath), linkTarget));
    }
    return normPath;
  }

  async function rootFile(args = {}) {
    const action = String(args.action ?? '').trim().toLowerCase();
    if (!ROOT_FILE_ACTIONS.has(action)) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error: Invalid root_file action: "${action}".`,
              `Lỗi: action root_file không hợp lệ: "${action}".`
            )
          }
        ],
        isError: true
      };
    }
    const normPath = normalizePosixPath(args.path);
    if (!normPath) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              'Error: path must be a valid absolute POSIX path.',
              'Lỗi: path phải là đường dẫn POSIX tuyệt đối hợp lệ.'
            )
          }
        ],
        isError: true
      };
    }
    const lexicalDeny = isHardDeniedRootFilePath(normPath);
    if (lexicalDeny) {
      const dataPkg = extractPackageFromDataPath(normPath);
      throw policyDenied(
        t(
          `Blocked access to forbidden path (${lexicalDeny}).`,
          `Bị chặn truy cập đường dẫn cấm (${lexicalDeny}).`
        ),
        { denyZone: Boolean(dataPkg && isDenyZonePackage(dataPkg)) }
      );
    }

    const encoding = args.encoding === undefined ? 'utf8' : String(args.encoding).trim().toLowerCase();
    if (!['utf8', 'base64'].includes(encoding)) {
      return {
        content: [
          {
            type: 'text',
            text: t('Error: encoding must be utf8 or base64.', 'Lỗi: encoding phải là utf8 hoặc base64.')
          }
        ],
        isError: true
      };
    }

    const rawMaxBytes = args.maxBytes === undefined ? 65536 : Number(args.maxBytes);
    if (!Number.isFinite(rawMaxBytes) || rawMaxBytes < 1) {
      return {
        content: [
          {
            type: 'text',
            text: t('Error: maxBytes must be a positive number.', 'Lỗi: maxBytes phải là số dương.')
          }
        ],
        isError: true
      };
    }
    const maxBytes = Math.min(262144, Math.floor(rawMaxBytes));

    let writeBuf = null;
    if (action === 'write') {
      if (typeof args.content !== 'string') {
        return {
          content: [
            {
              type: 'text',
              text: t('Error: write requires content as a string.', 'Lỗi: write yêu cầu content là chuỗi.')
            }
          ],
          isError: true
        };
      }
      if (encoding === 'base64') {
        const cleaned = args.content.replace(/\s+/g, '');
        if (cleaned.length % 4 !== 0 || !/^[A-Za-z0-9+/]*={0,2}$/.test(cleaned)) {
          return {
            content: [
              {
                type: 'text',
                text: t('Error: invalid base64 content.', 'Lỗi: content base64 không hợp lệ.')
              }
            ],
            isError: true
          };
        }
        writeBuf = Buffer.from(cleaned, 'base64');
      } else {
        writeBuf = Buffer.from(args.content, 'utf8');
      }
      if (writeBuf.length > 1024 * 1024) {
        return {
          content: [
            {
              type: 'text',
              text: t('Error: content exceeds 1 MiB limit.', 'Lỗi: content vượt quá giới hạn 1 MiB.')
            }
          ],
          isError: true
        };
      }
    }

    const resolvedPath = await resolveHostTargetPath(normPath, action);
    if (!resolvedPath) {
      throw policyDenied(
        t(
          `Unable to verify realpath for ${normPath}.`,
          `Không xác thực được realpath cho ${normPath}.`
        )
      );
    }
    const resolvedDeny = isHardDeniedRootFilePath(resolvedPath);
    if (resolvedDeny) {
      const dataPkg = extractPackageFromDataPath(resolvedPath);
      throw policyDenied(
        t(
          `Blocked access to forbidden path after resolving symlink (${resolvedDeny}).`,
          `Bị chặn truy cập đường dẫn cấm sau khi giải quyết symlink (${resolvedDeny}).`
        ),
        { denyZone: Boolean(dataPkg && isDenyZonePackage(dataPkg)) }
      );
    }
    if (action !== 'write' && isSafeRootReadPath(normPath) && !isSafeRootReadPath(resolvedPath)) {
      throw policyDenied(
        t(
          `Denied: symlink ${normPath} -> ${resolvedPath} escapes allowed read root.`,
          `Từ chối: symlink ${normPath} -> ${resolvedPath} thoát ra ngoài vùng đọc cho phép.`
        )
      );
    }

    const quotedPath = shellQuoteSingle(resolvedPath);
    if (action === 'stat') {
      const res = await runner.hostShell(`stat -c '%F|%s|%a|%u:%g|%Y' ${quotedPath}`);
      if (res.code !== 0) {
        return {
          content: [
            {
              type: 'text',
              text: t(`Error stat ${resolvedPath}: ${res.stderr || res.stdout}`, `Lỗi stat ${resolvedPath}: ${res.stderr || res.stdout}`)
            }
          ],
          isError: true
        };
      }
      return { content: [{ type: 'text', text: `${resolvedPath}\n${res.stdout.trim()}` }], isError: false };
    }
    if (action === 'list') {
      const res = await runner.hostShell(`ls -la ${quotedPath}`);
      if (res.code !== 0) {
        return {
          content: [
            {
              type: 'text',
              text: t(`Error list ${resolvedPath}: ${res.stderr || res.stdout}`, `Lỗi list ${resolvedPath}: ${res.stderr || res.stdout}`)
            }
          ],
          isError: true
        };
      }
      return { content: [{ type: 'text', text: res.stdout.trim().slice(0, 8000) }], isError: false };
    }
    if (action === 'read') {
      if (encoding === 'base64') {
        const res = await runner.hostShell(`head -c ${maxBytes} ${quotedPath} | base64`);
        if (res.code !== 0) {
          return {
            content: [
              {
                type: 'text',
                text: t(`Error read ${resolvedPath}: ${res.stderr || res.stdout}`, `Lỗi read ${resolvedPath}: ${res.stderr || res.stdout}`)
              }
            ],
            isError: true
          };
        }
        return { content: [{ type: 'text', text: res.stdout.replace(/\s+/g, '') }], isError: false };
      }
      const res = await runner.hostShell(`head -c ${maxBytes} ${quotedPath}`);
      if (res.code !== 0) {
        return {
          content: [
            {
              type: 'text',
              text: t(`Error read ${resolvedPath}: ${res.stderr || res.stdout}`, `Lỗi read ${resolvedPath}: ${res.stderr || res.stdout}`)
            }
          ],
          isError: true
        };
      }
      return { content: [{ type: 'text', text: res.stdout.slice(0, maxBytes) }], isError: false };
    }

    const sha256 = crypto.createHash('sha256').update(writeBuf).digest('hex');
    const b64Payload = writeBuf.toString('base64');
    const res = await runner.hostShell(`printf '%s' ${shellQuoteSingle(b64Payload)} | base64 -d > ${quotedPath}`);
    if (res.code !== 0) {
      return {
        content: [
          {
            type: 'text',
            text: t(`Error write ${resolvedPath}: ${res.stderr || res.stdout}`, `Lỗi write ${resolvedPath}: ${res.stderr || res.stdout}`)
          }
        ],
        isError: true
      };
    }
    return {
      content: [
        {
          type: 'text',
          text: t(
            `Wrote ${resolvedPath} (${writeBuf.length} bytes, sha256=${sha256})`,
            `Đã ghi ${resolvedPath} (${writeBuf.length} bytes, sha256=${sha256})`
          )
        }
      ],
      isError: false
    };
  }

  async function systemDiagnostics(args = {}) {
    const kind = String(args.kind ?? '').trim().toLowerCase();
    if (!DIAGNOSTIC_KINDS.has(kind)) {
      return {
        content: [
          {
            type: 'text',
            text: t(`Error: Invalid kind: "${kind}".`, `Lỗi: kind không hợp lệ: "${kind}".`)
          }
        ],
        isError: true
      };
    }

    if (kind === 'dumpsys') {
      const service = String(args.service ?? '').trim();
      if (!/^[a-zA-Z0-9_.-]{1,80}$/.test(service)) {
        return {
          content: [
            {
              type: 'text',
              text: t(`Error: Invalid dumpsys service: "${service}".`, `Lỗi: service dumpsys không hợp lệ: "${service}".`)
            }
          ],
          isError: true
        };
      }
      if (isHardDeniedDumpsysService(service)) {
        throw policyDenied(
          t(
            `Blocked by safety policy: reading dumpsys ${service} is not allowed.`,
            `Bị chặn bởi chính sách an toàn: không được đọc dumpsys ${service}.`
          )
        );
      }
      const res = await runner.hostShell(`dumpsys ${service}`);
      if (res.code !== 0) {
        return {
          content: [
            {
              type: 'text',
              text: t(`Error dumpsys ${service}: ${res.stderr || res.stdout}`, `Lỗi dumpsys ${service}: ${res.stderr || res.stdout}`)
            }
          ],
          isError: true
        };
      }
      return { content: [{ type: 'text', text: redactSensitiveTokens(res.stdout).slice(0, 12000) }], isError: false };
    }

    if (kind === 'logcat') {
      const rawLines = args.lines === undefined ? 100 : Number(args.lines);
      if (!Number.isFinite(rawLines) || rawLines < 1) {
        return {
          content: [
            {
              type: 'text',
              text: t('Error: lines must be a positive integer.', 'Lỗi: lines phải là số nguyên dương.')
            }
          ],
          isError: true
        };
      }
      const lines = Math.min(500, Math.floor(rawLines));
      let filter = '';
      if (args.filter !== undefined && args.filter !== null && args.filter !== '') {
        filter = String(args.filter).trim();
        if (!/^[a-zA-Z0-9_.*: -]{1,120}$/.test(filter)) {
          return {
            content: [
              {
                type: 'text',
                text: t('Error: logcat filter contains invalid characters.', 'Lỗi: filter logcat chứa ký tự không hợp lệ.')
              }
            ],
            isError: true
          };
        }
      }
      const res = await runner.hostShell(`logcat -d -t ${lines}`);
      if (res.code !== 0) {
        return {
          content: [{ type: 'text', text: t(`Error logcat: ${res.stderr || res.stdout}`, `Lỗi logcat: ${res.stderr || res.stdout}`) }],
          isError: true
        };
      }
      let outLines = String(res.stdout || '').split(/\r?\n/);
      if (filter) {
        const needle = filter.toLowerCase();
        outLines = outLines.filter((line) => line.toLowerCase().includes(needle));
      }
      const redacted = redactSensitiveTokens(outLines.join('\n')).slice(0, 12000);
      return { content: [{ type: 'text', text: redacted }], isError: false };
    }

    const cmdMap = {
      battery: 'dumpsys battery',
      memory: 'cat /proc/meminfo',
      storage: 'df -h /data /sdcard',
      thermal: 'dumpsys thermalservice'
    };
    const res = await runner.hostShell(cmdMap[kind]);
    if (res.code !== 0) {
      return {
        content: [
          {
            type: 'text',
            text: t(`Error diagnosing ${kind}: ${res.stderr || res.stdout}`, `Lỗi chẩn đoán ${kind}: ${res.stderr || res.stdout}`)
          }
        ],
        isError: true
      };
    }
    return { content: [{ type: 'text', text: String(res.stdout || '').slice(0, 12000) }], isError: false };
  }

  async function powerSaver(args = {}) {
    const action = String(args.action ?? '').trim().toLowerCase();
    if (!POWER_SAVER_ACTIONS.has(action)) {
      return {
        content: [
          {
            type: 'text',
            text: t(`Error: Invalid power_saver action: "${action}".`, `Lỗi: action power_saver không hợp lệ: "${action}".`)
          }
        ],
        isError: true
      };
    }

    if (action === 'status') {
      const res = await runner.hostShell('settings get global low_power');
      if (res.code !== 0) {
        return {
          content: [
            {
              type: 'text',
              text: t(
                `Error reading battery saver status: ${res.stderr || res.stdout}`,
                `Lỗi đọc trạng thái tiết kiệm pin: ${res.stderr || res.stdout}`
              )
            }
          ],
          isError: true
        };
      }
      const val = res.stdout.trim();
      return { content: [{ type: 'text', text: `low_power=${val || '0'}` }], isError: false };
    }

    if (action === 'set_low_power') {
      if (typeof args.enabled !== 'boolean') {
        return {
          content: [
            {
              type: 'text',
              text: t('Error: set_low_power requires enabled to be a boolean.', 'Lỗi: set_low_power yêu cầu enabled là boolean.')
            }
          ],
          isError: true
        };
      }
      const modeVal = args.enabled ? '1' : '0';
      const res = await runner.hostShell(`cmd power set-mode ${modeVal}`);
      if (res.code !== 0) {
        return {
          content: [
            {
              type: 'text',
              text: t(`Error setting battery saver: ${res.stderr || res.stdout}`, `Lỗi đặt tiết kiệm pin: ${res.stderr || res.stdout}`)
            }
          ],
          isError: true
        };
      }
      return {
        content: [
          {
            type: 'text',
            text: t(
              `${args.enabled ? 'Enabled' : 'Disabled'} battery saver mode (low_power=${modeVal})`,
              `Đã ${args.enabled ? 'bật' : 'tắt'} chế độ tiết kiệm pin (low_power=${modeVal})`
            )
          }
        ],
        isError: false
      };
    }

    const pkg = String(args.package ?? '').trim();
    if (!/^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+$/.test(pkg) || pkg.length > 256) {
      return {
        content: [
          {
            type: 'text',
            text: t(`Error: Invalid package name: "${pkg}".`, `Lỗi: Tên package không hợp lệ: "${pkg}".`)
          }
        ],
        isError: true
      };
    }
    if (isHardDeniedPowerPackage(pkg)) {
      const dz = isDenyZonePackage(pkg);
      throw policyDenied(
        t(
          `Blocked changing app standby bucket for protected application (${pkg}).`,
          `Bị chặn thay đổi app standby bucket cho ứng dụng được bảo vệ (${pkg}).`
        ),
        { denyZone: dz, deniedPackage: pkg }
      );
    }
    const bucket = String(args.bucket ?? '').trim().toLowerCase();
    if (!STANDBY_BUCKETS.has(bucket)) {
      return {
        content: [
          {
            type: 'text',
            text: t(`Error: Invalid standby bucket: "${bucket}".`, `Lỗi: bucket không hợp lệ: "${bucket}".`)
          }
        ],
        isError: true
      };
    }
    const res = await runner.hostShell(`am set-standby-bucket ${pkg} ${bucket}`);
    if (res.code !== 0) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error setting standby bucket for ${pkg}: ${res.stderr || res.stdout}`,
              `Lỗi đặt standby bucket cho ${pkg}: ${res.stderr || res.stdout}`
            )
          }
        ],
        isError: true
      };
    }
    return {
      content: [
        {
          type: 'text',
          text: t(`Set standby bucket ${pkg}=${bucket}`, `Đã đặt standby bucket ${pkg}=${bucket}`)
        }
      ],
      isError: false
    };
  }

  const BATCH_STEP_ALIASES = {
    type: 'type_text',
    press: 'key',
    press_key: 'key',
    'press-key': 'key',
    sleep: 'wait',
    click: 'tap'
  };

  async function batchActions(args = {}) {
    const rawSteps = Array.isArray(args.steps)
      ? args.steps
      : Array.isArray(args.actions)
        ? args.actions
        : null;
    if (!rawSteps || rawSteps.length === 0) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              'Error: batch_actions requires a non-empty steps array.',
              'Lỗi: batch_actions yêu cầu mảng steps không rỗng.'
            )
          }
        ],
        isError: true
      };
    }

    const stopOnError =
      args.continueOnError === true ? false : args.stopOnError !== undefined ? Boolean(args.stopOnError) : true;
    const outputs = [];
    let hadError = false;
    let denyDecision = undefined;
    let denyZoneFlag = undefined;

    for (let i = 0; i < rawSteps.length; i++) {
      const step = rawSteps[i];
      if (!step || typeof step !== 'object') {
        const msg = t(
          `[${i + 1}/${rawSteps.length}] Error: step must be an object.`,
          `[${i + 1}/${rawSteps.length}] Lỗi: step phải là một object.`
        );
        outputs.push(msg);
        hadError = true;
        if (stopOnError) break;
        continue;
      }

      const rawAction = String(step.action || step.tool || step.type || step.op || '').trim();
      const normalized = normalizeToolName(rawAction).replace(/^mcp__android__/, '');
      const stepName = BATCH_STEP_ALIASES[normalized] || canonicalAndroidShortName(normalized);

      if (!stepName || stepName === 'batch_actions' || ROOT_TOOL_NAMES.has(stepName)) {
        const msg = t(
          `[${i + 1}/${rawSteps.length}] Error: unsupported or privileged batch step "${rawAction}".`,
          `[${i + 1}/${rawSteps.length}] Lỗi: bước batch không hỗ trợ hoặc đòi quyền root "${rawAction}".`
        );
        outputs.push(msg);
        hadError = true;
        if (stopOnError) break;
        continue;
      }

      const stepArgs =
        step.args && typeof step.args === 'object'
          ? step.args
          : step.arguments && typeof step.arguments === 'object'
            ? step.arguments
            : step;

      const res = await executeTool(stepName, stepArgs);
      const stepText = (res.content || [])
        .map((c) => (c.type === 'text' ? c.text : `[${c.type}]`))
        .join('\n');
      outputs.push(`[${i + 1}/${rawSteps.length}] ${stepName}: ${stepText}`);

      if (res.isError) {
        hadError = true;
        if (res.decision === 'deny') denyDecision = 'deny';
        if (res.denyZone) denyZoneFlag = true;
        if (stopOnError) break;
      }
    }

    const wantTrailingTree = Boolean(args.returnUiTree || args.returnSnapshot);
    if (wantTrailingTree && (!hadError || !stopOnError)) {
      const treeRes = await executeTool('ui_tree', {
        onlyChanged: Boolean(args.onlyChanged)
      });
      const treeText = (treeRes.content || []).map((c) => c.text || '').join('\n');
      outputs.push(`[ui_tree] ${treeText}`);
      if (treeRes.isError) {
        hadError = true;
        if (treeRes.decision === 'deny') denyDecision = 'deny';
        if (treeRes.denyZone) denyZoneFlag = true;
      }
    }

    return {
      content: [{ type: 'text', text: outputs.join('\n') }],
      isError: hadError,
      ...(denyDecision ? { decision: denyDecision } : {}),
      ...(denyZoneFlag ? { denyZone: true } : {})
    };
  }

  async function executeTool(rawName, args = {}) {
    const normalized = normalizeToolName(rawName).replace(/^mcp__android__/, '');
    const name = canonicalAndroidShortName(normalized);
    try {
      switch (name) {
        case 'ui_tree':
          return await uiTree(args);
        case 'screenshot':
          return await screenshot(args);
        case 'tap':
          return await tap(args);
        case 'swipe':
          return await swipe(args);
        case 'key':
          return await key(args);
        case 'type_text':
          return await typeText(args);
        case 'open_app':
          return await openApp(args);
        case 'open_settings':
          return await openSettings(args);
        case 'list_apps':
          return await listApps(args);
        case 'current_app':
          return await currentApp(args);
        case 'wait':
          return await wait(args);
        case 'batch_actions':
          return await batchActions(args);
        case 'root_shell':
          return await rootShell(args);
        case 'settings_get':
          return await settingsGet(args);
        case 'settings_put':
          return await settingsPut(args);
        case 'app_manage':
          return await appManage(args);
        case 'root_file':
          return await rootFile(args);
        case 'system_diagnostics':
          return await systemDiagnostics(args);
        case 'power_saver':
          return await powerSaver(args);
        default:
          return {
            content: [
              {
                type: 'text',
                text: t(`Error: Unknown tool: ${rawName}`, `Lỗi: Công cụ không tồn tại: ${rawName}`)
              }
            ],
            isError: true
          };
      }
    } catch (err) {
      return {
        content: [
          {
            type: 'text',
            text: t(
              `Error executing ${name}: ${err?.message || String(err)}`,
              `Lỗi khi thực thi ${name}: ${err?.message || String(err)}`
            )
          }
        ],
        isError: true,
        ...(err?.code === 'POLICY_DENY' ? { decision: 'deny' } : {}),
        ...(err?.denyZone ? { denyZone: true } : {})
      };
    }
  }

  return {
    runner,
    executeTool,
    captureScreenPng,
    uiTree,
    screenshot,
    tap,
    swipe,
    key,
    typeText,
    openApp,
    openSettings,
    listApps,
    currentApp,
    wait,
    batchActions,
    rootShell,
    settingsGet,
    settingsPut,
    appManage,
    rootFile,
    systemDiagnostics,
    powerSaver
  };
}

export async function executeAndroidTool(name, args = {}, runner = undefined, options = {}) {
  const tools = createAndroidTools(runner, options);
  return tools.executeTool(name, args);
}
