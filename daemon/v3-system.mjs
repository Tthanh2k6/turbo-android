// Read-only host telemetry; called in the same thanh worker as other v3 I/O.
import os from 'node:os';
import fs from 'node:fs/promises';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';

export async function systemSnapshot() {
  const sample = () => os.cpus().reduce((sum, cpu) => ({ idle: sum.idle + cpu.times.idle, total: sum.total + Object.values(cpu.times).reduce((a, b) => a + b, 0) }), { idle: 0, total: 0 });
  const before = sample(); await new Promise(resolve => setTimeout(resolve, 100)); const after = sample();
  let availableBytes = os.freemem();
  try { const match = (await fs.readFile('/proc/meminfo', 'utf8')).match(/^MemAvailable:\s+(\d+) kB/m); if (match) availableBytes = Number(match[1]) * 1024; } catch {}
  const storage = await Promise.all(['/data', '/sdcard'].map(async mount => {
    try { const stat = await fs.statfs(mount); return { path: mount, totalBytes: stat.blocks * stat.bsize, availableBytes: stat.bavail * stat.bsize }; }
    catch { return { path: mount, totalBytes: null, availableBytes: null }; }
  }));
  async function batteryValue(name, scale = 1) {
    try { const value = Number((await fs.readFile(`/sys/class/power_supply/battery/${name}`, 'utf8')).trim()); return Number.isFinite(value) ? value / scale : null; } catch { return null; }
  }
  return { generatedAt: new Date().toISOString(), source: 'OS counters, /proc/meminfo, statfs, /sys/class/power_supply/battery',
    cpu: { logicalCpus: os.cpus().length, usagePercent: after.total > before.total ? Math.max(0, Math.min(100, 100 * (1 - (after.idle - before.idle) / (after.total - before.total)))) : null, loadAverage: os.loadavg() },
    memory: { totalBytes: os.totalmem(), availableBytes }, storage,
    battery: { percent: await batteryValue('capacity'), temperatureC: await batteryValue('temp', 10) }, uptimeSeconds: os.uptime(),
    note: 'Unavailable counters are null. Battery uses readable sysfs only; no Android device command is run.' };
}
export async function parseOwnPorts(text, uid, ownerOf) {
  if (!Number.isInteger(uid) || uid === 0) return [];
  const result = new Map(), owners = new Map();
  for (const line of text.split('\n')) {
    const columns = line.trim().split(/\s+/);
    if (columns[0] !== 'LISTEN') continue;
    const match = columns[3]?.match(/^(.*):(\d+)$/);
    if (!match) continue;
    const port = Number(match[2]); if (port < 1 || port > 65535) continue;
    for (const pidMatch of line.matchAll(/pid=(\d+)/g)) {
      const pid = Number(pidMatch[1]);
      if (!owners.has(pid)) { try { owners.set(pid, await ownerOf(pid)); } catch { owners.set(pid, null); } }
      if (owners.get(pid) !== uid) continue;
      const host = match[1].replace(/^\[|\]$/g, ''), key = `${host}:${port}`;
      if (!result.has(key)) result.set(key, { host, port, pids: [], url: `http://127.0.0.1:${port}` });
      if (!result.get(key).pids.includes(pid)) result.get(key).pids.push(pid);
    }
  }
  return [...result.values()].sort((a, b) => a.port - b.port || a.host.localeCompare(b.host));
}
export async function listeningPorts() {
  try {
    const { stdout } = await promisify(execFile)('ss', ['-H', '-ltnp'], { timeout: 5000, maxBuffer: 1024 * 1024, encoding: 'utf8' });
    const ports = await parseOwnPorts(stdout, process.getuid?.(), async pid => {
      const text = await fs.readFile(`/proc/${pid}/status`, 'utf8');
      return Number(text.match(/^Uid:\s+(\d+)/m)?.[1]);
    });
    return { ports, source: 'ss -H -ltnp and /proc/<pid>/status UID', note: '' };
  } catch { return { ports: [], source: 'ss -H -ltnp and /proc/<pid>/status UID', note: 'Listener ownership data is unavailable.' }; }
}
