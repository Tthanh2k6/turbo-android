import assert from 'node:assert/strict';
import test from 'node:test';
import {
  AdbTransport,
  ChrootRootTransport,
  TOOL_DEFINITIONS,
  createAdbTransport,
  createAndroidTools,
  createChrootRootTransport,
  createDefaultRunner,
  escapeInputText,
  resolveAndroidLang,
  resolveImeConfig
} from '../daemon/android-tools.mjs';
import { createCdpBridge } from '../daemon/cdp-bridge.mjs';
import { handleMcpJsonRpc } from '../mcp/android-mcp.mjs';

test('AdbTransport builds adb commands with TURBO_ANDROID_ADB and TURBO_ANDROID_SERIAL without root', async () => {
  const calls = [];
  const fakeExecFile = async (file, args, opts) => {
    calls.push({ file, args, opts });
    const cmd = args.at(-1) || '';
    if (args.includes('exec-out')) {
      return { stdout: Buffer.from('89504e470d0a1a0a', 'hex'), stderr: Buffer.alloc(0) };
    }
    if (cmd.startsWith('dumpsys window')) {
      return {
        stdout: 'mCurrentFocus=Window{123 u0 com.android.settings/.Settings}\n',
        stderr: ''
      };
    }
    if (cmd.includes('uiautomator dump')) {
      return {
        stdout: `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation="0"><node index="0" text="Wi-Fi" resource-id="android:id/title" class="android.widget.TextView" package="com.android.settings" content-desc="" clickable="true" bounds="[100,200][300,400]" /></hierarchy>`,
        stderr: ''
      };
    }
    return { stdout: 'ok\n', stderr: '' };
  };

  const transport = createAdbTransport({
    adbPath: '/custom/platform-tools/adb',
    serial: 'emulator-5554',
    execFile: fakeExecFile
  });
  assert.ok(transport instanceof AdbTransport);
  assert.equal(transport.kind, 'adb');
  assert.equal(transport.adbPath, '/custom/platform-tools/adb');
  assert.equal(transport.serial, 'emulator-5554');

  const tools = createAndroidTools(transport, { lang: 'en' });

  const treeRes = await tools.executeTool('ui_tree', {});
  assert.equal(treeRes.isError, false);
  assert.equal(treeRes.content[0].text, 'com.android.settings\n[1] TextView "Wi-Fi" id=title clickable (200,300)');

  const tapRes = await tools.executeTool('tap', { x: 200, y: 300 });
  assert.equal(tapRes.isError, false);
  assert.equal(tapRes.content[0].text, 'Tapped (200, 300)');

  assert.ok(calls.length >= 2);
  for (const c of calls) {
    assert.equal(c.file, '/custom/platform-tools/adb');
    assert.deepEqual(c.args.slice(0, 3), ['-s', 'emulator-5554', 'shell']);
  }
});

test('ChrootRootTransport uses chroot /proc/1/root and configurable chrootRoot env file', async () => {
  const calls = [];
  const transport = createChrootRootTransport({
    chrootRoot: '/data/local/custom-debian',
    execFile: async (file, args) => {
      calls.push({ file, args });
      return { stdout: 'mCurrentFocus=Window{1 u0 com.android.settings/.Main}\n', stderr: '' };
    }
  });
  assert.ok(transport instanceof ChrootRootTransport);
  assert.equal(transport.kind, 'chroot');

  const res = await transport.hostShell('dumpsys window');
  assert.equal(res.code, 0);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].file, 'chroot');
  assert.equal(calls[0].args[0], '/proc/1/root');
  assert.equal(calls[0].args[1], '/system/bin/sh');
  assert.ok(calls[0].args[3].includes('/data/local/custom-debian/etc/turbo-android/android.env'));
});

