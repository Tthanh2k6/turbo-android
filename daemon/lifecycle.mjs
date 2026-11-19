import fs from 'node:fs/promises';
import path from 'node:path';
import { THANH_UID } from './adapters/base.mjs';

// Inspect argv and real UID rather than matching a command-line substring.
export async function cleanupStaleTerminals({ procRoot = '/proc', uid = THANH_UID, kill = process.kill, pause = ms => new Promise(r => setTimeout(r, ms)) } = {}) {
  let entries;
  try { entries = await fs.readdir(procRoot); } catch (err) { if (err.code === 'ENOENT') return; throw err; }
  const victims = [];
  async function identity(pid) {
    try {
      const base = path.join(procRoot, String(pid));
      const [status, cmdline, stat] = await Promise.all(['status', 'cmdline', 'stat'].map(name => fs.readFile(path.join(base, name), 'utf8')));
      const args = cmdline.split('\0');
      const index = args.findIndex(arg => path.posix.basename(arg) === 'v3-worker.mjs');
      if (Number(status.match(/^Uid:\s+(\d+)/m)?.[1]) !== uid || index !== 1 || args[index + 1] !== '--terminal' || !/^node(?:js)?$/.test(path.posix.basename(args[0]))) return null;
      return stat.slice(stat.lastIndexOf(')') + 2).split(' ')[19]; // Linux starttime
    } catch { return null; }
  }
  for (const name of entries) {
    if (!/^\d+$/.test(name) || Number(name) <= 1 || Number(name) === process.pid) continue;
    const pid = Number(name), start = await identity(pid);
    if (!start) continue;
    try { kill(pid, 'SIGTERM'); victims.push({ pid, start }); } catch (err) { if (err.code !== 'ESRCH') throw err; }
  }
  if (victims.length) await pause(3200);
  for (const { pid, start } of victims) {
    if (await identity(pid) !== start) continue;
    try { kill(pid, 'SIGKILL'); } catch (err) { if (err.code !== 'ESRCH') throw err; }
  }
}

// Shutdown the children before waiting for HTTP/SSE connections to close. Keep
// the grace timer referenced so stopProcess's delayed SIGKILL can actually run.
export function installShutdown(server, daemon, signals = process, graceMs = 4000) {
  let stopping = false, timer;
  const sockets = new Set();
  const connected = socket => { sockets.add(socket); socket.once('close', () => sockets.delete(socket)); };
  server.on('connection', connected);
  const stop = () => {
    if (stopping) return;
    stopping = true;
    daemon.shutdown();
    timer = setTimeout(() => {
      server.closeAllConnections?.();
      // closeAllConnections excludes upgraded WebSocket connections.
      for (const socket of sockets) socket.destroy();
    }, graceMs);
    server.close();
  };
  signals.on('SIGTERM', stop); signals.on('SIGINT', stop);
  server.once('close', () => {
    server.removeListener('connection', connected);
    signals.removeListener('SIGTERM', stop); signals.removeListener('SIGINT', stop);
    // The grace timer intentionally survives HTTP close to reap child groups.
    if (!stopping) clearTimeout(timer);
  });
  return stop;
}
