# turbo-android v4: daily-driver polish (owner: "còn update được thêm gì không, làm luôn", 19/11/2026 10:0x)

v3 is committed (0405c1f, 3df85d1). Keep everything working. Same rules as before: everything that touches the owner's files or
runs a CLI runs as user `thanh`; never root. CloudCLI (D:/dev/ref/cloudcli, AGPL) is reference only, no copied code.
Read SPEC_V2.md, SPEC_V3.md, docs/V3_API.md, CODEBASE.md, agent.md first.

## 1. Chat renders Markdown (app)
Assistant messages: headings, bold/italic, inline code, bullet/numbered lists, block quotes, links (open in browser), tables
(simple grid, horizontal scroll), fenced code blocks with language label, syntax colours (reuse the Explorer highlighter),
a Copy button and horizontal scroll. Streaming partial text must render without flicker (re-parse is fine, keep it cheap).
Long-press a message: Sao chép, Chọn văn bản. Last user message: Sửa & gửi lại, Gửi lại.

## 2. Attachments (backend + app)
- `POST /api/sessions/:id/attachments {name, mime, dataBase64}` (max 20 MB) -> saves as thanh into
  `<session cwd>/.turbo-uploads/<yyyymmdd-hhmmss>-<safe name>` and returns `{path, name, mime, size}`.
- `POST /api/sessions/:id/messages {text, attachments:[path]}`: Claude adapter sends images (png/jpg/webp/gif <= 5 MB) as
  stream-json image content blocks and other files as `@<path>` lines; Codex/Gemini/OpenCode get the paths in the text
  (Codex app-server: check docs/cli-help/codex-app-server.txt or `codex app-server generate-json-schema` for a local image input
  type and use it if it exists).
- App: paperclip button in the composer -> Android picker (images, any file) and a camera shortcut; chips above the input with
  thumbnail/name and an x; sent messages show the thumbnails.

## 3. Composer helpers (backend + app)
- `@` opens a file picker popup fed by `GET /api/files/search?root=<cwd>&q=&mode=name` (debounced); choosing inserts `@path`.
- `/` opens a command menu: `GET /api/commands?agent=&cwd=` -> built-ins we support (/clear = new session, /model, /compact for
  Claude, /status) plus custom commands found in `~/.claude/commands/*.md`, `<cwd>/.claude/commands/*.md` (name + description
  from front matter), read as thanh. Choosing a custom command inserts it as text (the CLI expands it).

## 4. Notifications (backend + app)
- `GET /api/events` (SSE, all sessions): `{type:"session_state", id, state, title}`, `{type:"approval", id, sessionId, summary}`,
  `{type:"turn_done", sessionId, title, costUsd, durationMs}`, `{type:"error", sessionId, message}`; resumable with `since`.
- App keeps this stream while AgentRunService runs (and while the app is open). Android notifications (channel "Agent"):
  "Cần duyệt: <summary>" with Cho phép / Từ chối actions (call the existing approval API), "Xong: <title> (12 s)",
  "Lỗi: ...". Tap opens that session. Respect the settings flag notifyOnDone; never notify for the session on screen.
  Android 13+ POST_NOTIFICATIONS runtime permission request on first use.

## 5. Live Codex limits (backend)
Codex limits today come from the last rollout log on the tablet. Find how the Codex app-server reports rate limits (look for
notifications such as `account/rateLimits/updated` or a read method in the JSON schema from `codex app-server
generate-json-schema --out <dir>` run on this laptop's codex.exe, read-only) and capture them in the Codex adapter the same way the
Claude adapter now saves `rate_limit_event` (see daemon/v3.mjs claude-limits.json and v3-usage.mjs claudeLimitsFrom). Usage shows
the newest of log snapshot vs live snapshot with its time. If a read method exists, add `POST /api/usage/codex/refresh`.

## 6. GitHub in the Git screen (backend + app)
- `GET /api/github/prs?root=&repo=` -> `gh pr list --json number,title,headRefName,state,isDraft,url,updatedAt,statusCheckRollup`
  run as thanh in the repo; `GET /api/github/pr?root=&repo=&number=` -> body, reviews, comments, checks, files.
- `POST /api/github/pr {root, repo, title, body, base, draft}` -> job `gh pr create`; `POST /api/github/pr/checkout {number}`.
- App: Git screen tab "Pull request": list with check status dots, open a PR (description, checks, review comments), create PR
  from the current branch (prefill title from last commit), "Mở trên GitHub".

## Quality bar
Node tests for every route and the adapter changes (fake CLIs, temp repos), path confinement tests for uploads (no `..`,
no symlink escape, size cap), no new npm/Gradle dependencies, Vietnamese UI text, app compiles with existing deps.
