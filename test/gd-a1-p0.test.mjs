import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';
import {
  ADB_TOOL_DEFINITIONS,
  ROOT_TOOL_NAMES,
  TOOL_DEFINITIONS,
  createAdbTransport,
  createAndroidTools,
  createChrootRootTransport,
  parseUiTreeNodes
} from '../daemon/android-tools.mjs';
import { evaluatePolicy } from '../daemon/agent-policy.mjs';
import {
  SERVER_INFO,
  diagnoseAdbEnvironment,
  formatCliHelp,
  handleMcpJsonRpc,
  parseCliArgs,
  runCli
} from '../mcp/android-mcp.mjs';

const execFileAsync = promisify(execFile);

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, '..');

test('P0-1: tools/list automatically hides 7 root tools in AdbTransport mode and exposes them in chroot/daemon mode', async () => {
  const prevUrl = process.env.TURBO_ANDROID_URL;
  const prevToken = process.env.TURBO_ANDROID_TOKEN;
  const prevSession = process.env.TURBO_SESSION_ID;
  const prevTransport = process.env.TURBO_ANDROID_TRANSPORT;
  try {
    delete process.env.TURBO_ANDROID_URL;
    delete process.env.TURBO_ANDROID_TOKEN;
    delete process.env.TURBO_ANDROID_SESSION_ID;
    delete process.env.TURBO_SESSION_ID;
    delete process.env.TURBO_ANDROID_TRANSPORT;

    assert.equal(ROOT_TOOL_NAMES.size, 7);
    assert.equal(TOOL_DEFINITIONS.length - ADB_TOOL_DEFINITIONS.length, 7);

    const adbTransport = createAdbTransport({ execFile: async () => ({ stdout: '', stderr: '' }) });
    const adbResp = await handleMcpJsonRpc(
      { jsonrpc: '2.0', id: 10, method: 'tools/list', params: {} },
      { runner: adbTransport }
    );
    const adbToolNames = adbResp.result.tools.map((t) => t.name);
    assert.equal(adbToolNames.length, 12);
    assert.ok(adbToolNames.includes('batch_actions'));
    for (const rootTool of ROOT_TOOL_NAMES) {
      assert.equal(adbToolNames.includes(rootTool), false, `Expected ${rootTool} to be hidden in AdbTransport mode`);
    }

    const chrootTransport = createChrootRootTransport({ execFile: async () => ({ stdout: '', stderr: '' }) });
    const chrootResp = await handleMcpJsonRpc(
      { jsonrpc: '2.0', id: 11, method: 'tools/list', params: {} },
      { runner: chrootTransport }
    );
    const chrootToolNames = chrootResp.result.tools.map((t) => t.name);
    assert.equal(chrootToolNames.length, 19);
    for (const rootTool of ROOT_TOOL_NAMES) {
      assert.equal(chrootToolNames.includes(rootTool), true, `Expected ${rootTool} in ChrootRootTransport mode`);
    }
  } finally {
    if (prevUrl !== undefined) process.env.TURBO_ANDROID_URL = prevUrl;
    if (prevToken !== undefined) process.env.TURBO_ANDROID_TOKEN = prevToken;
    if (prevSession !== undefined) process.env.TURBO_SESSION_ID = prevSession;
    if (prevTransport !== undefined) process.env.TURBO_ANDROID_TRANSPORT = prevTransport;
  }
});

