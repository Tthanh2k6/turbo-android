# Audit A: chat

Read-only audit. Nothing in the code was edited.

## Files read

| File | Lines |
|---|---|
| Screens.kt | 2453 |
| ProjectsSidebar.kt | 913 |
| QueueStrip.kt | 332 |
| ComposerPopups.kt | 573 |
| CommandPalette.kt | 564 |
| MarkdownText.kt | 1123 |
| Attachments.kt | 762 |
| FileChangesCard.kt | 597 |
| V6Controls.kt | 1124 |
| Context: DESIGN.md (207), Ui.kt (754), DesignSystem.kt (539), MainActivity.kt 265-297 (follow-bottom logic) and 2239-2285 (streaming append) | |

Skills read: checklists and matching sections of ui-anti-slop, layout-spacing-motion, ui-components-patterns,
ux-heuristics-community (and references/ai-agent-ux.md), type-color-craft, ux-writing-platforms-a11y,
design-styles-atlas, design-process-and-systems, brand-logo-icon-craft.

## Verdict

The chat screen follows the system well: tokens are used throughout, there is no card-in-card, the
copy is plain Vietnamese and the tool steps are already one line per step. The main problems are
about reading and feedback, not decoration. Prose runs the full width of a 13" panel with tight
leading. Between sending a message and the first token, nothing appears where the user is looking.
Long-press selection fails on any paragraph that contains a link or file path. Four flows can
silently destroy work: the draft is overwritten in three places, pending attachments are lost on
rotation, and one tap reverts a file. A 6dp edge handle is the only way to bring the rail back.

## Findings

Format: `id [P] File.kt:line | problem | skill/section | fix | size`

### Screens.kt

