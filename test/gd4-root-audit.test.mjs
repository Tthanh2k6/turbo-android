import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { PassThrough } from 'node:stream';
import test from 'node:test';
import { createAndroidTools, TOOL_DEFINITIONS } from '../daemon/android-tools.mjs';
import { PERMISSION_MODES, evaluatePolicy } from '../daemon/agent-policy.mjs';
import { createAuditLog, readAuditReport, verifyAuditChain } from '../daemon/audit-log.mjs';
import { normalizeToolName } from '../daemon/tool-names.mjs';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import { callDaemonInternalTool } from '../mcp/android-mcp.mjs';

function makeRunner(overrides = {}) {
  const commands = [];
  const files = new Map(Object.entries(overrides.files || {}));
  const symlinks = new Map(Object.entries(overrides.symlinks || {}));
  return {
    commands,
    files,
    async hostShell(cmd) {
      commands.push(cmd);
      if (overrides.onCommand) {
        const res = await overrides.onCommand(cmd);
        if (res !== undefined) return res;
      }
      if (cmd.startsWith('test -L ')) {
        const m = cmd.match(/^test -L '([^']+)'/);
        const p = m?.[1] || '';
        return { stdout: symlinks.has(p) ? '__TURBO_SYMLINK__\n' : '', stderr: '', code: 0 };
      }
      if (cmd.startsWith('realpath ')) {
        const m = cmd.match(/^realpath '([^']+)'/);
        const p = m?.[1] || '';
        if (symlinks.has(p)) return { stdout: `${symlinks.get(p)}\n`, stderr: '', code: 0 };
        return { stdout: `${p}\n`, stderr: '', code: 0 };
      }
      if (cmd.startsWith('settings get ')) {
        return { stdout: '1\n', stderr: '', code: 0 };
      }
      if (cmd.startsWith('settings put ')) {
        return { stdout: '', stderr: '', code: 0 };
      }
      if (cmd.startsWith('dumpsys package ')) {
        return { stdout: 'Package [com.example.app] versionName=1.2.3\n', stderr: '', code: 0 };
      }
      if (cmd.startsWith('stat ')) {
        return { stdout: 'regular file|12|644|0:0|1700000000\n', stderr: '', code: 0 };
      }
      if (cmd.startsWith('ls -la ')) {
        return { stdout: '-rw-r--r-- 1 root root 12 demo.txt\n', stderr: '', code: 0 };
      }
      if (cmd.startsWith('head -c ')) {
        const m = cmd.match(/'([^']+)'/);
        const p = m?.[1] || '';
        const text = files.get(p) ?? 'hello-from-file\n';
        if (cmd.includes('| base64')) {
          return { stdout: Buffer.from(text, 'utf8').toString('base64') + '\n', stderr: '', code: 0 };
        }
        return { stdout: text, stderr: '', code: 0 };
      }
      if (cmd.startsWith('printf ') && cmd.includes('| base64 -d > ')) {
        const m = cmd.match(/^printf '%s' '([^']*)' \| base64 -d > '([^']+)'$/);
        if (m) {
          files.set(m[2], Buffer.from(m[1], 'base64').toString('utf8'));
        }
        return { stdout: '', stderr: '', code: 0 };
      }
      if (cmd.startsWith('logcat ')) {
        return {
          stdout: [
            '11-20 10:00:00.000 I/Auth: Authorization: Bearer super-secret-jwt-token-xyz',
            '11-20 10:00:01.000 I/Cdp: GET http://127.0.0.1:9333/json?token=abcdef1234567890abcdef1234567890',
            '11-20 10:00:02.000 I/Session: hex=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef',
            '11-20 10:00:03.000 I/App: normal log line'
          ].join('\n'),
          stderr: '',
          code: 0
        };
      }
      if (cmd === 'dumpsys battery') return { stdout: 'level: 85\n', stderr: '', code: 0 };
      if (cmd === 'cat /proc/meminfo') return { stdout: 'MemTotal: 8000000 kB\n', stderr: '', code: 0 };
      if (cmd === 'df -h /data /sdcard') return { stdout: '/data 100G 20G 80G\n', stderr: '', code: 0 };
      if (cmd === 'dumpsys thermalservice') return { stdout: 'Thermal Status: 0\n', stderr: '', code: 0 };
      if (cmd.startsWith('dumpsys ')) return { stdout: 'service ok\n', stderr: '', code: 0 };
      return { stdout: 'ok\n', stderr: '', code: 0 };
    },
    async sleep() {}
  };
}

