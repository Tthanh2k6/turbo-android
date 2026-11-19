import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import http from 'node:http';
import { execFileSync } from 'node:child_process';
import { EventEmitter } from 'node:events';
import { PassThrough } from 'node:stream';
import { createDaemon } from '../daemon/turbo-android-d.mjs';
import { operation } from '../daemon/v4.mjs';
import { userFileOperation } from '../daemon/user-files.mjs';

function fakeChild(command, args, opts) {
  const child = new EventEmitter();
  Object.assign(child, {
    command,
    args,
    opts,
    stdin: new PassThrough(),
    stdout: new PassThrough(),
    stderr: new PassThrough(),
    exitCode: null,
    close(code = 0) {
      if (this.exitCode !== null) return;
      this.exitCode = code;
      this.emit('close', code);
    },
    kill(signal) {
      this.signal = signal;
      this.close(1);
    }
  });
  return child;
}

function git(root, ...args) {
  return execFileSync('git', ['-c', 'safe.directory=*', '-C', root, ...args], {
    encoding: 'utf8',
    env: {
      ...process.env,
      GIT_CONFIG_NOSYSTEM: '1',
      GIT_CONFIG_GLOBAL: process.platform === 'win32' ? 'NUL' : '/dev/null',
      GIT_AUTHOR_NAME: 'Test',
      GIT_AUTHOR_EMAIL: 'test@example.test',
      GIT_COMMITTER_NAME: 'Test',
      GIT_COMMITTER_EMAIL: 'test@example.test'
    }
  }).trim();
}

function repo(root) {
  git(root, 'init', '-b', 'main');
  git(root, 'config', 'core.autocrlf', 'false');
  git(root, 'config', 'user.name', 'Test');
  git(root, 'config', 'user.email', 'test@example.test');
}

async function fixture(t, extra = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-v4-'));
  const home = path.join(dir, 'home');
  const root = path.join(home, 'project');
  fs.mkdirSync(root, { recursive: true });
  const children = [];
  const calls = [];
  const options = {
    token: 'secret',
    home,
    sessionsDir: path.join(dir, 'sessions'),
    auditPath: path.join(dir, 'audit.jsonl'),
    mcpConfigPath: path.join(dir, 'builtin.json'),
    agents: ['claude', 'codex', 'agy', 'opencode'].map(id => ({ id, available: true, version: '1.0.0' })),
    isAgentLoggedIn: () => true,
    userFiles: userFileOperation,
    async v4Operation(request) {
      calls.push(request);
      return operation(request);
    },
    spawn(command, args, opts) {
      const child = fakeChild(command, args, opts);
      children.push(child);
      extra.onSpawn?.(child);
      return child;
    },
    ...extra
  };
  const daemon = createDaemon(options);
  const server = http.createServer(daemon.handleRequest);
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  const headers = { Authorization: 'Bearer secret', 'Content-Type': 'application/json' };
  async function request(route, method = 'GET', body, token = 'secret') {
    const res = await fetch(base + route, {
      method,
      headers: { ...headers, Authorization: `Bearer ${token}` },
      ...(body === undefined ? {} : { body: JSON.stringify(body) })
    });
    return { status: res.status, body: await res.json() };
  }
  const query = (route, values = {}) => `${route}?${new URLSearchParams({ root, ...values })}`;
  t.after(async () => {
    daemon.shutdown();
    children.forEach(child => {
      child.close();
      child.stdin.destroy();
      child.stdout.destroy();
      child.stderr.destroy();
    });
    server.closeAllConnections();
    await new Promise(resolve => server.close(resolve));
    fs.rmSync(dir, { recursive: true, force: true });
  });
  return { dir, home, root, base, headers, daemon, options, request, query, children, calls };
}