- A01 [P1] Screens.kt:423-433 | Reading measure. The `LazyColumn` items fill the whole column. Only `contentPadding` start/end 20dp limits it, so on a 13" landscape panel prose runs about 200ch. The composer (2089-2093) is also full width. | type-color-craft/1.2 Measure; layout-spacing-motion/8 checklist ("prose capped at about 65-80ch") | Keep the list full width so a swipe anywhere still scrolls it, set `horizontalAlignment = Alignment.CenterHorizontally`, and give every row `Modifier.widthIn(max = ChatColumnMax).fillMaxWidth()` with `private val ChatColumnMax = 720.dp`. At 16sp Be Vietnam Pro averages about 8.8dp per character, so 680-720dp is about 75-80ch. Code blocks, tables and `FileChangesCard` may break out to about 960dp. Centre the composer `Column` on the same 720-760dp. Drop the 290dp end padding: the centred column already clears the thumbnail. | M
- A02 [P1] Screens.kt:434-453, 1076, 1394 | Waiting feedback. After Send nothing is added at the end of the transcript until the first token or tool event, which can take 5-30s. The only signals are a static agent-colour dot and "Đang chạy…" in the top bar, plus the Stop button. The sidebar shows a spinner for the same state, so the two disagree. "· đang trả lời…" is static text in the message header, far from where the text grows. The same silence returns between a finished tool step and the next event. | ux-heuristics-community/3 "Match feedback to the wait"; ai-agent-ux "feel alive through state: thinking, partial, final" | Add a final list row when `sessionState == "running"` and the last row is neither a partial assistant message nor a running tool step: agent dot, `SpinningRing(12.dp)`, "Đang nghĩ…", and elapsed time after 5s ("Đang nghĩ… 42 giây"). In the top bar, replace the static dot at 1076 with `SpinningRing(activeVis.tint, 10.dp)` so it matches the sidebar. | M
- A03 [P1] Screens.kt:417-419, 642-645, 869-871 | Lost input. `draftText = prompt` (quick prompt), `draftText = qItem.text` (queue item to composer) and `draftText = edited` ("Đưa xuống ô nhập") replace whatever the user has typed, with no warning or undo. | ux-heuristics-community/4 "Protect work in progress" | Write one private `insertIntoDraft(text)`: if the draft is blank, set it; otherwise append `"\n\n" + text`. Use it at all three call sites. | S
- A04 [P1] Screens.kt:185 | `pendingAttachments` is a `remember { mutableStateListOf() }`. The activity declares no `configChanges`, so rotating the tablet (it is used in both orientations) throws away picked and uploaded attachments, while the draft (`rememberSaveable`) survives. | ux-heuristics-community/4 "keep drafts, attachments … persist locally before upload" | Hoist pending attachments into a ViewModel or save the uploaded paths with `rememberSaveable` and a custom Saver (localId, name, mime, size, uploadedPath). Rebuild thumbnails from `AttachmentThumbnailCache`. | M
- A05 [P1] Screens.kt:1652-1687 | Tool-step rows expand on tap, but nothing shows that they can: no chevron or other hint, unlike the group header at 1555. The row is also 32dp tall (`heightIn(min = 32.dp)`), under the 36dp dense minimum. The output an expert needs to check what the agent did is hidden behind an invisible control. | ux-heuristics-community/13 "every clickable thing visibly clickable"; ui-components-patterns/0 | Add a 12dp `CHEVRON_RIGHT`/`CHEVRON_DOWN` in `TextMuted` before the status icon (or replace the tool icon with it on hover/expanded). Raise to `heightIn(min = 36.dp)`. | S
- A06 [P2] Screens.kt:1650 | `remember(item.tool, item.summary) { toolStepLabel(item) }` reads `item.inputFormatted` but does not key on it. If the input arrives after the summary, the "description" never replaces the raw summary. | design-process-and-systems/Design QA | Key on `item.inputFormatted` too. | S
- A07 [P2] Screens.kt:1682-1686 | A failed step shows only a red "Lỗi" badge. The error text appears only after expanding, and a running step never shows how long it has been running (long builds look hung). | ux-heuristics-community/3 "silent long jobs look hung"; 4 "say what happened" | Failed step: add a second line with the first line of `resultText`, `TextSecondary`, caption, maxLines 1. Running step: after 3s show elapsed seconds (`tnum`, caption, `TextMuted`) before the spinner. | S
- A08 [P2] Screens.kt:1713-1767 | Tool parameters and results (mono `Text` in wells) cannot be selected or copied, and the approval command at 2376 cannot be either. | ux-heuristics-community/13 "selection left alone" | Wrap both wells in `SelectionContainer` and add a "Chép" Ghost compact button in the "Tham số"/"Kết quả" label row (same pattern as `MarkdownCodeBlockCard`). | S
- A09 [P2] Screens.kt:455-470 | Likely flicker (verify on device). "Xuống cuối" depends on `listState.canScrollForward`. While the list follows a stream, each token grows the last item one frame before `scrollToItem` runs in MainActivity, so the button can flash on every token. It is also read directly in the body of the whole screen, so every toggle recomposes the screen. | layout-spacing-motion/3 "Layout stability … nothing flickers" | Show it only when the user is really away from the bottom: `val showJump by remember { derivedStateOf { val li = listState.layoutInfo; val last = li.visibleItemsInfo.lastOrNull(); last == null || last.index < li.totalItemsCount - 1 || last.offset + last.size - li.viewportEndOffset > 200 } }`. Read it in a small private composable. While away, label it "Có nội dung mới" when the row count has grown. | S
- A10 [P2] Screens.kt:1347-1353, 1415-1424 | SelectionContainer on a streaming message. The text changes on every token, so a selection in progress resets or jumps, and follow-bottom scrolls under the selection handles (only list drags stop following). | ux-heuristics-community/3 "do not change content under a reader" | Wrap the partial message in `DisableSelection` (or skip `SelectionContainer` while `item.partial`), and enable selection once it is final. Cross-message selection is not needed. | S
- A11 [P2] Screens.kt:1352, 1420 | Line height for messages is 22sp on 16sp text (1.375). That is tight for long Vietnamese prose with stacked diacritics. | type-color-craft/1.3 "about 1.5 for body" | Use 24sp for both the user bubble and the assistant `MarkdownText` call (and the composer field at 2111/2122). | S
- A12 [P2] Screens.kt:432 | `spacedBy(10.dp)` gives every row the same gap, so a new turn (user message) looks as close as two tool steps in one turn. | layout-spacing-motion/2 "tighter inside groups than between them" | Use `spacedBy(4.dp)` and add `Modifier.padding(top = 20.dp)` to `UserBubble` (not on the first row). | S
- A13 [P2] Screens.kt:1303 | `TurnResult -> Unit`: nothing marks the end of a turn. When the agent finishes, the only signal is that the Stop button disappears. | ux-heuristics-community/3 "confirm success visibly"; ai-agent-ux | Render a one-line footer in caption/`TextMuted`: "Xong · 2 phút 13 giây" (and the token count if available), aligned with the assistant text. | S
- A14 [P2] Screens.kt:1363-1369 | "Sửa & gửi lại" under the bubble opens the generic "Tin nhắn" menu, where the user must tap "Sửa & gửi lại" again before the edit dialog appears. | ux-writing-platforms-a11y/1.2 "buttons name the outcome" | Set `editResendTarget` directly. Keep "Gửi lại" as a second Ghost button next to it. | S
- A15 [P2] Screens.kt:1404-1410 (+ MarkdownText.kt:969) | The ⋮ on agent messages opens a dialog with only "Sao chép" (already the copy icon beside it) and "Chọn văn bản" (inline selection already works). It is a dialog for nothing. | ui-components-patterns/6 "modal only when the task cannot proceed"; DESIGN.md 4.9 | Remove the ⋮ on assistant messages and stop calling `MessageActionsDialog` and `SelectMessageTextDialog` from Screens. The functions in MarkdownText can be deleted later. | S
- A16 [P2] Screens.kt:2099 | The composer is capped at `heightIn(max = 110.dp)` (about 4 lines). Long prompts on a 13" screen are hard to review before sending. | layout-spacing-motion/8 "density matches the user" | Raise the cap to about 240dp (or 35% of `maxHeight` via `BoxWithConstraints`); it scrolls internally after that. | S
- A17 [P2] Screens.kt:175 | `draftText` is not keyed to the session. A half-written prompt follows the user to another session and is sent there. | ux-heuristics-community/4 "Protect work in progress" | Keep a `Map<sessionId, String>` (saveable) and read or write the entry for `activeSessionId`. | M
- A18 [P2] Screens.kt:1883-1905 | `ErrorNoticeRow` has no next step and its text cannot be selected (errors often contain paths or commands). | ux-heuristics-community/4 "Error messages … next step" | Wrap the message in `SelectionContainer` and add a trailing `AppButton("Gửi lại", Ghost, compact)` that resends the last user message. | S
- A19 [P2] Screens.kt:1920-1929 | The minimised "Màn hình live" Tonal button always floats at the top right of the transcript, over the first visible lines, even in coding sessions that never touch the device. The label mixes English. | layout-spacing-motion/3 "sticky chrome takes a small share"; DESIGN.md 6 | Move it into `ChatTopBar` actions as `AppIconButton(Ic.PHONE, selected = !thumbMinimized)` and only float the expanded card. | S
- A20 [P2] Screens.kt:91-95 | The empty-session sample prompts are Android device-control tasks ("Mở Cài đặt rồi vào mục Wi-Fi") in a coding-agent console. | ux-writing-platforms-a11y/1.1; ui-anti-slop/3 copy tells (generic placeholder content) | Use project-aware samples: "Tóm tắt cấu trúc dự án này", "Chạy test và sửa lỗi đầu tiên", "Xem git diff và viết commit message". | S
- A21 [P2] Screens.kt:2291-2299 | The approval sheet is modal and cannot be dismissed, so the user cannot scroll up to read the agent's reasoning before deciding. | ui-components-patterns/6 (non-modal panel for parallel work); ai-agent-ux "human review that actually reviews" | Allow `onDismissRequest` to collapse it to a persistent strip above the composer ("Agent đang chờ duyệt · Xem") instead of discarding. Keep Allow/Deny only in the expanded state. | M
- A22 [P2] Screens.kt:240-250, 258-268 | Picking a large file (up to 20MB) gives no feedback until it is read and base64-encoded on IO. The chip appears seconds later. | ux-heuristics-community/3 "acknowledge within about 300ms" | Add a placeholder `PendingAttachment(uploading = true)` with the display name immediately, then replace it in place. | S
- A23 [P3] Screens.kt:1390-1400 | Every assistant chunk in a turn (between tool steps) repeats the "• Claude Code" header line. | ui-anti-slop/4 structural tells (repetition) | Show the header only on the first assistant message after a user message; later chunks show only the hover/copy controls. | S
- A24 [P3] Screens.kt:2176-2186, 2042-2048 | The send button and floating Stop are hand-built at 40dp, under the 44dp primitives. Stop uses a hardcoded `Color.White` on `DangerRed`. | ux-writing-platforms-a11y/3 targets | Make them 44dp. Use `OnAccent`-style luminance logic for the Stop label colour. | S
- A25 [P3] Screens.kt:2133-2140 | The only keyboard shortcut is Ctrl+Enter. There is no Esc to stop, no ↑ to edit the last message, and no hint that Ctrl+Enter exists. | ux-heuristics-community/8 power users | Add Esc to stop when running and ↑ on an empty composer to edit the last message. Show "Ctrl+Enter để gửi" in the placeholder when a hardware keyboard is attached. | S
- A26 [P3] Screens.kt:422 (+ MarkdownText.kt:534) | Each token rebuilds all display rows and re-parses the whole message's markdown. This is O(n) per token on long answers. | layout-spacing-motion/5 motion performance | Memoise rows by item id and parse only the tail block of a partial message (reuse blocks before the last blank line). | M

