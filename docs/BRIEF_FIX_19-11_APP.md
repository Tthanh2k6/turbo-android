# Brief: app fixes and bug review (owner report 19/11/2026 21:0x)

Kotlin/Compose app in `app/src/main/java/vn/trungthanh/turboandroid/`. Only touch `app/` and `docs/`. Do not touch `daemon/`, `scripts/`, `test/`. Vietnamese UI text, theme tokens from `AppThemeState.palette`, existing dependencies only (Android SDK classes are fine). Kotlin pitfall: never write `/*` inside a comment or KDoc (it opens a nested comment and breaks the build).

## 1. Terminal: the cursor jumps up into old output
Owner: "in Terminal the cursor is sometimes pushed up into the already-drawn area."

Cause found by Claude:
- The hand-written emulator in `TerminalScreen.kt` (class around lines 1140–1600) does not wrap at `cols` (cursorCol may grow to `cols*2`).
- It lacks save/restore cursor (`ESC 7/8`, `CSI s/u`), scroll regions (`CSI r`), reverse index (`ESC M`), `CSI d`, insert/delete line (`CSI L/M`) and the alternate screen (`CSI ?1049h/l`).
- `cols`/`rows` are guessed from the font size (`96*13/fontSp`), not measured from the view.

So when bash/readline redraws a long or wrapped line it sends cursor-up based on the real terminal width, and the cursor lands in earlier output. Full-screen apps (vim, htop, claude, less) break the same way.

Fix: replace the custom emulator with **xterm.js in a WebView**. The files are already vendored in `app/src/main/assets/xterm/`: `xterm.js` 5.5.0, `xterm.css`, `addon-fit.js` 0.10.0, MIT licence.
- Add `app/src/main/assets/xterm/terminal.html` that loads them, creates `new Terminal({ cursorBlink, fontFamily: monospace, fontSize, scrollback: 5000, theme from the app palette })` and uses `FitAddon` to fill the view.
- Bridge (`@JavascriptInterface` object, or `evaluateJavascript`):
  - Kotlin → JS:
    - `write(base64)`: decode to bytes, then `term.write(Uint8Array)` so UTF-8 split across chunks stays correct;
    - `reset()`, `setFontSize(n)`, `setTheme(json)`, `focus()`, `paste(text)`.
  - JS → Kotlin:
    - `onData(str)`: forward to `DaemonApi.sendTerminalInput`;
    - `onResize(cols, rows)`: forward to `DaemonApi.resizeTerminal`, debounced 150 ms;
    - `onTitle`, `onLink(url)`: open in the in-app preview or the browser.
- Keep the existing SSE stream (`attachStream`, `since=<seq>`), the multi-tab bar, the extra-keys row (Esc, Tab, Ctrl/Alt sticky, arrows, Home/End, PgUp/PgDn), the font size buttons, copy/paste and "open preview" detection.
  - Extra keys send their escape sequences through the same input path.
  - The preview-URL detection can read the visible lines through the JS bridge (`term.buffer.active`), or watch the output stream.
- Keep one WebView per open tab, or one WebView that swaps buffers. Either is fine as long as switching tabs does not lose scrollback (replay from the daemon's event buffer is acceptable).
- The soft keyboard must open when the user taps the terminal. Hardware-keyboard shortcuts already handled in `onPreviewKeyEvent` (Ctrl+C etc.) must still work. Make sure keys are not sent twice: xterm's textarea and the Compose key handler must not both send.
- `WebSettings`: JavaScript on, file access only to `file:///android_asset/`, no mixed content, no remote URLs loaded in this WebView.
- Delete the old emulator class and rendering code once the WebView path works. Do not keep two emulators.

## 2. Extra "bash" tabs pile up in Terminal
Owner: "commands the AI runs open another tab in Terminal; by noon there were many bash tabs."
- The daemon keeps up to 24 exited terminals and `GET /api/terminals` returns them all. The backend is changing to return only running terminals unless `?all=1`. Still filter `state == "exited"` out on the app side.
- `LaunchedEffect(daemonUrl, daemonToken)` spawns a new terminal whenever the fetch returns nothing, including when the fetch failed (timeout, daemon restarting). Only auto-spawn when the fetch succeeded with an empty list. On failure, show the error with a "Thử lại" button.
- Make sure re-entering the Terminal screen, rotating, or switching projects never spawns a second terminal for the same cwd. Hoist the terminal list out of the composable, or dedupe by id/cwd.
- Label tabs by the cwd's last folder name (for example `App`, `thanh`) instead of a generic name. Show a small exited badge if an exited tab is kept until the user closes it.
- Look for any other path that opens terminals (chat tool cards, "Mở Terminal ở đây", preview, command palette) and check none of them fire on recomposition.

## 3. Approval cards
The backend adds `mode` to every `approval_request` event. Show it on the approval card ("Đang ở chế độ: Tự động") with a one-tap "Chuyển sang Bỏ qua hỏi cho phiên này" link. That link opens the existing bypass confirmation dialog first.

## 4. Review the app for other bugs
Read the Kotlin files looking for real defects:
- state lost on rotation or tab switch;
- work on the main thread;
- leaked coroutines, SSE streams or WebViews;
- null or index crashes, wrong API paths, unescaped path segments;
- UI that cannot be reached on a 2944×1840 tablet or a phone width.

Fix the ones you are sure about. List everything (fixed or not) in `docs/REVIEW_APP_19-11.md`: file:line, what goes wrong, how to reproduce, status.

Before UI work read and apply `C:\Users\TRUNG THANH\.gemini\config\skills\frontend-design\SKILL.md` and `...\web-design-guidelines\SKILL.md`, and name them in your final message. You cannot run Gradle. Write code that compiles: check every import, and use only APIs available on minSdk of this app (see `app/build.gradle*`). Claude builds, installs and tests on the tablet afterwards.
