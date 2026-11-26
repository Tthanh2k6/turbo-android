import crypto from 'node:crypto';
import fsSync from 'node:fs';
import fs from 'node:fs/promises';
import http from 'node:http';
import net from 'node:net';
import path from 'node:path';
import { isDenyZonePackage, policyDenied, resolveAndroidLang } from './deny-zones.mjs';
import { oneLine } from './agent-policy.mjs';

export const DEFAULT_CDP_PORT = 9333;
export const FORBIDDEN_CDP_PORTS = new Set([8765, 9222, 9224]);
export const MCP_SERVER_NAME = 'turbo-browser';

const SOCKET_PATTERN = /^@((?:chrome|brave)_devtools_remote(?:_(\d+))?|webview_devtools_remote_(\d+))$/;

export function validateCdpPort(port, { allowZero = false } = {}) {
  const num = Number(port);
  if (!Number.isInteger(num) || num < (allowZero ? 0 : 1) || num > 65535) {
    throw Object.assign(new Error(`Invalid CDP port: ${port}`), { status: 400 });
  }
  if (FORBIDDEN_CDP_PORTS.has(num)) {
    throw Object.assign(new Error(`Port ${num} is forbidden for CDP bridge`), { status: 400 });
  }
  return num;
}

export function parseProcNetUnix(text) {
  if (typeof text !== 'string' || !text) return [];
  const bySocket = new Map();
  for (const rawLine of text.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith('Num')) continue;
    const cols = line.split(/\s+/);
    const socket = cols.at(-1) || '';
    const match = socket.match(SOCKET_PATTERN);
    if (!match) continue;
    const flags = cols.length >= 8 ? cols[3] : '00010000';
    const st = cols.length >= 8 ? cols[5] : '01';
    if (cols.length >= 8 && st === '03' && flags === '00000000') continue;
    const pidText = match[2] || match[3] || '';
    const pid = pidText ? Number(pidText) : null;
    const existing = bySocket.get(socket);
    if (!existing || (st === '01' && existing.st !== '01')) {
      bySocket.set(socket, { socket, pid, st, flags });
    }
  }
  return [...bySocket.values()].map(({ socket, pid }) => ({ socket, pid }));
}

function parseCmdlinePackage(rawCmdline) {
  const first = String(rawCmdline || '').split('\0')[0].trim();
  if (!first) return '';
  return first.split(':')[0].trim();
}

function isMainBrowserProcess(rawCmdline, expectedPrefixes) {
  const first = String(rawCmdline || '').split('\0')[0].trim();
  if (!first || first.includes(':')) return false;
  return expectedPrefixes.some((p) => first === p || first.startsWith(`${p}.`));
}

