# Brief: turbo-android Việc 1.3, agent adapters + Codex adapter (night 19-11)

Read THIET_KE.md section 2 and section 9 "Việc 1.3", SPEC_DEMO.md (normalized events), and the current daemon code.
Real help output of the CLIs installed in the tablet's chroot (19/11 03:4x) is in docs/cli-help/*.txt:
codex-cli 0.170.0 (`codex exec --json`, `codex app-server`), gemini 0.68.0, opencode 1.19.6. Use THESE, not memory.
Codex is installed but NOT logged in on the tablet yet (no ~/.codex/auth.json); the owner logs in during the day.

## Do
1. Move the Claude Code process handling out of daemon/turbo-android-d.mjs into daemon/adapters/claude.mjs behind a small
   adapter interface (start/send/stop/resume, emits normalized events, answers approvals). No behaviour change for Claude:
   the existing tests in test/backend.test.mjs, test/security.test.mjs, test/type-text-unicode.test.mjs must stay green unchanged.
2. daemon/adapters/codex.mjs:
   - Prefer `codex app-server` (JSON-RPC over stdio) because it supports approval requests; map its command/file-change approval
     requests to our approval_request events and the user's decision back. Map agent messages, tool/command runs, and turn
     completion to assistant_text / tool_use / tool_result / result. Store the Codex thread/session id for resume.
     You can inspect the protocol on this Windows machine with the local codex binary (`codex app-server --help`, and the
     app-server schema if it can print one); the tablet's version is 0.170.0, this machine has 0.169.
   - Fallback when app-server is unavailable: `codex exec --json --sandbox workspace-write` (no interactive approvals; say so in a status event).
   - Run as user thanh with the same clean env + runuser approach the Claude adapter uses (TMPDIR=/tmp, HOME=/home/thanh, groups kept).
   - Attach our Android MCP server to Codex through `-c mcp_servers.android.command=...`/`args`/`env` overrides (token via env, same
     restrictions as for Claude: the MCP token only works on /internal/tool) and add the same Vietnamese system hint.
   - /api/health: codex `available` = binary found; add `loggedIn` = ~/.codex/auth.json exists (for every agent where you can tell:
     claude ~/.claude/.credentials.json, gemini ~/.gemini/oauth_creds.json, opencode ~/.local/share/opencode/auth.json).
   - POST /api/sessions with {"agent":"codex"} works; sending a message when Codex is not logged in yields one clear error event in
     Vietnamese ("Codex chưa đăng nhập, mở terminal chạy `codex login` ...") instead of a hang.
3. Tests: test/adapters.test.mjs with recorded/fake JSON-RPC and JSONL streams (no network, no real CLI): a full turn with text,
   one command needing approval (allow and deny paths), STOP, resume id stored, not-logged-in error. Keep all old tests green.

Node 22, zero npm deps, ESM, LF. Do not touch app/. Do not run anything on a device. Do not commit.
At the end list changed files and every protocol detail you were unsure about.
