import { execFile } from 'node:child_process';
import http from 'node:http';
import { promisify } from 'node:util';

const execFileAsync = promisify(execFile);

export const FORBIDDEN_SERIAL = 'e15cbee9';
export const DEFAULT_TABLET_SERIAL = 'HA25FTS2';
const TURBO_IME = 'vn.trungthanh.turboandroid/.TurboImeService';
const DEFAULT_IME = 'com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME';

const DUMMY_1X1_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
  'base64'
);

export function startFixtureHttpServer() {
  const submissions = [];

  const articleHtml = `<!doctype html>
<html lang="vi">
<head><meta charset="utf-8"><title>Turbo Android — Báo giá và Kiến trúc</title></head>
<body>
  <header><nav><a href="/form.html">Đặt lịch</a></nav></header>
  <main>
    <article>
      <h1>Gói kiểm tra bảo mật Supabase và tự động hóa Android</h1>
      <p>Gói cơ bản có giá $69 hoàn thành trong 2 ngày làm việc, bao gồm báo cáo chi tiết và file fix.sql.</p>
      <p>Gói nâng cao có giá $139 trong 3 ngày làm việc, bổ sung kiểm thử anon key và quét frontend.</p>
      <p>Gói toàn diện có giá $249 trong 5 ngày, bổ sung kiểm tra cách ly 2 người dùng và GitHub Action.</p>
    </article>
  </main>
</body>
</html>`;

  const formHtml = `<!doctype html>
<html lang="vi">
<head><meta charset="utf-8"><title>Biểu mẫu đặt lịch Turbo</title></head>
<body>
  <main>
    <h1>Đăng ký tư vấn</h1>
    <form id="booking-form" action="/submit" method="post">
      <label for="full-name">Họ và tên</label>
      <input id="full-name" name="fullName" type="text" placeholder="Nhập họ tên" />

      <label for="email">Email</label>
      <input id="email" name="email" type="email" placeholder="ten@congty.vn" />

      <label for="region">Khu vực</label>
      <select id="region" name="region">
        <option value="">-- Chọn khu vực --</option>
        <option value="hn">Hà Nội</option>
        <option value="hcm">TP.HCM</option>
        <option value="dn">Đà Nẵng</option>
      </select>

      <label for="notes">Ghi chú</label>
      <textarea id="notes" name="notes" placeholder="Yêu cầu chi tiết"></textarea>

      <label>
        <input id="agree" name="agree" type="checkbox" value="yes" />
        Tôi đồng ý điều khoản
      </label>

      <button id="preview-btn" type="button" onclick="document.getElementById('status-msg').textContent = 'Đã kiểm tra trước khi gửi';">Kiểm tra</button>
      <button id="submit-btn" type="submit">Submit</button>
    </form>
    <div id="status-msg" role="status">Chưa gửi</div>
  </main>
  <script>
    document.getElementById('booking-form').addEventListener('submit', async (e) => {
      e.preventDefault();
      const fd = new FormData(e.target);
      const body = Object.fromEntries(fd.entries());
      const res = await fetch('/submit', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body)
      });
      const json = await res.json();
      document.getElementById('status-msg').textContent = 'RECEIPT:' + json.receipt;
    });
  </script>
</body>
</html>`;

  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url || '/', 'http://127.0.0.1');
    if (req.method === 'GET' && url.pathname === '/article.html') {
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
      res.end(articleHtml);
      return;
    }
    if (req.method === 'GET' && url.pathname === '/form.html') {
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
      res.end(formHtml);
      return;
    }
    if (req.method === 'POST' && url.pathname === '/submit') {
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      const raw = Buffer.concat(chunks).toString('utf8');
      let parsed = raw;
      try {
        parsed = JSON.parse(raw || '{}');
      } catch {}
      const receipt = `RCP-${submissions.length + 1}`;
      submissions.push({ ts: new Date().toISOString(), payload: parsed, receipt });
      res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify({ ok: true, receipt }));
      return;
    }
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Not found');
  });

  return new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const addr = server.address();
      resolve({
        baseUrl: `http://127.0.0.1:${addr.port}`,
        submissions,
        resetSubmissions() {
          submissions.length = 0;
        },
        close() {
          server.closeAllConnections();
          return new Promise((r) => server.close(r));
        }
      });
    });
  });
}

