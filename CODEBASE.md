# Daemon architecture and v2-v6 + GĐ3/GĐ4/GĐ5 reference

## 1. Scope

This document describes the daemon backend, Android MCP bridge, GĐ3 CDP browser bridge, GĐ4 root tools and hash-chain audit API, and the GĐ5 30-task benchmark suite. The runtime target is dependency-free Node 22 ESM.

## 2. Request flow

`createDaemon(options)` authenticates the app or scoped MCP token, dispatches management and feature routes through `createV2(ctx)`, `createV3(ctx)`, `createV4(ctx)`, and `createV5(ctx)`, and serves chat, SSE, approval, browser CDP bridge control, audit verification/inspection, screen capture, and `/internal/tool` handlers. Request bodies must be JSON objects.

## 3. Modules

| Module | Responsibility |
| --- | --- |
| `daemon/turbo-android-d.mjs` | Session JSONL, event ring/replay, auth, approvals, adapter lifecycle, `/api/audit`, `/api/audit/verify` |
| `daemon/v2.mjs` | Management routes, persistence, CLI discovery, browser bridge routes (`/api/browser/*`), config preparation |
| `daemon/cdp-bridge.mjs` | Android browser/WebView socket discovery, deny-zone filtering, port `9333` HTTP/WS bridge with per-start 32-hex RAM token |
| `daemon/android-tools.mjs` | UI automation, `TurboImeService` Unicode input, and GĐ4 structured root tools |
| `daemon/agent-policy.mjs` | 5 permission modes (`manual`, `accept-edits`, `plan`, `auto`, `bypass`) and immutable hard-deny rules |
| `daemon/deny-zones.mjs` | Banking, e-wallet, VNeID, KernelSU, and password-manager package guards |
| `daemon/audit-log.mjs` | Append-only SHA-256 hash chain, token redaction, `readAuditReport`, `verifyAuditChain` |
| `daemon/jobs.mjs` | Jobs, PTY login, bounded UTF-8 output, URL/code extraction, input and cancellation |
| `daemon/user-files.mjs` | Directory/skill/registry operations under user permissions |
| `daemon/mcp-registry.mjs` | Server validation, immutable built-in server, config generation, runtime `turbo-browser` injection, MCP probe |
| `daemon/adapters/*.mjs` | Claude stream, Codex RPC, Antigravity (`agy acp`) JSON-RPC 2.0, OpenCode HTTP/SSE |
| `daemon/v3.mjs` | File/Git/terminal/usage/system/port routing, worker RPC, usage cache |
| `daemon/v3-worker.mjs` | Fail-closed `thanh` entry point, long Git jobs, script/Python PTY broker |
| `daemon/v3-files.mjs`, `daemon/v3-git.mjs` | Project confinement, file operations and bounded Git commands |
| `daemon/terminals.mjs` | Terminal lifecycle, replay ring, SSE and audit start/stop |
| `daemon/v3-usage.mjs`, `daemon/v3-system.mjs` | Local usage aggregates, host counters and owned TCP listeners |
| `mcp/android-mcp.mjs` | Stdio MCP server forwarding tool calls to `POST /internal/tool` with `X-Turbo-Session` |
| `benchmarks/real-30/*` | 30-task end-to-end benchmark (`tasks.mjs`, `run-30-tasks.mjs`, `fixtures.mjs`, `results.jsonl`) |

## 4. Routes

All routes below require the app bearer token (`mcpToken` receives HTTP 403) and return JSON.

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
| GET | `/api/browser/status` |
| POST | `/api/browser/start`, `/api/browser/stop` |
| GET | `/api/audit?limit=50`, `/api/audit/verify` |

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
  contain no app or MCP bearer token or `cdpToken`.
- Jobs are in-memory; output retains the last 200 lines. Restart does not resume jobs.
- Skills use the three roots specified by the contract. Mutations reject root
  paths, traversal and symlink components; disabling renames to `.disabled`.
