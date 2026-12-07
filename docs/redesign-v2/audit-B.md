# Audit B (tools)

Files read in full: ExplorerScreen.kt (2176), DocumentViewers.kt (2585), PreviewScreen.kt (715),
GitScreen.kt (1779), PullRequestsPanel.kt (1176), GitHubScreen.kt (299), TerminalScreen.kt (1905),
JobSheet.kt (421), FolderPickerDialog.kt (220). Also DESIGN.md (207), Ui.kt (754), DesignSystem.kt
(539), the skill checklists and matching sections, and MainActivity.kt:380-460 / 1217-1229 to check
how screens are hosted.

Verdict: the tool screens follow the tokens and primitives well: no uppercase, no boxed icons, no
card nesting, and status colours are used correctly. The real problems are about behaviour, not
looks. (1) Work gets lost. MainActivity hosts screens in a plain `Crossfade { when(screen) }` with no
`SaveableStateProvider`, so Explorer's open tabs and unsaved edits, Git's commit message and the PR
form are thrown away whenever the user leaves the screen ("Hỏi agent" and "Mở trong Terminal"
navigate away by themselves). Closing an editor tab or a terminal tab discards edits or kills the
process with no prompt. (2) Call sites shrink `AppIconButton` back to 28-32dp, including the red
"discard" button that sits right next to "stage". (3) Several failure paths render as empty states
or stale fake data. (4) Notices and progress bars are inserted above content and push it down.

Cross-file note (outside group B, not counted): `AppIconButton` (Ui.kt:171) has no
`contentDescription` parameter, so every icon-only button in these 9 files has no accessible name
for TalkBack (ux-writing-platforms-a11y/3.6). The fix belongs in Ui.kt; then pass labels at the call
sites listed below.

Format: `[P] File:line | problem | skill/section | fix | size`. IDs (EX-1…) are used in the batches.

## ExplorerScreen.kt

