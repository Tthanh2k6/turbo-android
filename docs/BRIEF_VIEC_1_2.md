# Brief: turbo-android Việc 1.2, Vietnamese text input into other apps (night 19-11)

Read THIET_KE.md section 5 (option 1 chosen: TurboImeService) and section 9 "Việc 1.2". Implement it with these changes to the design:

1. App (`app/`, package vn.trungthanh.turboandroid, Kotlin, no new libraries):
   - `TurboImeService : InputMethodService`, input view = empty View of height 0 (nothing drawn). Manifest entry with
     `android.permission.BIND_INPUT_METHOD`, intent-filter `android.view.InputMethod`, meta-data `android.view.im` -> `res/xml/method.xml`
     (a single subtype is fine; label "Turbo Android (agent)").
   - A broadcast receiver registered by the service (`registerReceiver(..., RECEIVER_EXPORTED)` on API 33+) for action
     `vn.trungthanh.turboandroid.IME_COMMIT` with extras `b64` (UTF-8 text, Base64 NO_WRAP) and optional `submit` (boolean).
     Do NOT use a token in the broadcast (it would show in the process list). Instead accept only broadcasts whose sender uid is 0 (root)
     or 2000 (shell): use `BroadcastReceiver.getSentFromUid()` (API 34+, the tablet runs Android 16); on older APIs reject everything.
     On accept: `currentInputConnection?.commitText(text, 1)`; if submit, `performEditorAction(EditorInfo.IME_ACTION_DONE or the field's action)`.
     After handling, write a result line to logcat tag `TurboIme` ("commit ok len=N" or the reason it was rejected / no input connection).
   - Keep the existing app working; `./gradlew assembleDebug` must compile (the PM builds with `--offline`; compose-bom 2025.05.00, AGP 8.13, Kotlin 2.2.20).

2. Daemon (`daemon/android-tools.mjs`, typeText):
   - Plain ASCII without shell-special chars keeps the fast `input text` path.
   - Anything else (Vietnamese, newline, quotes, & ; $ % etc.): if the IME `vn.trungthanh.turboandroid/.TurboImeService` is listed by
     `ime list -a -s`, do: read `settings get secure default_input_method` -> PREV, write PREV to `/data/local/tmp/turbo_prev_ime`,
     `ime enable` + `ime set` ours, wait until `dumpsys input_method` shows our service bound with an input connection or 600 ms passed
     (poll every 60 ms), `am broadcast -p vn.trungthanh.turboandroid -a vn.trungthanh.turboandroid.IME_COMMIT --es b64 <base64> [--ez submit true]`,
     then ALWAYS in finally `ime set PREV` and delete the prev file. If the IME is not installed, keep today's Vietnamese error message.
   - Add `submit` (boolean, default false) to the type_text tool schema.
   - Deny zones and password-field refusal from Việc 1.1 must still run first.
   - scripts/start.sh: if `/data/local/tmp/turbo_prev_ime` exists at start, restore it with `ime set` and delete it.
3. Tests: `test/type-text-unicode.test.mjs` (node:test, injected runner, no device): ASCII uses input text; Vietnamese uses the IME path
   with correct Base64 of the NFC string; PREV restored even when the broadcast throws; IME missing -> error message; deny zone still blocks.
   Keep `node --test test/backend.test.mjs test/security.test.mjs test/type-text-unicode.test.mjs` green.

Do not run anything on a device or install anything; the PM deploys and tests on the tablet. LF line endings for .mjs/.sh.
At the end list changed files and anything you were unsure compiles.
