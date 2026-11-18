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
