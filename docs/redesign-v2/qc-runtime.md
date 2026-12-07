# QC runtime: redesign v2 (đọc code, chưa chạy trên máy)

Phạm vi: mọi tệp .kt trong `app/src/main/java/vn/trungthanh/turboandroid/`, đối chiếu FIXES.md "Tiến độ" F1–F20.
Chỉ ghi lỗi đã kiểm bằng cách đọc code (và bytecode của material3 1.3.2 / foundation 1.8.1 trong
~/.gradle khi cần biết hành vi thư viện). Định dạng: `[LOẠI] Tệp:dòng | chuyện gì xảy ra | bằng chứng | cách sửa tối thiểu`.

Tổng: 0 CRASH chắc chắn, 5 BUG, 3 RISK.

## Phát hiện

- [RISK] Screens.kt:140,308 + ExplorerScreen.kt:127 + MainActivity.kt:419 | Bundle trạng thái có thể vượt
  giới hạn binder → `TransactionTooLargeException` (app crash khi xoay máy hoặc ra nền) |
  Manifest không có `configChanges` nên mỗi lần xoay đều lưu state. `rememberSaveableStateHolder` ở
  MainActivity giữ state của mọi màn đã mở trong cùng một Bundle. `SessionDraftsSaver` lưu nháp của
  mọi phiên (kể cả phiên đã xoá) và không giới hạn độ dài: dán một log 300k ký tự vào ô soạn là đã ~600 KB.
  Explorer tự cho phép 120k ký tự ≈ 240 KB UTF-16 (chú thích ở dòng 124 cho rằng hạn mức Bundle "chừng 1 MB",
  nhưng thực tế 1 MB là bộ đệm binder dùng chung, nên giữ dưới ~500 KB). Những chuỗi khác cũng lưu không giới hạn:
  `editedText` (MarkdownText.kt:1062, cả tin nhắn gốc), `commitMessage` (GitScreen.kt:104), `draftBody`
  (PullRequestsPanel.kt:83), `promptText` (SchedulesScreen.kt:776), `envText` (McpScreen.kt:599) |
  Giới hạn trong `SessionDraftsSaver`: tối đa khoảng 16k ký tự mỗi nháp và 64k tổng (phần vượt giữ trong một
  object của tiến trình như `ExplorerOversizeEdits`). Hạ `TAB_TEXT_SAVE_BUDGET` xuống ~40_000. Chỉ lưu nháp
  của các phiên còn tồn tại.

- [BUG] PreviewScreen.kt:161 (+ MainActivity.kt:155, 920-927) | Sau khi xoay máy hoặc tiến trình bị dựng lại,
  Xem trước thôi tự tải lại khi agent sửa tệp | `lastHandledReloadTick` là `rememberSaveable` nên được khôi phục
  (vd 5). `fileChangeReloadTick` là trường của Activity, không có trong `onSaveInstanceState`, nên quay về 0.
  Điều kiện `fileChangeReloadTick > lastHandledReloadTick` (dòng 249) vì vậy sai cho tới khi bộ đếm vượt giá trị cũ |
  Đổi dòng 161 thành `remember { mutableIntStateOf(fileChangeReloadTick) }`, hoặc lưu `fileChangeReloadTick`
  trong `onSaveInstanceState`.

- [BUG] FileChangesCard.kt:610,689 (cũng GitScreen.kt:2009,2064) | Cuộn ngang diff giật về 0 hoặc không cuộn được |
  Mọi dòng của LazyColumn dùng chung một `ScrollState` (`hScroll`), mỗi dòng một độ rộng. Khi đo, mỗi
  `horizontalScroll` ghi `state.maxValue` bằng độ tràn của dòng đó, và setter kẹp `value` về `maxValue`
  (đã kiểm `ScrollState.setMaxValue` trong bytecode foundation 1.8.1). Dòng ngắn đo sau cùng (dòng trống,
  `@@`) đặt `maxValue = 0`, nên cả khối không cuộn được hoặc nhảy về 0. PDF (DocumentViewers.kt:961) và bảng tính
  không bị vì mọi dòng cùng bề rộng `rowWidth` |
  Bọc cả cột chữ diff trong một `horizontalScroll` duy nhất (cột ngang với độ rộng bằng dòng dài nhất), hoặc cho
  mọi dòng cùng `Modifier.width(maxLineWidth)` trước khi gắn `hScroll`.

- [BUG] MainActivity.kt:735-745 (RailEdgeOverlayWidth = 16dp, dòng 2698) | Khi thanh điều hướng ẩn, mép trái
  16dp của mọi màn không còn nhận chạm hay kéo: chạm vào đó mở lại thanh điều hướng. Bị ảnh hưởng: nút đầu của
  thanh trên, hàng sidebar dự án, cột trái của xterm, ô soạn và tay cầm chọn chữ ở mép | Một `Box` trong suốt,
  `fillMaxHeight().clickable{}` + `railRestoreSwipe`, khai báo sau `Crossfade` trong cùng Box nên nằm trên và
  nhận chạm trước | Bỏ `.clickable` (chỉ giữ vuốt ngang từ mép) hoặc giới hạn chiều cao (như 160dp của F5),
  để 44dp do tay kéo 28dp + lề rail đảm nhận.

