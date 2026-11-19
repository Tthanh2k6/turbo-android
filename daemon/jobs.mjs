import crypto from 'node:crypto';
import { StringDecoder } from 'node:string_decoder';
import { spawn } from 'node:child_process';
import { spawnAsThanh, stopProcess, THANH_HOME, THANH_PATH } from './adapters/base.mjs';

export const shellQuote = value => `'${String(value).replace(/'/g, `'"'"'`)}'`;
export function createJobs(options = {}) {
  const jobs = new Map();
  const children = new Map();
  const spawnImpl = options.spawn || spawn;
  function start(kind, bin, args, { root = false, tty = false, cwd = options.home || THANH_HOME, env = {}, onDone } = {}) {
    const job = { id: crypto.randomUUID(), kind, state: 'running', lines: [], urls: [], codes: [] };
    jobs.set(job.id, job);
    // Keep finished history bounded without evicting active jobs.
    for (const [id, old] of jobs) if (jobs.size > 100 && old.state !== 'running') jobs.delete(id);
    const holder = { proc: null, stopTimer: null };
    children.set(job.id, holder);
    const buffers = new Map();
    function line(text) {
      text = text.replace(/\x1b\[[0-?]*[ -/]*[@-~]/g, '').replace(/\x1b\][^\x07]*(?:\x07|\x1b\\)/g, '').trim().slice(0, 8192);
      if (!text) return;
      job.lines.push(text);
      job.lines = job.lines.slice(-200);
      for (const url of text.match(/https?:\/\/[^\s<>"']+/g) || []) if (!job.urls.includes(url)) job.urls.push(url.replace(/[),.;]+$/, ''));
      const matches = [...text.matchAll(/\b[A-Z0-9]{4,8}-[A-Z0-9]{4,8}\b/g)].map(m => m[0]);
      const code = text.match(/(?:code|mã)\s*(?:is|:|=)?\s*([A-Za-z0-9_-]{4,32})\b/i)?.[1];
      if (code && (/\d/.test(code) || /^[A-Z_-]{4,32}$/.test(code))) matches.push(code);
      for (const value of matches) if (!job.codes.includes(value)) job.codes.push(value);
      job.urls = job.urls.slice(-100); job.codes = job.codes.slice(-100);
    }
    function finish(state, error) {
      if (job.state !== 'running') return;
      for (const { decoder, pending } of buffers.values()) line(pending + decoder.end());
      if (error) line(error);
      job.state = state;
      clearTimeout(holder.timeout);
      if (holder.proc?.exitCode !== null) clearTimeout(holder.stopTimer);
      if (holder.proc?.exitCode !== null) children.delete(job.id);
      onDone?.(job);
    }
    try {
      if (tty) { args = ['-qefc', [bin, ...args].map(shellQuote).join(' '), '/dev/null']; bin = 'script'; }
      const child = root
        ? spawnImpl(bin, args, { cwd, env: { HOME: '/root', PATH: THANH_PATH, LANG: 'C.UTF-8' }, stdio: ['pipe', 'pipe', 'pipe'], detached: process.platform !== 'win32' })
        : spawnAsThanh(bin, args, { id: job.id, cwd }, '', spawnImpl, { HOME: options.home || THANH_HOME, NO_BROWSER: 'true', BROWSER: 'false', ...env });
      holder.proc = child;
      child.stdin?.on('error', err => { finish('error', err.message); stopProcess(holder); });
      for (const stream of [child.stdout, child.stderr]) {
        if (!stream) continue;
        const buffer = { decoder: new StringDecoder('utf8'), pending: '' };
        buffers.set(stream, buffer);
        stream.on('data', chunk => {
          buffer.pending += buffer.decoder.write(Buffer.from(chunk));
          const lines = buffer.pending.split(/[\r\n]/);
          buffer.pending = lines.pop();
          for (const text of lines) line(text);
          // Prompts often have no trailing newline: expose URLs/codes immediately.
          if (buffer.pending) { line(buffer.pending); buffer.pending = buffer.pending.slice(-8192); }
        });
      }
      child.on('error', err => finish('error', err.message));
      child.on('close', (code, signal) => {
        finish(code === 0 && !signal ? 'done' : 'error', code === 0 && !signal ? '' : `Process exited: ${signal || code}`);
        clearTimeout(holder.timeout); clearTimeout(holder.stopTimer); children.delete(job.id);
      });
      holder.timeout = setTimeout(() => { finish('error', 'Job timed out'); stopProcess(holder); }, options.timeoutMs || 30 * 60 * 1000);
      holder.timeout.unref?.();
    } catch (err) { finish('error', err.message); }
    return job;
  }
  function input(id, text) {
    const job = jobs.get(id), child = children.get(id)?.proc;
    if (!job || job.state !== 'running' || !child?.stdin?.writable) throw Object.assign(new Error('Job is not running'), { status: 409 });
    if (typeof text !== 'string' || Buffer.byteLength(text) > 65536) throw Object.assign(new Error('Invalid job input'), { status: 400 });
    if (child.stdin.writableLength > 256 * 1024) throw Object.assign(new Error('Job input buffer is full'), { status: 429 });
    child.stdin.write(`${text}\n`);
    return { ok: true };
  }
  function stop(id) {
    const job = jobs.get(id), holder = children.get(id);
    if (holder) {
      job.state = 'error'; job.lines.push('Cancelled'); job.lines = job.lines.slice(-200);
      clearTimeout(holder.timeout); stopProcess(holder);
    }
    return job;
  }
  return { jobs, start, input, stop, shutdown() { for (const id of children.keys()) stop(id); } };
}
