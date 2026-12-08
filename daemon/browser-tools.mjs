// Browser control over the Chrome DevTools Protocol (CDP).
//
// Chrome and Brave on Android listen on an abstract unix socket
// (`@chrome_devtools_remote`) that only root, shell or the browser's own uid may
// use. The root daemon talks to it directly: no TCP port is opened, so other
// apps on the device cannot reach the browser through this bridge.
import crypto from 'node:crypto';
import { promises as fs } from 'node:fs';
import http from 'node:http';
import net from 'node:net';
import { isDenyZoneUrl, isLocalNetworkUrl, policyDenied } from './deny-zones.mjs';

const COMMAND_TIMEOUT_MS = 10000;
const LOAD_TIMEOUT_MS = 15000;
const MAX_WS_MESSAGE_BYTES = 32 * 1024 * 1024;
const DENY_URL_MESSAGE =
  'Từ chối: trang này thuộc vùng cấm (ngân hàng, ví điện tử, thanh toán). Người dùng tự thao tác.';
const LOCAL_URL_MESSAGE =
  'Từ chối: không mở địa chỉ nội bộ của máy (localhost, 127.x, ::1, 0.0.0.0, 169.254.x). Các dịch vụ cục bộ không có xác thực.';

export const BROWSER_TOOL_NAMES = [
  'browser_tabs',
  'browser_open',
  'browser_read',
  'browser_click',
  'browser_type',
  'browser_scroll',
  'browser_eval'
];

export function isBrowserTool(name) {
  return BROWSER_TOOL_NAMES.includes(String(name || '').replace(/^mcp__android__/, ''));
}

const TAB_ID = {
  type: 'string',
  description: 'Tab id from browser_tabs. Omit to use the tab currently shown.'
};

export const BROWSER_TOOL_DEFINITIONS = [
  {
    name: 'browser_tabs',
    description:
      'List open tabs of Chrome/Brave on this tablet (id, title, URL). The browser must be running: use open_app first if none is found. Prefer the browser_* tools over ui_tree/screenshot for web pages.',
    inputSchema: { type: 'object', properties: {}, additionalProperties: false }
  },
  {
    name: 'browser_open',
    description:
      'Navigate a tab to an http(s) URL and wait for it to load, or go back/forward/reload. Set newTab to open the URL in a new tab.',
    inputSchema: {
      type: 'object',
      properties: {
        url: { type: 'string', description: 'http(s) URL to open.' },
        action: { type: 'string', enum: ['back', 'forward', 'reload'], description: 'History action instead of a URL.' },
        newTab: { type: 'boolean', description: 'Open the URL in a new tab.' },
        tabId: TAB_ID
      },
      additionalProperties: false
    }
  },
  {
    name: 'browser_read',
    description:
      'Read a web page as text plus a numbered list of clickable/typeable elements. Use the numbers as ref in browser_click and browser_type. Refs are valid until the page changes; read again after navigation.',
    inputSchema: {
      type: 'object',
      properties: {
        tabId: TAB_ID,
        maxChars: { type: 'number', description: 'Maximum characters of page text (default 6000; 0 skips the text).' },
        maxElements: { type: 'number', description: 'Maximum listed elements (default 120; 0 skips the list).' }
      },
      additionalProperties: false
    }
  },
  {
    name: 'browser_click',
    description: 'Click an element on the page, chosen by ref (from browser_read), CSS selector, or visible text.',
    inputSchema: {
      type: 'object',
      properties: {
        ref: { type: 'number', description: 'Element number from browser_read.' },
        selector: { type: 'string', description: 'CSS selector.' },
        text: { type: 'string', description: 'Visible text of a link or button.' },
        tabId: TAB_ID
      },
      additionalProperties: false
    }
  },
  {
    name: 'browser_type',
    description:
      'Fill an input, textarea, select or editable element chosen by ref or CSS selector. Replaces the current value unless append is true. Set submit to press Enter / submit the form afterwards. Password fields are refused.',
    inputSchema: {
      type: 'object',
      properties: {
        ref: { type: 'number', description: 'Element number from browser_read.' },
        selector: { type: 'string', description: 'CSS selector.' },
        text: { type: 'string', description: 'Text to enter (for a select: the option label or value).' },
        append: { type: 'boolean', description: 'Keep the existing value and add to it.' },
        submit: { type: 'boolean', description: 'Submit after typing.' },
        tabId: TAB_ID
      },
      required: ['text'],
      additionalProperties: false
    }
  },
  {
    name: 'browser_scroll',
    description: 'Scroll the page: down or up by one screen, or to the top or bottom.',
    inputSchema: {
      type: 'object',
      properties: {
        direction: { type: 'string', enum: ['down', 'up', 'top', 'bottom'], description: 'Default down.' },
        tabId: TAB_ID
      },
      additionalProperties: false
    }
  },
  {
    name: 'browser_eval',
    description:
      'Run a JavaScript expression in the page and return its JSON value. Needs user approval; use only when the other browser tools cannot do the job.',
    inputSchema: {
      type: 'object',
      properties: {
        expression: { type: 'string', description: 'JavaScript expression; promises are awaited.' },
        tabId: TAB_ID
      },
      required: ['expression'],
      additionalProperties: false
    }
  }
];