### MarkdownText.kt

- A27 [P1] MarkdownText.kt:735-752 | `pointerInput { detectTapGestures(onLongPress = { onLongPress?.invoke() }, …) }` is attached to every paragraph, list item and heading that contains a link or a file reference. It always passes a non-null long-press handler, so it consumes the long press and the parent `SelectionContainer` never starts a selection. Agent replies are full of file paths, so long-press selection fails in the paragraphs that matter most. | ux-heuristics-community/13 "selection left alone" | Build links with `withLink(LinkAnnotation.Clickable(tag) { onOpenUrl(it) })` (Compose BOM 2025.05 supports it). Drop the custom `pointerInput` and `onTextLayout` tap mapping. If you keep the custom path, pass `onLongPress = null` when the caller did not supply one. | M
- A28 [P2] MarkdownText.kt:528, 564, 637 | The default `lineHeight` is 22sp at 16sp, the paragraph gap is 8dp and the list-item gap is 4dp. Blocks read as one slab. | type-color-craft/1.3 | Default `lineHeight = 24.sp`, block gap `spacedBy(12.dp)`, list gap 6dp, and headings `padding(top = 8.dp)`. | S
- A29 [P2] MarkdownText.kt:569-573 | The heading scale is inverted. h2 is the same size as body (16sp) and h3 and below are 14sp, smaller than the paragraph text under them. | type-color-craft/1.6 hierarchy; ui-anti-slop/2 "type hierarchy with no intent" | h1: `TextSize.title` 18/26 SemiBold. h2: 16/24 SemiBold. h3 and below: 16/24 Medium. Never go below body. | S
- A30 [P3] MarkdownText.kt:371-382 | Inline code that looks like a path is coloured with the accent but not underlined, while URLs are underlined. Plain inline code has an `ElevatedSurface` background with no horizontal padding, which is almost invisible in some light palettes. | type-color-craft/2.5 accent roles | Underline file references like links. Give inline code a hair-space before and after (` `) or use `CodeSurface`. | S
- A31 [P3] MarkdownText.kt:553-559, 542 | URL open failures are swallowed, and a file reference does nothing when `onOpenFile == null`. | ux-heuristics-community/3 "a click that does nothing" | Show a short inline or snackbar message "Không mở được liên kết". Do not mark text as a link when there is no handler. | S
- A32 [P3] MarkdownText.kt:852-866 | Long code lines only scroll horizontally. Inside `SelectionContainer` a horizontal drag fights selection handles, and there is no wrap option. | type-color-craft/1.13 | Add a "Xuống dòng" Ghost toggle in the code-block header next to "Chép". | S
- A33 [P3] MarkdownText.kt:910 | Table header cells call `parseInlineMarkdownToAnnotated` on every recomposition (not remembered). | design-process-and-systems/6 perf | Wrap it in `remember(header)`. | S
- A34 [P3] MarkdownText.kt:1031-1075, 1113-1121 | `SelectMessageTextDialog` is obsolete (inline selection exists) and uses 14/21 instead of the chat's reading size. The edit-and-resend field is 14sp while the composer is 16sp. | DESIGN.md 4.9 | Delete the dialog once A15 lands. Use `TextSize.reading`/24sp in the edit field. | S

