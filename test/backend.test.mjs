import assert from 'node:assert/strict';
import test from 'node:test';

import {
  HARD_DENY_COMMAND_SUBSTRINGS,
  HARD_DENY_PACKAGE_SUBSTRINGS,
  TOOL_DEFINITIONS,
  createAndroidTools,
  escapeInputText,
  parseCurrentAppFromDumpsys,
  parseUiTreeXml
} from '../daemon/android-tools.mjs';

import {
  buildControlResponse,
  buildUserStreamInput,
  evaluatePolicy,
  formatSseComment,
  formatSseEvent,
  isPathInsideCwd,
  isReadOnlyBashCommand,
  mapClaudeStreamLine,
  summarizeToolUse
} from '../daemon/turbo-android-d.mjs';

import {
  handleMcpJsonRpc,
  handleMcpLine
} from '../mcp/android-mcp.mjs';

test('ui_tree XML parsing: filters nodes, computes center coords, decodes entities, puts package on line 1', () => {
  const sampleXml = `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="com.android.systemui" content-desc="" clickable="false" bounds="[0,0][1840,80]" />
  <node index="1" text="" resource-id="" class="android.widget.FrameLayout" package="com.android.settings" content-desc="" clickable="false" bounds="[0,80][1840,2944]">
    <node index="0" text="Cài đặt" resource-id="com.android.settings:id/homepage_title" class="android.widget.TextView" package="com.android.settings" content-desc="" clickable="false" bounds="[72,180][532,280]" />
    <node index="1" text="Mạng &amp; internet" resource-id="android:id/title" class="android.widget.TextView" package="com.android.settings" content-desc="Wi-Fi &gt; Mạng di động" clickable="true" bounds="[216,600][1016,700]" />
    <node index="2" text="" resource-id="com.android.settings:id/search_action_bar" class="android.widget.LinearLayout" package="com.android.settings" content-desc="Tìm kiếm cài đặt" clickable="true" bounds="[64,340][1776,460]" />
    <node index="3" text="" resource-id="com.android.settings:id/icon_frame" class="android.widget.LinearLayout" package="com.android.settings" content-desc="" clickable="true" bounds="[40,600][200,700]" />
    <node index="4" text="" resource-id="com.android.settings:id/empty_spacer" class="android.view.View" package="com.android.settings" content-desc="" clickable="false" bounds="[0,700][1840,720]" />
  </node>
</hierarchy>`;

  const output = parseUiTreeXml(sampleXml);
  const lines = output.split('\n');

  assert.equal(lines[0], 'com.android.settings');
  assert.equal(lines.length, 5);
  assert.equal(lines[1], '[1] TextView "Cài đặt" id=homepage_title (302,230)');
  assert.equal(
    lines[2],
    '[2] TextView "Mạng & internet" desc="Wi-Fi > Mạng di động" id=title clickable (616,650)'
  );
  assert.equal(
    lines[3],
    '[3] LinearLayout desc="Tìm kiếm cài đặt" id=search_action_bar clickable (920,400)'
  );
  assert.equal(lines[4], '[4] LinearLayout id=icon_frame clickable (120,650)');
});

test('ui_tree XML parsing: respects maxChars limit (6000 chars)', () => {
  const manyNodes = [];
  for (let i = 0; i < 300; i++) {
    manyNodes.push(
      `<node index="${i}" text="Mục cài đặt số ${i} với mô tả khá dài" resource-id="com.android.settings:id/item_${i}" class="android.widget.TextView" package="com.android.settings" content-desc="Mô tả ${i}" clickable="true" bounds="[0,${i * 20}][1000,${i * 20 + 20}]" />`
    );
  }
  const xml = `<hierarchy rotation="0">${manyNodes.join('')}</hierarchy>`;
  const parsed = parseUiTreeXml(xml, { maxChars: 6000 });
  assert.ok(parsed.length <= 6000, `Expected <= 6000 chars, got ${parsed.length}`);
  assert.ok(parsed.startsWith('com.android.settings\n[1] TextView'));
});

