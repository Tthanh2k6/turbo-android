// Imported only by the unprivileged worker (or explicitly by local tests).
import fs from 'node:fs/promises';
import { constants, realpathSync } from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

export const fail = (message, status = 400) => Object.assign(new Error(message), { status });
export const TEXT_LIMIT = 2 * 1024 * 1024;
// Files the app can show in its own viewers (images, PDF, Office documents).
export const RAW_TYPES = {
  '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.webp': 'image/webp', '.gif': 'image/gif',
  '.bmp': 'image/bmp', '.svg': 'image/svg+xml', '.ico': 'image/x-icon', '.heic': 'image/heic',
  '.pdf': 'application/pdf',
  '.docx': 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  '.xlsx': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  '.pptx': 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
  '.odt': 'application/vnd.oasis.opendocument.text', '.ods': 'application/vnd.oasis.opendocument.spreadsheet',
  '.csv': 'text/csv', '.tsv': 'text/tab-separated-values'
};
export function relativePath(value = '', allowRoot = true) {
  if (typeof value !== 'string' || value.length > 4096 || /[\0\r\n\\:]/.test(value) || path.isAbsolute(value) || path.win32.isAbsolute(value) || value.split('/').includes('..')) throw fail('Expected a project-relative path without traversal');
  const parts = value.split('/').filter(p => p && p !== '.');
  if (!allowRoot && !parts.length) throw fail('Project root cannot be modified');
  return parts.join('/');
}
function resolvedReal(value) {
  const resolved = path.resolve(value);
  try { return realpathSync(resolved); } catch { return resolved; }
}
function isWithin(parent, child) {
  const rel = path.relative(parent, child);
  return rel === '' || (rel !== '..' && !rel.startsWith(`..${path.sep}`) && !path.isAbsolute(rel));
}
/**
 * Daemon-side gate for an explicit `root`: after path.resolve + realpath it must be one of the
 * known project roots (default cwd, saved projects, session cwds) or a directory inside one.
 * Stops `root=/etc` style requests before they reach the worker.
 */
