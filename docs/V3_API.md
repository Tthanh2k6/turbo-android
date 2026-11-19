# V3 daemon contract

All routes require the **app** bearer token. The MCP token cannot use them.
Errors are always `{ "error": "message" }`. Unsupported routes/methods return
404. Validation errors are 400, forbidden paths 403, missing paths 404, existing
destinations/stale saves/terminal capacity 409, oversized input 413, unsupported
image types 415, Git command failures 422, input backpressure 429, timeouts 504.

## Project selection and paths

Pass `root` (absolute project directory) as a query parameter on file GET/DELETE
and Git GET requests, or in the JSON body on writes and terminal creation.
If omitted, it defaults to `/api/settings.defaultCwd`. There is no server-wide
mutable "current project": the app should send the selected root each time.

File `path`, `from`, `to` and Git `paths` are **relative to root/repo**, use `/`,
and are returned in that form. Empty string means the root for tree, repo
selection, or terminal cwd. Root itself cannot be renamed/deleted/overwritten.
Traversal components, absolute file paths, backslashes, drive prefixes and
symlink components are rejected. Tree shows symlinks as entries but opening,
editing, renaming or deleting through them is refused. Root itself must not
contain symlink components. Save refuses hardlinked files. Search skips links.

`repo` and terminal `cwd` may be relative to `root`. Absolute `repo`/`cwd` are
accepted only inside the explicit root, or inside a known project (settings
default, added project, session cwd) when root is omitted. They cannot redefine
an explicit root. Register projects through the existing v2 API.

Times: `mtime`/`expectedMtime` are numeric Unix **milliseconds**; preserve the
returned precision. All other dates/times are ISO 8601 UTC strings. Usage days
are UTC calendar days, including today. JSON schemas below use `?` for optional
properties and `|` for alternatives; those marks are not literal JSON.

## Files

| Method and route | Request beyond `root` | Response |
| --- | --- | --- |
| GET `/api/files/tree` | `path` (default `""`) | `{path, entries: FileEntry[]}` |
| GET `/api/files/content` | `path` | `Content` |
| GET `/api/files/raw` | `path` | Image bytes, **not JSON**; PNG/JPEG/WebP/GIF/SVG MIME type |
| PUT `/api/files/content` | `{path, text, expectedMtime}` | `Content` (new mtime; 409 leaves file unchanged) |
| POST `/api/files` | `{path, type:"file"|"dir"}` | 201 `{ok:true, path}` |
| POST `/api/files/rename` | `{from, to}` | `{ok:true, path}` (destination path) |
| DELETE `/api/files` | `path`, `permanent=true|false` (default false) | `{ok:true, path, trashedTo:string|null}` |
| GET `/api/files/search` | `q`, `mode=name|content` (default name) | `{hits: SearchHit[], truncated:boolean}` |

```ts
type FileEntry = {
  name: string; path: string; type: 'dir' | 'file' | 'symlink';
  size: number; mtime: number; gitStatus?: string;
};
type Content = {path:string; size:number; mtime:number} & (
  {encoding:'utf8'; text:string} | {encoding:'binary'}
);
type SearchHit = {path:string} | {path:string; line:number; column:number; text:string};
```

Text editing is capped at 2 MiB of UTF-8. Larger/invalid UTF-8/NUL-containing
files return `encoding:"binary"` without `text`. Raw images are capped at 32 MiB
(413 above the limit) and carry `nosniff` and a sandbox CSP. They are bounded in
the worker before delivery. Tree is one level, directories first, hidden names
last within each type. Git status is optional when the project is not a repo.
Search is case-insensitive **literal** matching, up to 200 hits (1-based line
and column), excludes `.git`, `node_modules`, `.turbo-trash`, and scans at most
20,000 entries/30 levels. Content snippets are capped at 2,000 characters.
Deletion defaults to a unique path under `.turbo-trash/`; permanent deletion
requires the explicit flag. The app owns both confirmation prompts.

