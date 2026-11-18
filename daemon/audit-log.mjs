import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

export const DEFAULT_AUDIT_PATH = '/var/log/turbo-android/audit.jsonl';
const GENESIS_HASH = '0'.repeat(64);
const FIELDS = ['seq', 'ts', 'type', 'session', 'tool', 'decision', 'by', 'summary'];

// Sorted object keys, no whitespace; prevHash is prefixed separately, hash excluded.
export function canonicalJson(value) {
  if (Array.isArray(value)) return `[${value.map(canonicalJson).join(',')}]`;
  if (value && typeof value === 'object') {
    return `{${Object.keys(value).sort().map((key) =>
      `${JSON.stringify(key)}:${canonicalJson(value[key])}`).join(',')}}`;
  }
  return JSON.stringify(value);
}

function hashRecord(prevHash, payload) {
  return crypto.createHash('sha256').update(prevHash + canonicalJson(payload)).digest('hex');
}

function readChain(filePath) {
  let content;
  try {
    content = fs.readFileSync(filePath, 'utf8');
  } catch (err) {
    if (err.code === 'ENOENT') return { valid: true, seq: 0, hash: GENESIS_HASH };
    throw err;
  }
  const lines = content.split('\n');
  if (lines.at(-1) === '') lines.pop();
  let prevHash = GENESIS_HASH;
  let seq = 0;
  for (const line of lines) {
    const brokenAtSeq = seq + 1;
    try {
      const record = JSON.parse(line);
      const { hash, prevHash: previous, ...payload } = record;
      if (record.seq !== brokenAtSeq || previous !== prevHash ||
          Object.keys(payload).length !== FIELDS.length ||
          !FIELDS.every((key) => Object.hasOwn(payload, key)) ||
          hash !== hashRecord(prevHash, payload)) {
        return { valid: false, brokenAtSeq };
      }
      seq = record.seq;
      prevHash = hash;
    } catch {
      return { valid: false, brokenAtSeq };
    }
  }
  if (content && !content.endsWith('\n')) return { valid: false, brokenAtSeq: seq };
  return { valid: true, seq, hash: prevHash };
}

export function verifyAuditChain(filePath = DEFAULT_AUDIT_PATH) {
  const result = readChain(filePath);
  return result.valid ? { valid: true } : result;
}

export function createAuditLog(filePath = DEFAULT_AUDIT_PATH) {
  const state = readChain(filePath);
  if (!state.valid) throw new Error(`Audit chain broken at seq ${state.brokenAtSeq}`);
  fs.mkdirSync(path.dirname(filePath), { recursive: true, mode: 0o700 });
  const fd = fs.openSync(filePath, 'a', 0o600);
  try {
    fs.fchmodSync(fd, 0o600);
  } finally {
    fs.closeSync(fd);
  }
  let seq = state.seq;
  let prevHash = state.hash;
  return {
    append({ type, session = null, tool = null, decision = null, by = null, summary = '' }) {
      const payload = { seq: seq + 1, ts: new Date().toISOString(), type, session, tool, decision, by, summary };
      const record = { ...payload, prevHash, hash: hashRecord(prevHash, payload) };
      // Synchronous O_APPEND preserves order across concurrent requests in this daemon.
      // Never truncate/rewrite history, and propagate write failures to the caller.
      fs.appendFileSync(filePath, `${JSON.stringify(record)}\n`, { encoding: 'utf8', mode: 0o600 });
      seq = record.seq;
      prevHash = record.hash;
      return record;
    },
    verifyAuditChain: () => verifyAuditChain(filePath)
  };
}
