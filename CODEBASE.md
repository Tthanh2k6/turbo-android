# Daemon architecture and v2 API

## 1. Scope

This document describes the daemon side of `SPEC_V2.md` and `SPEC_V3.md`; it does not document or
change the Android app. The runtime target is dependency-free Node 22 ESM.

## 2. Request flow

`createDaemon(options)` authenticates the app or scoped MCP token, dispatches v2
management routes through `createV2(ctx)` and `createV3(ctx)`, and retains the existing chat, SSE,
approval, screen, and internal-tool handlers. Request bodies must be JSON objects.

Tokens are compared with `safeTokenEqual` (SHA-256 then `crypto.timingSafeEqual`). A token file
shorter than 32 characters is refused at start. MCP tokens are per session:
`mcpTokenFor(id) = HMAC-SHA256(per-start secret, id)`, handed to each agent child as
`TURBO_ANDROID_TOKEN`. On `POST /internal/tool` the token's session must equal
`X-Turbo-Session` (mismatch: 403 + `mcp_token_forbidden` audit). A deleted session's token
stops working. SSE replay reads the session JSONL before `writeHead(200)`; the outer handler
never writes a second header once streaming has started.

## 3. Modules

| Module | Responsibility |
| --- | --- |
| `daemon/turbo-android-d.mjs` | Session JSONL, event ring/replay, auth, approvals, adapter lifecycle |
| `daemon/v2.mjs` | Management routes, persistence, CLI discovery and config preparation |
| `daemon/jobs.mjs` | Jobs, PTY login, bounded UTF-8 output, URL/code extraction, input and cancellation |
| `daemon/user-files.mjs` | Directory/skill/registry operations under user permissions |
| `daemon/mcp-registry.mjs` | Server validation, immutable built-in server, config generation, MCP initialize/tools-list probe |
| `daemon/browser-tools.mjs` | `browser_*` tools: CDP over the browser's abstract DevTools socket (no TCP port), deny-zone URLs, password-field refusal |
| `daemon/adapters/*.mjs` | Claude stream, Codex RPC, Antigravity (`agy acp`) JSON-RPC 2.0, OpenCode HTTP/SSE |
| `daemon/v3.mjs` | File/Git/terminal/usage/system/port routing, worker RPC, usage cache |
| `daemon/v3-worker.mjs` | Fail-closed thanh entry point, long Git jobs, script/Python PTY broker |
| `daemon/v3-files.mjs`, `daemon/v3-git.mjs` | Project confinement, file operations and bounded Git commands |
| `daemon/terminals.mjs` | Terminal lifecycle, replay ring, SSE and audit start/stop |
| `daemon/v3-usage.mjs`, `daemon/v3-system.mjs` | Local usage aggregates, host counters and owned TCP listeners |

## 4. Routes

All routes below require the app bearer token and return JSON.

| Method | Route |
| --- | --- |
| GET, POST, PATCH, DELETE | `/api/projects` (DELETE uses `?path=`) |
| GET | `/api/fs/dirs?path=` |
| GET, POST | `/api/sessions` (GET accepts `?query=`) |
| PATCH, DELETE | `/api/sessions/:id` |
| GET | `/api/agents` |
| PATCH | `/api/agents/:id` |
| POST | `/api/agents/:id/install`, `/update`, `/login` |
| GET, DELETE | `/api/jobs/:id` |
| POST | `/api/jobs/:id/input` |
| GET, PATCH | `/api/github` |
| POST | `/api/github/login`, `/api/github/logout` |
| GET, POST | `/api/mcp` |
| PATCH, DELETE | `/api/mcp/:name` |
| POST | `/api/mcp/:name/test` |
| GET, PATCH, DELETE | `/api/skills` (DELETE uses `?path=`) |
| POST | `/api/skills/install` |
| GET | `/api/plugins` |
| POST | `/api/plugins/install`, `/enable`, `/disable`, `/uninstall` |
| GET, PATCH | `/api/settings` |
| GET | `/api/browser` (`{enabled, browsers:[{name, package, tabs}], error}`) |

Plugin actions take `{agent, name}`; `plugin` is accepted as a name alias.
Installed CLI help determines available actions and the Codex `add`/`remove`
aliases. Unsupported actions return HTTP 422 without running a guessed command.
Plugin lists contain per-agent `{agent, plugins, marketplaces, error?}` entries.
MCP GET returns `{servers, found}`, with read-only vendor discoveries in `found`.
MCP POST accepts `{name, command, args, env, url, enabled, agents}` or
`{name, server:{...}}`; only one of command and URL is allowed.

## 5. Storage

- Root-owned `/var/lib/turbo-android/{settings,projects,agents}.json` use atomic replacement.
- Session `*.jsonl` metadata adds model, pinned, and updatedAt. Message counts are
  reconstructed from user and final assistant events. Search reads the full
  persisted transcript, including entries outside the 500-event SSE ring.
- Removing a project persists a hidden entry and leaves its sessions/files intact.
- `/home/thanh/.turbo-android/mcp.json` is owned/written by `thanh`. Registry edits
  are serialized. Generated adapter files are root-owned, group-readable, and
  contain no app or MCP bearer token.
- Jobs are in-memory; output retains the last 200 lines. Restart does not resume jobs.
- Skills use the three roots specified by the contract. Mutations reject root
  paths, traversal and symlink components; disabling renames to `.disabled`.

