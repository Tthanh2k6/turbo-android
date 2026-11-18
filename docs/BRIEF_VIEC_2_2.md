# Brief: turbo-android Việc 2.2, floating STOP over other apps (night 19-11)

Do not use any terminal tools; the PM builds with Gradle and tests on the tablet.
Read first and apply: C:/Users/TRUNG THANH/.claude/skills/frontend-design/SKILL.md. Read THIET_KE.md section 6.3 and the app code
(app/src/main/java/vn/trungthanh/turboandroid/*.kt: DaemonClient.kt has the HTTP + SSE client and stop call).

Problem: when the agent drives other apps (Settings, YouTube...), the Turbo Android app is in the background, so the owner has no STOP
button on screen. Goal: a small floating STOP pill over every app while any session is running, and nothing when idle.

Do:
1. `AgentRunService` (foreground service, `foregroundServiceType="specialUse"` with the `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` property
   "agent run monitor", a low-importance notification channel "Agent đang chạy" with a "Dừng" action). The service subscribes to the
   daemon's events for the active session (reuse DaemonClient's SSE) or polls GET /api/sessions every 2 s if that is simpler;
   it shows the overlay while a session state is "running" and hides it when idle/error. Start it from MainActivity when a message is sent;
   it stops itself after 60 s with no running session.
2. Overlay: `WindowManager` + `TYPE_APPLICATION_OVERLAY`, flags `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL` (must never steal focus or
   block touches outside the pill), gravity top-end with a 24dp margin, draggable vertically. A compact red pill "■ DỪNG" (56dp tall,
   rounded, subtle shadow) using the app's colours. Tap = POST /api/sessions/:id/stop for every running session, then the pill shows
   "Đã dừng" for 1.5 s and hides. Plain Android Views are fine for the overlay (Compose in an overlay needs extra lifecycle plumbing).
3. Permissions: `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`.
   If overlay permission is missing, the in-app floating STOP keeps working and Settings shows one line "Bật 'Hiển thị trên ứng dụng khác'
   để có nút DỪNG khi agent điều khiển app khác" with a button opening `Settings.ACTION_MANAGE_OVERLAY_PERMISSION` for this package.
   (The PM can also grant it over USB with root.)
4. The agent's own screenshots and ui_tree should not be confused by the pill: give the overlay root view
   contentDescription "turbo-android-stop" so it is easy to filter later.
5. No new libraries; compile with the existing Gradle setup. At the end list changed files, skills applied, and anything you are unsure compiles.
