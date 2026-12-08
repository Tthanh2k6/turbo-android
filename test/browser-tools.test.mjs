import assert from 'node:assert/strict';
import http from 'node:http';
import net from 'node:net';
import test from 'node:test';
import { createBrowserTools, parseDevtoolsSockets, isBrowserTool } from '../daemon/browser-tools.mjs';
import { isDenyZoneUrl, isLocalNetworkUrl } from '../daemon/deny-zones.mjs';
import { evaluatePolicy } from '../daemon/agent-policy.mjs';
import { handleMcpJsonRpc } from '../mcp/android-mcp.mjs';

// Fake browser: DevTools HTTP endpoints plus a WebSocket that answers CDP commands.
function fakeBrowser(tabs, onCommand) {
  const calls = [];
  const server = http.createServer((req, res) => {
    const send = (value) => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(value)); };
    if (req.url === '/json/version') return send({ Browser: 'Chrome/150.0', 'Android-Package': 'com.android.chrome', webSocketDebuggerUrl: 'ws://localhost/devtools/browser/b1' });
    if (req.url === '/json/list') return send(tabs.map((tab) => ({ ...tab, type: 'page', webSocketDebuggerUrl: `ws://localhost/devtools/page/${tab.id}` })));
    res.writeHead(404); res.end('{}');
  });
  server.on('upgrade', (req, socket) => {
    const tabId = req.url.split('/').pop();
    socket.write('HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n');
    let buffer = Buffer.alloc(0);
    const reply = (value, split = false) => {
      const payload = Buffer.from(JSON.stringify(value));
      const frame = (opcode, fin, body) => {
        let header;
        if (body.length < 126) header = Buffer.from([(fin ? 0x80 : 0) | opcode, body.length]);
        else if (body.length < 65536) { header = Buffer.alloc(4); header[0] = (fin ? 0x80 : 0) | opcode; header[1] = 126; header.writeUInt16BE(body.length, 2); }
        else { header = Buffer.alloc(10); header[0] = (fin ? 0x80 : 0) | opcode; header[1] = 127; header.writeBigUInt64BE(BigInt(body.length), 2); }
        socket.write(Buffer.concat([header, body]));
      };
      if (split && payload.length > 4) {
        frame(0x1, false, payload.subarray(0, 3));
        frame(0x0, true, payload.subarray(3));
      } else frame(0x1, true, payload);
    };
    socket.on('data', (chunk) => {
      buffer = Buffer.concat([buffer, chunk]);
      for (;;) {
        if (buffer.length < 2) return;
        let length = buffer[1] & 0x7f, offset = 2;
        if (length === 126) { if (buffer.length < 4) return; length = buffer.readUInt16BE(2); offset = 4; }
        else if (length === 127) { if (buffer.length < 10) return; length = Number(buffer.readBigUInt64BE(2)); offset = 10; }
        if (buffer.length < offset + 4 + length) return;
        const mask = buffer.subarray(offset, offset + 4);
        const body = Buffer.from(buffer.subarray(offset + 4, offset + 4 + length));
        for (let i = 0; i < body.length; i += 1) body[i] ^= mask[i & 3];
        buffer = buffer.subarray(offset + 4 + length);
        const message = JSON.parse(body.toString('utf8'));
        calls.push({ tabId, ...message });
        const out = onCommand(tabId, message) || {};
        if (out.event) reply({ method: out.event, params: {} });
        reply({ id: message.id, result: out.result || {} }, Boolean(out.split));
      }
    });
    socket.on('error', () => {});
    socket.on('end', () => socket.destroy());
  });
  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => {
      const { port } = server.address();
      resolve({
        calls,
        tools: createBrowserTools({
          listSockets: async () => ['chrome_devtools_remote'],
          connect: () => net.connect({ host: '127.0.0.1', port }),
          settleMs: 0, loadTimeoutMs: 500, commandTimeoutMs: 2000
        }),
        close: () => new Promise((done) => { server.closeAllConnections(); server.close(done); })
      });
    });
  });
}

