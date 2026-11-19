# Turbo Android v0.6 Daemon API Contract

Base URL: `http://127.0.0.1:8765`  
Authentication: `Authorization: Bearer <appToken>` (from `/var/lib/turbo-android/token`).

This document freezes the v0.6 backend contract for **Permission Modes**, **Models & Thinking Effort**, and **Auto-compact** across all four agents (`claude`, `codex`, `agy`, `opencode`).

---

## 1. Settings (`GET /api/settings`, `PATCH /api/settings`)

### Response / Patch Fields

```json
{
  "approvalLevel": "easy",
  "permissionMode": "auto",
  "autoCompact": {
    "enabled": true,
    "percent": 75
  },
  "autoCompactByAgent": {
    "claude": { "enabled": true, "percent": 80 }
  },
  "browserEnabled": false,
  "defaultAgent": "claude",
  "defaultCwd": "/home/thanh",
  "notifyOnDone": true
}
```

- **`permissionMode`**: `"manual" | "accept-edits" | "plan" | "auto" | "bypass"` (default `"auto"`).
  - Backward compatibility: legacy `approvalLevel: "easy"` maps to `"auto"`, and `approvalLevel: "strict"` maps to `"manual"`.
- **`autoCompact`**: `{ "enabled": boolean, "percent": 50 | 60 | 70 | 75 | 80 | 85 | 90 | 95 }` (default `{ "enabled": true, "percent": 75 }`).
  - Any `percent` outside `[50, 60, 70, 75, 80, 85, 90, 95]` or non-boolean `enabled` is rejected with `400`.
- **`autoCompactByAgent`**: optional object mapping agent IDs (`"claude" | "codex" | "agy" | "opencode"`) to `{ "enabled": boolean, "percent": number }` (or `null` in `PATCH` to clear an agent override).

---

## 2. Agents, Models & Effort (`GET /api/agents`, `PATCH /api/agents/:id`, `POST /api/agents/:id/models/refresh`)

### `GET /api/agents`

Returns all 4 agents with rich model metadata (`models`), flat compatibility IDs (`modelIds`), `defaultModel`, and `defaultEffort` (cached for 10 minutes):

```json
[
  {
    "id": "claude",
    "name": "Claude Code",
    "installed": true,
    "available": true,
    "version": "2.1.112",
    "loggedIn": true,
    "authKind": "subscription",
    "models": [
      {
        "id": "default",
        "label": "Mặc định (theo tài khoản)",
        "efforts": ["low", "medium", "high", "xhigh", "max"],
        "defaultEffort": "high",
        "isDefault": true
      },
      {
        "id": "opus",
        "label": "Claude Opus 5.5",
        "efforts": ["low", "medium", "high", "xhigh", "max"],
        "defaultEffort": "xhigh",
        "isDefault": false
      },
      {
        "id": "sonnet",
        "label": "Claude Sonnet 5.5",
        "efforts": ["low", "medium", "high", "xhigh", "max"],
        "defaultEffort": "high",
        "isDefault": false
      },
      {
        "id": "haiku",
        "label": "Claude Haiku 5.5",
        "efforts": ["low", "medium", "high"],
        "defaultEffort": "medium",
        "isDefault": false
      }
    ],
    "modelIds": [
      "default",
      "opus",
      "sonnet",
      "haiku",
      "claude-opus-5-5",
      "claude-sonnet-5-5",
      "claude-haiku-5-5",
      "claude-fable-5-2"
    ],
    "defaultModel": "default",
    "defaultEffort": "high"
  }
]
```

### `POST /api/agents/:id/models/refresh`

Invalidates the 10-minute model cache for `:id` (`"claude" | "codex" | "agy" | "opencode"`) and returns the refreshed agent entry (`200`).

### `PATCH /api/agents/:id`

Updates per-agent defaults in `/var/lib/turbo-android/agents.json`:

- **Request body**: `{ "defaultModel"?: string, "defaultEffort"?: string }`
- Validates that `defaultEffort` (when non-empty) is supported by the model's `efforts` (returns `400` if unsupported).
- **Response (`200`)**:

```json
{
  "id": "claude",
  "defaultModel": "sonnet",
  "defaultEffort": "high"
}
```

---

## 3. Sessions (`POST /api/sessions`, `PATCH /api/sessions/:id`, `GET /api/sessions`)

### Session Summary Shape

Returned by `GET /api/sessions`, `GET /api/projects` (`sessions[]`), `POST /api/sessions`, and `PATCH /api/sessions/:id`:

```json
{
  "id": "5c14f8a1-6b88-4f2d-9f88-2a1d3e4f5a6b",
  "agent": "agy",
  "title": "Phiên mới",
  "cwd": "/home/thanh/project",
  "model": "gemini-4-argon",
  "effort": "high",
  "permissionMode": "auto",
  "autoCompact": {
    "enabled": true,
    "percent": 75
  },
  "state": "idle",
  "pinned": false,
  "createdAt": "2026-11-19T06:00:00.000Z",
  "updatedAt": "2026-11-19T06:01:00.000Z",
  "messageCount": 2
}
```

- **`POST /api/sessions`**:
  - Accepts `{ agent?, cwd?, title?, model?, effort?, permissionMode?, autoCompact? }`.
  - Defaults `model` and `effort` to the agent's `defaultModel` and `defaultEffort` when omitted.
  - Defaults `permissionMode` and `autoCompact` to `null` (follow global/per-agent settings) when omitted.