/** Names of DevTools abstract sockets found in /proc/net/unix (WebViews excluded). */
export function parseDevtoolsSockets(procNetUnix) {
  const names = new Set();
  for (const line of String(procNetUnix || '').split('\n')) {
    const match = line.match(/@([A-Za-z0-9_.-]*devtools_remote(?:_\d+)?)\s*$/);
    if (match && !match[1].startsWith('webview_')) names.add(match[1]);
  }
  // The plain name belongs to the browser started first; keep it first.
  return [...names].sort((a, b) => a.length - b.length || a.localeCompare(b));
}

function withTimeout(promise, ms, message) {
  let timer;
  const timeout = new Promise((_, reject) => {
    timer = setTimeout(() => reject(new Error(message)), ms);
  });
  return Promise.race([promise, timeout]).finally(() => clearTimeout(timer));
}

/** Minimal WebSocket client (RFC 6455, text frames) over an already connected stream. */
export class CdpConnection {
  constructor(socket) {
    this.socket = socket;
    this.buffer = Buffer.alloc(0);
    this.fragments = [];
    this.fragmentBytes = 0;
    this.nextId = 1;
    this.pending = new Map();
    this.waiters = new Set();
    this.closed = false;
  }

  static open(socket, wsPath, timeoutMs = COMMAND_TIMEOUT_MS) {
    const conn = new CdpConnection(socket);
    const handshake = new Promise((resolve, reject) => {
      const key = crypto.randomBytes(16).toString('base64');
      let head = Buffer.alloc(0);
      const onData = (chunk) => {
        head = Buffer.concat([head, chunk]);
        const end = head.indexOf('\r\n\r\n');
        if (end < 0) {
          if (head.length > 16384) fail(new Error('Phản hồi bắt tay WebSocket quá dài'));
          return;
        }
        socket.off('data', onData);
        const statusLine = head.subarray(0, head.indexOf('\r\n')).toString('latin1');
        if (!/^HTTP\/1\.1 101\b/.test(statusLine)) {
          fail(new Error(`Trình duyệt từ chối kết nối DevTools: ${statusLine}`));
          return;
        }
        socket.on('data', (data) => conn.onData(data));
        const rest = head.subarray(end + 4);
        if (rest.length) conn.onData(rest);
        resolve(conn);
      };
      const fail = (err) => {
        conn.fail(err);
        reject(err);
      };
      socket.on('data', onData);
      socket.once('error', fail);
      socket.once('close', () => fail(new Error('Kết nối DevTools đã đóng')));
      socket.write(
        `GET ${wsPath} HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n` +
          `Sec-WebSocket-Key: ${key}\r\nSec-WebSocket-Version: 13\r\n\r\n`
      );
    });
    return withTimeout(handshake, timeoutMs, 'Quá thời gian chờ trình duyệt bắt tay DevTools').catch((err) => {
      conn.close();
      throw err;
    });
  }

  onData(chunk) {
    this.buffer = this.buffer.length ? Buffer.concat([this.buffer, chunk]) : chunk;
    for (;;) {
      if (this.buffer.length < 2) return;
      const first = this.buffer[0];
      const second = this.buffer[1];
      let length = second & 0x7f;
      let offset = 2;
      if (length === 126) {
        if (this.buffer.length < 4) return;
        length = this.buffer.readUInt16BE(2);
        offset = 4;
      } else if (length === 127) {
        if (this.buffer.length < 10) return;
        const big = this.buffer.readBigUInt64BE(2);
        if (big > BigInt(MAX_WS_MESSAGE_BYTES)) {
          this.fail(new Error('Tin DevTools quá lớn'));
          return;
        }
        length = Number(big);
        offset = 10;
      }
      const masked = (second & 0x80) !== 0;
      if (masked) offset += 4;
      if (this.buffer.length < offset + length) return;
      let payload = this.buffer.subarray(offset, offset + length);
      if (masked) {
        const mask = this.buffer.subarray(offset - 4, offset);
        payload = Buffer.from(payload);
        for (let i = 0; i < payload.length; i += 1) payload[i] ^= mask[i & 3];
      }
      this.buffer = this.buffer.subarray(offset + length);
      this.onFrame(first & 0x0f, (first & 0x80) !== 0, payload);
      if (this.closed) return;
    }
  }

