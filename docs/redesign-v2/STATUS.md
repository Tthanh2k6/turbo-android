# STATUS redesign v2

**Trạng thái: ĐÃ XONG lượt đêm 06/12 (00:47 → 01:58). Đừng chạy lại. Hạn mức phiên 5 giờ: 0% → 68%.**

## Đã làm
- Pha 1–3 (tối 05/12): lớp nền; 3 audit (`audit-A/B/C.md`, 242 mục, 31 P1); `FIXES.md` 19 lô.
- Pha 4 (đêm 06/12):
  - **Toàn bộ 19 lô F1–F19** và lô F20 nối các phần còn sót giữa các lô. Tất cả 31 mục P1 đã sửa.
  - QC độc lập 2 phiên, chỉ đọc:
    - `qc-runtime.md`: 0 crash chắc chắn, 5 lỗi hành vi, 3 nguy cơ.
    - `qc-design.md`: 56 điểm, 1 P1.
  - Đã sửa theo QC: R1 (các lỗi chạy), Q1 (nền), Q2 (Tệp, Git), Q3 (thanh bên, chat, menu phiên), Q4 (công cụ), Q5 (cài đặt).
  - Chi tiết từng lô ở mục "Tiến độ" trong FIXES.md.
- Biên dịch toàn dự án 0 lỗi. Gradle đã dừng.
- **APK:** `Download/turbo-android-dev.apk`, 14420797 byte, build 01:58. **CHƯA CÀI**, vì cần duyệt root:
  `cat /sdcard/Download/turbo-android-dev.apk | pm install -r -S 14420797`

## Sáng 06/12: đã cài và kiểm trên máy (bản 14421511 byte)
- Đã xem Chat, Tệp (menu ⋮ mở đúng chỗ), Git, Cài đặt › Agent, Lịch (màn trống), Thống kê: không crash, hiển thị đúng.
- Đã sửa thêm:
  - Nút Commit bị cắt chữ "Chưa stage …": nút giờ chỉ ghi "Commit"/"Commit N tệp", lý do khoá chuyển xuống một dòng gợi ý (GitScreen.kt).
  - Mở app với phiên dài thì đứng khoảng 5 giây, bấm đổi màn không ăn. Nguyên nhân: `SseSessionStream` gửi riêng một lệnh `Handler.post` cho mỗi sự kiện phát lại, nên giữ khoá MessageQueue (thấy được qua trace SIGQUIT).
    Sửa trong DaemonClient.kt: gom sự kiện vào hàng đợi và xử lý trên luồng chính theo lát 8ms.
    Kết quả: khung hình chậm nhất (p99) từ 4950ms xuống 700ms; bấm đổi màn có tác dụng sau khoảng 1 giây.
- Đã sửa tiếp (09:25, bản 14437435 byte, đã cài):
  - Phát lại phiên dài: MainActivity áp sự kiện theo lô (`handleSseEvents`), mỗi lô chỉ sao chép timeline một lần;
    các việc phụ (gọi HTTP hàng đợi, ảnh thu nhỏ, `startForSession`) chạy một lần mỗi lô. Phiên rất dài tới cuối
    sau khoảng 7 giây (trước khoảng 15 giây).
  - Thẻ "Đã sửa N tệp" gộp theo tệp, chạm để mở từng lượt sửa.
  - Dấu phẩy thập phân (`formatDecimalVi`) cho thời lượng, token, %, dung lượng tệp; tiền giữ "$2.04".
  - Các việc nhỏ ở mục 3 của kế hoạch đã làm xong.

## Chưa kiểm trên máy (mọi thay đổi mới chỉ biên dịch qua)
Những chỗ cần xem kỹ sau khi cài:
- **Chat:**
  - cột chữ 720dp, code và bảng rộng tới 960dp;
  - dòng "Đang nghĩ…" và dòng "Xong · thời gian";
  - nút "Xuống cuối" có nhấp nháy khi agent đang trả lời không (A09);
  - bảng duyệt khi thu gọn có che ô soạn trên màn hẹp không.
- **Chọn chữ:** chọn chữ trong đoạn có đường dẫn; bấm vào đường dẫn thì mở tab Tệp.
- **Giữ trạng thái:** đổi màn, xoay máy, đưa app ra nền rồi quay lại thì nháp, tab Tệp, commit, form PR có còn không.
- **Thanh bên:** tay kéo ở mép trái mở lại được; mép trái không chặn chạm vào nội dung.
- **Menu ⋮** (dự án, phiên, tệp, Git) mở đúng vị trí.
- **Màu:** tương phản trên vài bộ màu sáng và tối. Một số bộ màu đổi màu nhấn hoặc màu đỏ do yêu cầu 4.5:1.
- **Chế độ gọn:** chỉ thu khoảng cách, không còn thu nhỏ chữ.

## Kế hoạch tiếp theo (mỗi việc ước lượng theo % hạn mức phiên 5 giờ)
1. **Cài APK và kiểm trên máy** (khoảng 5%, phiên chính): dùng `ui_tree` và screenshot đi qua danh sách ở mục "Chưa kiểm trên máy", rồi ghi các lỗi thấy được.
2. **Lô sửa từ kết quả kiểm máy** (khoảng 3–5% mỗi lô, tuỳ số lỗi).
3. **Việc nhỏ còn lại:**
   - comment `fmtDuration` cũ ở `DesignSystem.kt:642`;
   - giới hạn độ dài nháp đã lưu cho prompt của Lịch và env của MCP;
   - thông báo 4 giây trong `GitHubScreen` tắt sớm khi hai thông báo trùng chữ.

   Gộp được thành 1 lô S, khoảng 2%.
4. **Các mục P3 còn lại trong `qc-design.md`** chưa đánh dấu làm (khoảng 3%).
5. **Phát lại phiên dài:**
   - nạp phần cuối trước, phần lịch sử cũ nạp dần;
   - hoặc xử lý sự kiện phát lại ngoài luồng chính rồi đưa vào danh sách một lần.

   Cần xem `onEvent` trong MainActivity (khoảng 5%).
6. **Thẻ "Đã sửa N tệp":** gộp theo tệp, mỗi tệp một dòng với tổng +/−, bấm vào để xem các lượt sửa. Khoảng 3%.

## 06/12 sáng, theo ý người dùng
- **Chat dùng hết bề ngang như cũ:** `ChatColumnMax` và `ChatWideMax` = `Dp.Infinity` trong Screens.kt.
  Muốn cột đọc hẹp lại thì đặt `ChatColumnMax` = 720.dp.
- **Mở phiên không còn cuộn từ đầu xuống cuối:**
  - Trong lúc nạp lịch sử, sự kiện được áp vào `replayBuffer` và màn hình hiện "Đang tải cuộc trò chuyện…".
  - Khi đã bắt kịp thì gán timeline một lần, nên chat hiện thẳng phần cuối.
  - Tín hiệu bắt kịp đến từ luồng SSE (`CAUGHT_UP_TYPE`): gặp sự kiện có ts trong 20 giây gần đây, hoặc luồng chờ dữ liệu quá 1 giây.
  - Có chặn trên 30 giây.
  - Daemon chưa gửi mốc "đã phát lại xong". Nếu sau này sửa daemon thì nên thêm một dòng comment SSE sau vòng replay ở `turbo-android-d.mjs` (khoảng dòng 820) để thay cho heuristic này. Việc đó cần khởi động lại daemon, mà khởi động lại thì phiên đang chạy sẽ bị cắt.
  - Đo với phiên rất dài: khoảng 4–5 giây hiện "Đang tải…", sau đó vào thẳng cuối.
- APK 14441521 byte, đã cài.
