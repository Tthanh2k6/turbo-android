# turbo-android v2: "CloudCLI as a native APK" (owner request 19/11/2026 08:1x)

Owner's words (Vietnamese, summarised): no way to change the working folder to switch projects; cannot delete session history;
no pin, no session search; no pages for MCP servers, skills, plugins, GitHub login, enabling the browser, appearance;
add an agent management page like CloudCLI. "What I want is almost CloudCLI as an APK, which I can customise deeply later."
Also: organise sessions like Antigravity (see below).

## References
- CloudCLI 1.37.7 server source, extracted read-only at `D:/dev/ref/cloudcli/server/modules/*` (agent, auth, browser-use, cli,
  commands, file-tree, git, notifications, plugins, projects, providers, settings, system, worktrees...). It is **AGPL-3.0**:
  read it to learn features, data shapes and flows, but **do not copy code** into turbo-android. Write our own.
- Antigravity's sidebar (owner's screenshot): a "Projects" header with sort and "new project" icons; each project is a folder row
  (folder icon + folder name); under it the project's sessions, each one line: title + relative age on the right ("8h", "24h",
  "2d", "6d"), a dot for a running session; hover/long-press shows ⋮ and +; "See all (9)" when a project has more than 6 sessions.
  "New project" opens a folder picker: a path field at the top ("c:\Users\..."), an "↑ .." row, a list of sub-folders, an OK button.
