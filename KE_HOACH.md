# turbo-android: kế hoạch (user DUYỆT 19/11/2026 00:3x)

## 1. Nhu cầu (lời user)
Máy Xiaoxin Pad Pro 12.7 (TB375FC) đã root, có Debian chạy chroot. Hiện điều khiển bằng Claude Code qua CloudCLI (web, cổng 3001). Muốn **một app APK chính thức**, không qua web, điều khiển được trình duyệt, màn hình, thao tác, và can thiệp sâu hệ thống nhờ root.

## 2. Hiện trạng máy (kiểm qua USB 19/11 00:1x)
- TB375FC, Android 16 (ZUXOS 1.5), Dimensity 8300, 8 GB RAM, màn 1840x2944.
- Root: KernelSU (ksud 3.3.0, context `u:r:ksu`), module: meta-overlayfs, lune_bridge, playintegrityfix, rezygisk, zygisk_vector, bindhosts.
- Debian 13 chroot ở `/data/local/linux-debian` (user `thanh`), có Node; Claude Code CLI chạy trong đó.
- CloudCLI (`/usr/bin/cloudcli start --port 3001`, kèm plugin terminal và claude-usage) đang chạy.
- Đã cài sẵn `com.danielealbano.androidremotecontrolmcp` (MCP điều khiển Android qua Accessibility, cổng 127.0.0.1:8080), Termux, Termux:X11, app Claude chính thức.
- Có sẵn `xiaoxin-uinput-daemon` (bơm phím/chuột ở tầng kernel) từ dự án CrossControl.

## 3. Ý tưởng: cùng họ với turbo-browser và turbo-desktop
Ba dự án trước: turbo-browser-mcp (trình duyệt), turbo-desktop (Windows + app Android ra lệnh/duyệt). Dự án này là **"turbo-desktop cho chính máy Android có root"**: agent chạy NGAY TRÊN máy, app APK là giao diện chính.

```
┌──────────── APK turbo-android (Kotlin + Compose) ────────────┐
│ Chat với agent · Xem màn hình/ảnh chụp · Duyệt lệnh nguy hiểm │
│ Nút STOP nổi · Nhật ký · Cài đặt mức an toàn                  │
└───────────────┬──────────────────────────────────────────────┘
                │ socket cục bộ (unix/127.0.0.1, có token)
┌───────────────▼──────────── tiến trình root "turbo-android-d" ┐
│ 1. Cầu nối Claude Code: chạy `claude -p --input-format         │
│    stream-json --output-format stream-json` trong chroot Debian│
│    (dùng gói Claude của user, không cần API key)               │
│ 2. MCP server Android (stdio, Claude Code gọi):                │
│    - màn hình: screencap, cây giao diện (uiautomator dump /    │
│      Accessibility), OCR khi app không có cây                  │
│    - thao tác: tap/vuốt/gõ qua `input` hoặc uinput daemon      │
│    - app: mở/đóng/cài/gỡ (am/pm), thông báo, clipboard, file   │
│    - hệ thống (root): settings, getprop/setprop, dumpsys,      │
│      shell root có phân quyền                                  │
│ 3. Trình duyệt: Chrome/Brave Android mở cổng DevTools qua      │
│    socket `chrome_devtools_remote`; root chuyển ra TCP local → │
│    dùng lại NGUYÊN turbo-browser-mcp (CDP) trong chroot        │
│ 4. An toàn: luật duyệt kiểu turbo-desktop (gửi tin, xoá, thanh │
│    toán, cài/gỡ, shell root, đổi cài đặt bảo mật phải duyệt),  │
│    vùng cấm (ô mật khẩu, app ngân hàng), STOP, nhật ký hash    │
└────────────────────────────────────────────────────────────────┘
```

Vì sao không chỉ bọc CloudCLI trong WebView: user nói rõ không muốn qua web; WebView không có nút STOP nổi, duyệt lệnh native, thông báo, và không chạy được khi màn hình tắt.

## 4. Giai đoạn
| GĐ | Việc | Ai làm | Kết quả kiểm được |
|---|---|---|---|
| 0 | Tra đối thủ + mượn ý: droidrun, mobile-mcp (mobile-next), android-remote-control-mcp (app đang cài), AutoGLM/Open-AutoGLM, CloudCLI, Happy Coder (app điện thoại cho Claude Code), Termux + Claude Code. Bảng: cái gì làm rồi, khoảng trống của mình | agy (Argon, chỉ search_web) | `NGHIEN_CUU.md`, link đã mở kiểm |
| 1 | Daemon root + MCP Android tối thiểu (chụp màn, cây UI, tap/gõ/vuốt, mở app) chạy được với Claude Code trong chroot, test qua USB | Codex (backend) | Claude Code mở Cài đặt, bật/tắt Wi-Fi qua MCP |
| 2 | APK bản đầu: chat (stream-json), hiện từng bước + ảnh màn hình nhỏ, nút STOP nổi, duyệt lệnh | agy (giao diện, đọc skill design) + Codex (cầu nối) | cài APK qua USB, ra lệnh "mở YouTube tìm X" chạy hết bằng app |
| 3 | Trình duyệt: cầu CDP cho Chrome/Brave Android + turbo-browser-mcp | Codex | điền form thật trên trang công khai qua Brave Android |
| 4 | Root sâu có phân quyền: settings, quản lý app, file, log, chế độ tiết kiệm pin; luật duyệt + nhật ký hash | Codex | test luật như turbo-desktop |
| 5 | Ổn định: chạy khi màn tắt (foreground service), tự khởi động lại khi daemon chết, đo token/lượt mỗi việc, 30 việc thật | Claude QA | báo cáo số liệu |
| 6 | Phát hành: repo public sạch, README tiếng Anh, APK ký khoá release (không khoá debug như turbo-desktop) | agy viết README, Claude kiểm | release GitHub |

