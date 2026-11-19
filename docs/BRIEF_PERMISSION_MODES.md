# Brief: permission modes like Claude Code (owner request 19/11/2026 11:4x)

Owner: "in Safety settings let me pick modes like Claude Code: ask, auto, bypass... right now even basic commands ask."
Today there are only approvalLevel "easy"/"strict" and daemon/agent-policy.mjs asks for every Bash command that is not a single
read-only prefix (any pipe, `&&`, `grep`, `rg`, `wc`, `npm test`, `node`, `python`... asks) and for every unknown tool.

## Modes (one global default in settings + an override per session, chosen from the chat header like Claude Code's mode menu)
| id | Label (vi) | Behaviour |
|---|---|---|
| `manual` | Hỏi từng bước | Only pure reads run alone (Read/Grep/Glob/LS, read-only shell). Every edit and every other command asks. |
| `accept-edits` | Tự sửa tệp | Edits inside the session cwd run alone; commands ask unless read-only. |
| `plan` | Lập kế hoạch | Agent explores and proposes a plan, no edits/commands with side effects (Claude `--permission-mode plan`, agy mode `plan`, Codex `-s read-only`/approval untrusted; OpenCode: deny edit+bash). |
| `auto` (new default) | Tự động | Edits inside cwd + safe commands run alone; ask only for risky actions (below). |
| `bypass` | Bỏ qua hỏi | Nothing asks, except the hard safety rules that stay on in every mode. |

Hard rules that stay on in EVERY mode (never bypassable): deny zones (banking/wallet/VNeID/KernelSU apps, password fields —
daemon/deny-zones.mjs), root/system destructive commands (`su`, `sudo`, `mount`, `reboot`, `rm -rf /`, writes outside /home/thanh
and /sdcard), the Codex exec policy `forbidden` rules.

### "Safe command" classifier for `auto` (daemon/agent-policy.mjs)
- Split on `&&`, `||`, `;`, `|` (respect quotes); every segment must be safe. `cd <path inside cwd>` is safe.
- Safe: read-only tools (ls, cat, head, tail, grep, rg, wc, find without -delete/-exec, tree, stat, file, which, pwd, echo, env,
  printenv, date, du, df, free, uname, whoami, ps, git status/log/diff/show/branch/remote -v/rev-parse/blame), builds/tests/linters
  (npm|pnpm|yarn run|test|lint|build|ci|install inside cwd, npx tsc/eslint/prettier --check/vitest/jest, node <file in cwd>,
  python/python3 <file in cwd> or -m pytest/pip list, pytest, go test/build/vet, cargo build/test/check, gradle/./gradlew tasks,
  make), git add/commit/stash/checkout -b/switch inside cwd, mkdir/touch/cp/mv with all paths inside cwd.
- Risky -> ask: rm/rmdir (except inside cwd/node_modules|dist|build), git push/reset --hard/clean/rebase/force, curl|wget piped to
  sh, package installs with -g, chmod/chown, kill/pkill, network uploads (curl -X POST/PUT, scp, rsync to remote), anything
  touching paths outside cwd, unknown binaries.
- Unknown non-shell tools: allow read-like tools (WebFetch/WebSearch/Task/TodoWrite) in auto, ask in manual.

## Per agent mapping (daemon/adapters/*)
- Claude: spawn with `--permission-mode` = default | acceptEdits | plan | default (auto handled by our policy via the
  permission prompt tool) | bypassPermissions; our policy still runs for android MCP tools and hard rules.
- Codex: approval_policy/sandbox per mode (manual: on-request + rules prompt more; auto: on-request with a larger allow list in
  codex.rules generated per mode; bypass: approval_policy=never; plan: sandbox read-only). Hard `forbidden` rules stay.
- agy: ACP `session/set_mode` (default | accept-edits | plan | auto); bypass = answer every session/request_permission with
  allow_once after the hard-rule check.
- OpenCode: permission config per mode (edit/bash allow|ask|deny) passed when the session is created.

## API
- `GET/PATCH /api/settings` gains `permissionMode` (default "auto"); keep accepting old approvalLevel (easy->auto, strict->manual).
- `PATCH /api/sessions/:id {permissionMode}` per-session override (null = follow default); applied on the next turn (Claude/Codex
  respawn args) or immediately (agy set_mode).
- Session objects expose `permissionMode`.

## App
- Settings hub > An toàn: radio cards for the 5 modes with one-line descriptions + the list of hard rules that always stay on.
- Chat header: a mode chip (icon + label) opening a menu like the screenshot (Manual / Edit automatically / Plan / Auto / Bypass,
  check mark on the current one); Shift+Tab cycles modes on a hardware keyboard. Bypass shows a red chip.

## Tests
Classifier table tests (at least 40 commands: safe, risky, chained, quoted), per-mode decisions, settings migration, per-session
override, adapter argument mapping per agent.
