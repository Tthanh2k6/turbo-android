# turbo-android v5 (owner approved items 7, 8, 9 on 19/11/2026 ~10:2x)

Build on v4 (SPEC_V4.md). Same rules: owner files and CLIs run as user `thanh`, never root; CloudCLI is reference only.

## 7. Agent file changes inside the chat, with undo
- Daemon: when an agent edits files (Claude tool_use Edit/Write/MultiEdit/NotebookEdit and their tool_result; Codex
  `fileChange` items; OpenCode/Gemini edit tool events where available), emit `{type:"file_change", path, changeId, diff, added,
  removed, tool}` with a unified diff computed against a snapshot taken just before the change (snapshot the target file as
  thanh when the tool_use arrives; for Codex use the diff it already reports).
- Snapshots live in `/var/lib/turbo-android/snapshots/<session>/<changeId>` (root, 0600) and are pruned after 7 days or 500 MB.
- `POST /api/sessions/:id/changes/:changeId/revert` restores the snapshot (as thanh) only if the file still equals the post-change
  content; otherwise 409 with the current diff. Revert is audited.
- App: a collapsible "Đã sửa N tệp" card per turn listing files (+a −r); tap = diff viewer (reuse GitScreen diff renderer);
  buttons Hoàn tác thay đổi này / Mở trong Tệp.

## 8. Queue and schedules
- Per session queue: `POST /api/sessions/:id/queue {text, attachments?}` adds a prompt that runs automatically when the session is
  idle; `GET/DELETE /api/sessions/:id/queue[/:itemId]`, reorder with `PATCH {order:[ids]}`. Pause/resume a queue.
- Schedules: `POST /api/schedules {sessionId|newSession:{agent,cwd,model}, text, at (ISO) | cron (5-field), enabled,
  onlyIfLimitBelow?: {agent, percent}}` stored in `/var/lib/turbo-android/schedules.json`; the daemon timer starts them (local time
  Asia/Ho_Chi_Minh), records last run/result, survives restarts, skips with a logged reason when the agent's newest limit
  snapshot is above `onlyIfLimitBelow` (use the claude/codex limit snapshots from v3/v4). `GET/PATCH/DELETE /api/schedules[/:id]`,
  `POST /api/schedules/:id/run` (run now).
- App: in Chat, a "Xếp hàng" toggle on the send button (long-press send = add to queue) and a queue strip above the composer
  (drag to reorder, remove). New "Lịch chạy" page inside Cài đặt hub (or a clock icon in the Chat header): list, create (date/time
  picker or presets "Mỗi đêm 02:00", "Khi hạn mức reset"), toggle, run now, last result with link to the session.

## 9. Live preview of local web apps
- Daemon: `GET /api/ports` exists (v3). Add `GET /api/preview/:port/*` reverse proxy for 127.0.0.1 ports owned by thanh only
  (reject root-owned and the daemon's own ports 8765, CDP 9222/9224), passing HTML/JS/CSS/WebSocket (HMR) through; no auth headers
  forwarded to the target.
- App: "Xem trước" page (from Mức dùng ports list, from Terminal when a line like `Local: http://localhost:5173` appears, and from
  the Command palette): Android WebView with address bar (port + path), reload, open in external browser, device width presets
  (phone 390, tablet 820, full), auto-reload toggle that reloads when the agent finishes a turn that changed files in this project.

## Tests
Node tests for diff/snapshot/revert (including the 409 path and path confinement), queue ordering and auto-run, schedule timing
(fake clock), limit gating, proxy allow/deny rules. App compiles with existing deps (WebView is in the platform SDK).