- `/var/log/turbo-android/audit.jsonl` stores the append-only SHA-256 hash chain (`mode 0600`).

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

## 8. GĐ3 CDP Browser Bridge (`daemon/cdp-bridge.mjs`)

See `docs/GD3_GD4_API.md` for full schemas.

- Discovers Android browser and WebView DevTools sockets (`@chrome_devtools_remote`,
  `@brave_devtools_remote`, `@chrome_devtools_remote_<pid>`, `@webview_devtools_remote_<pid>`)
  from `/proc/1/net/unix` and `/proc/<pid>/cmdline`.
- Refuses deny-zone packages (banking, e-wallet, VNeID, KernelSU, password managers)
  with HTTP 403 and writes `deny_zone_blocked` to the audit log.
- Binds `127.0.0.1:9333` by default and rejects `8765`, `9222`, and `9224` with HTTP 400;
  `daemon/v5.mjs` also blocks `/api/preview/:port` for `8765`, `9222`, `9224`, and the active `cdpPort`.
- Generates a fresh 32-hex `cdpToken` in RAM on each start, cleared on stop/shutdown
  and never persisted under `/home/thanh/`. Requests require `?token=` or
  `Authorization: Bearer`, localhost `Host`, and non-web `Origin`; failures log `cdp_bridge_auth_failed`.
- Rewrites `webSocketDebuggerUrl` in `/json/version`, `/json/list`, and `/json`, and
  duplex-forwards HTTP and raw WebSocket upgrades to the upstream socket.
- When `settings.browserEnabled === true` and the bridge is running, injects runtime
  `turbo-browser` (`--cdp http://127.0.0.1:<port>?token=<cdpToken>`) into `claude`,
  `codex`, `agy`, and `opencode` session configurations.

## 9. GĐ4 Root Tools & Audit API (`daemon/android-tools.mjs`, `daemon/audit-log.mjs`)

- Six structured root tools added with strict parameter checks and no shell interpolation:
  1. `settings_get({ namespace, key })`: `allow` in all modes.
  2. `settings_put({ namespace, key, value })`: hard-`deny` security keys (`adb_enabled`, `development_settings_enabled`, `enabled_accessibility_services`, `install_non_market_apps`, `verifier_verify_adb_installs`); other keys `ask` (`high`), `plan` -> `deny`, `bypass` -> `allow`.
  3. `app_manage({ action, package, permission? })`: hard-`deny` core Android packages, KernelSU, `vn.trungthanh.turboandroid`, `com.xiaoxin.tweaks`, `*lune*`, `*crosscontrol*`, and deny-zone packages; `info` -> `allow`, `force_stop` -> `ask` (`medium`), remaining actions -> `ask` (`high`).
  4. `root_file({ action, path, content?, encoding?, maxBytes? })`: `realpath` confinement rejecting symlink escapes; hard-`deny` `/data/adb`, `service.d`, `/etc/turbo-android`, `/var/log/turbo-android`, `/dev/block`, `/data/misc/keystore`, `/data/system/users`, `/data/data/<denied-pkg>`; `stat`/`list`/`read` under `/sdcard/Download` and `/data/local/tmp` -> `allow`, other reads -> `ask` (`medium`), `write` -> `ask` (`high`).
  5. `system_diagnostics({ kind, service?, lines?, filter? })`: `allow` in all modes; `logcat` redacts Bearer, query, JWT, and 32+ hex tokens; `dumpsys` validates `service` and hard-`deny`s `clipboard`, `autofill`, `passwd`, `password`, `lock_settings`, and `keystore`.
  6. `power_saver({ action, enabled?, package?, bucket? })`: `status` -> `allow`; mutations -> `ask` (`medium`); hard-`deny` Lune, CrossControl, KernelSU, `vn.trungthanh.turboandroid`, core, and deny-zone packages.
