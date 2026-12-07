# QC thiết kế sau đợt sửa v2 (F1–F20)

Cách kiểm: đọc DESIGN.md, Ui.kt, DesignSystem.kt, FIXES.md "Tiến độ", rồi grep toàn bộ `*.kt` (không chạy app).
Đối chiếu checklist ui-anti-slop §6 và ui-components-patterns "Checklist".

**Đã sạch (không cần làm):**
- Không còn `DropdownMenu`, Material `Checkbox/Switch/TextField/Slider/Button` ngoài Ui.kt.
- Mọi `AppIconButton` đều có `contentDescription` (kiểm bằng script).
- Không còn `fontSize = N.sp` trần, `.uppercase()` trên chữ hiển thị, `letterSpacing`, hay nền pha màu cho điều khiển (chỉ còn ở dòng diff, được phép).
- Chính tả thống nhất: Huỷ 18 / Hủy 0, Xoá 35 / Xóa 0, Tuỳ 6 / Tùy 0. "Thử lại" dùng nhất quán (45 chỗ).
- Cả 31 mục P1 của audit A/B/C đều đã đánh dấu xong trong Tiến độ. Chỉ C15 còn sót một phần (mục đầu tiên dưới đây).
  GT-2 thay "hoàn tác" bằng hộp xác nhận vì daemon không có API khôi phục; DESIGN chấp nhận cách này.

Định dạng: `[P] Tệp:dòng | vấn đề | cách sửa | cỡ`

## AppTheme.kt
- [P1] AppTheme.kt:397-401 | C15 mới sửa một nửa. Chữ đã bù fontScale, nhưng chế độ gọn vẫn nhân `density` ×0.9 nên mọi vùng chạm co lại: 44dp → 39.6, nút 36 → 32.4, ChoiceChip 40 → 36. DESIGN §2 ghi "chế độ gọn … không bớt vùng chạm" | Giữ `Density`, làm chế độ gọn bằng một `CompositionLocal` khoảng đệm (`LocalSpacing`) mà Ui.kt đọc cho padding | M
- [P3] AppTheme.kt:614,675 | còn `TextSize.micro` / `TextSize.label` | `caption` / `body` | S
- [P3] AppTheme.kt:615 | nhãn rail cỡ caption, lineHeight 15 (tối thiểu 16) | `16.sp` | S
- [P3] AppTheme.kt:556-561 | nút ẩn rail đặt tên qua `Modifier.semantics` nên không có gợi ý khi nhấn giữ như các nút khác | truyền tham số `contentDescription` | S

## Ui.kt
- [P2] Ui.kt:198 | `AppButton(compact = true)` cao 36dp, được dùng khoảng 80 lần (Thử lại, Xem thêm, Chép, Hoàn lại, Ghost trên thanh trên). DESIGN chỉ cho 36dp với nút icon trong hàng dày | Giữ phần nhìn thấy 36dp, vùng chạm 44dp: thêm `minimumInteractiveComponentSize()` hoặc một Box ngoài `heightIn(min = 44.dp)` | S
- [P2] Ui.kt:815-884 | Nhãn của `AppTextField` là một `Text` đứng riêng, không gắn vào ô nhập. TalkBack đọc ô nhập không có tên ở mọi biểu mẫu (MCP, Lịch, Cài đặt) | Trên `BasicTextField` thêm `semantics { contentDescription = label ?: placeholder }` | S
- [P3] Ui.kt:778 | Không có tham số `focusRequester`/cỡ chữ, nên F12 bỏ "focus ô đầu" và A34 bỏ ô sửa 16sp | Thêm `focusRequester: FocusRequester? = null` gắn vào `BasicTextField` và `textSize: TextUnit = TextSize.body` | S
- [P3] Ui.kt:973-1017 | Có 40+ chỗ tự viết `action = { AppButton("Thử lại", Ghost, compact) }`, kèm wrapper `AgentsNoticeView`, `ScheduleNoticeView` | Thêm `onRetry: (() -> Unit)? = null` vào `InlineNotice` | S
- [P3] Ui.kt:997 | Lỗi dùng ba icon khác nhau: `Ic.INFO` (InlineNotice), `Ic.SHIELD_ALERT` (EmptyState lỗi ở Explorer, DocumentViewers, Terminal, Attachments; đây là icon của chế độ bỏ qua quyền), chấm màu | Thêm `Ic.ALERT` (vòng tròn có dấu !) cho mọi trạng thái lỗi | S
- [P3] Ui.kt:308,355 | `ChoiceChip`/`PickerButton` cao 40dp, dưới sàn 44 của §2 (xem mục DESIGN.md) | Hoặc ghi rõ trong DESIGN "chip 40", hoặc nâng vùng chạm lên 44 | S
- [P3] Ui.kt:514,575,700 | `ListRow`/`SettingRow`/`MenuRow` gọi `clickable` mà không có `role` | `role = Role.Button` | S