test('v4 routes require app auth and reject unsupported methods', async t => {
  const f = await fixture(t);
  const routes = [
    ['/api/sessions/nope/attachments', 'POST'],
    ['/api/commands', 'GET'],
    ['/api/events', 'GET'],
    ['/api/github/prs', 'GET'],
    ['/api/github/pr?number=1', 'GET'],
    ['/api/github/pr', 'POST'],
    ['/api/github/pr/checkout', 'POST']
  ];
  for (const [route, method] of routes) {
    const res = await f.request(route, method, method === 'POST' ? {} : undefined, 'wrong');
    assert.equal(res.status, 401, route);
  }
  assert.equal((await f.request('/api/sessions/nope/attachments', 'GET')).status, 404);
  assert.equal((await f.request('/api/commands', 'POST', {})).status, 404);
  assert.equal((await f.request('/api/events', 'POST', {})).status, 404);
  assert.equal((await f.request('/api/github/prs', 'POST', {})).status, 404);
  assert.equal((await f.request('/api/github/pr/checkout', 'GET')).status, 404);
});

test('attachments: upload saves into <session cwd>/.turbo-uploads/, enforces confinement/symlinks/20 MB cap, and messages append @<path>', async t => {
  const f = await fixture(t);
  assert.equal((await f.request('/api/sessions/missing/attachments', 'POST', { name: 'a.txt', mime: 'text/plain', dataBase64: 'aGVsbG8=' })).status, 404);

  const session = (await f.request('/api/sessions', 'POST', { cwd: f.root, agent: 'claude' })).body;
  const payload = Buffer.from('hello world attachment');
  const uploaded = await f.request(`/api/sessions/${session.id}/attachments`, 'POST', {
    name: 'my screenshot (1).png',
    mime: 'image/png',
    dataBase64: payload.toString('base64')
  });
  assert.equal(uploaded.status, 200);
  assert.match(uploaded.body.path, /^\.turbo-uploads\/\d{8}-\d{6}-my_screenshot_1_\.png$/);
  assert.equal(uploaded.body.name, 'my_screenshot_1_.png');
  assert.equal(uploaded.body.mime, 'image/png');
  assert.equal(uploaded.body.size, payload.length);
  assert.deepEqual(fs.readFileSync(path.join(f.root, uploaded.body.path)), payload);

  const second = await f.request(`/api/sessions/${session.id}/attachments`, 'POST', {
    name: 'my screenshot (1).png',
    mime: 'image/png',
    dataBase64: Buffer.from('second').toString('base64')
  });
  assert.equal(second.status, 200);
  assert.notEqual(second.body.path, uploaded.body.path);

  for (const badName of ['', '.', '..', '../escape.txt', '..\\escape.txt', 'sub/file.txt', 'sub\\file.txt', 'a..b.txt', '/etc/passwd', 'C:/win.ini', 'null\0.txt']) {
    const res = await f.request(`/api/sessions/${session.id}/attachments`, 'POST', {
      name: badName,
      mime: 'text/plain',
      dataBase64: payload.toString('base64')
    });
    assert.equal(res.status, 400, `Expected 400 for name: ${badName}`);
  }

  assert.equal((await f.request(`/api/sessions/${session.id}/attachments`, 'POST', {
    name: 'bad.bin',
    mime: 'application/octet-stream',
    dataBase64: '%%%not-base64%%%'
  })).status, 400);

  // 20 MB cap check
  const tooLargeB64 = Buffer.alloc(20 * 1024 * 1024 + 1, 65).toString('base64');
  const oversized = await f.request(`/api/sessions/${session.id}/attachments`, 'POST', {
    name: 'huge.bin',
    mime: 'application/octet-stream',
    dataBase64: tooLargeB64
  });
  assert.equal(oversized.status, 413);

  // Symlink escape checks on .turbo-uploads and session cwd
  const outside = path.join(f.dir, 'outside');
  fs.mkdirSync(outside, { recursive: true });
  fs.rmSync(path.join(f.root, '.turbo-uploads'), { recursive: true, force: true });
  fs.symlinkSync(outside, path.join(f.root, '.turbo-uploads'), process.platform === 'win32' ? 'junction' : 'dir');
  const symUpload = await f.request(`/api/sessions/${session.id}/attachments`, 'POST', {
    name: 'escape.txt',
    mime: 'text/plain',
    dataBase64: payload.toString('base64')
  });
  assert.equal(symUpload.status, 403);
  assert.deepEqual(fs.readdirSync(outside), []);
  fs.rmSync(path.join(f.root, '.turbo-uploads'), { recursive: true, force: true });

  const linkProject = path.join(f.home, 'link-project');
  fs.symlinkSync(outside, linkProject, process.platform === 'win32' ? 'junction' : 'dir');
  const symSession = (await f.request('/api/sessions', 'POST', { cwd: linkProject, agent: 'claude' })).body;
  assert.equal((await f.request(`/api/sessions/${symSession.id}/attachments`, 'POST', {
    name: 'escape.txt',
    mime: 'text/plain',
    dataBase64: payload.toString('base64')
  })).status, 403);

  // POST /api/sessions/:id/messages with { text, attachments: [path] }
  const reupload = (await f.request(`/api/sessions/${session.id}/attachments`, 'POST', {
    name: 'diagram.png',
    mime: 'image/png',
    dataBase64: payload.toString('base64')
  })).body;

  for (const badAttachments of ['not-an-array', ['../outside.txt'], ['/etc/passwd'], ['sub\\win.txt'], ['']]) {
    const res = await f.request(`/api/sessions/${session.id}/messages`, 'POST', {
      text: 'check',
      attachments: badAttachments
    });
    assert.equal(res.status, 400);
  }

  let sentStdin = '';
  const msgRes = await f.request(`/api/sessions/${session.id}/messages`, 'POST', {
    text: 'Xem giúp file này',
    attachments: [reupload.path, 'docs/readme.md']
  });
  assert.equal(msgRes.status, 202);
  const child = f.children.at(-1);
  sentStdin = child.stdin.read()?.toString('utf8') || '';
  const expectedText = `Xem giúp file này\n@${reupload.path}\n@docs/readme.md`;
  const userEv = f.daemon.sessions.get(session.id).events.find(e => e.type === 'user_text');
  assert.equal(userEv.text, expectedText);
  assert.ok(sentStdin.includes(`@${reupload.path}`));
  assert.ok(sentStdin.includes('@docs/readme.md'));
});

