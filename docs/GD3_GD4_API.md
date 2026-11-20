# GĐ3 & GĐ4 Backend Contract (`turbo-android`)

All endpoints below require the **app** bearer token (`Authorization: Bearer <appToken>`). The scoped MCP token (`mcpToken`) is restricted to `POST /internal/tool` and receives HTTP `403` on all `/api/*` routes.

---

## 1. GĐ3 — Android Browser CDP Bridge (`daemon/cdp-bridge.mjs`)

- **Default port:** `9333` (`DEFAULT_CDP_PORT`).
- **Forbidden ports:** `8765`, `9222`, `9224` (rejected with `400` in settings/start and blocked with `403` in `/api/preview/:port`, along with the active `cdpPort` while running).
- **Discovery:** parses `/proc/1/net/unix` and `/proc/<pid>/cmdline` for `@chrome_devtools_remote`, `@brave_devtools_remote`, `@chrome_devtools_remote_<pid>`, and `@webview_devtools_remote_<pid>`.
- **Deny zones (`daemon/deny-zones.mjs`):** refuses attaching to any browser or WebView socket owned by banking, e-wallet, VNeID (`com.vnid`, `*vneid*`, `vn.gov.eid`), KernelSU (`me.weishu.kernelsu`, `com.rifsxd.ksunext`), or password-manager packages (HTTP `403`, logs `deny_zone_blocked`).
- **Per-start RAM token:** generates a 32-hex `cdpToken` in RAM on each start, cleared on `POST /api/browser/stop` or daemon shutdown, and never written to `/home/thanh/` static files. Every HTTP request and WebSocket upgrade to `127.0.0.1:<cdpPort>` requires `?token=<cdpToken>` or `Authorization: Bearer <cdpToken>` plus localhost `Host` and non-web `Origin` (returns `401`/`403` and logs `cdp_bridge_auth_failed`).
- **Discovery rewrite & duplex forwarding:** rewrites `webSocketDebuggerUrl` in `/json/version`, `/json/list`, and `/json` to `ws://127.0.0.1:<cdpPort>/...?token=<cdpToken>` and duplex-forwards HTTP and raw WebSocket upgrades to the upstream abstract socket `\0<name>`.
- **Runtime MCP injection:** when `settings.browserEnabled === true` and the bridge is running, injects `turbo-browser` (`args: ["--cdp", "http://127.0.0.1:<port>?token=<cdpToken>"]`) at runtime for `claude`, `codex`, `agy`, and `opencode` without touching `/home/thanh/`.

### Routes

| Method & Route | Request | Response (`200`) |
| --- | --- | --- |
| `GET /api/browser/status` | — | `{ enabled, running, port, selectedSocket, browsers: [{ pid, pkg, socket }], mcpServerName: "turbo-browser", lastError }` |
| `POST /api/browser/start` | `{ socket?, pkg?, port? }` | Same status object (`400` forbidden/invalid port, `403` deny-zone, `404` no matching socket) |
| `POST /api/browser/stop` | `{}` | Same status object (`running: false`, `selectedSocket: null`, `cdpToken` cleared) |

---

## 2. GĐ4 — Structured Root Tools (`daemon/android-tools.mjs`, `daemon/agent-policy.mjs`)

All tools normalize aliases (`mcp_android_*`, `mcp__android__*`, `android.*`, `android/`, camelCase/kebab-case) via `daemon/tool-names.mjs` and validate parameters strictly without shell interpolation.

| Tool | Parameters | Policy & Hard-Deny Rules |
| --- | --- | --- |
| `settings_get` | `{ namespace: "system"\|"secure"\|"global", key }` | `allow` in all 5 modes |
| `settings_put` | `{ namespace: "system"\|"secure"\|"global", key, value }` | Hard-`deny` security keys (`adb_enabled`, `development_settings_enabled`, `enabled_accessibility_services`, `install_non_market_apps`, `verifier_verify_adb_installs`); others `ask` (`high`), `plan` -> `deny`, `bypass` -> `allow` |
| `app_manage` | `{ action: "info"\|"force_stop"\|"clear_data"\|"enable"\|"disable"\|"grant_perm"\|"revoke_perm", package, permission? }` | Hard-`deny` `android`, `com.android.systemui`, `com.android.settings`, `me.weishu.kernelsu`, `com.rifsxd.ksunext`, `vn.trungthanh.turboandroid`, `com.xiaoxin.tweaks`, `*lune*`, `*crosscontrol*`, and deny-zone packages; `info` -> `allow`, `force_stop` -> `ask` (`medium`), others -> `ask` (`high`) |
| `root_file` | `{ action: "stat"\|"list"\|"read"\|"write", path, content?, encoding?: "utf8"\|"base64", maxBytes? }` | `realpath` confinement (rejects symlink escapes); hard-`deny` `/data/adb`, `service.d`, `/etc/turbo-android`, `/var/log/turbo-android`, `/dev/block`, `/data/misc/keystore`, `/data/system/users`, `/data/data/<denied-pkg>`; `stat`/`list`/`read` under `/sdcard/Download` or `/data/local/tmp` -> `allow`, other reads -> `ask` (`medium`), `write` -> `ask` (`high`) |
| `system_diagnostics` | `{ kind: "battery"\|"memory"\|"storage"\|"thermal"\|"logcat"\|"dumpsys", service?, lines?, filter? }` | `allow` in all modes; `logcat` redacts Bearer/query/JWT/32+ hex tokens; `dumpsys` restricts `service` to `[a-zA-Z0-9_.-]+` and hard-`deny`s `clipboard`/`autofill`/`passwd`/`password`/`lock_settings`/`keystore` |
| `power_saver` | `{ action: "status"\|"set_low_power"\|"app_standby_bucket", enabled?, package?, bucket? }` | `status` -> `allow`; mutations -> `ask` (`medium`); hard-`deny` Lune, CrossControl, KernelSU, `vn.trungthanh.turboandroid`, core/deny-zone packages |

---

## 3. GĐ4 — Audit Hash Chain & `GET /api/audit` (`daemon/audit-log.mjs`)

- SHA-256 chain records `{ seq, ts, type, session, tool, decision, by, summary, prevHash, hash }`.
- Audits `policy_deny`, `deny_zone_blocked`, `approval_requested`, `approval_resolved`, `high_risk_tool_result`, `tool_executed`, and `cdp_bridge_*` (`cdp_bridge_started`, `cdp_bridge_stopped`, `cdp_bridge_auth_failed`, `cdp_bridge_error`).
- Arguments included in audit summaries are sanitized (Bearer/token redaction, `root_file` `write` replaces raw `content` with `contentBytes` + `contentSha256`) and truncated to `<= 500` chars.
- **`GET /api/audit?limit=50`**: returns `{ valid, count, headSeq, headHash, brokenAtSeq, entries }` with `entries` sorted newest-first and `limit` validated in `1..200` (`400` otherwise).
- **`GET /api/audit/verify`**: preserved as `{ valid: true }` or `{ valid: false, brokenAtSeq }`.
