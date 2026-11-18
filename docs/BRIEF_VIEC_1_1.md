# Brief: turbo-android Việc 1.1 (security), night 19-11

Read THIET_KE.md section 7 and section 9 "Việc 1.1", SPEC_DEMO.md, and the code in daemon/, mcp/, scripts/, test/.
The demo runs on the owner's rooted tablet. Keep every existing behaviour and test green.

## Problem (real, found in review)
The single daemon token sits in /opt/turbo-android/mcp.json, readable by user `thanh` (the agent's user).
An agent that gets one Bash command approved can read it and call POST /api/approvals/:id to approve its own root commands.

## Do
1. Two tokens in daemon/turbo-android-d.mjs:
   - appToken: /etc/turbo-android/token (root 600, already exists). Accepted on every /api/* route.
   - mcpToken: random per daemon start (crypto.randomBytes), never written to a file readable by thanh.
     Pass it to the MCP server through the Claude child env (TURBO_ANDROID_TOKEN) instead of mcp.json; mcp.json keeps only
     the URL. Check: does Claude Code pass the parent env to MCP servers it spawns? If unsure, write a per-session mcp config
     file with mode 600 owned by root and pass `--mcp-config` path... that would not be readable by thanh either, so prefer env.
     Document the choice in a code comment.
   - mcpToken is accepted ONLY on POST /internal/tool. Any other route with mcpToken -> 403 + audit entry "mcp_token_forbidden".
   - scripts/install.sh: stop writing the token into mcp.json.
2. Header X-Turbo-Session from the MCP server (session id passed via env TURBO_SESSION_ID) instead of guessing the active session.
3. isPathInsideCwd: resolve realpath of the nearest existing parent before the prefix check (symlink escape).
4. Audit log daemon/audit-log.mjs: append-only JSONL /var/log/turbo-android/audit.jsonl, each line {seq, ts, type, session, tool, decision, by, summary, prevHash, hash}
   with hash = sha256(prevHash + canonical JSON of the rest). Log: approval requested/resolved, policy deny, tool executed (name + summary only, no screenshots),
   forbidden token use. verifyAuditChain() returns {valid:true} or {valid:false, brokenAtSeq}. GET /api/audit/verify (appToken only).
5. Deny zones daemon/deny-zones.mjs: before screenshot, ui_tree, tap, swipe, type_text, check the foreground package (current_app logic).
   If it matches banking/wallet patterns (reuse the existing hard-deny list), VNeID (com.vnid / package contains "vneid"), or
   me.weishu.kernelsu / com.rifsxd.ksunext (KernelSU managers) -> refuse with a clear Vietnamese message. In ui_tree output, nodes with
   password="true" show text as "••••" and type_text refuses when the focused node is a password field (best effort from the last ui_tree).
6. Tests: test/security.test.mjs with node:test, no device: (1) mcpToken on POST /api/approvals/x -> 403, appToken -> not 403;
   (2) symlink inside cwd pointing outside -> Write is 'ask' (create a temp dir with fs.symlinkSync; skip the test on Windows if symlink creation fails);
   (3) password node masked in parseUiTreeXml and type_text refused; (4) editing one middle line of an audit file -> verifyAuditChain reports that seq;
   (5) deny zone refuses tap when the injected runner reports a banking package in focus.
   Keep test/backend.test.mjs green (update only assertions that the spec change forces, and say which).

Node 22, zero npm deps, ESM, LF line endings. Do not touch the app/ folder. Do not run anything on a device; the PM deploys.
At the end print the list of changed files and how to verify each point.