test('createDefaultRunner selects AdbTransport on non-root / Windows and respects env overrides', () => {
  const prevAdb = process.env.TURBO_ANDROID_ADB;
  const prevSerial = process.env.TURBO_ANDROID_SERIAL;
  try {
    process.env.TURBO_ANDROID_ADB = 'C:\\Android\\sdk\\platform-tools\\adb.exe';
    process.env.TURBO_ANDROID_SERIAL = 'R58M123456';
    const runner = createDefaultRunner({ transport: 'adb' });
    assert.ok(runner instanceof AdbTransport);
    assert.equal(runner.adbPath, 'C:\\Android\\sdk\\platform-tools\\adb.exe');
    assert.equal(runner.serial, 'R58M123456');

    const chrootRunner = createDefaultRunner({ transport: 'chroot' });
    assert.ok(chrootRunner instanceof ChrootRootTransport);
  } finally {
    if (prevAdb === undefined) delete process.env.TURBO_ANDROID_ADB;
    else process.env.TURBO_ANDROID_ADB = prevAdb;
    if (prevSerial === undefined) delete process.env.TURBO_ANDROID_SERIAL;
    else process.env.TURBO_ANDROID_SERIAL = prevSerial;
  }
});

test('TURBO_ANDROID_LANG defaults to English (en) and supports Vietnamese (vi) option across tools and CDP bridge', async () => {
  const prevLang = process.env.TURBO_ANDROID_LANG;
  try {
    delete process.env.TURBO_ANDROID_LANG;
    assert.equal(resolveAndroidLang(), 'en');
    assert.equal(escapeInputText('').error, 'Input text must not be empty.');

    process.env.TURBO_ANDROID_LANG = 'vi';
    assert.equal(resolveAndroidLang(), 'vi');
    assert.equal(escapeInputText('').error, 'Văn bản cần nhập không được rỗng.');

    const mockRunner = {
      async hostShell(cmd) {
        if (cmd.startsWith('dumpsys window')) {
          return 'mCurrentFocus=Window{1 u0 com.android.settings/.Settings}\n';
        }
        return '';
      },
      async sleep() {}
    };

    const enTools = createAndroidTools(mockRunner, { lang: 'en' });
    const viTools = createAndroidTools(mockRunner, { lang: 'vi' });

    assert.equal((await enTools.executeTool('tap', { x: 10, y: 20 })).content[0].text, 'Tapped (10, 20)');
    assert.equal((await viTools.executeTool('tap', { x: 10, y: 20 })).content[0].text, 'Đã chạm (10, 20)');

    assert.equal((await enTools.executeTool('swipe', { x1: 1, y1: 2, x2: 3, y2: 4, durationMs: 100 })).content[0].text, 'Swiped from (1, 2) to (3, 4) in 100ms');
    assert.equal((await viTools.executeTool('swipe', { x1: 1, y1: 2, x2: 3, y2: 4, durationMs: 100 })).content[0].text, 'Đã vuốt từ (1, 2) đến (3, 4) trong 100ms');

    assert.equal((await enTools.executeTool('wait', { ms: 50 })).content[0].text, 'Waited 50ms');
    assert.equal((await viTools.executeTool('wait', { ms: 50 })).content[0].text, 'Đã đợi 50ms');

    const enBank = await enTools.executeTool('open_app', { package: 'com.vcb.mobile' });
    assert.equal(enBank.isError, true);
    assert.match(enBank.content[0].text, /Blocked by safety policy/);

    const viBank = await viTools.executeTool('open_app', { package: 'com.vcb.mobile' });
    assert.equal(viBank.isError, true);
    assert.match(viBank.content[0].text, /Bị chặn bởi chính sách an toàn/);

    const enBridge = createCdpBridge({
      lang: 'en',
      discoverBrowsers: async () => []
    });
    await assert.rejects(() => enBridge.start({}), /No active Brave\/Chrome browser/);

    const viBridge = createCdpBridge({
      lang: 'vi',
      discoverBrowsers: async () => []
    });
    await assert.rejects(() => viBridge.start({}), /Chưa phát hiện trình duyệt/);
  } finally {
    if (prevLang === undefined) delete process.env.TURBO_ANDROID_LANG;
    else process.env.TURBO_ANDROID_LANG = prevLang;
  }
});

