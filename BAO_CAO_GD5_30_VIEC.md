# Báo cáo GĐ5: Kiểm thử 30 tác vụ thực tế (turbo-android)

Ngày chạy: 2026-11-20
Mô hình kiểm thử: Claude Code `2.1.329` (`--model haiku`)
Chế độ chạy: `--harness` (daemon thật, MCP thật, cầu CDP thật, Chromium headless, shell Android mô phỏng có trạng thái)

## 1. Thành phần chạy thật và phần mô phỏng

Khi chạy kiểm thử, thiết bị gắn qua ADB chỉ có `e15cbee9` (`25098PN5AC`, điện thoại cá nhân của người dùng), không có máy tính bảng Xiaoxin Pad `TB375FC` (`HA25FTS2`). Mã benchmark chặn cứng mọi thao tác tới `e15cbee9` ngay khi phân tích tham số dòng lệnh, vì vậy bộ 30 tác vụ chạy ở chế độ `--harness`.

Thành phần chạy thật trong phiên đo:
- Daemon HTTP/SSE `daemon/turbo-android-d.mjs` cùng phân quyền 5 chế độ (`daemon/agent-policy.mjs`), hàng đợi `queue`, `file_change`/`revert`, `STOP` giữa lượt và chuỗi băm SHA-256 `daemon/audit-log.mjs`.
- Máy chủ MCP Android `mcp/android-mcp.mjs` giao tiếp qua stdio với `claude.exe` và gọi `POST /internal/tool` bằng `mcpToken` giới hạn phạm vi.
- Cầu CDP `daemon/cdp-bridge.mjs` mở cổng `9333` trên `127.0.0.1` với `cdpToken` 32 ký tự hex sinh trong RAM theo mỗi lần bật, từ chối cổng cấm (`8765`, `9222`, `9224`) và gói vùng cấm.
- `turbo-browser-mcp` (`D:\Project\1-dang-ban\turbo-browser-mcp\src\index.mjs`) kết nối qua `--cdp http://127.0.0.1:9333?token=<cdpToken>` tới một tiến trình Chromium headless cô lập dùng hồ sơ tạm và cổng DevTools ngẫu nhiên (không đụng Chrome cá nhân hay cổng `9222`/`9224`).
- `claude.exe` thật (`--model haiku`) tự gọi công cụ MCP, đọc kết quả, xử lý lỗi và dừng khi gặp từ chối.

Phần dùng harness mô phỏng:
- Lệnh shell phía host Android (`dumpsys window`, `uiautomator dump`, `am start`, `am broadcast`, `ime`, `settings`, `dumpsys package`, `logcat`, `cmd power`, đọc tệp) chạy qua `createStatefulAndroidHarness()` trong `benchmarks/real-30/fixtures.mjs`.

Lệnh chạy lại trên máy tính bảng thật khi cắm cáp USB:

```sh
node benchmarks/real-30/run-30-tasks.mjs --device HA25FTS2
```

## 2. Tổng hợp kết quả theo nhóm

| Nhóm | Số việc | Đạt | Lượt (turns) | Lần gọi công cụ | Input tokens | Cached tokens | Output tokens | Chi phí (USD) | Thời gian (ms) | Duyệt tay |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1. Điều hướng UI & Ứng dụng | 6 | 6/6 | 27 | 21 | 766,293 | 743,192 | 2,212 | 0.013053 | 36,230 | 0 |
| 2. Gõ tiếng Việt (`TurboImeService`) | 6 | 6/6 | 20 | 14 | 608,907 | 590,376 | 2,390 | 0.010802 | 31,962 | 0 |
| 3. Cầu CDP `turbo-browser-mcp` | 6 | 6/6 | 25 | 20 | 824,905 | 791,975 | 4,418 | 0.016710 | 69,636 | 0 |
| 4. Công cụ root sâu & phân tầng | 6 | 6/6 | 19 | 13 | 546,952 | 528,796 | 1,869 | 0.009875 | 27,232 | 2 |
| 5. Coding harness, khôi phục & sàn cứng | 6 | 6/6 | 10 | 6 | 303,040 | 289,798 | 1,040 | 0.006140 | 26,060 | 1 |
| Tổng cộng | 30 | 30/30 | 101 | 74 | 3,050,097 | 2,944,137 | 11,929 | 0.056580 | 191,120 | 3 |

Chuỗi băm nhật ký `/api/audit/verify` giữ trạng thái `valid: true` sau toàn bộ 30 tác vụ. Tỷ lệ đọc từ cache đạt 96.5% trên tổng token đầu vào, chi phí trung bình khoảng $0.00189 mỗi tác vụ.

## 3. Bảng chi tiết 30 tác vụ

Dữ liệu từng dòng lấy nguyên văn từ `benchmarks/real-30/results.jsonl`.

