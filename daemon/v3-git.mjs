import fs from 'node:fs/promises';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { projectRoot, confined, relativePath, fail } from './v3-files.mjs';

// This module executes only after the worker has dropped privileges.
export async function gitRepo(root, value = '') {
  const repo = await confined(await projectRoot(root), value);
  const dot = await confined(repo, '.git');
  if (!(await fs.stat(dot)).isDirectory()) throw fail('Only repositories with an in-project .git directory are supported');
  for (const name of ['config', 'index', 'HEAD', 'objects', 'refs']) await confined(repo, `.git/${name}`, { missing: true });
  return repo;
}
export function gitArgs(repo, args) {
  return ['--no-pager', '--literal-pathspecs', '-c', 'core.quotepath=false', '-c', 'core.hooksPath=/dev/null', '-c', 'commit.gpgSign=false', '-c', 'core.fsmonitor=false', '-C', repo, ...args];
}
export function gitEnv(repo) {
  const env = { ...process.env, GIT_TERMINAL_PROMPT: '0', GIT_OPTIONAL_LOCKS: '0' };
  for (const key of Object.keys(env)) if (key.startsWith('GIT_') && !['GIT_TERMINAL_PROMPT', 'GIT_OPTIONAL_LOCKS'].includes(key)) delete env[key];
  return { ...env, GIT_DIR: path.join(repo, '.git'), GIT_WORK_TREE: repo };
}
export function runGit(repo, args, { cap = 4 * 1024 * 1024, truncate = false } = {}) {
  return new Promise((resolve, reject) => {
    const child = spawn('git', gitArgs(repo, args), { cwd: repo, env: gitEnv(repo), stdio: ['ignore', 'pipe', 'pipe'] });
    const chunks = []; let size = 0, stderr = '', exceeded = false;
    const timer = setTimeout(() => { child.kill('SIGKILL'); reject(fail('Git timed out', 504)); }, 20000);
    child.stdout.on('data', data => { if (size < cap) chunks.push(data.subarray(0, cap - size)); size += data.length; if (size > cap) { exceeded = true; if (!truncate) child.kill('SIGKILL'); } });
    child.stderr.on('data', data => { stderr = (stderr + data.toString()).slice(-4096); });
    child.on('error', err => { clearTimeout(timer); reject(err); });
    child.on('close', code => { clearTimeout(timer); if (exceeded && !truncate) reject(fail('Git output too large', 413)); else if (code) reject(fail(stderr.trim() || `Git exited ${code}`, 422)); else resolve(Buffer.concat(chunks).toString('utf8')); });
  });
}
export function parseStatus(text) {
  const result = { branch: '', upstream: null, ahead: 0, behind: 0, staged: [], unstaged: [], untracked: [], conflicts: [] };
  const records = text.split('\0');
  for (let i = 0; i < records.length; i++) {
    const line = records[i];
    if (line.startsWith('# branch.head ')) result.branch = line.slice(14);
    else if (line.startsWith('# branch.upstream ')) result.upstream = line.slice(18);
    else if (line.startsWith('# branch.ab ')) { const m = line.match(/\+(\d+) -(\d+)/); if (m) { result.ahead = Number(m[1]); result.behind = Number(m[2]); } }
    else if (line.startsWith('? ')) result.untracked.push({ path: line.slice(2), status: '?' });
    else if (/^[12u] /.test(line)) {
      const count = line[0] === '1' ? 8 : line[0] === '2' ? 9 : 10;
      const fields = line.split(' '), name = fields.slice(count).join(' '), xy = fields[1];
      const original = line[0] === '2' ? records[++i] : undefined;
      const entry = status => ({ path: name, status, ...(original === undefined ? {} : { originalPath: original }) });
      if (line[0] === 'u') result.conflicts.push(entry('U'));
      else { if (xy[0] !== '.') result.staged.push(entry(xy[0])); if (xy[1] !== '.') result.unstaged.push(entry(xy[1])); }
    }
  }
  return result;
}
export async function gitOperation(request) {
  if (request.action === 'repos') {
    const root = await projectRoot(request.root), repos = [];
    async function visit(rel, depth) {
      const dir = await confined(root, rel);
      try { await gitRepo(root, rel); repos.push({ path: rel, name: path.basename(dir) }); } catch {}
      if (depth === 2) return;
      for (const entry of await fs.readdir(dir, { withFileTypes: true })) if (entry.isDirectory() && !['.git', 'node_modules', '.turbo-trash'].includes(entry.name)) {
        try { await visit([rel, entry.name].filter(Boolean).join('/'), depth + 1); } catch {}
      }
    }
    await visit('', 0); return { repos };
  }
  const repo = await gitRepo(request.root, request.repo);
  const run = (args, config) => runGit(repo, args, config);
  if (request.action === 'validate') return { repo };
  if (request.action === 'status') return parseStatus(await run(['status', '--porcelain=v2', '--branch', '-z', '--untracked-files=all']));
  if (request.action === 'diff') {
    const rel = relativePath(request.path || '');
    if (rel) await confined(repo, rel, { missing: true });
    return await run(['diff', '--no-ext-diff', '--no-textconv', ...(request.staged ? ['--cached'] : []), '--', ...(rel ? [rel] : [])], { cap: 1024 * 1024, truncate: true });
  }
  if (['stage', 'unstage', 'discard'].includes(request.action)) {
    if (!Array.isArray(request.paths) || !request.paths.length || request.paths.length > 500) throw fail('paths must contain 1–500 relative paths');
    const paths = request.paths.map(p => relativePath(p, false));
    for (const rel of paths) { if (rel === '.git' || rel.startsWith('.git/')) throw fail('Cannot modify Git metadata'); await confined(repo, rel, { missing: true }); }
    if (request.action === 'stage') await run(['add', '--', ...paths]);
    if (request.action === 'unstage') {
      let hasHead = true; try { await run(['rev-parse', '--verify', 'HEAD']); } catch { hasHead = false; }
      await run(hasHead ? ['reset', 'HEAD', '--', ...paths] : ['rm', '--cached', '-r', '--', ...paths]);
    }
    if (request.action === 'discard') await run(['restore', '--worktree', '--', ...paths]);
    return { ok: true };
  }
  if (request.action === 'commit') {
    if (typeof request.message !== 'string' || !request.message.trim() || request.message.length > 10000 || request.message.includes('\0')) throw fail('Invalid commit message');
    await run(['commit', '-m', request.message]);
    return { ok: true, hash: (await run(['rev-parse', 'HEAD'])).trim() };
  }
  if (request.action === 'log') {
    const limit = request.limit === undefined ? 50 : Number(request.limit);
    if (!Number.isInteger(limit) || limit < 1 || limit > 200) throw fail('limit must be 1–200');
    let hasHead = true; try { await run(['rev-parse', '--verify', 'HEAD']); } catch { hasHead = false; }
    if (!hasHead) return [];
    const raw = await run(['log', `-${limit}`, '--date=iso-strict', '--format=%H%x00%s%x00%an%x00%aI%x00%D%x00']);
    const fields = raw.split('\0'), rows = [];
    for (let i = 0; i + 4 < fields.length; i += 5) rows.push({ hash: fields[i].trim(), subject: fields[i + 1], author: fields[i + 2], date: fields[i + 3], refs: fields[i + 4] });
    return rows;
  }
  if (request.action === 'show') {
    if (typeof request.hash !== 'string' || !/^[0-9a-f]{4,64}$/i.test(request.hash)) throw fail('Expected a commit hash');
    return await run(['show', '--no-ext-diff', '--no-textconv', '--format=fuller', request.hash, '--'], { cap: 1024 * 1024, truncate: true });
  }
  if (request.action === 'branches') {
    const raw = await run(['for-each-ref', '--format=%(refname:short)%00%(HEAD)%00%(upstream:short)%00%(objectname)', 'refs/heads', 'refs/remotes']);
    return raw.trim().split('\n').filter(Boolean).map(line => { const [name, head, upstream, hash] = line.split('\0'); return { name, current: head === '*', upstream: upstream || null, hash }; });
  }
  if (request.action === 'checkout') {
    if (typeof request.branch !== 'string' || request.branch.startsWith('-') || request.branch.length > 200 || /[\0\r\n]/.test(request.branch)) throw fail('Invalid branch');
    await run(['check-ref-format', '--branch', request.branch]);
    await run(['checkout', ...(request.create ? ['-b'] : []), request.branch, '--']);
    return { ok: true };
  }
  throw fail('Unknown Git action');
}