## 6. Adapter configuration

New sessions inherit the selected agent's default model. Claude receives
`--model` and a merged `--mcp-config`; Codex receives model/MCP `-c` overrides and
RPC model fields. Antigravity (`agy`) runs a long-lived `agy acp` JSON-RPC 2.0
child per session (`initialize`, `session/new` or `session/load`, `session/set_model`,
`session/prompt`, `session/cancel`, `session/request_permission`), passing enabled
MCP servers (including `android` with `TURBO_ANDROID_TOKEN` and `TURBO_SESSION_ID`)
in `mcpServers` and appending `SYSTEM_PROMPT_APPEND` via `_meta.antigravity.systemPrompt.append`
(or prepending once to the first prompt).

OpenCode probes `/global/health`, reuses an existing healthy server, and otherwise
spawns `serve` with `OPENCODE_CONFIG_CONTENT`. Runtime `/mcp` additions bind the
built-in server to the active local session; removed managed servers disconnect.
One turn per directory prevents a shared MCP instance from receiving another
session's identity. Separate directories can run concurrently.

## 7. OpenCode event contract

Every scoped request, including `/event`, supplies the documented `directory`
query. Session creation sends only supported body fields. Prompts use
`/session/:id/prompt_async` and `{providerID, modelID}`, defaulting to
`opencode/deepseek-v4.1-flash-free`.

Text arrives through `message.part.updated` and `message.part.delta`; tool
results through tool parts; usage through `message.updated`; completion through
`session.status` idle or `session.idle`; failures through `session.error` or
assistant message errors. User message echoes and unknown session IDs are ignored.
Permissions use `permission.asked` (`permission.updated` remains a legacy alias),
the documented deprecated session permission response, and the current
`/permission/:requestID/reply` fallback with `{reply}`.

Disconnected event streams fail the active turn. A 30-minute turn watchdog aborts
stalled work; STOP aborts externally hosted sessions too. Only owned serve
processes are killed on idle/shutdown. No vendor history is deleted.

## 8. Verification and device checks

Run the commands in `agent.md`. Tests cover authenticated management routes,
persistence, jobs, registry concurrency, skills confinement, MCP probes and
schema-backed HTTP/SSE OpenCode simulations.

Device checks still required: Node 22 execution, chroot ownership and directory
permissions, real vendor installs/logins and plugin command availability,
Gemini settings precedence, and a live OpenCode turn with Android MCP tools.
Browser control (`daemon/browser-tools.mjs`) is covered by a fake DevTools server in
`test/browser-tools.test.mjs` and was run against desktop Chromium; Chrome/Brave on the
tablet (abstract socket `@chrome_devtools_remote`, root peer check) is a device check.

## 9. Documentation changelog

- 2026-12-08: QC fixes (P0/P1). Per-session HMAC MCP tokens with constant-time checks, and a
  token from one session can no longer act for another through `X-Turbo-Session`
  (`turbo-android-d.mjs`, `adapters/base.mjs` `sessionMcpToken`, `v5.mjs` upgrade auth).
  `deny-zones.mjs`: `DENY_ZONE_DOMAINS` (banks/wallets/gateways without "bank" in the host,
  matched by domain boundary) and `isLocalNetworkUrl` (loopback, `0.0.0.0/8`, `::1`, `::`,
  `fe80::/10`, `169.254/16`, IPv4-mapped forms). `browser-tools.mjs` refuses local URLs on
  open/history/load, and re-checks the landed URL after `browser_click` and `browser_type`
  submit. Policy denies `browser_*` with a local `url`. SSE replay reads history before
  headers. `v3-files.mjs` `assertKnownRoot` (resolve + realpath) gates explicit `root` in
  v3/v4 to known project roots. `agyProbe` is shared across requests and reset on rejection.
  Claude: control responses go to the process that asked, replacing a process cancels its
  pending approvals/questions/plans, and plan approval sends `set_permission_mode` and
  updates `procConfigSig` so a follow-up message does not respawn the CLI mid-turn.

- 2026-12-06: Browser control. `settings.browserEnabled` now gates seven `browser_*` tools
  served by the built-in Android MCP server (`mcp__android__browser_tabs|open|read|click|type|scroll|eval`).
  The MCP server asks the daemon (`/internal/tool` name `__tools`) whether to list them, so a
  toggle applies to new sessions. Policy: tabs/read/scroll always allowed; open/click/type
  follow the mode like `tap`; eval asks (denied in plan, allowed in bypass); bank/wallet
  hosts are hard-denied in every mode.

- 2026-11-19: Replaced the `gemini` (`Gemini CLI`) agent with `agy` (`Antigravity (agy)`)
  over `agy acp` (JSON-RPC 2.0 ACP) across the daemon, MCP registry, skills, usage,
  tests (`test/adapters-agy.test.mjs`), and Android app. Old `gemini` sessions remain
  readable on disk and return a clear Vietnamese deprecation error on send.

- 2026-11-19: Implemented daemon v3 sections 1–4 and read-only section 5 system/
  port endpoints. See [V3_API.md](docs/V3_API.md) for every route, exact response
  schema, root selection, limits, privilege boundaries and test/device caveats.
  Run `node --test test/*.test.mjs` for the complete regression suite.

- 2026-11-19: Documented daemon v2 routes, storage, process ownership, adapter
  configuration and OpenCode 1.19.6 schema regression coverage.