test('P0-2: ui_tree supports onlyChanged=true delta diff (+/~/-) over mocked adb', async () => {
  const xml1 = `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" text="Wi-Fi" resource-id="android:id/title" class="android.widget.TextView" package="com.android.settings" content-desc="" clickable="true" bounds="[100,200][300,400]" />
  <node index="1" text="Off" resource-id="com.android.settings:id/switch_widget" class="android.widget.Switch" package="com.android.settings" content-desc="" clickable="true" bounds="[800,200][1000,400]" />
  <node index="2" text="Searching..." resource-id="com.android.settings:id/status" class="android.widget.TextView" package="com.android.settings" content-desc="" clickable="false" bounds="[100,450][500,550]" />
</hierarchy>`;

  const xml2 = `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" text="Wi-Fi" resource-id="android:id/title" class="android.widget.TextView" package="com.android.settings" content-desc="" clickable="true" bounds="[100,200][300,400]" />
  <node index="1" text="On" resource-id="com.android.settings:id/switch_widget" class="android.widget.Switch" package="com.android.settings" content-desc="" clickable="true" bounds="[800,200][1000,400]" />
  <node index="2" text="HomeNet 5G" resource-id="com.android.settings:id/network_name" class="android.widget.TextView" package="com.android.settings" content-desc="" clickable="true" bounds="[100,600][600,700]" />
</hierarchy>`;

  let currentXml = xml1;
  const transport = createAdbTransport({
    adbPath: 'adb',
    serial: 'emulator-5554',
    execFile: async (_file, args) => {
      const cmd = args.at(-1) || '';
      if (cmd.startsWith('dumpsys window')) {
        return { stdout: 'mCurrentFocus=Window{1 u0 com.android.settings/.Settings}\n', stderr: '' };
      }
      if (cmd.includes('uiautomator dump')) {
        return { stdout: currentXml, stderr: '' };
      }
      return { stdout: '', stderr: '' };
    }
  });

  const tools = createAndroidTools(transport, { lang: 'en' });

  // 1. First snapshot returns full tree
  const first = await tools.executeTool('ui_tree', {});
  assert.equal(first.isError, false);
  assert.equal(
    first.content[0].text,
    [
      'com.android.settings',
      '[1] TextView "Wi-Fi" id=title clickable (200,300)',
      '[2] Switch "Off" id=switch_widget clickable (900,300)',
      '[3] TextView "Searching..." id=status (300,500)'
    ].join('\n')
  );

  // 2. Second snapshot with onlyChanged=true returns ~ changed, + added, - removed, and omits unchanged [1]
  currentXml = xml2;
  const delta = await tools.executeTool('ui_tree', { onlyChanged: true });
  assert.equal(delta.isError, false);
  const deltaText = delta.content[0].text;
  assert.equal(
    deltaText,
    [
      'com.android.settings',
      '~ [2] Switch "On" id=switch_widget clickable (900,300)',
      '+ [3] TextView "HomeNet 5G" id=network_name clickable (350,650)',
      '- [3] TextView "Searching..." id=status (300,500)',
      '-- delta: 1 added, 1 changed, 1 removed, 1 unchanged'
    ].join('\n')
  );
  assert.equal(deltaText.includes('"Wi-Fi"'), false);

  // 3. Third snapshot with no screen change reports 0 added, 0 changed, 0 removed, 3 unchanged
  const noChange = await tools.executeTool('ui_tree', { onlyChanged: true });
  assert.equal(noChange.isError, false);
  assert.equal(
    noChange.content[0].text,
    'com.android.settings\n-- delta: 0 added, 0 changed, 0 removed, 3 unchanged'
  );
});

