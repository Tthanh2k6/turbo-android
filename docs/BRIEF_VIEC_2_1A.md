# Brief: turbo-android Việc 2.1a, agent picker in the app (night 19-11)

Do not use any terminal tools; the PM builds with Gradle and tests on the tablet.
First read and apply: C:/Users/TRUNG THANH/.claude/skills/frontend-design/SKILL.md and C:/Users/TRUNG THANH/.claude/skills/web-design-guidelines/SKILL.md.

Context: the daemon now runs 4 agents. GET /api/health returns
`{"agents":[{"id":"claude","name":"Claude Code","available":true,"loggedIn":true,"version":"2.1.312"},
{"id":"codex","name":"Codex","available":true,"loggedIn":false,"version":"0.170.0"},
{"id":"gemini","name":"Gemini CLI","available":true,"loggedIn":false,"version":"0.68.0"},
{"id":"opencode","name":"OpenCode","available":true,"loggedIn":false,"version":"1.19.6"}]}`.
POST /api/sessions accepts {"agent":"codex"|"gemini"|"opencode"|"claude","cwd":"/home/thanh"}. Each session keeps its agent.
GET /api/sessions items include `agent`.

The app (app/src/main/java/vn/trungthanh/turboandroid/*.kt) still treats Codex/Gemini/opencode as "chưa cài" and always creates Claude sessions.

Do (keep the existing dark, calm design system in DesignSystem.kt; small, clean changes):
1. Agent chip in the top bar opens a picker listing the 4 agents from /api/health: name, version, and a status line:
   "Sẵn sàng" (available && loggedIn), "Chưa đăng nhập" (available && !loggedIn, with the exact command to run as user thanh:
   `codex login`, `gemini`, `opencode auth login`), "Chưa cài" (!available). Not-logged-in agents can still be picked
   (the daemon returns a clear error), but show the hint first.
2. "Phiên mới" creates the session with the selected agent; the chosen agent is remembered (SharedPreferences) for the next session.
3. Session list rows show a small agent badge (colour per agent: Claude copper as today, Codex green, Gemini blue, OpenCode neutral).
   The top bar of an open session shows that session's agent, not the global choice.
4. Empty-state sample prompts stay; status text "Đang chạy Claude Code..." already comes from the daemon.
5. No new libraries. Must compile with the existing Gradle setup (compose-bom 2025.05.00, Material3 1.3.x).

At the end list changed files, the design skills applied, and anything you are unsure compiles.
