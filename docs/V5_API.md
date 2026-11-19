# V5 daemon contract

All routes require the **app** bearer token. The MCP token cannot use them (HTTP
403). Errors are always `{ "error": "message" }` (HTTP 409 revert conflicts also
include `{ "path": "...", "changeId": "...", "diff": "..." }`). Unsupported
routes or methods return 404. Validation errors are 400, unauthorized requests
401, forbidden/symlink/hardlink paths or blocked/unowned preview ports 403,
missing sessions/changes/queue items/schedules 404, stale revert conflicts 409,
oversized files 413, upstream preview failures 502, and worker timeouts 504.

All project file operations (pre-edit snapshots, post-edit reads, and reverts),
Codex rollout log reads (`~/.codex/sessions/**/rollout-*.jsonl`), and port
ownership checks (`ss -H -ltnp` + `/proc/<pid>/status`) run in the unprivileged
worker as user `thanh` (UID 10297 on Linux), never root.

## 1. Agent file changes, snapshots and revert (Section 7)

### Session SSE `file_change` event

When an agent edits a file inside the session's project root (`session.cwd`),
the adapter snapshots the target file as `thanh` when the edit `tool_use`
arrives (`Edit`, `Write`, `MultiEdit`, `NotebookEdit` in Claude; `fileChange` /
`file_change` items in Codex; `write_file`, `edit_file`,
`replace_file_content`, `multi_replace_file_content` in Antigravity `agy`) and
emits a `file_change` event on the session stream immediately after the
corresponding `tool_result`:

```ts
type FileChangeEvent = {
  seq: number;
  ts: string;
  session: string;
  type: 'file_change';
  path: string;     // project-relative path using '/'
  changeId: string; // e.g. "chg_a1b2c3d4e5f6"
  diff: string;     // unified diff against the pre-change snapshot (or Codex's reported diff)
  added: number;    // count of '+' lines (excluding '+++')
  removed: number;  // count of '-' lines (excluding '---')
  tool: string;     // 'Edit' | 'Write' | 'MultiEdit' | 'NotebookEdit'
};
```

### Snapshot storage and pruning

- Snapshots are persisted at
  `/var/lib/turbo-android/snapshots/<session>/<changeId>` (root-owned, mode
  `0600`, directory mode `0700`).
- Each record stores `changeId`, `sessionId`, `path`, `tool`, `createdAt`,
  `beforeExists`, `beforeBase64`, `afterExists`, `afterBase64`, `diff`, `added`,
  and `removed`.
- Snapshots older than **7 days** or exceeding **500 MiB** total across all
  sessions (oldest first) are pruned automatically when saving snapshots.

### Revert endpoint

| Method and route | Request | Response |
| --- | --- | --- |
| POST `/api/sessions/:id/changes/:changeId/revert` | `{}` | `{ok:true, path:string, changeId:string, restored:'written'\|'deleted'}` |

- Verifies project confinement (`projectRoot` and `confined`), rejecting
  traversal, symlinks, and hardlinked files with HTTP 403.
- Compares the current file on disk (read as `thanh`) with the recorded
  post-change content (`afterExists` / `afterBase64`).
- If the file matches the post-change content, atomically restores the
  pre-change content (`beforeBase64`), or deletes the file if
  `beforeExists === false`.
- If the file was modified (or created/deleted) after the agent edit, refuses
  with **HTTP 409**:
  ```json
  {
    "error": "File has changed since the agent edit",
    "path": "src/app.js",
    "changeId": "chg_...",
    "diff": "--- a/src/app.js\n+++ b/src/app.js\n@@ ... @@\n..."
  }
  ```
- Every revert attempt is recorded in the hash-chained audit log with
  `type: "file_revert"`.

## 2. Per-session queue and schedules with limit gating (Section 8)

### Per-session queue

| Method and route | Request | Response |
| --- | --- | --- |
| GET `/api/sessions/:id/queue` | — | `{paused:boolean, items:QueueItem[]}` |
| POST `/api/sessions/:id/queue` | `{text?:string, attachments?:string[], paused?:boolean}` | `QueueItem & {item:QueueItem, paused:boolean, items:QueueItem[]}` |
| PATCH `/api/sessions/:id/queue` | `{order?:string[], paused?:boolean}` | `{ok:true, paused:boolean, items:QueueItem[]}` |
| POST `/api/sessions/:id/queue/pause` | `{}` | `{ok:true, paused:true, items:QueueItem[]}` |
| POST `/api/sessions/:id/queue/resume` | `{}` | `{ok:true, paused:false, items:QueueItem[]}` |
| DELETE `/api/sessions/:id/queue/:itemId` | — | `{ok:true, paused:boolean, items:QueueItem[]}` |
| DELETE `/api/sessions/:id/queue` | — | `{ok:true, paused:boolean, items:[]}` |

```ts
type QueueItem = {
  id: string;
  text: string;
  attachments: string[];
  createdAt: string;
};
```

- `attachments` are validated as project-relative paths without traversal or
  backslashes and formatted as `@<path>` lines when the queued prompt executes.
- When a session finishes a turn (`status` transitions to `idle`) or when an
  idle session's queue is unpaused (or receives a new item while unpaused), the
  head item is popped and started automatically.
