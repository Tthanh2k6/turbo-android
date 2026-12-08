import crypto from 'node:crypto';
import fsSync, { constants as fsConstants } from 'node:fs';
import fs from 'node:fs/promises';
import http from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnAsThanh, stopProcess, THANH_HOME, THANH_UID } from './adapters/base.mjs';
import { oneLine } from './agent-policy.mjs';
import { AGENT_IDS } from './mcp-registry.mjs';
import { fail, relativePath, projectRoot, confined, readRegular, utf8, TEXT_LIMIT } from './v3-files.mjs';
import { listeningPorts } from './v3-system.mjs';
import { codexEvents, rateLimits, claudeLimitsFrom, agyLimitsFrom } from './v3-usage.mjs';

const self = fileURLToPath(import.meta.url);
export const EDIT_TOOLS = new Set(['Edit', 'Write', 'MultiEdit', 'NotebookEdit']);
export const BLOCKED_PREVIEW_PORTS = new Set([8765, 9222, 9224]);
export const DEFAULT_SNAPSHOT_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000;
export const DEFAULT_SNAPSHOT_MAX_BYTES = 500 * 1024 * 1024;
const SNAPSHOT_FILE_LIMIT = 8 * 1024 * 1024;
const STRIPPED_PROXY_HEADERS = new Set([
  'authorization',
  'proxy-authorization',
  'cookie',
  'x-turbo-session',
  'x-turbo-token'
]);

function splitLines(text) {
  if (!text) return [];
  const normalized = String(text).replace(/\r\n/g, '\n');
  const lines = normalized.split('\n');
  if (lines.at(-1) === '') lines.pop();
  return lines;
}

export function countDiffStats(diffText = '') {
  let added = 0;
  let removed = 0;
  for (const line of String(diffText).split(/\r?\n/)) {
    if (line.startsWith('+') && !line.startsWith('+++')) added++;
    else if (line.startsWith('-') && !line.startsWith('---')) removed++;
  }
  return { added, removed };
}

function lcsDiffOps(oldLines, newLines) {
  let start = 0;
  while (start < oldLines.length && start < newLines.length && oldLines[start] === newLines[start]) {
    start++;
  }
  let oldEnd = oldLines.length - 1;
  let newEnd = newLines.length - 1;
  while (oldEnd >= start && newEnd >= start && oldLines[oldEnd] === newLines[newEnd]) {
    oldEnd--;
    newEnd--;
  }

  const ops = [];
  for (let i = 0; i < start; i++) {
    ops.push({ type: 'equal', line: oldLines[i], oldLine: i + 1, newLine: i + 1 });
  }

  const midOld = oldLines.slice(start, oldEnd + 1);
  const midNew = newLines.slice(start, newEnd + 1);
  const m = midOld.length;
  const n = midNew.length;

  if (m === 0 && n === 0) {
    // nothing in middle
  } else if (m * n > 2_500_000) {
    for (let i = 0; i < m; i++) {
      ops.push({ type: 'delete', line: midOld[i], oldLine: start + i + 1, newLine: start + 1 });
    }
    for (let j = 0; j < n; j++) {
      ops.push({ type: 'insert', line: midNew[j], oldLine: start + m + 1, newLine: start + j + 1 });
    }
  } else {
    const dp = Array.from({ length: m + 1 }, () => new Int32Array(n + 1));
    for (let i = m - 1; i >= 0; i--) {
      for (let j = n - 1; j >= 0; j--) {
        if (midOld[i] === midNew[j]) dp[i][j] = dp[i + 1][j + 1] + 1;
        else dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
      }
    }
    let i = 0;
    let j = 0;
    while (i < m && j < n) {
      if (midOld[i] === midNew[j]) {
        ops.push({ type: 'equal', line: midOld[i], oldLine: start + i + 1, newLine: start + j + 1 });
        i++;
        j++;
      } else if (dp[i + 1][j] >= dp[i][j + 1]) {
        ops.push({ type: 'delete', line: midOld[i], oldLine: start + i + 1, newLine: start + j + 1 });
        i++;
      } else {
        ops.push({ type: 'insert', line: midNew[j], oldLine: start + i + 1, newLine: start + j + 1 });
        j++;
      }
    }
    while (i < m) {
      ops.push({ type: 'delete', line: midOld[i], oldLine: start + i + 1, newLine: start + j + 1 });
      i++;
    }
    while (j < n) {
      ops.push({ type: 'insert', line: midNew[j], oldLine: start + i + 1, newLine: start + j + 1 });
      j++;
    }
  }

  const suffixLen = oldLines.length - 1 - oldEnd;
  for (let k = 1; k <= suffixLen; k++) {
    ops.push({
      type: 'equal',
      line: oldLines[oldEnd + k],
      oldLine: oldEnd + k + 1,
      newLine: newEnd + k + 1
    });
  }
  return ops;
}

export function computeUnifiedDiff(relPath, beforeText, afterText, { beforeExists = true, afterExists = true, context = 3 } = {}) {
  const oldLines = beforeExists ? splitLines(beforeText) : [];
  const newLines = afterExists ? splitLines(afterText) : [];
  const ops = lcsDiffOps(oldLines, newLines);

  const changeIndices = [];
  for (let i = 0; i < ops.length; i++) {
    if (ops[i].type !== 'equal') changeIndices.push(i);
  }
  if (!changeIndices.length && beforeExists === afterExists) {
    return { diff: '', added: 0, removed: 0 };
  }

  const hunks = [];
  if (!changeIndices.length) {
    hunks.push([0, ops.length - 1]);
  } else {
    let hunkStart = Math.max(0, changeIndices[0] - context);
    let hunkEnd = Math.min(ops.length - 1, changeIndices[0] + context);
    for (let k = 1; k < changeIndices.length; k++) {
      const idx = changeIndices[k];
      const nextStart = Math.max(0, idx - context);
      const nextEnd = Math.min(ops.length - 1, idx + context);
      if (nextStart <= hunkEnd + 1) {
        hunkEnd = nextEnd;
      } else {
        hunks.push([hunkStart, hunkEnd]);
        hunkStart = nextStart;
        hunkEnd = nextEnd;
      }
    }
    hunks.push([hunkStart, hunkEnd]);
  }

  const oldHeader = beforeExists ? `--- a/${relPath}` : '--- /dev/null';
  const newHeader = afterExists ? `+++ b/${relPath}` : '+++ /dev/null';
  const out = [oldHeader, newHeader];
  let added = 0;
  let removed = 0;

  for (const [startIdx, endIdx] of hunks) {
    if (ops.length === 0) {
      out.push('@@ -0,0 +0,0 @@');
      continue;
    }
    const slice = ops.slice(startIdx, endIdx + 1);
    const oldCount = slice.filter(op => op.type === 'equal' || op.type === 'delete').length;
    const newCount = slice.filter(op => op.type === 'equal' || op.type === 'insert').length;
    const firstOld = slice.find(op => op.type === 'equal' || op.type === 'delete');
    const firstNew = slice.find(op => op.type === 'equal' || op.type === 'insert');
    const oldStart = oldCount === 0 ? 0 : (firstOld ? firstOld.oldLine : 1);
    const newStart = newCount === 0 ? 0 : (firstNew ? firstNew.newLine : 1);
    out.push(`@@ -${oldStart},${oldCount} +${newStart},${newCount} @@`);
    for (const op of slice) {
      if (op.type === 'equal') out.push(` ${op.line}`);
      else if (op.type === 'delete') {
        removed++;
        out.push(`-${op.line}`);
      } else if (op.type === 'insert') {
        added++;
        out.push(`+${op.line}`);
      }
    }
  }

  return { diff: out.join('\n'), added, removed };
}

function normalizeProjectRelPath(root, rawPath) {
  if (typeof rawPath !== 'string' || !rawPath.trim()) throw fail('Invalid file path');
  let candidate = rawPath.trim();
  if (path.isAbsolute(candidate) || path.win32.isAbsolute(candidate)) {
    if (candidate.split(/[\\/]/).includes('..')) throw fail('Traversal is forbidden');
    const rel = path.relative(root, candidate).split(path.sep).join('/');
    if (!rel || rel.startsWith('..') || path.isAbsolute(rel)) {
      throw fail('Path is outside project root', 403);
    }
    candidate = rel;
  } else {
    candidate = candidate.replace(/^\.\/+/, '');
  }
  return relativePath(candidate, false);
}

