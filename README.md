# Turbo Android

Turbo Android runs coding agents directly on a rooted Android device with a Debian `arm64` chroot. It pairs a Jetpack Compose control app (`dev.turboandroid.app`) with a zero-dependency Node 22 daemon (`turbo-android-d`) and a compact Android UI Automation MCP server (`android-mcp`).

Instead of streaming full-screen images on every step, `android-mcp` reads the Android accessibility hierarchy through `uiautomator`, assigns short element references (`[a1:eN]`), and supports `onlyChanged` deltas and multi-step `batch_actions`. When a task needs web automation in Android Chrome, the built-in CDP bridge exposes Chrome's abstract DevTools socket on `127.0.0.1:9333` for `turbo-browser-mcp`.

## Architecture

| Directory | Role |
| --- | --- |
| `daemon/` | Zero-dependency Node 22 ESM HTTP + SSE server (`127.0.0.1:8765`), CLI adapters, project/git/terminal v3 workers, CDP TCP proxy, structured root executors, and SHA-256 hash-chained audit log |
| `mcp/` | `android-mcp` stdio server bridging into Android userland (`chroot /proc/1/root /system/bin/sh`) for UIA snapshots, taps, swipes, intents, notifications, clipboard, CDP status, and gated root actions |
| `app/` | Kotlin + Jetpack Compose control client (`minSdk 29`, `targetSdk 35`), foreground SSE service, floating cross-app emergency `STOP` overlay, and hidden `TurboImeService` for Unicode and Vietnamese text input |
| `scripts/` | Chroot installation (`install.sh`), daemon start/stop scripts, and `watchdog.sh` supervisor |
| `benchmarks/` | 30-task on-device E2E harness (`gd5-30-tasks.mjs`) covering UI navigation, Vietnamese input, CDP browser bridge, and audited root operations |
| `test/` | Offline Node test suites (`v2`, `v3`, `gd3-cdp`, `gd4-root-audit`, `adapters`, `daemon`, `ui-parse`) |

## Supported agent CLIs

The daemon runs vendor CLIs as the unprivileged `thanh` user (`UID 10297`, with `aid_inet` retained for network access) and translates their output into a single SSE event stream:

| Adapter | Transport | Permission gating |
| --- | --- | --- |
| `claude` | `claude -p --input-format stream-json --output-format stream-json` | `--permission-prompt-tool stdio` routed to the Android approval sheet |
| `codex` | `codex app-server --listen stdio://` (JSON-RPC) | Approval requests forwarded over SSE |
| `gemini` | Antigravity CLI (`agy acp`, JSON-RPC 2.0 NDJSON) | `session/request_permission` mapped to Allow / Deny |
| `opencode` | `opencode serve` (HTTP + `/event` SSE) | `permission.asked` replied via `/permission/:id/reply` |

## MCP tools

### Unprivileged UI and browser tools

- `device_info`: model, SDK version, screen resolution, battery, foreground package.
- `screen_compact`: compact accessibility tree across multi-pane layouts with `[a1:eN]` refs, bounds, states, and `onlyChanged: true` diffs. Password fields are masked (`[password]`).
- `act` and `batch_actions`: `tap`, `long_press`, `type`, `ime_commit` (Unicode/Vietnamese via `TurboImeService`, then restores the previous IME), `swipe`, `back`, `home`, `recents`, `enter`, and `scroll`.
- `open_app`, `open_settings`, `wait_for`, `screenshot`, `clipboard_get`, `notifications_list`.
- `browser_cdp_status` and `browser_open_debug`: inspect Android Chrome's `chrome_devtools_remote` abstract socket and forward it to `127.0.0.1:9333` with `Host` rewriting so `turbo-browser-mcp` can attach over CDP.

### Approval-gated root tools

Dangerous actions pause execution and open an Allow / Deny sheet in the Android app (auto-denying on timeout):