## DesignSystem.kt
- [P2] DesignSystem.kt:600-601 | `formatRelativeAge` trả nguyên chuỗi ≤4 ký tự (ví dụ "8h", "2d": đơn vị tiếng Anh) và biến mọi "HH:mm" thành "vừa xong", tức báo dữ liệu mới trong khi không phải. Hàm này dùng ở Git log, PR, thanh bên, Lịch | Hiểu "HH:mm" là giờ hôm nay rồi tính khoảng cách; đổi `h`/`d`/`m` thành giờ/ngày/phút; còn lại trả "" | S
- [P3] DesignSystem.kt:551-593 | `TextPromptDialog` (5 chỗ gọi: đổi tên tệp/phiên/nhánh) không có nhãn, đóng khi chạm ra ngoài, đóng trước khi máy chủ trả lời | `dismissOnOutside = false`; thêm tham số tuỳ chọn `loading`, `error` | S
- [P3] DesignSystem.kt:503 | Dấu tích của `AgentTagChip` khi chọn tô màu agent; DESIGN chỉ cho màu agent ở chấm | Dấu tích `TextPrimary` | S
- [P3] DesignSystem.kt:293-314 | `IconTile` đã @Deprecated, không còn chỗ gọi | Xoá | S

## DESIGN.md
- [P2] DESIGN.md:65 vs 266, 227 | Ba con số cho vùng chạm: §2 "tối thiểu 44dp, 36 cho hàng dày"; dòng 266 "vùng chạm 40–44dp"; §5 Chat bảo nút chép/⋮ "cỡ 32" (Screens.kt làm đúng như vậy) | Một quy tắc: 44; 40 cho chip/picker; 36 chỉ cho icon trong hàng dày; sửa "cỡ 32" thành 36 | S
- [P3] DESIGN.md:172 | Câu "SchedulesScreen là trang còn phải chuyển" đã cũ (F12 đã làm xong) | Xoá | S
- [P3] DESIGN.md §6 | Không có bảng từ, nên câu chữ đã lệch nhau (xem phần "Câu chữ" bên dưới) | Thêm bảng: làm mới = "Tải lại"; lỗi tải = "Thử lại"; hoàn lại thao tác = "Hoàn tác"; bỏ chỉnh sửa = "Bỏ thay đổi"; "Chép"/"Đã chép"; hộp thoại = "Huỷ"; hộp chỉ đọc = "Đóng" (Ghost) | S

## ExplorerScreen.kt
- [P2] ExplorerScreen.kt:631-655 | Thanh lỗi tự dựng (SHIELD_ALERT + Text `TextSize.label` + nút X), không có "Thử lại" | `InlineNotice(kind = Error, onDismiss, action = Thử lại)` | S
- [P2] ExplorerScreen.kt:1832-1858 | `FileContextMenuDialog` là menu ⋮/nhấn giữ nhưng dựng bằng `AppDialog` (DESIGN §5: "Không mở AppDialog làm menu") | Dùng `AppMenu` neo vào ⋮ của hàng; nhấn giữ mở cùng menu đó | M
- [P3] ExplorerScreen.kt:643,1113,1637,1712,1734 | Còn `TextSize.label` | `body` | S
- [P3] ExplorerScreen.kt:1849 | "Sao chép đường dẫn" nhưng thông báo là "Đã chép đường dẫn", nơi khác cũng dùng "Chép" | "Chép đường dẫn" | S
- [P3] ExplorerScreen.kt:1096 | "Làm mới cây tệp" | "Tải lại cây tệp" | S
- [P3] ExplorerScreen.kt:1558 | EmptyState lỗi dùng `Ic.SHIELD_ALERT` | `Ic.ALERT` | S
- [P3] ExplorerScreen.kt:1642-1652 | Tab chưa lưu chỉ được báo bằng chấm vàng; nút đóng chỉ đọc "Đóng ‹tên›" | contentDescription "Đóng ‹tên› (chưa lưu)" | S

## GitScreen.kt
- [P2] GitScreen.kt:1041-1062 (gọi ở 617) | `GitErrorBar` tự dựng, cùng mẫu với Explorer, không có "Thử lại" | `InlineNotice(Error)` + Thử lại | S
- [P3] GitScreen.kt:919 | contentDescription "Làm mới" | "Tải lại" | S
- [P3] GitScreen.kt:828 | "Ẩn/hiện danh sách" không theo trạng thái (các màn khác ghi "Ẩn …"/"Hiện …") | Đổi theo trạng thái | S