test('android-tools injectable runner: runs tools on Windows without a device', async () => {
  const executedCommands = [];
  const fakeXml = `<hierarchy><node text="Wi-Fi" resource-id="android:id/title" class="android.widget.TextView" package="com.android.settings" content-desc="" clickable="true" bounds="[100,400][500,500]" /></hierarchy>`;

  const mockRunner = {
    async hostShell(cmd) {
      executedCommands.push(cmd);
      if (cmd.startsWith('dumpsys window')) {
        return {
          stdout:
            '  mCurrentFocus=Window{1a2b3c u0 com.android.settings/com.android.settings.Settings}\n',
          stderr: '',
          code: 0
        };
      }
      if (cmd.includes('uiautomator dump')) {
        return { stdout: 'UI hierchary dumped to: /data/local/tmp/turbo_uidump.xml' + String.fromCharCode(10) + fakeXml, stderr: '', code: 0 };
      }
      if (cmd.startsWith('cmd package list packages')) {
        return {
          stdout: 'package:com.duolingo\npackage:vn.trungthanh.turboandroid\npackage:org.telegram.messenger\n',
          stderr: '',
          code: 0
        };
      }
      return { stdout: '', stderr: '', code: 0 };
    },
    async readHostFile(hostPath) {
      assert.equal(hostPath, '/data/local/tmp/turbo_uidump.xml');
      return fakeXml;
    },
    async downscalePng() {
      return Buffer.from('89504e470d0a1a0a', 'hex');
    },
    async sleep() {}
  };

  const tools = createAndroidTools(mockRunner);

  // ui_tree
  const treeRes = await tools.executeTool('ui_tree', {});
  assert.equal(treeRes.isError, false);
  assert.equal(
    treeRes.content[0].text,
    'com.android.settings\n[1] TextView "Wi-Fi" id=title clickable (300,450)'
  );

  // tap
  const tapRes = await tools.executeTool('tap', { x: 520, y: 880 });
  assert.equal(tapRes.isError, false);
  assert.match(tapRes.content[0].text, /^(?:Tapped|Đã chạm) \(520, 880\)$/);
  assert.ok(executedCommands.includes('input tap 520 880'));

  // swipe
  const swipeRes = await tools.executeTool('swipe', {
    x1: 900,
    y1: 2000,
    x2: 900,
    y2: 600,
    durationMs: 250
  });
  assert.equal(swipeRes.isError, false);
  assert.match(swipeRes.content[0].text, /^(?:Swiped from \(900, 2000\) to|Đã vuốt từ \(900, 2000\) đến) \(900, 600\)/);
  assert.ok(executedCommands.includes('input swipe 900 2000 900 600 250'));

  // key
  const keyRes = await tools.executeTool('key', { key: 'BACK' });
  assert.equal(keyRes.isError, false);
  assert.match(keyRes.content[0].text, /^(?:Pressed key|Đã nhấn phím) BACK$/);
  assert.ok(executedCommands.includes('input keyevent KEYCODE_BACK'));

  // type_text ASCII vs Vietnamese non-ASCII
  const asciiRes = await tools.executeTool('type_text', { text: 'wifi 5g' });
  assert.equal(asciiRes.isError, false);
  assert.match(asciiRes.content[0].text, /^(?:Typed text|Đã nhập văn bản): wifi 5g$/);
  assert.ok(executedCommands.includes("input text 'wifi%s5g'"));

  const vnRes = await tools.executeTool('type_text', { text: 'Cài đặt Wi-Fi' });
  assert.equal(vnRes.isError, true);
  assert.match(vnRes.content[0].text, /(?:Non-ASCII|không phải ASCII)/i);

  // open_app safe vs banking hard-deny
  const openRes = await tools.executeTool('open_app', { package: 'com.android.settings' });
  assert.equal(openRes.isError, false);
  assert.match(openRes.content[0].text, /^(?:Launched application|Đã mở ứng dụng) com\.android\.settings$/);

  const bankOpenRes = await tools.executeTool('open_app', { package: 'com.vnpay.wallet' });
  assert.equal(bankOpenRes.isError, true);
  assert.match(bankOpenRes.content[0].text, /(?:Blocked|Bị chặn)/);

  // list_apps
  const listRes = await tools.executeTool('list_apps', { filter: 'turbo' });
  assert.equal(listRes.isError, false);
  assert.match(listRes.content[0].text, /vn\.trungthanh\.turboandroid/);

  // current_app
  const currRes = await tools.executeTool('current_app', {});
  assert.equal(currRes.isError, false);
  assert.match(currRes.content[0].text, /com\.android\.settings/);

  // screenshot emits ONLY MCP image content
  const shotRes = await tools.executeTool('screenshot', { maxSide: 720 });
  assert.equal(shotRes.isError, false);
  assert.equal(shotRes.content.length, 1);
  assert.equal(shotRes.content[0].type, 'image');
  assert.equal(shotRes.content[0].mimeType, 'image/png');
  assert.equal(shotRes.content[0].data, Buffer.from('89504e470d0a1a0a', 'hex').toString('base64'));
});