test('commands: built-ins per agent plus front-matter custom commands from ~/.claude/commands and <cwd>/.claude/commands', async t => {
  const f = await fixture(t);
  const userCmdDir = path.join(f.home, '.claude', 'commands');
  const projCmdDir = path.join(f.root, '.claude', 'commands');
  fs.mkdirSync(userCmdDir, { recursive: true });
  fs.mkdirSync(projCmdDir, { recursive: true });

  fs.writeFileSync(path.join(userCmdDir, 'review.md'), [
    '---',
    'name: review-pr',
    'description: "Soát kỹ pull request hiện tại"',
    '---',
    'Hãy review code.'
  ].join('\n'));
  fs.writeFileSync(path.join(userCmdDir, 'deploy.md'), [
    '---',
    'name: deploy',
    'description: Deploy từ cấu hình user',
    '---',
    'User deploy'
  ].join('\n'));
  fs.writeFileSync(path.join(projCmdDir, 'deploy.md'), [
    '---',
    'name: deploy',
    'description: |',
    '  Deploy từ dự án',
    '---',
    'Project deploy'
  ].join('\n'));
  fs.writeFileSync(path.join(projCmdDir, 'quick-test.md'), 'Chạy toàn bộ unit test.');

  const outsideFile = path.join(f.dir, 'secret.md');
  fs.writeFileSync(outsideFile, '---\nname: secret\ndescription: hidden\n---\n');
  try {
    fs.symlinkSync(outsideFile, path.join(projCmdDir, 'secret.md'));
  } catch { /* Windows without symlink privilege for files */ }

  const claudeRes = await f.request(`/api/commands?agent=claude&cwd=${encodeURIComponent(f.root)}`);
  assert.equal(claudeRes.status, 200);
  const claudeNames = claudeRes.body.commands.map(c => c.name);
  assert.deepEqual(claudeNames.slice(0, 4), ['clear', 'model', 'compact', 'status']);
  assert.ok(claudeRes.body.commands.slice(0, 4).every(c => c.builtin === true));

  const reviewCmd = claudeRes.body.commands.find(c => c.name === 'review-pr');
  assert.deepEqual(reviewCmd, {
    name: 'review-pr',
    description: 'Soát kỹ pull request hiện tại',
    builtin: false,
    source: 'user'
  });

  const deployCmd = claudeRes.body.commands.find(c => c.name === 'deploy');
  assert.deepEqual(deployCmd, {
    name: 'deploy',
    description: 'Deploy từ dự án',
    builtin: false,
    source: 'project'
  });

  const quickTestCmd = claudeRes.body.commands.find(c => c.name === 'quick-test');
  assert.deepEqual(quickTestCmd, {
    name: 'quick-test',
    description: '',
    builtin: false,
    source: 'project'
  });
  assert.equal(claudeRes.body.commands.find(c => c.name === 'secret'), undefined);

  const codexRes = await f.request(`/api/commands?agent=codex&cwd=${encodeURIComponent(f.root)}`);
  assert.equal(codexRes.status, 200);
  assert.equal(codexRes.body.commands.some(c => c.name === 'compact'), false);
  assert.deepEqual(codexRes.body.commands.filter(c => c.builtin).map(c => c.name), ['clear', 'model', 'status']);

  assert.equal((await f.request('/api/commands?agent=invalid')).status, 400);
  const outsideDir = path.join(f.dir, 'outside-dir');
  fs.mkdirSync(outsideDir, { recursive: true });
  assert.equal((await f.request(`/api/commands?agent=claude&cwd=${encodeURIComponent(outsideDir)}`)).status, 403);
});

