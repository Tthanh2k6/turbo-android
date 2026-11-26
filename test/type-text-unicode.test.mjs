import assert from 'node:assert/strict';
import test from 'node:test';
import { createAndroidTools, TOOL_DEFINITIONS } from '../daemon/android-tools.mjs';

const IME = 'vn.trungthanh.turboandroid/.TurboImeService';
const PREVIOUS = 'com.example.keyboard/.KeyboardService';
const RESTORE = `ime set '${PREVIOUS}'`;
const REMOVE = 'rm -f /data/local/tmp/turbo_prev_ime';
const READY = `mCurId=${IME}\nmInputStarted=true\nmStartedInputConnection=RemoteInputConnection{123}`;

function fixture(options = {}) {
  const commands = [];
  const sleeps = [];
  let polls = 0;
  const tools = createAndroidTools({
    async hostShell(command) {
      commands.push(command);
      if (options.run) {
        const result = await options.run(command);
        if (result !== undefined) return result;
      }
      if (command.startsWith('dumpsys window')) {
        return `mCurrentFocus=Window{123 u0 ${options.package || 'com.android.settings'}/.Main}`;
      }
      if (command.includes('uiautomator dump')) return options.xml || '';
      if (command === 'ime list -a -s') return `${PREVIOUS}\n${options.missing ? '' : IME}\n`;
      if (command === 'settings get secure default_input_method') return PREVIOUS + '\n';
      if (command === 'dumpsys input_method') {
        return options.states?.[polls++] ?? READY;
      }
      return '';
    },
    async sleep(ms) { sleeps.push(ms); }
  });
  return { tools, commands, sleeps };
}

test('ASCII keeps input text fast path and submit defaults to false', async () => {
  const f = fixture();
  const result = await f.tools.executeTool('type_text', { text: 'wifi 5g ./a_b-c, 123' });
  assert.equal(result.isError, false);
  assert.deepEqual(f.commands.slice(1), ["input text 'wifi%s5g%s./a_b-c,%s123'"]);
  const schema = TOOL_DEFINITIONS.find((tool) => tool.name === 'type_text').inputSchema;
  assert.equal(schema.properties.submit.type, 'boolean');
  assert.equal(schema.properties.submit.default, false);
});

test('ASCII submit sends enter after input text', async () => {
  const f = fixture();
  assert.equal((await f.tools.executeTool('type_text', { text: 'wifi', submit: true })).isError, false);
  assert.deepEqual(f.commands.slice(1), ["input text 'wifi'", 'input keyevent KEYCODE_ENTER']);
});

test('Vietnamese uses NFC UTF-8 Base64, waits for connection, submits and restores PREV', async () => {
  const f = fixture({ states: [
    `mCurId=${PREVIOUS}\nmInputStarted=true\nmStartedInputConnection=RemoteInputConnection{old}`,
    `mCurId=${IME}\nmInputStarted=false\nmStartedInputConnection=null`,
    READY
  ] });
  const text = 'Mạng và kết nối không dây';
  const result = await f.tools.executeTool('type_text', { text: text.normalize('NFD'), submit: true });
  assert.equal(result.isError, false);
  assert.deepEqual(f.commands.slice(1), [
    'ime list -a -s',
    'settings get secure default_input_method',
    `printf '%s\\n' '${PREVIOUS}' > /data/local/tmp/turbo_prev_ime`,
    `ime enable ${IME}`,
    `ime set ${IME}`,
    'dumpsys input_method', 'dumpsys input_method', 'dumpsys input_method',
    `am broadcast -p vn.trungthanh.turboandroid -a vn.trungthanh.turboandroid.IME_COMMIT --es b64 '${Buffer.from(text).toString('base64')}' --ez submit true`,
    RESTORE, REMOVE
  ]);
  assert.deepEqual(f.sleeps, [60, 60]);
  assert.ok(!f.commands.some((command) => command.includes('--es token')));
});

test('special ASCII, newline, percent sequences and emoji are transported only as Base64', async () => {
  for (const text of ['line1\nline2', '"quoted"', "it's", 'a&b;c$d', '%s 100%', '`whoami`', 'a\\b', '🙂']) {
    const f = fixture();
    const result = await f.tools.executeTool('type_text', { text });
    assert.equal(result.isError, false, text);
    assert.ok(!f.commands.some((command) => command.startsWith('input text')));
    const broadcast = f.commands.find((command) => command.startsWith('am broadcast'));
    assert.ok(broadcast.endsWith(`--es b64 '${Buffer.from(text).toString('base64')}'`));
    assert.deepEqual(f.commands.slice(-2), [RESTORE, REMOVE]);
  }
});

test('polling stops after 600 ms of 60 ms intervals even if there is no input connection', async () => {
  const f = fixture({ run: (command) => command === 'dumpsys input_method'
    ? `mCurId=${IME}\nmInputStarted=true\nmStartedInputConnection=null` : undefined });
  assert.equal((await f.tools.executeTool('type_text', { text: 'chào' })).isError, false);
  assert.equal(f.commands.filter((command) => command === 'dumpsys input_method').length, 10);
  assert.deepEqual(f.sleeps, Array(10).fill(60));
  assert.ok(f.commands.some((command) => command.startsWith('am broadcast')));
  assert.deepEqual(f.commands.slice(-2), [RESTORE, REMOVE]);
});

