# Brief: full model list and thinking effort per agent (owner request 19/11/2026 11:5x)

Owner: "let me pick the full model list and the thinking level; today only a basic choice." Today /api/agents gives
claude [default, sonnet, opus, haiku], codex [default], agy 27 flat ids (effort baked into the id), opencode `opencode models`.

## Data per agent (daemon, cached 10 min, refreshed by POST /api/agents/:id/models/refresh)
`GET /api/agents` -> each agent gets `models: [{id, label, efforts: [..], defaultEffort, isDefault, hidden?}]`,
`defaultModel`, `defaultEffort`. Keep the old flat `models` strings in a `modelIds` field for older app builds.
- Claude Code: `claude --help` has `--model <model>` (alias or full name) and `--effort <level>`. Models: default (CLI setting),
  opus, sonnet, haiku, plus full ids claude-opus-5-5, claude-sonnet-5-5, claude-haiku-5-5, claude-fable-5-2 and any custom id the
  owner types. Efforts: low, medium, high, xhigh, max (check the exact accepted values in `claude --help` on the device and
  validate). Spawn args: `--model X --effort Y` when set.
- Codex: start `codex app-server` as thanh, `initialize`, then `model/list` (schema in docs/cli-help/codex-schema/v2/
  ModelListParams.json / ModelListResponse.json: Model{id, model, displayName, description, hidden, isDefault,
  supportedReasoningEfforts[{reasoningEffort, description}], defaultReasoningEffort}); hide hidden models unless owner shows all.
  Pass model + effort on `thread/start` / `turn/start` if the schema has those fields (check TurnStartParams/ThreadStartParams),
  else `-c model=... -c model_reasoning_effort=...` at spawn.
- Antigravity (agy): from ACP `session/new` result (`models.availableModels` ids like gemini-4-neon-high, and `configOptions`
  with the base model select). Group ids by base model; efforts = the suffixes present (low, medium, high, xhigh); models without
  suffix have no effort. Apply with `session/set_model` (or set_config_option) on the live session; on start pass the chosen id.
- OpenCode: `opencode models` (and `opencode models --verbose` if it shows variants) for ids; effort = `--variant`
  (provider-specific: minimal/low/medium/high/max). For the serve API check docs/cli-help/opencode-openapi.json for a
  variant/reasoning field on prompt_async; omit when not supported.

## Session API
`POST /api/sessions {agent, cwd, model?, effort?}`, `PATCH /api/sessions/:id {model?, effort?}` (applies from the next turn;
agy live), session objects expose `model` and `effort`. `PATCH /api/agents/:id {defaultModel?, defaultEffort?}`.

## App
- Chat header agent chip opens a picker sheet: agent tabs, searchable model list grouped by family with the default marked,
  an effort segmented control under it showing only the efforts the selected model supports (Thấp / Vừa / Cao / Rất cao / Tối đa),
  "Áp dụng cho phiên này" and "Đặt làm mặc định". Chip text e.g. "Claude · Opus 5.5 · Cao".
- Agent page: default model + default effort per agent with the same picker.

## Tests
Parsing of Codex model/list fixture, agy grouping fixture (from docs/cli-help/agy-acp/transcript.jsonl), Claude/opencode arg
mapping, PATCH validation (effort must be supported by the model).
