# Agent adapters (Việc 1.3)

`createClaudeAdapter(ctx)` and `createCodexAdapter(ctx)` return `start`, `resume`,
`send`, `stop`, and `answerApproval`. The daemon supplies event persistence,
policy, audit and approval services; adapters own CLI framing and processes.
Both run with the clean thanh environment through the shared runuser helper.
Claude's public mapper helpers remain re-exported from the daemon for compatibility.
The installer copies the new modules.

Codex uses one app-server per session, initializes it, starts/resumes a thread,
and starts turns. The daemon rejects overlapping Codex messages with HTTP 409.
Requests time out after 30 seconds. STOP sends turn/interrupt when a turn ID is
known, then SIGINT with a 3-second SIGKILL backstop. Pending approvals are denied.
Thread IDs are persisted in vendorSessionIds; legacy claudeSessionId records load
unchanged. Memory retains 500 events, with older SSE replay read from disk.

Only an explicit unsupported/unavailable app-server startup error triggers exec
fallback, avoiding replay of a possibly executed turn after arbitrary RPC errors.
Exec uses workspace-write and approval_policy=never, prompts on stdin followed by
EOF, and exec resume for subsequent turns. A status event explains that native
command/file approvals are unavailable. Android MCP calls still go through the
scoped /internal/tool endpoint and its independent approval checks.

MCP command, args and URL come from the installed mcp.json (with installation
path defaults when absent). Codex config overrides env_vars to forward only the
scoped token and session ID from the child environment. The token is never an
argv value. Both modes receive the Vietnamese developer instructions.

Protocol evidence and remaining uncertainty:

- Inspected the supplied tablet 0.170.0 CLI help and generated the local 0.169
  app-server JSON schema. No authenticated model calls or device commands ran.
  Compatibility of the tablet's app-server with that local schema remains untested.
- Schema confirms initialize/initialized, thread/start, thread/resume, turn/start,
  turn/interrupt, item/agentMessage/delta, item/started, item/completed,
  thread/tokenUsage/updated and turn/completed. Stdio uses newline JSON RPC frames
  without a jsonrpc field, as Codex's own JSONRPCRequest schema specifies.
- Command and file approval replies use the incoming RPC ID and
  result.decision=accept/decline. File approval params have no file paths; retained
  item/started changes supply the UI context. When absent, approval still asks.
  Explicit escalations ask even for otherwise auto-allowed read-only commands.
  Hard-deny policy still rejects them. The optional grantRoot field is documented
  unstable by Codex; we never grant session-wide permission.
- Exec JSONL snake_case item/usage mapping is covered by synthetic streams, not a
  recording from an authenticated 0.170 session. Exec resume flags and config
  inheritance need a later authenticated tablet smoke test.
- MCP env_vars forwarding and developer_instructions are configuration assumptions
  awaiting that smoke test; scoped credentials remain enforced by the daemon.
- workspace-write kernel sandbox support on Android/chroot is unverified. No
  automatic switch to danger-full-access is implemented.
- Cost is unavailable in these events and remains zero. Token counts use
  tokenUsage.last when delivered before turn/completed; absent usage stays zero.
- Credential-file existence is only a loggedIn hint; expired credentials are
  reported through runtime errors. API-key-only login is not inferred.
- Additional server requests (for example dynamic tools, auth refresh, interactive
  user input, or newer approval methods) return method-not-found, never approval.

---

# Gemini CLI + OpenCode adapters (Việc 1.4)

`createGeminiAdapter(ctx)` (`daemon/adapters/gemini.mjs`) and
`createOpenCodeAdapter(ctx)` (`daemon/adapters/opencode.mjs`) implement the same
`start`, `resume`, `send`, `stop`, and `answerApproval` contract and are registered
in `daemon/turbo-android-d.mjs` for `POST /api/sessions`, `POST /api/sessions/:id/messages`,
`POST /api/sessions/:id/stop`, and `GET /api/health`. Overlapping messages on a busy
`codex`, `gemini`, or `opencode` session return HTTP `409`. Missing credentials emit
one clear Vietnamese `error` event and transition the session to `status: "error"`
without spawning a child process.

## Gemini CLI adapter (`daemon/adapters/gemini.mjs`)

- Spawns one process per turn as user `thanh` via `spawnAsThanh` and closes `stdin`
  immediately (`child.stdin.end()`) because `docs/cli-help/gemini.txt` specifies that
  `-p, --prompt` is appended to input on `stdin` (if any).
- Uses only flags verified in `docs/cli-help/gemini.txt` (`gemini 0.68.0`):
  `-p <text>`, `--output-format stream-json`, `--approval-mode auto_edit`,
  `--allowed-mcp-server-names android`, optional `-m <model>`, and optional
  `--resume <vendorSessionIds.gemini>`. Never passes `-y`, `--yolo`, or
  `--approval-mode yolo`.
- Maps `init` (`session_id`), `message` (`role: "assistant"`, flushing cumulative
  `partial: false` text before `tool_use` or `result`), `tool_use`, `tool_result`,
  `error`, and `result` (`stats` token counts and duration) to our normalized SSE
  events. Android MCP tool calls execute via `POST /internal/tool` with the scoped
  `TURBO_ANDROID_TOKEN` and `TURBO_SESSION_ID` inherited from the child environment,
  going through `evaluatePolicy` and `requestUserApproval`.