## Git

Git requests accept `repo` (default `""`, relative to project). Git metadata
must be an actual in-project `.git` directory; external gitdir/worktree pointers
are rejected. Git receives argument arrays and literal pathspecs, never shell
interpolation. Hooks, external diff/textconv and signing are disabled for these
management operations. Existing Git configuration/credentials remain available.

| Method and route | Request beyond `root,repo` | Response |
| --- | --- | --- |
| GET `/api/git/repos` | `root` only; scans root plus two levels | `{repos:[{path:string,name:string}]}` |
| GET `/api/git/status` | — | `GitStatus` |
| GET `/api/git/diff` | `path?`, `staged=true|false` | JSON **string** containing unified diff (up to 1 MiB) |
| POST `/api/git/stage`, `/unstage`, `/discard` | `{paths:string[]}` | `{ok:true}` |
| POST `/api/git/commit` | `{message:string}` | `{ok:true,hash:string}` |
| GET `/api/git/log` | `limit` (1–200, default 50) | `Commit[]` (empty for an unborn branch) |
| GET `/api/git/show` | `hash` (4–64 hex chars) | JSON **string** containing commit/diff (up to 1 MiB) |
| GET `/api/git/branches` | — | `Branch[]` |
| POST `/api/git/checkout` | `{branch:string,create?:boolean}` | `{ok:true}` |
| POST `/api/git/fetch`, `/pull`, `/push` | — | 202 `Job` (existing v2 jobs API) |

```ts
type Change = {path:string; status:string; originalPath?:string};
type GitStatus = {
  branch:string; upstream:string|null; ahead:number; behind:number;
  staged:Change[]; unstaged:Change[]; untracked:Change[]; conflicts:Change[];
};
type Commit = {hash:string; subject:string; author:string; date:string; refs:string};
type Branch = {name:string; current:boolean; upstream:string|null; hash:string};
type Job = {id:string; kind:string; state:'running'|'done'|'error'; lines:string[]; urls:string[]; codes:string[]};
```

Statuses use Git letters (`M`, `A`, `D`, `R`, etc.), `?` for untracked and `U`
for conflicts. Rename records include `originalPath`. `refs` is a display
string, not an array. Discard restores tracked worktree content from the index;
it does not delete untracked files. Pull is `--ff-only`. Push uses an ephemeral
GitHub credential-helper override when `gh auth status` succeeds. Poll/cancel
jobs through `/api/jobs/:id`; no credentials are returned.

## Terminals

| Method and route | Request | Response |
| --- | --- | --- |
| POST `/api/terminals` | `{root?,cwd?,cols?:number,rows?:number}` | 201 `{id:string}` |
| GET `/api/terminals` | — | `Terminal[]` |
| GET `/api/terminals/:id/stream` | `since` seq (default 0), or `Last-Event-ID` header | SSE described below |
| POST `/api/terminals/:id/input` | `{data:string}` (raw text/control chars; no automatic newline) | `{ok:true}` |
| POST `/api/terminals/:id/resize` | `{cols:number,rows:number}` | `{ok:true}` |
| DELETE `/api/terminals/:id` | — | `{ok:true}` |

```ts
type Terminal = {
  id:string; cwd:string; cols:number; rows:number; state:'running'|'exited';
  createdAt:string; lastActivityAt:string; seq:number;
};
type TerminalEvent =
  | {type:'output'; seq:number; data:string} // base64 BYTES; incremental UTF-8 decode
  | {type:'exit'; seq:number; code:number|null; reason:string}
  | {type:'reset'; seq:number}; // replay gap: clear the renderer before replay
```

SSE uses `id: <seq>` and `data: <JSON>`; heartbeat lines start with `:`. Resume
with the last applied sequence. Output events are at most 16 KiB before base64;
the replay ring retains at most 1,000 events/1 MiB. Slow subscribers disconnect
and can resume. Exit closes the SSE stream. Finished terminals remain in the
bounded in-memory list (up to 24 total); restart does not resume them.

