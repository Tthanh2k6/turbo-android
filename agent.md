# Daemon maintenance guide

This guide covers the daemon implementation of `SPEC_V2.md`. Read that API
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

## Guardrails

- Node 22, ESM, LF, no npm runtime dependencies.
- All API routes require the app bearer token. The separate MCP token grants
  access only to `POST /internal/tool`.
- Run vendor CLIs and user filesystem operations as `thanh`. Only fixed-package
  agent installation jobs run as root. Never interpolate request values into a shell.
- Session/project deletion never removes project files or vendor-owned history.
- Keep the built-in Android MCP server enabled; never persist bearer tokens in
  generated adapter configuration.
- Check OpenCode routes and event shapes against `docs/cli-help/opencode-openapi.json`.
- CloudCLI is AGPL reference material, not code to copy.
- Keep backend changes separate from `app/` changes.

## Verification

```sh
node --test test/backend.test.mjs test/security.test.mjs test/type-text-unicode.test.mjs test/adapters.test.mjs test/adapters-gemini-opencode.test.mjs test/v2.test.mjs
bash -n scripts/install.sh
```

## Documentation sync

Update `CODEBASE.md` when changing routes, storage, process ownership, adapter
configuration, or verification. Update this routing guide for new modules or
guardrails. Device-only verification must be distinguished from mock-server tests.
