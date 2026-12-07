# Redesign v2 Turbo Android theo bộ 9 skill thiết kế: kế hoạch chạy đêm 05→06/12/2026

Người thực hiện: phiên Claude chính (điều phối) và các phiên phụ **chỉ dùng model opus**.
Hạn mức: phiên 5 giờ hồi lúc **00:40 (06/12, giờ VN)**. Được dùng đến **75%** của phiên đó rồi dừng.

## 0. Quy tắc chung (bắt buộc)

- **Đo hạn mức:** `python3 ~/Projects/turbo-tools/claude_usage.py --session` in % phiên 5 giờ.
  API này bị chặn nếu gọi dày, nên chỉ gọi **trước mỗi pha và trước khi giao mỗi phiên phụ**, cách nhau ít nhất 5 phút.
  - Dưới 60%: chạy bình thường.
  - Từ 60% đến dưới 70%: không mở pha mới lớn, chỉ giao lô sửa nhỏ.
  - Từ **70%**: không giao thêm phiên phụ; chờ các phiên đang chạy xong rồi sang mục 6. Phiên phụ đang chạy tiêu thêm khoảng 3–5%, nên tổng sẽ dừng quanh 75%.
- **An toàn máy:** tối đa **3 phiên phụ** cùng lúc. Không chạy song song nhiều tiến trình nặng. Gradle build thì xong phải `./gradlew --stop`. Trước khi build kiểm tra `free -m`; cột available dưới 1.5 GB thì chờ.
- **Phạm vi sửa:** chỉ phần trình bày trong `app/src/main/java/vn/trungthanh/turboandroid/*.kt` và `DESIGN.md`. Giữ nguyên trạng thái, callback, luồng dữ liệu, gọi mạng, chữ ký hàm không `private`. Không đụng `DaemonClient.kt`, `AgentRunService.kt`, `AgentNotifications.kt`, `TurboImeService.kt` (logic, không phải giao diện).
- **Kiểm tra biên dịch:** `~/Projects/turbo-tools/check.sh Tệp1.kt Tệp2.kt` (timeout Bash 600000 ms).
- **Build:** xem memory `turbo-android-build.md`. **Cài:** cần `root_shell` (phải có người duyệt). Ban đêm không ai duyệt thì chỉ build và chép APK ra `~/sdcard/Download/turbo-android-dev.apk`, ghi rõ trong STATUS là chưa cài.
- **Skill nguồn:** `~/ai-brain/skills-vault/{ui-anti-slop, design-styles-atlas, type-color-craft, layout-spacing-motion, ui-components-patterns, ux-heuristics-community, ux-writing-platforms-a11y, design-process-and-systems, brand-logo-icon-craft}/SKILL.md` và các `references/`.

> **Cập nhật tối 05/12:** pha 1, 2, 3 đã xong (xem `STATUS.md`, `audit-*.md`, `FIXES.md`).
> Lượt chạy đêm bắt đầu thẳng từ **pha 4**, giao lô theo thứ tự đợt trong `FIXES.md`
> (tối đa 3 lô một đợt; chỉ sang đợt sau khi đợt trước xong).

## 1. Trạng thái trước khi chạy (đã có trên đĩa, chưa build)

Đã sửa ở lớp nền tối 05/12, chưa biên dịch lại:
- `AppTheme.kt`: hàm `ensureReadable()` kéo `textSecondary`/`textMuted` về phía `textPrimary` cho đến khi đạt 4.5:1 trên `bg`, `panelBg`, `cardSurface`, `elevatedSurface`. Trước đó 19/22 bộ màu dưới mức này.
- `Ui.kt`: thang chữ còn 5 bậc 12/14/16/18/24 (`micro` 12, `caption` 12, `label` 14, `body` 14, `reading` 16, `title` 18, `display` 24). Vùng chạm: `AppButton` 44 (compact 36), `AppIconButton` 44, `ChoiceChip` 40, `ListRow` 44/56, `MenuRow` 48, `PickerButton` 40, ô nhập 44.
- **Việc dang dở:** chưa nới các `lineHeight` còn nhỏ hơn cỡ chữ mới. Cần làm trước tiên ở pha 1.

## 2. Pha 1: chuẩn bị (phiên chính, khoảng 2%)

1. Đo hạn mức, ghi vào STATUS.
2. Nới `lineHeight` theo bảng tối thiểu: micro 15, caption 16, label 18, body 19, reading 22, title 23, display 30. Quét các dòng `fontSize = TextSize.X`, sửa `lineHeight` trong ±3 dòng.
3. Chạy `check.sh` toàn dự án cho tới khi 0 lỗi.

## 3. Pha 2: đọc toàn bộ và soát (3 phiên phụ opus song song, chỉ đọc, KHÔNG sửa code)

Mỗi phiên đọc **toàn bộ** tệp của nhóm mình, đọc `DESIGN.md`, `Ui.kt`, `DesignSystem.kt`, và đối chiếu với **cả 9 skill**: đọc phần checklist, debates và các mục liên quan; mở `references/` khi cần. Đầu ra: `docs/redesign-v2/audit-<nhóm>.md`.

