# Hàng việc turbo-android (vòng đêm lấy việc đầu tiên chưa xong)

**DEMO XONG 19/11 01:1x (chạy thật trên tablet, xem HUONG_DAN_DEMO.md). Claude sửa: env sạch + runuser (giữ nhóm mạng), android.env cho uiautomator/monkey, pid ngoài /var/run, ui_tree dump+cat có thử lại, thêm open_settings không cần duyệt, ô ảnh màn hình theo chiều ngang. Việc sau demo: GĐ0c THIET_KE.md, adapter Codex/Gemini/opencode, autostart (chờ user), gõ tiếng Việt (IME riêng hoặc clipboard).**

~~ƯU TIÊN ĐÊM 19/11 (user 00:3x): sáng 19/11 phải có bản demo sơ bộ chạy trên tablet.** Theo SPEC_DEMO.md. GĐ0c (THIET_KE.md) dời sau demo.
- [x] DEMO-1 agy backend: daemon + MCP android + scripts + test (log scratchpad/agy_ta_backend.log)
- [x] DEMO-2 agy app: APK Compose 3 màn (log scratchpad/agy_ta_app.log)
- [x] DEMO-3 Claude: chạy test node, build APK (gradle), cài daemon vào chroot qua adb, chạy thử 'mở Cài đặt → Wi-Fi' qua curl rồi qua app, cài APK + đặt token, sửa lỗi (Codex sau 02:22 nếu cần)
- [x] DEMO-4 Claude: chụp màn hình app chạy thật, ghi HUONG_DAN_DEMO.md (mở app, gõ gì, nút STOP, duyệt) cho user đọc sáng

- [x] GĐ0a agy: NGHIEN_CUU.md — CloudCLI (@cloudcli-ai/cloudcli, repo siteboon/claudecodeui): đủ tính năng, kiến trúc, cách nói chuyện với từng CLI, điểm yếu; đối thủ app di động/harness cho coding agent (Happy Coder, Omnara, VibeTunnel, Claude Code Remote...), Android agent (droidrun, mobile-mcp, android-remote-control-mcp, Open-AutoGLM); giao thức máy đọc của Claude Code / Codex / Gemini CLI / opencode; bản aarch64 Linux của từng CLI. XONG 19/11 00:17. QA Claude: 105 link, 92 mở được (200); 69 chỗ dẫn nguồn là link chuyển hướng vertexaisearch tạm thời (không mở lại được) → số liệu/cờ lệnh trong mục 4–5 phải kiểm lại bằng `--help` thật trong chroot trước khi code; npm chặn bot (403) nhưng gói có thật.
- [x] GĐ0b Claude: kiểm CLI trong chroot (19/11 00:4x, script đẩy qua adb, chỉ đọc). Debian 13.7 aarch64, node 22.23.4, npm 10.9.9, git 2.47.3, python 3.13.5, tmux, playwright 1.64.1 (npm global). CÓ: Claude Code 2.1.312 (/usr/local/bin/claude, đã đăng nhập: có ~/.claude/.credentials.json), CloudCLI 1.37.7. CHƯA CÀI: codex, gemini, opencode, cursor-agent (có sẵn ~/.codex/config.toml và ~/.config/opencode/opencode.json nhưng không có file đăng nhập). Ổ: 78 GB trống. → Cài codex/gemini/opencode + user đăng nhập OAuth là việc của GĐ1 (cần user bấm đăng nhập ban ngày).
- [x] GĐ0c agy (Carbon): THIET_KE.md (XONG 19/11 01:54, 69 KB, dựa trên demo thật; Claude QA: mục 7.1 chỉ ra lỗ hổng thật — token trong mcp.json user thanh đọc được, agent có thể tự duyệt approval nếu được cho chạy 1 lệnh Bash → làm Việc 1.1 trước tiên) — kiến trúc daemon + adapter + giao thức app↔daemon, danh sách màn hình app (vẽ SVG trước khi code UI, theo memory turbo-desktop), dựa NGHIEN_CUU.md.
- [x] Việc 1.1 (Codex, 19/11 02:3x): appToken/mcpToken tách (mcpToken chỉ /internal/tool, 403 + ghi nhật ký nếu dùng chỗ khác; mcp.json chỉ còn URL), X-Turbo-Session, realpath chống symlink, audit chuỗi băm + /api/audit/verify, deny-zones (ngân hàng/ví/VNeID/KernelSU, ô mật khẩu). 16 test qua; Claude cài lên tablet chạy thật: agent Bluetooth 22 s ổn, audit valid, gọi approvals không khoá → 401.
- [x] Việc 1.2 (Codex + Claude, 19/11 02:5x): TurboImeService gõ tiếng Việt. Claude đổi xác thực broadcast sang quyền INTERACT_ACROSS_USERS_FULL (getSentFromUid = -1 với am broadcast trên Android 16). Thử thật: gõ 'Mạng và kết nối không dây' vào ô tìm Cài đặt, đọc lại đúng, Gboard được trả lại. ĐÃ SỬA 03:2x: ui_tree dùng `uiautomator dump --windows`, giữ cửa sổ của app đang mở + cửa sổ đang focus, bỏ thanh trạng thái/taskbar/bàn phím (keepAppWindows); thử thật Cài đặt thấy ô 'Tìm chế độ cài đặt' và cả khung trái, 2,6 s, 3,9k ký tự.
- [ ] Tiếp theo THIET_KE.md mục 9: 1.2 TurboImeService gõ tiếng Việt → 1.3 adapter Codex → 1.4 adapter Gemini/opencode.
- [ ] GĐ1 Codex/agy: daemon root + MCP Android tối thiểu + adapter Claude Code; test qua USB.
- [ ] GĐ2 agy (UI, đọc skill design) + Codex: APK bản đầu (chat nhiều agent, STOP nổi, duyệt lệnh).
- [ ] GĐ3 cầu CDP Brave/Chrome Android → turbo-browser-mcp.
- [ ] GĐ4 root sâu có phân quyền + nhật ký hash.
- [ ] GĐ5 ổn định, 30 việc thật, số liệu.