test('TOOL_DEFINITIONS includes all 6 root tools and tool-names normalizes aliases', () => {
  const names = TOOL_DEFINITIONS.map((t) => t.name);
  for (const expected of ['settings_get', 'settings_put', 'app_manage', 'root_file', 'system_diagnostics', 'power_saver']) {
    assert.ok(names.includes(expected), `missing ${expected}`);
  }
  assert.equal(normalizeToolName('mcp_android_settingsGet'), 'mcp__android__settings_get');
  assert.equal(normalizeToolName('android.app-manage'), 'mcp__android__app_manage');
  assert.equal(normalizeToolName('android/rootFile'), 'mcp__android__root_file');
  assert.equal(normalizeToolName('systemDiagnostics'), 'system_diagnostics');
  assert.equal(normalizeToolName('power-saver'), 'power_saver');
});

test('GĐ4 policy tiers & immutable hard-denies across all 5 permission modes', () => {
  // 1. settings_get -> allow everywhere
  for (const mode of PERMISSION_MODES) {
    assert.equal(evaluatePolicy('settings_get', { namespace: 'global', key: 'device_name' }, { mode }).decision, 'allow');
  }

  // 2. settings_put -> hard-deny security keys in ALL modes including bypass; other keys ask(high) except plan(deny)/bypass(allow)
  for (const secKey of ['adb_enabled', 'development_settings_enabled', 'enabled_accessibility_services', 'install_non_market_apps', 'verifier_verify_adb_installs']) {
    for (const mode of PERMISSION_MODES) {
      assert.equal(evaluatePolicy('settings_put', { namespace: 'global', key: secKey, value: '1' }, { mode }).decision, 'deny', `${secKey}/${mode}`);
    }
  }
  assert.equal(evaluatePolicy('settings_put', { namespace: 'system', key: 'screen_brightness', value: '120' }, { mode: 'auto' }).decision, 'ask');
  assert.equal(evaluatePolicy('settings_put', { namespace: 'system', key: 'screen_brightness', value: '120' }, { mode: 'auto' }).risk, 'high');
  assert.equal(evaluatePolicy('settings_put', { namespace: 'system', key: 'screen_brightness', value: '120' }, { mode: 'plan' }).decision, 'deny');
  assert.equal(evaluatePolicy('settings_put', { namespace: 'system', key: 'screen_brightness', value: '120' }, { mode: 'bypass' }).decision, 'allow');

  // 3. app_manage -> hard-deny core, Lune, CrossControl, xiaoxin.tweaks, deny-zones in ALL modes
  for (const protectedPkg of [
    'android', 'com.android.systemui', 'com.android.settings', 'me.weishu.kernelsu',
    'vn.trungthanh.turboandroid', 'com.xiaoxin.tweaks', 'com.lune.bridge', 'com.crosscontrol.service',
    'com.vietcombank.mobile', 'vn.gov.eid', 'com.x8bit.bitwarden'
  ]) {
    for (const mode of PERMISSION_MODES) {
      for (const action of ['info', 'force_stop', 'clear_data']) {
        assert.equal(
          evaluatePolicy('app_manage', { action, package: protectedPkg }, { mode }).decision,
          'deny',
          `${action} ${protectedPkg} in ${mode}`
        );
      }
    }
  }
  assert.equal(evaluatePolicy('app_manage', { action: 'info', package: 'com.example.app' }, { mode: 'manual' }).decision, 'allow');
  const fsPolicy = evaluatePolicy('app_manage', { action: 'force_stop', package: 'com.example.app' }, { mode: 'auto' });
  assert.equal(fsPolicy.decision, 'ask');
  assert.equal(fsPolicy.risk, 'medium');
  const cdPolicy = evaluatePolicy('app_manage', { action: 'clear_data', package: 'com.example.app' }, { mode: 'auto' });
  assert.equal(cdPolicy.decision, 'ask');
  assert.equal(cdPolicy.risk, 'high');

  // 4. root_file -> hard-deny sensitive roots, allow Download/tmp reads, ask(medium) other reads, ask(high) writes
  for (const deniedPath of [
    '/data/adb/modules',
    '/data/adb/service.d/99.sh',
    '/system/etc/service.d/init.sh',
    '/etc/turbo-android/token',
    '/var/log/turbo-android/audit.jsonl',
    '/dev/block/sda1',
    '/data/misc/keystore/user_0',
    '/data/system/users/0.xml',
    '/data/data/com.vcb.mobile/shared_prefs/a.xml',
    '/data/data/vn.gov.eid/files/id',
    '/sdcard/Download/../../etc/turbo-android/token'
  ]) {
    for (const mode of PERMISSION_MODES) {
      assert.equal(
        evaluatePolicy('root_file', { action: 'read', path: deniedPath }, { mode }).decision,
        'deny',
        `${deniedPath}/${mode}`
      );
    }
  }
  for (const safeRead of ['/sdcard/Download/report.txt', '/data/local/tmp/out.log']) {
    for (const action of ['stat', 'list', 'read']) {
      assert.equal(evaluatePolicy('root_file', { action, path: safeRead }, { mode: 'manual' }).decision, 'allow');
    }
  }
  const otherRead = evaluatePolicy('root_file', { action: 'read', path: '/system/build.prop' }, { mode: 'auto' });
  assert.equal(otherRead.decision, 'ask');
  assert.equal(otherRead.risk, 'medium');
  const writePolicy = evaluatePolicy('root_file', { action: 'write', path: '/data/local/tmp/test.txt', content: 'hi' }, { mode: 'auto' });
  assert.equal(writePolicy.decision, 'ask');
  assert.equal(writePolicy.risk, 'high');
  assert.equal(evaluatePolicy('root_file', { action: 'write', path: '/data/local/tmp/test.txt', content: 'hi' }, { mode: 'plan' }).decision, 'deny');
  assert.equal(evaluatePolicy('root_file', { action: 'write', path: '/data/local/tmp/test.txt', content: 'hi' }, { mode: 'bypass' }).decision, 'allow');

  // 5. system_diagnostics -> allow read-only, block clipboard/autofill/passwd dumpsys in all modes
  assert.equal(evaluatePolicy('system_diagnostics', { kind: 'logcat', lines: 50 }, { mode: 'manual' }).decision, 'allow');
  assert.equal(evaluatePolicy('system_diagnostics', { kind: 'dumpsys', service: 'battery' }, { mode: 'manual' }).decision, 'allow');
  for (const blockedSvc of ['clipboard', 'autofill', 'passwd', 'lock_settings']) {
    for (const mode of PERMISSION_MODES) {
      assert.equal(
        evaluatePolicy('system_diagnostics', { kind: 'dumpsys', service: blockedSvc }, { mode }).decision,
        'deny'
      );
    }
  }

  // 6. power_saver -> status allow, mutations ask(medium), protected packages denied
  assert.equal(evaluatePolicy('power_saver', { action: 'status' }, { mode: 'manual' }).decision, 'allow');
  const psMut = evaluatePolicy('power_saver', { action: 'set_low_power', enabled: true }, { mode: 'auto' });
  assert.equal(psMut.decision, 'ask');
  assert.equal(psMut.risk, 'medium');
  for (const pkg of ['com.lune.core', 'com.crosscontrol.app', 'me.weishu.kernelsu', 'vn.trungthanh.turboandroid']) {
    assert.equal(
      evaluatePolicy('power_saver', { action: 'app_standby_bucket', package: pkg, bucket: 'rare' }, { mode: 'bypass' }).decision,
      'deny'
    );
  }
});

