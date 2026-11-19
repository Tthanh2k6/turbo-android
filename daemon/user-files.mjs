// This helper runs in a separate, unprivileged process on the device. Never list
// directories or follow user-controlled skill symlinks with the daemon's uid.
import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export async function userFileOperation({ operation, target, value, roots = [] }) {
  if (operation === 'directory' || operation === 'dirs') {
    const resolved = await fs.realpath(target);
    if (!(await fs.stat(resolved)).isDirectory()) throw new Error('Not a directory');
    await fs.access(resolved, 5);
    if (operation === 'directory') return resolved;
    const dirs = [];
    for (const entry of await fs.readdir(resolved, { withFileTypes: true })) {
      const child = path.join(resolved, entry.name);
      try {
        if (!(await fs.stat(child)).isDirectory()) continue;
        await fs.access(child, 5);
        dirs.push({ name: entry.name, path: child });
      } catch { /* Inaccessible entries are not disclosed. */ }
    }
    dirs.sort((a, b) => Number(a.name.startsWith('.')) - Number(b.name.startsWith('.')) || a.name.localeCompare(b.name));
    return { path: resolved, parent: path.dirname(resolved), dirs, roots };
  }
  if (operation === 'read') {
    try { return await fs.readFile(target, 'utf8'); }
    catch (err) { if (err.code === 'ENOENT') return null; throw err; }
  }
  if (operation === 'write') {
    await fs.mkdir(path.dirname(target), { recursive: true, mode: 0o700 });
    const temp = `${target}.${process.pid}.tmp`;
    await fs.writeFile(temp, value, { mode: 0o600 });
    await fs.rename(temp, target);
    return true;
  }
  if (operation === 'skills') {
    const found = [];
    async function visit(dir, agent, readOnly = false, disabled = false, depth = 0) {
      if (depth > 8) return;
      let entries;
      try { entries = await fs.readdir(dir, { withFileTypes: true }); } catch { return; }
      for (const entry of entries) {
        // Skip hidden folders such as .git and the CLI's .trash of deleted skills.
        if (!entry.isDirectory() || entry.name.startsWith('.')) continue;
        const folder = path.join(dir, entry.name);
        const off = disabled || entry.name.endsWith('.disabled');
        try {
          const text = await fs.readFile(path.join(folder, 'SKILL.md'), 'utf8');
          const front = text.match(/^---\r?\n([\s\S]*?)\r?\n---/u)?.[1] || '';
          const field = key => {
            const match = front.match(new RegExp(`^${key}:[ \\t]*(.*)(?:\\r?\\n((?:[ \\t]+[^\\r\\n]*(?:\\r?\\n|$))*))?`, 'm'));
            if (!match) return '';
            if (/^[>|][-+]?$/.test(match[1])) return (match[2] || '').trim().split(/\r?\n/).map(line => line.trim()).join(match[1].startsWith('>') ? ' ' : '\n');
            return match[1].replace(/^["']|["']$/g, '');
          };
          found.push({
            name: field('name') || entry.name.replace(/\.disabled$/, ''),
            description: field('description'),
            agent,
            path: folder,
            enabled: !off,
            ...(readOnly ? { readOnly: true } : {})
          });
        } catch { await visit(folder, agent, readOnly, off, depth + 1); }
      }
    }
    for (const root of roots) await visit(root.path, root.agent, Boolean(root.readOnly));
    return found;
  }
  if (['skill-toggle', 'skill-delete', 'skill-destination'].includes(operation)) {
    const absolute = path.resolve(target);
    let safe = false;
    for (const root of roots) {
      if (root.readOnly) {
        try {
          const realRoot = await fs.realpath(root.path);
          const relative = path.relative(realRoot, absolute);
          if (relative && !relative.startsWith('..') && !path.isAbsolute(relative)) {
            throw new Error('Antigravity skills are read-only');
          }
        } catch (err) {
          if (err.message === 'Antigravity skills are read-only') throw err;
        }
        continue;
      }
      await fs.mkdir(root.path, { recursive: true });
      const realRoot = await fs.realpath(root.path);
      const relative = path.relative(realRoot, absolute);
      if (!relative || relative.startsWith('..') || path.isAbsolute(relative)) continue;
      // Reject symlinks in every component, including the skill itself.
      let cursor = realRoot;
      for (const segment of relative.split(path.sep)) {
        cursor = path.join(cursor, segment);
        try { if ((await fs.lstat(cursor)).isSymbolicLink()) throw new Error('Symlink skill paths are forbidden'); }
        catch (err) { if (err.code !== 'ENOENT') throw err; }
      }
      safe = true;
    }
    if (!safe) throw new Error('Skill path must be inside a skill root');
    if (operation === 'skill-destination') {
      try { await fs.lstat(absolute); } catch (err) { if (err.code === 'ENOENT') return absolute; throw err; }
      throw new Error('Skill destination already exists');
    }
    if (!(await fs.stat(absolute)).isDirectory()) throw new Error('Not a skill directory');
    await fs.access(path.join(absolute, 'SKILL.md'));
    if (operation === 'skill-delete') { await fs.rm(absolute, { recursive: true }); return { ok: true }; }
    const destination = value ? absolute.replace(/\.disabled$/, '') : absolute.endsWith('.disabled') ? absolute : `${absolute}.disabled`;
    if (destination !== absolute) {
      try { await fs.lstat(destination); throw new Error('Skill destination already exists'); }
      catch (err) { if (err.code !== 'ENOENT') throw err; }
      await fs.rename(absolute, destination);
    }
    return { path: destination, enabled: value };
  }
  throw new Error('Unknown file operation');
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    let input = '';
    for await (const chunk of process.stdin) input += chunk;
    process.stdout.write(JSON.stringify(await userFileOperation(JSON.parse(input))));
  } catch (err) { process.stderr.write(err.message); process.exitCode = 1; }
}