- `GET /api/audit?limit=50` returns `{ valid, count, headSeq, headHash, brokenAtSeq, entries }`
  with `entries` newest-first (`limit` in `1..200`). `root_file` `write` logs
  `contentBytes` and `contentSha256` instead of raw content, and arguments are
  redacted and truncated to 500 characters.

## 10. GĐ5 Benchmark (`benchmarks/real-30/`)

- `benchmarks/real-30/tasks.mjs` and `benchmarks/real-30/run-30-tasks.mjs` exercise 30 tasks across 5 groups: UI navigation & apps (6), Vietnamese input via `TurboImeService` (6), CDP browser bridge to `turbo-browser-mcp` (6), GĐ4 root tools & approval tiers (6), and coding harness recovery & hard-deny floor (6).
- `benchmarks/real-30/fixtures.mjs` provides a local HTTP fixture server for Group 3, a stateful Android `hostShell` harness (`--harness`), and an ADB runner for Xiaoxin Pad (`--device HA25FTS2`) that explicitly refuses `e15cbee9`.
- `--harness` run recorded in `benchmarks/real-30/results.jsonl` and `BAO_CAO_GD5_30_VIEC.md`: 30/30 passed using real `turbo-android-d`, `mcp/android-mcp.mjs`, `daemon/cdp-bridge.mjs` on port `9333`, `turbo-browser-mcp` with isolated headless Chromium, and `claude.exe` (`--model haiku`).

## 11. Verification and device checks

Run the commands in `agent.md`:
- `node --test test/*.test.mjs`: covers v2-v5, security, Unicode IME, GĐ3 CDP bridge (`test/cdp-bridge.test.mjs`), GĐ4 root tools/audit (`test/gd4-root-audit.test.mjs`), and operational scripts (`test/watchdog.test.mjs`). On Windows, one symlink test in `test/security.test.mjs` skips due to `EPERM` symlink privilege.
- Operational scripts (`scripts/watchdog.sh`, `scripts/start.sh`, `scripts/stop.sh`, `scripts/install.sh`, `scripts/disable-cloudcli.sh`): supervise `turbo-android-d` with `oom_score_adj` (`-500`/`-300`), 5 MB log rotation, `turbo_prev_ime` recovery, exponential backoff (`2s -> 5s -> 15s -> 60s`), `stop.flag` clean shutdown, and an opt-in `--confirm` script to stop CloudCLI (port 3001).
- Device checks still required on `HA25FTS2`: real chroot execution (`node 22`, UID 10297 `thanh` isolation), `/proc/1/net/unix` Brave/Chrome DevTools socket forwarding, watchdog `kill -9` auto-restart verification, and `node benchmarks/real-30/run-30-tasks.mjs --device HA25FTS2`.

## 12. Documentation changelog

- 2026-11-21: Added `scripts/watchdog.sh`, updated `scripts/start.sh`/`stop.sh`/`install.sh`, added manual `scripts/disable-cloudcli.sh`, and added `test/watchdog.test.mjs`.

- 2026-11-20: Documented GĐ3 CDP browser bridge (`daemon/cdp-bridge.mjs`, `/api/browser/*`), GĐ4 structured root tools and `/api/audit`, and the GĐ5 30-task benchmark (`benchmarks/real-30/`, `BAO_CAO_GD5_30_VIEC.md`, `TASKS.md`).
- 2026-11-19: Replaced the `gemini` (`Gemini CLI`) agent with `agy` (`Antigravity (agy)`) over `agy acp` (JSON-RPC 2.0 ACP) across the daemon, MCP registry, skills, usage, tests (`test/adapters-agy.test.mjs`), and Android app.
- 2026-11-19: Implemented daemon v3 sections 1-4 and read-only section 5 system/port endpoints (see `docs/V3_API.md`).
- 2026-11-19: Documented daemon v2 routes, storage, process ownership, adapter configuration and OpenCode 1.19.6 schema regression coverage.