- EX-1 [P1] ExplorerScreen.kt:155 | `openTabs`, `activeTabPath` and every tab's `currentText` live in `remember`/`rememberSaveable` inside a screen that MainActivity disposes on navigation (Crossfade, no SaveableStateProvider). Pressing "Hỏi agent" (l.1366, which navigates to Chat), "Mở trong Terminal" or any rail item silently discards all open tabs and unsaved edits | ux-heuristics-community/4 Protect work in progress | Hoist the tab list into a private `object ExplorerSessionStore` (same pattern as `TerminalSessionStore`) keyed by projectRoot, so tabs and dirty text survive leaving the screen | M
- EX-2 [P1] ExplorerScreen.kt:612 | `onCloseTab` removes a dirty tab right away. The only dirty cue is the 6dp amber dot (l.1471), and the close X is 28dp right next to the tab | ux-heuristics-community/4 Undo vs confirmation | If `tab.isDirty`, open `AppDialog` "Đóng ‹tên› khi chưa lưu?" with Ghost "Huỷ", Danger "Bỏ thay đổi", Primary "Lưu rồi đóng" | S
- EX-3 [P1] ExplorerScreen.kt:1936-1940 | Syntax colours are hardcoded hex values that ignore the 13 palettes. On light themes the comment colour #9CA3AF on CodeSurface #F0F0F0 (One light) is about 2.2:1, and on #F2E5BC (Gruvbox light) about 2.0:1. Numbers #D97706 on light are about 3:1. Comments are body text in the editor and in chat code blocks (via `highlightCodeSyntax`) | type-color-craft/2.2 Contrast, 2.10 Code | Derive the colours from tokens: comment = TextMuted (already contrast-corrected), keyword/tag = blend of accent and TextPrimary, string = StatusGreen, number = StatusAmber. Assert 4.5:1 against CodeSurface | S
- EX-4 [P1] ExplorerScreen.kt:1180-1186, 1010-1016, 1474-1480 | Undersized targets: ⋮ on each tree row is 32dp, the search clear X 28dp, the editor tab close 28dp (tab height 34dp, l.1454), and the tree row is 36dp (l.1128) | ux-writing-platforms-a11y/Checklist targets 44/48dp; DESIGN.md 2 Khoảng cách (40dp min) | Tree row heightIn 40dp with ⋮ size 40dp; drop the `size` overrides on the clear and close buttons (keep `iconSize` 14) and raise EditorTabChip height to 40dp | S
- EX-5 [P2] ExplorerScreen.kt:1312-1379 | For rich documents (images, pdf, docx, xlsx) the editor's file header (name, relPath·size, ask-agent) sits on top of DocumentViewerHeaderBar, which repeats the name and size. That is two stacked headers, about 100dp of chrome | layout-spacing-motion/1 Visual hierarchy; ui-anti-slop/4 Structural tells | Skip this header row when `activeTab.isRichDocument` and move "Hỏi agent" into the viewer's `extraControls`; keep the header only for text and binary files | S
- EX-6 [P2] ExplorerScreen.kt:160, 922-932 | `statusNotice` ("Đã lưu…", "Đã sao chép đường dẫn: /very/long/path") never clears. It replaces the project path in the top bar until the next save or project switch, so it shows stale feedback | ux-heuristics-community/3 Messages (calm UI); ui-components-patterns/6 Toasts | Clear it after about 4s (`LaunchedEffect(statusNotice){ delay(4000); statusNotice = null }`), and shorten the copy-path text to "Đã chép đường dẫn" | S
- EX-7 [P2] ExplorerScreen.kt:1511-1513, 2012-2018 | The VisualTransformation re-tokenises the whole buffer (up to 60k chars) on every keystroke, and line numbers are rebuilt each time. On large files typing lags | ux-heuristics-community/9 Performance as UX | Lower the cap to about 20k chars for live highlighting (fall back to plain text above it), or cache per-line spans and only re-highlight changed lines | M
- EX-8 [P2] ExplorerScreen.kt:1366 | "Hỏi agent" is an icon-only CHAT glyph placed right next to Save. Its meaning is not universal, and tapping it leaves the screen (see EX-1) | ui-components-patterns/10 Icons | Make it `AppButton("Hỏi agent", kind = Ghost, compact = true, icon = Ic.CHAT)`, or keep it icon-only with a tooltip and label once Ui.kt supports one | S
- EX-9 [P2] ExplorerScreen.kt:1761-1768 | The delete dialog has three buttons, with Danger "Xoá vĩnh viễn…" right next to Primary "Chuyển vào thùng rác". The destructive path has nearly the same weight and position as the safe one | ux-heuristics-community/4 Catastrophic actions | Keep Ghost "Huỷ" and Primary "Chuyển vào thùng rác". Move permanent delete to a Ghost text button inside the body, under the trash explanation | S
- EX-10 [P3] ExplorerScreen.kt:1062-1066 | The "Không tìm thấy kết quả" empty state offers no next step | ui-components-patterns/9 Zero results | Add `action`: Ghost "Tìm theo nội dung" when mode is name (or the reverse) | S
- EX-11 [P3] ExplorerScreen.kt:1817-1842 | ProjectQuickSwitchDialog has no state for an empty `projects` list, and ProjectPathRow is a hand-built copy of ListRow | ui-components-patterns/11 Empty states; DESIGN.md 3 | Show the hint "Chưa có dự án đã lưu" above "Chọn thư mục khác…". Use ListRow when it gains a mono subtitle | S
- EX-12 [P3] ExplorerScreen.kt:1583-1655 | `ImageViewerContent` is dead code (images go through DocumentViewerPane) | design-process-and-systems/3 Governance | Delete it | S

## DocumentViewers.kt