function readSnapshotSync(rawRoot, rawPath) {
  if (typeof rawRoot !== 'string' || !path.isAbsolute(rawRoot) || /[\0\r\n]/.test(rawRoot) || rawRoot.split(/[\\/]/).includes('..')) {
    throw fail('Invalid project root');
  }
  let cursor = path.parse(rawRoot).root;
  for (const part of rawRoot.slice(cursor.length).split(/[\\/]/).filter(Boolean)) {
    cursor = path.join(cursor, part);
    if (fsSync.lstatSync(cursor).isSymbolicLink()) throw fail('Symlink project roots are forbidden', 403);
  }
  const root = fsSync.realpathSync(rawRoot);
  if (!fsSync.statSync(root).isDirectory()) throw fail('Project root must be a directory');

  const rel = normalizeProjectRelPath(root, rawPath);
  const parts = rel.split('/').filter(Boolean);
  let target = root;
  for (let i = 0; i < parts.length; i++) {
    target = path.join(target, parts[i]);
    try {
      const st = fsSync.lstatSync(target);
      if (st.isSymbolicLink()) throw fail('Symlink paths are forbidden', 403);
    } catch (err) {
      if (err.code === 'ENOENT') {
        for (let j = i + 1; j < parts.length; j++) target = path.join(target, parts[j]);
        return { path: rel, exists: false, dataBase64: '' };
      }
      throw err;
    }
  }

  let st;
  try {
    st = fsSync.lstatSync(target);
  } catch (err) {
    if (err.code === 'ENOENT') return { path: rel, exists: false, dataBase64: '' };
    throw err;
  }
  if (st.isSymbolicLink()) throw fail('Symlink paths are forbidden', 403);
  if (!st.isFile()) throw fail('Not a regular file');
  if (st.size > SNAPSHOT_FILE_LIMIT) throw fail('File exceeds snapshot size limit', 413);
  const bytes = fsSync.readFileSync(target);
  return { path: rel, exists: true, dataBase64: bytes.toString('base64') };
}

async function readSnapshotAsThanh(rawRoot, rawPath) {
  const root = await projectRoot(rawRoot);
  const rel = normalizeProjectRelPath(root, rawPath);
  const target = await confined(root, rel, { missing: true });
  let stat;
  try {
    stat = await fs.lstat(target);
  } catch (err) {
    if (err.code === 'ENOENT') return { path: rel, exists: false, dataBase64: '' };
    throw err;
  }
  if (stat.isSymbolicLink()) throw fail('Symlink paths are forbidden', 403);
  if (!stat.isFile()) throw fail('Not a regular file');
  const { bytes } = await readRegular(target, SNAPSHOT_FILE_LIMIT);
  if (!bytes) throw fail('File exceeds snapshot size limit', 413);
  return { path: rel, exists: true, dataBase64: bytes.toString('base64') };
}

async function revertSnapshotAsThanh(request) {
  const root = await projectRoot(request.root);
  const rel = normalizeProjectRelPath(root, request.path);
  const target = await confined(root, rel, { missing: true });

  const beforeExists = Boolean(request.beforeExists);
  const afterExists = Boolean(request.afterExists);
  const beforeBytes = beforeExists ? Buffer.from(String(request.beforeBase64 || ''), 'base64') : Buffer.alloc(0);
  const afterBytes = afterExists ? Buffer.from(String(request.afterBase64 || ''), 'base64') : Buffer.alloc(0);

  let currentExists = false;
  let currentBytes = Buffer.alloc(0);
  let currentStat = null;
  try {
    currentStat = await fs.lstat(target);
    if (currentStat.isSymbolicLink()) throw fail('Symlink paths are forbidden', 403);
    if (!currentStat.isFile() || currentStat.nlink > 1) {
      throw fail('Only regular, non-hardlinked files can be reverted', 403);
    }
    const read = await readRegular(target, SNAPSHOT_FILE_LIMIT);
    if (!read.bytes) throw fail('File exceeds snapshot size limit', 413);
    currentExists = true;
    currentBytes = read.bytes;
  } catch (err) {
    if (err.code !== 'ENOENT') throw err;
  }

  const matchesAfter =
    currentExists === afterExists &&
    (!afterExists || Buffer.compare(currentBytes, afterBytes) === 0);

  if (!matchesAfter) {
    const afterText = utf8(afterBytes) ?? '';
    const currentText = utf8(currentBytes) ?? '';
    const { diff } = computeUnifiedDiff(rel, afterText, currentText, {
      beforeExists: afterExists,
      afterExists: currentExists
    });
    return {
      conflict: true,
      path: rel,
      diff
    };
  }

  if (!beforeExists) {
    if (currentExists) {
      await fs.rm(target, { force: true });
    }
    return { conflict: false, path: rel, restored: 'deleted' };
  }

  if (beforeBytes.length > TEXT_LIMIT && utf8(beforeBytes) !== null) {
    throw fail('Snapshot exceeds file size limit', 413);
  }

  const parentDir = path.dirname(target);
  await fs.mkdir(parentDir, { recursive: true });
  const parentStat = await fs.lstat(parentDir);
  if (parentStat.isSymbolicLink() || !parentStat.isDirectory()) {
    throw fail('Symlink paths are forbidden', 403);
  }
  const temp = path.join(parentDir, `.turbo-revert-${crypto.randomUUID()}`);
  const mode = currentStat ? (currentStat.mode & 0o777) : 0o600;
  try {
    await fs.writeFile(temp, beforeBytes, { flag: 'wx', mode });
    const recheck = await confined(root, rel, { missing: true });
    try {
      const latest = await fs.lstat(recheck);
      if (latest.isSymbolicLink() || !latest.isFile() || latest.nlink > 1) {
        throw fail('Only regular, non-hardlinked files can be reverted', 403);
      }
      if (!currentStat || latest.ino !== currentStat.ino || latest.mtimeMs !== currentStat.mtimeMs || latest.size !== currentStat.size) {
        throw fail('File changed during revert', 409);
      }
    } catch (err) {
      if (err.code === 'ENOENT') {
        if (currentExists) throw fail('File changed during revert', 409);
      } else {
        throw err;
      }
    }
    await fs.rename(temp, target);
  } finally {
    await fs.rm(temp, { force: true });
  }
  return { conflict: false, path: rel, restored: 'written' };
}

async function readCodexLimitsAsThanh(rawHome) {
  let home;
  try {
    home = await projectRoot(rawHome);
  } catch {
    return { capturedAt: null, limits: [] };
  }
  let sessionsRoot;
  try {
    sessionsRoot = await confined(home, '.codex/sessions');
  } catch {
    return { capturedAt: null, limits: [] };
  }

  let latest = null;
  let scanned = 0;
  async function visit(rel = '', depth = 0) {
    if (depth > 15 || scanned > 5000) return;
    let dir;
    try {
      dir = await confined(sessionsRoot, rel);
    } catch {
      return;
    }
    let entries;
    try {
      entries = await fs.readdir(dir, { withFileTypes: true });
    } catch {
      return;
    }
    for (const entry of entries) {
      if (++scanned > 5000) return;
      if (entry.isSymbolicLink()) continue;
      const childRel = [rel, entry.name].filter(Boolean).join('/');
      if (entry.isDirectory()) {
        await visit(childRel, depth + 1);
      } else if (entry.isFile() && /^rollout-.*\.jsonl$/.test(entry.name)) {
        try {
          const target = await confined(sessionsRoot, childRel);
          const { bytes } = await readRegular(target, 32 * 1024 * 1024);
          if (!bytes) continue;
          const rows = bytes.toString('utf8').split('\n').flatMap(line => {
            try { return [JSON.parse(line)]; } catch { return []; }
          });
          const parsed = codexEvents(rows);
          if (parsed.latest && (!latest || String(parsed.latest.timestamp) >= String(latest.timestamp))) {
            latest = parsed.latest;
          }
        } catch {}
      }
    }
  }
  await visit();
  return {
    capturedAt: latest?.timestamp || null,
    limits: latest?.value ? rateLimits(latest.value) : []
  };
}

export async function operation(request) {
  if (request.kind === 'snapshot_read') {
    return readSnapshotAsThanh(request.root, request.path);
  }
  if (request.kind === 'revert') {
    return revertSnapshotAsThanh(request);
  }
  if (request.kind === 'codex_limits') {
    return readCodexLimitsAsThanh(request.home);
  }
  if (request.kind === 'ports') {
    return listeningPorts();
  }
  throw fail('Unknown v5 worker operation');
}