test('P0-3: tap and type_text resolve index, text/desc, and id from latest ui_tree over mocked adb', async () => {
  const xml = `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" text="Wi-Fi" resource-id="android:id/title" class="android.widget.TextView" package="com.android.settings" content-desc="" clickable="true" bounds="[100,200][300,400]" />
  <node index="1" text="" resource-id="com.android.settings:id/search_src_text" class="android.widget.EditText" package="com.android.settings" content-desc="Search settings" clickable="true" bounds="[60,100][940,180]" />
  <node index="2" text="secret" resource-id="com.android.settings:id/password_input" class="android.widget.EditText" package="com.android.settings" content-desc="" clickable="true" password="true" bounds="[60,500][940,580]" />
</hierarchy>`;

  const shellCommands = [];
  const transport = createAdbTransport({
    adbPath: 'adb',
    execFile: async (_file, args) => {
      const cmd = args.at(-1) || '';
      shellCommands.push(cmd);
      if (cmd.startsWith('dumpsys window')) {
        return { stdout: 'mCurrentFocus=Window{1 u0 com.android.settings/.Settings}\n', stderr: '' };
      }
      if (cmd.includes('uiautomator dump')) {
        return { stdout: xml, stderr: '' };
      }
      return { stdout: '', stderr: '' };
    }
  });

  const tools = createAndroidTools(transport, { lang: 'en' });

  // Cold-start tap by text auto-dumps ui_tree once and taps center (200, 300)
  const coldTap = await tools.executeTool('tap', { text: 'Wi-Fi' });
  assert.equal(coldTap.isError, false);
  assert.equal(coldTap.content[0].text, 'Tapped (200, 300)');
  assert.ok(shellCommands.includes('input tap 200 300'));

  // Tap by index [2] -> (500, 140) without re-dumping ui_tree
  shellCommands.length = 0;
  const idxTap = await tools.executeTool('tap', { index: 2 });
  assert.equal(idxTap.isError, false);
  assert.equal(idxTap.content[0].text, 'Tapped (500, 140)');
  assert.equal(shellCommands.some((c) => c.includes('uiautomator dump')), false);
  assert.ok(shellCommands.includes('input tap 500 140'));

  // Tap by id (full resource-id or short id)
  shellCommands.length = 0;
  const idTap = await tools.executeTool('tap', { id: 'android:id/title' });
  assert.equal(idTap.isError, false);
  assert.equal(idTap.content[0].text, 'Tapped (200, 300)');
  assert.ok(shellCommands.includes('input tap 200 300'));

  // type_text by index taps (500, 140) then inputs text
  shellCommands.length = 0;
  const typeByIdx = await tools.executeTool('type_text', { index: 2, text: 'hotspot', submit: true });
  assert.equal(typeByIdx.isError, false);
  assert.equal(typeByIdx.content[0].text, 'Typed text: hotspot');
  assert.deepEqual(
    shellCommands.filter((c) => !c.startsWith('dumpsys window')),
    ['input tap 500 140', "input text 'hotspot'", 'input keyevent KEYCODE_ENTER']
  );

  // type_text by id taps (500, 140) then inputs text
  shellCommands.length = 0;
  const typeById = await tools.executeTool('type_text', { id: 'search_src_text', text: 'dns' });
  assert.equal(typeById.isError, false);
  assert.deepEqual(
    shellCommands.filter((c) => !c.startsWith('dumpsys window')),
    ['input tap 500 140', "input text 'dns'"]
  );

  // type_text by targetText (matching content-desc "Search settings")
  shellCommands.length = 0;
  const typeByTargetText = await tools.executeTool('type_text', { targetText: 'Search settings', text: 'vpn' });
  assert.equal(typeByTargetText.isError, false);
  assert.deepEqual(
    shellCommands.filter((c) => !c.startsWith('dumpsys window')),
    ['input tap 500 140', "input text 'vpn'"]
  );

  // type_text targeting password node [3] by index or id is denied before tapping or typing
  shellCommands.length = 0;
  const pwAttempt = await tools.executeTool('type_text', { index: 3, text: 'mysecret' });
  assert.equal(pwAttempt.isError, true);
  assert.equal(pwAttempt.decision, 'deny');
  assert.equal(shellCommands.some((c) => c.startsWith('input tap') || c.startsWith('input text')), false);
});