  onFrame(opcode, fin, payload) {
    if (opcode === 0x8) {
      this.fail(new Error('Trình duyệt đã đóng kết nối DevTools'));
      return;
    }
    if (opcode === 0x9) {
      this.writeFrame(0xa, payload);
      return;
    }
    if (opcode === 0xa) return;
    this.fragments.push(payload);
    this.fragmentBytes += payload.length;
    if (this.fragmentBytes > MAX_WS_MESSAGE_BYTES) {
      this.fail(new Error('Tin DevTools quá lớn'));
      return;
    }
    if (!fin) return;
    const text = Buffer.concat(this.fragments).toString('utf8');
    this.fragments = [];
    this.fragmentBytes = 0;
    let message;
    try {
      message = JSON.parse(text);
    } catch {
      return;
    }
    if (message.id !== undefined) {
      const entry = this.pending.get(message.id);
      if (!entry) return;
      this.pending.delete(message.id);
      if (message.error) entry.reject(new Error(`${entry.method}: ${message.error.message || 'lỗi CDP'}`));
      else entry.resolve(message.result || {});
      return;
    }
    for (const waiter of [...this.waiters]) {
      if (waiter.method === message.method) {
        this.waiters.delete(waiter);
        waiter.resolve(message.params || {});
      }
    }
  }

  writeFrame(opcode, payload) {
    if (this.closed) return;
    const length = payload.length;
    let header;
    if (length < 126) {
      header = Buffer.from([0x80 | opcode, 0x80 | length]);
    } else if (length < 65536) {
      header = Buffer.alloc(4);
      header[0] = 0x80 | opcode;
      header[1] = 0x80 | 126;
      header.writeUInt16BE(length, 2);
    } else {
      header = Buffer.alloc(10);
      header[0] = 0x80 | opcode;
      header[1] = 0x80 | 127;
      header.writeBigUInt64BE(BigInt(length), 2);
    }
    const mask = crypto.randomBytes(4);
    const body = Buffer.from(payload);
    for (let i = 0; i < body.length; i += 1) body[i] ^= mask[i & 3];
    this.socket.write(Buffer.concat([header, mask, body]));
  }

  send(method, params = {}, timeoutMs = COMMAND_TIMEOUT_MS) {
    if (this.closed) return Promise.reject(new Error('Kết nối DevTools đã đóng'));
    const id = this.nextId;
    this.nextId += 1;
    const reply = new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject, method });
    });
    this.writeFrame(0x1, Buffer.from(JSON.stringify({ id, method, params }), 'utf8'));
    return withTimeout(reply, timeoutMs, `Trình duyệt không trả lời ${method} sau ${Math.round(timeoutMs / 1000)} giây`)
      .finally(() => this.pending.delete(id));
  }

  /** Resolves with the event params, or null when the event did not arrive in time. */
  waitFor(method, timeoutMs) {
    return new Promise((resolve) => {
      const waiter = { method, resolve };
      this.waiters.add(waiter);
      setTimeout(() => {
        if (this.waiters.delete(waiter)) resolve(null);
      }, timeoutMs);
    });
  }

  fail(err) {
    if (this.closed) return;
    this.closed = true;
    for (const entry of this.pending.values()) entry.reject(err);
    this.pending.clear();
    for (const waiter of this.waiters) waiter.resolve(null);
    this.waiters.clear();
    this.socket.destroy();
  }

  close() {
    this.fail(new Error('Kết nối DevTools đã đóng'));
  }
}

// ---- Scripts evaluated inside the page -------------------------------------------------------