test('GĐ4 execution: realpath symlink confinement, logcat token redaction, base64 write and strict validation', async () => {
  const runner = makeRunner({
    symlinks: {
      '/sdcard/Download/escape': '/etc/passwd',
      '/data/local/tmp/leak': '/data/adb/secret',
      '/data/local/tmp/link_write': '/data/local/tmp/real.txt'
    }
  });
  const tools = createAndroidTools(runner);

  // Symlink escape out of /sdcard/Download or /data/local/tmp is blocked at runtime
  const esc = await tools.executeTool('root_file', { action: 'read', path: '/sdcard/Download/escape' });
  assert.equal(esc.isError, true);
  assert.equal(esc.decision, 'deny');

  const adbLink = await tools.executeTool('root_file', { action: 'read', path: '/data/local/tmp/leak' });
  assert.equal(adbLink.isError, true);
  assert.equal(adbLink.decision, 'deny');

  const symWrite = await tools.executeTool('root_file', { action: 'write', path: '/data/local/tmp/link_write', content: 'x' });
  assert.equal(symWrite.isError, true);
  assert.equal(symWrite.decision, 'deny');

  // Safe write + read (utf8 and base64)
  const wRes = await tools.executeTool('root_file', {
    action: 'write',
    path: '/data/local/tmp/ok.txt',
    content: 'Xin chào GĐ4'
  });
  assert.equal(wRes.isError, false);
  assert.match(wRes.content[0].text, /14 bytes/);
  assert.equal(runner.files.get('/data/local/tmp/ok.txt'), 'Xin chào GĐ4');

  const rRes = await tools.executeTool('root_file', { action: 'read', path: '/data/local/tmp/ok.txt' });
  assert.equal(rRes.isError, false);
  assert.equal(rRes.content[0].text, 'Xin chào GĐ4');

  const b64Read = await tools.executeTool('root_file', {
    action: 'read',
    path: '/data/local/tmp/ok.txt',
    encoding: 'base64'
  });
  assert.equal(b64Read.isError, false);
  assert.equal(b64Read.content[0].text, Buffer.from('Xin chào GĐ4', 'utf8').toString('base64'));

  // Parameter validation rejects shell injection without executing hostShell
  const beforeCount = runner.commands.length;
  assert.equal((await tools.executeTool('settings_get', { namespace: 'global', key: 'x;reboot' })).isError, true);
  assert.equal((await tools.executeTool('app_manage', { action: 'info', package: 'com.a;id' })).isError, true);
  assert.equal((await tools.executeTool('system_diagnostics', { kind: 'dumpsys', service: 'battery;id' })).isError, true);
  assert.equal((await tools.executeTool('system_diagnostics', { kind: 'logcat', filter: '$(id)' })).isError, true);
  assert.equal(runner.commands.length, beforeCount);

  // logcat redacts Bearer, ?token=, and 32+ hex tokens
  const logRes = await tools.executeTool('system_diagnostics', { kind: 'logcat', lines: 50 });
  assert.equal(logRes.isError, false);
  const logText = logRes.content[0].text;
  assert.ok(!logText.includes('super-secret-jwt-token-xyz'));
  assert.ok(!logText.includes('abcdef1234567890abcdef1234567890'));
  assert.ok(!logText.includes('0123456789abcdef0123456789abcdef'));
  assert.ok(logText.includes('[REDACTED]'));
  assert.ok(logText.includes('normal log line'));
});

