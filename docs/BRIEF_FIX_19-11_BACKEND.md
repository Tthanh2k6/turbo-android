# Brief: backend fixes and bug review (owner report 19/11/2026 21:0x)

Repo: `D:\Project\1-dang-ban\turbo-android`, daemon in `daemon/`, tests in `test/`, run with `node --test --test-timeout=60000 test/*.test.mjs` (baseline 105 tests, 104 pass, 1 skip). Only touch `daemon/`, `scripts/`, `test/` and `docs/`. Do not touch `app/`. Do not push. Commit locally when tests pass.

## 1. Auto mode asks far too often (owner: "set auto/bypass but many commands still need approval, not like VS Code")
Data from the tablet: in one Claude session in `auto` mode, 74 of 108 tool uses were Bash approval requests and the owner approved 73. Almost every one was a compound command that `isSafeBashCommand` rejects. Their shapes:
- `cd <dir>; <cmd> 2>&1 | head`, `cd <dir> && <cmd> 2>/dev/null | tail`
- `python3 - <<'EOF' ... EOF` heredocs, `$(...)` substitutions, `for ... do ... done`
- `grep ... | ...`, `ls ... 2>/dev/null`, `du -sh ... 2>&1 | sort`, `df -h`, `find ... 2>/dev/null | ...`
- project CLIs such as `~/.local/bin/eas ...`, `env X=1 cmd`, `D=$(mktemp -d) && ...`

Change the `auto` mode for Bash to match Claude Code's auto mode in VS Code: **allow by default and ask only for risky actions**. In `auto`, ask (risk high) only when a segment does one of these:
- deletes or overwrites outside the session cwd, `/tmp` and the user's home cache dirs (`rm -rf`, `find -delete`, `> file` redirects to paths outside cwd/tmp);
- git actions that leave the machine or rewrite history: `git push` (any), `git reset --hard`, `git clean -fd`, `git checkout -- .`, `git branch -D`, force flags;
- publishing or deploying: `npm publish`, `pnpm/yarn publish`, `eas update`, `eas submit`, `eas build` with `--auto-submit`, `vercel --prod`, `firebase deploy`, `gh release create`, `gh pr merge`, `docker push`;
- network uploads or remote shells: `curl`/`wget` with `-X POST|PUT|DELETE`, `-d`, `-F`, `-T`, `--data*`, `--upload-file`; `scp`, `rsync` to a remote host, `ssh`;
- piping a download into a shell (`curl ... | sh|bash|python`);
- installing system or global packages (`apt`, `pip install` outside a venv with `--break-system-packages`, `npm i -g`);
- killing processes by name or signalling PID 1 (`pkill`, `killall`, `kill -9 -1`);
- database destruction (`DROP`, `TRUNCATE`, `DELETE FROM` without `WHERE` in `psql`/`mysql`/`sqlite3` commands);
- anything already caught by the hard-deny rules stays `deny` in every mode.

Everything else in `auto` is `allow`: `cd`, pipes, `2>&1`, `2>/dev/null`, heredocs to interpreters, `$(...)`, loops, local builds, tests, linters, project CLIs that only read or build. Keep `manual` and `accept-edits` as they are. `bypass` must never ask except hard-deny.

Write the parser defensively: when a command cannot be parsed, fall back to the old safe check (ask), never to allow.

## 2. MCP tool names with single underscores are not recognised
agy reports Android MCP tools as `mcp_android_open_settings`, `mcp_android_ui_tree` (single underscores), so `evaluatePolicy` treats them as unknown tools and asks even for read-only ones. Normalise `mcp_android_<name>`, `mcp__android__<name>` and `android.<name>`/`android/<name>` to the same Android tool name before every check. Also make sure other read-like built-in tools (`ToolSearch`, `Skill`, `TaskOutput`, `BashOutput`, `KillShell`/`KillBash` of own shells, `Monitor`, `ExitPlanMode`, `AskUserQuestion`, `ListMcpResourcesTool`, `ReadMcpResourceTool`) are allowed outside `manual`, and that MCP tools from other servers (playwright, chrome-devtools, turbo-browser…) follow the mode: allowed in `auto` unless their name says they submit, send, publish, delete, pay or upload (then ask), always allowed in `bypass`.

## 3. Mode changes must take effect in running sessions
Check that switching the global mode or a session override mid-session is honoured on the next tool call for all four adapters (claude, codex, agy, opencode). For codex, whose approval policy is fixed at spawn, auto-approve on the daemon side when the current effective mode would allow. Add the effective mode to every `approval_request` event (`mode` field) so the app can show why it asked.

## 4. Orphan terminal workers
After `scripts/stop.sh` + `start.sh`, terminal workers (`v3-worker.mjs --terminal`) and their `bash -l` stay alive with parent 1. Make daemon shutdown (SIGTERM) stop every terminal worker, and make start-up kill stale `v3-worker.mjs --terminal` processes owned by user thanh before it serves. Also make `GET /api/terminals` return only running terminals by default (`?all=1` for exited ones) so the app stops showing dead tabs.

## 5. Review the daemon for other bugs
Read `daemon/*.mjs` and `daemon/adapters/*.mjs` looking for real defects: crashes on bad input, leaks (timers, subscribers, child processes), race conditions on session files, wrong HTTP codes, missing auth checks, path traversal, unbounded memory. Fix the ones you are confident about with a test each. List everything (fixed or not) in `docs/REVIEW_DAEMON_19-11.md`: file:line, what goes wrong, how to reproduce, status.

## Tests
Add tests for: the auto-mode classifier (a table of at least 40 commands from the shapes above → allow/ask), single-underscore MCP names, mode change mid-session, `approval_request.mode`, terminal list filter, shutdown killing workers (fake spawn). Full suite must pass.
