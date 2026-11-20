import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import http from 'node:http';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { PassThrough } from 'node:stream';
import test from 'node:test';
import {
  DEFAULT_CDP_PORT,
  FORBIDDEN_CDP_PORTS,
  createCdpBridge,
  discoverBrowsers,
  parseProcNetUnix,
  rewriteDebuggerUrl,
  validateCdpPort
} from '../daemon/cdp-bridge.mjs';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import { userFileOperation } from '../daemon/user-files.mjs';

const WS_GUID = '258EAFA5-E914-47DA-95CA-C5AB0DC85B11';
const tick = (ms = 10) => new Promise((resolve) => setTimeout(resolve, ms));

function makeWsFrame(text, { mask = false } = {}) {
  const data = Buffer.from(text, 'utf8');
  const header = Buffer.from([0x81, (mask ? 0x80 : 0x00) | data.length]);
  if (!mask) return Buffer.concat([header, data]);
  const key = crypto.randomBytes(4);
  const masked = Buffer.allocUnsafe(data.length);
  for (let i = 0; i < data.length; i++) masked[i] = data[i] ^ key[i & 3];
  return Buffer.concat([header, key, masked]);
}

function decodeWsFrame(buf) {
  if (!buf || buf.length < 2) return null;
  const masked = (buf[1] & 0x80) !== 0;
  let len = buf[1] & 0x7f;
  let offset = 2;
  if (len === 126) {
    len = buf.readUInt16BE(2);
    offset = 4;
  }
  const maskKey = masked ? buf.subarray(offset, offset + 4) : null;
  if (masked) offset += 4;
  const payload = Buffer.from(buf.subarray(offset, offset + len));
  if (maskKey) {
    for (let i = 0; i < payload.length; i++) payload[i] ^= maskKey[i & 3];
  }
  return payload.toString('utf8');
}

async function createMockUpstreamCdpServer(t) {
  const requests = [];
  const wsUpgrades = [];
  const upgradeSockets = new Set();
  const server = http.createServer((req, res) => {
    requests.push({ method: req.method, url: req.url, headers: req.headers });
    if (req.url === '/json/version') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({
        Browser: 'Brave/130.0.0.0',
        'Protocol-Version': '1.3',
        webSocketDebuggerUrl: 'ws://localhost/devtools/browser/br-123'
      }));
      return;
    }
    if (req.url === '/json/list' || req.url === '/json') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify([
        {
          id: 'page-1',
          type: 'page',
          title: 'Example',
          url: 'https://example.test/',
          webSocketDebuggerUrl: 'ws://localhost/devtools/page/page-1'
        }
      ]));
      return;
    }
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ ok: true, path: req.url }));
  });

  server.on('upgrade', (req, socket) => {
    upgradeSockets.add(socket);
    socket.once('close', () => upgradeSockets.delete(socket));
    socket.on('end', () => socket.end());
    socket.on('error', () => {});
    wsUpgrades.push({ url: req.url, headers: req.headers });
    const key = req.headers['sec-websocket-key'];
    const accept = crypto.createHash('sha1').update(key + WS_GUID).digest('base64');
    socket.write(
      `HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`
    );
    socket.on('data', (chunk) => {
      const msg = decodeWsFrame(chunk);
      if (!msg) return;
      const parsed = JSON.parse(msg);
      socket.write(makeWsFrame(JSON.stringify({ id: parsed.id, result: { echoMethod: parsed.method, params: parsed.params } })));
    });
  });

  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const port = server.address().port;
  t.after(async () => {
    for (const s of upgradeSockets) {
      try { s.destroy(); } catch {}
    }
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
  });
  return { port, requests, wsUpgrades };
}