- DV-1 [P2] DocumentViewers.kt:259, 616, 681, 1494, 2168, 2486 | The "mở bằng ứng dụng khác" button only appears when a FileProvider is declared, yet four error messages say "Thử mở bằng ứng dụng khác". Without a provider that advice is a dead end | ux-writing-platforms-a11y/1.4 Point to the self-service fix | Only append that sentence when `findDeclaredFileProviderAuthority` is non-null, and put the same action as a button in DocumentErrorState | S
- DV-2 [P2] DocumentViewers.kt:759-792 | PDF zoom scales the whole LazyColumn with `graphicsLayer`. Pages are bitmaps rendered at 1x, so they blur at 2-3.5x. The scale pivots around the centre, so the top of page 1 and the bottom of the last page cannot be reached, and vertical pan is ignored | ui-components-patterns/15 Media; layout-spacing-motion/3 Scrolling | Re-render pages at `targetWidthPx * zoomScale` (cache key already includes width) and let the LazyColumn plus a horizontalScroll handle panning, without graphicsLayer scaling | M
- DV-3 [P2] DocumentViewers.kt:2358-2376 | Spreadsheet cells are a fixed 128dp, one line with ellipsis, and nothing reveals the full value (no tap, no wider column) | ui-components-patterns/7 Tables | Tapping a cell shows its full text in a one-line bar under the header (cell ref + value, mono for numbers). Optionally size columns to the widest of the first 50 values (min 96, max 320dp) | M
- DV-4 [P2] DocumentViewers.kt:300-305, 711-737 | The external-open error close button is 32dp and the PDF zoom −/+ are 36dp, below the 44dp primitive | ux-writing-platforms-a11y/Checklist targets | Remove the `size` overrides (keep `iconSize`) | S
- DV-5 [P3] DocumentViewers.kt:2269-2315 | Only the column letters stay frozen. The data's header row (row 1, styled Medium) scrolls away, so long sheets lose their column names | ui-components-patterns/7 Header frozen when scrolling | Render `rows[0]` as a sticky header (`stickyHeader`) under the letter row when it is non-numeric | S
- DV-6 [P3] DocumentViewers.kt:529-540 | The "Đặt lại" button appears and disappears in the header as soon as the user pinches, which shifts the chips | layout-spacing-motion/3 Layout stability | Always show it, disabled at scale 1 | S
- DV-7 [P3] DocumentViewers.kt:1511 | Caption "N mục" counts parsed blocks, a number that means nothing to the reader | ux-writing-platforms-a11y/1.6 Jargon | Drop it, or show "N bảng" / an estimated page count | S
- DV-8 [P3] DocumentViewers.kt:344 | "Kiểm tra kết nối tới daemon. Tệp trên 32 MB không xem được ở đây." gives two causes without saying which one happened | ux-heuristics-community/4 Error messages | Use `tab.size > 32MB` to pick one message: size limit, or connection | S
- DV-9 [P3] DocumentViewers.kt:1600 | Word tables use a fixed 160dp per column, so 2-column tables waste width and 10-column tables scroll a lot | layout-spacing-motion/2 Whitespace vs density | Use `weight(1f)` when colCount ≤ 4 and fixed width with scrolling above that | S

## PreviewScreen.kt

- PV-1 [P2] PreviewScreen.kt:456-470 | The 2dp load bar is inserted into the Column only while loading, which pushes the WebView down and back on every navigation and reload | layout-spacing-motion/3 Layout stability | Draw the bar as an overlay aligned to the top of the WebView Box (or reserve the 2dp permanently with a Hairline track) | S
- PV-2 [P2] PreviewScreen.kt:210, 661 | On open, the WebView loads the default port 5173 even when `listeningPorts` is empty. The user then sees Chromium's error page plus a red banner, not a useful empty state | ui-components-patterns/11 Empty states; ux-heuristics-community/3 Freshness | While no port is listening and none was requested, show `EmptyState("Chưa có dev server nào đang chạy", hint="Chạy npm run dev trong Terminal", action = Tonal "Quét lại")` in place of the WebView | M
- PV-3 [P2] PreviewScreen.kt:438-447 | The proxy toggle is a Ghost button whose label shows the current state ("Qua proxy"), so it is unclear whether tapping it means "go via proxy" or "currently via proxy" | ux-heuristics-community/3 Toggles show state vs action | Use two ChoiceChips "Qua daemon" / "Trực tiếp" | S
- PV-4 [P2] PreviewScreen.kt:485-490 | The error banner always offers "Thử trực tiếp", even when the connection is already direct or the port is blocked | ux-writing-platforms-a11y/1.4 Empty advice | Show the action only when `useDaemonProxy && cleanPort !in BlockedPreviewPorts`. When direct, offer "Qua daemon" | S
- PV-5 [P2] PreviewScreen.kt:400-406, 713 | The path "go" button and the notice close button are 32dp | ux-writing-platforms-a11y/Checklist targets | Drop the size overrides | S
- PV-6 [P3] PreviewScreen.kt:148, 236, 472-478 | The "Đã tải lại sau khi agent sửa tệp" banner stays until dismissed and pushes the page down each time | ui-components-patterns/6 Toasts short, dismissible | Auto-clear after about 3s, or show it as a timestamp caption in the header subtitle ("tải lại 14:02") | S
- PV-7 [P3] PreviewScreen.kt:333-343 | The "Tự tải lại khi sửa tệp" label is not tappable, only the 44×26 switch is | ui-components-patterns/2 Switches | Make the label+switch Row `toggleable`, or turn it into a SettingRow-style compact control | S
- PV-8 [P3] PreviewScreen.kt:145, 367-371 | `canGoForward` is tracked, but there is no forward button | ui-components-patterns/0 State visible | Add `AppIconButton` with a forward icon, enabled = canGoForward | S
- PV-9 [P3] PreviewScreen.kt:510-514 | The tablet preset is a fixed 820dp. In portrait with the rail and margins, the pane can be narrower and the frame clips silently | layout-spacing-motion/3 Responsive | Use `widthIn(max = 820.dp).fillMaxWidth()` and show the real width in the caption | S