test('P0-2 & P0-3: batch_actions executes multi-step sequence with selectors and onlyChanged delta via MCP JSON-RPC', async () => {
  const xml1 = `<hierarchy rotation="0">
    <node index="0" text="" resource-id="com.android.settings:id/search_bar" class="android.widget.EditText" package="com.android.settings" content-desc="Search settings" clickable="true" bounds="[100,100][900,200]" />
    <node index="1" text="Network" resource-id="android:id/title" class="android.widget.TextView" package="com.android.settings" content-desc="" clickable="true" bounds="[100,300][900,400]" />
  </hierarchy>`;
  const xml2 = `<hierarchy rotation="0">
    <node index="0" text="wifi" resource-id="com.android.settings:id/search_bar" class="android.widget.EditText" package="com.android.settings" content-desc="Search settings" clickable="true" bounds="[100,100][900,200]" />
    <node index="1" text="Wi-Fi preferences" resource-id="android:id/title" class="android.widget.TextView" package="com.android.settings" content-desc="" clickable="true" bounds="[100,300][900,400]" />
  </hierarchy>`;

  let dumpCount = 0;
  const shellCommands = [];
  const transport = createAdbTransport({
    execFile: async (_file, args) => {
      const cmd = args.at(-1) || '';
      shellCommands.push(cmd);
      if (cmd.startsWith('dumpsys window')) {
        return { stdout: 'mCurrentFocus=Window{1 u0 com.android.settings/.Settings}\n', stderr: '' };
      }
      if (cmd.includes('uiautomator dump')) {
        dumpCount++;
        return { stdout: dumpCount === 1 ? xml1 : xml2, stderr: '' };
      }
      return { stdout: '', stderr: '' };
    }
  });
  transport.sleep = async () => {};

  const tools = createAndroidTools(transport, { lang: 'en' });

  const rpcResp = await handleMcpJsonRpc(
    {
      jsonrpc: '2.0',
      id: 99,
      method: 'tools/call',
      params: {
        name: 'batch_actions',
        arguments: {
          steps: [
            { action: 'ui_tree' },
            { action: 'type_text', id: 'search_bar', text: 'wifi', submit: true },
            { action: 'wait', ms: 100 },
            { action: 'ui_tree', onlyChanged: true }
          ]
        }
      }
    },
    { androidTools: tools }
  );

  assert.equal(rpcResp.result.isError, false);
  const outText = rpcResp.result.content[0].text;
  assert.match(outText, /\[1\/4\] ui_tree:/);
  assert.match(outText, /\[2\/4\] type_text: Typed text: wifi/);
  assert.match(outText, /\[3\/4\] wait: Waited 100ms/);
  assert.match(outText, /~ \[1\] EditText "wifi" desc="Search settings" id=search_bar clickable \(500,150\)/);
  assert.match(outText, /~ \[2\] TextView "Wi-Fi preferences" id=title clickable \(500,350\)/);
  assert.match(outText, /-- delta: 0 added, 2 changed, 0 removed, 0 unchanged/);

  // Privileged root tools inside batch_actions are rejected
  const rootInBatch = await tools.executeTool('batch_actions', {
    steps: [{ action: 'root_shell', command: 'id' }]
  });
  assert.equal(rootInBatch.isError, true);
  assert.match(rootInBatch.content[0].text, /unsupported or privileged batch step/);

  // Agent policy recursive check on batch_actions
  assert.equal(
    evaluatePolicy('mcp__android__batch_actions', {
      steps: [{ action: 'tap', index: 1 }, { action: 'type_text', text: 'wifi' }]
    }).decision,
    'allow'
  );
  assert.equal(
    evaluatePolicy('mcp__android__batch_actions', {
      steps: [{ action: 'open_app', package: 'com.vcb.mobile' }]
    }).decision,
    'deny'
  );
});

test('P0-4: GĐ A1 packaging metadata (package.json mcpName, server.json schema & <=100 char description, CI workflow, README)', () => {
  const pkgJson = JSON.parse(fs.readFileSync(path.join(REPO_ROOT, 'package.json'), 'utf8'));
  assert.equal(pkgJson.mcpName, 'io.github.Tthanh2k6/turbo-android-mcp');
  assert.ok(pkgJson.files.includes('server.json'));

  const serverJson = JSON.parse(fs.readFileSync(path.join(REPO_ROOT, 'server.json'), 'utf8'));
  assert.match(serverJson.$schema, /^https:\/\/static\.modelcontextprotocol\.io\/schemas\/2025-(?:10-17|12-11)\/server\.schema\.json$/);
  assert.equal(serverJson.name, 'io.github.Tthanh2k6/turbo-android-mcp');
  assert.ok(serverJson.description.length > 0 && serverJson.description.length <= 100);
  assert.equal(serverJson.packages[0].registryType, 'npm');
  assert.equal(serverJson.packages[0].identifier, 'turbo-android-mcp');

  const ciYml = fs.readFileSync(path.join(REPO_ROOT, '.github', 'workflows', 'ci.yml'), 'utf8');
  assert.match(ciYml, /node-version:\s*\[20,\s*22\]/);
  assert.match(ciYml, /node --test/);

  const readmeLines = fs.readFileSync(path.join(REPO_ROOT, 'README.md'), 'utf8').split(/\r?\n/).slice(0, 30).join('\n');
  assert.match(readmeLines, /adb/i);
  assert.match(readmeLines, /9333/);
  assert.match(readmeLines, /turbo-browser-mcp/);
  assert.match(readmeLines, /deny[- ]zones?/i);
  assert.equal(/[—–]/.test(readmeLines), false, 'First 30 lines of README must not contain em/en dashes');
});