## ProjectsSidebar.kt
- [P2] ProjectsSidebar.kt:788-850 | `ProjectActionDialog` và `SessionActionDialog` là menu dựng trong `AppDialog`, mở từ ⋮ 36dp và nhấn giữ hàng; `SessionActionDialog` còn được gọi ở Screens.kt:1106 | `AppMenu` neo vào ⋮ (`MenuRow` giữ nguyên); chỉ dùng hộp cho đổi tên và xác nhận xoá | M
- [P2] ProjectsSidebar.kt:510-513, 883 | `NewSessionDialog` đóng trước khi tạo phiên. Lỗi rơi vào chat của phiên khác (MainActivity:1946). Chạm ra ngoài mất lựa chọn. `onLoginAgent` chưa được truyền (ghi chú F20) | Giữ hộp mở, Primary có `loading`, lỗi là `InlineNotice` trong hộp; `dismissOnOutside = false`; thêm tham số `onOpenAgentsPage` | M

## MainActivity.kt
- [P2] MainActivity.kt:1946 | "Không tạo được phiên mới" bị `appendLocalError` đẩy vào dòng chat (DESIGN §5: lỗi của màn X không vào chat) | Callback trả kết quả cho `NewSessionDialog`; nếu không thì dùng `showAppNotice` | S

## Screens.kt
- [P2] Screens.kt:1857 | Nút chép của tin agent 32dp, dưới sàn 36 cho hàng dày | 36dp (cùng lúc sửa DESIGN) | S
- [P2] Screens.kt:2685-2696 | Nút Gửi tự dựng có `onClickLabel` nhưng không có tên, không có role. TalkBack đọc ra một nút không tên | `semantics { contentDescription = "Gửi"/"Xếp hàng"; role = Role.Button }` | S
- [P3] Screens.kt:2503-2509 | `onSolidColor` chép lại logic tương phản của Ui.kt, kèm hex `0xFF0B0C0E` | Đưa `onColorFor(bg)` công khai lên Ui.kt rồi dùng | S
- [P3] Screens.kt:3023 | `compactTokens` cho "24k", còn `formatTokenCount` cho "24.3K" (DESIGN §6: một định dạng token) | Dùng `formatTokenCount` (cả ở V6Controls.kt:988) | S
- [P3] Screens.kt:206 | `formatElapsedVi` và `UsageScreen.fmtDuration` là hai bộ định dạng thời lượng | Giữ một bộ trong DesignSystem.kt | S
- [P3] Screens.kt:2737 | Nút "Làm mới" ở màn hình thiết bị | "Tải lại" | S
- [P3] Screens.kt:1300-1309 | Badge kết nối chạm được nhưng cao 36dp, không có role và không có nhãn hành động | 44dp + `onClickLabel = "Mở cài đặt kết nối"` | S

## PullRequestsPanel.kt
- [P2] PullRequestsPanel.kt:660,683-689,691,696 | Thanh trên của chi tiết PR: nút Về / Tải lại / Mở GitHub 36dp và một hộp vòng quay tự dựng 36dp. Đây không phải hàng dày, và thanh danh sách đã là 44 (PR-4) | Bỏ `size` (44); vòng quay đặt trong ô 44dp | S
- [P3] PullRequestsPanel.kt:1147-1225 | Ô của form PR dùng `SectionHeader` làm nhãn, không như form MCP/Lịch dùng `AppTextField(label)` | Dùng `label =` (giữ nút Ghost ở hàng tiêu đề) | S

## MarkdownText.kt
- [P2] MarkdownText.kt:1065 | `EditAndResendMessageDialog`: chạm ra ngoài là mất bản đang sửa | `dismissOnOutside = false` | S
- [P3] MarkdownText.kt:937,1030 | Còn `TextSize.label` | `body` | S

