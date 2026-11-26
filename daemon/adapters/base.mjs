import { spawn } from 'node:child_process';
import fsSync from 'node:fs';
import path from 'node:path';
export const DAEMON_VERSION = '0.1.0';
export const DEFAULT_PORT = 8765;
export const DEFAULT_HOST = '127.0.0.1';
export const DEFAULT_TOKEN_PATH = '/etc/turbo-android/token';
export const DEFAULT_SESSIONS_DIR = '/var/lib/turbo-android/sessions';
export const DEFAULT_MCP_CONFIG_PATH = '/opt/turbo-android/mcp.json';
export const THANH_UID = Number(process.env.TURBO_ANDROID_UID) || 10297;
export const THANH_GID = Number(process.env.TURBO_ANDROID_GID) || THANH_UID;
export const THANH_HOME = process.env.TURBO_ANDROID_HOME || '/home/thanh';
export const THANH_PATH = process.env.TURBO_ANDROID_PATH || `/usr/local/bin:/usr/bin:/bin:${THANH_HOME}/.local/bin`;
export const APPROVAL_TIMEOUT_MS = 10 * 60 * 1000; // 10 minutes

export const SYSTEM_PROMPT_APPEND =
  'Bạn đang chạy trên chính máy tính bảng Android của người dùng (có root). Dùng các công cụ mcp__android__* để nhìn và thao tác màn hình: gọi ui_tree trước, chỉ chụp screenshot khi cây giao diện không đủ. Mở trang Cài đặt bằng open_settings, mở app bằng open_app; dùng các công cụ chuyên biệt (settings_get, settings_put, app_manage, root_file, system_diagnostics, power_saver) trước khi nghĩ tới root_shell (root_shell luôn phải chờ người dùng duyệt). Khi có công cụ mcp__turbo-browser__*, ưu tiên dùng nó để đọc hoặc điền biểu mẫu trên trình duyệt. Trả lời ngắn bằng tiếng Việt.';


export function findBinaryInPath(binName, searchPath = THANH_PATH) {
  const dirs = searchPath.split(':').filter(Boolean);
  for (const dir of dirs) {
    const full = path.join(dir, binName);
    try {
      fsSync.accessSync(full, fsSync.constants.X_OK);
      return full;
    } catch {
      // continue
    }
  }
  return null;
}


export function spawnAsThanh(bin, args, session, token, spawnImpl = spawn, extraEnv = {}) {
 const opts = { cwd: fsSync.existsSync(session.cwd) ? session.cwd : process.cwd(),
 env: {TMPDIR:'/tmp',TERM:'xterm-256color',HOME:THANH_HOME,USER:'thanh',LOGNAME:'thanh',PATH:THANH_PATH,LANG:'C.UTF-8',...extraEnv,TURBO_ANDROID_TOKEN:token,TURBO_SESSION_ID:session.id}, stdio:['pipe','pipe','pipe'] };
 if (typeof process.getuid === 'function' && process.getuid() === 0) {
  // detached: own process group, so STOP can signal runuser AND the CLI under it (runuser does not forward SIGINT).
  if (fsSync.existsSync('/usr/sbin/runuser')) return spawnImpl('/usr/sbin/runuser',['-u','thanh','--',bin,...args],{...opts,detached:true});
  // uid/gid alone retain root's supplementary groups. Fail closed if the
  // privilege-dropping utility provisioned by the Debian installation is absent.
  throw new Error('runuser is required to run agent processes as thanh');
 }
 return spawnImpl(bin,args,{...opts,detached:process.platform !== 'win32'});
}
// Signal the whole process group when the child leads one (spawned detached); fall back to the child itself.
function signalTree(proc, sig) {
 if (process.platform !== 'win32' && proc.pid) { try { process.kill(-proc.pid, sig); return; } catch {} }
 try { proc.kill(sig); } catch {}
}
export function stopProcess(session) {
 const proc=session.proc; if (!proc || proc.exitCode !== null) return;
 signalTree(proc, 'SIGINT');
 clearTimeout(session.stopTimer);
 if (proc.exitCode === null) {
 session.stopTimer=setTimeout(()=>{ if(proc.exitCode===null) signalTree(proc, 'SIGKILL'); },3000);
 session.stopTimer.unref?.();
 }
}