- `PATCH /api/sessions/:id/queue` with `{ order: [ids] }` reorders the queued
  items; `order` must contain each current item ID exactly once.

### Schedules

| Method and route | Request | Response |
| --- | --- | --- |
| GET `/api/schedules` | — | `{schedules:Schedule[]}` |
| GET `/api/schedules/:id` | — | `Schedule` |
| POST `/api/schedules` | `ScheduleCreate` | `Schedule` |
| PATCH `/api/schedules/:id` | `Partial<ScheduleCreate>` | `Schedule` |
| DELETE `/api/schedules/:id` | — | `{ok:true}` |
| POST `/api/schedules/:id/run` | `{}` | `Schedule & {ok:true, schedule:Schedule}` |

```ts
type ScheduleCreate = {
  sessionId?: string | null;
  newSession?: { agent: 'claude' | 'codex' | 'agy' | 'opencode'; cwd?: string; model?: string } | null;
  text: string;
  at?: string | null;   // ISO 8601 timestamp (mutually exclusive with cron)
  cron?: string | null; // 5-field cron expression evaluated in Asia/Ho_Chi_Minh (UTC+7)
  enabled?: boolean;    // default true
  onlyIfLimitBelow?: { agent?: 'claude' | 'codex' | 'agy' | 'opencode'; percent: number } | null;
};

type ScheduleResult = {
  status: 'ran' | 'skipped' | 'error';
  at: string;
  sessionId: string | null;
  reason: string | null;
};

type Schedule = {
  id: string;
  sessionId: string | null;
  newSession: { agent: string; cwd: string; model?: string } | null;
  text: string;
  at: string | null;
  cron: string | null;
  enabled: boolean;
  onlyIfLimitBelow: { agent: string; percent: number } | null;
  createdAt: string;
  updatedAt: string;
  lastRunAt: string | null;
  lastStatus: 'ran' | 'skipped' | 'error' | null;
  lastReason: string | null;
  lastSessionId: string | null;
  lastResult: ScheduleResult | null;
};
```

- Persisted atomically in `/var/lib/turbo-android/schedules.json` (root-owned,
  mode `0600`) and reloaded on daemon startup.
- Cron expressions use 5 fields (`minute hour dayOfMonth month dayOfWeek`)
  evaluated in `Asia/Ho_Chi_Minh` local time (`UTC+07:00`). One-shot `at`
  schedules disable themselves after firing at `now >= Date.parse(at)`.
- **Limit gating (`onlyIfLimitBelow`)**: reads the newest rate-limit snapshot
  for `onlyIfLimitBelow.agent`:
  - `claude`: `/var/lib/turbo-android/claude-limits.json` (`claudeLimitsFrom`)
  - `agy`: `/var/lib/turbo-android/agy-limits.json` (`agyLimitsFrom`)
  - `codex`: newest `token_count.rate_limits` in
    `~/.codex/sessions/**/rollout-*.jsonl` read as `thanh` (`codexEvents` +
    `rateLimits`)
  If any window's `usedPercent >= onlyIfLimitBelow.percent`, the run is skipped
  with `lastStatus: "skipped"`, a descriptive `lastReason`, and a
  `schedule_skipped` entry in the audit log.

## 3. Live preview reverse proxy (Section 9)

| Method and route | Target | Response |
| --- | --- | --- |
| GET/HEAD/POST/... `/api/preview/:port/*` | `http://127.0.0.1:<port>/*` | Upstream status, headers, and body stream |
| WebSocket `Upgrade` `/api/preview/:port/*` | `ws://127.0.0.1:<port>/*` | `101 Switching Protocols` bidirectional stream |

- Connects exclusively to `127.0.0.1:<port>`.
- **Always blocks** daemon and CDP ports `8765`, `9222`, and `9224` with HTTP
  403.
- Verifies that `<port>` is an active listener owned by user `thanh` (UID 10297)
  via the unprivileged worker (`listeningPorts()`); root-owned, unknown, or
  unlistening ports are rejected with HTTP 403.
- Strips `Authorization`, `Proxy-Authorization`, `Cookie`, `X-Turbo-Session`,
  and `X-Turbo-Token` before forwarding HTTP requests and WebSocket upgrades so
  daemon credentials never leak to the previewed web application.

## 4. Verification

`node --test test/*.test.mjs` includes `test/v5.test.mjs` covering:
- Unified diff, snapshot creation (`0600`), pruning by 7-day age and 500 MiB
  size cap, revert as `thanh`, 409 conflict with current diff on post-edit file
  changes, audit chain integrity, and path/symlink/hardlink confinement across
  Claude, Codex, and Antigravity (`agy`) adapters.
- Per-session queue ordering, deletion, pause/resume, attachment `@<path>`
  formatting, and automatic sequential execution on session idle.
- Schedule persistence across restarts, fake-clock evaluation for ISO `at` and
  `Asia/Ho_Chi_Minh` 5-field `cron`, `run` now, `newSession` creation, and limit
  gating for Claude, Codex, and Antigravity snapshots.
- Preview reverse proxy HTTP and WebSocket (HMR) passthrough, auth-header
  stripping, and allow/deny enforcement for `thanh`-owned vs root-owned and
  blocked ports (`8765`, `9222`, `9224`).