const evalValue = (value) => ({ result: { result: { value } } });

test('parseDevtoolsSockets finds browsers and skips WebViews', () => {
  const proc = [
    'Num RefCount Protocol Flags Type St Inode Path',
    '0000: 00000002 00000000 00010000 0001 01 9409652 @chrome_devtools_remote',
    '0000: 00000002 00000000 00010000 0001 01 9409653 @chrome_devtools_remote',
    '0000: 00000002 00000000 00010000 0001 01 11 @webview_devtools_remote_4242',
    '0000: 00000002 00000000 00010000 0001 01 12 @chrome_devtools_remote_9911',
    '0000: 00000002 00000000 00010000 0001 01 13 /dev/socket/zygote'
  ].join('\n');
  assert.deepEqual(parseDevtoolsSockets(proc), ['chrome_devtools_remote', 'chrome_devtools_remote_9911']);
});

test('isDenyZoneUrl blocks bank and wallet hosts only', () => {
  assert.equal(isDenyZoneUrl('https://www.vietcombank.com.vn/login'), true);
  assert.equal(isDenyZoneUrl('https://momo.vn/'), true);
  assert.equal(isDenyZoneUrl('https://www.paypal.com/signin'), true);
  assert.equal(isDenyZoneUrl('https://www.momondo.com/'), false);
  assert.equal(isDenyZoneUrl('https://vnexpress.net/kinh-doanh/ngan-hang-bank'), false);
  assert.equal(isDenyZoneUrl('not a url'), false);
});

test('isDenyZoneUrl covers payment domains without bank words, by domain boundary', () => {
  for (const url of ['https://online.acb.com.vn/', 'https://myvib.vib.com.vn/', 'https://ebank.tpb.vn/',
    'https://checkout.stripe.com/pay/x', 'https://wise.com/login', 'https://pay.google.com/', 'https://www.binance.com/']) {
    assert.equal(isDenyZoneUrl(url), true, url);
  }
  for (const url of ['https://tacb.com.vn/', 'https://notwise.com/', 'https://stripe.com.example.org/', 'https://google.com/']) {
    assert.equal(isDenyZoneUrl(url), false, url);
  }
});

test('isLocalNetworkUrl blocks loopback, unspecified and link-local in every spelling', () => {
  for (const url of ['http://127.0.0.1:4096/', 'http://localhost:8765/api', 'http://app.localhost/', 'http://[::1]:4096/',
    'http://0.0.0.0:4096/', 'http://169.254.169.254/latest/meta-data/', 'http://2130706433/', 'http://0x7f.1/',
    'http://127.1/', 'http://[::ffff:127.0.0.1]/', 'http://[::ffff:169.254.1.1]/', 'http://[fe80::1]/', 'http://[::]/', 'http://localhost./']) {
    assert.equal(isLocalNetworkUrl(url), true, url);
  }
  for (const url of ['https://example.com/', 'http://10.0.0.5/', 'http://128.0.0.1/', 'http://[2001:db8::1]/', 'not a url']) {
    assert.equal(isLocalNetworkUrl(url), false, url);
  }
  const run = (url) => evaluatePolicy('mcp__android__browser_open', { url }, { mode: 'bypass' }).decision;
  assert.equal(run('http://127.0.0.1:4096/session'), 'deny');
  assert.equal(run('http://[::1]/'), 'deny');
  assert.equal(run('https://example.com/'), 'allow');
});

