# Brief: v6 app UI (owner requests 19/11/2026 12:xx)

Kotlin/Compose app in `app/src/main/java/vn/trungthanh/turboandroid/`. Use the theme tokens from `AppThemeState.palette`, Vietnamese UI text, and only the existing dependencies (Android SDK classes are fine). Put new code in new files where possible. Keep the chat layout: assistant replies are frameless at full width; user messages are framed on the right.

## 1. File viewers in the Files tab (ExplorerScreen)
Owner: "add basic viewers so I can read files easily: Word, PDF, Excel, images…"
- `GET /api/files/raw?path=&root=` now returns the bytes with the right Content-Type for:
  - images: png jpg webp gif bmp svg ico heic;
  - pdf, docx, xlsx, pptx, odt, ods, csv, tsv (max 32 MB).
  - Use `DaemonApi.fetchFileRawBytes`.
- New file `DocumentViewers.kt`, opened in the editor tab area instead of the "binary file" message:
  - **PDF**: `android.graphics.pdf.PdfRenderer` on a temp file in `cacheDir`. Render pages lazily in a `LazyColumn` at screen width. Add a page counter "Trang 3/12" and pinch zoom.
  - **DOCX**: unzip with `java.util.zip.ZipInputStream`, then parse `word/document.xml` with `XmlPullParser`.
    - Show paragraphs, headings (from `w:pStyle` Heading1..6 / Title), bold/italic runs, bullet and numbered lists (`w:numPr`), tables (`w:tbl`) as grids, and line breaks.
    - Images can be skipped with a placeholder "[ảnh]".
  - **XLSX / ODS**:
    - For xlsx, parse `xl/workbook.xml` (sheet names), `xl/_rels/workbook.xml.rels`, `xl/sharedStrings.xml` and `xl/worksheets/sheetN.xml`.
    - Show sheet tabs, a grid with column letters and row numbers, and a sticky header.
    - Support horizontal and vertical scroll, inline strings, numbers and booleans.
    - Cap at 5000 rows × 100 columns per sheet and say so when a sheet is cut.
  - **PPTX**: list the slides with their text (`ppt/slides/slideN.xml`, `a:t`), one card per slide.
  - **CSV/TSV**: the same grid as xlsx.
  - **Images**: already handled; add pinch zoom and pan, and a "vừa màn hình / 100%" toggle.
  - Unknown binaries keep the current message.
  - Every viewer has a header with the file name, size, and an "Mở bằng ứng dụng khác" action. That action writes to `cacheDir` and uses `FileProvider` only if one is already declared; otherwise hide it.
  - Parse off the main thread (`Dispatchers.IO`). Show a loading state and an error state.

## 2. Collapsible side bars, like VS Code
Owner: "let me hide the side bars; tapping the current tab collapses it, like VS Code."
- Tapping the active item in the left activity rail (Chat, Tệp, Git, Terminal, Thống kê) collapses or expands that view's side panel. Examples: the projects/sessions list in Chat, the file tree in Tệp, the changes list in Git.
- Tapping another item opens it with its panel shown.
- A small toggle button in each screen header does the same. Ctrl+B on a hardware keyboard toggles it.
- Remember the collapsed state per tab (SharedPreferences).
- The rail itself can be hidden too, with a long-press on the active item or Ctrl+Shift+B. When hidden, show a thin 6dp edge handle to bring it back.
- Animate width changes (`animateContentSize` / `AnimatedVisibility`, about 180 ms).

## 3. Permission modes (backend done; see docs/BRIEF_PERMISSION_MODES.md)
- API:
  - `GET/PATCH /api/settings` has `permissionMode` (manual | accept-edits | plan | auto | bypass; default auto).
  - `PATCH /api/sessions/:id {permissionMode: mode|null}`.
  - Session objects carry `permissionMode`.
- Chat header: a mode chip with an icon and label opens a menu like Claude Code's: "Hỏi từng bước", "Tự sửa tệp", "Lập kế hoạch", "Tự động", "Bỏ qua hỏi". Each entry has a one-line description, and the current one has a check mark.
  - Bypass shows a red chip.
  - Shift+Tab cycles the modes.
  - A "Theo mặc định" entry clears the session override.
- Settings hub > An toàn: radio cards for the 5 modes, plus a list of the hard rules that always stay on: banking/wallet/VNeID apps, password fields, su/sudo/mount/reboot/rm -rf /, writes outside /home/thanh and /sdcard.

## 4. Model + thinking effort picker (backend in progress; see docs/BRIEF_MODELS_EFFORT.md)
- Parse `GET /api/agents` → `models: [{id,label,efforts[],defaultEffort,isDefault}]`, `defaultModel`, `defaultEffort`.
  - Parse tolerantly: fall back to the old flat string list in `models` or `modelIds`.
- Tapping the agent chip in the chat header opens a sheet:
  - agent tabs;
  - a search box;
  - the model list grouped by family, with the default marked;
  - a segmented control of efforts, showing only those the selected model supports: Thấp / Vừa / Cao / Rất cao / Tối đa (low/medium/high/xhigh/max; minimal shows as "Tối thiểu").
  - Buttons: "Áp dụng cho phiên này" → `PATCH /api/sessions/:id {model, effort}`; "Đặt làm mặc định" → `PATCH /api/agents/:id {defaultModel, defaultEffort}`.
- Chip text example: "Claude · Opus 5.5 · Cao".
- On the Agent page: default model and default effort per agent, using the same picker.

## 5. Auto-compact (backend in progress; see docs/BRIEF_AUTOCOMPACT.md)
- Settings hub > Agent (or a new "Ngữ cảnh" card):
  - an on/off switch;
  - a stepped slider with the stops 50, 60, 70, 75, 80, 85, 90, 95 % (default 75) and tick labels;
  - a one-line explanation: "Khi ngữ cảnh đạt mức này, agent tự thu gọn hội thoại để giảm chi phí mỗi lượt".
- Optional per-agent overrides in an expandable section.
- Chat:
  - A "Thu gọn ngay" item in the session menu → `POST /api/sessions/:id/compact`.
  - Show the `compacted` event as a small divider row "Đã thu gọn ngữ cảnh".
  - Show `status: compacting` in the status line.
- The context meter in the Thống kê tab draws a tick mark at the session's threshold.

## 6. Cost display
- Claude result events now carry the per-turn `costUsd`; the running total is in `costCumulative`.
- `costUsd` may be null when it is unknown. Show "—" for it, not $0.
- Session cost in the Thống kê tab = the sum of the known per-turn costs.
