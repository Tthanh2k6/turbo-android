import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { spawnAsThanh, stopProcess, THANH_HOME } from './adapters/base.mjs';
import { fail } from './v3-files.mjs';

export function terminalSize(cols = 80, rows = 24) {
  if (![cols, rows].every(n => Number.isInteger(n) && n >= 2 && n <= 500)) throw fail('cols and rows must be integers from 2 to 500');
  return { cols, rows };
}
export function createTerminals({ spawn, home = THANH_HOME, auditLog, idleMs = 30 * 60 * 1000 } = {}) {
  const terminals = new Map();
  const summary = t => ({ id: t.id, cwd: t.cwd, cols: t.cols, rows: t.rows, state: t.state, createdAt: t.createdAt, lastActivityAt: t.lastActivityAt, seq: t.seq });
  function get(id) { const t = terminals.get(id); if (!t) throw fail('Terminal not found', 404); return t; }
  function emit(t, event) {
    const record = { ...event, seq: ++t.seq };
    t.events.push(record); t.bytes += Buffer.byteLength(JSON.stringify(record));
    while (t.events.length > 1000 || t.bytes > 1024 * 1024) t.bytes -= Buffer.byteLength(JSON.stringify(t.events.shift()));
    for (const res of t.subscribers) if (!res.write(`id: ${record.seq}\ndata: ${JSON.stringify(record)}\n\n`)) { res.destroy(); t.subscribers.delete(res); }
  }
  function finish(t, reason, code = null) {
    if (t.state !== 'running') return;
    t.state = 'exited'; clearTimeout(t.idleTimer);
    emit(t, { type: 'exit', code, reason });
    for (const res of t.subscribers) res.end(); t.subscribers.clear();
    auditLog?.append({ type: 'terminal_stop', session: t.id, by: 'user', summary: reason });
  }
  function touch(t) {
    t.lastActivityAt = new Date().toISOString(); clearTimeout(t.idleTimer);
    t.idleTimer = setTimeout(() => stop(t.id, 'idle timeout'), idleMs); t.idleTimer.unref?.();
  }
  function start({ root, path = '', cwd, cols, rows }) {
    terminalSize(cols, rows);
    if ([...terminals.values()].filter(t => t.state === 'running').length >= 4) throw fail('Maximum 4 terminals', 409);
    const id = crypto.randomUUID(), createdAt = new Date().toISOString();
    const t = { id, cwd, cols, rows, state: 'running', createdAt, lastActivityAt: createdAt, seq: 0, events: [], bytes: 0, subscribers: new Set(), proc: null, stopTimer: null };
    auditLog?.append({ type: 'terminal_start', session: id, by: 'user', summary: cwd });
    terminals.set(id, t);
    for (const [key, old] of terminals) if (terminals.size > 24 && old.state === 'exited') terminals.delete(key);
    try {
      t.proc = spawnAsThanh(process.execPath, [fileURLToPath(new URL('./v3-worker.mjs', import.meta.url)), '--terminal', Buffer.from(JSON.stringify({ root, path, cols, rows })).toString('base64url')], { id, cwd: home }, '', spawn, { HOME: home, TERM: 'xterm-256color', COLUMNS: String(cols), LINES: String(rows) });
      t.proc.stdin?.on('error', () => { finish(t, 'input closed'); stopProcess(t); });
      for (const stream of [t.proc.stdout, t.proc.stderr]) stream?.on('data', chunk => {
        if (t.state !== 'running') return;
        const bytes = Buffer.from(chunk);
        for (let i = 0; i < bytes.length; i += 16384) emit(t, { type: 'output', data: bytes.subarray(i, i + 16384).toString('base64') });
        touch(t);
      });
      t.proc.on('error', () => finish(t, 'spawn failed'));
      t.proc.on('close', code => { clearTimeout(t.stopTimer); finish(t, 'process exited', code); });
      touch(t);
    } catch (err) { finish(t, 'spawn failed'); throw err; }
    return { id };
  }
  function write(t, message) {
    if (t.state !== 'running' || !t.proc?.stdin?.writable) throw fail('Terminal is not running', 409);
    if (t.proc.stdin.writableLength > 256 * 1024) throw fail('Terminal input buffer is full', 429);
    t.proc.stdin.write(`${JSON.stringify(message)}\n`); touch(t); return { ok: true };
  }
  function stop(id, reason = 'closed') { const t = get(id); finish(t, reason); stopProcess(t); return { ok: true }; }
  return {
    start, stop, list: ({ all = false } = {}) => [...terminals.values()].filter(t => all || t.state === 'running').map(summary),
    input(id, data) { if (typeof data !== 'string' || Buffer.byteLength(data) > 65536) throw fail('Invalid terminal input'); return write(get(id), { type: 'input', data }); },
    resize(id, cols, rows) { const t = get(id); terminalSize(cols, rows); const result = write(t, { type: 'resize', cols, rows }); Object.assign(t, { cols, rows }); return result; },
    stream(id, since, res) {
      const t = get(id);
      if (!Number.isSafeInteger(since) || since < 0 || since > t.seq) throw fail('Invalid since cursor');
      res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store', Connection: 'keep-alive' });
      res.write(': terminal\n\n');
      if (t.events.length && since < t.events[0].seq - 1) res.write(`data: ${JSON.stringify({ type: 'reset', seq: t.events[0].seq - 1 })}\n\n`);
      for (const event of t.events) if (event.seq > since) res.write(`id: ${event.seq}\ndata: ${JSON.stringify(event)}\n\n`);
      if (t.state !== 'running') { res.end(); return; }
      t.subscribers.add(res);
      const timer = setInterval(() => { if (!res.write(': heartbeat\n\n')) res.destroy(); }, 15000); timer.unref?.();
      res.on('close', () => { clearInterval(timer); t.subscribers.delete(res); });
    },
    shutdown() { for (const t of terminals.values()) { if (t.state === 'running') stop(t.id, 'daemon shutdown'); } }
  };
}