test('browser_open refuses local targets and a load that redirects to one', async () => {
  let landed = 'https://example.org/';
  const browser = await fakeBrowser([{ id: 'A1', title: 'T', url: 'https://example.com/' }], (tabId, message) => {
    if (message.method === 'Page.navigate') return { event: 'Page.loadEventFired', result: { frameId: 'f' } };
    if (message.method === 'Runtime.evaluate') return evalValue({ title: 'X', url: landed, hidden: false });
    return {};
  });
  try {
    for (const url of ['http://127.0.0.1:4096/', 'http://localhost:8765/', 'http://[::1]/', 'http://169.254.169.254/']) {
      const out = await browser.tools.executeTool('browser_open', { url });
      assert.equal(out.decision, 'deny', url);
      assert.equal(out.isError, true);
    }
    assert.ok(!browser.calls.some((call) => call.method === 'Page.navigate'), 'local URL never reaches the browser');
    const ok = await browser.tools.executeTool('browser_open', { url: 'https://example.org/redirect' });
    assert.equal(ok.isError, false, ok.content[0].text);
  } finally { await browser.close(); }

  // The page is allowed before navigation; the load ends on a local service.
  let navigated = false;
  const redirecting = await fakeBrowser([{ id: 'A1', title: 'T', url: 'https://example.com/' }], (tabId, message) => {
    if (message.method === 'Page.navigate') { navigated = true; return { event: 'Page.loadEventFired', result: { frameId: 'f' } }; }
    if (message.method === 'Runtime.evaluate') {
      return evalValue({ title: 'opencode', url: navigated ? 'http://127.0.0.1:4096/' : 'https://example.com/', hidden: false });
    }
    return {};
  });
  try {
    const out = await redirecting.tools.executeTool('browser_open', { tabId: 'A1', url: 'https://example.org/redirect' });
    assert.equal(out.decision, 'deny');
    assert.doesNotMatch(out.content[0].text, /opencode/);
  } finally { await redirecting.close(); }
});

test('browser_click refuses a page reached by redirect into a deny zone or local service', async () => {
  for (const landing of ['https://online.acb.com.vn/login', 'https://www.vietcombank.com.vn/', 'http://127.0.0.1:4096/']) {
    let clicked = false;
    const browser = await fakeBrowser([{ id: 'A1', title: 'T', url: 'https://example.com/' }], (tabId, message) => {
      if (message.method === 'Input.dispatchMouseEvent') { clicked = true; return {}; }
      if (message.method !== 'Runtime.evaluate') return {};
      if (message.params.expression.includes('window.__turboTarget = el')) return evalValue({ x: 1, y: 1, kind: 'link', label: 'Pay', hidden: false });
      return evalValue({ title: 'Đăng nhập', url: clicked ? landing : 'https://example.com/', hidden: false });
    });
    try {
      const out = await browser.tools.executeTool('browser_click', { tabId: 'A1', ref: 1 });
      assert.ok(clicked, 'the click itself was sent');
      assert.equal(out.decision, 'deny', landing);
      assert.doesNotMatch(out.content[0].text, /Đăng nhập/);
    } finally { await browser.close(); }
  }
});

test('policy: read tools allowed, actions follow the mode, eval asks, bank URLs denied', () => {
  const run = (tool, args, mode) => evaluatePolicy(`mcp__android__${tool}`, args, { mode }).decision;
  assert.equal(run('browser_read', {}, 'plan'), 'allow');
  assert.equal(run('browser_tabs', {}, 'manual'), 'allow');
  assert.equal(run('browser_click', { ref: 1 }, 'auto'), 'allow');
  assert.equal(run('browser_click', { ref: 1 }, 'manual'), 'ask');
  assert.equal(run('browser_type', { ref: 1, text: 'a' }, 'plan'), 'deny');
  assert.equal(run('browser_eval', { expression: '1' }, 'auto'), 'ask');
  assert.equal(run('browser_eval', { expression: '1' }, 'bypass'), 'allow');
  assert.equal(run('browser_eval', { expression: '1' }, 'plan'), 'deny');
  assert.equal(run('browser_open', { url: 'https://techcombank.com' }, 'bypass'), 'deny');
  assert.equal(isBrowserTool('mcp__android__browser_read'), true);
  assert.equal(isBrowserTool('tap'), false);
});