Ước lượng: GĐ 0–2 khoảng 2–3 đêm, toàn bộ khoảng 1–2 tuần nếu làm ca đêm.

## 5. Rủi ro và giới hạn trung thực
- Phụ thuộc root + chroot Debian của chính máy này. Người dùng khác cần root (KernelSU/Magisk) mới dùng đủ; không root thì chỉ còn chế độ Accessibility (giống app androidremotecontrolmcp đang có).
- ZUI hay giết tiến trình nền và chặn tự khởi động (đã gặp với Termux widget 07/09): daemon phải chạy từ service.d của KernelSU, APK chỉ là giao diện.
- Claude Code trong chroot cần mạng và gói Claude của user; giới hạn lượt dùng vẫn áp dụng.
- Quyền root cho agent là rủi ro lớn: mặc định mọi lệnh shell root và đổi cài đặt hệ thống phải duyệt trong app; app ngân hàng/thanh toán là vùng cấm.
- Không đụng các phần đang chạy ổn (Lune Bridge, CrossControl, PC mode) trừ khi user cho.

## 6. Cần user quyết trước khi bắt đầu
1. Tên dự án (đề xuất `turbo-android`) và có public như 2 dự án kia không.
2. Agent chạy trong máy (Claude Code trong chroot, như hiện nay) hay chỉ làm app điều khiển còn agent chạy trên laptop? Đề xuất: trong máy.
3. Giữ CloudCLI song song hay thay hẳn?
4. Mức duyệt mặc định: "dễ" (chỉ hỏi việc nguy hiểm) như turbo-desktop?
5. Duyệt cho GĐ 0 (agy tra cứu) chạy ngay đêm nay không.

## 7. User đã quyết (19/11 00:3x)
1. Tên `turbo-android`, CHƯA public (repo local, không tạo remote).
2. Agent chạy ngay trong máy, lấy CLI làm nền để dùng gói subscription; lệnh chạy là lệnh Linux trong chroot Debian.
3. THAY HẲN CloudCLI (tham khảo nó: đang làm khá tốt nhưng chưa đúng nhu cầu).
4. Mức duyệt mặc định "dễ" (chỉ hỏi việc nguy hiểm), như turbo-desktop.
5. GĐ 0 (agy tra cứu) chạy ngay đêm 19/11.
6. **Mở rộng: app là một HARNESS nhiều CLI**, không chỉ Claude Code: Claude Code, Codex CLI, Gemini CLI, opencode... (mỗi CLI dùng subscription riêng của user). Chat được nhiều model, nhiều chức năng, có **skill**, **thêm plugin**, **thêm repo** (clone/mở dự án), MCP server. Tối ưu cho việc chuyển qua lại giữa các agent.

Hiện trạng chroot (kiểm 00:3x): aarch64, Node v22.23.4, CloudCLI = npm `@cloudcli-ai/cloudcli` 1.37.7 (plugins: claude-usage, terminal). Chưa kiểm xong CLI nào đã cài (lệnh kiểm bị lỗi trích dẫn, làm lại bằng file script).

## 8. Kiến trúc harness (bổ sung)
- Lớp "agent adapter" chung: mỗi CLI một adapter đọc/ghi luồng sự kiện máy đọc được (Claude Code `--input-format/--output-format stream-json`; Codex `exec --json` hoặc app-server; Gemini CLI `--output-format stream-json`; opencode `serve` HTTP API). App chỉ nói một giao thức nội bộ, đổi agent không đổi giao diện.
- Phiên (session) theo dự án/repo: danh sách repo, git status/diff, worktree; mỗi phiên chọn agent + model.
- Skill/plugin/MCP: thư mục dùng chung trong chroot (`~/.turbo-android/skills`, `plugins`, `mcp.json`), app quản lý bật/tắt, đồng bộ sang cấu hình từng CLI (Claude `~/.claude/skills`, Codex `~/.codex/config.toml`, Gemini `~/.gemini/...`).
- MCP Android (màn hình, thao tác, app, hệ thống root) + cầu CDP cho turbo-browser-mcp: gắn vào MỌI agent, không riêng Claude.
- Đo token/lượt/giá theo agent để chọn agent rẻ cho việc vặt.