## OpenCode adapter (`daemon/adapters/opencode.mjs`)

- Lazily starts a single shared `opencode serve --hostname 127.0.0.1 --port 4096`
  process per daemon (flags verified in `docs/cli-help/opencode-serve.txt`, bound
  to `127.0.0.1` only) and opens one internal SSE connection to `GET /event`.
- Automatically stops `opencode serve` after 15 minutes of inactivity
  (`DEFAULT_OPENCODE_IDLE_MS = 15 * 60 * 1000`) when no OpenCode sessions are busy,
  and restarts it on the next message.
- Routes permission events through `evaluatePolicy` and `requestUserApproval`
  (`allow` -> `once`, `deny` -> `reject`), and aborts active turns on `STOP`.

## OpenCode HTTP routes and SSE events to verify on device (`opencode 1.19.6`)

Because `docs/cli-help/opencode.txt`, `opencode-serve.txt`, and `opencode-run.txt`
only list CLI flags and do not include the HTTP OpenAPI schema (`GET /doc`), the
following routes and payloads from `NGHIEN_CUU.md` section 4.4 and `THIET_KE.md`
section 2.3 D are implemented and listed **to verify on device**:

1. `GET /event` (`Accept: text/event-stream`): global SSE stream emitting
   `{ type, properties }` events (`message.part.updated`, `message.updated`,
   `permission.updated` / `permission.asked`, `session.status`, `session.idle`,
   `session.error`).
2. `POST /session` (with header `x-opencode-directory: <cwd>` and body
   `{ directory, title }`): returns `{ id: "ses_..." }` stored in
   `vendorSessionIds.opencode`.
3. `POST /session/:id/prompt_async` (with automatic fallback to
   `POST /session/:id/message` on HTTP `404`): body
   `{ parts: [{ type: "text", text }], model?, system }`.
4. `POST /session/:id/permissions/:permId` (with automatic fallback to
   `POST /session/:id/permission/:permId` on HTTP `404`): body
   `{ response: "once" | "reject", decision: "allow" | "deny" }`.
5. `POST /session/:id/abort`: aborts the active turn on `STOP`.

## Open protocol questions

1. **Gemini CLI `--resume` argument format (`gemini 0.68.0`):**
   `docs/cli-help/gemini.txt` states:
   `-r, --resume  Resume a previous session. Use "latest" for most recent or index number (e.g. --resume 5) [string]`
   and `--session-id  Start a new session with a manually provided UUID. [string]`.
   Whether `gemini 0.68.0` accepts a session UUID from the `init` event in
   `--resume <session_id>` or only accepts `"latest"` / an integer index (or whether
   `--session-id <uuid>` should be used on first launch) must be verified on the tablet.
2. **Gemini CLI MCP server configuration and scoped env forwarding:**
   `docs/cli-help/gemini.txt` has no `--mcp-config` or `-c` flag; it only offers
   `--allowed-mcp-server-names` and the `gemini mcp` subcommand. The `android` MCP
   server entry must therefore live in `/home/thanh/.gemini/settings.json` (or be
   registered via `gemini mcp`). On the tablet, verify whether `gemini` forwards
   parent environment variables (`TURBO_ANDROID_TOKEN`, `TURBO_SESSION_ID`) to MCP
   stdio subprocesses by default or requires explicit `env` mapping in `settings.json`.
3. **Gemini CLI headless behavior for non-edit native tools under `--approval-mode auto_edit`:**
   `gemini.txt` documents `--approval-mode` choices as `"default"`, `"auto_edit"`,
   `"yolo"`, and `"plan"`, and marks `--allowed-tools` as
   `[DEPRECATED: Use Policy Engine instead]`. Because headless `-p --output-format stream-json`
   has no documented bidirectional stdio approval protocol in `gemini.txt`, verify on
   device whether Gemini CLI auto-rejects or hangs when the model attempts a native
   shell tool under `auto_edit`, and what TOML/JSON schema `--policy` expects for
   read-only shell commands.
4. **Gemini CLI system prompt injection:**
   `gemini.txt` has no `--system-prompt` or `--append-system-prompt` CLI flag.
   Verify on device whether `GEMINI_SYSTEM_MD` or `/home/thanh/.gemini/GEMINI.md`
   is supported by `gemini 0.68.0` for injecting `SYSTEM_PROMPT_APPEND`.
5. **Gemini CLI `stream-json` exact event schema:**
   Verify on device the exact field names emitted by `gemini 0.68.0 --output-format stream-json`
   for `init`, `message` (whether `delta` is boolean or string and whether a final
   consolidated `message` is emitted), `tool_use` / `tool_result`, and `result.stats`.
6. **OpenCode shared `opencode serve` MCP session scoping and auth:**
   Because `opencode serve` runs once per daemon, its process environment carries the
   `TURBO_SESSION_ID` of the session that triggered lazy startup. Verify on device how
   `/home/thanh/.config/opencode/opencode.json` defines local MCP servers, whether
   `OPENCODE_SERVER_PASSWORD` is unset by default on local loopback, and whether per-session
   environment variables or headers can be passed to MCP tools when multiple OpenCode
   sessions run concurrently.