const PAGE_HELPERS = `
  const label = (el) => {
    const raw = el.getAttribute('aria-label') || (el.tagName === 'SELECT' ? '' : (el.innerText || '').trim()) || el.getAttribute('placeholder') ||
      el.getAttribute('title') || (el.querySelector && el.querySelector('img[alt]') ? el.querySelector('img[alt]').alt : '') ||
      (el.tagName === 'INPUT' && /^(button|submit|reset)$/.test(el.type) ? el.value : '') || el.getAttribute('name') || '';
    return String(raw).replace(/\\s+/g, ' ').trim().slice(0, 80);
  };
  const visible = (el) => {
    const r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) return false;
    const s = getComputedStyle(el);
    return s.visibility !== 'hidden' && s.display !== 'none';
  };
  const kind = (el) => {
    const tag = el.tagName.toLowerCase();
    if (tag === 'a') return 'link';
    if (tag === 'input') return 'input ' + (el.type || 'text');
    if (tag === 'select' || tag === 'textarea' || tag === 'button') return tag;
    return el.getAttribute('role') || (el.isContentEditable ? 'editable' : tag);
  };
  const CLICKABLE = 'a[href],button,input,select,textarea,summary,[role=button],[role=link],[role=tab],[role=menuitem],' +
    '[role=checkbox],[role=radio],[role=switch],[role=combobox],[role=textbox],[role=option],[contenteditable=""],' +
    '[contenteditable=true],[onclick]';
  const find = (q) => {
    if (q.ref) {
      const el = (window.__turboRefs || [])[q.ref - 1];
      if (!el || !el.isConnected) return { error: 'ref ' + q.ref + ' không còn trên trang; gọi browser_read lại.' };
      return { el };
    }
    if (q.selector) {
      let el;
      try { el = document.querySelector(q.selector); } catch (e) { return { error: 'selector không hợp lệ: ' + q.selector }; }
      return el ? { el } : { error: 'không tìm thấy phần tử khớp selector ' + q.selector };
    }
    if (q.text) {
      const want = q.text.toLowerCase();
      let partial = null;
      for (const el of document.querySelectorAll(CLICKABLE)) {
        if (el.disabled || !visible(el)) continue;
        const have = label(el).toLowerCase();
        if (have === want) return { el };
        if (!partial && have.includes(want)) partial = el;
      }
      return partial ? { el: partial } : { error: 'không tìm thấy phần tử có chữ "' + q.text + '"' };
    }
    return { error: 'cần ref, selector hoặc text' };
  };
`;

function pageScript(body, args) {
  return `(() => { const args = ${JSON.stringify(args)}; ${PAGE_HELPERS} ${body} })()`;
}

const READ_BODY = `
  const out = { title: document.title, url: location.href, text: '', truncated: false, elements: [], more: 0 };
  if (args.maxChars > 0) {
    const text = (document.body ? document.body.innerText : '').replace(/[ \\t]+\\n/g, '\\n').replace(/\\n{3,}/g, '\\n\\n').trim();
    out.truncated = text.length > args.maxChars;
    out.text = text.slice(0, args.maxChars);
  }
  const refs = [];
  if (args.maxElements > 0) {
    for (const el of document.querySelectorAll(CLICKABLE)) {
      if (el.type === 'hidden' || el.disabled || !visible(el)) continue;
      if (refs.length >= args.maxElements) { out.more += 1; continue; }
      refs.push(el);
      const item = { ref: refs.length, kind: kind(el), label: label(el) };
      if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT') {
        if (el.type === 'password') item.value = el.value ? '(ẩn)' : '';
        else if (el.type === 'checkbox' || el.type === 'radio') item.value = el.checked ? 'đã chọn' : 'chưa chọn';
        else if (el.tagName === 'SELECT') item.value = el.selectedOptions[0] ? el.selectedOptions[0].text.trim().slice(0, 60) : '';
        else item.value = String(el.value || '').slice(0, 60);
      }
      out.elements.push(item);
    }
  }
  window.__turboRefs = refs;
  return out;
`;

const LOCATE_BODY = `
  const found = find(args);
  if (found.error) return { error: found.error };
  const el = found.el;
  el.scrollIntoView({ block: 'center', inline: 'center' });
  const r = el.getBoundingClientRect();
  window.__turboTarget = el;
  return { x: r.left + r.width / 2, y: r.top + r.height / 2, kind: kind(el), label: label(el),
    hidden: document.visibilityState !== 'visible' };
`;

const JS_CLICK_BODY = `
  const el = window.__turboTarget;
  if (!el || !el.isConnected) return { error: 'phần tử đã biến mất' };
  el.click();
  return {};
`;

const TYPE_BODY = `
  const found = find(args);
  if (found.error) return { error: found.error };
  const el = found.el;
  if (el.tagName === 'INPUT' && el.type === 'password') return { password: true };
  el.scrollIntoView({ block: 'center', inline: 'center' });
  el.focus();
  const fire = (name) => el.dispatchEvent(new Event(name, { bubbles: true }));
  if (el.tagName === 'SELECT') {
    const want = args.text.trim().toLowerCase();
    const option = [...el.options].find((o) => o.text.trim().toLowerCase() === want || o.value.toLowerCase() === want) ||
      [...el.options].find((o) => o.text.trim().toLowerCase().includes(want));
    if (!option) return { error: 'không có lựa chọn "' + args.text + '"' };
    el.value = option.value;
    fire('input'); fire('change');
  } else if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA') {
    if (el.readOnly) return { error: 'ô này chỉ đọc' };
    const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
    const setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
    setter.call(el, (args.append ? el.value : '') + args.text);
    fire('input'); fire('change');
  } else if (el.isContentEditable) {
    if (!args.append) document.execCommand('selectAll', false, null);
    document.execCommand('insertText', false, args.text);
  } else {
    return { error: 'phần tử ' + kind(el) + ' không nhập chữ được' };
  }
  window.__turboTarget = el;
  return { kind: kind(el), label: label(el), hasForm: Boolean(el.form), hidden: document.visibilityState !== 'visible' };
`;