## GitScreen.kt

- GT-1 [P1] GitScreen.kt:110 | `commitMessage` is `rememberSaveable` inside a screen that is disposed on navigation, so a half-written commit message is lost when the user opens a file ("Mở trong Tệp", l.669) or any other screen | ux-heuristics-community/4 Protect work in progress | Keep the draft in a private `object GitDraftStore` keyed by repo path (and PR form fields, see PR-3) | S
- GT-2 [P1] GitScreen.kt:1213-1221, 1289-1297 | File rows and section headers put a red UNDO (discard) button 32dp wide right next to the 32dp "+"/"−". A mis-tap opens the irreversible discard flow, and the targets are below 44dp | ux-heuristics-community/4 Catastrophic actions; ux-writing-platforms-a11y/Checklist targets | Use 40dp for stage/unstage. Move discard out of the row (keep it in the diff header and add it to a long-press/⋮ menu), or at least put 16dp and a VDivider between discard and stage | S
- GT-3 [P2] GitScreen.kt:91-105 | Before the first status load the screen shows invented data: branch "main", 0 changes, "Không có thay đổi". That is a fake state, not loading | ux-heuristics-community/3 Never fake success; ui-components-patterns/11 | Make `gitStatus` nullable. While null, show GitLoadingRow in the left pane and "…" in the branch picker | S
- GT-4 [P2] GitScreen.kt:1316-1321 | A failed log load (l.219) leaves `commitLog` empty, so "Chưa có commit nào" appears next to the error bar | ui-components-patterns/11 Never "empty" for a failed load | Track `logError`. Show EmptyState "Không tải được lịch sử" with a "Thử lại" action. Do the same for branches (l.1439) | S
- GT-5 [P2] GitScreen.kt:841-851 | Success notices ("Đã stage 3 tệp", "Đã commit thành công: …") persist in the top bar in TextMuted, max 220dp, and push against the tabs. They are both easy to miss and stale | ux-heuristics-community/3 Messages | Auto-clear after about 4s, show a green check icon before the text, and write "Đã commit: …" without "thành công" | S
- GT-6 [P2] GitScreen.kt:783-839 | The repo chips, branch picker, ahead/behind and the 4 sub-tabs share one horizontally scrolling strip, so in portrait or with several repos the tabs scroll off-screen | layout-spacing-motion/3 Navigation shape | Move the 4 ChoiceChip tabs to the top of the left pane (or a second 44dp row) and keep repo and branch in the top bar | M
- GT-7 [P2] GitScreen.kt:870-875 | "Đồng bộ" uses Ic.REFRESH, the same icon as the refresh button beside it, and it toggles an inline bar while looking like a one-shot action | ui-components-patterns/10 Icons distinct silhouettes | Use a sync/arrows-up-down glyph with a chevron (PickerButton style) or `selected` state while the bar is open | S
- GT-8 [P2] GitScreen.kt:1020-1027 | Commit is disabled when nothing is staged, and nothing says why | ui-components-patterns/Checklist disabled items say why | Change the label to "Chưa stage tệp nào" when stagedCount == 0, or add a caption under the field | S
- GT-9 [P2] GitScreen.kt:1475, 1486 | Tapping anywhere on a branch row checks it out immediately, even with a dirty working tree | ux-heuristics-community/4 Scale friction to consequence | Make the row non-clickable (keep the explicit "Chuyển" Ghost), or confirm when `totalChanges > 0` | S
- GT-10 [P2] GitScreen.kt:683-686 | The discard confirmation says "Sửa đổi chưa commit… sẽ bị xoá". For untracked files the whole file is deleted from disk, and the copy does not say so | ux-writing-platforms-a11y/1.2 Destructive confirmations | Pass the kind: when untracked, write "N tệp chưa theo dõi sẽ bị xoá khỏi đĩa" and label the button "Xoá tệp" | S
- GT-11 [P2] GitScreen.kt:439-443, 510-512 | When the agent session fails or times out, the fallback message is written and the notice still says "Đã tạo gợi ý commit message". Any text typed during the up-to-18s wait is also overwritten | ux-heuristics-community/3 Never fake success; 4 Protect work | Say "Agent không trả lời, đã điền gợi ý từ danh sách tệp" on fallback. Skip overwriting if `commitMessage` changed since the request started | S
- GT-12 [P3] GitScreen.kt:1592-1609 | The +N/−N counts keep showing the previous diff while the new one loads | ux-heuristics-community/3 Stale data | Hide the counts while `loading` | S
- GT-13 [P3] GitScreen.kt:278, 299, 305, 1626 | One action has mixed names: "Đã bỏ stage" / "Unstage thất bại" / button "Bỏ stage" | DESIGN.md 6 (one name per action); ux-writing-platforms-a11y/1.2 | Use "Bỏ stage" everywhere ("Bỏ stage thất bại: …") | S
- GT-14 [P3] GitScreen.kt:803-809 | The branch PickerButton (with a chevron) does not open a picker; it switches to the Branches tab | ui-components-patterns/0 Interactive matches behaviour | Open a small branch list dialog, or drop the chevron and use ChoiceChip styling | S

