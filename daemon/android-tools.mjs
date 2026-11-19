import { normalizeToolName } from './tool-names.mjs';
import { execFile } from 'node:child_process';
import { promises as fs } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';
import { assertOutsideDenyZone, isHardDeniedPackage, policyDenied } from './deny-zones.mjs';
export { HARD_DENY_PACKAGE_SUBSTRINGS, isHardDeniedPackage } from './deny-zones.mjs';

const execFileAsync = promisify(execFile);
const __dirname = path.dirname(fileURLToPath(import.meta.url));
const SCREEN_PY_PATH = path.join(__dirname, 'screen.py');
const TURBO_IME = 'vn.trungthanh.turboandroid/.TurboImeService';
const PREV_IME_FILE = '/data/local/tmp/turbo_prev_ime';
const NON_ASCII_ERROR = 'Chưa hỗ trợ gõ ký tự không phải ASCII (tiếng Việt có dấu) qua input text.';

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

export const TOOL_DEFINITIONS = [
  {
    name: 'ui_tree',
    description: 'Dump and parse the current Android screen UI hierarchy into compact clickable/text nodes with center coordinates (cx,cy).',
    inputSchema: {
      type: 'object',
      properties: {},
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
    description: 'Tap at physical screen coordinates (x, y).',
    inputSchema: {
      type: 'object',
      properties: {
        x: { type: 'number', description: 'Physical X coordinate in pixels.' },
        y: { type: 'number', description: 'Physical Y coordinate in pixels.' }
      },
      required: ['x', 'y'],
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
    description: 'Type text into the focused input field. Unicode and special characters require Turbo Android IME.',
    inputSchema: {
      type: 'object',
      properties: {
        text: { type: 'string' },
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
    description: 'Write an Android system/secure/global setting value (requires user approval).',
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
  }
];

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
 * Format uiautomator XML as a package line plus compact text/clickable nodes,
 * with center coordinates and masked password text; max 6000 chars.
 */
export function parseUiTreeXml(xml, options = {}) {
  const maxChars = typeof options === 'number' ? options : (options.maxChars ?? 6000);
  const explicitPkg = typeof options === 'string' ? options : options.currentPackage;
  if (typeof xml !== 'string' || !xml.trim()) return (explicitPkg || 'unknown').slice(0, maxChars);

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
  let totalLen = detectedPackage.length;
  let index = 1;

  for (const attrs of rawNodes) {
    const password = attrs.password === 'true';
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

    const bounds = parseBoundsCenter(attrs.bounds || '');
    const cx = bounds ? bounds.cx : 0;
    const cy = bounds ? bounds.cy : 0;

    const parts = [`[${index}]`, shortClass];
    if (text) {
      parts.push(`"${text.replace(/"/g, '\\"')}"`);
    }
    if (desc) {
      parts.push(`desc="${desc.replace(/"/g, '\\"')}"`);
    }
    if (shortResId) {
      parts.push(`id=${shortResId}`);
    }
    if (clickable) {
      parts.push('clickable');
    }
    parts.push(`(${cx},${cy})`);

    const line = parts.join(' ');
    if (totalLen + 1 + line.length > maxChars) {
      break;
    }

    lines.push(line);
    totalLen += 1 + line.length;
    index += 1;
  }

  return lines.join('\n').slice(0, maxChars);
}

export function parseCurrentAppFromDumpsys(dumpsysText) {
  if (typeof dumpsysText !== 'string' || !dumpsysText) {
    return { package: 'unknown', activity: '' };
  }

  const priorityPatterns = [
    /mCurrentFocus=Window\{[^\n}]*?\s+([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)\/([a-zA-Z0-9_.$]+)/,
    /mFocusedApp=ActivityRecord\{[^\n}]*?\s+([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)\/([a-zA-Z0-9_.$]+)/,
    /ResumedActivity:\s*ActivityRecord\{[^\n}]*?\s+([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)\/([a-zA-Z0-9_.$]+)/,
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

export function escapeInputText(text) {
  if (typeof text !== 'string' || text.length === 0) {
    return { ok: false, error: 'Văn bản cần nhập không được rỗng.' };
  }
  if (/[^\x20-\x7E]/.test(text)) {
    return {
      ok: false,
      error: NON_ASCII_ERROR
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
const ANDROID_ENV_FILE = '/data/local/linux-debian/etc/turbo-android/android.env';
const ANDROID_ENV_PREFIX =
  `export PATH=/product/bin:/apex/com.android.runtime/bin:/apex/com.android.art/bin:/system_ext/bin:/system/bin:/system/xbin:/odm/bin:/vendor/bin:/vendor/xbin; ` +
  `[ -f ${ANDROID_ENV_FILE} ] && . ${ANDROID_ENV_FILE}; `;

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

export function createDefaultRunner() {
  return {
    async hostShell(cmd, { timeoutMs = 20000 } = {}) {
      try {
        const { stdout, stderr } = await execFileAsync(
          'chroot',
          ['/proc/1/root', '/system/bin/sh', '-c', `${ANDROID_ENV_PREFIX}${cmd}`],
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
    },
    async readHostFile(hostPath) {
      const chrootViewPath = path.posix.join('/proc/1/root', hostPath);
      return fs.readFile(chrootViewPath, 'utf8');
    },
    async downscalePng(hostPath, maxSide = 1024) {
      const chrootViewPath = path.posix.join('/proc/1/root', hostPath);
      const { stdout } = await execFileAsync(
        'python3',
        [SCREEN_PY_PATH, chrootViewPath, String(maxSide)],
        { encoding: 'buffer', timeout: 15000, maxBuffer: 16 * 1024 * 1024 }
      );
      return Buffer.isBuffer(stdout) ? stdout : Buffer.from(stdout);
    },
    async sleep(ms) {
      await new Promise((resolve) => setTimeout(resolve, ms));
    }
  };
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
      hostShell: callFn,
      readHostFile: null,
      downscalePng: null,
      sleep: async () => {}
    };
  }

  const hostShellFn = runner.hostShell || runner.run || runner.exec || defaults.hostShell;
  return {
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
    downscalePng: runner.downscalePng ? runner.downscalePng.bind(runner) : null,
    sleep: runner.sleep ? runner.sleep.bind(runner) : defaults.sleep
  };
}

// 1x1 transparent PNG fallback for mocked tests that don't provide downscalePng
const DUMMY_1X1_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
  'base64'
);

export function createAndroidTools(customRunner) {
  const isDefault = !customRunner;
  const runner = isDefault ? createDefaultRunner() : normalizeRunner(customRunner);

  let hasFocusedPassword = false;

  async function getCurrentAppInfo() {
    const res = await runner.hostShell(
      "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp|mTopFullscreenOpaqueWindowState|ResumedActivity'"
    );
    let parsed = parseCurrentAppFromDumpsys(res.stdout);
    if (parsed.package === 'unknown') {
      const fullRes = await runner.hostShell('dumpsys window');
      parsed = parseCurrentAppFromDumpsys(fullRes.stdout);
    }
    return parsed;
  }

  async function checkForeground() {
    const app = await getCurrentAppInfo();
    assertOutsideDenyZone(app.package);
    if (app.package === 'unknown') {
      throw policyDenied('Từ chối: không xác định được ứng dụng đang hiển thị để kiểm tra vùng cấm.');
    }
    return app.package;
  }

  async function captureScreenPng(maxSide = 720) {
    await checkForeground();
    const clampedMax = Math.max(64, Math.min(2944, Math.round(Number(maxSide) || 720)));
    const dumpPath = '/data/local/tmp/turbo_screen.png';
    const capRes = await runner.hostShell(`screencap -p ${dumpPath}`);
    if (capRes.code !== 0 && !runner.downscalePng && !capRes.stdout) {
      throw new Error(`screencap thất bại: ${capRes.stderr || capRes.code}`);
    }
    if (runner.downscalePng) {
      return runner.downscalePng(dumpPath, clampedMax);
    }
    return DUMMY_1X1_PNG;
  }

  async function uiTree() {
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
      return { content: [{ type: 'text', text: `Không đọc được cây giao diện (uiautomator: ${lastErr || 'không có dữ liệu'}). Thử lại sau 1 giây hoặc dùng screenshot.` }], isError: true };
    }

    const currentPackage = await checkForeground();
    if (xml.includes('<displays')) xml = keepAppWindows(xml, currentPackage);
    const nodes = parseUiNodes(xml);
    for (const node of nodes) assertOutsideDenyZone(node.package);
    // Best effort from the last complete tree, including nodes beyond the output limit.
    // Retain only this flag, never the XML or password text.
    hasFocusedPassword = nodes.some((node) => node.password === 'true' && node.focused === 'true');

    const formatted = parseUiTreeXml(xml, {
      currentPackage: currentPackage || undefined,
      maxChars: 6000
    });

    return {
      content: [{ type: 'text', text: formatted }],
      isError: false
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
    const x = Math.round(Number(args.x));
    const y = Math.round(Number(args.y));
    if (!Number.isFinite(x) || !Number.isFinite(y)) {
      return {
        content: [{ type: 'text', text: 'Lỗi: Tọa độ tap (x, y) không hợp lệ.' }],
        isError: true
      };
    }
    const res = await runner.hostShell(`input tap ${x} ${y}`);
    if (res.code !== 0) {
      return {
        content: [{ type: 'text', text: `Lỗi chạm (${x}, ${y}): ${res.stderr || res.stdout}` }],
        isError: true
      };
    }
    return {
      content: [{ type: 'text', text: `Đã chạm (${x}, ${y})` }],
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
        content: [{ type: 'text', text: 'Lỗi: Tham số swipe không hợp lệ.' }],
        isError: true
      };
    }
    const res = await runner.hostShell(`input swipe ${x1} ${y1} ${x2} ${y2} ${durationMs}`);
    if (res.code !== 0) {
      return {
        content: [{ type: 'text', text: `Lỗi vuốt: ${res.stderr || res.stdout}` }],
        isError: true
      };
    }
    return {
      content: [
        {
          type: 'text',
          text: `Đã vuốt từ (${x1}, ${y1}) đến (${x2}, ${y2}) trong ${durationMs}ms`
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
            text: `Lỗi: Phím không hỗ trợ "${args.key}". Chỉ hỗ trợ: ${Object.keys(KEY_EVENT_MAP).join(', ')}.`
          }
        ],
        isError: true
      };
    }
    const res = await runner.hostShell(`input keyevent ${keycode}`);
    if (res.code !== 0) {
      return {
        content: [{ type: 'text', text: `Lỗi nhấn phím ${rawKey}: ${res.stderr || res.stdout}` }],
        isError: true
      };
    }
    return {
      content: [{ type: 'text', text: `Đã nhấn phím ${rawKey}` }],
      isError: false
    };
  }

  async function typeText(args = {}) {
    await checkForeground();
    if (hasFocusedPassword) {
      throw policyDenied('Từ chối nhập văn bản: ô đang được chọn là ô mật khẩu. Vui lòng tự nhập mật khẩu.');
    }
    if (typeof args.text !== 'string' || args.text.length === 0) {
      return {
        content: [{ type: 'text', text: 'Lỗi: Văn bản cần nhập không được rỗng.' }],
        isError: true
      };
    }
    const text = args.text.normalize('NFC');
    const submit = args.submit === true;
    if (/^[a-zA-Z0-9 .,/_-]+$/.test(text)) {
      await runInputCommand(`input text ${escapeInputText(text).quoted}`);
      if (submit) await runInputCommand('input keyevent KEYCODE_ENTER');
    } else {
      const installed = await runInputCommand('ime list -a -s');
      if (!installed.stdout.split(/\r?\n/).some((line) => line.trim() === TURBO_IME)) {
        return { content: [{ type: 'text', text: `Lỗi: ${NON_ASCII_ERROR}` }], isError: true };
      }
      const previous = (await runInputCommand('settings get secure default_input_method')).stdout.trim();
      if (!previous || previous === 'null') {
        throw new Error('Không đọc được bàn phím hiện tại để khôi phục.');
      }
      try {
        await runInputCommand(`printf '%s\\n' ${shellQuoteSingle(previous)} > ${PREV_IME_FILE}`);
        await runInputCommand(`ime enable ${TURBO_IME}`);
        await runInputCommand(`ime set ${TURBO_IME}`);
        // Cap both real elapsed time and injected sleeps (mock runners need no clock).
        const deadline = Date.now() + 600;
        for (let elapsed = 0; elapsed < 600 && Date.now() < deadline; elapsed += 60) {
          const state = await runner.hostShell('dumpsys input_method', {
            timeoutMs: Math.max(1, deadline - Date.now())
          });
          const bound = /\bmCurId=vn\.trungthanh\.turboandroid\/(?:\.TurboImeService|vn\.trungthanh\.turboandroid\.TurboImeService)(?=\s|$)/.test(state.stdout);
          const connected = /\bmStartedInputConnection=(?!null\b)\S+/.test(state.stdout);
          if (state.code === 0 && bound && connected && /\bmInputStarted=true\b/.test(state.stdout)) break;
          const remaining = deadline - Date.now();
          if (remaining <= 0) break;
          await runner.sleep(Math.min(60, remaining));
        }
        const b64 = Buffer.from(text, 'utf8').toString('base64');
        await runInputCommand(`am broadcast -p vn.trungthanh.turboandroid -a vn.trungthanh.turboandroid.IME_COMMIT --es b64 ${shellQuoteSingle(b64)}${submit ? ' --ez submit true' : ''}`);
      } finally {
        try {
          await runInputCommand(`ime set ${shellQuoteSingle(previous)}`);
        } finally {
          await runInputCommand(`rm -f ${PREV_IME_FILE}`);
        }
      }
    }
    return {
      content: [{ type: 'text', text: `Đã nhập văn bản: ${text}` }],
      isError: false
    };
  }

  async function runInputCommand(command) {
    const result = await runner.hostShell(command);
    if (result.code !== 0 || /(?:Error:|Exception)/.test(result.stderr + result.stdout)) {
      throw new Error(`Lỗi nhập văn bản: ${result.stderr || result.stdout || result.code}`);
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
      return { content: [{ type: 'text', text: `Lỗi: trang cài đặt không hỗ trợ: "${page}". Có: ${Object.keys(SETTINGS_PAGES).join(', ')}.` }], isError: true };
    }
    let cmd = `am start -a ${action}`;
    if (page === 'app_details') {
      const pkg = String(args.package || '').trim();
      if (!/^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+$/.test(pkg)) {
        return { content: [{ type: 'text', text: 'Lỗi: app_details cần package hợp lệ.' }], isError: true };
      }
      cmd += ` -d package:${pkg}`;
    }
    const res = await runner.hostShell(cmd);
    const out = `${res.stdout || ''}${res.stderr || ''}`;
    if (res.code !== 0 || /Error|Exception/.test(out)) {
      return { content: [{ type: 'text', text: `Lỗi mở trang cài đặt ${page}: ${out.trim().slice(0, 300)}` }], isError: true };
    }
    return { content: [{ type: 'text', text: `Đã mở trang cài đặt: ${page}` }], isError: false };
  }

  async function openApp(args = {}) {
    const pkg = String(args.package || '').trim();
    if (!/^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+$/.test(pkg)) {
      return {
        content: [{ type: 'text', text: `Lỗi: Tên package không hợp lệ: "${pkg}".` }],
        isError: true
      };
    }
    const deniedPattern = isHardDeniedPackage(pkg);
    if (deniedPattern) {
      return {
        content: [
          {
            type: 'text',
            text: `Bị chặn bởi chính sách an toàn: không được phép mở ứng dụng tài chính/ngân hàng (${pkg}).`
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
            text: `Lỗi mở ứng dụng ${pkg}: ${(res.stderr || res.stdout).trim()}`
          }
        ],
        isError: true
      };
    }
    return {
      content: [{ type: 'text', text: `Đã mở ứng dụng ${pkg}` }],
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
        content: [{ type: 'text', text: `Lỗi liệt kê ứng dụng: ${res.stderr || res.stdout}` }],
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
          text: `Đã liệt kê ${pkgs.length} ứng dụng:\n${pkgs.join('\n')}`.trim()
        }
      ],
      isError: false
    };
  }

  async function currentApp() {
    const parsed = await getCurrentAppInfo();
    const detail = parsed.activity ? `${parsed.package}/${parsed.activity}` : parsed.package;
    return {
      content: [{ type: 'text', text: `Đã kiểm tra ứng dụng hiện tại: ${detail}` }],
      isError: false
    };
  }

  async function wait(args = {}) {
    const rawMs = Number(args.ms ?? 1000);
    if (!Number.isFinite(rawMs) || rawMs < 0) {
      return {
        content: [{ type: 'text', text: 'Lỗi: Thời gian wait (ms) không hợp lệ.' }],
        isError: true
      };
    }
    const ms = Math.min(5000, Math.round(rawMs));
    await runner.sleep(ms);
    return {
      content: [{ type: 'text', text: `Đã đợi ${ms}ms` }],
      isError: false
    };
  }

  async function rootShell(args = {}) {
    const command = String(args.command ?? '').trim();
    if (!command) {
      return {
        content: [{ type: 'text', text: 'Lỗi: Lệnh root_shell không được rỗng.' }],
        isError: true
      };
    }
    const denied = isHardDeniedCommand(command);
    if (denied) {
      return {
        content: [
          {
            type: 'text',
            text: `Bị chặn bởi chính sách an toàn (hard-deny: ${denied}).`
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
          text: `Đã chạy lệnh root (${command}) [exit=${res.code}]${combined ? `:\n${combined}` : ''}`
        }
      ],
      isError: res.code !== 0
    };
  }

  async function settingsPut(args = {}) {
    const namespace = String(args.namespace ?? '').trim().toLowerCase();
    const settingKey = String(args.key ?? '').trim();
    const value = String(args.value ?? '');

    if (!['system', 'secure', 'global'].includes(namespace)) {
      return {
        content: [
          {
            type: 'text',
            text: 'Lỗi: namespace phải là một trong: system, secure, global.'
          }
        ],
        isError: true
      };
    }
    if (!/^[a-zA-Z0-9_.-]+$/.test(settingKey)) {
      return {
        content: [{ type: 'text', text: `Lỗi: Tên khóa settings không hợp lệ: "${settingKey}".` }],
        isError: true
      };
    }
    const denied = isHardDeniedCommand(`${settingKey} ${value}`);
    if (denied) {
      return {
        content: [
          {
            type: 'text',
            text: `Bị chặn bởi chính sách an toàn (hard-deny: ${denied}).`
          }
        ],
        isError: true
      };
    }

    const cmd = `settings put ${namespace} ${settingKey} ${shellQuoteSingle(value)}`;
    const res = await runner.hostShell(cmd);
    if (res.code !== 0) {
      return {
        content: [
          {
            type: 'text',
            text: `Lỗi đặt cài đặt ${namespace} ${settingKey}: ${res.stderr || res.stdout}`
          }
        ],
        isError: true
      };
    }
    return {
      content: [
        {
          type: 'text',
          text: `Đã đặt cài đặt ${namespace} ${settingKey}=${value}`
        }
      ],
      isError: false
    };
  }

  async function executeTool(rawName, args = {}) {
    const name = normalizeToolName(rawName).replace(/^mcp__android__/, '');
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
        case 'root_shell':
          return await rootShell(args);
        case 'settings_put':
          return await settingsPut(args);
        default:
          return {
            content: [{ type: 'text', text: `Lỗi: Công cụ không tồn tại: ${rawName}` }],
            isError: true
          };
      }
    } catch (err) {
      return {
        content: [
          {
            type: 'text',
            text: `Lỗi khi thực thi ${name}: ${err?.message || String(err)}`
          }
        ],
        isError: true,
        ...(err?.code === 'POLICY_DENY' ? { decision: 'deny' } : {})
      };
    }
  }

  return {
    executeTool,
    captureScreenPng,
    uiTree,
    screenshot,
    tap,
    swipe,
    key,
    typeText,
    openApp,
    listApps,
    currentApp,
    wait,
    rootShell,
    settingsPut
  };
}

export async function executeAndroidTool(name, args = {}, runner = undefined) {
  const tools = createAndroidTools(runner);
  return tools.executeTool(name, args);
}
