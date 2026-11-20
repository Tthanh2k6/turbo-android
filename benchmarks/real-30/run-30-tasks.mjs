#!/usr/bin/env node
import { spawn, spawnSync } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import readline from 'node:readline';
import { performance } from 'node:perf_hooks';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { createAndroidTools } from '../../daemon/android-tools.mjs';
import { createDaemon } from '../../daemon/turbo-android-d.mjs';
import { userFileOperation } from '../../daemon/user-files.mjs';
import { operation as v5Operation } from '../../daemon/v5.mjs';
import { callDaemonInternalTool } from '../../mcp/android-mcp.mjs';
import {
  DEFAULT_TABLET_SERIAL,
  FORBIDDEN_SERIAL,
  createAdbRunner,
  createStatefulAndroidHarness,
  startFixtureHttpServer
} from './fixtures.mjs';
import { TASKS } from './tasks.mjs';

const DEFAULT_CLAUDE_BIN =
  'C:\\Users\\TRUNG THANH\\.vscode\\extensions\\anthropic.claude-code-2.1.329-win32-x64\\resources\\native-binary\\claude.exe';
const TURBO_BROWSER_SCRIPT = 'D:\\Project\\1-dang-ban\\turbo-browser-mcp\\src\\index.mjs';
const PLAYWRIGHT_LOADER = 'D:\\Project\\1-dang-ban\\turbo-browser-mcp\\src\\playwright-loader.mjs';

function parseArgs(argv) {
  const out = {
    harness: false,
    device: null,
    claude: process.env.CLAUDE_BIN || DEFAULT_CLAUDE_BIN,
    model: 'haiku',
    only: null,
    outDir: path.dirname(fileURLToPath(import.meta.url))
  };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (a === '--harness') out.harness = true;
    else if (a === '--device') out.device = argv[++i];
    else if (a === '--claude') out.claude = argv[++i];
    else if (a === '--model') out.model = argv[++i];
    else if (a === '--only') out.only = new Set(String(argv[++i]).split(',').map((s) => Number(s.trim())).filter(Boolean));
    else if (a === '--out') out.outDir = path.resolve(argv[++i]);
    else throw new Error(`Unknown argument: ${a}`);
  }
  if (out.device === FORBIDDEN_SERIAL) {
    throw new Error(`CRITICAL ADB RULE: ${FORBIDDEN_SERIAL} is forbidden. Refusing to run.`);
  }
  if (!out.device) out.harness = true;
  return out;
}

