# Brief: turbo-android Việc 1.4, Gemini CLI + opencode adapters (night 19-11)

Do not use any terminal tools; the PM runs tests and deploys.

Read: THIET_KE.md section 2.3 C/D and section 9 "Việc 1.4", docs/ADAPTERS.md, daemon/adapters/base.mjs, claude.mjs, codex.mjs
(follow the same structure and the same normalized events), and the REAL help text from the tablet:
docs/cli-help/gemini.txt (gemini 0.68.0) and docs/cli-help/opencode.txt, opencode-serve.txt, opencode-run.txt (opencode 1.19.6).
Only use flags that appear in those files. Where the protocol detail is not in the help text, write it down in docs/ADAPTERS.md as an
open question instead of guessing silently.

1. daemon/adapters/gemini.mjs: run Gemini CLI non-interactively with JSON streaming output if gemini.txt offers it
   (look for an output-format / stream option), resume by session id if offered, approval mode mapped to our policy
   (prefer the mode that asks or that only auto-accepts edits; never the "yolo" style flag). Map its events to our normalized events.
   Attach our Android MCP server if gemini supports MCP config through settings or flags (check gemini.txt); otherwise document it.
2. daemon/adapters/opencode.mjs: start `opencode serve` (port from opencode-serve.txt flags, bind 127.0.0.1 only) once per daemon,
   create a session over its HTTP API, send messages, read its SSE event stream, answer its permission requests through our
   approval flow, stop the server after 15 minutes idle. If the HTTP routes are not in the help text, implement against the routes
   described in NGHIEN_CUU.md section 4.4 and list them as "to verify on device" in docs/ADAPTERS.md.
3. Register both in the adapter registry used by POST /api/sessions and /api/health (loggedIn already exists).
   Not logged in -> one clear Vietnamese error event, same as Codex.
4. Tests: test/adapters-gemini-opencode.test.mjs with fake streams / a fake local HTTP+SSE server (node:http), covering a text turn,
   one approval (allow + deny), STOP, not-logged-in. Keep all existing tests unchanged and green
   (node --test test/backend.test.mjs test/security.test.mjs test/type-text-unicode.test.mjs test/adapters.test.mjs).

Node 22, zero npm deps, ESM, LF. Do not touch app/. At the end list changed files and the open protocol questions.