test('TURBO_ANDROID_IME_PACKAGE configures custom IME package for Unicode type_text', async () => {
  const prevIme = process.env.TURBO_ANDROID_IME_PACKAGE;
  try {
    process.env.TURBO_ANDROID_IME_PACKAGE = 'dev.turboandroid.ime';
    const cfg = resolveImeConfig();
    assert.deepEqual(cfg, {
      imePackage: 'dev.turboandroid.ime',
      imeComponent: 'dev.turboandroid.ime/.TurboImeService',
      imeAction: 'dev.turboandroid.ime.IME_COMMIT'
    });

    const commands = [];
    const tools = createAndroidTools({
      async hostShell(cmd) {
        commands.push(cmd);
        if (cmd.startsWith('dumpsys window')) return 'mCurrentFocus=Window{1 u0 com.android.settings/.Main}';
        if (cmd === 'ime list -a -s') return 'com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME\ndev.turboandroid.ime/.TurboImeService\n';
        if (cmd === 'settings get secure default_input_method') return 'com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME\n';
        if (cmd === 'dumpsys input_method') {
          return 'mCurId=dev.turboandroid.ime/.TurboImeService\nmInputStarted=true\nmStartedInputConnection=RemoteInputConnection{1}';
        }
        return '';
      },
      async sleep() {}
    }, { lang: 'en' });

    const res = await tools.executeTool('type_text', { text: 'Xin chào', submit: true });
    assert.equal(res.isError, false);
    assert.equal(res.content[0].text, 'Typed text: Xin chào');
    assert.ok(commands.includes('ime enable dev.turboandroid.ime/.TurboImeService'));
    assert.ok(commands.includes('ime set dev.turboandroid.ime/.TurboImeService'));
    assert.ok(commands.some((c) => c.startsWith('am broadcast -p dev.turboandroid.ime -a dev.turboandroid.ime.IME_COMMIT')));
  } finally {
    if (prevIme === undefined) delete process.env.TURBO_ANDROID_IME_PACKAGE;
    else process.env.TURBO_ANDROID_IME_PACKAGE = prevIme;
  }
});

test('handleMcpJsonRpc executes directly via AdbTransport/runner when TURBO_ANDROID_URL is unset', async () => {
  const prevUrl = process.env.TURBO_ANDROID_URL;
  const prevToken = process.env.TURBO_ANDROID_TOKEN;
  const prevSession = process.env.TURBO_SESSION_ID;
  try {
    delete process.env.TURBO_ANDROID_URL;
    delete process.env.TURBO_ANDROID_TOKEN;
    delete process.env.TURBO_SESSION_ID;

    const executed = [];
    const resp = await handleMcpJsonRpc(
      {
        jsonrpc: '2.0',
        id: 42,
        method: 'tools/call',
        params: {
          name: 'tap',
          arguments: { x: 150, y: 250 }
        }
      },
      {
        lang: 'en',
        runner: {
          async hostShell(cmd) {
            executed.push(cmd);
            if (cmd.startsWith('dumpsys window')) {
              return 'mCurrentFocus=Window{1 u0 com.android.settings/.Settings}\n';
            }
            return '';
          },
          async sleep() {}
        }
      }
    );

    assert.equal(resp.id, 42);
    assert.equal(resp.result.isError, false);
    assert.equal(resp.result.content[0].text, 'Tapped (150, 250)');
    assert.ok(executed.includes('input tap 150 250'));
  } finally {
    if (prevUrl !== undefined) process.env.TURBO_ANDROID_URL = prevUrl;
    if (prevToken !== undefined) process.env.TURBO_ANDROID_TOKEN = prevToken;
    if (prevSession !== undefined) process.env.TURBO_SESSION_ID = prevSession;
  }
});
