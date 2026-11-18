# turbo-android: demo spec for the morning of 19/11 (PM: Claude)

Goal: the owner wakes up, opens the "Turbo Android" app on the tablet, types "Mở Cài đặt rồi vào mục Wi-Fi",
and watches Claude Code (running in the Debian chroot on the same tablet, on the owner's subscription) do it step by step,
with a floating STOP button and an Allow/Deny sheet for risky actions. Demo quality, but it must really run.

Facts checked on the device (19/11 00:2x):
- Tablet TB375FC, Android 16, arm64, screen 1840x2944. Root = KernelSU.
- Debian 13 chroot at `/data/local/linux-debian`: node 22.23.4, python3 3.13 with PIL 11.1, git, tmux.
  Claude Code 2.1.312 at `/usr/local/bin/claude`, logged in as user `thanh` (uid 10297, HOME /home/thanh).
- From inside the chroot AS ROOT, Android host tools work with
  `chroot /proc/1/root /system/bin/sh -c '<cmd>'`: `cmd package list packages`, `wm size`, `screencap -p <file>`,
  `uiautomator dump <file>`, `dumpsys window`, `input tap/swipe/text/keyevent`, `monkey -p <pkg> -c android.intent.category.LAUNCHER 1`.
  `/data/local/tmp` on the host is where files land (host path). The chroot sees the host fs at `/proc/1/root/...`.
- Claude Code flags available: `-p --input-format stream-json --output-format stream-json --verbose --include-partial-messages
  --mcp-config <file> --allowedTools ... --disallowedTools ... --permission-mode (acceptEdits|auto|bypassPermissions|manual|dontAsk|plan)
  --permission-prompts host|none --resume <session-id>`. With stream-json in and out, permission prompts go to the host over
  stdio (SDK control protocol: CLI writes `{"type":"control_request","request_id":...,"request":{"subtype":"can_use_tool","tool_name":...,"input":{...}}}`,
  host answers on stdin `{"type":"control_response","response":{"subtype":"success","request_id":...,"response":{"behavior":"allow","updatedInput":{...}}}}`
  or `{"behavior":"deny","message":"..."}`). The SDK passes `--permission-prompt-tool stdio` to enable this. Implement this path, and log any
  control_request subtype you do not handle.

## Layout (repo `D:\Project\1-dang-ban\turbo-android`)
```
daemon/turbo-android-d.mjs     Node 22, ZERO npm deps. Runs as root inside the chroot.
daemon/android-tools.mjs       Android host commands (via chroot /proc/1/root), used by the daemon.
daemon/screen.py               PIL helper: downscale a PNG to max side N, print PNG to stdout.
mcp/android-mcp.mjs            stdio MCP server (JSON-RPC 2.0 by hand, zero deps). Spawned by Claude Code as user thanh.
                               Every tool call is forwarded to the daemon over HTTP (the daemon is root and does the work).
scripts/install.sh             run on Android side via `su`: copy daemon/ mcp/ to <chroot>/opt/turbo-android, create token.
scripts/start.sh / stop.sh     run on Android side via `su`: start/stop the daemon inside the chroot (nohup, pid file, log).
app/                           Android app (Kotlin + Jetpack Compose).
test/                          node:test tests for the daemon pieces that run on Windows too (parsers, policy, event mapping).
```

## Daemon HTTP API (127.0.0.1:8765, every request needs header `Authorization: Bearer <token>`)
Token: 32 hex chars in `/etc/turbo-android/token` inside the chroot (mode 600), created by install.sh.
- `GET /api/health` -> `{"ok":true,"version":"0.1.0","agents":[{"id":"claude","name":"Claude Code","available":true,"version":"2.1.312"},{"id":"codex","available":false},{"id":"gemini","available":false},{"id":"opencode","available":false}]}` (availability = binary found on PATH for user thanh).
- `GET /api/sessions` -> list `{id,agent,title,cwd,state,createdAt}`; `POST /api/sessions` body `{"agent":"claude","cwd":"/home/thanh"}` -> `{id}`.
- `POST /api/sessions/:id/messages` body `{"text":"..."}` -> 202. Starts the agent process for this session if it is not running.
- `GET /api/sessions/:id/events?after=<seq>` -> Server-Sent Events, `data: <json>\n\n` per event, sends history after `seq` first, then live; heartbeat comment every 15 s.
- `POST /api/sessions/:id/stop` -> stops the current turn now (SIGINT, then SIGKILL after 3 s). Next message resumes with `--resume <claude session id>`.
- `GET /api/approvals` (pending) and `POST /api/approvals/:approvalId` body `{"decision":"allow"|"deny"}`.
- `GET /api/screen.png?max=720` -> current screen, downscaled (for the app's live thumbnail).
- Internal, used by the MCP server: `POST /internal/tool` body `{"name":"tap","args":{...}}` -> `{"content":[...MCP content...],"isError":false}`.

### Normalized events (same shape for every agent; the app only knows these)
`{"seq":12,"ts":"ISO","session":"id","type":T, ...}` with T one of:
- `user_text` {text}
- `assistant_text` {text, partial:bool}  (partial chunks when available, final full text at the end of a message)
- `tool_use` {toolUseId, tool, input, summary}  summary = one Vietnamese line, e.g. "Chạm (520, 880)", "Mở app com.android.settings", "Chạy lệnh: ls -la"
- `tool_result` {toolUseId, ok, text (first 500 chars), hasImage}
- `approval_request` {approvalId, tool, input, summary, risk:"medium"|"high"}
- `approval_resolved` {approvalId, decision, by:"user"|"policy"}
- `status` {state:"idle"|"running"|"stopping"|"error", detail}
- `result` {costUsd, durationMs, numTurns, inputTokens, outputTokens}
- `error` {message}
Keep events in memory and append to `/var/lib/turbo-android/sessions/<id>.jsonl`; reload on daemon start.

### Claude adapter
Spawn as uid/gid 10297 (`spawn(..., {uid, gid, env:{HOME:'/home/thanh', USER:'thanh', PATH:'/usr/local/bin:/usr/bin:/bin:/home/thanh/.local/bin', LANG:'C.UTF-8'}, cwd})`):
`claude -p --input-format stream-json --output-format stream-json --verbose --include-partial-messages --permission-prompt-tool stdio
 --mcp-config /opt/turbo-android/mcp.json --append-system-prompt "<short prompt below>" [--resume <id>]`
Each user message is one stdin line `{"type":"user","message":{"role":"user","content":[{"type":"text","text":"..."}]}}`.
Map stdout lines: `system/init` (store session_id), `stream_event` partial text deltas, `assistant` content blocks (text, tool_use),
`user` content tool_result, `result`, `control_request` can_use_tool -> policy (below). Unknown lines: keep raw in the jsonl, do not crash.
System prompt to append (Vietnamese owner): "Bạn đang chạy trên chính máy tính bảng Android của người dùng (có root). Dùng các công cụ mcp__android__* để nhìn và thao tác màn hình: gọi ui_tree trước, chỉ chụp screenshot khi cây giao diện không đủ. Trả lời ngắn bằng tiếng Việt."
`/opt/turbo-android/mcp.json`: `{"mcpServers":{"android":{"command":"node","args":["/opt/turbo-android/mcp/android-mcp.mjs"],"env":{"TURBO_ANDROID_URL":"http://127.0.0.1:8765","TURBO_ANDROID_TOKEN":"<token>"}}}}` (written by install.sh, mode 640 owner root group thanh).

### Approval policy "easy" (default)
Auto-allow (event approval_resolved by "policy" is NOT needed for these, just let them run): Read, Glob, Grep, LS, WebFetch, WebSearch, TodoWrite,
and mcp__android__ ui_tree, screenshot, current_app, list_apps, tap, swipe, type_text, key, open_app, wait.
Bash: auto-allow when the whole command matches a read-only prefix list (ls, cat, head, tail, pwd, echo, git status, git log, git diff, df, du, free, uname, whoami, date, find without -delete/-exec);
anything else -> ask. Edit/Write/NotebookEdit: allow inside the session cwd, ask outside. mcp__android__root_shell and mcp__android__settings_put: ALWAYS ask, risk high.
Ask = emit approval_request, wait for the app up to 10 minutes, then deny with "Người dùng không trả lời".
Hard deny (never asked): commands or args touching `/data/adb`, `service.d`, `lune`, `crosscontrol`, `setenforce`, `reboot`, `fastboot`, `dd if=`, `rm -rf /`;
open_app on packages whose name contains bank, vcb, vietcombank, techcombank, mbbank, bidv, vietinbank, momo, zalopay, vnpay, shopeepay, paypal.

## MCP tools (server name "android"; the daemon executes them via android-tools.mjs)
- `ui_tree` {} -> uiautomator dump, parsed into compact lines: `[n] Class "text" desc="..." id=res-id clickable (cx,cy)`, only nodes with text, desc or clickable; max 6000 chars; first line = current app package.
- `screenshot` {maxSide=1024} -> MCP image content (base64 PNG) downscaled by screen.py. Also emits nothing else.
- `tap` {x,y}; `swipe` {x1,y1,x2,y2,durationMs=300}; `key` {key: BACK|HOME|ENTER|RECENTS|VOLUME_UP|VOLUME_DOWN|POWER(ask)}
- `type_text` {text}: ASCII via `input text` (escape spaces as %s and shell-quote); non-ASCII (Vietnamese): return an error that says it is not supported yet.
- `open_app` {package}; `list_apps` {filter?, thirdPartyOnly=true}; `current_app` {}; `wait` {ms<=5000}
- `root_shell` {command} (always asks); `settings_put` {namespace: system|secure|global, key, value} (always asks).
Coordinates are physical screen pixels (1840x2944 in portrait). Every tool result text starts with what was done, e.g. "Đã chạm (520, 880)".

## App (package `vn.trungthanh.turboandroid`, name "Turbo Android")
Build setup: copy versions from `D:\Project\3-ca-nhan\GiuThongBao` (AGP 8.13.0, Kotlin 2.2.20, compose plugin 2.2.20, compileSdk/targetSdk 36, minSdk 26,
JDK 17, compose-bom 2025.05.00, activity-compose 1.10.1, core-ktx 1.15.0, Gradle wrapper 9.1.0). NO other dependencies: networking with
HttpURLConnection + org.json, SSE parsed by hand on a coroutine (kotlinx coroutines come with compose? if not, use a Thread). Debug signing is fine.
INTERNET permission; network_security_config allowing cleartext only for 127.0.0.1 and localhost.
Token: read from `filesDir/token` (the PM provisions it over USB); Settings screen can also paste it.
Screens (dark, calm, Mac-like: near-black background, one accent, rounded 14dp cards, Inter-like system font, no emoji icons in chrome):
1. Chat (main): top bar = agent picker chip (Claude Code active; Codex/Gemini/opencode shown greyed "chưa cài"), session title, connection dot.
   Left drawer or side panel on wide screens (tablet!) = session list + "Phiên mới". Message list: user bubbles right; assistant text left;
   each tool_use as a compact step row (icon by tool type, Vietnamese summary, spinner until its tool_result, tap to expand input/result).
   Bottom: text field + send. While state=running: big floating red STOP button (bottom-right, always visible above the keyboard).
   A small live screen thumbnail card (from /api/screen.png?max=480, refreshed after each tool_result) at the top right, tap to enlarge.
2. Approval sheet: modal bottom sheet when approval_request arrives: tool, Vietnamese summary, full command/input in monospace, risk tag,
   two big buttons "Cho phép" / "Từ chối". Pending approvals survive app restart (GET /api/approvals on resume).
3. Settings: daemon URL (default http://127.0.0.1:8765), token field, "Kiểm tra kết nối" (GET /api/health shows agent list + versions), approval level shown as "Dễ (chỉ hỏi việc nguy hiểm)".
Reconnect SSE with `after=<last seq>` when it drops; show "Mất kết nối, đang nối lại" banner.
Layout must work in portrait 1840x2944 (tablet, ~ 900dp wide) and landscape.

## Out of scope tonight
Codex/Gemini/opencode adapters (show as not installed), skills/plugins UI, boot autostart (no new service.d file: owner decides), release signing, CDP bridge.
