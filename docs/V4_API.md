# V4 daemon contract

All routes require the **app** bearer token. The MCP token cannot use them.
Errors are always `{ "error": "message" }`. Unsupported routes/methods return
404. Validation errors are 400, forbidden/symlink paths 403, missing sessions or
paths 404, allocation conflicts 409, oversized uploads (> 20 MiB) 413, GitHub
CLI failures 422, invalid upstream CLI JSON 502, and timeouts 504.

All filesystem operations (`POST /api/sessions/:id/attachments`,
`GET /api/commands`) and GitHub CLI executions (`gh pr ...`) run as user `thanh`
(UID 10297 on Linux), never root.

## 1. Attachments

| Method and route | Request | Response |
| --- | --- | --- |
| POST `/api/sessions/:id/attachments` | `{name:string, mime?:string, dataBase64:string}` | `{path:string, name:string, mime:string, size:number}` |
| POST `/api/sessions/:id/messages` | `{text?:string, attachments?:string[]}` | 202 `{ok:true, seq:number}` |

- `POST /api/sessions/:id/attachments` decodes `dataBase64` (capped at 20 MiB
  decoded bytes; HTTP 413 above the limit) and saves the file as `thanh` into
  `<session cwd>/.turbo-uploads/<yyyymmdd-hhmmss>-<safe name>`.
- `name` must be a single filename without `..`, `/`, `\`, drive prefixes or
  control characters. `<session cwd>` and `.turbo-uploads` are validated with
  `projectRoot()` and `confined()`; symlink components in either are rejected
  with HTTP 403.
- The returned `path` is relative to `<session cwd>` (e.g.
  `.turbo-uploads/20261119-041530-photo.png`).
- `POST /api/sessions/:id/messages` accepts an optional `attachments` array of
  project-relative paths (validated against traversal, absolute paths, and
  backslashes) and appends one `@<path>` line per attachment to `text` before
  emitting `user_text` and forwarding to the active adapter.

## 2. Composer commands

| Method and route | Query parameters | Response |
| --- | --- | --- |
| GET `/api/commands` | `agent?`, `cwd?`, `root?` | `{commands: SlashCommand[]}` |

```ts
type SlashCommand = {
  name: string;
  description: string;
  builtin: boolean;
  source: 'builtin' | 'user' | 'project';
};
```

- Built-in commands are always returned first: `clear`, `model`, `compact` (only
  when `agent=claude`), and `status`.
- Custom Markdown commands are read as `thanh` from `~/.claude/commands/*.md`
  (`source: "user"`) and `<cwd>/.claude/commands/*.md` (`source: "project"`).
- `name` (defaulting to the filename without `.md`) and `description` are parsed
  from YAML front matter (`--- ... ---`). Project commands override user
  commands with the same name; neither overrides built-in commands.
- `cwd` is scoped via `scope(query, 'cwd')` against known project roots;
  symlinked directories or symlinked `.md` files are never followed.

## 3. Global events SSE

| Method and route | Query / headers | Response |
| --- | --- | --- |
| GET `/api/events` | `since?` (default `0`) or `Last-Event-ID` header | `text/event-stream` |

```ts
type GlobalEvent =
  | {seq:number; type:'session_state'; id:string; state:string; title:string}
  | {seq:number; type:'approval'; id:string; sessionId:string; summary:string}
  | {seq:number; type:'turn_done'; sessionId:string; title:string; costUsd:number; durationMs:number}
  | {seq:number; type:'error'; sessionId:string; message:string};
```

- Streams events across all sessions using `id: <seq>` and `data: <JSON>`, with
  `: heartbeat` comments every 15 seconds.
- Retains a bounded in-memory replay ring of 500 events. Reconnecting with
  `?since=<seq>` (or `Last-Event-ID: <seq>`) replays all buffered events with
  `seq > since`.

## 4. GitHub Pull Requests

All GitHub PR routes resolve `(root, repo)` through `scope(values, 'repo')` and
verify an in-project `.git` directory in the worker as `thanh` before running
`gh` as `thanh` in the repository directory.

| Method and route | Request beyond `root,repo` | Response |
| --- | --- | --- |
| GET `/api/github/prs` | — | `{prs: PrSummary[]}` |
| GET `/api/github/pr` | `number` (positive integer) | `PrDetail` |
| POST `/api/github/pr` | `{title:string, body?:string, base?:string, draft?:boolean}` | 202 `Job` (`github.pr.create`) |
| POST `/api/github/pr/checkout` | `{number:number}` | 202 `Job` (`github.pr.checkout`) |

```ts
type PrSummary = {
  number: number; title: string; headRefName: string; state: string;
  isDraft: boolean; url: string; updatedAt: string; statusCheckRollup: unknown[];
};
type PrDetail = PrSummary & {
  baseRefName: string; body: string; author: unknown;
  reviews: unknown[]; comments: unknown[]; checks: unknown[]; files: unknown[];
};
```

- `GET /api/github/prs` runs
  `gh pr list --json number,title,headRefName,state,isDraft,url,updatedAt,statusCheckRollup`.
- `GET /api/github/pr` runs
  `gh pr view <number> --json number,title,body,headRefName,baseRefName,state,isDraft,url,updatedAt,author,reviews,comments,statusCheckRollup,files`.
- `POST /api/github/pr` and `POST /api/github/pr/checkout` start unprivileged
  `gh pr create` and `gh pr checkout` jobs tracked via `/api/jobs/:id`.

## 5. Verification

`node --test test/*.test.mjs` covers `test/v4.test.mjs` alongside existing
suites: attachment uploads, traversal and symlink escape rejection, 20 MiB cap,
`@<path>` message formatting, per-agent slash commands and front-matter parsing,
global `/api/events` SSE streaming and `since` replay, GitHub PR routes with
mocked `gh` processes, and the unprivileged `v4.mjs` worker boundary.
