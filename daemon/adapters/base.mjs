import { spawn } from 'node:child_process';
import fsSync from 'node:fs';
import path from 'node:path';
export const DAEMON_VERSION = '0.1.0';
export const DEFAULT_PORT = 8765;
export const DEFAULT_HOST = '127.0.0.1';
export const DEFAULT_TOKEN_PATH = '/etc/turbo-android/token';
export const DEFAULT_SESSIONS_DIR = '/var/lib/turbo-android/sessions';
export const DEFAULT_MCP_CONFIG_PATH = '/opt/turbo-android/mcp.json';
export const THANH_UID = 10297;
export const THANH_GID = 10297;
export const THANH_HOME = '/home/thanh';
export const THANH_PATH = '/usr/local/bin:/usr/bin:/bin:/home/thanh/.local/bin';
export const APPROVAL_TIMEOUT_MS = 10 * 60 * 1000; // 10 minutes

export const SYSTEM_PROMPT_APPEND =
  'Bạn đang chạy trên chính máy tính bảng Android của người dùng (có root). Dùng các công cụ mcp__android__* để nhìn và thao tác màn hình: gọi ui_tree trước, chỉ chụp screenshot khi cây giao diện không đủ. Mở trang Cài đặt bằng open_settings, mở app bằng open_app; chỉ dùng root_shell khi không công cụ nào làm được (root_shell luôn phải chờ người dùng duyệt). Trả lời ngắn bằng tiếng Việt.';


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


// MCP credentials are bound to one session: the daemon derives them per session id, so an MCP
// process cannot act for another session by changing X-Turbo-Session. A plain ctx.mcpToken is
// only a fallback for adapter unit tests that build their own context.
export function sessionMcpToken(ctx, session) {
 if (typeof ctx?.mcpTokenFor === 'function' && session?.id) return ctx.mcpTokenFor(session.id);
 return ctx?.mcpToken || '';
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

export function normalizeTodoStatus(raw) {
 const s = String(raw ?? '').trim().toLowerCase().replace(/[\s-]+/g, '_');
 if (s === 'in_progress' || s === 'inprogress' || s === 'active' || s === 'running') {
  return 'in_progress';
 }
 if (s === 'done' || s === 'completed' || s === 'complete' || s === 'finished' || s === 'cancelled' || s === 'canceled') {
  return 'done';
 }
 return 'pending';
}

export function normalizeTodoItems(rawItems) {
 if (!Array.isArray(rawItems)) return null;
 const items = [];
 for (const entry of rawItems) {
  if (typeof entry === 'string') {
   const text = entry.trim();
   if (text) items.push({ text, status: 'pending' });
   continue;
  }
  if (!entry || typeof entry !== 'object') continue;
  const rawText = [entry.content, entry.text, entry.step, entry.title, entry.activeForm]
   .find((v) => typeof v === 'string' && v.trim());
  if (!rawText) continue;
  items.push({
   text: rawText.trim(),
   status: normalizeTodoStatus(entry.status)
  });
 }
 return items;
}

export function emitTodosIfChanged(session, rawItems, emitFn) {
 const items = normalizeTodoItems(rawItems);
 if (!items || !session || typeof emitFn !== 'function') return false;
 const sig = JSON.stringify(items);
 const prevSig = session._lastTodosSig ?? '[]';
 if (sig === prevSig) return false;
 session._lastTodosSig = sig;
 emitFn(session, { type: 'todos', items });
 return true;
}