test('P0-5: CLI flags --version, --help, and --doctor work via runCli and child process without hanging on stdin', async () => {
  assert.deepEqual(parseCliArgs(['--version']), {
    help: false,
    version: true,
    doctor: false,
    adbPath: '',
    serial: ''
  });
  assert.deepEqual(parseCliArgs(['-h']), {
    help: true,
    version: false,
    doctor: false,
    adbPath: '',
    serial: ''
  });
  assert.deepEqual(parseCliArgs(['--doctor', '--adb', '/opt/adb', '--serial', 'emulator-5554']), {
    help: false,
    version: false,
    doctor: true,
    adbPath: '/opt/adb',
    serial: 'emulator-5554'
  });

  // 1. In-process runCli checks for --version and --help
  let captured = '';
  const fakeOut = { write(chunk) { captured += String(chunk); } };
  const verRes = await runCli(['--version'], { output: fakeOut });
  assert.equal(verRes.handled, true);
  assert.equal(verRes.mode, 'version');
  assert.equal(captured.trim(), SERVER_INFO.version);

  captured = '';
  const helpRes = await runCli(['--help'], { output: fakeOut });
  assert.equal(helpRes.handled, true);
  assert.equal(helpRes.mode, 'help');
  assert.match(captured, /turbo-android-mcp/);
  assert.match(captured, /--doctor/);
  assert.match(captured, /TURBO_ANDROID_ADB/);
  assert.equal(formatCliHelp().includes('--version'), true);

  // 2. diagnoseAdbEnvironment when device + TurboImeService are available
  const doctorConnected = await diagnoseAdbEnvironment({
    adbPath: '/usr/bin/adb',
    serial: 'emulator-5554',
    execFile: async (_file, args) => {
      if (args[0] === 'version') {
        return { stdout: 'Android Debug Bridge version 1.0.41\nVersion 35.0.2\n', stderr: '' };
      }
      if (args[0] === 'devices') {
        return {
          stdout: 'List of devices attached\nemulator-5554          device product:sdk_gphone64_x86_64 model:Pixel_8\n',
          stderr: ''
        };
      }
      if (args.includes('ime list -a -s')) {
        return {
          stdout: 'com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME\nvn.trungthanh.turboandroid/.TurboImeService\n',
          stderr: ''
        };
      }
      return { stdout: '', stderr: '' };
    }
  });
  assert.equal(doctorConnected.ok, true);
  assert.equal(doctorConnected.adbAvailable, true);
  assert.equal(doctorConnected.adbVersion, 'Android Debug Bridge version 1.0.41');
  assert.equal(doctorConnected.deviceConnected, true);
  assert.equal(doctorConnected.serial, 'emulator-5554');
  assert.equal(doctorConnected.devices.length, 1);
  assert.equal(doctorConnected.imeAvailable, true);
  assert.equal(doctorConnected.turboImeAvailable, true);

  // 3. diagnoseAdbEnvironment when adb is missing
  const doctorMissingAdb = await diagnoseAdbEnvironment({
    adbPath: '/nonexistent/adb',
    execFile: async () => {
      throw new Error('spawn /nonexistent/adb ENOENT');
    }
  });
  assert.equal(doctorMissingAdb.ok, false);
  assert.equal(doctorMissingAdb.adbAvailable, false);
  assert.equal(doctorMissingAdb.deviceConnected, false);
  assert.equal(doctorMissingAdb.turboImeAvailable, false);
  assert.match(doctorMissingAdb.error, /ENOENT/);

  // 4. Real child-process execution of --version, --help, and --doctor completes fast without hanging on stdin
  const mcpBin = path.join(REPO_ROOT, 'mcp', 'android-mcp.mjs');
  const { stdout: subVer } = await execFileAsync(process.execPath, [mcpBin, '--version'], { timeout: 5000 });
  assert.equal(subVer.trim(), SERVER_INFO.version);

  const { stdout: subHelp } = await execFileAsync(process.execPath, [mcpBin, '--help'], { timeout: 5000 });
  assert.match(subHelp, /Usage:\s+npx -y turbo-android-mcp/);

  const { stdout: subDoctor } = await execFileAsync(
    process.execPath,
    [mcpBin, '--doctor', '--adb', '__nonexistent_adb_binary__'],
    { timeout: 5000 }
  );
  const parsedDoctor = JSON.parse(subDoctor);
  assert.equal(parsedDoctor.name, 'turbo-android-mcp');
  assert.equal(parsedDoctor.version, SERVER_INFO.version);
  assert.equal(parsedDoctor.adbAvailable, false);
});