export async function discoverBrowsers({
  procRoot = '/proc',
  readProcFile,
  listProcPids
} = {}) {
  const readText = readProcFile || ((filePath) => fs.readFile(filePath, 'utf8'));
  const listPids = listProcPids || (async () => {
    try {
      const entries = await fs.readdir(procRoot);
      return entries.filter((name) => /^\d+$/.test(name));
    } catch {
      return [];
    }
  });

  let unixText = '';
  try {
    unixText = await readText(path.posix.join(procRoot, '1', 'net', 'unix'));
  } catch {
    return [];
  }

  const sockets = parseProcNetUnix(unixText);
  if (sockets.length === 0) return [];

  let cachedProcs = null;
  async function loadProcs() {
    if (cachedProcs) return cachedProcs;
    const pids = await listPids();
    const list = [];
    for (const pidStr of pids) {
      const pid = Number(pidStr);
      if (!Number.isInteger(pid) || pid <= 0) continue;
      try {
        const raw = await readText(path.posix.join(procRoot, String(pid), 'cmdline'));
        const first = String(raw || '').split('\0')[0].trim();
        if (first) list.push({ pid, raw, pkg: parseCmdlinePackage(raw) });
      } catch {
        // Process may have exited or cmdline unreadable
      }
    }
    cachedProcs = list;
    return list;
  }

  const results = [];
  for (const entry of sockets) {
    let pid = entry.pid;
    let pkg = '';

    if (pid !== null) {
      try {
        const raw = await readText(path.posix.join(procRoot, String(pid), 'cmdline'));
        pkg = parseCmdlinePackage(raw);
      } catch {
        pkg = '';
      }
    } else if (entry.socket === '@brave_devtools_remote') {
      const procs = await loadProcs();
      const matched = procs.find((p) =>
        isMainBrowserProcess(p.raw, ['com.brave.browser', 'com.brave.browser_beta', 'com.brave.browser_nightly'])
      ) || procs.find((p) => p.pkg.toLowerCase().includes('brave'));
      if (matched) {
        pid = matched.pid;
        pkg = matched.pkg;
      } else {
        pkg = 'com.brave.browser';
      }
    } else if (entry.socket === '@chrome_devtools_remote') {
      const procs = await loadProcs();
      const matched = procs.find((p) =>
        isMainBrowserProcess(p.raw, ['com.android.chrome', 'com.chrome.beta', 'com.chrome.dev', 'com.chrome.canary', 'org.chromium.chrome'])
      ) || procs.find((p) => p.pkg.toLowerCase().includes('chrome') || p.pkg.toLowerCase().includes('chromium'));
      if (matched) {
        pid = matched.pid;
        pkg = matched.pkg;
      } else {
        pkg = 'com.android.chrome';
      }
    }

    results.push({
      pid: pid ?? null,
      pkg: pkg || 'unknown',
      socket: entry.socket
    });
  }

  return results;
}

export function rewriteDebuggerUrl(rawWsUrl, port, cdpToken) {
  if (typeof rawWsUrl !== 'string' || !rawWsUrl.trim()) return rawWsUrl;
  try {
    const parsed = new URL(rawWsUrl);
    parsed.searchParams.set('token', cdpToken);
    const qs = parsed.searchParams.toString();
    return `ws://127.0.0.1:${port}${parsed.pathname || '/'}${qs ? `?${qs}` : ''}`;
  } catch {
    const wsPath = rawWsUrl.replace(/^wss?:\/\/[^/]*/i, '') || '/';
    const sep = wsPath.includes('?') ? '&' : '?';
    return `ws://127.0.0.1:${port}${wsPath.startsWith('/') ? '' : '/'}${wsPath}${sep}token=${encodeURIComponent(cdpToken)}`;
  }
}

export function rewriteJsonDiscoveryPayload(pathname, rawJson, port, cdpToken) {
  if (!['/json/version', '/json/list', '/json'].includes(pathname)) return null;
  let parsed;
  try {
    parsed = JSON.parse(rawJson);
  } catch {
    return null;
  }
  if (Array.isArray(parsed)) {
    const updated = parsed.map((entry) => {
      if (!entry || typeof entry !== 'object') return entry;
      return entry.webSocketDebuggerUrl
        ? { ...entry, webSocketDebuggerUrl: rewriteDebuggerUrl(entry.webSocketDebuggerUrl, port, cdpToken) }
        : entry;
    });
    return JSON.stringify(updated);
  }
  if (parsed && typeof parsed === 'object') {
    const updated = parsed.webSocketDebuggerUrl
      ? { ...parsed, webSocketDebuggerUrl: rewriteDebuggerUrl(parsed.webSocketDebuggerUrl, port, cdpToken) }
      : parsed;
    return JSON.stringify(updated);
  }
  return null;
}

function safeTokenEqual(a, b) {
  const ha = crypto.createHash('sha256').update(String(a || '')).digest();
  const hb = crypto.createHash('sha256').update(String(b || '')).digest();
  return crypto.timingSafeEqual(ha, hb);
}

function hostAllowed(hostHeader) {
  if (!hostHeader) return false;
  const m = /^(\[[^\]]+\]|[^:]+)(?::\d+)?$/.exec(String(hostHeader).trim());
  return Boolean(m) && ['localhost', '127.0.0.1', '[::1]'].includes(m[1].toLowerCase());
}

