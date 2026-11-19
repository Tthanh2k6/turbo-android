# Brief: auto-compact per agent (owner request 19/11/2026 12:3x)

Owner: "add auto-compact for the models; you pick a sensible default, and give me a slider with stops."

## Setting
- `GET/PATCH /api/settings` gains `autoCompact: { enabled: true, percent: 75 }`.
  - percent is one of the stops 50, 60, 70, 75, 80, 85, 90, 95 (reject others with 400).
  - Default 75: compacting at 3/4 of the window keeps the cost per turn down on 1M-token models and leaves room for the summary.
- Optional per-agent override `autoCompactByAgent: { claude?: {enabled, percent}, codex?: ..., agy?: ..., opencode?: ... }`. Missing means follow the global value.
- `PATCH /api/sessions/:id { autoCompact: {enabled, percent} | null }` gives a per-session override. Persist it in the session `_meta` line and restore it on load. Expose it in the session summary.

## Behaviour
1. **Native first (set at spawn).**
   - Claude Code: env `CLAUDE_AUTOCOMPACT_PCT_OVERRIDE=<percent>` when spawning `claude`. When disabled, also pass `DISABLE_AUTO_COMPACT=1`.
     Check `docs/cli-help` or `claude --help` text in the repo for other flags. Do not invent flags.
   - Codex: if the app-server config accepts `model_auto_compact_token_limit` (see `docs/cli-help/codex-schema`), set it to `percent * contextWindow / 100` with `-c` at spawn. Only do this when the model's window is known.
   - OpenCode: if `docs/cli-help/opencode-openapi.json` has a compaction or summarize setting, use it.
2. **Daemon fallback for every agent.**
   - After each `result` event that has `contextTokens` and `contextWindow`, compute `ratio = contextTokens / contextWindow * 100`.
   - If `ratio >= percent` and enabled, compact before the next queued turn runs:
     - Claude: send the user message `/compact`. stream-json input accepts slash commands.
     - agy: `/compact` if `available_commands_update` lists it; otherwise skip.
     - Codex: `thread/compact/start` (or the equivalent in the schema).
     - OpenCode: `POST /session/:id/summarize` if it is in the OpenAPI file.
   - Emit `{type:'status', state:'compacting', detail:'Đang thu gọn ngữ cảnh (82% ≥ 75%)'}` while it runs. When done, emit `{type:'compacted', before, after?}`.
   - Never compact twice in a row without a new turn in between.
   - Never compact while an approval is pending.
3. Manual trigger: `POST /api/sessions/:id/compact` runs the same compact action now.

## Tests
- Settings validation: stops only; the default is 75.
- Session override persistence.
- The Claude spawn env carries the percent.
- The fallback fires once at or above the threshold and not below it.
- No double compact.
- Manual route.
- Use fake children, like the existing adapter tests.