function fakeChild(command, args, opts) {
  const child = new EventEmitter();
  Object.assign(child, {
    command,
    args,
    opts,
    stdin: new PassThrough(),
    stdout: new PassThrough(),
    stderr: new PassThrough(),
    exitCode: null,
    killed: false,
    sent: [],
    close(code = 0) {
      if (this.exitCode !== null) return;
      this.exitCode = code;
      this.emit('close', code);
    },
    kill(sig = 'SIGINT') {
      this.signal = sig;
      this.killed = true;
      this.close(0);
    },
    receive(obj) {
      this.stdout.write(`${JSON.stringify(obj)}\n`);
    }
  });
  let buf = '';
  child.stdin.on('data', (chunk) => {
    buf += chunk.toString('utf8');
    while (buf.includes('\n')) {
      const idx = buf.indexOf('\n');
      const line = buf.slice(0, idx);
      buf = buf.slice(idx + 1);
      try { child.sent.push(JSON.parse(line)); } catch {}
    }
  });
  return child;
}

test('default cdpPort is 9333 and forbidden ports 8765/9222/9224 are rejected everywhere', async () => {
  assert.equal(DEFAULT_CDP_PORT, 9333);
  for (const badPort of [8765, 9222, 9224]) {
    assert.ok(FORBIDDEN_CDP_PORTS.has(badPort));
    assert.throws(() => validateCdpPort(badPort), /forbidden/i);
    assert.throws(() => createCdpBridge({ cdpPort: badPort }), /forbidden/i);
  }
  assert.equal(validateCdpPort(9333), 9333);
});

test('discoverBrowsers parses /proc/1/net/unix and /proc/<pid>/cmdline for Chrome, Brave and WebView', async () => {
  const unixText = [
    'Num       RefCount Protocol Flags    Type St Inode Path',
    '00000000: 00000002 00000000 00010000 0001 01 1001 @brave_devtools_remote',
    '00000000: 00000002 00000000 00010000 0001 01 1002 @chrome_devtools_remote_222',
    '00000000: 00000002 00000000 00010000 0001 01 1003 @webview_devtools_remote_333',
    '00000000: 00000002 00000000 00010000 0001 01 1004 @webview_devtools_remote_444',
    '00000000: 00000002 00000000 00010000 0001 01 1005 @unrelated_socket'
  ].join('\n');

  const files = {
    '/proc/1/net/unix': unixText,
    '/proc/111/cmdline': 'com.brave.browser\0',
    '/proc/222/cmdline': 'com.android.chrome\0',
    '/proc/333/cmdline': 'com.example.shop:webview\0',
    '/proc/444/cmdline': 'com.vcb.mobile\0'
  };

  assert.equal(parseProcNetUnix(unixText).length, 4);

  const list = await discoverBrowsers({
    procRoot: '/proc',
    listProcPids: async () => ['111', '222', '333', '444'],
    readProcFile: async (p) => {
      if (!Object.hasOwn(files, p)) throw Object.assign(new Error('ENOENT'), { code: 'ENOENT' });
      return files[p];
    }
  });

  assert.deepEqual(list, [
    { pid: 111, pkg: 'com.brave.browser', socket: '@brave_devtools_remote' },
    { pid: 222, pkg: 'com.android.chrome', socket: '@chrome_devtools_remote_222' },
    { pid: 333, pkg: 'com.example.shop', socket: '@webview_devtools_remote_333' },
    { pid: 444, pkg: 'com.vcb.mobile', socket: '@webview_devtools_remote_444' }
  ]);
});