### QueueStrip.kt

- A35 [P1] QueueStrip.kt:265-274 | Tapping the text of a queued item silently moves it to the composer (overwriting the draft, see A03) and removes it from the queue. There is no affordance and no undo. | ux-heuristics-community/2 affordance; 4 undo | Remove the row `clickable`. Add an explicit `AppIconButton(Ic.EDIT)` "Sửa", and only remove the item from the queue when the edited text is queued or sent again. | S
- A36 [P2] QueueStrip.kt:167-171 | The queue-mode toggle appears twice: the `ChoiceChip` "Xếp hàng" here and the `AppButton` "Xếp hàng (n)" in the composer, both bound to the same state. | DESIGN.md 4.10 | Keep the composer control only. In the strip, show the state as text ("Gửi sẽ xếp hàng"). | S
- A37 [P2] QueueStrip.kt:321-326 | × removes a queued prompt immediately with no undo. A prompt can be long. | ux-heuristics-community/4 "undo for local actions" | Keep the row greyed with "Đã xoá · Hoàn lại" for 5s before calling `onRemoveItem`. | S
- A38 [P2] QueueStrip.kt:204, 303-326 | The drag handle and ↑ ↓ × are 32dp and packed edge to edge, with a high risk of mis-taps (× sits next to ↓). | ux-writing-platforms-a11y/3 targets | Make them 36dp, with an 8dp gap before ×. Hide ↑ ↓ until the row has focus or long-press (the drag handle already covers reordering). | S
- A39 [P3] QueueStrip.kt:174-180 | "Tạm dừng" shows when the queue is empty and only queue mode is on, so the user pauses nothing. | ui-components-patterns/0 states | Show it only when `localItems.isNotEmpty()`. | S

