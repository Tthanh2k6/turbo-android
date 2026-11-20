import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

export const DEFAULT_AUDIT_PATH = '/var/log/turbo-android/audit.jsonl';
const GENESIS_HASH = '0'.repeat(64);
const FIELDS = ['seq', 'ts', 'type', 'session', 'tool', 'decision', 'by', 'summary'];
const MAX_AUDIT_ARGS_CHARS = 500;

export function redactAuditText(text) {
  return String(text ?? '')
    .replace(/Bearer\s+[A-Za-z0-9._~+/=-]{6,}/gi, 'Bearer [REDACTED]')
    .replace(/([?&](?:token|access_token|auth|secret|password|apikey|api_key)=)[^&\s"']+/gi, '$1[REDACTED]');
}

export function sanitizeAuditArgs(tool, args) {
  if (!args || typeof args !== 'object') return args;
  const copy = Array.isArray(args) ? [...args] : { ...args };
  const toolLower = String(tool || '').toLowerCase();
  if (
    typeof copy.content === 'string' &&
    (toolLower.includes('root_file') || toolLower === 'write' || copy.action === 'write')
  ) {
    const enc = copy.encoding === 'base64' ? 'base64' : 'utf8';
    let buf;
    try {
      buf = Buffer.from(copy.content, enc);
    } catch {
      buf = Buffer.from(copy.content, 'utf8');
    }
    const sha256 = crypto.createHash('sha256').update(buf).digest('hex');
    delete copy.content;
    copy.contentBytes = buf.length;
    copy.contentSha256 = sha256;
  }
  if (typeof copy.new_string === 'string') {
    const buf = Buffer.from(copy.new_string, 'utf8');
    copy.newStringBytes = buf.length;
    copy.newStringSha256 = crypto.createHash('sha256').update(buf).digest('hex');
    delete copy.new_string;
  }
  return copy;
}

export function formatAuditArgs(tool, args, maxChars = MAX_AUDIT_ARGS_CHARS) {
  if (!args || typeof args !== 'object') return '';
  const sanitized = sanitizeAuditArgs(tool, args);
  let serialized;
  try {
    serialized = redactAuditText(JSON.stringify(sanitized));
  } catch {
    serialized = '{}';
  }
  if (serialized.length <= maxChars) return serialized;
  return `${serialized.slice(0, maxChars - 3)}...`;
}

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

function readChain(filePath, collectEntries = false) {
  let content;
  try {
    content = fs.readFileSync(filePath, 'utf8');
  } catch (err) {
    if (err.code === 'ENOENT') {
      return { valid: true, seq: 0, hash: GENESIS_HASH, ...(collectEntries ? { entries: [] } : {}) };
    }
    throw err;
  }
  const lines = content.split('\n');
  if (lines.at(-1) === '') lines.pop();
  let prevHash = GENESIS_HASH;
  let seq = 0;
  const entries = collectEntries ? [] : null;
  for (const line of lines) {
    const brokenAtSeq = seq + 1;
    try {
      const record = JSON.parse(line);
      const { hash, prevHash: previous, ...payload } = record;
      if (record.seq !== brokenAtSeq || previous !== prevHash ||
          Object.keys(payload).length !== FIELDS.length ||
          !FIELDS.every((key) => Object.hasOwn(payload, key)) ||
          hash !== hashRecord(prevHash, payload)) {
        return { valid: false, brokenAtSeq, seq, hash: prevHash, ...(collectEntries ? { entries } : {}) };
      }
      if (entries) entries.push(record);
      seq = record.seq;
      prevHash = hash;
    } catch {
      return { valid: false, brokenAtSeq, seq, hash: prevHash, ...(collectEntries ? { entries } : {}) };
    }
  }
  if (content && !content.endsWith('\n')) {
    return { valid: false, brokenAtSeq: seq, seq, hash: prevHash, ...(collectEntries ? { entries } : {}) };
  }
  return { valid: true, seq, hash: prevHash, ...(collectEntries ? { entries } : {}) };
}

export function verifyAuditChain(filePath = DEFAULT_AUDIT_PATH) {
  const result = readChain(filePath);
  return result.valid ? { valid: true } : { valid: false, brokenAtSeq: result.brokenAtSeq };
}

export function readAuditReport(filePath = DEFAULT_AUDIT_PATH, { limit = 50 } = {}) {
  const result = readChain(filePath, true);
  const all = Array.isArray(result.entries) ? result.entries : [];
  const boundedLimit = Math.max(1, Math.min(200, Math.floor(Number(limit) || 50)));
  return {
    valid: result.valid,
    count: all.length,
    headSeq: result.seq || 0,
    headHash: result.hash || GENESIS_HASH,
    brokenAtSeq: result.valid ? null : result.brokenAtSeq,
    entries: all.slice(-boundedLimit).reverse()
  };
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
    append({ type, session = null, tool = null, decision = null, by = null, summary = '', args = undefined }) {
      const baseSummary = redactAuditText(summary);
      const argsPart = args !== undefined ? formatAuditArgs(tool, args) : '';
      const combinedSummary = argsPart && !baseSummary.includes(argsPart)
        ? (baseSummary ? `${baseSummary} | args=${argsPart}` : `args=${argsPart}`)
        : baseSummary;
      const payload = { seq: seq + 1, ts: new Date().toISOString(), type, session, tool, decision, by, summary: combinedSummary };
      const record = { ...payload, prevHash, hash: hashRecord(prevHash, payload) };
      // Synchronous O_APPEND preserves order across concurrent requests in this daemon.
      // Never truncate/rewrite history, and propagate write failures to the caller.
      fs.appendFileSync(filePath, `${JSON.stringify(record)}\n`, { encoding: 'utf8', mode: 0o600 });
      seq = record.seq;
      prevHash = record.hash;
      return record;
    },
    verifyAuditChain: () => verifyAuditChain(filePath),
    readAuditReport: (opts) => readAuditReport(filePath, opts)
  };
}