- Current code: daemon/turbo-android-d.mjs (HTTP API), daemon/adapters/*.mjs, app/src/main/java/vn/trungthanh/turboandroid/*.kt.
- Real CLI help: docs/cli-help/*.txt; opencode's full OpenAPI: docs/cli-help/opencode-openapi.json.

## API contract (daemon; all routes need the app token; JSON)
Projects and sessions
- `GET /api/projects` -> `[{path, name, pinned, sessions:[{id,agent,title,state,pinned,createdAt,updatedAt,messageCount}]}]`.
  A project = any cwd used by a session, plus folders the owner added. Sessions newest `updatedAt` first, pinned first.
- `POST /api/projects {path}` add (path must exist and be a directory readable by user thanh); `DELETE /api/projects?path=` removes
  it from the list only (never deletes files); `PATCH /api/projects {path, pinned}`.
- `GET /api/fs/dirs?path=/home/thanh` -> `{path, parent, dirs:[{name,path}], roots:["/home/thanh","/sdcard","/"]}`; directories only,
  hidden dirs included but sorted after normal ones, listing done as user thanh's permissions (never reveal root-only dirs).
- `PATCH /api/sessions/:id {title?, pinned?}`; `DELETE /api/sessions/:id` stops it if running, deletes its jsonl and the vendor session
  reference (do not delete the CLI's own history files); `GET /api/sessions?query=` searches title and user/assistant text.
- Sessions get `updatedAt` and an automatic title = first user message (first 60 chars) when the title is still "Phiên mới".
Agents (like CloudCLI's providers page)
- `GET /api/agents` -> per agent: `{id,name,installed,version,loggedIn,authKind:"subscription"|"free"|"none",models:[...],defaultModel}`.
  Models: from each CLI when cheap (opencode `models`, codex/gemini known list or config); cache 10 min.
- `POST /api/agents/:id/install` / `update` (npm -g as root, package names: @anthropic-ai/claude-code, @openai/codex, @google/gemini-cli,
  opencode-ai) -> a job. `PATCH /api/agents/:id {defaultModel}`. Sessions accept `{agent, cwd, model}` on create; adapters pass the model.
- Login jobs: `POST /api/agents/:id/login` -> job. Runs the CLI's own login as user thanh with no browser on the device side:
  codex (`codex login` device flow if available, check docs/cli-help/codex-login.txt), gemini (`NO_BROWSER=true gemini` and the
  Google login choice; it prints a URL and waits for a code), opencode (`opencode auth login`), claude (`claude setup-token` or `/login`
  equivalent; it is already logged in, so low priority). The job captures every URL and short code it prints.
- Jobs: `GET /api/jobs/:id` -> `{id,kind,state:"running"|"done"|"error",lines:[...last 200],urls:[...],codes:[...]}`,
  `POST /api/jobs/:id/input {text}` writes a line to the job's stdin (for pasting an auth code), `DELETE /api/jobs/:id` kills it.
  Jobs run through a pseudo-terminal if the CLI refuses to run without a TTY (use `script -qfc` from util-linux if needed).
GitHub
- `GET /api/github` -> `{ghInstalled, loggedIn, user, gitName, gitEmail}` (gh auth status, git config --global).
- `POST /api/github/login` -> job running `gh auth login --hostname github.com --git-protocol https --web` (device code shown in the
  job's codes/urls); `POST /api/github/logout`; `PATCH /api/github {gitName, gitEmail}`.
MCP servers (one registry for all agents, like CloudCLI's MCP page)
- Registry file `/home/thanh/.turbo-android/mcp.json` (owned by thanh): `{servers:{name:{command,args,env,url,enabled,agents:["claude","codex","gemini","opencode"]}}}`.
- `GET /api/mcp` -> registry servers + read-only "found in <agent> config" entries; `POST /api/mcp` add, `PATCH /api/mcp/:name`,
  `DELETE /api/mcp/:name`, `POST /api/mcp/:name/test` (start it, call tools/list, return tool names or the error, stop it).
- Adapters merge enabled registry servers for their agent at spawn time (Claude: extra `--mcp-config` file; Codex: `-c mcp_servers.*`;
  Gemini: its settings mechanism per docs/cli-help/gemini.txt; opencode: config for the serve process). The built-in `android` server
  is always on and cannot be deleted.
Skills and plugins
- `GET /api/skills` -> skills found in `/home/thanh/.claude/skills/*/SKILL.md`, `/home/thanh/.codex/skills`, `/home/thanh/.turbo-android/skills`:
  `{name, description (from SKILL.md front matter), agent, path, enabled}`. `PATCH /api/skills {path, enabled}` (disable = rename the
  folder with a `.disabled` suffix), `POST /api/skills/install {gitUrl}` (git clone as thanh into ~/.claude/skills/<repo>) -> job,
  `DELETE /api/skills?path=` (only inside those skill roots).
- `GET /api/plugins` -> Claude Code plugins and marketplaces via `claude plugin` subcommands (check `claude plugin --help` on the device),
  Codex plugins via `codex plugin`; install/enable/disable/uninstall routes that wrap those commands -> jobs.
Settings
- `GET/PATCH /api/settings` -> `{approvalLevel:"easy"|"strict", browserEnabled:false, defaultAgent, defaultCwd, notifyOnDone:true}`,
  stored in `/var/lib/turbo-android/settings.json` (root). `browserEnabled` is only a stored flag today: the Chrome/Brave CDP bridge is
  a later task; the settings page must say "sắp có" (coming) honestly.

## App (Kotlin + Compose, same design system, Vietnamese UI)
- Navigation: left rail on the tablet (icons + labels): Trò chuyện, Agent, MCP, Skill, Plugin, GitHub, Cài đặt. Chat stays the home.
- Chat sidebar = Antigravity style (see References): header "Dự án" with search icon, sort (recent / name) and "+ dự án" (folder picker);
  "Đã ghim" section first; per project: folder row (tap = collapse/expand, ⋮ = ghim / bỏ khỏi danh sách / phiên mới ở đây),
  sessions with title + relative age + running dot + agent colour dot; long-press or ⋮ on a session = Đổi tên / Ghim / Xoá (confirm dialog);
  "Xem tất cả (N)". Search box filters titles live and searches content on Enter (GET /api/sessions?query=).
- New session: choose project folder (defaults to the selected project) + agent + model (from /api/agents).
- Folder picker dialog: path text field (editable), "↑ ..", folder list, roots chips (/home/thanh, /sdcard), OK.
- Agent page: one card per agent: version, login state, auth kind, default model picker, buttons Cài / Cập nhật / Đăng nhập.
  Đăng nhập opens a job sheet: live output lines, any URL as a big "Mở trình duyệt" button + copy, any code in large monospace + copy,
  and a text field "Dán mã" that posts to the job's stdin.
- MCP page: list (name, agents chips, enabled switch, "Thử" button showing the tools or the error), add/edit form (command, args one per line,
  env key=value lines, or URL; which agents), delete with confirm; built-in android server shown locked.
- Skill page and Plugin page: lists with enable switches, install from URL, delete with confirm, job sheet for long actions.
- GitHub page: status card (user, git name/email editable), Đăng nhập (job sheet with device code), Đăng xuất.
- Cài đặt: Giao diện (theme Tối / Sáng / Theo hệ thống, accent colour 6 swatches, font scale 90–130%, compact density) stored in app
  preferences and applied app-wide; An toàn (approval level); Trình duyệt (switch + "sắp có" note); Thông báo; Kết nối (daemon URL, token);
  Giới thiệu (versions).