export const v5Operation = operation;

function parseCronField(fieldStr, min, max, isDow = false) {
  const allowed = new Set();
  const parts = String(fieldStr).split(',');
  if (!parts.length) throw fail('Invalid cron expression');

  for (const part of parts) {
    if (!part) throw fail('Invalid cron expression');
    const [rangePart, stepPart, ...extra] = part.split('/');
    if (extra.length) throw fail('Invalid cron expression');
    let step = 1;
    if (stepPart !== undefined) {
      if (!/^\d+$/.test(stepPart)) throw fail('Invalid cron step');
      step = Number(stepPart);
      if (step <= 0) throw fail('Invalid cron step');
    }

    let start = min;
    let end = max;
    if (rangePart === '*') {
      // full range
    } else if (/^\d+$/.test(rangePart)) {
      const val = Number(rangePart);
      start = val;
      end = stepPart !== undefined ? max : val;
    } else {
      const m = rangePart.match(/^(\d+)-(\d+)$/);
      if (!m) throw fail('Invalid cron field');
      start = Number(m[1]);
      end = Number(m[2]);
    }

    const effectiveMax = isDow ? 7 : max;
    if (start < min || end > effectiveMax || start > end) {
      throw fail('Cron value out of range');
    }
    for (let v = start; v <= end; v += step) {
      allowed.add(isDow && v === 7 ? 0 : v);
    }
  }
  if (!allowed.size) throw fail('Invalid cron field');
  return allowed;
}

export function parseCronExpression(expr) {
  if (typeof expr !== 'string') throw fail('cron must be a 5-field string');
  const fields = expr.trim().split(/\s+/);
  if (fields.length !== 5) throw fail('cron must have exactly 5 fields');
  return {
    minute: parseCronField(fields[0], 0, 59),
    hour: parseCronField(fields[1], 0, 23),
    dayOfMonth: parseCronField(fields[2], 1, 31),
    month: parseCronField(fields[3], 1, 12),
    dayOfWeek: parseCronField(fields[4], 0, 6, true),
    domWildcard: fields[2] === '*',
    dowWildcard: fields[4] === '*'
  };
}

// Convert epoch ms to Asia/Ho_Chi_Minh local date components (UTC+7).
export function toHoChiMinhParts(ms) {
  const vnDate = new Date(ms + 7 * 3600 * 1000);
  const year = vnDate.getUTCFullYear();
  const month = vnDate.getUTCMonth() + 1;
  const dayOfMonth = vnDate.getUTCDate();
  const dayOfWeek = vnDate.getUTCDay();
  const hour = vnDate.getUTCHours();
  const minute = vnDate.getUTCMinutes();
  const pad = n => String(n).padStart(2, '0');
  const slotKey = `${year}-${pad(month)}-${pad(dayOfMonth)}T${pad(hour)}:${pad(minute)}`;
  return { year, month, dayOfMonth, dayOfWeek, hour, minute, slotKey };
}

export function cronMatches(expr, ms) {
  const parsed = typeof expr === 'string' ? parseCronExpression(expr) : expr;
  const parts = toHoChiMinhParts(ms);
  if (!parsed.minute.has(parts.minute)) return false;
  if (!parsed.hour.has(parts.hour)) return false;
  if (!parsed.month.has(parts.month)) return false;
  const domMatch = parsed.dayOfMonth.has(parts.dayOfMonth);
  const dowMatch = parsed.dayOfWeek.has(parts.dayOfWeek);
  if (!parsed.domWildcard && !parsed.dowWildcard) {
    return domMatch || dowMatch;
  }
  return domMatch && dowMatch;
}

export function extractTargetPaths(tool, input = {}) {
  if (!input || typeof input !== 'object') return [];
  if (Array.isArray(input.changes) && input.changes.length) {
    return input.changes
      .map(c => (c && typeof c === 'object' ? (c.path || c.file_path) : ''))
      .filter(p => typeof p === 'string' && p.trim());
  }
  const single =
    input.file_path ??
    input.notebook_path ??
    input.path ??
    input.Path ??
    input.TargetFile ??
    '';
  return typeof single === 'string' && single.trim() ? [single.trim()] : [];
}

function readJsonFile(file, fallback) {
  try {
    return JSON.parse(fsSync.readFileSync(file, 'utf8'));
  } catch (err) {
    if (err.code === 'ENOENT') return fallback;
    throw err;
  }
}

function writeJsonAtomic(file, value) {
  fsSync.mkdirSync(path.dirname(file), { recursive: true, mode: 0o700 });
  const temp = `${file}.${process.pid}.${crypto.randomUUID().slice(0, 8)}.tmp`;
  fsSync.writeFileSync(temp, `${JSON.stringify(value, null, 2)}\n`, { mode: 0o600 });
  fsSync.renameSync(temp, file);
}