test('P0-6: ui_tree supports case-insensitive query filtering and maxChars truncation', async () => {
  const uiTreeDef = ADB_TOOL_DEFINITIONS.find((t) => t.name === 'ui_tree');
  assert.ok(uiTreeDef);
  assert.ok(uiTreeDef.inputSchema.properties.onlyChanged);
  assert.ok(uiTreeDef.inputSchema.properties.query);
  assert.ok(uiTreeDef.inputSchema.properties.maxChars);

  const xml = `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" text="Wi-Fi" resource-id="android:id/title" class="android.widget.TextView" package="com.android.settings" content-desc="Wireless network" clickable="true" bounds="[100,200][300,400]" />
  <node index="1" text="Bluetooth" resource-id="com.android.settings:id/bt_title" class="android.widget.TextView" package="com.android.settings" content-desc="Connected devices" clickable="true" bounds="[100,450][300,550]" />
  <node index="2" text="Off" resource-id="com.android.settings:id/switch_widget" class="android.widget.Switch" package="com.android.settings" content-desc="Toggle Bluetooth" clickable="true" bounds="[800,450][1000,550]" />
</hierarchy>`;

  const transport = createAdbTransport({
    execFile: async (_file, args) => {
      const cmd = args.at(-1) || '';
      if (cmd.startsWith('dumpsys window')) {
        return { stdout: 'mCurrentFocus=Window{1 u0 com.android.settings/.Settings}\n', stderr: '' };
      }
      if (cmd.includes('uiautomator dump')) {
        return { stdout: xml, stderr: '' };
      }
      return { stdout: '', stderr: '' };
    }
  });

  const tools = createAndroidTools(transport, { lang: 'en' });

  // Filter by text/content-desc substring (case-insensitive)
  const btRes = await tools.executeTool('ui_tree', { query: 'bluetooth' });
  assert.equal(btRes.isError, false);
  assert.equal(
    btRes.content[0].text,
    [
      'com.android.settings',
      '[1] TextView "Bluetooth" desc="Connected devices" id=bt_title clickable (200,500)',
      '[2] Switch "Off" desc="Toggle Bluetooth" id=switch_widget clickable (900,500)'
    ].join('\n')
  );

  // Filter by resource-id substring
  const idRes = await tools.executeTool('ui_tree', { query: 'SWITCH_WIDGET' });
  assert.equal(idRes.isError, false);
  assert.equal(
    idRes.content[0].text,
    [
      'com.android.settings',
      '[1] Switch "Off" desc="Toggle Bluetooth" id=switch_widget clickable (900,500)'
    ].join('\n')
  );

  // Truncate output via maxChars
  const truncRes = await tools.executeTool('ui_tree', { maxChars: 95 });
  assert.equal(truncRes.isError, false);
  assert.ok(truncRes.content[0].text.length <= 95);
  assert.equal(
    truncRes.content[0].text,
    'com.android.settings\n[1] TextView "Wi-Fi" desc="Wireless network" id=title clickable (200,300)'
  );

  // Direct parseUiTreeNodes query + maxChars check
  const direct = parseUiTreeNodes(xml, { query: 'wireless', maxChars: 500 });
  assert.equal(direct.nodes.length, 1);
  assert.equal(direct.nodes[0].text, 'Wi-Fi');
});