test('PREV is restored and recovery file deleted when broadcast throws', async () => {
  const f = fixture({ run(command) {
    if (command.startsWith('am broadcast')) throw new Error('broadcast failed');
  } });
  const result = await f.tools.executeTool('type_text', { text: 'Xin chào' });
  assert.equal(result.isError, true);
  assert.match(result.content[0].text, /broadcast failed/);
  assert.deepEqual(f.commands.slice(-2), [RESTORE, REMOVE]);
});

test('command failures during enable, switch, poll and broadcast still restore PREV', async () => {
  for (const failed of [`ime enable ${IME}`, `ime set ${IME}`, 'dumpsys input_method', 'am broadcast']) {
    const f = fixture({ run(command) {
      if (!command.startsWith(failed)) return;
      if (failed === 'dumpsys input_method') throw new Error('poll failed');
      return { code: 1, stderr: 'command failed' };
    } });
    assert.equal((await f.tools.executeTool('type_text', { text: 'chào' })).isError, true, failed);
    assert.deepEqual(f.commands.slice(-2), [RESTORE, REMOVE]);
  }
});

test('recovery file deletion is attempted even if restoration throws', async () => {
  const f = fixture({ run(command) {
    if (command === RESTORE) throw new Error('restore failed');
  } });
  assert.equal((await f.tools.executeTool('type_text', { text: 'chào' })).isError, true);
  assert.deepEqual(f.commands.slice(-2), [RESTORE, REMOVE]);
});

test('missing IME retains the existing error and does not switch keyboards', async () => {
  const f = fixture({ missing: true });
  const result = await f.tools.executeTool('type_text', { text: 'Xin chào' });
  assert.equal(result.isError, true);
  assert.match(
    result.content[0].text,
    /^(?:Error: Non-ASCII characters \(such as accented Vietnamese\) are not supported via plain input text without Turbo Android IME\.|Lỗi: Chưa hỗ trợ gõ ký tự không phải ASCII \(tiếng Việt có dấu\) qua input text\.)$/
  );
  assert.deepEqual(f.commands.slice(1), ['ime list -a -s']);
});

test('deny zones block Unicode and submit before IME discovery or input', async () => {
  const f = fixture({ package: 'com.example.bank' });
  const result = await f.tools.executeTool('type_text', { text: 'Tiếng Việt', submit: true });
  assert.equal(result.isError, true);
  assert.equal(result.decision, 'deny');
  assert.match(result.content[0].text, /vùng cấm/);
  assert.ok(f.commands.every((command) => command.startsWith('dumpsys window')));
});

test('focused password refusal still runs before the Unicode IME path', async () => {
  const f = fixture({ xml: '<hierarchy><node package="com.android.settings" password="true" focused="true" class="android.widget.EditText" bounds="[0,0][20,20]"/></hierarchy>' });
  assert.equal((await f.tools.executeTool('ui_tree')).isError, false);
  f.commands.length = 0;
  const result = await f.tools.executeTool('type_text', { text: 'mật khẩu', submit: true });
  assert.equal(result.isError, true);
  assert.equal(result.decision, 'deny');
  assert.match(result.content[0].text, /mật khẩu/);
  assert.ok(f.commands.every((command) => command.startsWith('dumpsys window')));
});

test('invalid or empty text does not change the IME', async () => {
  for (const text of ['', null, 42]) {
    const f = fixture();
    assert.equal((await f.tools.executeTool('type_text', { text })).isError, true);
    assert.ok(f.commands.every((command) => command.startsWith('dumpsys window')));
  }
});

test('keepAppWindows keeps both panes of the foreground app and drops system windows', async () => {
  const { keepAppWindows } = await import('../daemon/android-tools.mjs');
  const xml = `<?xml version='1.0' ?><displays><display id="0">`
    + `<window index="0" title="Taskbar" focused="false" type="TYPE_SYSTEM"><hierarchy rotation="3"><node text="Dock" package="com.zui.launcher" bounds="[0,0][10,10]" /></hierarchy></window>`
    + `<window index="1" title="Settings" focused="true" type="TYPE_APPLICATION"><hierarchy rotation="3"><node text="Wi-Fi" package="com.android.settings" bounds="[0,0][10,10]" /></hierarchy></window>`
    + `<window index="2" title="Settings" focused="false" type="TYPE_APPLICATION"><hierarchy rotation="3"><node text="Tìm chế độ cài đặt" package="com.android.settings" bounds="[0,0][10,10]" /></hierarchy></window>`
    + `</display></displays>`;
  const out = keepAppWindows(xml, 'com.android.settings');
  assert.ok(out.includes('Wi-Fi'));
  assert.ok(out.includes('Tìm chế độ cài đặt'));
  assert.ok(!out.includes('Dock'));
  assert.ok(out.startsWith('<?xml'));
});
