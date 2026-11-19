# Brief: replace the Gemini CLI agent with Antigravity CLI (agy) over ACP

Owner decision 19/11/2026 11:1x: Google stopped Gemini CLI for personal accounts (IneligibleTierError), but the Antigravity CLI
(`agy`, ARM64 build at /home/thanh/.local/bin/agy, v1.5.12) runs on the tablet and is logged into the owner's Ultra account
(Gemini 4 Neon/Carbon/Argon/Hydrogen, Claude 5.5, GPT-OSS). Remove the `gemini` agent everywhere and add an `agy` agent.

## Protocol: `agy acp` (Agent Client Protocol, JSON-RPC 2.0, one JSON object per line on stdin/stdout)
A real transcript from agy 1.5.12 is in docs/cli-help/agy-acp/transcript.jsonl (`->` = client to agy, `<-` = agy to client).
- `initialize {protocolVersion:1, clientCapabilities:{fs:{readTextFile:false,writeTextFile:false}, terminal:false}}` ->
  `{protocolVersion, agentCapabilities:{loadSession:true, promptCapabilities:{image:true, embeddedContext:true},
  sessionCapabilities:{resume,close,load,list}, _meta:{antigravity:{systemPrompt:{append:true}}}}, authMethods:[...]}`.
- `session/new {cwd, mcpServers:[{name, command, args:[], env:[{name,value}]}]}` -> `{sessionId, models:{availableModels:[{modelId,name}],
  currentModelId}, modes:{currentModeId:"default", availableModes:[default, accept-edits, auto, plan]}, configOptions, _meta}`.
- Resume: `session/load {sessionId, cwd, mcpServers}` (capability loadSession) or `session/resume`; store the agy sessionId in
  `session.vendorSessionIds.agy`.
- Model / mode: use `session/set_model {sessionId, modelId}` and `session/set_mode {sessionId, modeId}` (standard ACP; verify the
  names against the transcript's configOptions/_meta and fall back gracefully if agy answers method-not-found).
- `session/prompt {sessionId, prompt:[{type:"text", text}]}` (images: `{type:"image", mimeType, data(base64)}`) -> when the turn
  ends: `{stopReason:"end_turn"|..., usage:{inputTokens, outputTokens, cachedReadTokens, thoughtTokens, totalTokens}}`.
- Notifications `session/update {sessionId, update:{sessionUpdate, ...}}` seen: `agent_message_chunk {content:{type:"text",text}}`,
  `agent_thought_chunk` (do not show as answer text; may show as a dim "thinking" line), `tool_call {toolCallId, name, args}`,
  `tool_call_update {toolCallId, status?, ...}`, `usage_update {used, size}` (context meter), `session_info_update {title}`,
  `available_commands_update {availableCommands:[{name,description}]}` (feed the "/" menu later).
- Permission requests from agy: request `session/request_permission {sessionId, toolCall, options:[{optionId, name, kind:
  "allow_once"|"allow_always"|"reject_once"|"reject_always"}]}` -> reply `{outcome:{outcome:"selected", optionId}}` or
  `{outcome:{outcome:"cancelled"}}`. Route it through the same approval sheet / policy as Claude and Codex (daemon/agent-policy.mjs,
  pendingApprovals, approval timeout -> reject). Easy level: allow edits inside the project; commands go to the owner.
- STOP: send notification `session/cancel {sessionId}`, then kill the process group if it does not end within 3 s.

## Daemon work
- New `daemon/adapters/agy.mjs` modelled on daemon/adapters/codex.mjs (long-lived JSON-RPC child per session, spawned as thanh via
  spawnAsThanh with PATH including /home/thanh/.local/bin). Map events to the existing event types: assistant_text (partial true for
  chunks, a final partial:false with the full text at end_turn), tool_use / tool_result, status, result {costUsd:0, durationMs,
  numTurns:1, inputTokens, outputTokens, contextTokens:used, contextWindow:size}, error. Append the turbo-android system prompt via
  the systemPrompt append capability if available, else prepend once to the first prompt.
- The android MCP server (and enabled registry servers for agent "agy") go in `mcpServers` of session/new (env as [{name,value}],
  include TURBO_ANDROID_TOKEN like the other adapters).
- Replace `gemini` with `agy` in: agent lists (AGENT_IDS, NAMES "Antigravity (agy)", PACKAGES: none — agy updates itself with
  `agy update`, so install/update jobs run `agy update` as thanh; login job runs `agy` in a pty and the job captures the URL and
  accepts the pasted code), models: from session/new availableModels (cache 10 min) with default "gemini-4-argon-medium",
  login detection: `/home/thanh/.gemini/antigravity-cli/antigravity-oauth-token` exists, usage card "agy" (tokens from our own
  session records; no plan % available), MCP registry agent names, skills roots (agy skills live in ~/.gemini/antigravity-cli/builtin
  and plugin dirs; list read-only), tests.
- Delete daemon/adapters/gemini.mjs and its tests; old sessions with agent "gemini" stay readable but cannot send (clear error
  "Gemini CLI đã ngừng cho tài khoản cá nhân, hãy mở phiên mới với Antigravity").

## Tests
test/adapters-agy.test.mjs with a fake ACP agent (a small Node script speaking the transcript's protocol): full turn, permission
allow and deny, cancel/STOP, resume via session/load, model change, error when agy is not logged in. Keep all existing tests green
(update the ones that referenced gemini).

## App (Kotlin) — small
Replace the Gemini entries/labels/colours with "Antigravity" (id `agy`), model chips from /api/agents, keep Vietnamese text.