test('policy decisions: auto-allow, ask, cwd checks, Bash prefix list, and full hard-deny list', () => {
  // 1. Auto-allow built-in and Android tools
  assert.equal(evaluatePolicy('Read', { file_path: '/etc/hosts' }).decision, 'allow');
  assert.equal(evaluatePolicy('Glob', { pattern: '**/*.kt' }).decision, 'allow');
  assert.equal(evaluatePolicy('Grep', { pattern: 'TODO' }).decision, 'allow');
  assert.equal(evaluatePolicy('LS', { path: '/home/thanh' }).decision, 'allow');
  assert.equal(evaluatePolicy('WebFetch', { url: 'https://example.com' }).decision, 'allow');
  assert.equal(evaluatePolicy('WebSearch', { query: 'android 16' }).decision, 'allow');
  assert.equal(evaluatePolicy('TodoWrite', { todos: [] }).decision, 'allow');

  for (const t of [
    'ui_tree',
    'screenshot',
    'current_app',
    'list_apps',
    'tap',
    'swipe',
    'type_text',
    'wait'
  ]) {
    assert.equal(evaluatePolicy(`mcp__android__${t}`, {}).decision, 'allow');
  }

  assert.equal(
    evaluatePolicy('mcp__android__open_app', { package: 'com.android.settings' }).decision,
    'allow'
  );
  assert.equal(
    evaluatePolicy('mcp__android__key', { key: 'HOME' }).decision,
    'allow'
  );
  assert.equal(
    evaluatePolicy('mcp__android__key', { key: 'POWER' }).decision,
    'ask'
  );

  // 2. High-risk Android tools always ask with risk="high"
  const rootPolicy = evaluatePolicy('mcp__android__root_shell', { command: 'id' });
  assert.equal(rootPolicy.decision, 'ask');
  assert.equal(rootPolicy.risk, 'high');

  const deniedSettingsPolicy = evaluatePolicy('mcp__android__settings_put', {
    namespace: 'global',
    key: 'adb_enabled',
    value: '1'
  });
  assert.equal(deniedSettingsPolicy.decision, 'deny');

  const settingsPolicy = evaluatePolicy('mcp__android__settings_put', {
    namespace: 'system',
    key: 'screen_brightness',
    value: '128'
  });
  assert.equal(settingsPolicy.decision, 'ask');
  assert.equal(settingsPolicy.risk, 'high');

  // 3. Bash read-only prefixes vs mutating/chained commands
  const allowedBash = [
    'ls -la /home/thanh',
    'cat README.md',
    'head -n 20 file.txt',
    'tail -n 10 app.log',
    'pwd',
    'echo hello',
    'git status',
    'git log --oneline -n 5',
    'git diff HEAD~1',
    'df -h',
    'du -sh .',
    'free -m',
    'uname -a',
    'whoami',
    'date',
    'find . -maxdepth 2 -name "*.mjs"'
  ];
  for (const cmd of allowedBash) {
    assert.equal(
      evaluatePolicy('Bash', { command: cmd }).decision,
      'allow',
      `Expected Bash command "${cmd}" to be auto-allowed`
    );
  }

  const askBash = [
    'npm install',
    'rm -f temp.txt',
    'ls -la | grep secret',
    'ls -la; id',
    'echo hi > out.txt',
    'find . -name "*.tmp" -delete',
    'find . -exec rm {} +',
    'git commit -m "test"',
    'curl https://example.com'
  ];
  for (const cmd of askBash) {
    const res = evaluatePolicy('Bash', { command: cmd }, { mode: 'manual' });
    assert.equal(res.decision, 'ask', `Expected Bash command "${cmd}" to ask`);
  }

  // 4. Edit / Write / NotebookEdit inside vs outside session cwd
  assert.equal(
    evaluatePolicy(
      'Write',
      { file_path: '/home/thanh/project/index.js' },
      { cwd: '/home/thanh' }
    ).decision,
    'allow'
  );
  assert.equal(
    evaluatePolicy('Edit', { file_path: 'src/app.js' }, { cwd: '/home/thanh' }).decision,
    'allow'
  );
  assert.equal(
    evaluatePolicy('Write', { file_path: '/etc/hosts' }, { cwd: '/home/thanh' }).decision,
    'deny'
  );
  assert.equal(
    evaluatePolicy(
      'NotebookEdit',
      { notebook_path: '/home/thanh/../root/nb.ipynb' },
      { cwd: '/home/thanh' }
    ).decision,
    'deny'
  );

  // 5. Hard-deny command patterns (never asked)
  for (const forbidden of HARD_DENY_COMMAND_SUBSTRINGS) {
    const bashRes = evaluatePolicy('Bash', { command: `echo test ${forbidden}` });
    assert.equal(
      bashRes.decision,
      'deny',
      `Expected Bash touching "${forbidden}" to be hard-denied`
    );
    const rootRes = evaluatePolicy('mcp__android__root_shell', {
      command: `ls ${forbidden}`
    });
    assert.equal(
      rootRes.decision,
      'deny',
      `Expected root_shell touching "${forbidden}" to be hard-denied`
    );
  }

  // 6. Hard-deny banking / wallet packages for open_app
  for (const bankKeyword of HARD_DENY_PACKAGE_SUBSTRINGS) {
    const pkg = `com.example.${bankKeyword}.mobile`;
    const res = evaluatePolicy('mcp__android__open_app', { package: pkg });
    assert.equal(
      res.decision,
      'deny',
      `Expected open_app on "${pkg}" to be hard-denied`
    );
  }
});