### ComposerPopups.kt

- A40 [P2] ComposerPopups.kt:179-221, 294-343 | The @ file popup and the / command popup have no hardware-keyboard support (↑ ↓ to move, Enter/Tab to accept, Esc to close). The first row is not highlighted. | ux-writing-platforms-a11y/3.4 keyboard; ux-heuristics-community/8 | Add a `selectedIndex` with `ElevatedSurface` highlight. Handle keys in the composer's `onPreviewKeyEvent` (it is in Screens.kt, so expose a callback or state holder). | M
- A41 [P2] ComposerPopups.kt:149-154, 179-183, 294-297 | The popups are placed in the column above the composer, so the transcript shrinks and moves each time the hit count changes while typing. | layout-spacing-motion/3 "no local reflow … on each keystroke" | Give the list a fixed height while open (for example `height(220.dp)` when there is at least one hit) or overlay it with `Popup` anchored above the composer. | S
- A42 [P2] ComposerPopups.kt:420-468 | `SlashModelPickerDialog` is dead code (`showSlashModelDialog` is never set to true) and hardcodes outdated model IDs (`claude-sonnet-4-6` …). | design-process-and-systems/3 governance | Delete it and `showSlashModelDialog`. | S
- A43 [P3] ComposerPopups.kt:167-169 | The search error shows a raw exception message. | ux-writing-platforms-a11y/1.4 | "Không đọc được thư mục. Kiểm tra kết nối daemon." | S

### CommandPalette.kt