| Nhóm | Tệp |
|---|---|
| A, Chat | `Screens.kt`, `ProjectsSidebar.kt`, `QueueStrip.kt`, `ComposerPopups.kt`, `CommandPalette.kt`, `MarkdownText.kt`, `Attachments.kt`, `FileChangesCard.kt`, `V6Controls.kt` |
| B, Công cụ | `ExplorerScreen.kt`, `DocumentViewers.kt`, `PreviewScreen.kt`, `GitScreen.kt`, `PullRequestsPanel.kt`, `GitHubScreen.kt`, `TerminalScreen.kt`, `JobSheet.kt`, `FolderPickerDialog.kt` |
| C, Nền và cài đặt | `Ui.kt`, `DesignSystem.kt`, `AppTheme.kt`, `MainActivity.kt` (chỉ phần dựng giao diện), `UsageScreen.kt`, `SchedulesScreen.kt`, `SettingsHubScreen.kt`, `SettingsScreen.kt`, `AgentsScreen.kt`, `McpScreen.kt`, `SkillsScreen.kt`, `PluginsScreen.kt`, `DESIGN.md` |

Định dạng mỗi mục lỗi trong audit:
`[P1|P2|P3] <tệp>:<dòng> | <vấn đề> | <skill + mục> | <cách sửa cụ thể> | <cỡ: S/M/L>`
- P1: hỏng khả năng dùng hoặc đọc (tương phản, vùng chạm, chữ dưới 12, mất dữ liệu người dùng, nút không trông như bấm được, dấu hiệu AI slop nặng).
- P2: lệch quy ước hoặc nhất quán (thành phần tự dựng thay vì dùng `Ui.kt`, dialog không cần thiết, trạng thái loading/empty/error thiếu, câu chữ).
- P3: đánh bóng.

Ghi chú nhóm A: kiểm tra riêng
- độ rộng cột chat trên tablet: chữ đọc nên tối đa khoảng 65–80 ký tự, hiện dòng dài cỡ 200 ký tự;
- line-height tin nhắn;
- hành vi cuộn khi agent đang chạy;
- phản hồi chờ;
- `SelectionContainer`.

Ghi chú nhóm C:
- ghi rõ nhóm Cài đặt bị dở từ đợt redesign trước, nên tệp nào còn kiểu cũ;
- đề xuất cập nhật `DESIGN.md` theo các skill mới.

Mỗi phiên trả về: số mục theo P1/P2/P3, 5 mục quan trọng nhất.

## 4. Pha 3: lập kế hoạch sửa (phiên chính, khoảng 3%)

Gộp 3 audit thành `docs/redesign-v2/FIXES.md`. Chia thành các **lô sửa**:
- mỗi lô gồm tệp không trùng nhau;
- mỗi lô vừa sức một phiên phụ, khoảng 10–25 mục;
- xếp P1 trước rồi P2, P3; lô thay đổi lớp nền (`Ui.kt`, `DesignSystem.kt`, `DESIGN.md`) làm đầu tiên vì các lô khác dựa vào nó.

## 5. Pha 4: sửa (phiên phụ opus, tối đa 3 cùng lúc, đo hạn mức trước mỗi lần giao)

Mỗi phiên phụ:
- đọc `DESIGN.md`, `Ui.kt`, lô của mình trong `FIXES.md`, các mục skill được dẫn;
- sửa chỉ các tệp trong lô;
- chạy `check.sh` cho các tệp đó tới khi OK;
- đánh dấu `[x]` các mục đã làm trong `FIXES.md`, mục bỏ qua thì ghi lý do.

Sau mỗi 2–3 lô:
- build APK;
- nếu cài được thì cài và chụp màn hình bằng `mcp__android__screenshot`, so với checklist; nếu không cài được thì chỉ cần build qua.

## 6. Pha 5: dừng an toàn (khi chạm 70% hoặc hết việc)

1. Chờ phiên phụ đang chạy xong. Không giao thêm.
2. `check.sh` toàn dự án phải 0 lỗi. Nếu một lô dở làm hỏng biên dịch, sửa tối thiểu cho biên dịch được.
3. Build APK và chép ra Download (`./gradlew --stop` sau đó).
4. Ghi `docs/redesign-v2/STATUS.md`:
   - hạn mức lúc bắt đầu và lúc dừng;
   - pha đã xong;
   - lô đã xong và lô còn lại;
   - APK đã cài chưa;
   - vấn đề gặp phải.
5. Nếu còn lô: viết **kế hoạch tiếp theo** ngay trong `STATUS.md`, gồm lô nào, thứ tự, ước lượng % hạn mức cho mỗi lô.
6. Trả lời ngắn cho người dùng bằng tiếng Việt: đã làm gì, chưa làm gì, cần họ làm gì (ví dụ duyệt cài APK).
