# Daemon maintenance guide

This guide covers the daemon implementation of `SPEC_V2.md` and `SPEC_V3.md`. Read those API
contract and `CODEBASE.md` before changing the backend.

## Routing

| Concern | Files |
| --- | --- |
| HTTP authentication, session lifecycle, SSE, approvals | `daemon/turbo-android-d.mjs` |
| Projects, agents, settings, GitHub, skills, plugins, MCP routes | `daemon/v2.mjs` |
| Unprivileged filesystem operations | `daemon/user-files.mjs` |
| Interactive jobs and process cleanup | `daemon/jobs.mjs` |
| MCP validation, adapter config, protocol tests | `daemon/mcp-registry.mjs` |
| Vendor execution and event translation | `daemon/adapters/*.mjs` |
| Device provisioning | `scripts/install.sh` |
| V2 and OpenCode contract regression tests | `test/v2.test.mjs` |
| V3 routing and worker entry point | `daemon/v3.mjs`, `daemon/v3-worker.mjs` |
| Project files and Git helpers (thanh only) | `daemon/v3-files.mjs`, `daemon/v3-git.mjs` |
| Terminal lifecycle and replay | `daemon/terminals.mjs` |
| Local usage/system/ports | `daemon/v3-usage.mjs`, `daemon/v3-system.mjs` |
| V3 contracts and regression tests | `docs/V3_API.md`, `test/v3.test.mjs` |

## Guardrails

- Node 22, ESM, LF, no npm runtime dependencies.
- All API routes require the app bearer token. MCP tokens are per session
  (`mcpTokenFor(session.id)`, never one shared token) and grant access only to
  `POST /internal/tool` for their own session. Compare tokens only through
  `safeTokenEqual`; adapters get the token via `sessionMcpToken(ctx, session)`.
- Browser tools refuse bank/payment hosts (`deny-zones.mjs`) and local addresses
  (`isLocalNetworkUrl`), including the page reached after click/submit/load.
- An explicit file/Git/terminal `root` must pass `assertKnownRoot` (realpath inside a
  known project root) before any worker call.
- Run vendor CLIs and user filesystem operations as `thanh`. Only fixed-package
  agent installation jobs run as root. Never interpolate request values into a shell.
- Session/project deletion never removes project files or vendor-owned history.
- Keep the built-in Android MCP server enabled; never persist bearer tokens in
  generated adapter configuration.
- Check OpenCode routes and event shapes against `docs/cli-help/opencode-openapi.json`.
- CloudCLI is AGPL reference material, not code to copy.
- Keep backend changes separate from `app/` changes.
- V3 project I/O runs in `v3-worker.mjs` as UID 10297, never root. Preserve
  relative-path validation and symlink-component rejection. Long Git actions
  use v2 jobs with the same unprivileged worker. Terminal input/output must
  never enter the audit log. Only daemon-owned usage JSONL is read by the daemon.

## Verification

```sh
node --test test/*.test.mjs
bash -n scripts/install.sh
```

## Documentation sync

Update `CODEBASE.md` when changing routes, storage, process ownership, adapter
configuration, or verification. Update this routing guide for new modules or
guardrails. Device-only verification must be distinguished from mock-server tests.