export function createV5({
  options = {},
  v2,
  v4,
  sessions,
  sessionsDir,
  readBody,
  sendJson,
  auditLog,
  emitEvent,
  saveSessionMeta,
  startSessionTurn
}) {
  const home = options.home || THANH_HOME;
  const stateDir = options.stateDir || path.dirname(sessionsDir);
  const snapshotsDir = options.snapshotsDir || path.join(stateDir, 'snapshots');
  const schedulesPath = options.schedulesPath || path.join(stateDir, 'schedules.json');
  const pending = new Set();
  const queues = new Map();
  const pendingEdits = new Map();
  const preCapturedPaths = new Map();
  const sessionEditChains = new Map();

  function nowMs() {
    if (typeof options.now === 'function') {
      const val = options.now();
      if (val instanceof Date) return val.getTime();
      if (typeof val === 'string') return Date.parse(val);
      if (typeof val === 'number') return val;
    }
    return Date.now();
  }

  function nowIso() {
    return new Date(nowMs()).toISOString();
  }

  async function call(request) {
    try {
      if (options.v5Operation) return await options.v5Operation(request);
      if (request.kind === 'ports' && options.v3Operation) return await options.v3Operation(request);
      if (process.platform === 'win32' && !options.managementSpawn) return await operation(request);
      return await new Promise((resolve, reject) => {
        const child = spawnAsThanh(
          process.execPath,
          [self],
          { id: 'v5', cwd: home },
          '',
          options.managementSpawn,
          { HOME: home }
        );
        const holder = { proc: child, stopTimer: null };
        pending.add(holder);
        let output = '';
        let error = '';
        let settled = false;
        const finish = (err, value) => {
          if (settled) return;
          settled = true;
          clearTimeout(timer);
          pending.delete(holder);
          err ? reject(err) : resolve(value);
        };
        const timer = setTimeout(() => {
          stopProcess(holder);
          finish(fail('Operation timed out', 504));
        }, 60000);
        child.stdout.on('data', data => {
          output += data;
          if (output.length > 48 * 1024 * 1024) {
            stopProcess(holder);
            finish(fail('Output too large', 413));
          }
        });
        child.stderr.on('data', data => {
          error = (error + data).slice(-4096);
        });
        child.on('error', finish);
        child.stdin.on('error', finish);
        child.on('close', code => {
          if (code) return finish(fail(error || 'Worker failed', 400));
          try {
            const result = JSON.parse(output);
            finish(result.error ? fail(result.error, result.status) : null, result.value);
          } catch (err) {
            finish(err);
          }
        });
        child.stdin.end(JSON.stringify(request));
      });
    } catch (err) {
      if (!err.status) {
        err.status = { ENOENT: 404, EEXIST: 409, EACCES: 403, EPERM: 403 }[err.code] || 400;
      }
      throw err;
    }
  }

  // --- Section 7: Snapshots, File Changes & Revert ---

  function snapshotFilePath(sessionId, changeId) {
    return path.join(snapshotsDir, sessionId, changeId);
  }

  function pruneSnapshots(customOpts = {}) {
    const maxAgeMs = customOpts.maxAgeMs ?? options.snapshotMaxAgeMs ?? DEFAULT_SNAPSHOT_MAX_AGE_MS;
    const maxBytes = customOpts.maxBytes ?? options.snapshotMaxBytes ?? DEFAULT_SNAPSHOT_MAX_BYTES;
    const currentNow = customOpts.now ?? nowMs();
    try {
      if (!fsSync.existsSync(snapshotsDir)) return;
      const entries = [];
      for (const sessEntry of fsSync.readdirSync(snapshotsDir, { withFileTypes: true })) {
        if (!sessEntry.isDirectory() || sessEntry.isSymbolicLink()) continue;
        const sessDir = path.join(snapshotsDir, sessEntry.name);
        const files = fsSync.readdirSync(sessDir, { withFileTypes: true });
        for (const f of files) {
          if (!f.isFile() || f.isSymbolicLink()) continue;
          const full = path.join(sessDir, f.name);
          try {
            const st = fsSync.statSync(full);
            let mtime = st.mtimeMs;
            try {
              const parsed = JSON.parse(fsSync.readFileSync(full, 'utf8'));
              if (parsed.createdAt) {
                const parsedTs = Date.parse(parsed.createdAt);
                if (Number.isFinite(parsedTs)) mtime = parsedTs;
              }
            } catch {}
            if (currentNow - mtime > maxAgeMs) {
              fsSync.rmSync(full, { force: true });
            } else {
              entries.push({ full, size: st.size, mtime });
            }
          } catch {}
        }
        try {
          if (fsSync.readdirSync(sessDir).length === 0) fsSync.rmdirSync(sessDir);
        } catch {}
      }

      entries.sort((a, b) => a.mtime - b.mtime);
      let totalBytes = entries.reduce((sum, item) => sum + item.size, 0);
      for (const item of entries) {
        if (totalBytes <= maxBytes) break;
        try {
          fsSync.rmSync(item.full, { force: true });
          totalBytes -= item.size;
          const parent = path.dirname(item.full);
          if (fsSync.existsSync(parent) && fsSync.readdirSync(parent).length === 0) {
            fsSync.rmdirSync(parent);
          }
        } catch {}
      }
    } catch {}
  }

  function saveSnapshotRecord(sessionId, record) {
    const file = snapshotFilePath(sessionId, record.changeId);
    fsSync.mkdirSync(path.dirname(file), { recursive: true, mode: 0o700 });
    const temp = `${file}.${process.pid}.tmp`;
    fsSync.writeFileSync(temp, `${JSON.stringify(record)}\n`, { mode: 0o600 });
    fsSync.renameSync(temp, file);
    pruneSnapshots();
  }

  function readSnapshotRecord(sessionId, changeId) {
    if (!/^[A-Za-z0-9_-]{1,120}$/.test(String(changeId || ''))) return null;
    const file = snapshotFilePath(sessionId, changeId);
    try {
      return JSON.parse(fsSync.readFileSync(file, 'utf8'));
    } catch {
      return null;
    }
  }

  function captureSingleBefore(session, rawPath) {
    let syncSnap = null;
    if (!options.managementSpawn && (!process.getuid || process.getuid() !== 0)) {
      try {
        syncSnap = readSnapshotSync(session.cwd, rawPath);
      } catch {}
    }
    return call({ kind: 'snapshot_read', root: session.cwd, path: rawPath }).then(workerSnap => {
      return syncSnap || workerSnap;
    });
  }

  function beforeFileEdit(session, { toolUseId, tool, input }) {
    if (!session || session.deleted || !EDIT_TOOLS.has(tool)) return null;
    const rawPaths = extractTargetPaths(tool, input);
    if (!rawPaths.length) return null;

    if (!toolUseId) {
      const promises = rawPaths.map(rawPath => {
        const pathKey = `${session.id}:${rawPath}`;
        for (const [k, existing] of pendingEdits.entries()) {
          if (k.startsWith(`${session.id}:`) && existing.rawPaths.includes(rawPath)) {
            return existing.promise;
          }
        }
        if (!preCapturedPaths.has(pathKey)) {
          const p = captureSingleBefore(session, rawPath)
            .then(snap => ({ rawPath, ok: true, snap }))
            .catch(error => ({ rawPath, ok: false, error }));
          preCapturedPaths.set(pathKey, p);
        }
        return preCapturedPaths.get(pathKey);
      });
      return Promise.all(promises);
    }

    const key = `${session.id}:${toolUseId}`;
    if (pendingEdits.has(key)) return pendingEdits.get(key).promise;

    const promise = Promise.all(
      rawPaths.map(async rawPath => {
        const pathKey = `${session.id}:${rawPath}`;
        if (preCapturedPaths.has(pathKey)) {
          const pre = preCapturedPaths.get(pathKey);
          preCapturedPaths.delete(pathKey);
          return await pre;
        }
        try {
          const snap = await captureSingleBefore(session, rawPath);
          return { rawPath, ok: true, snap };
        } catch (err) {
          return { rawPath, ok: false, error: err };
        }
      })
    );

    const entry = { tool, input, rawPaths, promise };
    pendingEdits.set(key, entry);
    return promise;
  }

  function queueSessionEditTask(session, taskFn) {
    const prev = sessionEditChains.get(session.id) || Promise.resolve();
    const next = prev.then(taskFn).catch(() => {});
    sessionEditChains.set(session.id, next);
    return next;
  }

  function afterFileEdit(session, { toolUseId, ok = true }) {
    const key = `${session?.id}:${toolUseId || 'last'}`;
    const entry = pendingEdits.get(key);
    if (!entry) return Promise.resolve();
    pendingEdits.delete(key);
    if (!ok || !session || session.deleted) return Promise.resolve();

    return queueSessionEditTask(session, async () => {
      const beforeList = await entry.promise;
      for (const item of beforeList) {
        if (!item.ok) continue;
        const beforeSnap = item.snap;
        let afterSnap;
        try {
          afterSnap = await call({ kind: 'snapshot_read', root: session.cwd, path: item.rawPath });
        } catch {
          continue;
        }
        const beforeBytes = beforeSnap.exists ? Buffer.from(beforeSnap.dataBase64, 'base64') : Buffer.alloc(0);
        const afterBytes = afterSnap.exists ? Buffer.from(afterSnap.dataBase64, 'base64') : Buffer.alloc(0);
        if (!beforeSnap.exists && !afterSnap.exists) continue;
        if (beforeSnap.exists === afterSnap.exists && Buffer.compare(beforeBytes, afterBytes) === 0) continue;

        const beforeText = utf8(beforeBytes) ?? '';
        const afterText = utf8(afterBytes) ?? '';
        const { diff, added, removed } = computeUnifiedDiff(afterSnap.path, beforeText, afterText, {
          beforeExists: beforeSnap.exists,
          afterExists: afterSnap.exists
        });
        const changeId = `chg_${crypto.randomUUID().replace(/-/g, '').slice(0, 12)}`;
        saveSnapshotRecord(session.id, {
          changeId,
          sessionId: session.id,
          path: afterSnap.path,
          tool: entry.tool,
          createdAt: nowIso(),
          beforeExists: beforeSnap.exists,
          beforeBase64: beforeSnap.dataBase64,
          afterExists: afterSnap.exists,
          afterBase64: afterSnap.dataBase64,
          diff,
          added,
          removed
        });
        emitEvent(session, {
          type: 'file_change',
          path: afterSnap.path,
          changeId,
          diff,
          added,
          removed,
          tool: entry.tool
        });
      }
    });
  }

  function beforeCodexFileChange(session, item) {
    if (!session || session.deleted || !item) return null;
    const changes = Array.isArray(item.changes) ? item.changes : [];
    if (!changes.length) return null;
    const key = `${session.id}:codex:${item.id || 'last'}`;
    if (pendingEdits.has(key)) return pendingEdits.get(key).promise;

    const promise = Promise.all(
      changes.map(async change => {
        const rawPath = change?.path || change?.file_path || '';
        if (!rawPath) return { ok: false };
        try {
          const snap = await captureSingleBefore(session, rawPath);
          return { ok: true, rawPath, reportedDiff: typeof change.diff === 'string' ? change.diff : '', snap };
        } catch (err) {
          return { ok: false, rawPath, error: err };
        }
      })
    );
    pendingEdits.set(key, { tool: 'Edit', changes, promise });
    return promise;
  }

  function afterCodexFileChange(session, item, ok = true) {
    const key = `${session?.id}:codex:${item?.id || 'last'}`;
    let entry = pendingEdits.get(key);
    pendingEdits.delete(key);
    if (!ok || !session || session.deleted) return Promise.resolve();
    if (!entry && item && Array.isArray(item.changes) && item.changes.length) {
      beforeCodexFileChange(session, item);
      entry = pendingEdits.get(key);
      pendingEdits.delete(key);
    }
    if (!entry) return Promise.resolve();

    return queueSessionEditTask(session, async () => {
      const beforeList = await entry.promise;
      const latestChanges = Array.isArray(item?.changes) ? item.changes : [];
      for (let idx = 0; idx < beforeList.length; idx++) {
        const record = beforeList[idx];
        if (!record.ok) continue;
        const beforeSnap = record.snap;
        let afterSnap;
        try {
          afterSnap = await call({ kind: 'snapshot_read', root: session.cwd, path: record.rawPath });
        } catch {
          continue;
        }
        const beforeBytes = beforeSnap.exists ? Buffer.from(beforeSnap.dataBase64, 'base64') : Buffer.alloc(0);
        const afterBytes = afterSnap.exists ? Buffer.from(afterSnap.dataBase64, 'base64') : Buffer.alloc(0);
        const reportedDiff =
          (typeof latestChanges[idx]?.diff === 'string' && latestChanges[idx].diff) ||
          record.reportedDiff ||
          '';

        const diskChanged =
          beforeSnap.exists !== afterSnap.exists ||
          Buffer.compare(beforeBytes, afterBytes) !== 0;
        if (!diskChanged && !reportedDiff) continue;

        const beforeText = utf8(beforeBytes) ?? '';
        const afterText = utf8(afterBytes) ?? '';
        const computed = computeUnifiedDiff(afterSnap.path, beforeText, afterText, {
          beforeExists: beforeSnap.exists,
          afterExists: afterSnap.exists
        });
        const diff = reportedDiff || computed.diff;
        const stats = reportedDiff ? countDiffStats(reportedDiff) : { added: computed.added, removed: computed.removed };
        const changeId = `chg_${crypto.randomUUID().replace(/-/g, '').slice(0, 12)}`;
        saveSnapshotRecord(session.id, {
          changeId,
          sessionId: session.id,
          path: afterSnap.path,
          tool: 'Edit',
          createdAt: nowIso(),
          beforeExists: beforeSnap.exists,
          beforeBase64: beforeSnap.dataBase64,
          afterExists: afterSnap.exists,
          afterBase64: afterSnap.dataBase64,
          diff,
          added: stats.added,
          removed: stats.removed
        });
        emitEvent(session, {
          type: 'file_change',
          path: afterSnap.path,
          changeId,
          diff,
          added: stats.added,
          removed: stats.removed,
          tool: 'Edit'
        });
      }
    });
  }

  function flushSessionEdits(session) {
    return sessionEditChains.get(session?.id) || Promise.resolve();
  }

  // --- Section 8.1: Per-session Queue ---

  function getQueue(sessionId) {
    if (!queues.has(sessionId)) {
      queues.set(sessionId, { paused: false, items: [], draining: false });
    }
    return queues.get(sessionId);
  }

  function queuePayload(q) {
    return {
      paused: q.paused,
      items: q.items.map(item => ({
        id: item.id,
        text: item.text,
        ...(item.attachments?.length ? { attachments: [...item.attachments] } : { attachments: [] }),
        createdAt: item.createdAt
      }))
    };
  }

  async function drainQueue(session) {
    if (!session || session.deleted) return;
    const q = getQueue(session.id);
    if (q.paused || q.draining || !q.items.length) return;
    if (session.state !== 'idle' || session.preparing) return;

    q.draining = true;
    const nextItem = q.items.shift();
    try {
      const promptText = v4.withAttachments({ text: nextItem.text, attachments: nextItem.attachments });
      await startSessionTurn(session, promptText);
    } catch (err) {
      emitEvent(session, { type: 'error', message: err?.message || String(err) });
    } finally {
      q.draining = false;
    }
  }

  // --- Section 8.2: Schedules with Limit Gating ---

  let schedules = [];
  try {
    const loaded = readJsonFile(schedulesPath, []);
    if (Array.isArray(loaded)) schedules = loaded;
    else if (loaded && Array.isArray(loaded.schedules)) schedules = loaded.schedules;
  } catch {
    schedules = [];
  }

  function saveSchedules() {
    writeJsonAtomic(schedulesPath, schedules);
  }

  async function readLatestLimitsForAgent(agent) {
    if (agent === 'claude') {
      const snap = readJsonFile(path.join(stateDir, 'claude-limits.json'), null);
      if (!snap) return { capturedAt: null, limits: [] };
      const limits = Array.isArray(snap.limits) ? snap.limits : snap.info ? claudeLimitsFrom(snap.info) : [];
      return { capturedAt: snap.capturedAt || null, limits };
    }
    if (agent === 'agy') {
      const snap = readJsonFile(path.join(stateDir, 'agy-limits.json'), null);
      if (!snap) return { capturedAt: null, limits: [] };
      const limits = Array.isArray(snap.limits)
        ? snap.limits
        : typeof snap.text === 'string'
          ? agyLimitsFrom(snap.text)
          : [];
      return { capturedAt: snap.capturedAt || null, limits };
    }
    if (agent === 'codex') {
      const [fromLogs, fromFile] = await Promise.all([
        call({ kind: 'codex_limits', home }).catch(() => ({ capturedAt: null, limits: [] })),
        Promise.resolve(readJsonFile(path.join(stateDir, 'codex-limits.json'), null))
      ]);
      if (fromFile) {
        const fileLimits = Array.isArray(fromFile.limits)
          ? fromFile.limits
          : fromFile.value
            ? rateLimits(fromFile.value)
            : [];
        if (!fromLogs.capturedAt || (fromFile.capturedAt && String(fromFile.capturedAt) >= String(fromLogs.capturedAt))) {
          return { capturedAt: fromFile.capturedAt || null, limits: fileLimits };
        }
      }
      return fromLogs;
    }
    return { capturedAt: null, limits: [] };
  }

  function validateScheduleInput(body, existing = null) {
    if (!body || typeof body !== 'object' || Array.isArray(body)) {
      throw fail('Schedule payload must be an object');
    }
    const text = body.text !== undefined ? body.text : existing?.text;
    if (typeof text !== 'string' || !text.trim() || text.length > 65536 || text.includes('\0')) {
      throw fail('Schedule text is required');
    }

    let sessionId = body.sessionId !== undefined ? body.sessionId : existing?.sessionId ?? null;
    let newSession = body.newSession !== undefined ? body.newSession : existing?.newSession ?? null;
    if (body.sessionId !== undefined && body.newSession === undefined) newSession = null;
    if (body.newSession !== undefined && body.sessionId === undefined) sessionId = null;

    if (sessionId && newSession) {
      throw fail('Specify either sessionId or newSession, not both');
    }
    if (!sessionId && !newSession) {
      throw fail('Either sessionId or newSession is required');
    }
    if (sessionId !== null) {
      if (typeof sessionId !== 'string' || !sessionId.trim()) throw fail('Invalid sessionId');
      sessionId = sessionId.trim();
      if (!existing && !sessions.has(sessionId)) throw fail('Session not found', 404);
    }
    if (newSession !== null) {
      if (typeof newSession !== 'object' || Array.isArray(newSession)) throw fail('newSession must be an object');
      const agent = String(newSession.agent || v2.settings.defaultAgent || 'claude').trim();
      if (!AGENT_IDS.includes(agent)) throw fail('Unsupported agent in newSession');
      const cwd = String(newSession.cwd || v2.settings.defaultCwd || home).trim();
      if (!cwd || /[\0\r\n]/.test(cwd)) throw fail('Invalid cwd in newSession');
      const model = newSession.model !== undefined && newSession.model !== null ? String(newSession.model).trim() : '';
      if (model.length > 200 || /[\0\r\n]/.test(model)) throw fail('Invalid model in newSession');
      newSession = { agent, cwd, ...(model ? { model } : {}) };
    }

    let at = body.at !== undefined ? body.at : existing?.at ?? null;
    let cron = body.cron !== undefined ? body.cron : existing?.cron ?? null;
    if (body.at !== undefined && body.cron === undefined) cron = null;
    if (body.cron !== undefined && body.at === undefined) at = null;

    if ((at && cron) || (!at && !cron)) {
      throw fail('Specify either at (ISO) or cron (5-field), not both');
    }
    if (at !== null) {
      if (typeof at !== 'string' || !Number.isFinite(Date.parse(at))) {
        throw fail('at must be a valid ISO 8601 date string');
      }
      at = new Date(Date.parse(at)).toISOString();
    }
    if (cron !== null) {
      parseCronExpression(cron);
      cron = cron.trim();
    }

    const enabled = body.enabled !== undefined ? body.enabled : (existing ? existing.enabled : true);
    if (typeof enabled !== 'boolean') throw fail('enabled must be a boolean');

    let onlyIfLimitBelow =
      body.onlyIfLimitBelow !== undefined ? body.onlyIfLimitBelow : existing?.onlyIfLimitBelow ?? null;
    if (onlyIfLimitBelow !== null && onlyIfLimitBelow !== undefined) {
      if (typeof onlyIfLimitBelow !== 'object' || Array.isArray(onlyIfLimitBelow)) {
        throw fail('onlyIfLimitBelow must be an object');
      }
      const targetAgent =
        onlyIfLimitBelow.agent ||
        newSession?.agent ||
        (sessionId ? sessions.get(sessionId)?.agent : null) ||
        v2.settings.defaultAgent ||
        'claude';
      if (!AGENT_IDS.includes(targetAgent)) throw fail('Unsupported agent in onlyIfLimitBelow');
      const percent = Number(onlyIfLimitBelow.percent);
      if (typeof onlyIfLimitBelow.percent !== 'number' || !Number.isFinite(percent) || percent < 0 || percent > 100) {
        throw fail('onlyIfLimitBelow.percent must be a number between 0 and 100');
      }
      onlyIfLimitBelow = { agent: targetAgent, percent };
    } else {
      onlyIfLimitBelow = null;
    }

    return {
      sessionId,
      newSession,
      text: text.trim(),
      at,
      cron,
      enabled,
      onlyIfLimitBelow
    };
  }

  async function executeSchedule(schedule, triggerAtIso = nowIso()) {
    // 1. Check limit gating
    if (schedule.onlyIfLimitBelow) {
      const gateAgent =
        schedule.onlyIfLimitBelow.agent ||
        schedule.newSession?.agent ||
        (schedule.sessionId ? sessions.get(schedule.sessionId)?.agent : null) ||
        'claude';
      const threshold = schedule.onlyIfLimitBelow.percent;
      const { limits } = await readLatestLimitsForAgent(gateAgent);
      const numericLimits = (Array.isArray(limits) ? limits : []).filter(
        l => l && typeof l.usedPercent === 'number' && Number.isFinite(l.usedPercent)
      );
      if (numericLimits.length) {
        const highest = numericLimits.reduce((max, item) => (item.usedPercent > max.usedPercent ? item : max), numericLimits[0]);
        if (highest.usedPercent >= threshold) {
          const reason = `Skipped: ${gateAgent} limit ${highest.usedPercent}% (${highest.label || 'window'}) is above ${threshold}%`;
          schedule.lastRunAt = triggerAtIso;
          schedule.lastStatus = 'skipped';
          schedule.lastReason = reason;
          schedule.lastResult = {
            status: 'skipped',
            at: triggerAtIso,
            sessionId: schedule.sessionId || schedule.lastSessionId || null,
            reason
          };
          schedule.updatedAt = triggerAtIso;
          saveSchedules();
          auditLog.append({
            type: 'schedule_skipped',
            session: schedule.sessionId || null,
            tool: 'schedule',
            decision: 'deny',
            by: 'policy',
            summary: oneLine(reason)
          });
          return schedule;
        }
      }
    }

    // 2. Resolve or create session
    let targetSession = null;
    if (schedule.sessionId) {
      targetSession = sessions.get(schedule.sessionId);
      if (!targetSession || targetSession.deleted) {
        const reason = `Session ${schedule.sessionId} not found`;
        schedule.lastRunAt = triggerAtIso;
        schedule.lastStatus = 'error';
        schedule.lastReason = reason;
        schedule.lastResult = { status: 'error', at: triggerAtIso, sessionId: schedule.sessionId, reason };
        schedule.updatedAt = triggerAtIso;
        saveSchedules();
        return schedule;
      }
    } else if (schedule.newSession) {
      const agent = schedule.newSession.agent || v2.settings.defaultAgent || 'claude';
      const id = crypto.randomUUID();
      targetSession = {
        id,
        agent,
        model:
          schedule.newSession.model && schedule.newSession.model !== 'default'
            ? schedule.newSession.model
            : v2.modelFor(agent),
        pinned: false,
        updatedAt: triggerAtIso,
        messageCount: 0,
        title: Array.from(schedule.text.replace(/\s+/g, ' ')).slice(0, 60).join('') || 'Phiên lịch chạy',
        cwd: String(schedule.newSession.cwd || v2.settings.defaultCwd || home),
        state: 'idle',
        createdAt: triggerAtIso,
        claudeSessionId: null,
        vendorSessionIds: {},
        events: [],
        nextSeq: 1,
        subscribers: new Set(),
        proc: null,
        stopTimer: null
      };
      sessions.set(id, targetSession);
      saveSessionMeta(targetSession);
    }

    // 3. Start turn or enqueue if session is busy
    try {
      if (targetSession.state !== 'idle' || targetSession.preparing) {
        const q = getQueue(targetSession.id);
        q.items.push({
          id: `q_${crypto.randomUUID().replace(/-/g, '').slice(0, 12)}`,
          text: schedule.text,
          attachments: [],
          createdAt: triggerAtIso
        });
      } else {
        await startSessionTurn(targetSession, schedule.text);
      }
      schedule.lastRunAt = triggerAtIso;
      schedule.lastStatus = 'ran';
      schedule.lastReason = null;
      schedule.lastSessionId = targetSession.id;
      schedule.lastResult = {
        status: 'ran',
        at: triggerAtIso,
        sessionId: targetSession.id,
        reason: null
      };
      schedule.updatedAt = triggerAtIso;
      saveSchedules();
      auditLog.append({
        type: 'schedule_ran',
        session: targetSession.id,
        tool: 'schedule',
        decision: 'allow',
        by: 'policy',
        summary: oneLine(`Schedule ${schedule.id}: ${schedule.text}`)
      });
    } catch (err) {
      const reason = err?.message || String(err);
      schedule.lastRunAt = triggerAtIso;
      schedule.lastStatus = 'error';
      schedule.lastReason = reason;
      schedule.lastSessionId = targetSession?.id || null;
      schedule.lastResult = {
        status: 'error',
        at: triggerAtIso,
        sessionId: targetSession?.id || null,
        reason
      };
      schedule.updatedAt = triggerAtIso;
      saveSchedules();
    }
    return schedule;
  }

  let tickRunning = false;
  async function tick(overrideNow) {
    if (tickRunning) return;
    tickRunning = true;
    try {
      const currentMs =
        overrideNow !== undefined
          ? overrideNow instanceof Date
            ? overrideNow.getTime()
            : typeof overrideNow === 'string'
              ? Date.parse(overrideNow)
              : Number(overrideNow)
          : nowMs();
      if (!Number.isFinite(currentMs)) return;
      const currentIso = new Date(currentMs).toISOString();
      const { slotKey } = toHoChiMinhParts(currentMs);

      for (const schedule of [...schedules]) {
        if (!schedule.enabled) continue;
        if (schedule.at) {
          const targetMs = Date.parse(schedule.at);
          if (Number.isFinite(targetMs) && currentMs >= targetMs && schedule.lastTriggeredSlot !== schedule.at) {
            schedule.lastTriggeredSlot = schedule.at;
            schedule.enabled = false;
            await executeSchedule(schedule, currentIso);
          }
        } else if (schedule.cron) {
          if (schedule.lastTriggeredSlot !== slotKey && cronMatches(schedule.cron, currentMs)) {
            schedule.lastTriggeredSlot = slotKey;
            await executeSchedule(schedule, currentIso);
          }
        }
      }
    } finally {
      tickRunning = false;
    }
  }

  const tickIntervalMs = Number(options.scheduleTickMs ?? 15000);
  const scheduleTimer = tickIntervalMs > 0 ? setInterval(() => { tick().catch(() => {}); }, tickIntervalMs) : null;
  scheduleTimer?.unref?.();

  // --- Section 9: Live Preview Reverse Proxy ---

  async function verifyPreviewPort(portNum) {
    if (!Number.isInteger(portNum) || portNum < 1 || portNum > 65535) {
      throw fail('Invalid preview port', 400);
    }
    if (BLOCKED_PREVIEW_PORTS.has(portNum)) {
      throw fail(`Port ${portNum} is forbidden for preview`, 403);
    }
    const result = await call({ kind: 'ports' });
    const ports = Array.isArray(result?.ports) ? result.ports : [];
    const allowed = ports.find(entry => {
      if (!entry || Number(entry.port) !== portNum) return false;
      if (entry.uid !== undefined && (entry.uid === 0 || entry.uid !== THANH_UID)) return false;
      if (entry.owner !== undefined && entry.owner === 'root') return false;
      return true;
    });
    if (!allowed) {
      throw fail(`Port ${portNum} is not an active listener owned by thanh`, 403);
    }
    return allowed;
  }

  function sanitizeProxyHeaders(rawHeaders, portNum, keepUpgrade = false) {
    const clean = {};
    for (const [k, v] of Object.entries(rawHeaders || {})) {
      if (v === undefined) continue;
      const lower = k.toLowerCase();
      if (STRIPPED_PROXY_HEADERS.has(lower)) continue;
      if (!keepUpgrade && (lower === 'connection' || lower === 'upgrade' || lower.startsWith('sec-websocket-'))) {
        continue;
      }
      clean[k] = v;
    }
    clean.host = `127.0.0.1:${portNum}`;
    return clean;
  }

  async function proxyHttpRequest(req, res, portNum, subPath, search) {
    await verifyPreviewPort(portNum);
    const targetPath = `${subPath || '/'}${search || ''}`;
    const headers = sanitizeProxyHeaders(req.headers, portNum, false);

    return new Promise(resolve => {
      const upstream = http.request(
        {
          host: '127.0.0.1',
          port: portNum,
          method: req.method || 'GET',
          path: targetPath,
          headers,
          timeout: 30000
        },
        upstreamRes => {
          const outHeaders = { ...upstreamRes.headers };
          res.writeHead(upstreamRes.statusCode || 200, outHeaders);
          upstreamRes.pipe(res);
          upstreamRes.on('end', () => resolve(true));
          upstreamRes.on('error', () => {
            try { res.end(); } catch {}
            resolve(true);
          });
        }
      );

      upstream.on('timeout', () => {
        upstream.destroy(new Error('Preview target timed out'));
      });

      upstream.on('error', err => {
        if (!res.headersSent) {
          sendJson(res, 502, { error: `Preview target error: ${err.message}` });
        } else {
          try { res.end(); } catch {}
        }
        resolve(true);
      });

      if (['GET', 'HEAD'].includes(req.method || 'GET')) {
        upstream.end();
      } else {
        req.pipe(upstream);
      }
    });
  }

  // isAppToken/isMcpToken are constant-time verifiers supplied by the daemon. Fail closed when absent.
  async function handleUpgrade(req, socket, head = Buffer.alloc(0), { isAppToken, isMcpToken } = {}) {
    const writeHttpError = (code, statusText, message) => {
      try {
        const body = JSON.stringify({ error: message });
        socket.write(
          `HTTP/1.1 ${code} ${statusText}\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${Buffer.byteLength(body)}\r\nConnection: close\r\n\r\n${body}`
        );
      } catch {}
      try { socket.destroy(); } catch {}
    };

    try {
      const url = new URL(req.url || '/', `http://${req.headers.host || '127.0.0.1'}`);
      const presented = (/^Bearer ([^\s]+)$/.exec(String(req.headers.authorization || '')) || [])[1] || '';
      const isApp = typeof isAppToken === 'function' && isAppToken(presented);
      if (!isApp && typeof isMcpToken === 'function' && isMcpToken(presented)) {
        writeHttpError(403, 'Forbidden', 'Forbidden: MCP token cannot access preview proxy');
        return;
      }
      if (!isApp) {
        writeHttpError(401, 'Unauthorized', 'Unauthorized');
        return;
      }

      const match = url.pathname.match(/^\/api\/preview\/([^/]+)(\/.*)?$/);
      if (!match) {
        writeHttpError(404, 'Not Found', 'Not found');
        return;
      }
      const rawPort = match[1];
      if (!/^\d+$/.test(rawPort)) {
        writeHttpError(400, 'Bad Request', 'Invalid preview port');
        return;
      }
      const portNum = Number(rawPort);
      await verifyPreviewPort(portNum);

      const subPath = match[2] || '/';
      const targetPath = `${subPath}${url.search || ''}`;
      const headers = sanitizeProxyHeaders(req.headers, portNum, true);

      const upstream = http.request({
        host: '127.0.0.1',
        port: portNum,
        method: req.method || 'GET',
        path: targetPath,
        headers
      });

      upstream.on('upgrade', (proxyRes, proxySocket, proxyHead) => {
        let rawResponse = `HTTP/1.1 ${proxyRes.statusCode || 101} ${proxyRes.statusMessage || 'Switching Protocols'}\r\n`;
        for (let i = 0; i < proxyRes.rawHeaders.length; i += 2) {
          rawResponse += `${proxyRes.rawHeaders[i]}: ${proxyRes.rawHeaders[i + 1]}\r\n`;
        }
        rawResponse += '\r\n';
        socket.write(rawResponse);
        if (proxyHead && proxyHead.length) socket.write(proxyHead);
        if (head && head.length) proxySocket.write(head);
        proxySocket.pipe(socket);
        socket.pipe(proxySocket);
        proxySocket.on('error', () => { try { socket.destroy(); } catch {} });
        socket.on('error', () => { try { proxySocket.destroy(); } catch {} });
        // WebSockets do not need half-open sockets: when either side ends or closes, close both.
        const closeBoth = () => { try { socket.destroy(); } catch {} try { proxySocket.destroy(); } catch {} };
        for (const sock of [socket, proxySocket]) { sock.on('end', closeBoth); sock.on('close', closeBoth); }
      });

      upstream.on('response', proxyRes => {
        writeHttpError(proxyRes.statusCode || 502, proxyRes.statusMessage || 'Bad Gateway', 'Upstream refused WebSocket upgrade');
        proxyRes.resume();
      });

      upstream.on('error', err => {
        writeHttpError(502, 'Bad Gateway', `Preview target error: ${err.message}`);
      });

      upstream.end();
    } catch (err) {
      const code = err?.status || 500;
      const statusText = code === 403 ? 'Forbidden' : code === 400 ? 'Bad Request' : 'Internal Server Error';
      writeHttpError(code, statusText, err?.message || 'Preview upgrade failed');
    }
  }

  // --- Notification hook from turbo-android-d emitEvent ---

  function notify(session, event) {
    if (!session || session.deleted || !event) return;
    if (event.type === 'status' && event.state === 'idle' && event.detail !== 'Đã dừng') {
      const q = queues.get(session.id);
      if (q && !q.paused && q.items.length > 0) {
        setImmediate(() => {
          drainQueue(session).catch(() => {});
        });
      }
    }
  }

  // --- HTTP Route Handler ---

  async function handle(req, res, url) {
    const route = url.pathname;
    const method = req.method || 'GET';
    const reply = (value, code = 200) => {
      sendJson(res, code, value);
      return true;
    };

    // 7. POST /api/sessions/:id/changes/:changeId/revert
    const revertMatch = route.match(/^\/api\/sessions\/([^/]+)\/changes\/([^/]+)\/revert$/);
    if (revertMatch) {
      if (method !== 'POST') return false;
      const sessionId = decodeURIComponent(revertMatch[1]);
      const changeId = decodeURIComponent(revertMatch[2]);
      const session = sessions.get(sessionId);
      if (!session || session.deleted) throw fail('Session not found', 404);
      const snap = readSnapshotRecord(sessionId, changeId);
      if (!snap) throw fail('Change snapshot not found', 404);

      const outcome = await call({
        kind: 'revert',
        root: session.cwd,
        path: snap.path,
        beforeExists: snap.beforeExists,
        beforeBase64: snap.beforeBase64,
        afterExists: snap.afterExists,
        afterBase64: snap.afterBase64
      });

      if (outcome.conflict) {
        auditLog.append({
          type: 'file_revert',
          session: session.id,
          tool: snap.tool || 'Edit',
          decision: 'deny',
          by: 'user',
          summary: oneLine(`Revert conflict ${snap.path} (${changeId})`)
        });
        return reply(
          {
            error: 'File has changed since the agent edit',
            path: outcome.path,
            changeId,
            diff: outcome.diff
          },
          409
        );
      }

      auditLog.append({
        type: 'file_revert',
        session: session.id,
        tool: snap.tool || 'Edit',
        decision: 'allow',
        by: 'user',
        summary: oneLine(`Revert ${outcome.path} (${changeId})`)
      });
      return reply({ ok: true, path: outcome.path, changeId, restored: outcome.restored });
    }

    // 8.1 /api/sessions/:id/queue[/pause|/resume|/:itemId]
    const queuePauseMatch = route.match(/^\/api\/sessions\/([^/]+)\/queue\/(pause|resume)$/);
    if (queuePauseMatch) {
      if (method !== 'POST') return false;
      const sessionId = decodeURIComponent(queuePauseMatch[1]);
      const action = queuePauseMatch[2];
      const session = sessions.get(sessionId);
      if (!session || session.deleted) throw fail('Session not found', 404);
      const q = getQueue(sessionId);
      q.paused = action === 'pause';
      if (!q.paused && session.state === 'idle') {
        await drainQueue(session);
      }
      return reply({ ok: true, ...queuePayload(q) });
    }

    const queueMatch = route.match(/^\/api\/sessions\/([^/]+)\/queue(?:\/([^/]+))?$/);
    if (queueMatch) {
      const sessionId = decodeURIComponent(queueMatch[1]);
      const itemId = queueMatch[2] ? decodeURIComponent(queueMatch[2]) : null;
      const session = sessions.get(sessionId);
      if (!session || session.deleted) throw fail('Session not found', 404);
      const q = getQueue(sessionId);

      if (!itemId && method === 'GET') {
        return reply(queuePayload(q));
      }

      if (!itemId && method === 'POST') {
        const body = await readBody(req);
        if (body.paused !== undefined) {
          if (typeof body.paused !== 'boolean') throw fail('paused must be a boolean');
          q.paused = body.paused;
        }
        const combinedText = v4.withAttachments(body);
        if (!combinedText) throw fail('text is required');
        const attachments = Array.isArray(body.attachments)
          ? body.attachments.map(a => relativePath(a, false))
          : [];
        const item = {
          id: `q_${crypto.randomUUID().replace(/-/g, '').slice(0, 12)}`,
          text: String(body.text ?? '').trim(),
          attachments,
          createdAt: nowIso()
        };
        q.items.push(item);
        const autoRun = body.autoRun !== false;
        if (autoRun && !q.paused && session.state === 'idle' && !session.preparing) {
          setImmediate(() => {
            drainQueue(session).catch(() => {});
          });
        }
        return reply({
          ...item,
          item,
          ...queuePayload(q)
        });
      }

      if (!itemId && method === 'PATCH') {
        const body = await readBody(req);
        if (body.order === undefined && body.paused === undefined) {
          throw fail('order or paused is required');
        }
        if (body.order !== undefined) {
          if (!Array.isArray(body.order) || !body.order.every(id => typeof id === 'string')) {
            throw fail('order must be an array of item IDs');
          }
          if (body.order.length !== q.items.length || new Set(body.order).size !== q.items.length) {
            throw fail('order must contain each queued item ID exactly once');
          }
          const byId = new Map(q.items.map(item => [item.id, item]));
          const reordered = [];
          for (const id of body.order) {
            if (!byId.has(id)) throw fail(`Unknown queue item ID: ${id}`);
            reordered.push(byId.get(id));
          }
          q.items = reordered;
        }
        if (body.paused !== undefined) {
          if (typeof body.paused !== 'boolean') throw fail('paused must be a boolean');
          q.paused = body.paused;
        }
        if (!q.paused && session.state === 'idle' && !session.preparing) {
          await drainQueue(session);
        }
        return reply({ ok: true, ...queuePayload(q) });
      }

      if (method === 'DELETE') {
        if (!itemId) {
          q.items = [];
          return reply({ ok: true, ...queuePayload(q) });
        }
        const idx = q.items.findIndex(item => item.id === itemId);
        if (idx === -1) throw fail('Queue item not found', 404);
        q.items.splice(idx, 1);
        return reply({ ok: true, ...queuePayload(q) });
      }

      return false;
    }

    // 8.2 /api/schedules[/:id[/run]]
    if (route === '/api/schedules') {
      if (method === 'GET') {
        return reply({ schedules });
      }
      if (method === 'POST') {
        const body = await readBody(req);
        const validated = validateScheduleInput(body, null);
        if (validated.newSession?.cwd) {
          validated.newSession.cwd = await v2.checkDirectory(validated.newSession.cwd);
        }
        const created = {
          id: `sched_${crypto.randomUUID().replace(/-/g, '').slice(0, 12)}`,
          ...validated,
          createdAt: nowIso(),
          updatedAt: nowIso(),
          lastRunAt: null,
          lastStatus: null,
          lastReason: null,
          lastSessionId: null,
          lastResult: null
        };
        schedules.push(created);
        saveSchedules();
        return reply(created);
      }
      return false;
    }

    const schedRunMatch = route.match(/^\/api\/schedules\/([^/]+)\/run$/);
    if (schedRunMatch) {
      if (method !== 'POST') return false;
      const id = decodeURIComponent(schedRunMatch[1]);
      const schedule = schedules.find(s => s.id === id);
      if (!schedule) throw fail('Schedule not found', 404);
      await executeSchedule(schedule, nowIso());
      return reply({ ok: true, ...schedule, schedule });
    }

    const schedMatch = route.match(/^\/api\/schedules\/([^/]+)$/);
    if (schedMatch) {
      const id = decodeURIComponent(schedMatch[1]);
      const idx = schedules.findIndex(s => s.id === id);
      if (idx === -1) throw fail('Schedule not found', 404);
      const schedule = schedules[idx];

      if (method === 'GET') {
        return reply(schedule);
      }
      if (method === 'PATCH') {
        const body = await readBody(req);
        const validated = validateScheduleInput(body, schedule);
        if (validated.newSession?.cwd) {
          validated.newSession.cwd = await v2.checkDirectory(validated.newSession.cwd);
        }
        if (body.at !== undefined || body.cron !== undefined || body.enabled === true) {
          delete schedule.lastTriggeredSlot;
        }
        Object.assign(schedule, validated, { updatedAt: nowIso() });
        saveSchedules();
        return reply(schedule);
      }
      if (method === 'DELETE') {
        schedules.splice(idx, 1);
        saveSchedules();
        return reply({ ok: true });
      }
      return false;
    }

    // 9. /api/preview/:port/*
    const previewMatch = route.match(/^\/api\/preview\/([^/]+)(\/.*)?$/);
    if (previewMatch) {
      const rawPort = previewMatch[1];
      if (!/^\d+$/.test(rawPort)) throw fail('Invalid preview port', 400);
      const portNum = Number(rawPort);
      const subPath = previewMatch[2] || '/';
      return await proxyHttpRequest(req, res, portNum, subPath, url.search);
    }

    return false;
  }

  return {
    handle,
    handleUpgrade,
    notify,
    tick,
    pruneSnapshots,
    beforeFileEdit,
    afterFileEdit,
    beforeCodexFileChange,
    afterCodexFileChange,
    flushSessionEdits,
    drainQueue,
    get schedules() {
      return schedules;
    },
    shutdown() {
      if (scheduleTimer) clearInterval(scheduleTimer);
      for (const holder of pending) stopProcess(holder);
    }
  };
}

async function main() {
  if (process.getuid && process.getuid() !== THANH_UID) {
    throw fail('V5 worker must run as thanh, never root', 403);
  }
  let input = '';
  for await (const chunk of process.stdin) {
    input += chunk;
    if (input.length > 32 * 1024 * 1024) throw fail('Worker input too large', 413);
  }
  try {
    process.stdout.write(JSON.stringify({ value: await operation(JSON.parse(input)) }));
  } catch (err) {
    process.stdout.write(
      JSON.stringify({
        error: err.message,
        status: err.status || ({ ENOENT: 404, EEXIST: 409, EACCES: 403, EPERM: 403 }[err.code] || 400)
      })
    );
  }
}

if (process.argv[1] && path.resolve(process.argv[1]) === self) {
  main().catch(err => {
    process.stderr.write(err.message);
    process.exitCode = 1;
  });
}