function originAllowed(originHeader) {
  return originHeader === undefined || /^(chrome-extension|devtools):\/\//i.test(String(originHeader));
}

function extractRequestToken(req, url) {
  const auth = req.headers.authorization;
  if (typeof auth === 'string' && /^bearer\s+/i.test(auth)) {
    return auth.replace(/^bearer\s+/i, '').trim();
  }
  return url.searchParams.get('token') || '';
}

function stripTokenFromRequestTarget(reqUrl, url) {
  if (!url.searchParams.has('token')) return reqUrl || '/';
  const params = new URLSearchParams(url.searchParams);
  params.delete('token');
  const qs = params.toString();
  return `${url.pathname}${qs ? `?${qs}` : ''}`;
}

function buildUpstreamHeaders(rawHeaders, keepUpgrade = false) {
  const headers = {};
  for (const [key, value] of Object.entries(rawHeaders || {})) {
    if (value === undefined) continue;
    const lower = key.toLowerCase();
    if (['authorization', 'proxy-authorization', 'cookie', 'origin', 'host'].includes(lower)) continue;
    if (!keepUpgrade && ['connection', 'upgrade', 'keep-alive'].includes(lower)) continue;
    headers[key] = value;
  }
  headers.host = 'localhost';
  return headers;
}

function socketPriority(entry) {
  if (entry.socket === '@brave_devtools_remote') return 0;
  if (entry.socket === '@chrome_devtools_remote') return 1;
  if (entry.socket.startsWith('@chrome_devtools_remote_')) return 2;
  return 3;
}