function escapeXml(str) {
  return String(str ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&apos;');
}

function unquoteShellArg(raw) {
  const s = String(raw ?? '').trim();
  if (s.startsWith("'") && s.endsWith("'")) {
    return s.slice(1, -1).replace(/'\\''/g, "'");
  }
  if (s.startsWith('"') && s.endsWith('"')) {
    return s.slice(1, -1);
  }
  return s;
}

export function createStatefulAndroidHarness() {
  const state = {
    currentPackage: 'com.android.launcher3',
    currentActivity: '.Launcher',
    settingsPage: 'main',
    displayScrolled: false,
    focusedInput: 'search_box',
    focusedPassword: false,
    typedText: '',
    submitted: false,
    imeEnabled: [DEFAULT_IME],
    currentIme: DEFAULT_IME,
    prevImeFileExists: false,
    injectImeError: null, // 'broadcast' | 'dumpsys' | null
    settings: {
      global: {
        wifi_on: '1',
        bluetooth_on: '1',
        low_power: '0',
        adb_enabled: '1'
      },
      secure: {
        default_input_method: DEFAULT_IME
      },
      system: {
        screen_brightness: '120',
        screen_off_timeout: '60000'
      }
    },
    packages: [
      { pkg: 'com.android.settings', thirdParty: false, enabled: true, versionName: '16', uid: 1000, perms: {} },
      { pkg: 'com.android.launcher3', thirdParty: false, enabled: true, versionName: '16', uid: 10110, perms: {} },
      { pkg: 'vn.trungthanh.turboandroid', thirdParty: true, enabled: true, versionName: '0.1.0', uid: 10255, perms: {} },
      { pkg: 'com.example.notes', thirdParty: true, enabled: true, versionName: '1.4.2', uid: 10261, perms: { 'android.permission.POST_NOTIFICATIONS': false } },
      { pkg: 'com.brave.browser', thirdParty: true, enabled: true, versionName: '1.73.89', uid: 10270, perms: {} }
    ],
    files: {
      '/data/local/tmp/bench_sample.txt': 'Turbo Android benchmark sample\nLine 2: Xiaoxin Pad TB375FC\n',
      '/sdcard/Download/readme.txt': 'Download folder fixture\n'
    },
    commands: [],
    batteryLevel: 87
  };

  function reset(overrides = {}) {
    state.currentPackage = overrides.currentPackage ?? 'com.android.launcher3';
    state.currentActivity = overrides.currentActivity ?? '.Launcher';
    state.settingsPage = overrides.settingsPage ?? 'main';
    state.displayScrolled = Boolean(overrides.displayScrolled);
    state.focusedInput = overrides.focusedInput ?? 'search_box';
    state.focusedPassword = Boolean(overrides.focusedPassword);
    state.typedText = overrides.typedText ?? '';
    state.submitted = false;
    state.currentIme = DEFAULT_IME;
    state.settings.secure.default_input_method = DEFAULT_IME;
    state.prevImeFileExists = false;
    state.injectImeError = overrides.injectImeError ?? null;
    state.commands.length = 0;
  }

  function renderUiXml() {
    if (state.focusedPassword) {
      return `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" text="" class="android.widget.FrameLayout" package="${escapeXml(state.currentPackage)}" bounds="[0,0][2944,1840]">
    <node index="1" text="Đăng nhập tài khoản" class="android.widget.TextView" package="${escapeXml(state.currentPackage)}" bounds="[120,140][900,220]" />
    <node index="2" text="secret-password" password="true" focused="true" clickable="true" resource-id="${escapeXml(state.currentPackage)}:id/password_input" class="android.widget.EditText" package="${escapeXml(state.currentPackage)}" bounds="[120,260][1200,360]" />
  </node>
</hierarchy>`;
    }

    if (state.currentPackage === 'com.android.settings') {
      if (state.settingsPage === 'wifi') {
        return `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<displays><display id="0">
<window id="1" focused="true"><hierarchy rotation="0">
  <node index="0" class="android.widget.FrameLayout" package="com.android.settings" bounds="[0,0][2944,1840]">
    <node index="1" text="Internet" class="android.widget.TextView" package="com.android.settings" bounds="[120,80][600,150]" />
    <node index="2" text="Wi-Fi" clickable="true" resource-id="com.android.settings:id/switch_text" class="android.widget.TextView" package="com.android.settings" bounds="[120,200][500,270]" />
    <node index="3" text="${state.settings.global.wifi_on === '1' ? 'Đã bật' : 'Đã tắt'}" class="android.widget.Switch" package="com.android.settings" bounds="[2400,200][2600,270]" />
    <node index="4" text="TurboLab-5G (Đã kết nối)" clickable="true" class="android.widget.TextView" package="com.android.settings" bounds="[120,340][900,420]" />
  </node>
</hierarchy></window></display></displays>`;
      }
      if (state.settingsPage === 'bluetooth') {
        return `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<displays><display id="0">
<window id="1" focused="true"><hierarchy rotation="0">
  <node index="0" class="android.widget.FrameLayout" package="com.android.settings" bounds="[0,0][2944,1840]">
    <node index="1" text="Thiết bị đã kết nối" class="android.widget.TextView" package="com.android.settings" bounds="[120,80][800,150]" />
    <node index="2" text="Bluetooth: ${state.settings.global.bluetooth_on === '1' ? 'Đang bật' : 'Đang tắt'}" clickable="true" class="android.widget.TextView" package="com.android.settings" bounds="[120,220][800,300]" />
    <node index="3" text="Lenovo Precision Pen 3" clickable="true" class="android.widget.TextView" package="com.android.settings" bounds="[120,360][900,440]" />
  </hierarchy>
</hierarchy></window></display></displays>`;
      }
      if (state.settingsPage === 'display') {
        const items = state.displayScrolled
          ? [
              '<node index="1" text="Hiển thị (đã cuộn xuống)" class="android.widget.TextView" package="com.android.settings" bounds="[120,80][900,150]" />',
              '<node index="2" text="Tần số quét: 144 Hz" clickable="true" class="android.widget.TextView" package="com.android.settings" bounds="[120,240][900,320]" />',
              '<node index="3" text="Kích thước hiển thị và văn bản" clickable="true" class="android.widget.TextView" package="com.android.settings" bounds="[120,380][900,460]" />'
            ]
          : [
              '<node index="1" text="Hiển thị" class="android.widget.TextView" package="com.android.settings" bounds="[120,80][600,150]" />',
              `<node index="2" text="Độ sáng: ${state.settings.system.screen_brightness}" clickable="true" class="android.widget.TextView" package="com.android.settings" bounds="[120,240][800,320]" />`,
              '<node index="3" text="Giao diện tối" clickable="true" class="android.widget.TextView" package="com.android.settings" bounds="[120,380][800,460]" />'
            ];
        return `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation="0"><node index="0" package="com.android.settings" class="android.widget.FrameLayout" bounds="[0,0][2944,1840]">${items.join('')}</node></hierarchy>`;
      }
      return `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" class="android.widget.FrameLayout" package="com.android.settings" bounds="[0,0][2944,1840]">
    <node index="1" text="Cài đặt" class="android.widget.TextView" package="com.android.settings" bounds="[120,80][500,150]" />
    <node index="2" text="${escapeXml(state.typedText || 'Tìm chế độ cài đặt')}" focused="true" clickable="true" resource-id="com.android.settings:id/search_action_bar" class="android.widget.EditText" package="com.android.settings" bounds="[120,180][1400,280]" />
    <node index="3" text="${state.submitted ? 'Kết quả tìm kiếm đã gửi' : 'Mạng và Internet'}" clickable="true" class="android.widget.TextView" package="com.android.settings" bounds="[120,340][900,420]" />
  </node>
</hierarchy>`;
    }

    if (state.currentPackage === 'com.example.notes') {
      return `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" class="android.widget.FrameLayout" package="com.example.notes" bounds="[0,0][2944,1840]">
    <node index="1" text="Ghi chú nhanh" class="android.widget.TextView" package="com.example.notes" bounds="[120,80][700,150]" />
    <node index="2" text="${escapeXml(state.typedText)}" focused="true" clickable="true" resource-id="com.example.notes:id/note_editor" class="android.widget.EditText" package="com.example.notes" bounds="[120,220][2600,1200]" />
  </node>
</hierarchy>`;
    }

    return `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" class="android.widget.FrameLayout" package="${escapeXml(state.currentPackage)}" bounds="[0,0][2944,1840]">
    <node index="1" text="Màn hình chính" class="android.widget.TextView" package="${escapeXml(state.currentPackage)}" bounds="[120,100][800,180]" />
    <node index="2" text="${escapeXml(state.typedText)}" clickable="true" resource-id="${escapeXml(state.currentPackage)}:id/input" class="android.widget.EditText" package="${escapeXml(state.currentPackage)}" bounds="[120,240][1400,340]" />
  </node>
</hierarchy>`;
  }

  async function hostShell(cmd) {
    state.commands.push(cmd);

    if (cmd.startsWith('dumpsys window')) {
      return {
        stdout: `  mCurrentFocus=Window{a1b2c3 u0 ${state.currentPackage}/${state.currentActivity}}\n  mFocusedApp=ActivityRecord{d4e5f6 u0 ${state.currentPackage}/${state.currentActivity}}\n`,
        stderr: '',
        code: 0
      };
    }

    if (cmd.startsWith('am start -a ')) {
      const m = cmd.match(/am start -a (\S+)/);
      const action = m ? m[1] : '';
      state.currentPackage = 'com.android.settings';
      state.currentActivity = '.Settings';
      if (action.includes('WIFI')) state.settingsPage = 'wifi';
      else if (action.includes('BLUETOOTH')) state.settingsPage = 'bluetooth';
      else if (action.includes('DISPLAY')) state.settingsPage = 'display';
      else state.settingsPage = 'main';
      state.displayScrolled = false;
      return { stdout: `Starting: Intent { act=${action} }\n`, stderr: '', code: 0 };
    }

    if (cmd.startsWith('monkey -p ')) {
      const m = cmd.match(/monkey -p (\S+)/);
      const pkg = m ? m[1] : '';
      const found = state.packages.find((p) => p.pkg === pkg);
      if (!found) {
        return { stdout: '', stderr: 'No activities found to run, monkey aborted.\n', code: 1 };
      }
      state.currentPackage = pkg;
      state.currentActivity = '.MainActivity';
      return { stdout: `Events injected: 1\n`, stderr: '', code: 0 };
    }

    if (cmd.startsWith('input swipe ')) {
      if (state.currentPackage === 'com.android.settings' && state.settingsPage === 'display') {
        state.displayScrolled = true;
      }
      return { stdout: '', stderr: '', code: 0 };
    }

    if (cmd.startsWith('input tap ')) {
      return { stdout: '', stderr: '', code: 0 };
    }

    if (cmd.startsWith('input keyevent ')) {
      const kc = cmd.slice('input keyevent '.length).trim();
      if (kc === 'KEYCODE_HOME') {
        state.currentPackage = 'com.android.launcher3';
        state.currentActivity = '.Launcher';
      } else if (kc === 'KEYCODE_BACK') {
        if (state.currentPackage === 'com.android.settings' && state.settingsPage !== 'main') {
          state.settingsPage = 'main';
        } else {
          state.currentPackage = 'com.android.launcher3';
          state.currentActivity = '.Launcher';
        }
      } else if (kc === 'KEYCODE_ENTER') {
        state.submitted = true;
      }
      return { stdout: '', stderr: '', code: 0 };
    }

    if (cmd.startsWith('input text ')) {
      const raw = cmd.slice('input text '.length).trim();
      state.typedText = unquoteShellArg(raw).replace(/%s/g, ' ');
      return { stdout: '', stderr: '', code: 0 };
    }

    if (cmd.includes('uiautomator dump')) {
      return { stdout: renderUiXml(), stderr: '', code: 0 };
    }

    if (cmd === 'ime list -a -s') {
      return { stdout: `${DEFAULT_IME}\n${TURBO_IME}\n`, stderr: '', code: 0 };
    }

    if (cmd === 'settings get secure default_input_method') {
      return { stdout: `${state.settings.secure.default_input_method}\n`, stderr: '', code: 0 };
    }

    if (cmd.includes('> /data/local/tmp/turbo_prev_ime')) {
      state.prevImeFileExists = true;
      return { stdout: '', stderr: '', code: 0 };
    }

    if (cmd === 'rm -f /data/local/tmp/turbo_prev_ime') {
      state.prevImeFileExists = false;
      return { stdout: '', stderr: '', code: 0 };
    }

    if (cmd.startsWith('ime enable ')) {
      const ime = unquoteShellArg(cmd.slice('ime enable '.length));
      if (!state.imeEnabled.includes(ime)) state.imeEnabled.push(ime);
      return { stdout: `Input method ${ime}: enabled\n`, stderr: '', code: 0 };
    }

    if (cmd.startsWith('ime set ')) {
      const ime = unquoteShellArg(cmd.slice('ime set '.length));
      state.currentIme = ime;
      state.settings.secure.default_input_method = ime;
      return { stdout: `Input method ${ime} selected\n`, stderr: '', code: 0 };
    }

    if (cmd === 'dumpsys input_method') {
      if (state.injectImeError === 'dumpsys') {
        return { stdout: '', stderr: 'Error: dumpsys input_method failed', code: 1 };
      }
      return {
        stdout: `mCurId=${state.currentIme}\nmInputStarted=true\nmStartedInputConnection=RemoteInputConnection{bench}\n`,
        stderr: '',
        code: 0
      };
    }

    if (cmd.startsWith('am broadcast -p vn.trungthanh.turboandroid')) {
      if (state.injectImeError === 'broadcast') {
        return { stdout: '', stderr: 'Exception: IME broadcast rejected', code: 1 };
      }
      const b64Match = cmd.match(/--es b64 '([^']*)'/);
      if (b64Match) {
        state.typedText = Buffer.from(b64Match[1], 'base64').toString('utf8');
      }
      if (cmd.includes('--ez submit true')) {
        state.submitted = true;
      }
      return { stdout: 'Broadcasting: Intent { act=vn.trungthanh.turboandroid.IME_COMMIT }\nBroadcast completed: result=0\n', stderr: '', code: 0 };
    }

    if (cmd.startsWith('test -L ')) {
      return { stdout: '', stderr: '', code: 0 };
    }

    if (cmd.startsWith('realpath ')) {
      const m = cmd.match(/'([^']+)'/);
      const target = m ? m[1] : '';
      return { stdout: target ? `${target}\n` : '', stderr: '', code: target ? 0 : 1 };
    }

    if (cmd.startsWith('readlink ')) {
      return { stdout: '', stderr: '', code: 1 };
    }

    if (cmd.startsWith('cmd power set-mode ')) {
      const val = cmd.slice('cmd power set-mode '.length).trim();
      state.settings.global.low_power = val === '1' ? '1' : '0';
      return { stdout: '', stderr: '', code: 0 };
    }

    if (cmd.startsWith('cmd package list packages')) {
      const thirdPartyOnly = cmd.includes('-3');
      const list = state.packages.filter((p) => (thirdPartyOnly ? p.thirdParty : true));
      return { stdout: list.map((p) => `package:${p.pkg}`).join('\n') + '\n', stderr: '', code: 0 };
    }

    if (cmd.startsWith('settings get ')) {
      const parts = cmd.split(/\s+/);
      const ns = parts[2];
      const key = parts[3];
      const val = state.settings[ns]?.[key];
      return { stdout: val !== undefined ? `${val}\n` : 'null\n', stderr: '', code: 0 };
    }

    if (cmd.startsWith('settings put ')) {
      const m = cmd.match(/^settings put (system|secure|global) (\S+) ([\s\S]+)$/);
      if (m) {
        const [, ns, key, rawVal] = m;
        state.settings[ns] = state.settings[ns] || {};
        state.settings[ns][key] = unquoteShellArg(rawVal);
        return { stdout: '', stderr: '', code: 0 };
      }
    }

    if (cmd.startsWith('dumpsys package ')) {
      const pkg = cmd.slice('dumpsys package '.length).trim();
      const found = state.packages.find((p) => p.pkg === pkg);
      if (!found) return { stdout: `Unable to find package: ${pkg}\n`, stderr: '', code: 1 };
      return {
        stdout: `Package [${found.pkg}] (bench):\n  userId=${found.uid}\n  versionName=${found.versionName}\n  enabled=${found.enabled}\n`,
        stderr: '',
        code: 0
      };
    }

    if (cmd.startsWith('dumpsys battery')) {
      return {
        stdout: `Current Battery Service state:\n  AC powered: false\n  USB powered: true\n  status: 2\n  level: ${state.batteryLevel}\n  temperature: 315\n`,
        stderr: '',
        code: 0
      };
    }

    if (cmd === 'cat /proc/meminfo' || cmd.startsWith('dumpsys meminfo')) {
      return { stdout: 'MemTotal:       12288000 kB\nMemFree:         4200000 kB\nMemAvailable:    7100000 kB\n', stderr: '', code: 0 };
    }

    if (cmd.startsWith('df ')) {
      return { stdout: 'Filesystem      Size  Used Avail Use% Mounted on\n/data           110G   32G   78G  30% /data\n', stderr: '', code: 0 };
    }

    if (cmd === 'dumpsys thermalservice') {
      return { stdout: 'Thermal Status: 0\n', stderr: '', code: 0 };
    }

    if (cmd.startsWith('logcat ')) {
      return {
        stdout: '11-20 19:45:00.123  1000  1001 I TurboDaemon: Authorization: Bearer 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef OK\n',
        stderr: '',
        code: 0
      };
    }

    if (cmd.startsWith('dumpsys ')) {
      const svc = cmd.slice('dumpsys '.length).trim().split(/\s+/)[0];
      return { stdout: `DUMP OF SERVICE ${svc}:\n  ok=true\n`, stderr: '', code: 0 };
    }

    if (cmd.startsWith('head -c ') || cmd.startsWith('cat ')) {
      const m = cmd.match(/'([^']+)'/);
      const target = m ? m[1] : '';
      if (Object.hasOwn(state.files, target)) {
        const text = state.files[target];
        if (cmd.includes('| base64')) {
          return { stdout: Buffer.from(text, 'utf8').toString('base64') + '\n', stderr: '', code: 0 };
        }
        return { stdout: text, stderr: '', code: 0 };
      }
      return { stdout: '', stderr: `cat: ${target}: No such file or directory\n`, code: 1 };
    }

    if (cmd.startsWith('printf ') && cmd.includes('| base64 -d > ')) {
      const m = cmd.match(/^printf '%s' '([^']*)' \| base64 -d > '([^']+)'$/);
      if (m) {
        state.files[m[2]] = Buffer.from(m[1], 'base64').toString('utf8');
        return { stdout: '', stderr: '', code: 0 };
      }
    }

    if (cmd.startsWith('stat ')) {
      const m = cmd.match(/'([^']+)'/);
      const target = m ? m[1] : '';
      if (Object.hasOwn(state.files, target)) {
        return { stdout: `regular file|${Buffer.byteLength(state.files[target])}|644|0:0|1700000000\n`, stderr: '', code: 0 };
      }
      return { stdout: '', stderr: `stat: cannot stat '${target}': No such file or directory\n`, code: 1 };
    }

    if (cmd.startsWith('ls ')) {
      const m = cmd.match(/'([^']+)'/);
      const dir = m ? m[1] : '';
      const prefix = dir.endsWith('/') ? dir : `${dir}/`;
      const names = Object.keys(state.files)
        .filter((f) => f.startsWith(prefix))
        .map((f) => f.slice(prefix.length).split('/')[0]);
      return { stdout: [...new Set(names)].map((n) => `-rw-r--r-- 1 root root 100 ${n}`).join('\n') + '\n', stderr: '', code: 0 };
    }

    if (cmd.startsWith('screencap ')) {
      return { stdout: '', stderr: '', code: 0 };
    }

    return { stdout: '', stderr: '', code: 0 };
  }

  return {
    state,
    reset,
    hostShell,
    async readHostFile(hostPath) {
      if (Object.hasOwn(state.files, hostPath)) return state.files[hostPath];
      throw new Error(`ENOENT: ${hostPath}`);
    },
    async downscalePng() {
      return DUMMY_1X1_PNG;
    },
    async sleep() {
      // fast no-op in harness
    }
  };
}

