import { normalizeClaudeResultCosts } from './adapters/claude.mjs';
import fs from 'node:fs/promises';
import path from 'node:path';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { confined, projectRoot, readRegular, fail } from './v3-files.mjs';

const number = v => typeof v === 'number' && Number.isFinite(v) && v >= 0 ? v : 0;
export function tokens(value = {}) {
  return { input: number(value.input_tokens ?? value.inputTokens ?? value.input ?? value.prompt), output: number(value.output_tokens ?? value.outputTokens ?? value.output ?? value.candidates), cache: number(value.cached_input_tokens ?? value.cachedInputTokens ?? value.cache_read_input_tokens ?? value.cache?.read ?? value.cached ?? (typeof value.cache === 'number' ? value.cache : 0)) + number(value.cache_creation_input_tokens ?? value.cache?.write) };
}
function dayOf(value) { const date = new Date(value); return Number.isFinite(date.getTime()) ? date.toISOString().slice(0, 10) : null; }
export function usageCard(id, source, events, range, now, note = '', limits = []) {
  const days = { today: 1, '7d': 7, '30d': 30 }[range];
  if (!days) throw fail('range must be today, 7d or 30d');
  const today = dayOf(now), first = dayOf(Date.parse(`${today}T00:00:00Z`) - (days - 1) * 86400000);
  const total = { input: 0, output: 0, cache: 0 }, byDay = new Map(), byModel = new Map(); let cost = 0, hasCost = false, turns = 0;
  for (const event of events) {
    const day = dayOf(event.date);
    if (!day || day < first || day > today) continue;
    const t = tokens(event.tokens), model = typeof event.model === 'string' ? event.model.slice(0, 200) : 'unknown';
    if (!byDay.has(day)) byDay.set(day, { date: day, tokens: { input: 0, output: 0, cache: 0 }, turns: 0 });
    if (!byModel.has(model)) byModel.set(model, { model, tokens: { input: 0, output: 0, cache: 0 } });
    const bucket = byDay.get(day), modelBucket = byModel.get(model);
    for (const key of Object.keys(total)) { total[key] += t[key]; bucket.tokens[key] += t[key]; modelBucket.tokens[key] += t[key]; }
    const count = number(event.turns ?? 1); turns += count; bucket.turns += count;
    if (typeof event.cost === 'number' && Number.isFinite(event.cost) && event.cost >= 0) { hasCost = true; cost += event.cost; bucket.costUsd = (bucket.costUsd || 0) + event.cost; }
  }
  return { id, source, limits, tokens: total, ...(hasCost ? { costUsd: cost } : {}), turns, byDay: [...byDay.values()].sort((a, b) => a.date.localeCompare(b.date)), byModel: [...byModel.values()], note: note || (turns ? '' : 'Chưa có dữ liệu trong khoảng này.') };
}
export function codexEvents(records) {
  let previous = { input: 0, output: 0, cache: 0 };
  const events = []; let latest = null;
  for (const row of records) {
    if (row?.type !== 'event_msg' || row.payload?.type !== 'token_count') continue;
    const info = row.payload.info;
    if (row.payload.rate_limits && (!latest || String(row.timestamp) >= String(latest.timestamp))) latest = { timestamp: row.timestamp, value: row.payload.rate_limits };
    if (!info?.total_token_usage) continue;
    const current = tokens(info.total_token_usage), delta = Object.fromEntries(Object.keys(current).map(key => [key, Math.max(0, current[key] - previous[key])]));
    previous = current;
    if (Object.values(delta).some(Boolean)) events.push({ date: row.timestamp, tokens: delta });
  }
  return { events, latest };
}
export function rateLimits(value = {}) {
  return ['primary', 'secondary'].flatMap(label => {
    const item = value[label]; if (!item || typeof item.used_percent !== 'number' || !Number.isFinite(item.used_percent)) return [];
    const reset = typeof item.resets_at === 'number' ? new Date(item.resets_at * 1000) : null;
    const named = { 300: '5 giờ', 10080: '7 ngày' }[item.window_minutes];
    return [{ label: named || label, usedPercent: Math.min(100, Math.max(0, item.used_percent)), resetsAt: reset && Number.isFinite(reset.getTime()) ? reset.toISOString() : null, ...(typeof item.window_minutes === 'number' ? { windowMinutes: item.window_minutes } : {}) }];
  });
}
const CLAUDE_WINDOW_LABELS = { five_hour: '5 giờ', seven_day: '7 ngày', seven_day_opus: '7 ngày (Opus)', seven_day_sonnet: '7 ngày (Sonnet)', seven_day_overage_included: '7 ngày (gồm phần vượt)' };
// rate_limit_info.unifiedWindows from Claude Code's stream-json -> the same shape as Codex limits.
export function claudeLimitsFrom(info = {}) {
  const windows = info.unifiedWindows && typeof info.unifiedWindows === 'object' ? info.unifiedWindows : {};
  return Object.entries(windows).flatMap(([key, w]) => {
    if (!w || typeof w.utilization !== 'number' || !Number.isFinite(w.utilization)) return [];
    const reset = typeof w.resetsAt === 'number' ? new Date(w.resetsAt * 1000) : null;
    return [{ label: CLAUDE_WINDOW_LABELS[key] || key, usedPercent: Math.min(100, Math.max(0, Math.round(w.utilization * 1000) / 10)), resetsAt: reset && Number.isFinite(reset.getTime()) ? reset.toISOString() : null, ...(w.status ? { status: w.status } : {}) }];
  });
}
export function claudeEvents(records) {
  const events = new Map(); let sequence = 0;
  for (const row of records) {
    const message = row?.message;
    if (row?.type !== 'assistant' || !message?.usage) continue;
    // Streaming snapshots repeat the same message; count the latest once.
    const key = message.id || row.uuid || `anonymous-${sequence++}`;
    events.set(key, { date: row.timestamp, model: message.model, tokens: message.usage });
  }
  return [...events.values()];
}
export function agyEvents(rows = []) {
  if (!Array.isArray(rows)) return [];
  const meta = rows.find(row => row && row._meta);
  if (meta && meta.agent !== 'agy') return [];
  return rows.filter(row => row && row.type === 'result').map(row => ({
    date: row.ts,
    model: meta?.model || 'gemini-4-argon-medium',
    tokens: row,
    cost: row.costUsd,
    turns: row.numTurns ?? 1
  }));
}
export function parseOpenCodeStats(text) {
  const plain = text.replace(/\x1b\[[0-?]*[ -/]*[@-~]/g, '');
  const metric = label => {
    const match = plain.match(new RegExp(`(?:^|[\\s│┃])(?:${label})[ \\t:│┃]*\\$?([0-9][0-9,.]*)([kmb])?`, 'im'));
    return match ? Number(match[1].replace(/,/g, '')) * ({ k: 1e3, m: 1e6, b: 1e9 }[match[2]?.toLowerCase()] || 1) : undefined;
  };
  const input = metric('Input(?: Tokens)?'), output = metric('Output(?: Tokens)?');
  if (input === undefined && output === undefined) return null;
  const cost = metric('Total Cost|Cost');
  return { tokens: { input: input || 0, output: output || 0, cache: (metric('Cache Read(?: Tokens)?') || 0) + (metric('Cache Write(?: Tokens)?') || 0) }, ...(cost === undefined ? {} : { cost }) };
}
async function logs(root, accept) {
  const result = []; let scanned = 0;
  async function visit(relative = '', depth = 0) {
    if (depth > 15 || scanned > 5000) return;
    const dir = await confined(root, relative);
    for (const entry of await fs.readdir(dir, { withFileTypes: true })) {
      if (++scanned > 5000) return;
      if (entry.isSymbolicLink()) continue;
      const name = [relative, entry.name].filter(Boolean).join('/');
      try {
        if (entry.isDirectory()) await visit(name, depth + 1);
        else if (entry.isFile() && accept(entry.name)) {
          const { bytes } = await readRegular(await confined(root, name), 32 * 1024 * 1024);
          if (!bytes) continue;
          if (entry.name.endsWith('.jsonl')) result.push(bytes.toString('utf8').split('\n').flatMap(line => { try { return [JSON.parse(line)]; } catch { return []; } }));
          else { try { result.push([JSON.parse(bytes.toString('utf8'))]); } catch {} }
        }
      } catch { /* Never return raw log text or credentials. */ }
    }
  }
  try { await visit(); } catch {}
  return result;
}
export async function localUsage({ home, range = '7d', now = new Date().toISOString() }) {
  home = await projectRoot(home);
  const read = async (relative, accept) => { try { return await logs(await confined(home, relative), accept); } catch { return []; } };
  const codex = await read('.codex/sessions', name => /^rollout-.*\.jsonl$/.test(name));
  let latest; const codexUsage = [];
  for (const rows of codex) { const parsed = codexEvents(rows); codexUsage.push(...parsed.events); if (parsed.latest && (!latest || parsed.latest.timestamp > latest.timestamp)) latest = parsed.latest; }
  const claude = await read('.claude/projects', name => name.endsWith('.jsonl'));
  const opencode = await read('.local/share/opencode/storage/message', name => name.endsWith('.json'));
  const cards = [
    usageCard('codex', '~/.codex/sessions/**/rollout-*.jsonl', codexUsage, range, now, 'Local token_count events; limits are the newest local snapshot. UTC days.', rateLimits(latest?.value)),
    usageCard('claude', '~/.claude/projects/**/*.jsonl', claudeEvents(claude.flat()), range, now, 'Giới hạn gói không đọc được từ máy, xem trên claude.ai. UTC days.'),
    usageCard('agy', 'turbo-android session JSONL', [], range, now, 'Token từ lịch sử phiên Turbo Android; không có % hạn mức gói. UTC days.'),
    usageCard('opencode', '~/.local/share/opencode/storage/message/**/*.json', opencode.flat().filter(row => row?.role === 'assistant' && row.tokens).map(row => ({ date: row.time?.created, model: row.modelID, tokens: row.tokens, cost: row.cost })), range, now, 'Local JSON session storage only; SQLite-only installations may have no data. UTC days.')
  ];
  if (!opencode.flat().some(row => row?.role === 'assistant' && row.tokens)) {
    try {
      // opencode (Bun) starts slowly on the tablet and needs a writable TMPDIR.
      const run = promisify(execFile), opts = { timeout: 45000, maxBuffer: 1024 * 1024, encoding: 'utf8', cwd: home, env: { ...process.env, HOME: home, TMPDIR: '/tmp' } };
      // Installed help determines whether a range is supported. Never label
      // lifetime statistics as today's usage or invent daily samples.
      const helpOut = await run('opencode', ['stats', '--help'], opts);
      const help = helpOut.stdout + helpOut.stderr; // yargs prints help on stderr
      if (/--days\b/.test(help)) {
        const out = await run('opencode', ['stats', '--days', String({ today: 1, '7d': 7, '30d': 30 }[range])], opts);
        const stats = parseOpenCodeStats(`${out.stdout}\n${out.stderr}`);
        if (stats) cards[3] = { ...cards[3], source: `opencode stats --days ${{ today: 1, '7d': 7, '30d': 30 }[range]}`, tokens: stats.tokens, ...(stats.cost === undefined ? {} : { costUsd: stats.cost }), note: 'Tổng từ lệnh opencode stats. Model miễn phí: không có % hạn mức (OpenCode chỉ báo khi hết lượt miễn phí).' };
      }
    } catch { /* Missing CLI/data is represented by the card's note. */ }
  }
  return cards;
}
// These are the daemon's own root-owned records, not owner files. Read them in
// the daemon, then return aggregate counters only; do not loosen their modes.
export async function turboUsage(sessionsDir, range, now) {
  const files = await logs(sessionsDir, name => name.endsWith('.jsonl')), grouped = new Map();
  for (const rows of files) {
    const meta = rows.find(row => row?._meta);
    if (!['claude', 'codex', 'agy', 'opencode'].includes(meta?.agent)) continue;
    if (!grouped.has(meta.agent)) grouped.set(meta.agent, []);
    if (meta.agent === 'claude') normalizeClaudeResultCosts(rows);
    for (const row of rows) if (row?.type === 'result') grouped.get(meta.agent).push({ date: row.ts, model: meta.model, tokens: row, cost: row.costUsd, turns: row.numTurns ?? 1 });
  }
  return [...grouped].map(([agent, events]) => usageCard(`turbo-android:${agent}`, 'turbo-android session JSONL', events, range, now, 'Daemon records only; overlaps vendor totals. UTC days.'));
}

// Text of agy's interactive "/usage" screen (ANSI already stripped) -> limits in the app's shape.
// Groups ("GEMINI MODELS", "CLAUDE AND GPT MODELS") each have "Weekly Limit Remaining" and
// "Five Hour Limit Remaining" bars ("[███░░] 85.97%" + "Refreshes in 138h 52m"), or a single bar
// with "Quota available" when nothing is used yet.
export function agyLimitsFrom(text = '', now = Date.now()) {
  const lines = String(text).split(/\r?\n/).map(l => l.trim()).filter(Boolean);
  const limits = []; let group = '', windowLabel = '', pending = null;
  const groupName = g => /GEMINI/i.test(g) ? 'Gemini' : /CLAUDE|GPT/i.test(g) ? 'Claude + GPT' : g;
  const flush = () => { if (pending) { limits.push(pending); pending = null; } };
  for (const line of lines) {
    if (/^[A-Z][A-Z +&]+MODELS$/.test(line)) { flush(); group = groupName(line); windowLabel = ''; continue; }
    if (/Weekly Limit Remaining/i.test(line)) { flush(); windowLabel = '7 ngày'; continue; }
    if (/Five Hour Limit Remaining/i.test(line)) { flush(); windowLabel = '5 giờ'; continue; }
    const bar = line.match(/\]\s*([\d.]+)%/);
    if (bar && group) {
      flush();
      const remaining = Number(bar[1]);
      if (!Number.isFinite(remaining)) continue;
      pending = { label: `${group} · ${windowLabel || 'hạn mức'}`, usedPercent: Math.round((100 - remaining) * 100) / 100, resetsAt: null };
      continue;
    }
    const ref = line.match(/Refreshes in\s+(?:(\d+)h)?\s*(?:(\d+)m)?/i);
    if (ref && pending) {
      const ms = ((Number(ref[1] || 0) * 60) + Number(ref[2] || 0)) * 60000;
      pending.resetsAt = new Date(now + ms).toISOString();
      flush();
    }
  }
  flush();
  return limits;
}