test('stream-json line -> normalized event mapping and control protocol responses', () => {
  // 1. system/init
  const initMapped = mapClaudeStreamLine(
    JSON.stringify({
      type: 'system',
      subtype: 'init',
      session_id: 'sess-claude-123',
      cwd: '/home/thanh',
      model: 'claude-sonnet'
    })
  );
  assert.equal(initMapped.claudeSessionId, 'sess-claude-123');
  assert.equal(initMapped.events.length, 0);

  // 2. stream_event partial text delta
  const deltaMapped = mapClaudeStreamLine(
    JSON.stringify({
      type: 'stream_event',
      session_id: 'sess-claude-123',
      event: {
        type: 'content_block_delta',
        index: 0,
        delta: { type: 'text_delta', text: 'Đang mở Cài đặt...' }
      }
    })
  );
  assert.deepEqual(deltaMapped.events, [
    {
      type: 'assistant_text',
      text: 'Đang mở Cài đặt...',
      partial: true
    }
  ]);

  // 3. assistant text + tool_use with Vietnamese summary
  const assistantMapped = mapClaudeStreamLine(
    JSON.stringify({
      type: 'assistant',
      session_id: 'sess-claude-123',
      message: {
        id: 'msg_01',
        role: 'assistant',
        content: [
          { type: 'text', text: 'Tôi sẽ mở Cài đặt và chạm vào mục Wi-Fi.' },
          {
            type: 'tool_use',
            id: 'toolu_tap_1',
            name: 'mcp__android__tap',
            input: { x: 520, y: 880 }
          },
          {
            type: 'tool_use',
            id: 'toolu_open_1',
            name: 'mcp__android__open_app',
            input: { package: 'com.android.settings' }
          },
          {
            type: 'tool_use',
            id: 'toolu_bash_1',
            name: 'Bash',
            input: { command: 'ls -la' }
          }
        ]
      }
    })
  );
  assert.equal(assistantMapped.events.length, 4);
  assert.deepEqual(assistantMapped.events[0], {
    type: 'assistant_text',
    text: 'Tôi sẽ mở Cài đặt và chạm vào mục Wi-Fi.',
    partial: false
  });
  assert.deepEqual(assistantMapped.events[1], {
    type: 'tool_use',
    toolUseId: 'toolu_tap_1',
    tool: 'mcp__android__tap',
    input: { x: 520, y: 880 },
    summary: 'Chạm (520, 880)'
  });
  assert.equal(assistantMapped.events[2].summary, 'Mở app com.android.settings');
  assert.equal(assistantMapped.events[3].summary, 'Chạy lệnh: ls -la');

  // 4. user tool_result (text truncation at 500 chars + image flag)
  const longText = 'A'.repeat(650);
  const userResultMapped = mapClaudeStreamLine(
    JSON.stringify({
      type: 'user',
      message: {
        role: 'user',
        content: [
          {
            type: 'tool_result',
            tool_use_id: 'toolu_tap_1',
            is_error: false,
            content: [
              { type: 'text', text: longText },
              {
                type: 'image',
                source: { type: 'base64', media_type: 'image/png', data: 'iVBORw0KGgo=' }
              }
            ]
          }
        ]
      }
    })
  );
  assert.equal(userResultMapped.events.length, 1);
  assert.equal(userResultMapped.events[0].type, 'tool_result');
  assert.equal(userResultMapped.events[0].toolUseId, 'toolu_tap_1');
  assert.equal(userResultMapped.events[0].ok, true);
  assert.equal(userResultMapped.events[0].text.length, 500);
  assert.equal(userResultMapped.events[0].hasImage, true);

  // 5. control_request (can_use_tool) & control_response builder
  const ctrlMapped = mapClaudeStreamLine(
    JSON.stringify({
      type: 'control_request',
      request_id: 'req_99',
      request: {
        subtype: 'can_use_tool',
        tool_name: 'mcp__android__root_shell',
        input: { command: 'dumpsys battery' }
      }
    })
  );
  assert.deepEqual(ctrlMapped.controlRequest, {
    requestId: 'req_99',
    subtype: 'can_use_tool',
    toolName: 'mcp__android__root_shell',
    input: { command: 'dumpsys battery' },
    raw: ctrlMapped.controlRequest.raw
  });

  const allowResp = buildControlResponse('req_99', 'allow', {
    updatedInput: { command: 'dumpsys battery' }
  });
  assert.deepEqual(allowResp, {
    type: 'control_response',
    response: {
      subtype: 'success',
      request_id: 'req_99',
      response: {
        behavior: 'allow',
        updatedInput: { command: 'dumpsys battery' }
      }
    }
  });

  const denyResp = buildControlResponse('req_99', 'deny', {
    message: 'Người dùng không trả lời'
  });
  assert.deepEqual(denyResp, {
    type: 'control_response',
    response: {
      subtype: 'success',
      request_id: 'req_99',
      response: {
        behavior: 'deny',
        message: 'Người dùng không trả lời'
      }
    }
  });

  // 6. result line
  const resultMapped = mapClaudeStreamLine(
    JSON.stringify({
      type: 'result',
      session_id: 'sess-claude-123',
      is_error: false,
      total_cost_usd: 0.0145,
      duration_ms: 4210,
      num_turns: 3,
      usage: { input_tokens: 1500, output_tokens: 340 }
    })
  );
  assert.deepEqual(resultMapped.events, [
    {
      type: 'result',
      costUsd: 0.0145,
        costCumulative: 0.0145,
      durationMs: 4210,
      numTurns: 3,
      inputTokens: 1500,
      outputTokens: 340
    }
  ]);

  // 7. unknown or malformed line does not crash
  const unknownMapped = mapClaudeStreamLine('not a valid json line');
  assert.equal(unknownMapped.unknown, true);
  assert.equal(unknownMapped.events.length, 0);

  // 8. user stream input builder
  assert.deepEqual(buildUserStreamInput('Mở Cài đặt rồi vào mục Wi-Fi'), {
    type: 'user',
    message: {
      role: 'user',
      content: [{ type: 'text', text: 'Mở Cài đặt rồi vào mục Wi-Fi' }]
    }
  });
});