export function assertKnownRoot(root, projectRoots = []) {
  if (typeof root !== 'string' || !path.isAbsolute(root) || /[\0\r\n]/.test(root) || root.split(/[\\/]/).includes('..')) {
    throw fail('root must be an absolute project directory');
  }
  const target = resolvedReal(root);
  const known = projectRoots.filter(candidate => typeof candidate === 'string' && path.isAbsolute(candidate));
  if (!known.some(candidate => isWithin(resolvedReal(candidate), target))) {
    throw fail('root must be a known project directory', 403);
  }
  return root;
}
export async function projectRoot(root) {
  if (typeof root !== 'string' || !path.isAbsolute(root) || /[\0\r\n]/.test(root) || root.split(/[\\/]/).includes('..')) throw fail('Invalid project root');
  let cursor = path.parse(root).root;
  for (const part of root.slice(cursor.length).split(/[\\/]/).filter(Boolean)) {
    cursor = path.join(cursor, part);
    if ((await fs.lstat(cursor)).isSymbolicLink()) throw fail('Symlink project roots are forbidden', 403);
  }
  const real = await fs.realpath(root);
  if (!(await fs.stat(real)).isDirectory()) throw fail('Project root must be a directory');
  await fs.access(real, constants.R_OK | constants.X_OK);
  return real;
}
export async function confined(root, value = '', { missing = false, leafLink = false } = {}) {
  const rel = relativePath(value), parts = rel.split('/').filter(Boolean);
  let cursor = root;
  for (let i = 0; i < parts.length; i++) {
    cursor = path.join(cursor, parts[i]);
    try {
      const stat = await fs.lstat(cursor);
      if (stat.isSymbolicLink()) {
        if (leafLink && i === parts.length - 1) return cursor;
        throw fail('Symlink paths are forbidden', 403);
      }
    } catch (err) {
      if (!(missing && err.code === 'ENOENT')) throw err;
      // Git must accept deleted files whose parent directory is also gone.
      // Creation still fails naturally if its parent does not exist.
      return path.join(cursor, ...parts.slice(i + 1));
    }
  }
  return cursor;
}
export async function readRegular(target, limit = TEXT_LIMIT) {
  const handle = await fs.open(target, constants.O_RDONLY | (constants.O_NOFOLLOW || 0));
  try {
    const stat = await handle.stat();
    if (!stat.isFile()) throw fail('Not a regular file');
    if (stat.size > limit) return { stat, bytes: null };
    // Bounded reads also handle a file growing after fstat.
    const bytes = Buffer.alloc(Math.min(stat.size + 1, limit + 1));
    let n = 0;
    while (n < bytes.length) { const read = await handle.read(bytes, n, bytes.length - n, n); if (!read.bytesRead) break; n += read.bytesRead; }
    return { stat, bytes: n > limit ? null : bytes.subarray(0, n) };
  } finally { await handle.close(); }
}
export function utf8(bytes) {
  if (!bytes || bytes.includes(0)) return null;
  try { return new TextDecoder('utf-8', { fatal: true }).decode(bytes); } catch { return null; }
}
export async function fileOperation(request) {
  const root = await projectRoot(request.root), rel = relativePath(request.path);
  const target = await confined(root, rel, { missing: request.action === 'create' });
  const metadata = stat => ({ path: rel, size: stat.size, mtime: stat.mtimeMs });
  if (request.action === 'tree') {
    const entries = [];
    for (const name of await fs.readdir(target)) {
      const child = path.join(target, name);
      try {
        const stat = await fs.lstat(child);
        if (!stat.isSymbolicLink()) await fs.access(child, constants.R_OK);
        if (!stat.isFile() && !stat.isDirectory() && !stat.isSymbolicLink()) continue;
        entries.push({ name, path: [rel, name].filter(Boolean).join('/'), type: stat.isSymbolicLink() ? 'symlink' : stat.isDirectory() ? 'dir' : 'file', size: stat.size, mtime: stat.mtimeMs });
      } catch { /* Do not expose inaccessible entries. */ }
    }
    entries.sort((a, b) => Number(b.type === 'dir') - Number(a.type === 'dir') || Number(a.name.startsWith('.')) - Number(b.name.startsWith('.')) || a.name.localeCompare(b.name));
    return { path: rel, entries };
  }
  if (request.action === 'content' || request.action === 'raw') {
    const { stat, bytes } = await readRegular(target, request.action === 'raw' ? 32 * 1024 * 1024 : TEXT_LIMIT);
    if (request.action === 'raw') {
      if (!bytes) throw fail('File exceeds 32 MB', 413);
      const mime = RAW_TYPES[path.extname(rel).toLowerCase()];
      if (!mime) throw fail('Unsupported file type for the viewer', 415);
      return { mime, data: bytes.toString('base64') };
    }
    const text = utf8(bytes);
    return { ...metadata(stat), encoding: text === null ? 'binary' : 'utf8', ...(text === null ? {} : { text }) };
  }
  if (request.action === 'save') {
    relativePath(rel, false);
    if (typeof request.text !== 'string' || Buffer.byteLength(request.text) > TEXT_LIMIT) throw fail('Text exceeds 2 MB or is invalid', 413);
    if (typeof request.expectedMtime !== 'number' || !Number.isFinite(request.expectedMtime)) throw fail('expectedMtime is required');
    const stat = await fs.lstat(target);
    if (!stat.isFile() || stat.nlink > 1) throw fail('Only regular, non-hardlinked files can be edited', 403);
    if (stat.mtimeMs !== request.expectedMtime) throw fail('File changed since it was read', 409);
    const temp = path.join(path.dirname(target), `.turbo-save-${crypto.randomUUID()}`);
    try {
      await fs.writeFile(temp, request.text, { flag: 'wx', mode: stat.mode & 0o777 });
      const current = await fs.lstat(await confined(root, rel));
      if (current.mtimeMs !== stat.mtimeMs || current.ino !== stat.ino || current.size !== stat.size) throw fail('File changed since it was read', 409);
      await fs.rename(temp, target);
    } finally { await fs.rm(temp, { force: true }); }
    return { ...metadata(await fs.stat(target)), encoding: 'utf8', text: request.text };
  }
  if (request.action === 'create') {
    relativePath(rel, false);
    if (!['file', 'dir'].includes(request.type)) throw fail('type must be file or dir');
    // "notes/todo.md" in a project without notes/: create the missing parents (confined()
    // already refused any symlink on the existing part of the path).
    await fs.mkdir(path.dirname(target), { recursive: true });
    if (request.type === 'dir') await fs.mkdir(target);
    else if (request.type === 'file') await fs.writeFile(target, '', { flag: 'wx' });
    else throw fail('type must be file or dir');
    return { ok: true, path: rel };
  }
  if (request.action === 'rename') {
    relativePath(rel, false);
    const to = relativePath(request.to, false), destination = await confined(root, to, { missing: true });
    try { await fs.lstat(destination); throw fail('Destination exists', 409); } catch (err) { if (err.code !== 'ENOENT') throw err; }
    await fs.rename(target, destination);
    return { ok: true, path: to };
  }
  if (request.action === 'delete') {
    relativePath(rel, false);
    if (rel === '.turbo-trash' || rel.startsWith('.turbo-trash/')) throw fail('Trash is managed by the daemon');
    if (request.permanent) { await fs.rm(target, { recursive: true }); return { ok: true, path: rel, trashedTo: null }; }
    const trash = await confined(root, '.turbo-trash', { missing: true });
    await fs.mkdir(trash, { recursive: true });
    const trashedTo = `.turbo-trash/${crypto.randomUUID()}-${path.basename(target)}`;
    await fs.rename(target, await confined(root, trashedTo, { missing: true }));
    return { ok: true, path: rel, trashedTo };
  }
  if (request.action === 'search') {
    if (typeof request.q !== 'string' || !request.q || request.q.length > 500 || !['name', 'content'].includes(request.mode)) throw fail('Invalid search query or mode');
    const hits = [], needle = request.q.toLocaleLowerCase(); let visited = 0, truncated = false;
    async function visit(dir, prefix = '', depth = 0) {
      if (depth > 30) { truncated = true; return; }
      for (const item of await fs.readdir(dir, { withFileTypes: true })) {
        if (hits.length >= 200 || ++visited > 20000) { truncated = true; return; }
        if (item.isSymbolicLink() || ['.git', 'node_modules', '.turbo-trash'].includes(item.name)) continue;
        const name = [prefix, item.name].filter(Boolean).join('/');
        if (request.mode === 'name' && item.name.toLocaleLowerCase().includes(needle)) hits.push({ path: name });
        try {
          if (item.isDirectory()) await visit(await confined(root, name), name, depth + 1);
          else if (item.isFile() && request.mode === 'content') {
            const text = utf8((await readRegular(await confined(root, name))).bytes);
            if (text !== null) for (const [index, line] of text.split(/\r?\n/).entries()) {
              const column = line.toLocaleLowerCase().indexOf(needle);
              if (column !== -1) { if (hits.length >= 200) { truncated = true; break; } hits.push({ path: name, line: index + 1, column: column + 1, text: line.slice(0, 2000) }); }
            }
          }
        } catch { /* Unreadable files do not stop search. */ }
      }
    }
    await visit(root);
    return { hits, truncated };
  }
  throw fail('Unknown file action');
}