- **`PATCH /api/sessions/:id`**:
  - Accepts `{ title?, pinned?, model?, effort?, permissionMode?, autoCompact? }`.
  - `permissionMode: null | "" | "default"` clears the session override so it follows `settings.permissionMode`.
  - `autoCompact: null` clears the session override so it follows `settings.autoCompactByAgent[session.agent] ?? settings.autoCompact`.
  - `effort` is validated against the model's `efforts` (known models) or the agent's effort set (custom user-typed models); unsupported values return `400`.
  - Changes to `permissionMode`, `model`, or `effort` apply **live** on `agy` (`session/set_mode` / `session/set_model`) and on the **next turn** for `claude`, `codex` (respawning with `--resume` / `thread/resume`), and `opencode`.
- **Persistence**: `model`, `effort`, `permissionMode`, and `autoCompact` are persisted in the session `.jsonl` `_meta` record and restored on daemon startup.

---

## 4. Compaction (`POST /api/sessions/:id/compact` & SSE Events)

### `POST /api/sessions/:id/compact`

Manually triggers context compaction on an idle session.

- Returns `404` if the session does not exist.
- Returns `409` if the session is currently running, compacting, or waiting on a pending approval.
- **Response (`200`)**:

```json
{
  "ok": true,
  "before": 164000,
  "after": 42000
}
```

*(When the agent does not report post-compaction tokens immediately, `after` is omitted; on `agy` when `available_commands_update` does not advertise `compact`, returns `{ "ok": false, "skipped": true }`.)*

### Automatic Compaction & SSE Events (`GET /api/sessions/:id/events`)

Effective auto-compact configuration for a session:

```text
session.autoCompact ?? settings.autoCompactByAgent?.[session.agent] ?? settings.autoCompact ?? { enabled: true, percent: 75 }
```

When a `result` event reports `contextTokens` and `contextWindow` such that `contextTokens / contextWindow * 100 >= percent` and `enabled === true` (and no approval is pending, and the session has not already compacted since the last user turn):

1. Status event transitions to `"compacting"` before any queued turn drains:
   ```json
   {
     "seq": 12,
     "ts": "2026-11-19T06:05:00.000Z",
     "session": "5c14f8a1-6b88-4f2d-9f88-2a1d3e4f5a6b",
     "type": "status",
     "state": "compacting",
     "detail": "Đang thu gọn ngữ cảnh (82% ≥ 75%)"
   }
   ```
2. Compaction event is emitted on completion:
   ```json
   {
     "seq": 13,
     "ts": "2026-11-19T06:05:02.000Z",
     "session": "5c14f8a1-6b88-4f2d-9f88-2a1d3e4f5a6b",
     "type": "compacted",
     "before": 164000,
     "after": 42000
   }
   ```
3. Status event returns to `"idle"` (which then drains the next queued message if any):
   ```json
   {
     "seq": 14,
     "ts": "2026-11-19T06:05:02.010Z",
     "session": "5c14f8a1-6b88-4f2d-9f88-2a1d3e4f5a6b",
     "type": "status",
     "state": "idle",
     "detail": "Hoàn tất"
   }
   ```

---

## 5. Per-Agent CLI & RPC Mapping Summary

| Agent | Permission Mode | Model & Effort | Auto-Compact |
|---|---|---|---|
| **Claude Code** | `--permission-mode default\|acceptEdits\|plan\|bypassPermissions` + `evaluatePolicy(..., { mode })` on `control_request` | `--model <model>` (when `!== "default"`), `--effort <low\|medium\|high\|xhigh\|max>` | Env `CLAUDE_AUTOCOMPACT_PCT_OVERRIDE=<percent>`, `DISABLE_AUTO_COMPACT=1` when disabled; fallback `/compact` via stream-json stdin |
| **Codex** | `approval_policy` + `sandbox_mode` (`on-request`/`danger-full-access`, `untrusted`/`read-only` for `plan`, `never`/`danger-full-access` for `bypass`) + `generateCodexRules(mode)` | `-c model="<id>"`, `-c model_reasoning_effort="<effort>"`, `model` on `thread/start` & `thread/resume`, `model` + `effort` on `turn/start` | `-c model_auto_compact_token_limit=<floor(percent * contextWindow / 100)>` when `contextWindow` is known; fallback RPC `thread/compact/start` `{ threadId }` |
| **Antigravity (`agy`)** | ACP `session/set_mode` (`default\|accept-edits\|plan\|auto`) + `bypass` auto-allows `session/request_permission` (`allow_once`) after hard-rule check | Grouped base IDs + efforts (`low\|medium\|high\|xhigh`) joined as `<base>-<effort>` in ACP `session/set_model` | ACP `session/prompt` `"/compact"` only when `available_commands_update` lists `compact` |
| **OpenCode** | `permission` in `OPENCODE_CONFIG_CONTENT` (`{ edit, bash }`) and `permission` ruleset on `POST /session` + `evaluatePolicy(..., { mode })` on `permission.asked` | `model: { providerID, modelID }` and `variant: "<effort>"` on `POST /session/:id/prompt_async` | `compaction: { auto: <enabled> }` in `OPENCODE_CONFIG_CONTENT`; fallback `POST /session/:id/summarize` `{ providerID, modelID, auto }` |