test('browser_tabs lists tabs and hides deny-zone ones', async () => {
  const browser = await fakeBrowser([
    { id: 'A1', title: 'Tin tức', url: 'https://example.com/' },
    { id: 'B2', title: 'Số dư tài khoản', url: 'https://ebank.example-bank.vn/' }
  ], () => ({}));
  try {
    const out = await browser.tools.executeTool('browser_tabs', {});
    assert.equal(out.isError, false);
    const body = out.content[0].text;
    assert.match(body, /Chrome\/150\.0 \(com\.android\.chrome\): 2 tab/);
    assert.match(body, /A1 {2}Tin tức — https:\/\/example\.com\//);
    assert.match(body, /B2 {2}\[vùng cấm/);
    assert.doesNotMatch(body, /Số dư/);
    assert.deepEqual(await browser.tools.status(), {
      browsers: [{ name: 'Chrome/150.0', package: 'com.android.chrome', tabs: 2 }], error: null
    });
  } finally { await browser.close(); }
});

test('browser_read formats text and refs; handles fragmented and large frames', async () => {
  const longText = 'x'.repeat(70000);
  const browser = await fakeBrowser([{ id: 'A1', title: 'T', url: 'https://example.com/' }], (tabId, message) => {
    if (message.method !== 'Runtime.evaluate') return {};
    if (message.params.expression.includes('__turboRefs = refs')) {
      return { split: true, ...evalValue({ title: 'Trang thử', url: 'https://example.com/', text: longText, truncated: true,
        elements: [{ ref: 1, kind: 'link', label: 'Trang chủ' }, { ref: 2, kind: 'input text', label: 'Tìm', value: 'abc' }], more: 3 }) };
    }
    return evalValue({ title: 'Trang thử', url: 'https://example.com/', hidden: false });
  });
  try {
    const out = await browser.tools.executeTool('mcp__android__browser_read', { maxChars: 60000 });
    assert.equal(out.isError, false);
    const body = out.content[0].text;
    assert.match(body, /^Trang: Trang thử\nURL: https:\/\/example\.com\//);
    assert.ok(body.includes(longText));
    assert.match(body, /\[1\] link "Trang chủ"\n\[2\] input text "Tìm" = "abc"\n… còn 3 phần tử nữa/);
  } finally { await browser.close(); }
});

test('tools refuse a tab that is on a deny-zone page', async () => {
  const browser = await fakeBrowser([{ id: 'A1', title: 'T', url: 'https://example.com/' }], () =>
    evalValue({ title: 'Bank', url: 'https://vcb.com.vn/', hidden: false }));
  try {
    const out = await browser.tools.executeTool('browser_read', {});
    assert.equal(out.isError, true);
    assert.equal(out.decision, 'deny');
    assert.match(out.content[0].text, /vùng cấm/);
  } finally { await browser.close(); }
});

test('browser_click sends real input when visible and falls back to el.click() when hidden', async () => {
  for (const hidden of [false, true]) {
    const browser = await fakeBrowser([{ id: 'A1', title: 'T', url: 'https://example.com/' }], (tabId, message) => {
      if (message.method !== 'Runtime.evaluate') return {};
      if (message.params.expression.includes('window.__turboTarget = el')) return evalValue({ x: 10, y: 20, kind: 'button', label: 'Gửi', hidden });
      if (message.params.expression.includes('el.click()')) return evalValue({});
      return evalValue({ title: 'Sau', url: 'https://example.com/done', hidden });
    });
    try {
      const out = await browser.tools.executeTool('browser_click', { tabId: 'A1', ref: 1 });
      assert.equal(out.isError, false, out.content[0].text);
      assert.match(out.content[0].text, /Đã bấm button "Gửi"\. Trang hiện tại: Sau — https:\/\/example\.com\/done/);
      const mouse = browser.calls.filter((call) => call.method === 'Input.dispatchMouseEvent').map((call) => call.params.type);
      const jsClick = browser.calls.some((call) => call.method === 'Runtime.evaluate' && call.params.expression.includes('el.click()'));
      assert.deepEqual(mouse, hidden ? [] : ['mousePressed', 'mouseReleased']);
      assert.equal(jsClick, hidden);
    } finally { await browser.close(); }
  }
});

test('browser_type refuses password fields and submits forms', async () => {
  let password = true;
  const browser = await fakeBrowser([{ id: 'A1', title: 'T', url: 'https://example.com/' }], (tabId, message) => {
    if (message.method !== 'Runtime.evaluate') return {};
    if (message.params.expression.includes('requestSubmit')) return evalValue({});
    if (message.params.expression.includes('HTMLTextAreaElement')) {
      return evalValue(password ? { password: true } : { kind: 'input text', label: 'Tìm', hasForm: true, hidden: false });
    }
    return evalValue({ title: 'T', url: 'https://example.com/', hidden: false });
  });
  try {
    const denied = await browser.tools.executeTool('browser_type', { ref: 1, text: 'bí mật' });
    assert.equal(denied.decision, 'deny');
    password = false;
    const ok = await browser.tools.executeTool('browser_type', { ref: 1, text: 'xin chào', submit: true });
    assert.equal(ok.isError, false, ok.content[0].text);
    assert.equal(ok.content[0].text, 'Đã nhập vào input text "Tìm" rồi gửi.');
    assert.ok(browser.calls.some((call) => call.params?.expression?.includes('"text":"xin chào"')));
  } finally { await browser.close(); }
});

test('browser_open validates URLs, waits for load, reports no browser', async () => {
  const browser = await fakeBrowser([{ id: 'A1', title: 'T', url: 'https://example.com/' }], (tabId, message) => {
    if (message.method === 'Page.navigate') return { event: 'Page.loadEventFired', result: { frameId: 'f' } };
    if (message.method === 'Runtime.evaluate') return evalValue({ title: 'Mới', url: 'https://example.org/', hidden: false });
    return {};
  });
  try {
    assert.equal((await browser.tools.executeTool('browser_open', { url: 'file:///etc/passwd' })).isError, true);
    assert.equal((await browser.tools.executeTool('browser_open', { url: 'https://bidv.com.vn' })).decision, 'deny');
    const out = await browser.tools.executeTool('browser_open', { url: 'https://example.org' });
    assert.equal(out.content[0].text, 'Đã tải: Mới — https://example.org/');
    const created = await browser.tools.executeTool('browser_open', { url: 'https://example.org', newTab: true });
    assert.equal(created.content[0].text, 'Đã mở tab mới: https://example.org/');
    assert.ok(browser.calls.some((call) => call.tabId === 'b1' && call.method === 'Target.createTarget'));
  } finally { await browser.close(); }
  const none = createBrowserTools({ listSockets: async () => [] });
  const out = await none.executeTool('browser_tabs', {});
  assert.equal(out.isError, true);
  assert.match(out.content[0].text, /Chưa thấy Chrome hoặc Brave/);
  assert.deepEqual(await none.status(), { browsers: [], error: null });
});

test('MCP tools/list adds browser tools only when the daemon says they are on', async () => {
  const list = async (reply) => (await handleMcpJsonRpc({ jsonrpc: '2.0', id: 1, method: 'tools/list' },
    { callDaemonTool: async () => reply })).result.tools.map((tool) => tool.name);
  const off = await list({ content: [{ type: 'text', text: '{"browser":false}' }] });
  const on = await list({ content: [{ type: 'text', text: '{"browser":true}' }] });
  const broken = await list({ content: [{ type: 'text', text: 'Lỗi' }], isError: true });
  assert.equal(off.includes('browser_read'), false);
  assert.equal(broken.includes('browser_read'), false);
  assert.equal(on.length, off.length + 7);
  assert.ok(on.includes('browser_read') && on.includes('ui_tree'));
});