const SUBMIT_FORM_BODY = `
  const el = window.__turboTarget;
  if (!el || !el.form) return { error: 'không có form để gửi' };
  if (el.form.requestSubmit) el.form.requestSubmit(); else el.form.submit();
  return {};
`;

const JS_ENTER_BODY = `
  const el = window.__turboTarget;
  if (!el || !el.isConnected) return { error: 'phần tử đã biến mất' };
  for (const name of ['keydown', 'keypress', 'keyup']) {
    el.dispatchEvent(new KeyboardEvent(name, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true }));
  }
  return {};
`;

const SCROLL_BODY = `
  const page = document.scrollingElement || document.documentElement;
  const step = Math.round(window.innerHeight * 0.85);
  if (args.direction === 'top') window.scrollTo(0, 0);
  else if (args.direction === 'bottom') window.scrollTo(0, page.scrollHeight);
  else window.scrollBy(0, args.direction === 'up' ? -step : step);
  return { y: Math.round(window.scrollY), height: page.scrollHeight, view: window.innerHeight };
`;

const INFO_SCRIPT = '({ title: document.title, url: location.href, hidden: document.visibilityState !== "visible" })';

// ---- Tools -----------------------------------------------------------------------------------

function text(message, isError = false) {
  return { content: [{ type: 'text', text: message }], isError };
}

function describe(found) {
  return `${found.kind}${found.label ? ` "${found.label}"` : ''}`;
}