## Tệp lẻ
- [P2] V6Controls.kt:146 | `HeaderSidebarToggleButton` (nút đầu tiên trên thanh trên của Chat) 36dp, trong khi `Ic.SIDEBAR` ở các màn khác 44 | Bỏ `size` | S
- [P3] V6Controls.kt:656 | "Làm mới danh sách model" | "Tải lại …" | S
- [P3] SchedulesScreen.kt:285 | contentDescription "Làm mới" | "Tải lại" | S
- [P3] SettingsScreen.kt:754 | Còn `TextSize.label` | `body` | S
- [P3] SettingsScreen.kt:771-772 | Viết cứng accent `0xFFE57C48` (bản sao màu mặc định của theme) | Hằng số trong AppTheme.kt | S
- [P3] TerminalScreen.kt:1066,1381 | Cỡ chữ terminal ép trong 11..24, nên chữ xuống được 11sp (DESIGN: không chữ nào dưới 12 ở bất kỳ thiết lập nào) | 12..24, hoặc ghi ngoại lệ cho terminal vào DESIGN | S
- [P3] TerminalScreen.kt:1549,1569 | Nút trong EmptyState là Primary; MCP, Lịch, Preview dùng Tonal | Tonal | S
- [P3] DocumentViewers.kt:548 | Nút làm lại sau lỗi ghi "Tải lại", không phải "Thử lại"; icon lỗi SHIELD_ALERT (dòng 540) | "Thử lại", `Ic.ALERT` | S
- [P3] DocumentViewers.kt:1747-1750 | lineHeight 28/21 dưới mức tối thiểu cho display (30) và reading (22) | 30 / 22 | S
- [P3] JobSheet.kt:255 | "Đóng" là Primary khi việc đã xong | Ghost hoặc Tonal | S
- [P3] QueueStrip.kt:474 | "Hoàn lại" (hoàn tác xoá); trong khi FileChangesCard dùng "Hoàn tác" cho việc bỏ sửa của agent: cùng một từ chỉ hai việc khác nhau | Hàng đợi: "Hoàn tác". FileChangesCard: "Bỏ sửa này" | S
- [P3] UsageScreen.kt:180,1091 | "Dữ liệu lúc HH:mm:ss"; DESIGN §5 và Preview dùng HH:mm | HH:mm | S
- [P3] AgentsScreen.kt:312 vs V6Controls.kt:835 | "Tự thu gọn ngữ cảnh" và "Tự động thu gọn" cho cùng một việc | Một tên: "Tự thu gọn ngữ cảnh" | S
- [P3] Attachments.kt:389 | Dòng lỗi tải lên dùng SHIELD_ALERT | `Ic.ALERT` | S

## Đếm
P1: 1 · P2: 15 · P3: 40 · tổng 56.

## Lô sửa đề xuất (tệp không chồng nhau; Q1 trước, Q2–Q5 song song sau Q1)
- **Q1 — Nền** · `Ui.kt`, `DesignSystem.kt`, `AppTheme.kt`, `DESIGN.md` · M.
  Làm: chế độ gọn bằng `LocalSpacing` (P1); vùng chạm 44 cho AppButton compact; ngữ nghĩa nhãn, `focusRequester` và `textSize` cho AppTextField; `InlineNotice(onRetry)`; `Ic.ALERT`; `onColorFor`.
  Chuyển `formatTokenCount` và `formatDuration` vào DesignSystem; sửa `formatRelativeAge`; xoá `IconTile`.
  DESIGN.md: thống nhất quy tắc vùng chạm, thêm bảng từ, xoá câu về Lịch.
- **Q2 — Tệp + Git** · `ExplorerScreen.kt`, `GitScreen.kt` · M.
  Hai thanh lỗi chuyển sang InlineNotice; menu tệp thành AppMenu; câu chữ (Chép, Tải lại); tab chưa lưu; bỏ `TextSize.label`.
- **Q3 — Chat + thanh bên** · `ProjectsSidebar.kt`, `Screens.kt`, `MainActivity.kt`, `V6Controls.kt` · L.
  Menu dự án/phiên thành AppMenu (chỗ gọi Screens.kt:1106 neo vào ⋮ của ChatTopBar); NewSessionDialog giữ mở, báo lỗi trong hộp và nối `onOpenAgentsPage`.
  Ngữ nghĩa nút Gửi; nút chép 36, nút bảng bên 44; dùng một bộ định dạng token và thời lượng; badge kết nối; "Tải lại".
- **Q4 — Công cụ** · `PullRequestsPanel.kt`, `MarkdownText.kt`, `TerminalScreen.kt`, `DocumentViewers.kt`, `JobSheet.kt`, `Attachments.kt` · M.
  Thanh trên PR 44; nhãn form PR; `dismissOnOutside` cho hộp sửa tin; cỡ chữ terminal tối thiểu 12; icon lỗi và "Thử lại"; lineHeight; nút Primary.
- **Q5 — Cài đặt + danh sách** · `SettingsScreen.kt`, `SchedulesScreen.kt`, `AgentsScreen.kt`, `UsageScreen.kt`, `QueueStrip.kt`, `FileChangesCard.kt` · S.
  Câu chữ (Tải lại, Hoàn tác, tên tự thu gọn, HH:mm); hằng số màu accent; bỏ `TextSize.label`; bỏ wrapper Thử lại khi đã có `onRetry`.