export function createCdpBridge(options = {}) {
  let configuredPort = validateCdpPort(options.cdpPort ?? DEFAULT_CDP_PORT, { allowZero: true });
  const getEnabled = options.getEnabled || (() => false);
  const auditLog = options.auditLog || null;
  const procRoot = options.procRoot || '/proc';
  const defaultConnectUpstream = (target) => {
    const cleanName = String(target.socket || '').replace(/^@/, '');
    return net.connect({ path: `\0${cleanName}` });
  };
  const connectUpstream = options.connectUpstream || defaultConnectUpstream;
  const discoverImpl = options.discoverBrowsers || (() => discoverBrowsers({
    procRoot,
    readProcFile: options.readProcFile,
    listProcPids: options.listProcPids
  }));

  let server = null;
  let boundPort = configuredPort;
  let cdpToken = null;
  let selectedTarget = null;
  let lastError = null;
  let lastDiscovered = [];
  const activeSockets = new Set();

  function trackSocket(sock) {
    activeSockets.add(sock);
    const cleanup = () => activeSockets.delete(sock);
    sock.once('close', cleanup);
    sock.once('error', cleanup);
  }

  function formatUpstreamError(err) {
    if (!err) return 'unknown upstream error';
    if (err.message) return err.message;
    if (err.code) return err.code;
    if (Array.isArray(err.errors)) {
      const parts = err.errors.map((e) => e?.message || e?.code).filter(Boolean);
      if (parts.length) return parts.join('; ');
    }
    return String(err);
  }

  function createUpstreamAgent(target) {
    const agent = new http.Agent({ keepAlive: false });
    agent.createConnection = () => {
      const sock = connectUpstream(target);
      trackSocket(sock);
      return sock;
    };
    return agent;
  }

  async function discoverAll() {
    const raw = await discoverImpl();
    const list = Array.isArray(raw) ? raw.map((entry) => ({
      pid: entry?.pid ?? null,
      pkg: String(entry?.pkg || 'unknown'),
      socket: String(entry?.socket || '')
    })).filter((entry) => entry.socket) : [];
    lastDiscovered = list;
    return list;
  }

  function safeBrowsersFrom(list) {
    return list.filter((entry) => !isDenyZonePackage(entry.pkg));
  }

  function resolveMcpCommand() {
    if (options.turboBrowserScript) {
      return { command: process.execPath, prefixArgs: [options.turboBrowserScript] };
    }
    if (options.turboBrowserCommand) {
      return {
        command: options.turboBrowserCommand,
        prefixArgs: Array.isArray(options.turboBrowserArgs) ? [...options.turboBrowserArgs] : []
      };
    }
    const chrootScript = '/opt/turbo-browser-mcp/src/index.mjs';
    if (fsSync.existsSync(chrootScript)) {
      return { command: 'node', prefixArgs: [chrootScript] };
    }
    return { command: 'turbo-browser-mcp', prefixArgs: [] };
  }

  function authorizeRequest(req, url) {
    if (!hostAllowed(req.headers.host)) return { ok: false, status: 403, reason: 'host not allowed' };
    if (!originAllowed(req.headers.origin)) return { ok: false, status: 403, reason: 'origin not allowed' };
    if (!cdpToken) return { ok: false, status: 403, reason: 'bridge stopped' };
    const provided = extractRequestToken(req, url);
    if (!provided) return { ok: false, status: 401, reason: 'missing token' };
    if (!safeTokenEqual(provided, cdpToken)) return { ok: false, status: 403, reason: 'invalid token' };
    return { ok: true };
  }

  function logAuthFailure(req, url, reason) {
    auditLog?.append({
      type: 'cdp_bridge_auth_failed',
      tool: 'cdp_bridge',
      decision: 'deny',
      by: 'policy',
      summary: oneLine(`${req.method || 'GET'} ${url.pathname} (${reason})`)
    });
  }

  function handleHttp(req, res) {
    let url;
    try {
      url = new URL(req.url || '/', `http://${req.headers.host || '127.0.0.1'}`);
    } catch {
      res.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify({ error: 'Invalid request URL' }));
      return;
    }

    const auth = authorizeRequest(req, url);
    if (!auth.ok) {
      logAuthFailure(req, url, auth.reason);
      res.writeHead(auth.status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
      res.end(JSON.stringify({ error: auth.status === 401 ? 'Unauthorized' : `Forbidden: ${auth.reason}` }));
      return;
    }

    const target = selectedTarget;
    if (!target) {
      res.writeHead(503, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify({ error: 'CDP bridge has no selected target' }));
      return;
    }

    const upstreamPath = stripTokenFromRequestTarget(req.url, url);
    const headers = buildUpstreamHeaders(req.headers, false);
    const isJsonDiscovery = ['/json/version', '/json/list', '/json'].includes(url.pathname);
    if (isJsonDiscovery) headers['accept-encoding'] = 'identity';

    const upstreamReq = http.request(
      {
        agent: createUpstreamAgent(target),
        method: req.method || 'GET',
        path: upstreamPath,
        headers,
        timeout: 15000
      },
      (upstreamRes) => {
        if (isJsonDiscovery && (upstreamRes.statusCode || 200) === 200) {
          const chunks = [];
          let total = 0;
          upstreamRes.on('data', (chunk) => {
            total += chunk.length;
            if (total <= 4 * 1024 * 1024) chunks.push(chunk);
          });
          upstreamRes.on('end', () => {
            const rawText = Buffer.concat(chunks).toString('utf8');
            const rewritten = rewriteJsonDiscoveryPayload(url.pathname, rawText, boundPort, cdpToken);
            const outBody = Buffer.from(rewritten ?? rawText, 'utf8');
            const outHeaders = { ...upstreamRes.headers };
            delete outHeaders['transfer-encoding'];
            delete outHeaders['content-encoding'];
            outHeaders['content-type'] = 'application/json; charset=utf-8';
            outHeaders['content-length'] = outBody.length;
            res.writeHead(upstreamRes.statusCode || 200, outHeaders);
            res.end(outBody);
          });
          upstreamRes.on('error', () => {
            if (!res.headersSent) res.writeHead(502);
            res.end();
          });
          return;
        }
        res.writeHead(upstreamRes.statusCode || 200, upstreamRes.headers);
        upstreamRes.pipe(res);
        upstreamRes.on('error', () => {
          try { res.end(); } catch {}
        });
      }
    );

    upstreamReq.on('timeout', () => {
      upstreamReq.destroy(new Error('Upstream CDP request timed out'));
    });

    upstreamReq.on('error', (err) => {
      const msg = formatUpstreamError(err);
      lastError = msg;
      if (!res.headersSent) {
        res.writeHead(502, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(JSON.stringify({ error: `CDP upstream error: ${msg}` }));
      } else {
        try { res.end(); } catch {}
      }
    });

    if (['GET', 'HEAD'].includes(req.method || 'GET')) {
      upstreamReq.end();
    } else {
      req.pipe(upstreamReq);
    }
  }

  function handleUpgrade(req, socket, head = Buffer.alloc(0)) {
    trackSocket(socket);
    const writeWsError = (code, statusText, message) => {
      try {
        const body = JSON.stringify({ error: message });
        socket.end(
          `HTTP/1.1 ${code} ${statusText}\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${Buffer.byteLength(body)}\r\nConnection: close\r\n\r\n${body}`,
          () => { try { socket.destroy(); } catch {} }
        );
      } catch {
        try { socket.destroy(); } catch {}
      }
    };

    let url;
    try {
      url = new URL(req.url || '/', `http://${req.headers.host || '127.0.0.1'}`);
    } catch {
      writeWsError(400, 'Bad Request', 'Invalid request URL');
      return;
    }

    const auth = authorizeRequest(req, url);
    if (!auth.ok) {
      logAuthFailure(req, url, auth.reason);
      writeWsError(auth.status, auth.status === 401 ? 'Unauthorized' : 'Forbidden', auth.reason);
      return;
    }

    const target = selectedTarget;
    if (!target) {
      writeWsError(503, 'Service Unavailable', 'CDP bridge has no selected target');
      return;
    }

    const upstreamPath = stripTokenFromRequestTarget(req.url, url);
    const headers = buildUpstreamHeaders(req.headers, true);
    const upstreamReq = http.request({
      agent: createUpstreamAgent(target),
      method: 'GET',
      path: upstreamPath,
      headers
    });

    upstreamReq.on('upgrade', (proxyRes, proxySocket, proxyHead) => {
      trackSocket(proxySocket);
      let rawResponse = `HTTP/1.1 ${proxyRes.statusCode || 101} ${proxyRes.statusMessage || 'Switching Protocols'}\r\n`;
      for (let i = 0; i < proxyRes.rawHeaders.length; i += 2) {
        rawResponse += `${proxyRes.rawHeaders[i]}: ${proxyRes.rawHeaders[i + 1]}\r\n`;
      }
      rawResponse += '\r\n';
      socket.write(rawResponse);
      if (proxyHead?.length) socket.write(proxyHead);
      if (head?.length) proxySocket.write(head);
      proxySocket.pipe(socket);
      socket.pipe(proxySocket);
      const closeBoth = () => {
        try { socket.destroy(); } catch {}
        try { proxySocket.destroy(); } catch {}
      };
      for (const s of [socket, proxySocket]) {
        s.on('error', closeBoth);
        s.on('close', closeBoth);
      }
    });

    upstreamReq.on('response', (proxyRes) => {
      writeWsError(proxyRes.statusCode || 502, proxyRes.statusMessage || 'Bad Gateway', 'Upstream refused WebSocket upgrade');
      proxyRes.resume();
    });

    upstreamReq.on('error', (err) => {
      const msg = formatUpstreamError(err);
      lastError = msg;
      writeWsError(502, 'Bad Gateway', `CDP upstream error: ${msg}`);
    });

    upstreamReq.end();
  }

  async function stop({ silent = false } = {}) {
    const wasRunning = Boolean(server);
    const prevPort = boundPort;
    const prevSocket = selectedTarget?.socket || null;
    cdpToken = null;
    selectedTarget = null;
    boundPort = configuredPort;
    for (const sock of activeSockets) {
      try { sock.destroy(); } catch {}
    }
    activeSockets.clear();
    if (server) {
      const srv = server;
      server = null;
      try { srv.closeAllConnections?.(); } catch {}
      await new Promise((resolve) => srv.close(() => resolve()));
    }
    if (wasRunning && !silent) {
      auditLog?.append({
        type: 'cdp_bridge_stopped',
        tool: 'cdp_bridge',
        decision: 'allow',
        by: 'user',
        summary: oneLine(`Stopped CDP bridge port=${prevPort} socket=${prevSocket || 'none'}`)
      });
    }
    return getStatus();
  }

  async function start({ socket, pkg, port } = {}) {
    const isVi = resolveAndroidLang(options.lang) === 'vi';
    const t = (en, vi) => (isVi ? vi : en);
    const targetPort = port !== undefined ? validateCdpPort(port, { allowZero: false }) : configuredPort;
    if (pkg !== undefined && pkg !== null && String(pkg).trim()) {
      const pkgStr = String(pkg).trim();
      if (isDenyZonePackage(pkgStr)) {
        const msg = t(
          `Denied attaching CDP bridge: ${pkgStr} is in a deny zone (vùng cấm).`,
          `Từ chối gắn cầu CDP: ${pkgStr} thuộc vùng cấm.`
        );
        lastError = msg;
        auditLog?.append({
          type: 'deny_zone_blocked',
          tool: 'cdp_bridge',
          decision: 'deny',
          by: 'policy',
          summary: oneLine(`Blocked CDP attach to deny-zone package ${pkgStr}`)
        });
        throw policyDenied(msg);
      }
    }

    const discovered = await discoverAll();
    let chosen = null;

    if (pkg !== undefined && pkg !== null && String(pkg).trim()) {
      const pkgNeedle = String(pkg).trim().toLowerCase();
      chosen = discovered.find((b) => b.pkg.toLowerCase() === pkgNeedle);
      if (!chosen) {
        const msg = t(
          `No DevTools socket found for ${pkg}`,
          `Không tìm thấy socket DevTools cho ${pkg}`
        );
        lastError = msg;
        throw Object.assign(new Error(msg), { status: 404 });
      }
    } else if (socket !== undefined && socket !== null && String(socket).trim()) {
      const normSocket = String(socket).trim().startsWith('@') ? String(socket).trim() : `@${String(socket).trim()}`;
      chosen = discovered.find((b) => b.socket === normSocket);
      if (!chosen) {
        const msg = t(
          `No DevTools socket found: ${normSocket}`,
          `Không tìm thấy socket DevTools ${normSocket}`
        );
        lastError = msg;
        throw Object.assign(new Error(msg), { status: 404 });
      }
    } else {
      const safe = safeBrowsersFrom(discovered).sort((a, b) => socketPriority(a) - socketPriority(b));
      chosen = safe[0] || null;
      if (!chosen) {
        const denied = discovered.find((b) => isDenyZonePackage(b.pkg));
        if (denied) {
          const msg = t(
            `Denied attaching CDP bridge: ${denied.pkg} (${denied.socket}) is in a deny zone (vùng cấm).`,
            `Từ chối gắn cầu CDP: ${denied.pkg} (${denied.socket}) thuộc vùng cấm.`
          );
          lastError = msg;
          auditLog?.append({
            type: 'deny_zone_blocked',
            tool: 'cdp_bridge',
            decision: 'deny',
            by: 'policy',
            summary: oneLine(`Blocked CDP auto-attach to ${denied.pkg} (${denied.socket})`)
          });
          throw policyDenied(msg);
        }
        const msg = t(
          'No active Brave/Chrome browser with DevTools socket detected',
          'Chưa phát hiện trình duyệt Brave/Chrome nào đang mở DevTools'
        );
        lastError = msg;
        throw Object.assign(new Error(msg), { status: 404 });
      }
    }

    if (isDenyZonePackage(chosen.pkg)) {
      const msg = t(
        `Denied attaching CDP bridge: ${chosen.pkg} (${chosen.socket}) is in a deny zone (vùng cấm).`,
        `Từ chối gắn cầu CDP: ${chosen.pkg} (${chosen.socket}) thuộc vùng cấm.`
      );
      lastError = msg;
      auditLog?.append({
        type: 'deny_zone_blocked',
        tool: 'cdp_bridge',
        decision: 'deny',
        by: 'policy',
        summary: oneLine(`Blocked CDP attach to ${chosen.pkg} (${chosen.socket})`)
      });
      throw policyDenied(msg);
    }

    await stop({ silent: true });

    const freshToken = crypto.randomBytes(16).toString('hex');
    const srv = http.createServer(handleHttp);
    srv.on('upgrade', handleUpgrade);

    try {
      await new Promise((resolve, reject) => {
        const onErr = (err) => {
          srv.off('error', onErr);
          reject(err);
        };
        srv.on('error', onErr);
        srv.listen(targetPort, '127.0.0.1', () => {
          srv.off('error', onErr);
          resolve();
        });
      });
    } catch (err) {
      lastError = err.message;
      try { srv.close(); } catch {}
      auditLog?.append({
        type: 'cdp_bridge_error',
        tool: 'cdp_bridge',
        decision: 'error',
        by: 'policy',
        summary: oneLine(`CDP bridge bind failed on port ${targetPort}: ${err.message}`)
      });
      throw err;
    }

    const actualPort = srv.address()?.port;
    if (FORBIDDEN_CDP_PORTS.has(actualPort)) {
      try { srv.close(); } catch {}
      throw Object.assign(new Error(`Port ${actualPort} is forbidden for CDP bridge`), { status: 400 });
    }

    server = srv;
    boundPort = actualPort;
    cdpToken = freshToken;
    selectedTarget = chosen;
    lastError = null;

    auditLog?.append({
      type: 'cdp_bridge_started',
      tool: 'cdp_bridge',
      decision: 'allow',
      by: 'user',
      summary: oneLine(`Started CDP bridge port=${actualPort} pkg=${chosen.pkg} socket=${chosen.socket}`)
    });

    return await getStatus();
  }

  async function getStatus() {
    const discovered = await discoverAll();
    const safe = safeBrowsersFrom(discovered);
    return {
      enabled: Boolean(getEnabled()),
      running: Boolean(server && cdpToken),
      port: server ? boundPort : configuredPort,
      selectedSocket: server && selectedTarget ? selectedTarget.socket : null,
      browsers: safe.map(({ pid, pkg, socket }) => ({ pid, pkg, socket })),
      mcpServerName: MCP_SERVER_NAME,
      lastError
    };
  }

  function getMcpServerConfig() {
    if (!getEnabled() || !server || !cdpToken) return null;
    const { command, prefixArgs } = resolveMcpCommand();
    return {
      command,
      args: [...prefixArgs, '--cdp', `http://127.0.0.1:${boundPort}?token=${cdpToken}`],
      env: {}
    };
  }

  function getConfigSignature() {
    if (!getEnabled() || !server || !cdpToken) return '';
    const tokenDigest = crypto.createHash('sha256').update(cdpToken).digest('hex').slice(0, 12);
    return `${boundPort}:${selectedTarget?.socket || ''}:${tokenDigest}`;
  }

  return {
    get running() {
      return Boolean(server && cdpToken);
    },
    get port() {
      return server ? boundPort : configuredPort;
    },
    get token() {
      return cdpToken;
    },
    get selectedSocket() {
      return server && selectedTarget ? selectedTarget.socket : null;
    },
    get lastError() {
      return lastError;
    },
    get browsers() {
      return safeBrowsersFrom(lastDiscovered).map(({ pid, pkg, socket }) => ({ pid, pkg, socket }));
    },
    setPort(port) {
      configuredPort = validateCdpPort(port, { allowZero: false });
      if (!server) boundPort = configuredPort;
    },
    discover: discoverAll,
    getStatus,
    start,
    stop,
    getMcpServerConfig,
    getConfigSignature
  };
}