export function createBrowserTools(options = {}) {
  const listSockets = options.listSockets ||
    (async () => parseDevtoolsSockets(await fs.readFile('/proc/net/unix', 'utf8')));
  const connect = options.connect || ((name) => net.connect({ path: `\0${name}` }));
  const commandTimeoutMs = options.commandTimeoutMs ?? COMMAND_TIMEOUT_MS;
  const loadTimeoutMs = options.loadTimeoutMs ?? LOAD_TIMEOUT_MS;
  const settleMs = options.settleMs ?? 400;

  function httpJson(socketName, requestPath, method = 'GET') {
    const request = new Promise((resolve, reject) => {
      // A one-off agent is the supported way to hand http a ready-made connection.
      const agent = new http.Agent({ keepAlive: false });
      agent.createConnection = () => connect(socketName);
      const req = http.request(
        { host: 'localhost', path: requestPath, method, agent },
        (res) => {
          const chunks = [];
          res.on('data', (chunk) => chunks.push(chunk));
          res.on('end', () => {
            const raw = Buffer.concat(chunks).toString('utf8');
            if (res.statusCode !== 200) {
              reject(new Error(`DevTools HTTP ${res.statusCode}: ${raw.slice(0, 120)}`));
              return;
            }
            try {
              resolve(JSON.parse(raw));
            } catch {
              reject(new Error('DevTools trả về dữ liệu không đọc được'));
            }
          });
          res.on('error', reject);
        }
      );
      req.on('error', reject);
      req.end();
    });
    return withTimeout(request, commandTimeoutMs, 'Trình duyệt không trả lời DevTools');
  }

  async function discover() {
    const browsers = [];
    let lastError = null;
    for (const socket of await listSockets()) {
      try {
        const version = await httpJson(socket, '/json/version');
        const targets = await httpJson(socket, '/json/list');
        browsers.push({
          socket,
          browser: String(version.Browser || 'Trình duyệt'),
          package: String(version['Android-Package'] || ''),
          browserWsPath: wsPath(version.webSocketDebuggerUrl, ''),
          tabs: (Array.isArray(targets) ? targets : [])
            .filter((target) => target.type === 'page')
            .map((target) => ({
              socket,
              id: String(target.id),
              title: String(target.title || ''),
              url: String(target.url || ''),
              wsPath: wsPath(target.webSocketDebuggerUrl, `/devtools/page/${target.id}`)
            }))
        });
      } catch (err) {
        lastError = err;
      }
    }
    return { browsers, lastError };
  }

  function wsPath(url, fallback) {
    try {
      return new URL(String(url)).pathname || fallback;
    } catch {
      return fallback;
    }
  }

  async function requireBrowsers() {
    const { browsers, lastError } = await discover();
    if (!browsers.length) {
      throw new Error(lastError
        ? `Không nối được DevTools của trình duyệt: ${lastError.message}`
        : 'Chưa thấy Chrome hoặc Brave đang chạy. Mở trình duyệt trước (open_app com.android.chrome hoặc com.brave.browser) rồi gọi lại.');
    }
    return browsers;
  }

  async function openTab(tab) {
    return CdpConnection.open(connect(tab.socket), tab.wsPath, commandTimeoutMs);
  }

  async function evaluate(conn, expression, timeoutMs = commandTimeoutMs) {
    const reply = await conn.send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true }, timeoutMs);
    if (reply.exceptionDetails) {
      const detail = reply.exceptionDetails.exception?.description || reply.exceptionDetails.text || 'lỗi JavaScript';
      throw new Error(String(detail).split('\n')[0]);
    }
    return reply.result?.value;
  }

  /** Runs fn(conn, tab) on the requested tab, or on the tab currently shown. */
  async function withTab(tabId, fn) {
    const tabs = (await requireBrowsers()).flatMap((browser) => browser.tabs);
    if (!tabs.length) throw new Error('Trình duyệt chưa mở tab nào. Dùng browser_open với newTab để mở trang.');
    let tab;
    if (tabId) {
      const wanted = String(tabId);
      const matches = tabs.filter((candidate) => candidate.id === wanted);
      const loose = matches.length ? matches : tabs.filter((candidate) => candidate.id.startsWith(wanted));
      if (loose.length !== 1) throw new Error(`Không thấy tab ${wanted}. Gọi browser_tabs để xem danh sách.`);
      [tab] = loose;
    } else {
      tab = await currentTab(tabs);
    }
    const conn = await openTab(tab);
    try {
      const info = await evaluate(conn, INFO_SCRIPT);
      assertAllowedUrl(info?.url || tab.url);
      return await fn(conn, tab);
    } finally {
      conn.close();
    }
  }

  // /json/list is ordered by last activity; confirm with the page's own visibility.
  async function currentTab(tabs) {
    for (const tab of tabs.slice(0, 6)) {
      let conn;
      try {
        conn = await openTab(tab);
        const info = await evaluate(conn, INFO_SCRIPT, 3000);
        if (info && !info.hidden) return tab;
      } catch {
        // A discarded tab does not answer; try the next one.
      } finally {
        conn?.close();
      }
    }
    return tabs[0];
  }

  // Applied to navigation targets, to the page a tool is about to act on, and to the page
  // reached after a click or submit (redirects can land in a deny zone or on a local service).
  function assertAllowedUrl(url) {
    if (isDenyZoneUrl(url)) throw policyDenied(DENY_URL_MESSAGE);
    if (isLocalNetworkUrl(url)) throw policyDenied(LOCAL_URL_MESSAGE);
  }

  /** Re-reads the tab's URL after an action that may navigate; throws if it is not allowed. */
  async function assertLandedAllowed(conn) {
    let info;
    try {
      info = await evaluate(conn, INFO_SCRIPT, 3000);
    } catch {
      return null; // Still navigating; the next tool call re-checks in withTab.
    }
    assertAllowedUrl(info?.url);
    return info;
  }

  async function pageInfo(conn) {
    const info = await evaluate(conn, INFO_SCRIPT);
    return `${info?.title || '(không tiêu đề)'} — ${info?.url || ''}`;
  }

  async function browserTabs() {
    const browsers = await requireBrowsers();
    const lines = [];
    for (const browser of browsers) {
      lines.push(`${browser.browser}${browser.package ? ` (${browser.package})` : ''}: ${browser.tabs.length} tab`);
      for (const tab of browser.tabs) {
        if (isDenyZoneUrl(tab.url)) lines.push(`  ${tab.id}  [vùng cấm: ngân hàng/thanh toán]`);
        else lines.push(`  ${tab.id}  ${tab.title || '(không tiêu đề)'} — ${tab.url}`);
      }
    }
    return text(lines.join('\n'));
  }

  async function browserOpen(args) {
    const action = args.action ? String(args.action) : '';
    if (action && !['back', 'forward', 'reload'].includes(action)) return text('Lỗi: action phải là back, forward hoặc reload.', true);
    let url = '';
    if (!action) {
      try {
        url = new URL(String(args.url || '')).href;
      } catch {
        return text('Lỗi: cần url đầy đủ (http:// hoặc https://) hoặc action.', true);
      }
      if (!/^https?:/.test(url)) return text('Lỗi: chỉ mở được địa chỉ http hoặc https.', true);
      assertAllowedUrl(url);
    }

    if (args.newTab && url) {
      const browsers = await requireBrowsers();
      const browser = browsers[0];
      let created = false;
      if (browser.browserWsPath) {
        let conn;
        try {
          conn = await CdpConnection.open(connect(browser.socket), browser.browserWsPath, commandTimeoutMs);
          await conn.send('Target.createTarget', { url });
          created = true;
        } catch {
          // Older builds only expose the HTTP endpoint.
        } finally {
          conn?.close();
        }
      }
      if (!created) await httpJson(browser.socket, `/json/new?${encodeURIComponent(url)}`, 'PUT');
      return text(`Đã mở tab mới: ${url}`);
    }

    return withTab(args.tabId, async (conn) => {
      await conn.send('Page.enable');
      const loaded = conn.waitFor('Page.loadEventFired', loadTimeoutMs);
      if (action === 'reload') {
        await conn.send('Page.reload');
      } else if (action) {
        const history = await conn.send('Page.getNavigationHistory');
        const entry = history.entries?.[history.currentIndex + (action === 'back' ? -1 : 1)];
        if (!entry) return text(action === 'back' ? 'Không còn trang trước.' : 'Không còn trang sau.', true);
        assertAllowedUrl(entry.url);
        await conn.send('Page.navigateToHistoryEntry', { entryId: entry.id });
      } else {
        const reply = await conn.send('Page.navigate', { url });
        if (reply.errorText) return text(`Không mở được ${url}: ${reply.errorText}`, true);
      }
      const done = await loaded;
      const info = await evaluate(conn, INFO_SCRIPT);
      assertAllowedUrl(info?.url);
      return text(`${done ? 'Đã tải' : 'Trang vẫn đang tải'}: ${info?.title || '(không tiêu đề)'} — ${info?.url || url}`);
    });
  }

  function clampCount(value, fallback, max) {
    const number = Number(value);
    if (!Number.isFinite(number)) return fallback;
    return Math.max(0, Math.min(max, Math.round(number)));
  }

  async function browserRead(args) {
    const maxChars = clampCount(args.maxChars, 6000, 60000);
    const maxElements = clampCount(args.maxElements, 120, 400);
    return withTab(args.tabId, async (conn) => {
      const page = await evaluate(conn, pageScript(READ_BODY, { maxChars, maxElements }));
      const lines = [`Trang: ${page.title || '(không tiêu đề)'}`, `URL: ${page.url}`];
      if (maxChars > 0) {
        lines.push('', page.text || '(trang không có chữ)');
        if (page.truncated) lines.push(`… (đã cắt ở ${maxChars} ký tự; tăng maxChars để đọc thêm)`);
      }
      if (maxElements > 0) {
        lines.push('', 'Phần tử bấm/nhập được:');
        if (!page.elements.length) lines.push('(không có)');
        for (const item of page.elements) {
          const value = item.value === undefined || item.value === '' ? '' : ` = "${item.value}"`;
          lines.push(`[${item.ref}] ${item.kind}${item.label ? ` "${item.label}"` : ''}${value}`);
        }
        if (page.more) lines.push(`… còn ${page.more} phần tử nữa (tăng maxElements)`);
      }
      return text(lines.join('\n'));
    });
  }

  function query(args) {
    const ref = Number(args.ref);
    return {
      ref: Number.isInteger(ref) && ref > 0 ? ref : 0,
      selector: typeof args.selector === 'string' ? args.selector : '',
      text: typeof args.text === 'string' ? args.text.trim() : ''
    };
  }

  function sleep(ms) {
    return new Promise((resolve) => setTimeout(resolve, ms));
  }

  async function browserClick(args) {
    const target = query(args);
    if (!target.ref && !target.selector && !target.text) return text('Lỗi: cần ref, selector hoặc text.', true);
    return withTab(args.tabId, async (conn) => {
      const found = await evaluate(conn, pageScript(LOCATE_BODY, target));
      if (found.error) return text(`Lỗi: ${found.error}`, true);
      let real = false;
      if (!found.hidden) {
        // Real input events behave like a finger; they need the tab on screen.
        try {
          const point = { x: found.x, y: found.y, button: 'left', clickCount: 1 };
          await conn.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...point }, 3000);
          await conn.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...point }, 3000);
          real = true;
        } catch {
          real = false;
        }
      }
      if (!real) {
        const clicked = await evaluate(conn, pageScript(JS_CLICK_BODY, {}));
        if (clicked?.error) return text(`Lỗi: ${clicked.error}`, true);
      }
      await sleep(settleMs);
      const info = await assertLandedAllowed(conn);
      const after = info
        ? ` Trang hiện tại: ${info?.title || '(không tiêu đề)'} — ${info?.url || ''}`
        : ' Trang đang chuyển; gọi browser_read để xem.';
      return text(`Đã bấm ${describe(found)}.${after}`);
    });
  }

  async function browserType(args) {
    const target = query({ ref: args.ref, selector: args.selector });
    if (!target.ref && !target.selector) return text('Lỗi: cần ref hoặc selector.', true);
    if (typeof args.text !== 'string') return text('Lỗi: thiếu text.', true);
    return withTab(args.tabId, async (conn) => {
      const typed = await evaluate(conn, pageScript(TYPE_BODY, { ...target, text: args.text, append: Boolean(args.append) }));
      if (typed.password) throw policyDenied('Từ chối: không nhập vào ô mật khẩu. Người dùng tự nhập.');
      if (typed.error) return text(`Lỗi: ${typed.error}`, true);
      let submitted = '';
      if (args.submit) {
        if (typed.hasForm) {
          const sent = await evaluate(conn, pageScript(SUBMIT_FORM_BODY, {}));
          if (sent?.error) return text(`Đã nhập nhưng chưa gửi được: ${sent.error}`, true);
        } else {
          let real = false;
          if (!typed.hidden) {
            try {
              const enter = { key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, nativeVirtualKeyCode: 13 };
              await conn.send('Input.dispatchKeyEvent', { type: 'keyDown', text: '\r', ...enter }, 3000);
              await conn.send('Input.dispatchKeyEvent', { type: 'keyUp', ...enter }, 3000);
              real = true;
            } catch {
              real = false;
            }
          }
          if (!real) await evaluate(conn, pageScript(JS_ENTER_BODY, {}));
        }
        await sleep(settleMs);
        await assertLandedAllowed(conn);
        submitted = ' rồi gửi';
      }
      return text(`Đã nhập vào ${describe(typed)}${submitted}.`);
    });
  }

  async function browserScroll(args) {
    const direction = ['down', 'up', 'top', 'bottom'].includes(args.direction) ? args.direction : 'down';
    return withTab(args.tabId, async (conn) => {
      const pos = await evaluate(conn, pageScript(SCROLL_BODY, { direction }));
      const atEnd = pos.y + pos.view >= pos.height - 2;
      return text(`Đã cuộn ${direction}: vị trí ${pos.y}/${Math.max(0, pos.height - pos.view)}${atEnd ? ' (cuối trang)' : ''}.`);
    });
  }

  async function browserEval(args) {
    const expression = String(args.expression || '');
    if (!expression.trim()) return text('Lỗi: thiếu expression.', true);
    return withTab(args.tabId, async (conn) => {
      const value = await evaluate(conn, expression, 30000);
      let out;
      try {
        out = value === undefined ? 'undefined' : JSON.stringify(value, null, 1);
      } catch {
        out = String(value);
      }
      if (out.length > 8000) out = `${out.slice(0, 8000)}… (đã cắt, tổng ${out.length} ký tự)`;
      return text(out);
    });
  }

  async function executeTool(rawName, args = {}) {
    const name = String(rawName || '').replace(/^mcp__android__/, '');
    const input = args && typeof args === 'object' ? args : {};
    try {
      switch (name) {
        case 'browser_tabs': return await browserTabs();
        case 'browser_open': return await browserOpen(input);
        case 'browser_read': return await browserRead(input);
        case 'browser_click': return await browserClick(input);
        case 'browser_type': return await browserType(input);
        case 'browser_scroll': return await browserScroll(input);
        case 'browser_eval': return await browserEval(input);
        default: return text(`Lỗi: Công cụ không tồn tại: ${rawName}`, true);
      }
    } catch (err) {
      return {
        ...text(`Lỗi khi thực thi ${name}: ${err?.message || String(err)}`, true),
        ...(err?.code === 'POLICY_DENY' ? { decision: 'deny' } : {})
      };
    }
  }

  /** What the Settings page shows: which browsers answer and how many tabs they have. */
  async function status() {
    try {
      const { browsers, lastError } = await discover();
      return {
        browsers: browsers.map((browser) => ({
          name: browser.browser,
          package: browser.package,
          tabs: browser.tabs.length
        })),
        error: !browsers.length && lastError ? lastError.message : null
      };
    } catch (err) {
      return { browsers: [], error: err?.message || String(err) };
    }
  }

  return { executeTool, status };
}