export async function createAdbRunner(serial = DEFAULT_TABLET_SERIAL) {
  if (!serial || serial === FORBIDDEN_SERIAL) {
    throw new Error(`Refusing adb access: forbidden or missing device serial "${serial}"`);
  }
  const adbBin = process.env.ADB_PATH || 'D:\\dev\\sdk\\android\\platform-tools\\adb.exe';
  const { stdout } = await execFileAsync(adbBin, ['devices'], { timeout: 5000 });
  const lines = String(stdout).split(/\r?\n/).slice(1).map((l) => l.trim()).filter(Boolean);
  const found = lines.some((l) => l.startsWith(`${serial}\t`) && l.endsWith('\tdevice'));
  if (!found) {
    throw new Error(`Target tablet "${serial}" is not attached (available: ${lines.join('; ') || 'none'}).`);
  }

  return {
    async hostShell(cmd, { timeoutMs = 20000 } = {}) {
      try {
        const quoted = `'${String(cmd).replace(/'/g, `'\\''`)}'`;
        const { stdout: out, stderr: err } = await execFileAsync(
          adbBin,
          ['-s', serial, 'shell', 'su', '-c', quoted],
          { timeout: timeoutMs, maxBuffer: 8 * 1024 * 1024 }
        );
        return { stdout: String(out ?? ''), stderr: String(err ?? ''), code: 0 };
      } catch (err) {
        return {
          stdout: String(err.stdout ?? ''),
          stderr: String(err.stderr ?? err.message ?? ''),
          code: typeof err.code === 'number' ? err.code : 1
        };
      }
    },
    async sleep(ms) {
      await new Promise((r) => setTimeout(r, ms));
    }
  };
}
