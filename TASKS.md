# Hàng việc turbo-android (vòng đêm lấy việc đầu tiên chưa xong)

- [x] GĐ0a agy: NGHIEN_CUU.md — CloudCLI (@cloudcli-ai/cloudcli, repo siteboon/claudecodeui): đủ tính năng, kiến trúc, cách nói chuyện với từng CLI, điểm yếu; đối thủ app di động/harness cho coding agent (Happy Coder, Omnara, VibeTunnel, Claude Code Remote...), Android agent (droidrun, mobile-mcp, android-remote-control-mcp, Open-AutoGLM); giao thức máy đọc của Claude Code / Codex / Gemini CLI / opencode; bản aarch64 Linux của từng CLI. XONG 19/11 00:17. QA Claude: 105 link, 92 mở được (200); 69 chỗ dẫn nguồn là link chuyển hướng vertexaisearch tạm thời (không mở lại được) → số liệu/cờ lệnh trong mục 4–5 phải kiểm lại bằng `--help` thật trong chroot trước khi code; npm chặn bot (403) nhưng gói có thật.
- [x] GĐ0b Claude: kiểm CLI trong chroot (19/11 00:4x, script đẩy qua adb, chỉ đọc). Debian 13.7 aarch64, node 22.23.4, npm 10.9.9, git 2.47.3, python 3.13.5, tmux, playwright 1.64.1 (npm global). CÓ: Claude Code 2.1.312 (/usr/local/bin/claude, đã đăng nhập: có ~/.claude/.credentials.json), CloudCLI 1.37.7. CHƯA CÀI: codex, gemini, opencode, cursor-agent (có sẵn ~/.codex/config.toml và ~/.config/opencode/opencode.json nhưng không có file đăng nhập). Ổ: 78 GB trống. → Cài codex/gemini/opencode + user đăng nhập OAuth là việc của GĐ1 (cần user bấm đăng nhập ban ngày).
- [ ] GĐ0c agy (Carbon): THIET_KE.md — kiến trúc daemon + adapter + giao thức app↔daemon, danh sách màn hình app (vẽ SVG trước khi code UI, theo memory turbo-desktop), dựa NGHIEN_CUU.md.
- [ ] GĐ1 Codex/agy: daemon root + MCP Android tối thiểu + adapter Claude Code; test qua USB.
- [ ] GĐ2 agy (UI, đọc skill design) + Codex: APK bản đầu (chat nhiều agent, STOP nổi, duyệt lệnh).
- [ ] GĐ3 cầu CDP Brave/Chrome Android → turbo-browser-mcp.
- [ ] GĐ4 root sâu có phân quyền + nhật ký hash.
- [ ] GĐ5 ổn định, 30 việc thật, số liệu.