- A44 [P2] CommandPalette.kt:503-505, 438-443 | The highlighted row is always index 0 and there is no ↑ ↓ navigation. Enter always runs the first entry. | ux-writing-platforms-a11y/3.4; ui-components-patterns/9 search | Track `selectedIndex` (reset on query change), move it with ↑ ↓ through `onPreviewKeyEvent`, and auto-scroll the list to it. | S
- A45 [P2] CommandPalette.kt:377-386 | There is no relevance ranking. Commands always come first and file hits skip the text filter, so typing a session name and pressing Enter runs a command or opens a file. Typing "đẩy" and pressing Enter runs `git push`. | ui-components-patterns/9 "exact matches first" | Score each entry (exact or prefix title 3, word-prefix 2, contains 1, keywords 0.5), sort by score, then category. Require score of 2 or more before Enter runs a Git command. | S
- A46 [P3] CommandPalette.kt:556-562 | Every row repeats its category in micro text at the right. There are no section headers, so a 60-row list is hard to scan. | layout-spacing-motion/1 hierarchy | When the query is empty, group by category with `SectionHeader` and drop the trailing label. | S

### Attachments.kt

- A47 [P2] Attachments.kt:374-381, 752-760 | The image preview dialog shows the downsampled thumbnail (at most about 512px) stretched to 760dp, so it looks blurry on a 13" panel. | ui-components-patterns/15 media | Keep the source `Uri` or `dataBase64` in `PendingAttachment` and decode at screen size for the preview. For sent messages, fetch the full image with `fetchAttachmentBitmap`. | M
- A48 [P2] Attachments.kt:314-320, 355 | A failed upload shows "Lỗi · thử lại", but the real error is hidden and retry is triggered by tapping anywhere on the chip, which the user cannot see. | ux-heuristics-community/4 "name the cause and the next step" | Add an explicit `AppIconButton(Ic.REFRESH)` and show `item.error` on a caption line under the chip row (`DangerRed` icon, `TextSecondary` text). | S
- A49 [P3] Attachments.kt:693-709 | Non-image attachments in sent messages cannot be tapped. | ux-heuristics-community/2 affordance | Make them open in Files through `onOpenFileInExplorer` (add an optional parameter). | S
- A50 [P3] Attachments.kt:587-590 | A picked recent image is greyed out and cannot be unpicked from the strip. | ux-heuristics-community/6 control | A second tap removes it from `pendingAttachments` (needs a callback). | S

### FileChangesCard.kt

- A51 [P1] FileChangesCard.kt:277-286, 428-435 | "Hoàn tác" reverts an agent's edit on disk in one tap, both on the row (Ghost) and in the diff dialog (Danger). There is no confirmation and no way to re-apply, and the row button sits right next to the folder icon. | ux-heuristics-community/4 "scale friction to consequence"; ai-agent-ux "undoable per turn" | Two-step inline confirm: first tap changes the button to "Xác nhận hoàn tác" (Danger, compact) for 4s, second tap reverts. After success keep "Đã hoàn tác". If the daemon can, offer "Áp dụng lại" from `change.diff`. | S
- A52 [P2] FileChangesCard.kt:543-553 | Diff text is drawn in `StatusGreen`/`DangerRed` on a 14% tint of the same colour. These pairs are not covered by the automatic contrast fix for muted text and fall below 4.5:1 on several light palettes. | type-color-craft/2.2, 2.7 "status colours never carry meaning alone" | Draw line text in `TextPrimary`. Keep the tinted row background and colour only a 1-char "+"/"−" gutter. | S
- A53 [P3] FileChangesCard.kt:59, 251-253 | The card opens expanded even for 20-file turns, and every row carries a mono tool badge ("Edit"/"Write") that adds noise. | ui-anti-slop/2 "pills, tags, badges on everything" | Open collapsed when there are more than 5 files. Drop the per-row tool badge (keep it in the diff dialog header). | S
- A54 [P3] FileChangesCard.kt:562-575 | The line-number columns are a fixed 38dp, so 5-digit line numbers get clipped. Diff lines cannot be selected. | type-color-craft/1.11 | Size the column from the max line number (`tnum`). Wrap the diff in `SelectionContainer`. | S

