// One-shot RPC worker and long-running Git/PTY entry points. The daemon starts
// this program through spawnAsThanh, never performs project I/O itself.
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn, execFile } from 'node:child_process';
import fs from 'node:fs/promises';
import { createInterface } from 'node:readline';
import { fileOperation, projectRoot, confined, fail } from './v3-files.mjs';
import { gitOperation, gitRepo, gitArgs, gitEnv } from './v3-git.mjs';
import { localUsage } from './v3-usage.mjs';
import { THANH_UID } from './adapters/base.mjs';
import { systemSnapshot, listeningPorts } from './v3-system.mjs';

export async function operation(request) {
  if (request.kind === 'files') return fileOperation(request);
  if (request.kind === 'git') return gitOperation(request);
  if (request.kind === 'usage') return localUsage(request);
  if (request.kind === 'system') return systemSnapshot();
  if (request.kind === 'ports') return listeningPorts();
  if (request.kind === 'directory') {
    const cwd = await confined(await projectRoot(request.root), request.path);
    // chdir checks directory/search permission under the worker's identity.
    const { default: fs } = await import('node:fs/promises');
    if (!(await fs.stat(cwd)).isDirectory()) throw fail('cwd must be a directory');
    await fs.access(cwd, 5); return { cwd };
  }
  throw fail('Unknown worker operation');
}

// Python's standard-library PTY gives us real TIOCSWINSZ (no injected shell
// commands). The protocol carries raw text/control characters as JSON lines.
const PTY = String.raw`
import os, sys, pty, json, select, fcntl, termios, struct, signal
cols, rows = int(sys.argv[1]), int(sys.argv[2])
pid, master = pty.fork()
if pid == 0:
    fcntl.ioctl(0, termios.TIOCSWINSZ, struct.pack('HHHH', rows, cols, 0, 0))
    os.execvp('bash', ['bash', '-l'])
pending = b''
def stop(*args):
    try: os.killpg(pid, signal.SIGKILL)
    except ProcessLookupError: pass
    sys.exit(0)
signal.signal(signal.SIGTERM, stop)
signal.signal(signal.SIGINT, stop)
try:
    while True:
        ready, _, _ = select.select([master, 0], [], [])
        if master in ready:
            try: data = os.read(master, 16384)
            except OSError: break
            if not data: break
            sys.stdout.buffer.write(data)
            sys.stdout.buffer.flush()
        if 0 in ready:
            data = os.read(0, 65536)
            if not data: break
            pending += data
            while b'\n' in pending:
                line, pending = pending.split(b'\n', 1)
                msg = json.loads(line)
                if msg['type'] == 'input':
                    data = msg['data'].encode('utf-8')
                    while data:
                        n = os.write(master, data)
                        data = data[n:]
                elif msg['type'] == 'resize':
                    fcntl.ioctl(master, termios.TIOCSWINSZ, struct.pack('HHHH', msg['rows'], msg['cols'], 0, 0))
finally:
    try: os.killpg(pid, signal.SIGKILL)
    except ProcessLookupError: pass
    os.close(master)
    os.waitpid(pid, 0)
`;

