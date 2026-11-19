# turbo-android v3: a small VS Code on the tablet (owner request 19/11/2026 ~09:00)

Owner's words (summarised): the settings-type pages in the outer left rail (Agent, MCP, Skill, Plugin, GitHub, Cài đặt) are rarely
touched, so tuck them away somewhere. Add what VS Code has for daily work: a file tree, source control, a terminal, usage of
Claude / Gemini / Codex / ..., and other everyday tasks that replace opening a laptop.

v2 (SPEC_V2.md) is done and committed (a6f8752). Keep every v2 feature working; this is a re-arrangement plus new daily tools.

## References
- CloudCLI server source (AGPL-3.0, read-only, do NOT copy code): `D:/dev/ref/cloudcli/server/modules/file-tree`, `git`, `cli`
  (its shell), `providers`, `system`. Learn the features and flows, write our own code.
- Current code: daemon/turbo-android-d.mjs, daemon/v2.mjs (+ jobs.mjs, user-files.mjs, mcp-registry.mjs), daemon/adapters/*.mjs,
  app/src/main/java/vn/trungthanh/turboandroid/*.kt. CODEBASE.md and agent.md describe the layout.
- Everything that touches the owner's files runs as user `thanh` (never as root): reuse the user-files.mjs pattern
  (separate unprivileged helper process) or spawnAsThanh. Paths are resolved with realpath and must stay readable by thanh.

## Navigation (app)
Outer rail, top to bottom (icons + short labels, all fit without truncation; "Trò chuyện" currently truncates to "Trò chuy…",
use "Chat" or shrink the font): **Chat**, **Tệp**, **Git**, **Terminal**, **Mức dùng**. Bottom of the rail: one gear **Cài đặt**.
Cài đặt opens a settings hub page with a left list (Agent, MCP, Skill, Plugin, GitHub, Giao diện, An toàn, Trình duyệt,
Thông báo, Kết nối, Giới thiệu) and the existing v2 screens on the right. Nothing from v2 is deleted, only moved.
The Chat sidebar (projects) stays as is. The selected project (folder) is shared by Chat, Tệp, Git and Terminal: switching
project in one switches it everywhere (state hoisted in MainActivity).

## 1. Tệp (Explorer + editor)
API
- `GET /api/files/tree?root=<project>&path=<dir>` -> `{path, entries:[{name,path,type:"dir"|"file"|"symlink",size,mtime,gitStatus?}]}`
  one level at a time (lazy), dirs first, hidden after normal, `node_modules`/`.git` shown but collapsed. Never follow a symlink
  out of the project root.
- `GET /api/files/content?path=` -> `{path, size, mtime, encoding:"utf8"|"binary", text?}`; text files up to 2 MB, else binary
  with size only. Images: `GET /api/files/raw?path=` streams bytes with the right content type (png/jpg/webp/gif/svg).
- `PUT /api/files/content {path, text, expectedMtime}` -> 409 if the file changed since it was read. `POST /api/files {path, type}`
  create file/dir, `POST /api/files/rename {from,to}`, `DELETE /api/files?path=` (move to `<project>/.turbo-trash/` or refuse
  outside the project; a real delete needs `permanent=true` and the app asks twice).
- `GET /api/files/search?root=&q=&mode=name|content` -> name match or `rg`-style content hits (cap 200), as thanh.
App
- Left: tree with expand/collapse, file icons by extension, git status letter/colour per file (M, A, D, U), long-press menu
  (Mới tệp, Mới thư mục, Đổi tên, Xoá, Sao chép đường dẫn, Mở trong Terminal, Hỏi agent về tệp này -> opens Chat with
  "@path" prefilled). Top: search (tên / nội dung).
- Right: tabs of open files; monospace editor with line numbers, simple syntax colouring for common languages (kt, js/ts, py, json,
  md, sh, css, html; keyword/string/comment is enough), Save (Ctrl+S on a keyboard), dirty dot on tab, conflict dialog on 409.
  Markdown has a Xem trước toggle. Images show as images. Binary shows size + "không mở được".

## 2. Git (Source control)
API (all as thanh, inside a project that is a git repo; `GET /api/git/repos?root=` finds repos up to depth 2)
- `GET /api/git/status?repo=` -> `{branch, upstream, ahead, behind, staged:[{path,status}], unstaged:[...], untracked:[...], conflicts:[...]}`
- `GET /api/git/diff?repo=&path=&staged=` -> unified diff text (cap 1 MB).
- `POST /api/git/stage {repo, paths}`, `POST /api/git/unstage`, `POST /api/git/discard {repo, paths}` (confirm in app).
- `POST /api/git/commit {repo, message}`; `GET /api/git/log?repo=&limit=50` -> `[{hash, subject, author, date, refs}]`;
  `GET /api/git/show?repo=&hash=` -> diff.
- `GET /api/git/branches?repo=`, `POST /api/git/checkout {repo, branch, create?}`.
- `POST /api/git/{fetch,pull,push}` -> a job (v2 jobs API) so output streams; push uses gh's credential helper if logged in.
App
- VS Code-style panel: branch + ahead/behind chip, sync button (fetch/pull/push menu), commit message box + Commit button,
  sections "Đã stage", "Thay đổi", "Chưa theo dõi", "Xung đột" with +/−/↶ per file and per section; tap a file = diff viewer
  (green/red lines, line numbers, side scroll). Tabs Lịch sử (log list -> commit diff) and Nhánh.
- Button "Viết message bằng agent" sends the staged diff to the current default agent in a new hidden session and fills the box
  (optional, can come last).

## 3. Terminal
API
- `POST /api/terminals {cwd, cols, rows}` -> `{id}`: spawns `bash -l` as thanh inside a pseudo-terminal. Node in the chroot has no
  node-pty; use util-linux `script -qfec "bash -l" /dev/null` (or python3 `pty` helper if script is missing) and set
  `TERM=xterm-256color`, `COLUMNS/LINES`. Max 4 terminals; idle 30 min -> killed.
- `GET /api/terminals/:id/stream` (SSE, base64 chunks with seq, resumable with `since`), `POST /api/terminals/:id/input {data}`
  (raw text incl. control chars), `POST /api/terminals/:id/resize {cols, rows}` (best effort: `stty` via the pty), `DELETE` kills.
- `GET /api/terminals` lists them. The terminal is the owner's own shell as thanh: no approval gate, but it never runs as root
  and it is logged to the audit log (start/stop only, not keystrokes).
App
- Tabs of terminals, a VT100-ish renderer good enough for bash, git, npm, htop-less tools: handle CR/LF, backspace, ANSI SGR colours
  (16 + 256), clear screen/line, cursor movement basics; scrollback 5,000 lines; monospace; pinch or +/− for font size.
- Extra key row above the soft keyboard: Esc, Tab, Ctrl (sticky), Alt, ↑ ↓ ← →, |, ~, /, -. Hardware keyboard works directly.
- "Mở Terminal ở đây" from Explorer and from a project row.

## 4. Mức dùng (usage)
Show, per agent, what can be read locally without sending any credential anywhere. Never read or display auth tokens; never call
undocumented web endpoints. Label every number with its source.
- Codex: the newest `~/.codex/sessions/**/rollout-*.jsonl` `token_count` events carry `rate_limits` (primary/secondary
  used_percent, window minutes, resets_at) and token totals. Check `docs/cli-help/codex-app-server.txt` for an app-server method
  that returns rate limits (e.g. `account/rateLimits/read`) and prefer it if present.
- Claude Code: sum `usage` (input/output/cache tokens) from `~/.claude/projects/**/*.jsonl` per day and per model for today / 7 days;
  plan limits are not exposed locally, say so ("Gói Max: giới hạn không đọc được từ máy, xem trên claude.ai").
- Gemini CLI: token stats from `~/.gemini/tmp/**` chat logs if present, else "chưa có dữ liệu".
- OpenCode: `opencode stats` output (or its session storage) for tokens and cost; free models show $0.
- turbo-android itself: turns, tokens and cost per agent from our own session jsonl (`/var/lib/turbo-android/sessions`).
- `GET /api/usage?range=today|7d|30d` -> `{generatedAt, agents:[{id, source, limits:[{label, usedPercent, resetsAt}], tokens:{input,output,cache}, costUsd?, byDay:[...], note}]}`,
  cached 60 s.
App: one card per agent with limit bars (used % + reset time in local time, "còn 2 giờ 13 phút"), token totals, a 7-day bar chart,
the source line in small text. Refresh button.

## 5. Other daily tasks (do these after 1–4 work)
- Command palette (Ctrl+K or a search icon in the top bar): jump to file, project, session, settings page, run "git pull", "mở terminal".
- Hệ thống mini panel inside Mức dùng: CPU, RAM, storage of `/data` and `/sdcard`, battery %, temperature, uptime (`/proc`,
  `dumpsys battery` via the existing Android tools). Read-only.
- Port preview: list listening TCP ports owned by thanh (`ss -ltnp`) with an "Mở" button that opens `http://127.0.0.1:<port>` in the
  default browser (useful for `npm run dev`).

## Tests and quality bar
- Node tests for every new route (temp dirs, fake git repos created in the test, fake pty), path-escape tests (`..`, symlinks,
  absolute paths outside the project), 409 conflict on save, terminal input/output round trip, usage parsers on fixture files.
- App compiles with the existing dependencies only (compose-bom 2025.05.00, material3, foundation, activity-compose, core-ktx).
- Vietnamese UI, same design system/theme from v2 (AppTheme.kt), dark by default, tablet landscape first.