test('events: GET /api/events streams session_state, approval, turn_done and error across all sessions and resumes with since', async t => {
  const f = await fixture(t);
  const s1 = (await f.request('/api/sessions', 'POST', { cwd: f.root, title: 'Phiên A' })).body;
  const s2 = (await f.request('/api/sessions', 'POST', { cwd: f.root, title: 'Phiên B' })).body;
  const live1 = f.daemon.sessions.get(s1.id);
  const live2 = f.daemon.sessions.get(s2.id);

  const controller = new AbortController();
  const res = await fetch(`${f.base}/api/events`, { headers: f.headers, signal: controller.signal });
  assert.equal(res.status, 200);
  assert.match(res.headers.get('content-type') || '', /text\/event-stream/);
  const reader = res.body.getReader();
  const decoder = new TextDecoder();

  f.daemon.emitEvent(live1, { type: 'status', state: 'running', detail: 'Đang chạy' });
  f.daemon.emitEvent(live2, { type: 'approval_request', approvalId: 'appr_test1', tool: 'Bash', summary: 'Chạy lệnh: git status' });
  f.daemon.emitEvent(live1, { type: 'result', costUsd: 0.04, durationMs: 1500, numTurns: 1 });
  f.daemon.emitEvent(live2, { type: 'error', message: 'Quota exceeded' });

  let rawStream = '';
  while ((rawStream.match(/^data: /gm) || []).length < 4) {
    const chunk = await reader.read();
    if (chunk.done) break;
    rawStream += decoder.decode(chunk.value, { stream: true });
  }
  controller.abort();
  await reader.cancel().catch(() => {});

  const events = rawStream
    .split('\n')
    .filter(line => line.startsWith('data: '))
    .map(line => JSON.parse(line.slice(6)));

  assert.deepEqual(events[0], { seq: 1, type: 'session_state', id: s1.id, state: 'running', title: 'Phiên A' });
  assert.deepEqual(events[1], { seq: 2, type: 'approval', id: 'appr_test1', sessionId: s2.id, summary: 'Chạy lệnh: git status' });
  assert.deepEqual(events[2], { seq: 3, type: 'turn_done', sessionId: s1.id, title: 'Phiên A', costUsd: 0.04, durationMs: 1500 });
  assert.deepEqual(events[3], { seq: 4, type: 'error', sessionId: s2.id, message: 'Quota exceeded' });

  // Resume with ?since=2
  const resumeCtrl = new AbortController();
  const resumeRes = await fetch(`${f.base}/api/events?since=2`, { headers: f.headers, signal: resumeCtrl.signal });
  const resumeReader = resumeRes.body.getReader();
  let replayText = '';
  while ((replayText.match(/^data: /gm) || []).length < 2) {
    const chunk = await resumeReader.read();
    if (chunk.done) break;
    replayText += decoder.decode(chunk.value, { stream: true });
  }
  resumeCtrl.abort();
  await resumeReader.cancel().catch(() => {});

  const replayed = replayText
    .split('\n')
    .filter(line => line.startsWith('data: '))
    .map(line => JSON.parse(line.slice(6)));
  assert.deepEqual(replayed.map(e => e.seq), [3, 4]);
  assert.deepEqual(replayed.map(e => e.type), ['turn_done', 'error']);

  assert.equal((await f.request('/api/events?since=-1')).status, 400);
  assert.equal((await f.request('/api/events?since=not-a-number')).status, 400);
});