## PullRequestsPanel.kt

- PR-1 [P2] PullRequestsPanel.kt:147-149, 384-391 | When `gh` is not logged in or the network fails, the list shows "Không có PR nào đang mở", the same as a real empty result | ui-components-patterns/11 Separate error vs empty; ux-heuristics-community/3 | Keep a `listError`. Show EmptyState "Không tải được PR" with a hint (for example "Đăng nhập GitHub trong màn GitHub") and a "Thử lại" action | S
- PR-2 [P2] PullRequestsPanel.kt:1019-1025 | Base-branch chips always offer "main", "master" and "develop", even if they do not exist, so it is easy to pick a non-existent base | ux-heuristics-community/4 Prevent invalid choices | Build the chips from `branches` only and preselect the remote default (origin/HEAD) or the first of main/master that exists | S
- PR-3 [P2] PullRequestsPanel.kt:1004-1017 | The create-PR title and body are `rememberSaveable` and lost when leaving the Git screen; "Huỷ" also discards an edited body without asking | ux-heuristics-community/4 Protect work in progress | Store the draft with GT-1's store. Confirm Huỷ only if the body differs from the prefill | S
- PR-4 [P2] PullRequestsPanel.kt:357-368, 819-828 | List refresh and per-check external-link buttons are 32dp | ux-writing-platforms-a11y/Checklist targets | Remove the size overrides | S
- PR-5 [P3] PullRequestsPanel.kt:531 | "Đã gộp" uses ClaudeAmber (accent) as a status colour, which breaks the "accent only for the primary action" rule | DESIGN.md 2 Màu; type-color-craft/2.7 | Use TextSecondary (merged is a neutral end state) | S
- PR-6 [P3] PullRequestsPanel.kt:491-495 | In the list, CI state is a 14dp coloured icon only; the computed `check.label` is never shown | type-color-craft/2.8 Never colour alone | Add the short label in caption after the icon (e.g. "2 lỗi") when state is failure or pending | S
- PR-7 [P3] PullRequestsPanel.kt:697-702 | The tab label "Đánh giá và bình luận (n)" is long and pushes "Tệp thay đổi" off-screen in narrow panes | ux-writing-platforms-a11y/1.6 Length | Use "Thảo luận (n)" | S

## GitHubScreen.kt

- GH-1 [P2] GitHubScreen.kt:43-53 | The default state (`ghInstalled=true, loggedIn=false`) renders an amber "Chưa đăng nhập" badge and a Primary "Đăng nhập GitHub" before the first fetch returns, even for a logged-in user | ux-heuristics-community/3 Never fake state | Make the state nullable. Until loaded, show a "Đang kiểm tra…" hint in the SettingRow and disable the buttons | S
- GH-2 [P3] GitHubScreen.kt:176-194 | The error card has no retry and no dismiss | ux-heuristics-community/4 Error + next step | Add a trailing Ghost "Thử lại" (calls `loadGitHubStatus`) | S
- GH-3 [P3] GitHubScreen.kt:196-208, 278-283 | "Đã lưu định danh Git" persists. Save is always enabled, even with no change or an invalid email | ui-components-patterns/3 Forms validation | Enable Save only when the values differ from `status`; check the email on blur; auto-clear the notice | S