### ProjectsSidebar.kt

- A55 [P2] ProjectsSidebar.kt:638-643 | A session whose last run failed (`state == "error"`) looks identical to an idle one. Only "running" is shown. | ux-heuristics-community/3 system status | Show a `DangerRed` 7dp dot when `effectiveState == "error"`. Keep the agent colour for idle sessions. | S
- A56 [P2] ProjectsSidebar.kt:599-600, 628, 685 | Session rows are 40dp, and the + and ⋮ buttons are 32dp, below the 36dp dense minimum. ⋮ is the only visible way into the menu (long-press is hidden). | ux-writing-platforms-a11y/3 targets | Make rows 44dp and trailing buttons 36dp. | S
- A57 [P2] ProjectsSidebar.kt:169-174 | Sort is an icon-only toggle whose "selected" background means "sorted by name". The current order cannot be read. | brand-logo-icon-craft/5 "abstract concepts get text"; ux-heuristics-community/3 toggles show state | Use a `PickerButton("Gần đây"/"Tên")`, or `MenuRow`s in the header ⋮. | S
- A58 [P2] ProjectsSidebar.kt:266-298 | Content search with 0 hits shows only "Kết quả trong nội dung · 0". There is no empty or error state, and a failed search looks the same as no results. | ui-components-patterns/11 "separate empty, error and no-results states" | Add "Không có phiên nào chứa “…”" in caption under the header, and a distinct error line with a "Thử lại" Ghost. | S
- A59 [P2] ProjectsSidebar.kt:833-861 | The New session dialog lets the user pick an agent badged "Chưa đăng nhập", and "Tạo phiên" stays enabled. The session then fails later in chat. | ux-heuristics-community/4 "prevent invalid choices" | While the agent is selected and not ready, show an inline line with "Đăng nhập" next to the Agent header, and label the primary button "Tạo phiên (chưa đăng nhập)" or disable it. | S
- A60 [P3] ProjectsSidebar.kt:309-321, 343-347 | Pinned sessions appear twice (pinned section and project list). Tapping a project header to collapse it also changes the selected project. | layout-spacing-motion/3 stability | Hide pinned sessions inside their project, or mark them. Make the chevron collapse only and the name select. | S
- A61 [P3] ProjectsSidebar.kt:191, 425, 765, 786 | The home path `"/home/thanh"` is hardcoded four times (also ComposerPopups 119/240, CommandPalette 95, FileChangesCard 77/115). | design-process-and-systems/3 tokens | Use one `DEFAULT_HOME` constant, or read it from the daemon. | S
- A62 [P3] ProjectsSidebar.kt:736 (+ V6Controls.kt:179) | `Ic.SPARKLES` is used for "Thu gọn ngữ cảnh" and for the "Tự động" permission mode. The sparkle is a recognised AI-UI tell and means neither thing. | ui-anti-slop/2 "sparkle … stars" | Compact: an arrows-inward or `MINUS` glyph. Auto: `PLAY`. | S

### V6Controls.kt