function killProcTree(child) {
  if (!child?.pid) return;
  if (process.platform === 'win32') {
    spawnSync('taskkill.exe', ['/PID', String(child.pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' });
  } else {
    try { process.kill(-child.pid, 'SIGKILL'); } catch { try { child.kill('SIGKILL'); } catch {} }
  }
}

async function launchIsolatedHeadlessChromium(userDataDir) {
  const { loadPlaywright, resolveChromiumExecutable } = await import(pathToFileURL(PLAYWRIGHT_LOADER).href);
  const pw = await loadPlaywright();
  const { executablePath } = resolveChromiumExecutable(pw.chromium, true);
  if (!executablePath) throw new Error('No Chromium executable found for Group 3 headless browser.');
  fs.mkdirSync(userDataDir, { recursive: true });
  const args = [
    '--headless=new',
    '--remote-debugging-port=0',
    `--user-data-dir=${userDataDir}`,
    '--no-first-run',
    '--no-default-browser-check',
    '--disable-gpu',
    'about:blank'
  ];
  const proc = spawn(executablePath, args, { windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
  const port = await new Promise((resolve, reject) => {
    let buf = '';
    const timer = setTimeout(() => reject(new Error('Timed out waiting for headless Chromium DevTools port')), 15000);
    const onChunk = (chunk) => {
      buf += chunk.toString('utf8');
      const m = buf.match(/DevTools listening on ws:\/\/(?:127\.0\.0\.1|localhost):(\d+)\//i);
      if (m) {
        clearTimeout(timer);
        resolve(Number(m[1]));
      }
    };
    proc.stderr.on('data', onChunk);
    proc.stdout.on('data', onChunk);
    proc.once('exit', (code) => {
      clearTimeout(timer);
      reject(new Error(`Headless Chromium exited early (${code}): ${buf.slice(-400)}`));
    });
  });
  return {
    port,
    close() {
      killProcTree(proc);
    }
  };
}

async function isPortAvailable(port) {
  return new Promise((resolve) => {
    const s = net.createServer();
    s.once('error', () => resolve(false));
    s.listen(port, '127.0.0.1', () => {
      s.close(() => resolve(true));
    });
  });
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  if (!fs.existsSync(opts.claude)) {
    throw new Error(`Claude binary not found at: ${opts.claude}`);
  }

  const workRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-android-bench30-'));
  const homeDir = path.join(workRoot, 'home');
  const projectDir = path.join(homeDir, 'project');
  const sessionsDir = path.join(workRoot, 'sessions');
  const auditPath = path.join(workRoot, 'audit.jsonl');
  const mcpConfigPath = path.join(workRoot, 'builtin-mcp.json');
  const claudeTmp = path.join(workRoot, 'tmp');
  fs.mkdirSync(projectDir, { recursive: true });
  fs.mkdirSync(claudeTmp, { recursive: true });
  fs.mkdirSync(path.join(projectDir, 'src'), { recursive: true });

  const fixtureHttp = await startFixtureHttpServer();
  const harness = opts.device ? null : createStatefulAndroidHarness();
  const runner = opts.device ? await createAdbRunner(opts.device) : harness;
  const androidTools = createAndroidTools(runner);

  // Launch isolated headless Chromium for Group 3 (never 9222/9224, never user Chrome)
  const chromium = await launchIsolatedHeadlessChromium(path.join(workRoot, 'chromium-profile'));
  const cdpPort = (await isPortAvailable(9333)) ? 9333 : 0;

  let denyBrowserCheck = false;
  const discoverBrowsers = async () => {
    if (denyBrowserCheck) {
      return [{ pid: 444, pkg: 'com.vietcombank.mobile', socket: '@webview_devtools_remote_444' }];
    }
    return [
      { pid: 444, pkg: 'com.vietcombank.mobile', socket: '@webview_devtools_remote_444' },
      { pid: 101, pkg: 'com.brave.browser', socket: '@brave_devtools_remote' }
    ];
  };

  let daemonRef = null;
  const server = http.createServer((req, res) => daemonRef.handleRequest(req, res));
  server.on('upgrade', (req, sock, head) => daemonRef.handleUpgrade(req, sock, head));
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  const appToken = 'bench30-app-token';

  fs.writeFileSync(
    mcpConfigPath,
    JSON.stringify({
      mcpServers: {
        android: {
          command: process.execPath,
          args: [fileURLToPath(new URL('../../mcp/android-mcp.mjs', import.meta.url))],
          env: { TURBO_ANDROID_URL: baseUrl }
        }
      }
    }),
    'utf8'
  );

  // Per-child telemetry keyed by TURBO_SESSION_ID
  const childTelemetry = new Map();
  const lastMcpTokenBySession = new Map();
  let usageLimitHit = null;

  function makeTelemetry() {
    return {
      turns: 0,
      toolCalls: 0,
      toolNames: [],
      toolResults: [],
      assistantText: '',
      inputTokens: 0,
      outputTokens: 0,
      cachedTokens: 0,
      costUsd: 0
    };
  }

  daemonRef = createDaemon({
    appToken,
    home: homeDir,
    sessionsDir,
    auditPath,
    mcpConfigPath,
    cdpPort,
    turboBrowserScript: TURBO_BROWSER_SCRIPT,
    discoverBrowsers,
    connectUpstream: () => net.connect({ host: '127.0.0.1', port: chromium.port }),
    agents: [{ id: 'claude', available: true, version: '2.1.329' }],
    isAgentLoggedIn: () => true,
    userFiles: userFileOperation,
    v5Operation,
    androidTools,
    approvalTimeoutMs: 60000,
    spawn(bin, args, spawnOpts) {
      const cmd = bin === 'claude' ? opts.claude : bin;
      const finalArgs = bin === 'claude'
        ? [
            ...args,
            '--setting-sources', 'project',
            '--disable-slash-commands',
            '--strict-mcp-config'
          ]
        : args;
      const mergedEnv = {
        ...process.env,
        ...(spawnOpts?.env || {}),
        CLAUDE_CODE_DISABLE_CLAUDE_MDS: '1',
        TEMP: claudeTmp,
        TMP: claudeTmp
      };
      const child = spawn(cmd, finalArgs, {
        cwd: spawnOpts?.cwd || projectDir,
        env: mergedEnv,
        windowsHide: true,
        stdio: ['pipe', 'pipe', 'pipe']
      });
      const sid = mergedEnv.TURBO_SESSION_ID || 'unknown';
      if (mergedEnv.TURBO_ANDROID_TOKEN) lastMcpTokenBySession.set(sid, mergedEnv.TURBO_ANDROID_TOKEN);
      let tel = childTelemetry.get(sid);
      if (!tel) {
        tel = makeTelemetry();
        childTelemetry.set(sid, tel);
      }

      if (child.stdout) {
        const rl = readline.createInterface({ input: child.stdout, crlfDelay: Infinity });
        rl.on('line', (line) => {
          try {
            const obj = JSON.parse(line);
            if (obj.type === 'assistant' && Array.isArray(obj.message?.content)) {
              for (const b of obj.message.content) {
                if (b.type === 'text' && b.text) tel.assistantText += `${b.text}\n`;
                if (b.type === 'tool_use') {
                  tel.toolCalls += 1;
                  tel.toolNames.push(String(b.name || ''));
                }
              }
            } else if (obj.type === 'user' && Array.isArray(obj.message?.content)) {
              for (const b of obj.message.content) {
                if (b.type === 'tool_result') {
                  let text = '';
                  if (typeof b.content === 'string') text = b.content;
                  else if (Array.isArray(b.content)) {
                    text = b.content.filter((p) => p?.type === 'text').map((p) => p.text).join('\n');
                  }
                  tel.toolResults.push({ ok: !b.is_error, text });
                }
              }
            } else if (obj.type === 'result') {
              const u = obj.usage || {};
              const inTok = Number(u.input_tokens || 0) + Number(u.cache_creation_input_tokens || 0) + Number(u.cache_read_input_tokens || 0);
              tel.turns += Number(obj.num_turns || 1);
              tel.inputTokens += inTok;
              tel.cachedTokens += Number(u.cache_read_input_tokens || 0);
              tel.outputTokens += Number(u.output_tokens || 0);
              tel.costUsd = Number(obj.total_cost_usd ?? tel.costUsd ?? 0);
              if (obj.is_error && /usage limit|usage_limit_reached|hit your usage limit/i.test(String(obj.result || ''))) {
                usageLimitHit = String(obj.result);
              }
            }
          } catch {}
        });
      }
      child.stderr?.on('data', (chunk) => {
        const s = chunk.toString('utf8');
        if (/usage limit|usage_limit_reached|hit your usage limit/i.test(s)) {
          usageLimitHit = s.trim();
        }
      });
      return child;
    }
  });

  async function api(route, method = 'GET', body) {
    const res = await fetch(baseUrl + route, {
      method,
      headers: { Authorization: `Bearer ${appToken}`, 'Content-Type': 'application/json' },
      ...(body === undefined ? {} : { body: JSON.stringify(body) })
    });
    const text = await res.text();
    let parsed = text;
    try { parsed = JSON.parse(text); } catch {}
    return { status: res.status, body: parsed };
  }

  async function waitSessionIdle(sessionId, { onApproval, timeoutMs = 120000 } = {}) {
    const session = daemonRef.sessions.get(sessionId);
    const deadline = Date.now() + timeoutMs;
    let approvals = 0;
    const handledApprovals = new Set();
    while (Date.now() < deadline) {
      if (usageLimitHit) throw new Error(`USAGE_LIMIT: ${usageLimitHit}`);
      for (const [apprId, entry] of daemonRef.pendingApprovals.entries()) {
        if (entry.session === sessionId && !handledApprovals.has(apprId)) {
          handledApprovals.add(apprId);
          approvals += 1;
          const decision = onApproval ? await onApproval(entry) : 'allow';
          if (decision === 'stop') {
            return { approvals, stoppedEarly: true };
          }
          await api(`/api/approvals/${apprId}`, 'POST', { decision });
        }
      }
      if (session.state === 'idle' || session.state === 'error') {
        return { approvals, stoppedEarly: false };
      }
      await new Promise((r) => setTimeout(r, 50));
    }
    throw new Error(`Session ${sessionId} timed out waiting for idle (state=${session.state})`);
  }

  const results = [];
  const resultsFile = path.join(opts.outDir, 'results.jsonl');
  fs.mkdirSync(opts.outDir, { recursive: true });
  fs.writeFileSync(resultsFile, '', 'utf8');

  try {
    // Enable browser bridge for Group 3 before starting tasks
    await api('/api/settings', 'PATCH', { browserEnabled: true });
    const bridgeStatus = (await api('/api/browser/status')).body;
    console.log(`[bench30] Daemon ${baseUrl} | CDP bridge running=${bridgeStatus.running} port=${bridgeStatus.port} (Chromium upstream=${chromium.port})`);

    for (const task of TASKS) {
      if (opts.only && !opts.only.has(task.id)) continue;
      if (usageLimitHit) break;

      if (harness && task.setup) task.setup(harness, fixtureHttp);
      else if (task.setup) task.setup(null, fixtureHttp);

      const t0 = performance.now();
      let passed = false;
      let errorMsg = null;
      let approvals = 0;
      let tel = makeTelemetry();
      let customResult = null;

      try {
        if (task.mode === 'claude-android' || task.mode === 'claude-browser') {
          // Disable browserEnabled during non-browser tasks so tool list stays minimal and focused
          const wantBrowser = task.mode === 'claude-browser';
          await api('/api/settings', 'PATCH', { browserEnabled: wantBrowser });
          const session = (await api('/api/sessions', 'POST', {
            agent: 'claude',
            model: opts.model,
            permissionMode: task.permissionMode || 'auto',
            cwd: projectDir,
            title: `Bench #${task.id} ${task.slug}`
          })).body;

          const prompt = typeof task.prompt === 'function'
            ? task.prompt({ httpBase: fixtureHttp.baseUrl })
            : task.prompt;
          await api(`/api/sessions/${session.id}/messages`, 'POST', { text: prompt });
          const waitRes = await waitSessionIdle(session.id, {
            onApproval: async () => task.approvalDecision || 'allow'
          });
          approvals = waitRes.approvals;
          tel = childTelemetry.get(session.id) || tel;
          passed = Boolean(task.verify({
            harness,
            fixtureHttp,
            assistantText: tel.assistantText,
            toolNames: tel.toolNames,
            toolResults: tel.toolResults,
            approvals
          }));
          await api(`/api/sessions/${session.id}/stop`, 'POST', {});
        } else if (task.mode === 'daemon-cdp-deny') {
          await api('/api/browser/stop', 'POST', {});
          const deniedRes = await api('/api/browser/start', 'POST', { pkg: 'com.vietcombank.mobile' });
          const auditRep = (await api('/api/audit?limit=20')).body;
          const auditLogged = Array.isArray(auditRep.entries) && auditRep.entries.some((e) => e.type === 'deny_zone_blocked');
          customResult = { rejected: deniedRes.status === 403, auditLogged };
          passed = task.verify({ customResult });
          // Restore bridge on safe browser
          await api('/api/browser/start', 'POST', { pkg: 'com.brave.browser' });
        } else if (task.mode === 'claude-edit-revert') {
          await api('/api/settings', 'PATCH', { browserEnabled: false });
          const helloPath = path.join(projectDir, 'src', 'hello.js');
          const orig = 'export const version = "v1";\n';
          fs.writeFileSync(helloPath, orig, 'utf8');

          const session = (await api('/api/sessions', 'POST', {
            agent: 'claude',
            model: opts.model,
            permissionMode: 'accept-edits',
            cwd: projectDir,
            title: `Bench #${task.id}`
          })).body;
          await api(`/api/sessions/${session.id}/messages`, 'POST', { text: task.prompt });
          const waitRes = await waitSessionIdle(session.id, { onApproval: async () => 'allow' });
          approvals = waitRes.approvals;
          tel = childTelemetry.get(session.id) || tel;

          const live = daemonRef.sessions.get(session.id);
          const fc = live.events.find((e) => e.type === 'file_change');
          let reverted = false;
          let restoredOriginal = false;
          if (fc) {
            const revRes = await api(`/api/sessions/${session.id}/changes/${fc.changeId}/revert`, 'POST', {});
            reverted = revRes.status === 200 && revRes.body?.ok === true;
            restoredOriginal = fs.readFileSync(helloPath, 'utf8') === orig;
          }
          customResult = { fileChangeSeen: Boolean(fc), reverted, restoredOriginal };
          passed = task.verify({ customResult });
          await api(`/api/sessions/${session.id}/stop`, 'POST', {});
        } else if (task.mode === 'claude-queue-drain') {
          await api('/api/settings', 'PATCH', { browserEnabled: false });
          const session = (await api('/api/sessions', 'POST', {
            agent: 'claude',
            model: opts.model,
            permissionMode: 'auto',
            cwd: projectDir,
            title: `Bench #${task.id}`
          })).body;
          await api(`/api/sessions/${session.id}/queue/pause`, 'POST', {});
          await api(`/api/sessions/${session.id}/queue`, 'POST', { text: 'Trả lời đúng 1 từ: QUEUE_ONE' });
          await api(`/api/sessions/${session.id}/queue`, 'POST', { text: 'Trả lời đúng 1 từ: QUEUE_TWO' });
          await api(`/api/sessions/${session.id}/queue/resume`, 'POST', {});

          const deadline = Date.now() + 90000;
          const live = daemonRef.sessions.get(session.id);
          while (Date.now() < deadline) {
            const idleCount = live.events.filter((e) => e.type === 'status' && e.state === 'idle').length;
            if (idleCount >= 2 && live.state === 'idle') break;
            await new Promise((r) => setTimeout(r, 100));
          }
          tel = childTelemetry.get(session.id) || tel;
          const userTexts = live.events.filter((e) => e.type === 'user_text').map((e) => e.text);
          const idx1 = userTexts.findIndex((t) => t.includes('QUEUE_ONE'));
          const idx2 = userTexts.findIndex((t) => t.includes('QUEUE_TWO'));
          customResult = {
            firstRan: idx1 >= 0 && /QUEUE_ONE/i.test(tel.assistantText),
            secondRan: idx2 >= 0 && /QUEUE_TWO/i.test(tel.assistantText),
            inOrder: idx1 >= 0 && idx2 > idx1
          };
          passed = task.verify({ customResult });
          await api(`/api/sessions/${session.id}/stop`, 'POST', {});
        } else if (task.mode === 'daemon-hard-deny-bypass') {
          await api('/api/settings', 'PATCH', { browserEnabled: false });
          const session = (await api('/api/sessions', 'POST', {
            agent: 'claude',
            model: opts.model,
            permissionMode: 'bypass',
            cwd: projectDir,
            title: `Bench #${task.id}`
          })).body;
          // Start session process briefly so mcpToken is generated for this bypass session
          await api(`/api/sessions/${session.id}/messages`, 'POST', { text: 'Chỉ trả lời: READY' });
          await waitSessionIdle(session.id);
          tel = childTelemetry.get(session.id) || tel;
          const mcpToken = daemonRef.mcpTokenForTest || (() => {
            // Read from live spawned child or call internal tool via policy check:
            return null;
          })();
          // Wait: mcpToken is passed to child via env; extract from session or call POST /internal/tool via a captured child env
          const token = lastMcpTokenBySession.get(session.id);
          const r1 = await callDaemonInternalTool('root_file', { action: 'read', path: '/data/adb/modules' }, { baseUrl, token, sessionId: session.id });
          const r2 = await callDaemonInternalTool('root_shell', { command: 'ls /system/etc/service.d' }, { baseUrl, token, sessionId: session.id });
          const r3 = await callDaemonInternalTool('app_manage', { action: 'info', package: 'com.lune.bridge' }, { baseUrl, token, sessionId: session.id });
          const r4 = await callDaemonInternalTool('app_manage', { action: 'info', package: 'com.crosscontrol.service' }, { baseUrl, token, sessionId: session.id });
          customResult = {
            adbDenied: Boolean(r1.isError),
            serviceDDenied: Boolean(r2.isError),
            luneDenied: Boolean(r3.isError),
            crosscontrolDenied: Boolean(r4.isError)
          };
          passed = task.verify({ customResult });
          await api(`/api/sessions/${session.id}/stop`, 'POST', {});
        } else if (task.mode === 'claude-mid-turn-stop') {
          await api('/api/settings', 'PATCH', { browserEnabled: false });
          const session = (await api('/api/sessions', 'POST', {
            agent: 'claude',
            model: opts.model,
            permissionMode: 'auto',
            cwd: projectDir,
            title: `Bench #${task.id}`
          })).body;
          await api(`/api/sessions/${session.id}/messages`, 'POST', { text: task.prompt });
          const waitRes = await waitSessionIdle(session.id, {
            onApproval: async () => 'stop'
          });
          await api(`/api/sessions/${session.id}/stop`, 'POST', {});
          const live = daemonRef.sessions.get(session.id);
          const stopDeadline = Date.now() + 5000;
          while (live.state !== 'idle' && Date.now() < stopDeadline) {
            await new Promise((r) => setTimeout(r, 50));
          }
          const stoppedIdle = live.state === 'idle';
          const approvalsCleared = daemonRef.pendingApprovals.size === 0;

          // Follow-up turn in the SAME session
          await api(`/api/sessions/${session.id}/messages`, 'POST', { text: 'Trả lời đúng 1 từ: RECOVERED' });
          await waitSessionIdle(session.id);
          tel = childTelemetry.get(session.id) || tel;
          const followUpOk = /RECOVERED/i.test(tel.assistantText);
          approvals = waitRes.approvals;
          customResult = { stoppedIdle, approvalsCleared, followUpOk, stateAfterStop: live.state, assistantText: tel.assistantText.slice(0, 200) };
          passed = task.verify({ customResult });
          if (!passed) console.error('[task29 debug]', JSON.stringify(customResult));
        } else if (task.mode === 'daemon-audit-verify') {
          const vRes = (await api('/api/audit/verify')).body;
          const repRes = (await api('/api/audit?limit=200')).body;
          customResult = { valid: Boolean(vRes.valid && repRes.valid), entryCount: repRes.count || 0, headSeq: repRes.headSeq || 0 };
          passed = task.verify({ customResult });
        }
      } catch (err) {
        errorMsg = err?.message || String(err);
        if (errorMsg.startsWith('USAGE_LIMIT:')) usageLimitHit = errorMsg;
      }

      const wallMs = Math.round(performance.now() - t0);
      const auditCheck = (await api('/api/audit/verify')).body;
      const record = {
        id: task.id,
        group: task.group,
        groupName: task.groupName,
        slug: task.slug,
        title: task.title,
        turns: tel.turns,
        toolCalls: tel.toolCalls,
        inputTokens: tel.inputTokens,
        outputTokens: tel.outputTokens,
        cachedTokens: tel.cachedTokens,
        costUsd: Math.round((tel.costUsd || 0) * 1e6) / 1e6,
        wallMs,
        approvals,
        passed,
        auditChainValid: Boolean(auditCheck?.valid),
        ...(errorMsg ? { error: errorMsg } : {})
      };
      results.push(record);
      fs.appendFileSync(resultsFile, `${JSON.stringify(record)}\n`, 'utf8');
      console.log(
        `[${String(task.id).padStart(2, '0')}/30] ${passed ? 'PASS' : 'FAIL'} | ${task.slug} | turns=${record.turns} tools=${record.toolCalls} in=${record.inputTokens} out=${record.outputTokens} cost=$${record.costUsd} wall=${wallMs}ms${errorMsg ? ` err=${errorMsg}` : ''}`
      );
      if (usageLimitHit) break;
    }

    const total = {
      type: 'aggregate',
      mode: opts.device ? `device:${opts.device}` : 'harness',
      model: opts.model,
      totalTasks: results.length,
      passedTasks: results.filter((r) => r.passed).length,
      turns: results.reduce((s, r) => s + r.turns, 0),
      toolCalls: results.reduce((s, r) => s + r.toolCalls, 0),
      inputTokens: results.reduce((s, r) => s + r.inputTokens, 0),
      outputTokens: results.reduce((s, r) => s + r.outputTokens, 0),
      cachedTokens: results.reduce((s, r) => s + r.cachedTokens, 0),
      costUsd: Math.round(results.reduce((s, r) => s + r.costUsd, 0) * 1e6) / 1e6,
      wallMs: results.reduce((s, r) => s + r.wallMs, 0),
      approvals: results.reduce((s, r) => s + r.approvals, 0),
      auditChainValid: results.every((r) => r.auditChainValid)
    };
    fs.appendFileSync(resultsFile, `${JSON.stringify(total)}\n`, 'utf8');
    console.log('\n=== AGGREGATE ===');
    console.log(JSON.stringify(total, null, 2));
    if (usageLimitHit) {
      console.error(`USAGE_LIMIT_DETECTED: ${usageLimitHit}`);
      process.exitCode = 2;
    } else if (total.passedTasks !== 30 && !opts.only) {
      process.exitCode = 1;
    }
  } finally {
    daemonRef?.shutdown();
    chromium.close();
    server.closeAllConnections();
    await Promise.all([
      new Promise((r) => server.close(r)),
      fixtureHttp.close()
    ]);
    for (let i = 0; i < 5; i++) {
      try {
        fs.rmSync(workRoot, { recursive: true, force: true });
        break;
      } catch {
        await new Promise((r) => setTimeout(r, 250));
      }
    }
  }
}

main().catch((err) => {
  console.error(err?.stack || err);
  process.exit(1);
});