test('SSE formatting: produces spec-compliant data frames and heartbeat comments', () => {
  const ev = {
    seq: 12,
    ts: '2026-11-19T00:30:00.000Z',
    session: 'sess-1',
    type: 'tool_use',
    toolUseId: 'toolu_1',
    tool: 'mcp__android__tap',
    input: { x: 520, y: 880 },
    summary: 'Chạm (520, 880)'
  };
  const formatted = formatSseEvent(ev);
  assert.equal(formatted, `data: ${JSON.stringify(ev)}\n\n`);

  const hb = formatSseComment('heartbeat');
  assert.equal(hb, ': heartbeat\n\n');
});

test('MCP JSON-RPC handling: initialize, notifications/initialized, tools/list, tools/call', async () => {
  // 1. initialize
  const initResp = await handleMcpJsonRpc({
    jsonrpc: '2.0',
    id: 1,
    method: 'initialize',
    params: {
      protocolVersion: '2024-11-05',
      capabilities: {},
      clientInfo: { name: 'claude-code', version: '2.1.312' }
    }
  });
  assert.equal(initResp.jsonrpc, '2.0');
  assert.equal(initResp.id, 1);
  assert.equal(initResp.result.protocolVersion, '2024-11-05');
  assert.equal(initResp.result.serverInfo.name, 'android');
  assert.ok(initResp.result.capabilities.tools);

  // 2. notifications/initialized returns null (no response frame)
  const notifResp = await handleMcpJsonRpc({
    jsonrpc: '2.0',
    method: 'notifications/initialized'
  });
  assert.equal(notifResp, null);

  // 3. tools/list hides 7 root tools in default AdbTransport mode and returns all tools in daemon/root mode
  const adbListResp = await handleMcpJsonRpc(
    {
      jsonrpc: '2.0',
      id: 2,
      method: 'tools/list',
      params: {}
    },
    { transport: 'adb' }
  );
  assert.equal(adbListResp.id, 2);
  assert.deepEqual(
    adbListResp.result.tools.map((t) => t.name),
    [
      'ui_tree',
      'screenshot',
      'tap',
      'swipe',
      'key',
      'type_text',
      'open_app',
      'list_apps',
      'current_app',
      'wait',
      'open_settings',
      'batch_actions'
    ]
  );

  const listResp = await handleMcpJsonRpc(
    {
      jsonrpc: '2.0',
      id: 2,
      method: 'tools/list',
      params: {}
    },
    { useDaemon: true }
  );
  assert.equal(listResp.id, 2);
  assert.equal(listResp.result.tools.length, TOOL_DEFINITIONS.length);
  const names = listResp.result.tools.map((t) => t.name);
  assert.deepEqual(names, [
    'ui_tree',
    'screenshot',
    'tap',
    'swipe',
    'key',
    'type_text',
    'open_app',
    'list_apps',
    'current_app',
    'wait',
    'open_settings',
    'batch_actions',
    'root_shell',
    'settings_put',
    'settings_get',
    'app_manage',
    'root_file',
    'system_diagnostics',
    'power_saver'
  ]);

  // 4. tools/call forwards to daemon and returns MCP result
  const forwardedCalls = [];
  const callResp = await handleMcpJsonRpc(
    {
      jsonrpc: '2.0',
      id: 3,
      method: 'tools/call',
      params: {
        name: 'tap',
        arguments: { x: 520, y: 880 }
      }
    },
    {
      async callDaemonTool(name, args) {
        forwardedCalls.push({ name, args });
        return {
          content: [{ type: 'text', text: 'Đã chạm (520, 880)' }],
          isError: false
        };
      }
    }
  );
  assert.deepEqual(forwardedCalls, [{ name: 'tap', args: { x: 520, y: 880 } }]);
  assert.deepEqual(callResp, {
    jsonrpc: '2.0',
    id: 3,
    result: {
      content: [{ type: 'text', text: 'Đã chạm (520, 880)' }],
      isError: false
    }
  });

  // 5. malformed JSON line returns -32700 Parse error
  const parseErrResp = await handleMcpLine('{bad json');
  assert.equal(parseErrResp.error.code, -32700);
});