test('github PR routes: list/view run gh as thanh in repo, create/checkout start jobs, and worker boundary drops privileges', async t => {
  const f = await fixture(t, {
    onSpawn(child) {
      if (child.command === 'gh' && child.args[0] === 'pr' && child.args[1] === 'list') {
        process.nextTick(() => {
          child.stdout.write(JSON.stringify([{
            number: 17,
            title: 'Implement v4 endpoints',
            headRefName: 'feat/v4',
            state: 'OPEN',
            isDraft: false,
            url: 'https://github.com/owner/repo/pull/17',
            updatedAt: '2026-11-19T11:00:00Z',
            statusCheckRollup: [{ name: 'test', status: 'COMPLETED', conclusion: 'SUCCESS' }]
          }]));
          child.close(0);
        });
      } else if (child.command === 'gh' && child.args[0] === 'pr' && child.args[1] === 'view') {
        process.nextTick(() => {
          child.stdout.write(JSON.stringify({
            number: Number(child.args[2]),
            title: 'Implement v4 endpoints',
            body: 'PR description body',
            headRefName: 'feat/v4',
            baseRefName: 'main',
            state: 'OPEN',
            isDraft: false,
            url: 'https://github.com/owner/repo/pull/17',
            updatedAt: '2026-11-19T11:00:00Z',
            author: { login: 'thanh' },
            reviews: [{ id: 'r1', author: { login: 'reviewer' }, state: 'APPROVED', body: 'LGTM', submittedAt: '2026-11-19T11:05:00Z' }],
            comments: [{ id: 'c1', author: { login: 'reviewer' }, body: 'Nice!', createdAt: '2026-11-19T11:04:00Z' }],
            statusCheckRollup: [{ name: 'test', status: 'COMPLETED', conclusion: 'SUCCESS' }],
            files: [{ path: 'daemon/v4.mjs', additions: 250, deletions: 0 }]
          }));
          child.close(0);
        });
      }
    }
  });
  repo(f.root);

  const listRes = await f.request(f.query('/api/github/prs', { repo: '' }));
  assert.equal(listRes.status, 200);
  assert.equal(listRes.body.prs.length, 1);
  assert.equal(listRes.body.prs[0].number, 17);
  assert.equal(listRes.body.prs[0].headRefName, 'feat/v4');
  const listChild = f.children.at(-1);
  assert.equal(listChild.command, 'gh');
  assert.equal(listChild.opts.cwd, f.root);
  assert.equal(listChild.opts.env.USER, 'thanh');
  assert.equal(listChild.opts.env.TURBO_ANDROID_TOKEN, '');

  const viewRes = await f.request(f.query('/api/github/pr', { repo: '', number: 17 }));
  assert.equal(viewRes.status, 200);
  assert.equal(viewRes.body.number, 17);
  assert.equal(viewRes.body.body, 'PR description body');
  assert.equal(viewRes.body.reviews.length, 1);
  assert.equal(viewRes.body.comments.length, 1);
  assert.equal(viewRes.body.checks.length, 1);
  assert.equal(viewRes.body.files[0].path, 'daemon/v4.mjs');

  assert.equal((await f.request(f.query('/api/github/pr', { repo: '', number: 0 }))).status, 400);
  assert.equal((await f.request(f.query('/api/github/pr', { repo: '', number: '--web' }))).status, 400);

  const createRes = await f.request('/api/github/pr', 'POST', {
    root: f.root,
    repo: '',
    title: 'Implement v4',
    body: 'Full body',
    base: 'main',
    draft: true
  });
  assert.equal(createRes.status, 202);
  assert.equal(createRes.body.kind, 'github.pr.create');
  const createChild = f.children.at(-1);
  assert.equal(createChild.command, 'gh');
  assert.equal(createChild.opts.cwd, f.root);
  assert.equal(createChild.opts.env.USER, 'thanh');
  assert.deepEqual(createChild.args, ['pr', 'create', '--title', 'Implement v4', '--body', 'Full body', '--base', 'main', '--draft']);
  createChild.stdout.write('https://github.com/owner/repo/pull/18\n');
  createChild.close(0);
  const doneJob = (await f.request(`/api/jobs/${createRes.body.id}`)).body;
  assert.equal(doneJob.state, 'done');
  assert.ok(doneJob.urls.includes('https://github.com/owner/repo/pull/18'));

  assert.equal((await f.request('/api/github/pr', 'POST', { root: f.root, title: '' })).status, 400);
  assert.equal((await f.request('/api/github/pr', 'POST', { root: f.root, title: 'ok', base: '--repo=evil' })).status, 400);

  const checkoutRes = await f.request('/api/github/pr/checkout', 'POST', {
    root: f.root,
    repo: '',
    number: 17
  });
  assert.equal(checkoutRes.status, 202);
  assert.equal(checkoutRes.body.kind, 'github.pr.checkout');
  const checkoutChild = f.children.at(-1);
  assert.equal(checkoutChild.command, 'gh');
  assert.equal(checkoutChild.opts.cwd, f.root);
  assert.equal(checkoutChild.opts.env.USER, 'thanh');
  assert.deepEqual(checkoutChild.args, ['pr', 'checkout', '17']);
  checkoutChild.close(0);
  assert.equal((await f.request(`/api/jobs/${checkoutRes.body.id}`)).body.state, 'done');

  assert.equal((await f.request('/api/github/pr/checkout', 'POST', { root: f.root, number: -1 })).status, 400);

  // Worker spawn boundary verification
  const workers = [];
  const wf = await fixture(t, {
    v4Operation: undefined,
    managementSpawn(command, args, opts) {
      const child = fakeChild(command, args, opts);
      workers.push(child);
      let input = '';
      child.stdin.on('data', chunk => { input += chunk; });
      child.stdin.on('end', async () => {
        try { child.stdout.write(JSON.stringify({ value: await operation(JSON.parse(input)) })); }
        catch (err) { child.stdout.write(JSON.stringify({ error: err.message, status: err.status || 400 })); }
        child.close(0);
      });
      return child;
    }
  });
  t.after(() => workers.forEach(c => { c.stdin.destroy(); c.stdout.destroy(); c.stderr.destroy(); }));
  const cmdBoundary = await wf.request(`/api/commands?agent=claude&cwd=${encodeURIComponent(wf.root)}`);
  assert.equal(cmdBoundary.status, 200);
  assert.equal(workers.length, 1);
  assert.equal(workers[0].opts.env.USER, 'thanh');
  assert.equal(workers[0].opts.env.TURBO_ANDROID_TOKEN, '');
  assert.ok(workers[0].args.some(arg => arg.endsWith('v4.mjs')));
});