async function scriptTerminal(request, cwd) {
  // util-linux script is provisioned on the target. Its command is constant;
  // request values travel only as validated numeric environment variables.
  let bin;
  for (const candidate of ['/usr/bin/script', '/bin/script']) {
    try { await fs.access(candidate, 1); bin = candidate; break; } catch {}
  }
  if (!bin) return null;
  const child = spawn(bin, ['-qfec', 'stty cols "$COLUMNS" rows "$LINES"; exec bash -l', '/dev/null'], { cwd, env: { ...process.env, TERM: 'xterm-256color', COLUMNS: String(request.cols), LINES: String(request.rows) }, stdio: ['pipe', 'inherit', 'inherit'] });
  const lines = createInterface({ input: process.stdin, crlfDelay: Infinity });
  let resizing = Promise.resolve();
  async function resize(cols, rows) {
    // Find script's slave PTY through its descendants. This works while a
    // foreground application owns the terminal, without typing stty into it.
    const todo = [child.pid], seen = new Set();
    while (todo.length && seen.size < 64) {
      const pid = todo.shift(); if (!pid || seen.has(pid)) continue; seen.add(pid);
      try {
        const tty = await fs.readlink(`/proc/${pid}/fd/0`);
        if (/^\/dev\/pts\/\d+$/.test(tty)) {
          await new Promise(resolve => {
            const stty = spawn('stty', ['-F', tty, 'cols', String(cols), 'rows', String(rows)], { stdio: 'ignore' });
            stty.on('error', resolve); stty.on('close', resolve);
          });
          return;
        }
      } catch {}
      try { todo.push(...(await fs.readFile(`/proc/${pid}/task/${pid}/children`, 'utf8')).trim().split(/\s+/).filter(Boolean).map(Number)); } catch {}
    }
  }
  lines.on('line', line => {
    try {
      const message = JSON.parse(line);
      if (message.type === 'input' && typeof message.data === 'string') {
        if (!child.stdin.write(message.data)) { lines.pause(); child.stdin.once('drain', () => lines.resume()); }
      } else if (message.type === 'resize' && [message.cols, message.rows].every(n => Number.isInteger(n) && n >= 2 && n <= 500)) {
        resizing = resizing.then(() => resize(message.cols, message.rows)).catch(() => {});
      }
    } catch { child.kill('SIGTERM'); }
  });
  lines.on('close', () => child.stdin.end());
  child.stdin.on('error', () => {});
  child.on('close', () => lines.close());
  // script forwards termination to the shell in its separate PTY session.
  process.on('SIGINT', () => child.kill('SIGTERM'));
  process.on('SIGTERM', () => child.kill('SIGTERM'));
  return child;
}

async function main() {
  if (process.getuid && process.getuid() !== THANH_UID) throw fail('V3 worker must run as thanh, never root', 403);
  const mode = process.argv[2];
  if (mode === '--terminal' || mode === '--git-job') {
    const request = JSON.parse(Buffer.from(process.argv[3], 'base64url').toString('utf8'));
    let child;
    if (mode === '--terminal') {
      const { cwd } = await operation({ ...request, kind: 'directory' });
      if (![request.cols, request.rows].every(n => Number.isInteger(n) && n >= 2 && n <= 500)) throw fail('Invalid terminal size');
      child = await scriptTerminal(request, cwd);
      if (!child) {
        child = spawn('python3', ['-u', '-c', PTY, String(request.cols), String(request.rows)], { cwd, env: { ...process.env, TERM: 'xterm-256color', COLUMNS: String(request.cols), LINES: String(request.rows) }, stdio: ['pipe', 'inherit', 'inherit'] });
        process.stdin.pipe(child.stdin);
        child.stdin.on('error', () => {});
        // Python kills the shell's separate PTY session before the daemon's
        // process-group SIGKILL fallback fires.
        const stop = () => { child.kill('SIGTERM'); process.stdin.unpipe(child.stdin); child.stdin.end(); };
        process.on('SIGINT', stop); process.on('SIGTERM', stop);
      }
    } else {
      if (!['fetch', 'pull', 'push'].includes(request.action)) throw fail('Invalid Git job');
      const repo = await gitRepo(request.root, request.repo);
      const credentials = [];
      if (request.action === 'push') {
        const loggedIn = await new Promise(resolve => execFile('gh', ['auth', 'status', '--hostname', 'github.com'], { timeout: 5000, maxBuffer: 65536 }, error => resolve(!error)));
        if (loggedIn) credentials.push('-c', 'credential.https://github.com.helper=', '-c', 'credential.https://github.com.helper=!gh auth git-credential');
      }
      child = spawn('git', gitArgs(repo, [...credentials, request.action, ...(request.action === 'pull' ? ['--ff-only'] : [])]), { cwd: repo, env: gitEnv(repo), stdio: 'inherit' });
    }
    child.on('error', err => { process.stderr.write(err.message); process.exitCode = 1; });
    child.on('close', (code, signal) => { process.exitCode = signal ? 1 : code ?? 1; process.stdin.destroy(); });
    return;
  }
  let input = '';
  for await (const chunk of process.stdin) { input += chunk; if (input.length > 14 * 1024 * 1024) throw fail('Worker input too large', 413); }
  try { process.stdout.write(JSON.stringify({ value: await operation(JSON.parse(input)) })); }
  catch (err) { process.stdout.write(JSON.stringify({ error: err.message, status: err.status || ({ ENOENT: 404, EEXIST: 409, EACCES: 403, EPERM: 403 }[err.code] || 400) })); }
}
if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) main().catch(err => { process.stderr.write(err.message); process.exitCode = 1; });