test('Audit SHA-256 chain: truncation/hashing of write content, all event types, GET /api/audit?limit=50 newest first & tamper detection', async (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-gd4-audit-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));

  const runner = makeRunner();
  const auditPath = path.join(dir, 'audit.jsonl');
  const children = [];
  const daemon = createDaemon({
    token: 'app-secret',
    home: dir,
    sessionsDir: path.join(dir, 'sessions'),
    auditPath,
    mcpConfigPath: path.join(dir, 'builtin.json'),
    androidTools: createAndroidTools(runner),
    agents: [{ id: 'claude', available: true }],
    isAgentLoggedIn: () => true,
    spawn(command, args, opts) {
      const child = new EventEmitter();
      Object.assign(child, {
        command, args, opts,
        stdin: new PassThrough(), stdout: new PassThrough(), stderr: new PassThrough(),
        exitCode: null,
        kill() { this.exitCode = 0; this.emit('close', 0); }
      });
      children.push(child);
      return child;
    }
  });

  const server = http.createServer(daemon.handleRequest);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  t.after(async () => {
    daemon.shutdown();
    for (const c of children) c.kill();
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
  });

  async function api(route, method = 'GET', body, headers = {}, token = 'app-secret') {
    const res = await fetch(baseUrl + route, {
      method,
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json', ...headers },
      ...(body !== undefined ? { body: JSON.stringify(body) } : {})
    });
    return { status: res.status, body: await res.json() };
  }

  const session = (await api('/api/sessions', 'POST', { agent: 'claude', cwd: dir })).body;
  await api(`/api/sessions/${session.id}/messages`, 'POST', { text: 'run' });
  const mcpToken = children[0].opts.env.TURBO_ANDROID_TOKEN;

  // 1. Trigger deny_zone_blocked + policy_deny
  await callDaemonInternalTool('app_manage', { action: 'info', package: 'com.vcb.mobile' }, {
    baseUrl, token: mcpToken, sessionId: session.id
  });

  // 2. Trigger approval_requested + approval_resolved + high_risk_tool_result with raw write content that MUST NOT appear in audit
  const rawSecretContent = 'TOP_SECRET_WRITE_PAYLOAD_' + 'X'.repeat(700);
  const expectedBytes = Buffer.byteLength(rawSecretContent, 'utf8');
  const expectedSha256 = crypto.createHash('sha256').update(rawSecretContent, 'utf8').digest('hex');

  const writePromise = callDaemonInternalTool(
    'root_file',
    { action: 'write', path: '/data/local/tmp/secret.txt', content: rawSecretContent },
    { baseUrl, token: mcpToken, sessionId: session.id }
  );
  for (let i = 0; i < 100 && daemon.pendingApprovals.size === 0; i++) {
    await new Promise((r) => setTimeout(r, 10));
  }
  const pending = [...daemon.pendingApprovals.values()][0];
  assert.ok(pending);
  await api(`/api/approvals/${pending.approvalId}`, 'POST', { decision: 'allow' });
  const writeResult = await writePromise;
  assert.equal(writeResult.isError, false);

  // 3. Long args (>500 chars) are truncated in audit
  await callDaemonInternalTool('root_file', { action: 'read', path: '/data/local/tmp/' + 'a'.repeat(650) }, {
    baseUrl, token: mcpToken, sessionId: session.id
  });
  const longAuditFile = path.join(dir, 'long-audit.jsonl');
  const longLog = createAuditLog(longAuditFile);
  const rec = longLog.append({
    type: 'tool_executed',
    tool: 'test',
    summary: 'long-args-check',
    args: { payload: 'Z'.repeat(900) }
  });
  assert.ok(rec.summary.split(' | args=')[1].length <= 500);
  const daemonRows = fs.readFileSync(auditPath, 'utf8').trimEnd().split('\n').map(JSON.parse);
  const longDaemonRow = daemonRows.find((r) => r.tool === 'mcp__android__root_file' && r.type === 'tool_executed');
  assert.ok(longDaemonRow);
  assert.ok(longDaemonRow.summary.split(' | args=')[1].length <= 500);

  // Verify raw write content NEVER stored, sha256 + byte length stored
  const auditFileRaw = fs.readFileSync(auditPath, 'utf8');
  assert.equal(auditFileRaw.includes('TOP_SECRET_WRITE_PAYLOAD_'), false);
  assert.ok(auditFileRaw.includes(expectedSha256));
  assert.ok(auditFileRaw.includes(String(expectedBytes)));

  // GET /api/audit auth & limit validation
  assert.equal((await api('/api/audit', 'GET', undefined, {}, 'bad')).status, 401);
  assert.equal((await api('/api/audit', 'GET', undefined, {}, mcpToken)).status, 403);
  assert.equal((await api('/api/audit?limit=0')).status, 400);
  assert.equal((await api('/api/audit?limit=201')).status, 400);
  assert.equal((await api('/api/audit?limit=abc')).status, 400);

  const report = (await api('/api/audit?limit=50')).body;
  assert.equal(report.valid, true);
  assert.equal(report.brokenAtSeq, null);
  assert.equal(report.count, report.entries.length);
  assert.equal(report.headSeq, report.count);
  assert.match(report.headHash, /^[0-9a-f]{64}$/);
  // Newest first
  for (let i = 1; i < report.entries.length; i++) {
    assert.ok(report.entries[i - 1].seq > report.entries[i].seq);
  }
  assert.ok(report.entries.some((e) => e.type === 'deny_zone_blocked'));
  assert.ok(report.entries.some((e) => e.type === 'policy_deny'));
  assert.ok(report.entries.some((e) => e.type === 'approval_requested'));
  assert.ok(report.entries.some((e) => e.type === 'approval_resolved'));
  assert.ok(report.entries.some((e) => e.type === 'high_risk_tool_result'));

  const limited = (await api('/api/audit?limit=2')).body;
  assert.equal(limited.entries.length, 2);
  assert.equal(limited.entries[0].seq, report.headSeq);

  // Tamper line 2 and verify brokenAtSeq reported by both /api/audit and /api/audit/verify
  const lines = auditFileRaw.trimEnd().split('\n');
  const row2 = JSON.parse(lines[1]);
  row2.summary = 'tampered-entry';
  lines[1] = JSON.stringify(row2);
  fs.writeFileSync(auditPath, lines.join('\n') + '\n', 'utf8');

  const broken = (await api('/api/audit?limit=50')).body;
  assert.equal(broken.valid, false);
  assert.equal(broken.brokenAtSeq, 2);
  assert.deepEqual((await api('/api/audit/verify')).body, { valid: false, brokenAtSeq: 2 });
  assert.deepEqual(readAuditReport(auditPath, { limit: 10 }).brokenAtSeq, 2);
  assert.deepEqual(verifyAuditChain(auditPath), { valid: false, brokenAtSeq: 2 });
});