Default dimensions are 80×24; allowed sizes 2–500. Maximum four running shells;
30 minutes without input/output/resize ends a shell. SSE keepalives do not reset
idle time. Input is capped at 64 KiB/request. Start/stop alone are audited, never
keystrokes/output. Production uses util-linux `script -qfec` with `bash -l`,
`TERM=xterm-256color` and `COLUMNS/LINES`; resizing uses `stty -F` against the
slave PTY (best effort). If script is absent, the Python3 standard-library PTY
broker supplies native window resizing. No approval gate is added.

## Usage and daily tools

GET `/api/usage?range=today|7d|30d` (default `7d`) returns:

```ts
type Tokens = {input:number; output:number; cache:number};
type Usage = {generatedAt:string; agents:Array<{
  id:string; source:string;
  limits:Array<{label:string; usedPercent:number; resetsAt:string|null; windowMinutes?:number}>;
  tokens:Tokens; costUsd?:number; turns:number;
  byDay:Array<{date:string; tokens:Tokens; turns:number; costUsd?:number}>;
  byModel:Array<{model:string; tokens:Tokens}>;
  note:string;
}>};
```

Cache lasts 60 seconds per range; concurrent requests share one calculation.
Vendor IDs are `claude`, `codex`, `gemini`, `opencode`. Additional cards named
`turbo-android:<agent>` show daemon session counters. **Do not add vendor and
daemon cards together**: their observations overlap. Costs are omitted when
unknown; recorded zero costs remain zero. Empty limits mean unavailable, not
unlimited. CLI aggregate fallback may have no day/model breakdown or turn data
(see `note`). Missing histories produce empty counters and a note.

Sources: Codex `token_count` cumulative deltas and newest local rate-limit
snapshot; Claude deduplicated assistant usage per message/model/day; Gemini
`session-*.json` chat token counters; OpenCode JSON message storage, falling
back to `opencode stats --days` only when installed CLI help supports it.
The checked-in Codex app-server help does not expose a rate-limit RPC method,
so none is guessed. Auth files/tokens and undocumented web APIs are not read.
The daemon reads its own protected session JSONL separately; vendor reads and
CLI commands run in the unprivileged worker.

| Route | Exact response schema |
| --- | --- |
| GET `/api/system` | `{generatedAt:string,source:string,cpu:{logicalCpus:number,usagePercent:number\|null,loadAverage:number[]},memory:{totalBytes:number,availableBytes:number},storage:[{path:string,totalBytes:number\|null,availableBytes:number\|null}],battery:{percent:number\|null,temperatureC:number\|null},uptimeSeconds:number,note:string}` |
| GET `/api/ports` | `{ports:[{host:string,port:number,pids:number[],url:string}],source:string,note:string}` |

System storage entries are `/data` and `/sdcard`. CPU is sampled over 100 ms;
battery uses readable sysfs only (no device command). Null means unavailable.
Ports require process ownership verified through `/proc/<pid>/status` for the
worker UID; root/unknown owners are excluded. URLs use `127.0.0.1`. These routes
do not open a browser. The command palette remains an app concern.

## Verification boundaries

`node --test test/*.test.mjs` includes real temporary Git repositories, file and
junction escape checks, all v3 HTTP routes, worker boundary mocks, fake PTYs,
usage history fixtures and port ownership parsing. On Windows, normal local
file/Git helpers run under the development user, matching v2; injected worker
tests verify the production request boundary. On Linux, v3 workers refuse any
UID other than the provisioned `thanh` UID (10297), including root.

Device-only verification still required: real util-linux/Python PTY lifecycle
and resizing, Linux UID/group setup, CLI credential helpers, and availability
of vendor usage logs/sysfs/proc counters. No device command, adb, app build or
commit is part of this implementation task.
