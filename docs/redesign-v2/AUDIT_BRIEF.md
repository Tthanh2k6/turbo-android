# Audit brief (read-only task, do NOT edit any code)

App: Turbo Android, a Jetpack Compose tablet app (13", landscape and portrait) that is a control
console for coding agents (chat with Claude/Codex/etc, files, Git, terminal, usage stats, web
preview, settings). One expert user, daily, long sessions, dark and light themes (13 palettes).
Source: /home/thanh/Projects/turbo-android-app/app/src/main/java/vn/trungthanh/turboandroid/
Design rules in force: /home/thanh/Projects/turbo-android-app/DESIGN.md and shared primitives in
Ui.kt and DesignSystem.kt (read both first). Already changed tonight (do not re-report): text scale
12/14/16/18/24, touch targets 44dp in primitives, automatic 4.5:1 contrast for secondary/muted text.

## What to read
1. DESIGN.md, Ui.kt, DesignSystem.kt (fully).
2. Every file of your group, fully (use Read with offset/limit; do not skim).
3. The design skills in /home/thanh/ai-brain/skills-vault/. To save budget, read in each SKILL.md
   only: the checklist, the debates, and the sections that match what you see in the code. Open a
   `references/*.md` file only when a finding needs the detail. Skills: ui-anti-slop,
   layout-spacing-motion, ui-components-patterns, ux-heuristics-community, type-color-craft,
   ux-writing-platforms-a11y, design-styles-atlas, design-process-and-systems, brand-logo-icon-craft
   (the last mainly for icons).

## What to write
One file: /home/thanh/Projects/turbo-android-app/docs/redesign-v2/audit-<GROUP>.md
- Short header: files read (with line counts), overall verdict in 3-5 lines.
- Findings, one per line, grouped by file, ordered by priority:
  `[P1|P2|P3] <File.kt>:<line> | <problem> | <skill>/<section> | <concrete fix> | <S|M|L>`
  - P1: hurts use or reading (contrast, targets, tiny text, lost user input, things that do not look
    clickable, layout shift, heavy AI-slop tells, missing error or loading feedback on main flows).
  - P2: inconsistency or convention break (hand-built control instead of Ui.kt primitive, needless
    dialog, missing empty/error/stale states, weak copy, wrong component choice, density).
  - P3: polish.
- Be concrete and verifiable: name the composable, the value, what it should become.
- Respect the app's context: expert daily tool on a tablet, so density is fine; do not demand
  marketing-page rules here.
- End with: counts per priority, top 8 findings, and suggested fix batches for your files
  (each batch: files, finding ids, size), so batches never share a file.
Keep the audit file under about 400 lines. Do not edit any other file.
Reply with: path, counts per priority, top 5 findings (one line each).