- A63 [P1] V6Controls.kt:109-115 | `HiddenRailEdgeHandle` is the only way to bring back a hidden rail, and its hit area is 6dp wide. That is unusable by finger. | ux-writing-platforms-a11y/3 "targets 44pt/48dp" | Keep the 4dp visual bar but make the clickable box 24dp wide (transparent), or 44dp tall around the bar, and add a horizontal swipe from the edge. | S
- A64 [P2] V6Controls.kt:236-266 | The permission-mode chip always uses `Ic.SHIELD_ALERT` (the shield with "!") for safe modes such as "Hỏi từng bước". The bypass branch is a hand-built 36dp `Row` that copies `PickerButton`. | brand-logo-icon-craft/5 "icons for meaning"; DESIGN.md 3 | Use `spec.icon` (LOCK, EDIT, FILE…) in the normal branch, and reserve SHIELD_ALERT plus `DangerRed` for bypass. Replace the hand-built row with a private `DangerPickerButton` kept in sync with `PickerButton`, or ask group owning Ui.kt for a `PickerButton(color = …)` parameter. | S
- A65 [P2] V6Controls.kt:883-928, 1074 | Auto-compact threshold: a `Slider` and a row of eight 32dp stop cells set the same value. That is two controls for one setting, and the cells are small. | DESIGN.md 4.10; ui-components-patterns/4 sliders | Keep one: the stop cells as `ChoiceChip`s (40dp), and drop the Slider. | S
- A66 [P3] V6Controls.kt:297-330 | While following the default mode, no mode row shows which mode is actually in effect. Only "Theo mặc định" is selected. | ux-heuristics-community/3 "mode indicator next to the value" | Add the hint "đang dùng" (caption, `TextMuted`) to the effective spec row. | S
- A67 [P3] V6Controls.kt:690-753 | In the model picker the effort chips sit under a list up to 320dp tall. In landscape with the keyboard open (search field focused) they are pushed out of view. Named `…Sheet`, it is actually a dialog. | layout-spacing-motion/3 | Put "Mức suy nghĩ" above the model list (it is the more frequent change), or pin it in the actions area. | S

## Counts

- P1: 9 (A01, A02, A03, A04, A05, A27, A35, A51, A63)
- P2: 37 (A09 is counted here but becomes P1 if the flicker is confirmed on device)
- P3: 21
- Total: 67

## Top 8

1. A01 Screens.kt: prose runs about 200ch. Centre a 680-720dp column; code, tables and the diff card may break out to about 960dp; centre the composer on the same column.
2. A02 Screens.kt: nothing appears at the end of the transcript while the agent thinks. Add a "Đang nghĩ… 42 giây" row and a spinner in the top bar.
3. A27 MarkdownText.kt: long-press selection is blocked in any paragraph with a link or path. Switch to `LinkAnnotation`.
4. A03 Screens.kt: the draft is overwritten by a quick prompt, by moving a queue item back, and by "Đưa xuống ô nhập". Append instead.
5. A51 FileChangesCard.kt: a one-tap file revert with no confirmation or undo. Add a two-step inline confirm.
6. A04 Screens.kt: pending attachments are lost on rotation. Save them with `rememberSaveable` or a ViewModel.
7. A05 Screens.kt: tool-step rows hide their output behind an invisible 32dp tap target. Add a chevron and make them 36dp.
8. A35 QueueStrip.kt: tapping a queued item silently removes it and overwrites the draft. Add an explicit "Sửa".

## Fix batches (no file shared between batches)

| Batch | Files | Findings | Size |
|---|---|---|---|
| B1 Chat column and feedback | Screens.kt | A01-A26 (start with A01, A02, A03, A04, A05, A11, A12, A13, A09, A10) | L (split into B1a A01/A11/A12/A16 layout, B1b A02/A07/A09/A13/A22 feedback, B1c A03/A04/A14/A15/A17/A18 input safety, B1d A05/A06/A08 tool rows; run sequentially since they share the file) |
| B2 Markdown reading | MarkdownText.kt | A27-A34 (A26 tail parsing optional) | M |
| B3 Composer helpers | QueueStrip.kt, ComposerPopups.kt, CommandPalette.kt | A35-A46 (A40 needs a key callback from Screens: land it after B1 or expose a state holder only) | M |
| B4 Turn artefacts | FileChangesCard.kt, Attachments.kt | A47-A54 (A49/A50 add optional params; call sites in Screens wait for B1) | M |
| B5 Sidebar and controls | ProjectsSidebar.kt, V6Controls.kt | A55-A67 (A64 optional Ui.kt parameter belongs to the Ui.kt owner) | M |

Notes for implementers:
- A01 and A11 change shared visual rhythm. Check both orientations and at least one light and one dark palette after B1, then B2.
- The follow-bottom logic itself lives in MainActivity.kt (265-297, not in this group). A09 and A10 are written so they need only Screens.kt.
- Compile check: `~/Projects/turbo-tools/check.sh <files>`.