test('helpers: parseCurrentAppFromDumpsys, escapeInputText, isPathInsideCwd, isReadOnlyBashCommand', () => {
  const dumpsys = `
    mCurrentFocus=Window{981c7d4 u0 com.android.settings/com.android.settings.SubSettings}
    mFocusedApp=ActivityRecord{12f43a u0 com.android.settings/.SubSettings t44}
  `;
  const app = parseCurrentAppFromDumpsys(dumpsys);
  assert.equal(app.package, 'com.android.settings');
  assert.equal(app.activity, 'com.android.settings.SubSettings');

  assert.equal(escapeInputText('hello world').ok, true);
  assert.equal(escapeInputText('hello world').quoted, "'hello%sworld'");
  assert.equal(escapeInputText('Xin chào').ok, false);

  assert.equal(isPathInsideCwd('/home/thanh/code/a.js', '/home/thanh'), true);
  assert.equal(isPathInsideCwd('/home/thanh2/a.js', '/home/thanh'), false);
  assert.equal(isPathInsideCwd('../etc/passwd', '/home/thanh'), false);

  assert.equal(isReadOnlyBashCommand('git status'), true);
  assert.equal(isReadOnlyBashCommand('find . -name "*.js"'), true);
  assert.equal(isReadOnlyBashCommand('find . -delete'), false);
  assert.equal(isReadOnlyBashCommand('ls && rm -rf tmp'), false);
});
