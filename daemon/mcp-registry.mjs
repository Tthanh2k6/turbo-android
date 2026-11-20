import fs from 'node:fs';
import path from 'node:path';
import readline from 'node:readline';
import { spawnAsThanh, stopProcess, THANH_HOME } from './adapters/base.mjs';

export const AGENT_IDS = ['claude', 'codex', 'agy', 'opencode'];
export const BUILTIN_ANDROID = { command: 'node', args: ['/opt/turbo-android/mcp/android-mcp.mjs'], env: { TURBO_ANDROID_URL: 'http://127.0.0.1:8765' } };

export function buildRuntimeMcpServers({ browserEnabled = false, cdpBridge = null } = {}) {
  if (!browserEnabled || !cdpBridge?.running) return {};
  const cfg = cdpBridge.getMcpServerConfig?.();
  if (!cfg) return {};
  return { 'turbo-browser': cfg };
}

export function validateServer(name, server) {
  if (!/^[A-Za-z0-9_-]{1,80}$/.test(name) || ['android', '__proto__', 'constructor', 'prototype'].includes(name)) throw Object.assign(new Error('Invalid or reserved MCP name'), { status: 400 });
  if (!server || typeof server !== 'object' || Array.isArray(server)) throw Object.assign(new Error('Invalid MCP server'), { status: 400 });
  if ((!server.command === !server.url) || (server.command && (typeof server.command !== 'string' || /[\r\n\0]/.test(server.command)))) throw Object.assign(new Error('Specify exactly one command or URL'), { status: 400 });
  if (server.url && !/^https?:\/\//.test(server.url)) throw Object.assign(new Error('MCP URL must be HTTP(S)'), { status: 400 });
  if (server.args !== undefined && (!Array.isArray(server.args) || server.args.some(v => typeof v !== 'string'))) throw Object.assign(new Error('args must be strings'), { status: 400 });
  if (server.env !== undefined && (!server.env || Array.isArray(server.env) || typeof server.env !== 'object' || Object.entries(server.env).some(([k, v]) => !/^[A-Za-z_][A-Za-z0-9_]*$/.test(k) || typeof v !== 'string'))) throw Object.assign(new Error('Invalid environment'), { status: 400 });
  if (server.agents !== undefined && (!Array.isArray(server.agents) || server.agents.some(a => !AGENT_IDS.includes(a)))) throw Object.assign(new Error('Invalid agents'), { status: 400 });
  if (server.enabled !== undefined && typeof server.enabled !== 'boolean') throw Object.assign(new Error('enabled must be boolean'), { status: 400 });
  return { ...(server.command ? { command: server.command, args: server.args || [], env: server.env || {} } : { url: server.url }), enabled: server.enabled ?? true, agents: server.agents || AGENT_IDS };
}

export function mergedServers(registry, builtinPath, agent, runtimeServers = {}) {
  let builtin = BUILTIN_ANDROID;
  try { builtin = JSON.parse(fs.readFileSync(builtinPath, 'utf8')).mcpServers?.android || builtin; } catch {}
  const servers = registry?.servers || {};
  const result = {};
  for (const [name, raw] of Object.entries(servers)) {
    try {
      const s = validateServer(name, raw);
      if (s.enabled && s.agents.includes(agent)) {
        const { enabled, agents, ...config } = s;
        result[name] = config;
      }
    } catch { /* Invalid hand-edited entries cannot override built-in safety. */ }
  }
  for (const [name, srv] of Object.entries(runtimeServers || {})) {
    if (name === 'android' || !srv || typeof srv !== 'object') continue;
    result[name] = srv;
  }
  result.android = builtin;
  return result;
}

// Generated configuration has no app/MCP bearer token. The android child inherits
// scoped credentials from the adapter's environment.
export function writeAdapterConfig(directory, id, config) {
  fs.mkdirSync(directory, { recursive: true, mode: 0o750 });
  const filename = path.join(directory, `${id}.json`);
  fs.writeFileSync(filename, `${JSON.stringify(config)}\n`, { mode: 0o640 });
  if (process.getuid?.() === 0) {
    fs.chownSync(directory, 0, 10297);
    fs.chownSync(filename, 0, 10297);
  }
  return filename;
}

export async function testMcpServer(server, { spawn, home = THANH_HOME, timeoutMs = 10000 } = {}) {
  let child, holder, rl, nextId = 0, sessionId, protocolVersion = '2024-11-05';
  const pending = new Map();
  const controller = new AbortController();
  const timer = setTimeout(() => {
    controller.abort();
    for (const p of pending.values()) p.reject(new Error('MCP test timed out'));
  }, timeoutMs);
  function accept(msg) {
    const p = pending.get(msg.id);
    if (!p) return;
    pending.delete(msg.id);
    if (msg.error) p.reject(new Error(msg.error.message || 'MCP error')); else p.resolve(msg.result);
  }
  async function httpCall(message) {
    const res = await fetch(server.url, { method: 'POST', signal: controller.signal,
      headers: { 'Content-Type': 'application/json', Accept: 'application/json, text/event-stream', ...(sessionId ? { 'Mcp-Session-Id': sessionId, 'MCP-Protocol-Version': protocolVersion } : {}) }, body: JSON.stringify(message) });
    if (!res.ok) throw new Error(`MCP HTTP ${res.status}`);
    sessionId = res.headers.get('mcp-session-id') || sessionId;
    if (message.id === undefined || res.status === 202 || res.status === 204) { await res.body?.cancel(); return; }
    if (res.headers.get('content-type')?.includes('text/event-stream')) {
      let buffer = '';
      const decoder = new TextDecoder();
      for await (const chunk of res.body) {
        buffer += decoder.decode(chunk, { stream: true });
        let match;
        while ((match = /\r?\n\r?\n/.exec(buffer))) {
          const frame = buffer.slice(0, match.index); buffer = buffer.slice(match.index + match[0].length);
          const data = frame.split(/\r?\n/).filter(l => l.startsWith('data:')).map(l => l.slice(5).trimStart()).join('\n');
          if (!data) continue;
          const obj = JSON.parse(data);
          if (obj.id === message.id) { if (obj.error) throw new Error(obj.error.message); return obj.result; }
        }
      }
      throw new Error('MCP response ended without a result');
    }
    const obj = await res.json();
    if (obj.error) throw new Error(obj.error.message);
    return obj.result;
  }
  async function call(method, params, notification = false) {
    if (controller.signal.aborted) throw new Error('MCP test timed out');
    const message = { jsonrpc: '2.0', ...(!notification ? { id: ++nextId } : {}), method, params };
    if (server.url) return httpCall(message);
    if (notification) { child.stdin.write(`${JSON.stringify(message)}\n`); return; }
    return new Promise((resolve, reject) => {
      pending.set(message.id, { resolve, reject });
      child.stdin.write(`${JSON.stringify(message)}\n`);
    });
  }
  try {
    if (!server.url) {
      child = spawnAsThanh(server.command, server.args || [], { id: 'mcp-test', cwd: home }, '', spawn, server.env);
      holder = { proc: child, stopTimer: null };
      rl = readline.createInterface({ input: child.stdout });
      rl.on('line', line => { try { accept(JSON.parse(line)); } catch {} });
      rl.on('error', () => {});
      child.stderr?.resume();
      const fail = err => { for (const p of pending.values()) p.reject(err); pending.clear(); };
      child.stdin?.on('error', fail);
      child.on('error', fail);
      child.on('close', () => fail(new Error('MCP process exited')));
    }
    const initialized = await call('initialize', { protocolVersion, capabilities: {}, clientInfo: { name: 'turbo-android', version: '0.2.0' } });
    protocolVersion = initialized?.protocolVersion || protocolVersion;
    await call('notifications/initialized', {}, true);
    const names = [];
    let cursor;
    const cursors = new Set();
    do {
      const result = await call('tools/list', cursor ? { cursor } : {});
      names.push(...(result?.tools || []).map(tool => tool.name));
      cursor = result?.nextCursor;
      if (cursor && cursors.has(cursor)) throw new Error('MCP tools/list repeated a pagination cursor');
      if (cursor) cursors.add(cursor);
    } while (cursor && names.length < 10000);
    return { ok: true, tools: names };
  } catch (err) { return { ok: false, error: err.message }; }
  finally {
    clearTimeout(timer); rl?.close();
    if (holder) { child.stdin?.end(); stopProcess(holder); }
    if (sessionId && server.url) {
      await fetch(server.url, { method: 'DELETE', headers: { 'Mcp-Session-Id': sessionId }, signal: AbortSignal.timeout(1000) }).catch(() => {});
    }
  }
}
