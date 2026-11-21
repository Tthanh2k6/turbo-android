import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import fs from 'node:fs/promises';
import path from 'node:path';
import { describe, it } from 'node:test';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';

const execFileAsync = promisify(execFile);
const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, '..');
const SCRIPTS_DIR = path.join(ROOT, 'scripts');

const SHELL_SCRIPTS = [
  'install.sh',
  'start.sh',
  'stop.sh',
  'watchdog.sh',
  'disable-cloudcli.sh',
  '90-turbo-android.service.sh'
];

describe('operational shell scripts (watchdog, start/stop, disable-cloudcli)', () => {
  it('all shell scripts use LF line endings and start with /system/bin/sh', async () => {
    for (const name of SHELL_SCRIPTS) {
      const content = await fs.readFile(path.join(SCRIPTS_DIR, name), 'utf8');
      assert.equal(content.includes('\r\n'), false, `${name} must use LF line endings`);
      assert.ok(content.startsWith('#!/system/bin/sh\n'), `${name} must start with #!/system/bin/sh`);
    }
  });

  it('watchdog.sh implements oom_score_adj, log rotation, IME recovery, backoff, and stop.flag exit', async () => {
    const wd = await fs.readFile(path.join(SCRIPTS_DIR, 'watchdog.sh'), 'utf8');
    assert.match(wd, /oom_score_adj/);
    assert.match(wd, /-500/);
    assert.match(wd, /-300/);
    assert.match(wd, /5242880/);
    assert.match(wd, /turbo_prev_ime/);
    assert.match(wd, /stop\.flag/);
    assert.match(wd, /BACKOFF=2/);
    assert.match(wd, /CRASH_COUNT.*-gt 10/);
    assert.doesNotMatch(wd, /\/data\/adb\/service\.d|lune|crosscontrol/i);
  });

  it('start.sh and stop.sh coordinate via watchdog.sh and stop.flag without touching host modules', async () => {
    const start = await fs.readFile(path.join(SCRIPTS_DIR, 'start.sh'), 'utf8');
    const stop = await fs.readFile(path.join(SCRIPTS_DIR, 'stop.sh'), 'utf8');
    const install = await fs.readFile(path.join(SCRIPTS_DIR, 'install.sh'), 'utf8');

    assert.match(start, /watchdog\.sh/);
    assert.match(start, /rm -f "\$STOP_FLAG"/);
    assert.match(stop, /stop\.flag/);
    assert.match(stop, /watchdog\.pid/);
    assert.match(stop, /daemon\.pid/);
    assert.match(install, /watchdog\.sh/);
    assert.match(install, /disable-cloudcli\.sh/);
    assert.doesNotMatch(install, /\/data\/adb\/service\.d/);
    assert.doesNotMatch(start, /\/data\/adb\/service\.d|lune|crosscontrol/i);
    assert.doesNotMatch(stop, /\/data\/adb\/service\.d|lune|crosscontrol/i);
  });

  it('disable-cloudcli.sh requires --confirm and refuses unknown arguments', async () => {
    const dc = await fs.readFile(path.join(SCRIPTS_DIR, 'disable-cloudcli.sh'), 'utf8');
    assert.match(dc, /--confirm/);
    assert.match(dc, /Dry-run only/);
    assert.doesNotMatch(dc, /\/data\/adb\/service\.d|lunectl|xiaoxin-uinput/i);
  });

  it('all shell scripts pass bash -n syntax check when bash is available', async (t) => {
    const candidates = [
      'C:\\Program Files\\Git\\bin\\bash.exe',
      'bash'
    ];
    let bashBin = null;
    for (const c of candidates) {
      try {
        await execFileAsync(c, ['--version'], { timeout: 3000 });
        bashBin = c;
        break;
      } catch {
        // try next
      }
    }
    if (!bashBin) {
      t.skip('bash not available on host');
      return;
    }
    for (const name of SHELL_SCRIPTS) {
      await execFileAsync(bashBin, ['-n', path.join(SCRIPTS_DIR, name)], { timeout: 5000 });
    }
  });
});