- `app_ops`: read or set Android AppOps permissions (`allow`, `ignore`, `deny`, `default`) with strict package validation.
- `svc_toggle`: read or switch `wifi`, `data`, and `bluetooth` states.
- `pkg_session`: query package info, list packages, force-stop non-protected apps, or clear cache (`pm clear` is not exposed).
- `fs_root`: `stat`, `ls`, and `read_head` (capped at 16 KiB) restricted to `/data/local/tmp`, `/sdcard`, `/storage/emulated/0`, `/proc`, and `/sys/class`.
- `logcat_tail`: bounded `logcat -d` reader filtered by line count, tag, and priority.
- `prop_get`: read non-serial Android system properties (`ro.serialno` and `ro.boot.serialno` are blocked).
- `root_shell`, `settings_put`, and power `keyevent`.

## Security boundaries

1. Dual bearer tokens: `/etc/turbo-android/token` authenticates the owner's Android app, while a separate per-boot `/run/turbo-android/mcp.token` only grants access to `POST /internal/tool`. An agent cannot call `POST /sessions/:id/approve` to approve its own root request.
2. Deny zones: `screen_compact`, `act`, `batch_actions`, `screenshot`, and `pkg_session` refuse to inspect, touch, or stop banking apps, e-wallets, `VNeID`, `KernelSU` / `Magisk`, and Turbo Android's own approval UI.
3. Emergency STOP: tapping the floating red `STOP` pill (drawn over other apps) or the notification action kills the active turn process group immediately.
4. Tamper-evident audit log: every tool call, approval decision, and daemon lifecycle event is appended to `/var/log/turbo-android/audit.jsonl` with a `prevHash` -> `hash` SHA-256 chain, inspectable via `GET /audit` and verifiable via `POST /audit/verify`. Terminal keystrokes and output are excluded from the audit log.
5. Unprivileged project worker: v3 file browsing and Git helpers execute inside `daemon/v3-worker.mjs` as `UID 10297`, rejecting path traversal and symlink components.

## On-device benchmark

`benchmarks/gd5-30-tasks.mjs` runs 30 end-to-end tasks on a rooted Lenovo Legion Tab (`TB375FC`, Android 15, Debian chroot) across 6 groups: Settings navigation, Vietnamese Unicode input (`TurboImeService`), Chrome + CDP bridge (`9333`), audited root inspection, deny-zone rejection (`KernelSU`, `/data/adb`, serial properties), and `batch_actions` workflows.

Latest recorded run (`BAO_CAO_GD5_30_VIEC.md`, 20 Nov 2026, Claude Haiku 4.5): 30/30 passed in 191.1 s total wall time ($0.0566 total API cost), with the SHA-256 audit chain verified intact across 58 entries.

## Verification and setup

Run the offline daemon, parser, adapter, CDP, and root-audit tests on any machine with Node 22+:

```bash
node --test test/*.test.mjs
```

Build the Android control APK (requires JDK 17 and Android SDK):

```powershell
.\gradlew.bat :app:assembleDebug
```

Deploy to a rooted Android device with a Debian chroot at `/data/local/linux-debian`:

```bash
adb push daemon mcp scripts /data/local/tmp/ta/
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell su -c 'sh /data/local/tmp/ta/scripts/install.sh && sh /data/local/tmp/ta/scripts/start.sh'
```

To supervise `turbo-android-d` automatically in the background:

```bash
adb shell su -c 'nohup sh /data/local/tmp/ta/scripts/watchdog.sh >/dev/null 2>&1 &'
```

## Known limits

- Boot autostart via `/data/adb/service.d` is intentionally not installed automatically; start the daemon or `watchdog.sh` over `adb shell su` after a reboot unless you add a boot script yourself.
- `browser_open_debug` requires Chrome on Android to have its DevTools socket active (or command-line debugging enabled on rooted builds).
- Non-Claude adapters (`codex`, `gemini`, `opencode`) require signing in once inside the Debian chroot as user `thanh` before live sessions can start.