- [BUG] QueueStrip.kt:101-110,125-133 | Bấm × một mục hàng đợi rồi chuyển phiên trong vòng 5s: lệnh xoá bị
  âm thầm huỷ, hoặc xoá nhầm mục của phiên mới | QueueStrip vẫn ở nguyên trong cây khi đổi phiên (Screens.kt:897-917),
  nên `pendingRemovals` sống tiếp. `LaunchedEffect(queueState.items)` chỉ huỷ job có id không còn trong danh sách
  mới. Id dự phòng theo chỉ số `"q-$i"` (DaemonClient.kt:4528) trùng giữa các phiên, nên job vẫn chạy và
  `removeActiveSessionQueueItem` (MainActivity.kt:1723) xoá mục cùng id ở phiên đang mở |
  Ghi kèm sessionId khi bấm × và gọi xoá theo đúng phiên đó (hoặc chạy ngay mọi lệnh xoá đang chờ khi
  `activeSessionId` đổi, giống `onDispose`).

- [BUG] ExplorerScreen.kt:535-540, GitScreen.kt:137-142, GitHubScreen.kt:128-139 | Thông báo 4s tắt sớm khi
  cùng một câu xuất hiện lại (vd chép đường dẫn hai lần, lưu cùng tệp hai lần) | `LaunchedEffect(statusNotice)`
  khoá theo chuỗi: gán lại đúng chuỗi cũ không chạy lại hiệu ứng, nên bộ đếm cũ vẫn tắt thông báo mới |
  Khoá theo một bộ đếm/ID (`data class Notice(id = nanoTime, text)`) như `AppNotice` ở MainActivity.

- [RISK] Screens.kt:676,1879 + MainActivity.kt:2251-2255,2577,2669 | Khoá trùng trong LazyColumn của chat →
  `IllegalArgumentException: Key … was already used` | Khoá của hàng = `item.id`. Chỉ khử trùng khi `seq > 0`;
  `seq` thiếu thì `optInt("seq", 0)` = 0. F4 nay hiện TurnResult thành hàng, nên hai sự kiện `result` không
  có seq cho hai hàng `"res-0"` (tương tự `"user-0"`, `"ast-0"`). Lỗi cục bộ `"err-${currentTimeMillis()}"`
  trùng nếu hai lỗi xảy ra trong cùng một mili giây (14 chỗ gọi `appendLocalError`) |
  Khi `seq <= 0`, thêm một bộ đếm tăng dần trong Activity: `"res-$seq-${localCounter++}"`.

- [RISK] Ui.kt:267 | Nhấn giữ một AppIconButton có `contentDescription` (kẹp giấy, camera, @, / ngay cạnh ô
  soạn) mở một tooltip có thể nhận focus: ô nhập mất focus và bàn phím ảo đóng; với bàn phím rời, Ctrl+Enter
  không còn tới ô nhập cho tới khi chạm lại | Mặc định `focusable` của `TooltipBox` trong material3 1.3.2 là `true`
  (bytecode: bit mặc định 16 → `iconst_1` cho tham số 4) | Truyền `focusable = false` cho `TooltipBox`.

## Đã kiểm, không có lỗi
- Mọi `rememberSaveable` đều giữ kiểu lưu được (String/Boolean/Int/Float/String?) hoặc có Saver đưa về
  ArrayList chuỗi/ArrayList<Any?> nguyên thuỷ (`SessionDraftsSaver`, `PendingAttachmentsSaver`, `OpenTabsSaver`;
  `rawMtime` chỉ giữ Number/String). Không có data class, Uri, Map hay enum nào bị lưu thiếu Saver.
- `Crossfade` + `SaveableStateProvider(screen)`: Crossfade không bao giờ dựng hai nội dung cùng khoá. Nhóm cài
  đặt chuẩn hoá về một khoá. Holder thứ hai trong SettingsHub được khoá theo mục.
- Khoá lazy mới: tiêu đề nhóm của bảng lệnh (`header-<category>`) không trùng vì khi có nhóm, mục giữ thứ tự gốc
  và các loại đứng liền nhau. `"thinking"`, `toolgroup-…`, khoá theo id trong lịch, sidebar, popup (lệnh đã
  khử trùng theo tên thường ở DaemonClient.kt:3963) đều không trùng.
- Cuộn lồng: `AppDialog(scrollable = true)` chỉ dùng ở JobSheet, và LazyColumn log nằm trong
  `heightIn(max = 300.dp)`. Nội dung hộp thoại ở trong `weight(1f, fill = false)` nên có giới hạn chiều cao.
  `AppMenu` không chứa Lazy/SubcomposeLayout. Không có AppIconButton nào nhận `align`/`weight` (TooltipBox sẽ bỏ qua).
- Bám đáy: MainActivity.kt:315 lấy `buildTimelineDisplayRows(timeline).size - 1`, khớp với các hàng ở Screens.kt:676.
  Hàng "thinking" là chỉ số `displayRows.size`, và `scrollToItem(…, Int.MAX_VALUE)` kẹp về tận đáy nên cũng thấy được.
- Bộ đếm: ThinkingRow, ToolStepElapsed, hoàn tác hai chạm, hoàn lại 5s của QueueStrip (có `onDispose`), poll
  của JobSheet đều huỷ theo vòng đời composable, không có vòng lặp tự kích lại.
- Phím: popup chỉ nhận ↑ ↓ Enter Tab Esc khi không giữ Ctrl/Alt/Meta, nên Ctrl+Enter vẫn gửi. Enter thường vẫn
  xuống dòng khi không có popup. Bảng lệnh nhận Enter trong ô tìm riêng của nó.
- `LinkAnnotation.Clickable` trong SelectionContainer: không gắn `pointerInput` khi `onLongPress == null`, và
  handler đi qua `rememberUpdatedState`.
