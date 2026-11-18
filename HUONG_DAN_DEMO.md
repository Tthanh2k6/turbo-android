# Turbo Android: bản demo sơ bộ (19/11/2026)

## Dùng thử
1. Mở app **Turbo Android** trên tablet (biểu tượng `>_` màu cam).
2. Thanh trên phải hiện chấm xanh "Sẵn sàng"/"Đã nối" là app đã nối với tiến trình nền trong Debian.
3. Bấm **Phiên mới**, gõ yêu cầu tiếng Việt (ví dụ "Mở Cài đặt rồi vào mục Bluetooth, xem có thiết bị nào đã ghép"), bấm mũi tên gửi. Hoặc bấm "Chạy ngay" ở một lệnh mẫu.
4. Mỗi bước agent làm hiện thành một dòng (Mở trang cài đặt, Đọc cây giao diện, Chạm (x, y)...). Bấm vào dòng để xem chi tiết.
5. Ô "Màn hình" góc phải là ảnh màn hình mới nhất, bấm để phóng to.
6. Nút đỏ **DỪNG NGAY** hiện khi agent đang chạy: bấm là dừng lượt đó ngay.
7. Việc nguy hiểm (lệnh shell root, đổi cài đặt hệ thống, phím nguồn) hiện bảng **Cho phép / Từ chối**. Việc thường (mở app, mở trang cài đặt, đọc màn hình, chạm, vuốt, gõ chữ không dấu) tự chạy.

## Đã kiểm thật đêm 19/11
- "Mở Cài đặt rồi vào mục Wi-Fi, cho tôi biết đang kết nối mạng nào, rồi về màn hình chính": 7 bước, 32 giây, không cần duyệt.
- "Dùng root_shell chạy getprop ro.product.model": hiện bảng duyệt, bấm Cho phép, trả về TB375FC.

## Giới hạn của bản demo
- Chỉ Claude Code chạy được. Codex, Gemini CLI, opencode chưa cài trong Debian (cần anh đăng nhập từng cái).
- Chưa gõ được tiếng Việt có dấu vào app khác (lệnh `input text` của Android chỉ nhận ASCII). Chat trong app Turbo Android thì gõ có dấu bình thường.
- Tiến trình nền chưa tự chạy khi khởi động lại máy (cần thêm 1 file vào service.d, chờ anh đồng ý). Sau khi khởi động lại, chạy qua USB: `adb shell su -c 'sh /data/local/tmp/ta/scripts/start.sh'`.
- CloudCLI vẫn chạy song song như cũ (cổng 3001), chưa gỡ.
- Agent không được đụng: Lune Bridge, CrossControl, `/data/adb`, service.d, khởi động lại máy, app ngân hàng/ví.

## Kỹ thuật (cho phiên sau)
- Tiến trình nền: `/data/local/linux-debian/opt/turbo-android` (node, chạy root trong chroot), cổng 127.0.0.1:8765, khoá ở `/etc/turbo-android/token` trong chroot, nhật ký `/var/log/turbo-android-d.log`.
- Lệnh Android chạy qua `chroot /proc/1/root /system/bin/sh` kèm môi trường Android lưu ở `/etc/turbo-android/android.env` (install.sh tạo).
- Claude Code chạy dưới user `thanh` bằng `runuser` (giữ nhóm mạng aid_inet), stream-json vào/ra, duyệt quyền qua `--permission-prompt-tool stdio`.
- Cài lại: đẩy `daemon/ mcp/ scripts/` vào `/data/local/tmp/ta/` rồi `su -c 'sh /data/local/tmp/ta/scripts/install.sh && sh /data/local/tmp/ta/scripts/start.sh'`.