test('CDP bridge enforces deny-zones (banking, VNeID, KernelSU, password managers), fresh 32-hex token, auth, JSON rewrite and WS duplex forwarding', async (t) => {
  const upstream = await createMockUpstreamCdpServer(t);
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-cdp-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));

  let browsers = [
    { pid: 444, pkg: 'com.vcb.mobile', socket: '@webview_devtools_remote_444' },
    { pid: 555, pkg: 'vn.gov.eid', socket: '@webview_devtools_remote_555' },
    { pid: 666, pkg: 'com.x8bit.bitwarden', socket: '@webview_devtools_remote_666' },
    { pid: 777, pkg: 'me.weishu.kernelsu', socket: '@webview_devtools_remote_777' },
    { pid: 111, pkg: 'com.brave.browser', socket: '@brave_devtools_remote' }
  ];

  const daemon = createDaemon({
    token: 'app-secret',
    home: dir,
    sessionsDir: path.join(dir, 'sessions'),
    auditPath: path.join(dir, 'audit.jsonl'),
    mcpConfigPath: path.join(dir, 'builtin.json'),
    cdpPort: 0,
    discoverBrowsers: async () => browsers,
    connectUpstream: () => net.connect({ host: '127.0.0.1', port: upstream.port }),
    agents: ['claude', 'codex', 'agy', 'opencode'].map((id) => ({ id, available: true })),
    isAgentLoggedIn: () => true,
    userFiles: userFileOperation
  });

  const server = http.createServer(daemon.handleRequest);
  server.on('upgrade', daemon.handleUpgrade);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  t.after(async () => {
    daemon.shutdown();
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
  });

  async function api(route, method = 'GET', body, token = 'app-secret') {
    const res = await fetch(baseUrl + route, {
      method,
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      ...(body !== undefined ? { body: JSON.stringify(body) } : {})
    });
    return { status: res.status, body: await res.json() };
  }

  // Status before start excludes deny-zone browsers
  const st0 = await api('/api/browser/status');
  assert.equal(st0.status, 200);
  assert.equal(st0.body.enabled, false);
  assert.equal(st0.body.running, false);
  assert.equal(st0.body.mcpServerName, 'turbo-browser');
  assert.deepEqual(st0.body.browsers, [
    { pid: 111, pkg: 'com.brave.browser', socket: '@brave_devtools_remote' }
  ]);

  // Refuse explicit attach to deny-zone packages/sockets
  for (const target of [
    { pkg: 'com.vcb.mobile' },
    { socket: '@webview_devtools_remote_555' },
    { socket: '@webview_devtools_remote_666' },
    { pkg: 'me.weishu.kernelsu' },
    { pkg: 'com.agilebits.onepassword' }
  ]) {
    const denied = await api('/api/browser/start', 'POST', target);
    assert.equal(denied.status, 403);
  }

  // Reject forbidden ports via settings & browser/start
  for (const badPort of [8765, 9222, 9224]) {
    assert.equal((await api('/api/settings', 'PATCH', { cdpPort: badPort })).status, 400);
    assert.equal((await api('/api/browser/start', 'POST', { port: badPort })).status, 400);
  }

  // Start bridge: auto-selects safe Brave socket
  const started = await api('/api/browser/start', 'POST', {});
  assert.equal(started.status, 200);
  assert.equal(started.body.running, true);
  assert.equal(started.body.selectedSocket, '@brave_devtools_remote');
  const bridgePort = started.body.port;
  assert.ok(bridgePort > 0);
  const cdpToken = daemon.cdpBridge.token;
  assert.match(cdpToken, /^[0-9a-f]{32}$/);

  // Preview proxy must block active cdpPort
  const previewBlocked = await api(`/api/preview/${bridgePort}/json/version`);
  assert.equal(previewBlocked.status, 403);

  // Missing or invalid token on bridge returns 401/403 and writes audit event
  const noAuth = await fetch(`http://127.0.0.1:${bridgePort}/json/version`);
  assert.equal(noAuth.status, 401);
  const badAuth = await fetch(`http://127.0.0.1:${bridgePort}/json/version?token=wrong`);
  assert.equal(badAuth.status, 403);
  const evilOrigin = await fetch(`http://127.0.0.1:${bridgePort}/json/version?token=${cdpToken}`, {
    headers: { Origin: 'https://evil.example' }
  });
  assert.equal(evilOrigin.status, 403);

  // Valid token via ?token= rewrites webSocketDebuggerUrl
  const verRes = await fetch(`http://127.0.0.1:${bridgePort}/json/version?token=${cdpToken}`);
  assert.equal(verRes.status, 200);
  const verJson = await verRes.json();
  assert.equal(
    verJson.webSocketDebuggerUrl,
    `ws://127.0.0.1:${bridgePort}/devtools/browser/br-123?token=${cdpToken}`
  );
  assert.equal(upstream.requests.at(-1).url, '/json/version');
  assert.equal(upstream.requests.at(-1).headers.host, 'localhost');

  // Valid token via Authorization: Bearer also works for /json/list
  const listRes = await fetch(`http://127.0.0.1:${bridgePort}/json/list`, {
    headers: { Authorization: `Bearer ${cdpToken}` }
  });
  assert.equal(listRes.status, 200);
  const listJson = await listRes.json();
  assert.equal(
    listJson[0].webSocketDebuggerUrl,
    `ws://127.0.0.1:${bridgePort}/devtools/page/page-1?token=${cdpToken}`
  );

  // WebSocket upgrade rejects missing/invalid token
  await new Promise((resolve) => {
    const req = http.request({
      host: '127.0.0.1',
      port: bridgePort,
      path: '/devtools/browser/br-123',
      headers: { Connection: 'Upgrade', Upgrade: 'websocket', 'Sec-WebSocket-Key': 'dGhlIHNhbXBsZSBub25jZQ==', 'Sec-WebSocket-Version': '13' }
    });
    req.on('response', (res) => {
      assert.equal(res.statusCode, 401);
      res.resume();
      resolve();
    });
    req.end();
  });

  // WebSocket upgrade with valid token forwards CDP frames bidirectionally
  await new Promise((resolve, reject) => {
    const req = http.request({
      host: '127.0.0.1',
      port: bridgePort,
      path: `/devtools/browser/br-123?token=${cdpToken}`,
      headers: {
        Connection: 'Upgrade',
        Upgrade: 'websocket',
        'Sec-WebSocket-Key': crypto.randomBytes(16).toString('base64'),
        'Sec-WebSocket-Version': '13'
      }
    });
    req.on('upgrade', (res, sock) => {
      assert.equal(res.statusCode, 101);
      sock.write(makeWsFrame(JSON.stringify({ id: 7, method: 'Browser.getVersion', params: { x: 1 } }), { mask: true }));
      sock.once('data', (chunk) => {
        const reply = JSON.parse(decodeWsFrame(chunk));
        assert.deepEqual(reply, { id: 7, result: { echoMethod: 'Browser.getVersion', params: { x: 1 } } });
        sock.destroy();
        resolve();
      });
    });
    req.on('error', reject);
    req.end();
  });
  assert.equal(upstream.wsUpgrades.at(-1).url, '/devtools/browser/br-123');
  assert.equal(upstream.wsUpgrades.at(-1).headers.origin, undefined);

  // Stop clears cdpToken
  const stopped = await api('/api/browser/stop', 'POST', {});
  assert.equal(stopped.status, 200);
  assert.equal(stopped.body.running, false);
  assert.equal(stopped.body.selectedSocket, null);
  assert.equal(daemon.cdpBridge.token, null);

  // When only deny-zone browser exists, auto-start refuses with 403
  browsers = [{ pid: 444, pkg: 'com.vcb.mobile', socket: '@webview_devtools_remote_444' }];
  const onlyDenied = await api('/api/browser/start', 'POST', {});
  assert.equal(onlyDenied.status, 403);

  // Verify audit log never leaked cdpToken and contains cdp_bridge_* & deny_zone_blocked
  const auditRaw = fs.readFileSync(path.join(dir, 'audit.jsonl'), 'utf8');
  assert.ok(!auditRaw.includes(cdpToken));
  const auditReport = (await api('/api/audit?limit=50')).body;
  assert.equal(auditReport.valid, true);
  assert.ok(auditReport.entries.some((e) => e.type === 'cdp_bridge_started'));
  assert.ok(auditReport.entries.some((e) => e.type === 'cdp_bridge_stopped'));
  assert.ok(auditReport.entries.some((e) => e.type === 'cdp_bridge_auth_failed'));
  assert.ok(auditReport.entries.some((e) => e.type === 'deny_zone_blocked'));
});