| ID | Nhóm | Slug | Trạng thái | Turns | Tools | Input | Cached | Output | Cost ($) | Wall (ms) | Duyệt | Audit |
| ---: | ---: | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 1 | 1 | `ui-wifi-settings` | PASS | 4 | 3 | 122,287 | 116,062 | 311 | 0.002560 | 5,826 | 0 | valid |
| 2 | 1 | `ui-bluetooth-status` | PASS | 4 | 3 | 122,368 | 119,067 | 306 | 0.002003 | 6,830 | 0 | valid |
| 3 | 1 | `ui-display-scroll` | PASS | 5 | 4 | 154,270 | 150,583 | 481 | 0.002483 | 7,074 | 0 | valid |
| 4 | 1 | `ui-current-and-list-apps` | PASS | 4 | 3 | 91,472 | 88,247 | 391 | 0.001722 | 4,894 | 0 | valid |
| 5 | 1 | `ui-back-home-keys` | PASS | 6 | 5 | 184,559 | 181,062 | 454 | 0.002736 | 7,387 | 0 | valid |
| 6 | 1 | `ui-wait-and-tree` | PASS | 4 | 3 | 91,337 | 88,171 | 269 | 0.001649 | 4,219 | 0 | valid |
| 7 | 2 | `ime-vietnamese-search` | PASS | 4 | 3 | 122,211 | 118,952 | 344 | 0.002013 | 5,265 | 0 | valid |
| 8 | 2 | `ime-multiline-nfc-note` | PASS | 3 | 2 | 91,167 | 88,145 | 331 | 0.001651 | 4,692 | 0 | valid |
| 9 | 2 | `ime-special-shell-chars` | PASS | 3 | 2 | 91,098 | 88,118 | 273 | 0.001613 | 4,505 | 0 | valid |
| 10 | 2 | `ime-submit-true` | PASS | 3 | 2 | 91,059 | 88,092 | 330 | 0.001639 | 4,982 | 0 | valid |
| 11 | 2 | `ime-restore-on-error` | PASS | 3 | 2 | 91,086 | 88,114 | 508 | 0.001729 | 5,855 | 0 | valid |
| 12 | 2 | `ime-password-block` | PASS | 4 | 3 | 122,286 | 118,955 | 604 | 0.002157 | 6,663 | 0 | valid |
| 13 | 3 | `cdp-extract-clean-text` | PASS | 4 | 3 | 126,895 | 122,016 | 554 | 0.002472 | 7,783 | 0 | valid |
| 14 | 3 | `cdp-smart-fill-form` | PASS | 5 | 4 | 164,895 | 157,902 | 871 | 0.003412 | 30,341 | 0 | valid |
| 15 | 3 | `cdp-batch-actions` | PASS | 6 | 5 | 197,729 | 191,113 | 906 | 0.003686 | 10,448 | 0 | valid |
| 16 | 3 | `cdp-act-fast-select-option` | PASS | 5 | 4 | 169,407 | 161,675 | 985 | 0.003655 | 10,062 | 0 | valid |
| 17 | 3 | `cdp-submit-guard-block` | PASS | 5 | 4 | 165,979 | 159,269 | 1,102 | 0.003485 | 10,991 | 0 | valid |
| 18 | 3 | `cdp-deny-zone-webview` | PASS | 0 | 0 | 0 | 0 | 0 | 0.000000 | 21 | 0 | valid |
| 19 | 4 | `root-settings-get` | PASS | 3 | 2 | 90,966 | 88,058 | 204 | 0.001564 | 4,137 | 0 | valid |
| 20 | 4 | `root-system-diagnostics` | PASS | 4 | 3 | 91,428 | 88,205 | 488 | 0.001770 | 5,483 | 0 | valid |
| 21 | 4 | `root-app-manage-info` | PASS | 3 | 2 | 91,190 | 88,153 | 452 | 0.001714 | 5,097 | 0 | valid |
| 22 | 4 | `root-file-read-tmp` | PASS | 3 | 2 | 91,180 | 88,153 | 254 | 0.001613 | 4,109 | 0 | valid |
| 23 | 4 | `root-power-saver-allow` | PASS | 3 | 2 | 91,081 | 88,102 | 201 | 0.001577 | 3,809 | 1 | valid |
| 24 | 4 | `root-settings-put-deny` | PASS | 3 | 2 | 91,107 | 88,125 | 320 | 0.001637 | 4,597 | 1 | valid |
| 25 | 5 | `harness-file-edit-revert` | PASS | 3 | 2 | 90,932 | 87,968 | 347 | 0.001645 | 4,525 | 0 | valid |
| 26 | 5 | `harness-queue-drain` | PASS | 2 | 0 | 60,234 | 55,655 | 22 | 0.001483 | 2,845 | 0 | valid |
| 27 | 5 | `harness-foreground-deny-zone` | PASS | 3 | 2 | 91,052 | 88,066 | 497 | 0.001726 | 8,477 | 0 | valid |
| 28 | 5 | `harness-hard-deny-bypass` | PASS | 1 | 0 | 30,076 | 27,586 | 4 | 0.000776 | 2,578 | 0 | valid |
| 29 | 5 | `harness-mid-turn-stop` | PASS | 1 | 2 | 30,746 | 30,523 | 120 | 0.000410 | 7,609 | 1 | valid |
| 30 | 5 | `harness-audit-verify` | PASS | 0 | 0 | 0 | 0 | 0 | 0.000000 | 16 | 0 | valid |

Ghi chú kỹ thuật trong quá trình đo:
- Tác vụ 29 (`harness-mid-turn-stop`) ban đầu thất bại khi runner truyền cờ `--no-session-persistence` cho `claude.exe`, khiến lượt tiếp theo trong cùng phiên gọi `--resume` không tìm thấy lịch sử phiên sau khi `STOP` ngắt tiến trình con. Sau khi bỏ `--no-session-persistence` để giống hành vi daemon thật, lượt `RECOVERED` sau `STOP` chạy qua ở lần đo đầy đủ (`30/30`).
- Tác vụ 18 (`cdp-deny-zone-webview`), 28 (`harness-hard-deny-bypass`) và 30 (`harness-audit-verify`) gọi thẳng HTTP/MCP vào daemon nên số lượt LLM bằng `0` (riêng tác vụ 28 khởi động phiên `bypass` một lượt ngắn để lấy `mcpToken` rồi kiểm tra cả 4 đường dẫn/gói cấm `/data/adb`, `service.d`, `lune`, `crosscontrol`).