## TerminalScreen.kt

- TM-1 [P1] TerminalScreen.kt:1289-1291, 1478-1482 | The tab X and the side-panel X call `closeTerminalTab`, which kills the PTY at once (l.625). A dev server or long job dies on one tap of a 32dp button, with no undo | ux-heuristics-community/4 Scale friction to consequence | If the terminal is alive, confirm "Kết thúc terminal ‹tên›? Tiến trình đang chạy sẽ bị dừng" (Danger "Kết thúc"). Exited tabs close without asking | S
- TM-2 [P2] TerminalScreen.kt:1604-1619 | The cwd·cols×rows label is drawn over the bottom-right of the xterm area, covering the last rows of output (progress bars, the right prompt, vim's status line) | layout-spacing-motion/3 Nothing over content | Move it into the extra-keys bar at the right end (it already has PanelBg), or into the top bar subtitle | S
- TM-3 [P2] TerminalScreen.kt:1341-1437 | The error, status and "Phát hiện máy chủ web" strips are inserted above the terminal. Each one shrinks the xterm, so it refits and sends a resize to the PTY (TUI apps redraw), and output jumps | layout-spacing-motion/3 Layout stability | Show them as an overlay row at the bottom of the terminal Box, or in the extra-keys bar (the preview hint fits as a compact Tonal "Mở :5173") | M
- TM-4 [P2] TerminalScreen.kt:1742-1757 | Tapping a localhost link opens a confirmation dialog ("Mở trong Xem trước?") before doing what was asked | ui-components-patterns/6 Modal only when task cannot proceed; DESIGN.md 4.9 | Open Preview directly. If an external browser is also wanted, long-press the link | S
- TM-5 [P2] TerminalScreen.kt:1500, 1766, 1792 | Picking a folder or project to open a terminal also calls `onSelectProjectPath`, which switches the shared project for Chat, Files and Git (MainActivity.openTerminalAtDirectory does the same). Opening a shell in `/sdcard` changes the whole app's project without warning | ux-heuristics-community/6 No silent changes | Only spawn or focus the terminal. Switch the project only from the PickerButton's project list, and say so in the dialog subtitle | S
- TM-6 [P2] TerminalScreen.kt:1844-1853, 1383-1389, 1426-1434 | Tab, notice and preview close buttons are 32dp. The tab close only exists on the selected tab, so closing another tab takes two taps on a hidden control | ux-writing-platforms-a11y/Checklist targets; ui-components-patterns/0 | Use 40dp. Show the close button on every tab, or add the same action to the side-panel row only | S
- TM-7 [P3] TerminalScreen.kt:1044 | Font size clamps at 9sp, below the 12sp floor set tonight | type-color-craft/1.1 Nothing under 12px | Clamp to 11..24 (the mono font at 11 reads like UI 12) | S
- TM-8 [P3] TerminalScreen.kt:645 | The xterm selection colour is a hardcoded orange rgba, which clashes with the 12 non-orange palettes | DESIGN.md 1 (no hardcoded colours) | Derive it from `ClaudeAmber` at alpha 0.28 (dark) / 0.22 (light) | S
- TM-9 [P3] TerminalScreen.kt:1319-1329 | The font −/sp/+ controls take about 110dp of the top bar on every screen, for something rarely changed (pinch already works) | layout-spacing-motion/1 Hierarchy | Move them to a ⋮ menu or the side panel | S

## JobSheet.kt

- JS-1 [P2] JobSheet.kt:79-93 | Poll failures are ignored. If the daemon drops, the sheet shows "Đang chạy" and a spinner forever | ux-heuristics-community/3 Silent long jobs look hung | Count consecutive failures. After 3, show the caption "Mất kết nối tới daemon, đang thử lại" in DangerRed under the header | S
- JS-2 [P2] JobSheet.kt:96-100 | Each new line forces the log to scroll to the bottom, so the user cannot read earlier output while the job runs | ux-heuristics-community/3 Do not auto-scroll streaming text | Auto-scroll only when the last item is already visible | S
- JS-3 [P2] JobSheet.kt:301-336 | The stdin field and "Gửi mã" show for every job (fetch, push, PR checkout), where they are noise | ui-anti-slop/4 Structural tells | Show the input only when `job.codes`/`job.urls` are non-empty or the kind is login/auth | S
- JS-4 [P3] JobSheet.kt:174-178 | The end-state label "Lỗi hoặc đã dừng" does not say which | ux-writing-platforms-a11y/1.4 | Show "Đã huỷ" vs "Thất bại (mã N)" from state/exitCode | S
- JS-5 [P3] JobSheet.kt:180-199, 253-257, 330-335 | A hand-built Dialog copies AppDialog, and there are three Tonal buttons ("Sao chép mã", "Gửi mã" and the URL ones) in one sheet | DESIGN.md 3, 4.10 | Use AppDialog(maxWidth = 640.dp). Make "Sao chép mã" the one Tonal button and the rest Ghost | S
- JS-6 [P3] JobSheet.kt:106 | "Đã sao chép … vào bộ nhớ tạm" while Terminal says "Đã chép" | DESIGN.md 6 one name per action | "Đã chép mã" / "Đã chép log" | S

## FolderPickerDialog.kt

- FP-1 [P2] FolderPickerDialog.kt:92 | Confirm returns `pathInput`, which may be a hand-typed path that was never loaded or validated, so a typo opens a non-existent project | ux-heuristics-community/4 Prevent invalid choices | Confirm `currentPath` unless `pathInput` was loaded. If they differ, run `loadDirectory(pathInput)` first and confirm on success | S
- FP-2 [P2] FolderPickerDialog.kt:138-156, 196-202 | After a failed load the error row and "Không có thư mục con" both show; the second is false | ui-components-patterns/11 Separate error vs empty | Show the empty state only when `errorMsg == null` | S
- FP-3 [P3] FolderPickerDialog.kt:161-202 | The list area changes height between loading (160dp) and the list (up to 330dp), so the dialog jumps | layout-spacing-motion/3 Layout stability | Fix the list area at `height(330.dp)` | S

## Summary

Counts: P1 7 (EX-1, EX-2, EX-3, EX-4, GT-1, GT-2, TM-1), P2 38, P3 27, 72 findings in total.

Top 8:
1. EX-1: Explorer tabs and unsaved edits vanish when leaving the screen (even via its own "Hỏi agent").
2. EX-2: Closing a dirty editor tab discards edits without a prompt.
3. TM-1: The terminal tab X kills the running process with no confirmation.
4. GT-1: The Git commit message draft is lost on navigation (PR-3 is the same bug for the PR form).
5. GT-2: A 32dp red discard button sits next to the 32dp stage button on every file row.
6. EX-3: Hardcoded syntax colours give about 2:1 comment contrast on light palettes (editor and chat code blocks).
7. EX-4: Tree ⋮, tab close and search clear are 28-32dp in the main file workflow.
8. PR-1 / GT-4 / FP-2: Failed loads render as empty states ("Không có PR nào", "Chưa có commit nào").

Fix batches (no file shared between batches):

| Batch | Files | Findings | Size |
|---|---|---|---|
| B1 Explorer state and safety | ExplorerScreen.kt | EX-1, EX-2, EX-3, EX-4, EX-5, EX-6, EX-7, EX-8, EX-9, EX-10, EX-11, EX-12 | L |
| B2 Document viewers | DocumentViewers.kt | DV-1 … DV-9 | M |
| B3 Git screen | GitScreen.kt | GT-1 … GT-14 (the GT-1 store also holds PR fields; expose a small internal API) | M |
| B4 PR and GitHub | PullRequestsPanel.kt, GitHubScreen.kt | PR-1 … PR-7, GH-1 … GH-3 (PR-3 uses the B3 store; run after B3 or keep a local store in this file) | M |
| B5 Terminal | TerminalScreen.kt | TM-1 … TM-9 | M |
| B6 Preview | PreviewScreen.kt | PV-1 … PV-9 | M |
| B7 Sheets and pickers | JobSheet.kt, FolderPickerDialog.kt | JS-1 … JS-6, FP-1 … FP-3 | S |

Outside group B (for the owner of Ui.kt and MainActivity.kt): add `contentDescription` to
`AppIconButton`. A `rememberSaveableStateHolder()` around the Crossfade in MainActivity.kt:382 would
fix EX-1, GT-1 and PR-3 for all screens at once (S), instead of per-screen stores.