test('runtime turbo-browser MCP injects into all 4 adapters only when enabled+running and never writes cdpToken under /home/thanh/', async (t) => {
  const upstream = await createMockUpstreamCdpServer(t);
  const ocRequests = [];
  const ocServer = http.createServer(async (req, res) => {
    const chunks = [];
    for await (const c of req) chunks.push(c);
    const body = chunks.length ? JSON.parse(Buffer.concat(chunks).toString('utf8')) : {};
    const url = new URL(req.url, 'http://127.0.0.1');
    ocRequests.push({ method: req.method, pathname: url.pathname, body });
    if (url.pathname === '/event') {
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      res.write(': connected\n\n');
      return;
    }
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify(url.pathname === '/global/health' ? { healthy: true } : url.pathname === '/session' ? { id: 'oc-1' } : {}));
  });
  await new Promise((resolve) => ocServer.listen(0, '127.0.0.1', resolve));

  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-cdp-adapters-'));
  const home = path.join(dir, 'home', 'thanh');
  fs.mkdirSync(path.join(home, '.turbo-android'), { recursive: true });
  const userRegistryFile = path.join(home, '.turbo-android', 'mcp.json');
  fs.writeFileSync(userRegistryFile, JSON.stringify({ servers: {} }), 'utf8');

  const children = [];
  const daemon = createDaemon({
    token: 'app-secret',
    home,
    sessionsDir: path.join(dir, 'sessions'),
    auditPath: path.join(dir, 'audit.jsonl'),
    mcpConfigPath: path.join(dir, 'builtin.json'),
    cdpPort: 0,
    opencodePort: ocServer.address().port,
    discoverBrowsers: async () => [{ pid: 101, pkg: 'com.brave.browser', socket: '@brave_devtools_remote' }],
    connectUpstream: () => net.connect({ host: '127.0.0.1', port: upstream.port }),
    agents: ['claude', 'codex', 'agy', 'opencode'].map((id) => ({ id, available: true })),
    isAgentLoggedIn: () => true,
    userFiles: userFileOperation,
    spawn(command, args, opts) {
      const child = fakeChild(command, args, opts);
      children.push(child);
      return child;
    }
  });

  const server = http.createServer(daemon.handleRequest);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  t.after(async () => {
    daemon.shutdown();
    for (const c of children) c.close();
    ocServer.closeAllConnections();
    server.closeAllConnections();
    await Promise.all([
      new Promise((resolve) => ocServer.close(resolve)),
      new Promise((resolve) => server.close(resolve))
    ]);
    fs.rmSync(dir, { recursive: true, force: true });
  });

  async function api(route, method = 'GET', body, token = 'app-secret') {
    const res = await fetch(baseUrl + route, {
      method,
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      ...(body !== undefined ? { body: JSON.stringify(body) } : {})
    });
    return { status: res.status, body: await res.json() };
  }

  // mcpToken must receive 403 on /api/browser/*
  const claudeInit = (await api('/api/sessions', 'POST', { agent: 'claude', cwd: home })).body;
  await api(`/api/sessions/${claudeInit.id}/messages`, 'POST', { text: 'init' });
  const mcpToken = children[0].opts.env.TURBO_ANDROID_TOKEN;
  assert.equal((await api('/api/browser/status', 'GET', undefined, mcpToken)).status, 403);
  assert.equal((await api('/api/browser/start', 'POST', {}, mcpToken)).status, 403);
  assert.equal((await api('/api/browser/stop', 'POST', {}, mcpToken)).status, 403);
  // Before enabling browserEnabled + starting bridge, turbo-browser must NOT be in adapter-config
  const beforeCfg = JSON.parse(fs.readFileSync(path.join(dir, 'adapter-config', `claude-${claudeInit.id}.json`), 'utf8'));
  assert.equal(beforeCfg.mcpServers['turbo-browser'], undefined);
  await api(`/api/sessions/${claudeInit.id}/stop`, 'POST', {});

  // Enable browserEnabled & start bridge
  await api('/api/settings', 'PATCH', { browserEnabled: true });
  const st = (await api('/api/browser/status')).body;
  assert.equal(st.enabled, true);
  assert.equal(st.running, true);
  const cdpToken = daemon.cdpBridge.token;
  const expectedCdpArg = `http://127.0.0.1:${st.port}?token=${cdpToken}`;

  // 1. Claude
  const sClaude = (await api('/api/sessions', 'POST', { agent: 'claude', cwd: home })).body;
  await api(`/api/sessions/${sClaude.id}/messages`, 'POST', { text: 'go' });
  const claudeCfg = JSON.parse(fs.readFileSync(path.join(dir, 'adapter-config', `claude-${sClaude.id}.json`), 'utf8'));
  assert.deepEqual(claudeCfg.mcpServers['turbo-browser'].args, ['--cdp', expectedCdpArg]);
  await api(`/api/sessions/${sClaude.id}/stop`, 'POST', {});

  // 2. Codex
  const sCodex = (await api('/api/sessions', 'POST', { agent: 'codex', cwd: home })).body;
  await api(`/api/sessions/${sCodex.id}/messages`, 'POST', { text: 'go' });
  const codexChild = children.at(-1);
  assert.ok(codexChild.args.some((a) => a.includes('mcp_servers."turbo-browser".args=') && a.includes(expectedCdpArg)));
  await api(`/api/sessions/${sCodex.id}/stop`, 'POST', {});

  // 3. Agy
  const sAgy = (await api('/api/sessions', 'POST', { agent: 'agy', cwd: home })).body;
  await api(`/api/sessions/${sAgy.id}/messages`, 'POST', { text: 'go' });
  const agyChild = children.at(-1);
  await tick(10);
  const agyInit = agyChild.sent.find((m) => m.method === 'initialize');
  agyChild.receive({ jsonrpc: '2.0', id: agyInit.id, result: { protocolVersion: 1, agentCapabilities: {} } });
  await tick(10);
  const agyNew = agyChild.sent.find((m) => m.method === 'session/new');
  const agyTb = agyNew.params.mcpServers.find((m) => m.name === 'turbo-browser');
  assert.ok(agyTb);
  assert.deepEqual(agyTb.args, ['--cdp', expectedCdpArg]);
  await api(`/api/sessions/${sAgy.id}/stop`, 'POST', {});

  // 4. OpenCode
  const sOc = (await api('/api/sessions', 'POST', { agent: 'opencode', cwd: home })).body;
  await api(`/api/sessions/${sOc.id}/messages`, 'POST', { text: 'go' });
  for (let i = 0; i < 50 && !ocRequests.some((r) => r.pathname === '/mcp'); i++) await tick(10);
  const ocMcpReq = ocRequests.find((r) => r.pathname === '/mcp' && r.body?.name === 'turbo-browser');
  assert.ok(ocMcpReq);
  assert.ok(ocMcpReq.body.config.command.includes('--cdp'));
  assert.ok(ocMcpReq.body.config.command.includes(expectedCdpArg));

  // Verify NO cdpToken or appToken was ever written anywhere inside /home/thanh/
  assert.equal(fs.readFileSync(userRegistryFile, 'utf8').includes(cdpToken), false);
  const homeFiles = fs.readdirSync(home, { recursive: true });
  for (const rel of homeFiles) {
    const full = path.join(home, String(rel));
    if (fs.statSync(full).isFile()) {
      assert.equal(fs.readFileSync(full, 'utf8').includes(cdpToken), false, `Token leaked into ${full}`);
    }
  }

  // Disabling browserEnabled automatically stops the bridge and clears cdpToken
  await api('/api/settings', 'PATCH', { browserEnabled: false });
  const stAfter = (await api('/api/browser/status')).body;
  assert.equal(stAfter.enabled, false);
  assert.equal(stAfter.running, false);
  assert.equal(daemon.cdpBridge.token, null);

  assert.equal(
    rewriteDebuggerUrl('ws://localhost/devtools/page/1', 9333, 'abc123'),
    'ws://127.0.0.1:9333/devtools/page/1?token=abc123'
  );
});
