# Kiến trúc mục tiêu `turbo-android` (phát triển từ bản demo 19/11/2026)

Tài liệu này mô tả kiến trúc mục tiêu của `turbo-android` trên máy Xiaoxin Pad Pro 12.7 (`TB375FC`, Android 16 / ZUXOS 1.5, KernelSU, Debian 13 `aarch64` chroot tại `/data/local/linux-debian`). Mọi thành phần dưới đây mở rộng trực tiếp từ mã nguồn bản demo đang chạy thật trên máy, giữ nguyên giao thức sự kiện chuẩn hoá và cấu trúc không phụ thuộc thư viện ngoài (`zero npm deps` ở daemon/MCP, `zero third-party Gradle deps` ngoài AndroidX Compose ở APK).

## 1. Hiện trạng bản demo và các giới hạn kỹ thuật

### 1.1. Những gì đã có và đang chạy trên máy

1. **Tiến trình nền quyền root (`daemon/turbo-android-d.mjs`):**
   - Chạy bằng Node `v22.23.4` dưới quyền `root` bên trong chroot Debian (`/opt/turbo-android/daemon/turbo-android-d.mjs`), lắng nghe HTTP + SSE tại `127.0.0.1:8765` (`startDaemonServer`, `createDaemon`, `handleRequest`).
   - Xác thực mọi HTTP request bằng Bearer token 32 ký tự hex đọc từ `/etc/turbo-android/token` (`getToken`, mode `600`).
   - Lưu lịch sử từng phiên dạng append-only tại `/var/lib/turbo-android/sessions/<id>.jsonl` (`appendJsonlLine`, `saveSessionMeta`) và nạp lại vào `Map` `sessions` khi khởi động (`loadSessionsFromDisk`).
   - Gọi Claude Code (`2.1.312`) dưới tài khoản `thanh` (`THANH_UID = 10297`, `THANH_GID = 10297`) qua `/usr/sbin/runuser -u thanh -- claude ...` (`ensureClaudeProcess`, `buildClaudeArgs`) để giữ các nhóm phụ của Android như `aid_inet` (`3003`), kèm môi trường sạch (`HOME=/home/thanh`, `TMPDIR=/tmp`) tách khỏi biến môi trường của shell `su` Android.
   - Đọc luồng `stream-json` hai chiều (`writeToClaudeStdin`, `mapClaudeStreamLine`), bắt `control_request` (`subtype: "can_use_tool"`) trong `handleControlRequest`, chấm chính sách bằng `evaluatePolicy` và đẩy yêu cầu hỏi người dùng qua `requestUserApproval` (chờ tối đa `APPROVAL_TIMEOUT_MS = 600000` ms). Bản đồ `recentlyApproved` (TTL `30000` ms) ngăn hỏi đúp khi một công cụ vừa đi qua `control_request` của Claude vừa đi qua `POST /internal/tool`.

2. **Bộ công cụ điều khiển Android từ chroot (`daemon/android-tools.mjs` + `daemon/screen.py`):**
   - Thực thi lệnh hệ thống Android qua `chroot /proc/1/root /system/bin/sh -c` (`createDefaultRunner.hostShell`), nạp biến môi trường Android (`BOOTCLASSPATH`, `SYSTEMSERVERCLASSPATH`, `PATH`) từ `/data/local/linux-debian/etc/turbo-android/android.env` do `scripts/install.sh` chụp lại từ shell `su`.
   - Đã có 13 công cụ trong `TOOL_DEFINITIONS` và `createAndroidTools`: `ui_tree` (gọi `uiautomator dump` tối đa 3 lần khi màn hình đang chuyển cảnh, rút gọn bằng `parseUiTreeXml` tối đa `6000` ký tự), `screenshot` và `captureScreenPng` (thu nhỏ ảnh qua `downscale_png` trong `daemon/screen.py`), `tap`, `swipe`, `key` (`KEY_EVENT_MAP`), `type_text` (`escapeInputText`), `open_app` (`monkey`), `open_settings` (`SETTINGS_PAGES` qua `am start`), `list_apps`, `current_app` (`parseCurrentAppFromDumpsys`), `wait`, `root_shell`, `settings_put`.

3. **MCP Server giao tiếp stdio (`mcp/android-mcp.mjs`):**
   - Cài đặt JSON-RPC 2.0 thuần Node (`startMcpStdioServer`, `handleMcpLine`, `handleMcpJsonRpc`), được Claude Code gọi lên dưới quyền `thanh` theo file `/opt/turbo-android/mcp.json`.
   - Chuyển tiếp mọi lệnh `tools/call` sang `POST http://127.0.0.1:8765/internal/tool` (`callDaemonInternalTool`, `timeoutMs = 660000`) để daemon thực thi ở quyền root.

4. **Ứng dụng APK Android (`app/src/main/java/vn/trungthanh/turboandroid/*.kt`):**
   - `MainActivity.kt`: Giữ trạng thái giao diện bằng `mutableStateOf`, điều phối `refreshAll`, kết nối luồng sự kiện `connectSseForSession`, ghép các sự kiện chuẩn hoá vào `timeline` trong `handleSseEvent`, và tự chụp lại ảnh thu nhỏ (`refreshScreenThumbnail`) sau mỗi `tool_result` hoặc `result`.
   - `DaemonClient.kt`: `DaemonConfig` đồng bộ token giữa `filesDir/token` (do `scripts/install.sh` chép sang `/data/data/vn.trungthanh.turboandroid/files/token`) và `SharedPreferences`; `DaemonApi` gọi REST bằng `HttpURLConnection` + `org.json`; `SseSessionStream` chạy luồng riêng đọc `GET /api/sessions/:id/events?after=<lastSeq>` với `readTimeout = 45000` ms (gấp 3 lần chu kỳ heartbeat `15000` ms của daemon) và tự nối lại theo cấp số nhân.
   - `Screens.kt` và `DesignSystem.kt`: Bố cục hai cột cho máy tính bảng (`isWideTablet = maxWidth >= 680.dp`) gồm `SessionSidebar`, `ChatTopBar`, `LiveScreenThumbnailCard`, `FloatingStopButton`, `ApprovalBottomSheet`, `AgentPickerDialog`, `SettingsScreen` và bộ icon vector tự vẽ (`Ic`, `LineIcon`).

### 1.2. Các giới hạn kiến trúc của bản demo cần giải quyết

1. **Cứng hoá vào một CLI duy nhất (Claude Code):**
   - Trong `daemon/turbo-android-d.mjs`, nhánh `POST /api/sessions/:id/messages` (dòng 1341-1343) gọi thẳng `ensureClaudeProcess` và `writeToClaudeStdin`; đối tượng `session` chỉ lưu `claudeSessionId` và chưa có trường `model`.
   - Trong APK, `MainActivity.createNewSessionAndSwitch` (dòng 309) truyền cứng `agent = "claude", cwd = "/home/thanh"`; `ChatTopBar` (`Screens.kt` dòng 494) ghi cứng chữ `"Claude Code"`; `AgentPickerDialog` (dòng 1356) khoá `val enabled = agent.available && isClaude`.

2. **Lỗ hổng tự duyệt lệnh do dùng chung một Bearer token giữa App và MCP:**
   - `scripts/install.sh` (dòng 48-53) ghi cùng một `$TOKEN` vào `/opt/turbo-android/mcp.json` với quyền đọc cho nhóm `thanh` (`mode 640`, `0:10297`).
   - `handleRequest` trong `daemon/turbo-android-d.mjs` (dòng 1236-1241) dùng chung token này cho cả `POST /internal/tool` lẫn `POST /api/approvals/:approvalId`. Một tiến trình chạy dưới quyền `thanh` (hoặc lệnh `Bash` của agent) có thể đọc `/opt/turbo-android/mcp.json`, gọi `GET /api/approvals` rồi tự gửi `POST /api/approvals/:id` `{"decision":"allow"}` để tự mở khoá `root_shell`.

3. **Mơ hồ phiên khi gọi công cụ MCP song song (`findActiveSession`):**
   - `mcp/android-mcp.mjs` không gửi định danh phiên lên `POST /internal/tool`. Daemon phải đoán phiên bằng `findActiveSession()` (`turbo-android-d.mjs` dòng 1224-1233), trả về phiên đầu tiên có `state === 'running'`. Khi người dùng mở hai phiên cùng chạy (ví dụ một phiên sửa code, một phiên thao tác màn hình), yêu cầu duyệt lệnh sẽ gắn nhầm phiên.

4. **Chưa nhập được tiếng Việt có dấu sang ứng dụng khác:**
   - `escapeInputText` trong `daemon/android-tools.mjs` (dòng 408) chặn mọi ký tự ngoài `0x20-0x7E` vì lệnh `/system/bin/input text` của Android không nhận chuỗi UTF-8.

5. **Mất nút DỪNG và bảng duyệt khi agent mở ứng dụng khác:**
   - `AndroidManifest.xml` hiện chỉ xin quyền `INTERNET` và khai báo một `MainActivity`. `FloatingStopButton` và `ApprovalBottomSheet` nằm bên trong cửa sổ Compose của `MainActivity`. Ngay khi agent gọi `open_app` hoặc `open_settings`, `MainActivity` lùi xuống nền: người dùng không còn thấy nút `DỪNG NGAY` trên màn hình và không biết agent đang chờ duyệt lệnh `root_shell` nếu không tự vuốt quay lại app. Khi màn hình tắt hoặc ZUXOS dọn bộ nhớ, `MainActivity.onDestroy` ngắt luôn `sseStream`.

6. **Chưa có cơ chế tự khởi động, giám sát tiến trình chết và thu hồi bộ nhớ phiên:**
   - `scripts/start.sh` chạy `nohup ... node ... &` một lần, không tự bật lại nếu tiến trình Node sập hoặc máy khởi động lại, chưa gắn vào `service.d` của KernelSU, và chưa xoay vòng file `/var/log/turbo-android-d.log`.
   - `sessions` trong `turbo-android-d.mjs` giữ toàn bộ mảng `events` của mọi file `.jsonl` trong RAM suốt vòng đời daemon.

7. **Vùng cấm mới kiểm ở lúc mở app, chưa kiểm lúc đọc/chạm màn hình và chưa có nhật ký băm:**
   - `isHardDeniedPackage` mới chặn lệnh `open_app` và `am start`/`monkey`. Nếu người dùng đang mở sẵn ứng dụng ngân hàng hoặc hộp thoại nhập mật khẩu trên màn hình, `ui_tree`, `screenshot`, `tap` và `type_text` vẫn đọc hoặc chạm vào được. Các sự kiện duyệt lệnh mới chỉ ghi vào `.jsonl` thông thường, chưa có chuỗi băm chống sửa xoá.

## 2. Giao diện Agent Adapter và thiết kế 4 Adapter cụ thể

### 2.1. Giữ nguyên giao thức sự kiện chuẩn hoá và nâng cấp siêu dữ liệu phiên

Ứng dụng APK (`MainActivity.handleSseEvent` và `Screens.kt`) giữ nguyên 9 loại sự kiện chuẩn hoá đã định nghĩa trong `SPEC_DEMO.md`:
- `user_text`: `{text}`
- `assistant_text`: `{text, partial}`
- `tool_use`: `{toolUseId, tool, input, summary}`
- `tool_result`: `{toolUseId, ok, text, hasImage}`
- `approval_request`: `{approvalId, tool, input, summary, risk}`
- `approval_resolved`: `{approvalId, decision, by}`
- `status`: `{state: "idle" | "running" | "stopping" | "error", detail}`
- `result`: `{costUsd, durationMs, numTurns, inputTokens, outputTokens, cachedInputTokens?, model?, agent?}` (3 trường cuối là tuỳ chọn, tương thích ngược hoàn toàn với `MainActivity.kt` dòng 627-650)
- `error`: `{message}`

Trong `saveSessionMeta` và `loadSessionsFromDisk` (`daemon/turbo-android-d.mjs`), cấu trúc `_meta` của mỗi file `/var/lib/turbo-android/sessions/<id>.jsonl` mở rộng từ `claudeSessionId` sang bản đồ đa agent:

```json
{
  "_meta": true,
  "id": "uuid",
  "agent": "claude",
  "model": "sonnet",
  "title": "Mở Cài đặt rồi vào mục Wi-Fi",
  "cwd": "/home/thanh/repos/demo",
  "createdAt": "2026-11-19T01:00:00.000Z",
  "vendorSessionIds": {
    "claude": "session-uuid-claude",
    "codex": "0199a213-...",
    "gemini": "gemini-session-id",
    "opencode": "ses_..."
  }
}
```

Khi đọc file `.jsonl` cũ của bản demo có trường `claudeSessionId`, `loadSessionsFromDisk` tự ánh xạ vào `session.vendorSessionIds.claude = parsed.claudeSessionId`.

Để sửa triệt để lỗi `findActiveSession()`, mỗi phiên khi khởi chạy CLI hoặc tạo cấu hình MCP sẽ truyền biến môi trường `TURBO_SESSION_ID=<session.id>` và `TURBO_MCP_TOKEN=<scoped_mcp_token>`. Trong `mcp/android-mcp.mjs`, hàm `callDaemonInternalTool` gửi kèm header `X-Turbo-Session: process.env.TURBO_SESSION_ID`. Nhánh `POST /internal/tool` tra thẳng `sessions.get(sessionId)` thay vì đoán phiên.

### 2.2. Hợp đồng mô-đun `AgentAdapter` trong `daemon/adapters/`

Tách phần điều khiển Claude khỏi `daemon/turbo-android-d.mjs` sang thư mục `daemon/adapters/`:
- `daemon/adapters/base.mjs`: hàm dùng chung `spawnAsThanh(bin, args, opts)` (bọc `/usr/sbin/runuser -u thanh --`), bộ đệm dòng `readline`, bộ hẹn giờ dừng `SIGINT` -> `3000` ms `SIGKILL`, và hàm tạo bản tóm tắt chuyển giao ngữ cảnh (`buildHandoffPrompt(session)`) khi người dùng đổi agent ngay giữa một phiên đang có lịch sử.
- `daemon/adapters/claude.mjs`, `codex.mjs`, `gemini.mjs`, `opencode.mjs`.
- `daemon/adapters/index.mjs`: đăng ký và tra cứu adapter theo `agentId`.

Mỗi adapter cài đặt giao diện thống nhất:

```js
export interface AgentAdapter {
  id: 'claude' | 'codex' | 'gemini' | 'opencode';
  name: string;
  detect(searchPath: string): Promise<{
    id: string;
    name: string;
    available: boolean;
    version?: string;
    models: Array<{ id: string; label: string; isDefault?: boolean }>;
  }>;
  sendTurn(session, userText, ctx): Promise<void>;
  stop(session, ctx): Promise<void>;
  dispose(session): Promise<void>;
}
```

Trong đó `ctx` cung cấp cho adapter các dịch vụ cốt lõi của daemon: `emitEvent`, `evaluatePolicy`, `requestUserApproval`, `markRecentlyApproved`, `saveSessionMeta`, `prepareSessionMcpConfig(session)`, và `auditLog`.

Khi người dùng đổi `session.agent` từ A sang B trên cùng một phiên mà `session.vendorSessionIds[B]` chưa tồn tại nhưng `session.events` đã có tin nhắn trước đó, `sendTurn` tự ghép phần tóm tắt lịch sử ngắn (`<= 4000` ký tự gồm các `user_text`, kết quả `tool_use` chính và `assistant_text` cuối) vào đầu tin nhắn đầu tiên gửi cho B để B nắm được ngữ cảnh mà không cần người dùng gõ lại.

### 2.3. Chi tiết 4 Adapter cụ thể

#### A. Claude Code Adapter (`daemon/adapters/claude.mjs`)
- **Mô hình tiến trình:** Giữ nguyên cơ chế hiện chạy tốt trong `ensureClaudeProcess`: một tiến trình con dài hạn cho mỗi phiên đang hoạt động, giao tiếp NDJSON hai chiều qua `stdin`/`stdout`:
  `runuser -u thanh -- claude -p --input-format stream-json --output-format stream-json --verbose --include-partial-messages --permission-prompt-tool stdio --mcp-config <runtime-mcp.json> [--model <session.model>] --append-system-prompt "<SYSTEM_PROMPT_APPEND>" [--resume <vendorSessionIds.claude>]`
- **Khôi phục phiên:** Lưu `session_id` từ sự kiện `system/init` vào `vendorSessionIds.claude`. Sau khi bấm `STOP` hoặc khởi động lại daemon, tin nhắn kế tiếp truyền `--resume <vendorSessionIds.claude>`.
- **Ánh xạ quyền & phê duyệt:** Chuyển nguyên `mapClaudeStreamLine`, `handleControlRequest` và `buildControlResponse` từ `daemon/turbo-android-d.mjs` sang. Mọi `control_request` có `subtype === 'can_use_tool'` đi qua `evaluatePolicy(toolName, input, { cwd: session.cwd })` -> tự trả lời `allow`/`deny` trên `stdin` hoặc gọi `requestUserApproval` để bật `ApprovalBottomSheet` trên APK.

#### B. Codex CLI Adapter (`daemon/adapters/codex.mjs`)
- **Mô hình tiến trình:** Hỗ trợ 2 chế độ, ưu tiên **`codex app-server`** (chính) và giữ **`codex exec --json`** làm phương án dự phòng:
  1. *Chế độ chính (`codex app-server` qua `stdio` JSON-RPC 2.0):* Spawn `runuser -u thanh -- codex app-server` theo phiên (hoặc một tiến trình cho mỗi phiên đang chạy, đóng lại sau 10 phút `idle`). Gửi `initialize`, sau đó gọi `thread/start` (hoặc `thread/resume` nếu đã có `vendorSessionIds.codex`) kèm `cwd: session.cwd`, `model: session.model`, cấu hình phê duyệt `on-request`, rồi gửi `turn/start` chứa văn bản của người dùng. Khi bấm `STOP`, gửi RPC ngắt lượt (`turn/interrupt`), nếu sau 3 giây chưa về `idle` thì gửi `SIGINT` -> `SIGKILL`.
  2. *Chế độ dự phòng (`codex exec --json` một tiến trình mỗi lượt):* Nếu bản binary `codex` trên máy lỗi ở `app-server`, adapter chạy từng lượt bằng `runuser -u thanh -- codex exec --json --skip-git-repo-check [-m <model>] -C <session.cwd> "<prompt>"` với `stdio: ['ignore', 'pipe', 'pipe']` (đóng `stdin` bắt buộc để tránh treo ở bước đọc `stdin`). Lượt tiếp theo gọi `codex exec resume <vendorSessionIds.codex> --json "<prompt>"`.
- **Ánh xạ sự kiện:**
  - `thread/started` hoặc `thread.started` -> lưu `thread_id` vào `vendorSessionIds.codex`.
  - `item/agentMessage/delta` hoặc `item.updated` (`agent_message`) -> `assistant_text { text: delta, partial: true }`.
  - `item/completed` (`agent_message`) -> `assistant_text { text, partial: false }`.
  - `item/started` (`commandExecution`, `fileChange`, `mcpToolCall`) -> `tool_use` (chuẩn hoá tên sang `'Bash'`, `'Edit'`, hoặc `mcp__<server>__<tool>` để dùng chung `summarizeToolUse` và `toolVisualFor` trên APK).
  - `item/completed` (cùng `item.id`) -> `tool_result`.
  - `turn/completed` -> `result` (`inputTokens`, `outputTokens`, `cachedInputTokens`) + `status { state: "idle" }`.
- **Ánh xạ quyền & phê duyệt:**
  - Ở chế độ `app-server`: Khi Codex gửi JSON-RPC request xin quyền thực thi lệnh (`item/commandExecution/requestApproval`) hoặc sửa file (`item/fileChange/requestApproval`), adapter quy đổi sang `evaluatePolicy('Bash', { command })` hoặc `evaluatePolicy('Edit', { file_path })`. Nếu `allow` -> trả JSON-RPC `accept`; nếu `deny` -> trả `decline`; nếu `ask` -> gọi `requestUserApproval` và trả kết quả theo nút người dùng bấm trên APK. Các công cụ `mcp__android__*` luôn đi qua `POST /internal/tool` nên vẫn được cổng bảo mật của daemon kiểm tra độc lập.
  - Lưu ý nhân Android trong chroot: Nhân Linux của Android thường không bật `Landlock` hoặc chặn `bwrap`/user-namespace trong chroot khiến sandbox mặc định của Codex báo lỗi khi chạy lệnh shell. Ở chế độ `app-server`, ta đặt sandbox của Codex sang chế độ không dùng Landlock (ví dụ `danger-full-access` chỉ bên trong user `thanh`) nhưng bật bắt buộc cổng hỏi quyền `approvalPolicy = "untrusted"` để **mọi** lệnh shell của Codex đều bị chặn lại tại `evaluatePolicy` của `turbo-android-d` trước khi chạy.
- **Cần kiểm bằng `--help` trên máy TB375FC trước khi viết code:**
  1. Chạy `runuser -u thanh -- codex --version`, `codex --help`, `codex app-server --help`, `codex exec --help`, `codex exec resume --help`.
  2. Chạy `runuser -u thanh -- codex app-server generate-json-schema -o /tmp/codex-schema` để lấy đúng tên method JSON-RPC (`thread/start`, `turn/start`, `turn/interrupt`, tên sự kiện xin quyền và giá trị enum trả về `accept`/`decline`) của đúng phiên bản cài trên máy.
  3. Chạy thử 1 lệnh `codex exec --json --skip-git-repo-check "echo ok" < /dev/null` trong chroot để xác nhận sandbox Landlock/seccomp trên kernel Android 16 của TB375FC có hoạt động hay cần cờ tắt sandbox kernel.
  4. Kiểm tra cú pháp khai báo `[mcp_servers.android]` trong `/home/thanh/.codex/config.toml`.

#### C. Gemini CLI Adapter (`daemon/adapters/gemini.mjs`)
- **Mô hình tiến trình:** Một tiến trình cho mỗi lượt tin nhắn (stateless process, stateful session trên đĩa của CLI):
  `runuser -u thanh -- gemini -p "<prompt>" --output-format stream-json [-m <session.model>] [--resume <vendorSessionIds.gemini>]`
  Đặt `stdio: ['ignore', 'pipe', 'pipe']` để đóng `stdin` ngay khi spawn. Khi bấm `STOP`, gửi `SIGINT` cho tiến trình lượt hiện tại, sau 3 giây gửi `SIGKILL`.
- **Khôi phục phiên:** Bắt trường `session_id` trong dòng JSONL đầu tiên (`{"type":"init","session_id":"..."}`), lưu vào `vendorSessionIds.gemini`. Các lượt sau truyền `--resume <vendorSessionIds.gemini>`.
- **Ánh xạ sự kiện:**
  - `init` -> cập nhật `vendorSessionIds.gemini`.
  - `message` (`role: "assistant"`) -> `assistant_text` (`partial: true` cho các mảnh delta, khép `partial: false` khi sang `tool_use` hoặc `result`).
  - `tool_use` -> `tool_use` kèm `summarizeToolUse`.
  - `tool_result` -> `tool_result`.
  - `error` -> `error`.
  - `result` -> đọc thống kê token trong `stats`, phát `result` + `status { state: "idle" }`.
- **Ánh xạ quyền & phê duyệt:**
  - Chế độ headless `gemini -p --output-format stream-json` không có kênh hỏi quyền hai chiều qua `stdin` như `control_request` của Claude. Tuyệt đối **không** bật `--yolo` (vì `--yolo` cho phép chạy mọi lệnh shell xoá/sửa ngoài ý muốn không hỏi người dùng).
  - Cách giải quyết dứt điểm:
    1. Chạy Gemini CLI với `--approval-mode auto_edit` (chỉ tự cho phép đọc và sửa file trong thư mục dự án `session.cwd`) và chỉ mở sẵn các lệnh đọc an toàn qua `--allowed-tools` (khớp với `READ_ONLY_BASH_PREFIXES`).
    2. Bổ sung công cụ `chroot_bash` vào `mcp/android-mcp.mjs` (`{ command, cwd }`): thực thi lệnh dưới quyền user `thanh` (không phải root!) bên trong chroot, nhưng đi qua `POST /internal/tool` -> `evaluatePolicy('Bash', { command }, { cwd: session.cwd })` -> `requestUserApproval`. Nhờ đó, khi Gemini cần chạy `npm test`, `git commit` hay lệnh ghi dữ liệu, nó gọi `mcp__android__chroot_bash` và hiện đúng bảng `ApprovalBottomSheet` trên APK y hệt Claude Code.
    3. Mọi công cụ điều khiển thiết bị `mcp__android__*` (`tap`, `root_shell`, `settings_put`...) vốn đã đi qua `POST /internal/tool` nên được duyệt quyền đầy đủ.
- **Cần kiểm bằng `--help` trên máy TB375FC trước khi viết code:**
  1. Chạy `runuser -u thanh -- gemini --version` và `gemini --help` để xác nhận tên cờ chính xác: `--output-format stream-json`, `--resume` (nhận UUID hay chỉ số phiên), `--approval-mode`, `--allowed-tools`, `-m`/`--model`.
  2. Kiểm tra cách truyền system prompt phụ cho Gemini CLI (biến môi trường `GEMINI_SYSTEM_MD` trỏ tới file tạm `/tmp/turbo-gemini-sys.md` hay đọc từ `.gemini/GEMINI.md`).
  3. Chạy thử 1 lệnh `gemini -p "Xin chào" --output-format stream-json < /dev/null` để ghi nhận chính xác schema dòng `message` (mảnh cộng dồn hay mảnh rời) và cấu trúc trường `stats` của dòng `result`.

#### D. OpenCode Adapter (`daemon/adapters/opencode.mjs`)
- **Mô hình tiến trình:** Một tiến trình máy chủ HTTP dùng chung cho các phiên OpenCode, khởi chạy lười (lazy-start) khi người dùng mở phiên OpenCode đầu tiên:
  `runuser -u thanh -- opencode serve --hostname 127.0.0.1 --port 4096`
  Daemon mở một kết nối SSE nội bộ tới `GET http://127.0.0.1:4096/event` để nhận sự kiện của mọi phiên OpenCode và phân phối về đúng `session` theo `sessionID`. Nếu sau 15 phút không còn phiên OpenCode nào ở trạng thái `running` và không có tin nhắn mới, daemon tự gửi `SIGTERM` tắt `opencode serve` để giải phóng RAM trên máy 8 GB; khi người dùng nhắn tiếp thì tự bật lại trong nền.
- **Khôi phục phiên:**
  - Lượt đầu tiên: `POST http://127.0.0.1:4096/session` kèm thư mục làm việc `session.cwd` (`?directory=` hoặc header `x-opencode-directory`), lưu `id` trả về vào `vendorSessionIds.opencode`.
  - Gửi tin nhắn: gọi endpoint bất đồng bộ `POST /session/:opencodeId/prompt_async` (hoặc `/message`) kèm `{ parts: [{ type: "text", text }], model }`.
  - Dừng lượt: gọi `POST /session/:opencodeId/abort`.
  - Khi daemon hoặc `opencode serve` khởi động lại, `vendorSessionIds.opencode` vẫn còn hiệu lực vì OpenCode lưu phiên bền vững trong `/home/thanh/.local/share/opencode`.
- **Ánh xạ quyền & phê duyệt:**
  - Cấu hình `/home/thanh/.config/opencode/opencode.json` đặt quyền mặc định `"permission": { "bash": "ask", "edit": "ask" }`.
  - Khi SSE `/event` phát sự kiện xin quyền (`permission.updated` / `permission.asked` chứa `id`, `sessionID`, `type`, `pattern`/`metadata`), adapter gọi `evaluatePolicy`:
    - `allow` -> gọi ngay `POST /session/:opencodeId/permissions/:permId` với `{"response": "once"}`.
    - `deny` -> gọi ngay với `{"response": "reject"}`.
    - `ask` -> gọi `requestUserApproval` để bật `ApprovalBottomSheet` trên APK, sau đó gửi `"once"` hoặc `"reject"` theo quyết định của người dùng; đồng thời gọi `markRecentlyApproved` nếu đó là công cụ `mcp__android__*` để `/internal/tool` không hỏi lần hai.
- **Cần kiểm bằng `--help` và `/doc` trên máy TB375FC trước khi viết code:**
  1. Chạy `runuser -u thanh -- opencode --version`, `opencode --help`, `opencode serve --help` để xác nhận bản cài trên máy là nhánh v1 (`opencode-ai`) hay v2 (`@opencode/cli`) và có yêu cầu cờ bảo mật `OPENCODE_SERVER_PASSWORD` không.
  2. Bật thử `opencode serve --hostname 127.0.0.1 --port 4096` và đọc `GET http://127.0.0.1:4096/doc` (OpenAPI JSON) để lấy chính xác đường dẫn REST của tạo phiên, gửi prompt bất đồng bộ, huỷ lượt, trả lời permission, tên các sự kiện SSE (`message.part.updated`, `session.status`, `permission.*`) và định dạng chọn `providerID`/`modelID`.

## 3. Kho dùng chung Skills / Plugins / MCP (`~/.turbo-android`) và quy tắc đồng bộ

### 3.1. Cấu trúc thư mục chuẩn trong chroot Debian

Toàn bộ tài nguyên mở rộng dùng chung đặt tại `/home/thanh/.turbo-android/` (thuộc quyền `thanh:thanh` `10297:10297`):

```text
/home/thanh/.turbo-android/
├── registry.json            # Trạng thái bật/tắt của từng skill, plugin, MCP server + danh sách khoá do hệ thống quản lý
├── AGENTS.md                # Chỉ dẫn chung cho mọi agent (ngôn ngữ tiếng Việt, quy tắc dùng mcp__android__*)
├── mcp.json                 # Định nghĩa chuẩn các MCP server (android, turbo-browser, n8n, github...)
├── skills/                  # Mỗi skill một thư mục chứa SKILL.md (+ scripts/, references/)
│   └── <skill-name>/SKILL.md
├── plugins/                 # Các gói plugin cài từ thư mục hoặc kho Git
│   └── <plugin-name>/
│       ├── plugin.json      # Khai báo { name, version, skills: [...], mcpServers: {...}, prompts: [...] }
│       └── skills/...
└── backups/                 # Bản sao lưu tự động trước khi người dùng chọn gộp cấu hình xung đột
```

Hệ thống plugin ở đây được thiết kế gọn cho môi trường APK + CLI (khác với plugin giao diện React của CloudCLI): một plugin là một gói dữ liệu gồm `plugin.json` đóng gói chung một hoặc nhiều `skills/`, khai báo `mcpServers` đi kèm và các mẫu lệnh nhanh (`prompts` hiển thị ở màn hình mở đầu của APK).

### 3.2. Quy tắc đồng bộ sang cấu hình từng CLI (`daemon/registry-sync.mjs`)

Mô-đun `daemon/registry-sync.mjs` chạy dưới quyền `thanh` mỗi khi người dùng bật/tắt mục trong APK (`POST /api/registry/sync`) và kiểm tra nhanh trước khi `sendTurn` khởi chạy tiến trình agent:

| Thành phần | Claude Code (`claude`) | Codex CLI (`codex`) | Gemini CLI (`gemini`) | OpenCode (`opencode`) |
|---|---|---|---|---|
| **Skills (`SKILL.md`)** | Symlink từng skill đang bật vào `/home/thanh/.claude/skills/<name>` | Symlink vào `/home/thanh/.agents/skills/<name>` và `/home/thanh/.codex/skills/<name>` | Symlink vào `/home/thanh/.gemini/skills/<name>` | Symlink vào `/home/thanh/.config/opencode/skills/<name>` |
| **Chỉ dẫn chung (`AGENTS.md`)** | Truyền qua `--append-system-prompt` (kết hợp nội dung `AGENTS.md`) | Symlink `/home/thanh/.codex/AGENTS.md` (nếu chưa có file riêng) | Đồng bộ khối quản lý trong `/home/thanh/.gemini/GEMINI.md` | Đồng bộ khối quản lý trong `/home/thanh/.config/opencode/AGENTS.md` |
| **MCP Servers (`mcp.json`)** | Sinh file runtime theo phiên `/var/lib/turbo-android/runtime-mcp/<sessionId>.json` truyền vào `--mcp-config`; đồng bộ các MCP không chứa khoá mật vào `/home/thanh/.claude.json` | Cập nhật khối nằm giữa `# BEGIN TURBO-ANDROID MCP` và `# END TURBO-ANDROID MCP` trong `/home/thanh/.codex/config.toml` | Gộp các khoá MCP được quản lý vào trường `"mcpServers"` trong `/home/thanh/.gemini/settings.json` | Gộp các khoá MCP vào trường `"mcp"` (`type: "local"`, `command`, `environment`, `enabled`) trong `/home/thanh/.config/opencode/opencode.json` |

### 3.3. Quy tắc xử lý xung đột và bảo vệ khoá mật

1. **Không ghi đè thư mục hoặc file thật do người dùng tự tạo:**
   - Khi đồng bộ skill `<name>`, `registry-sync.mjs` gọi `fs.lstat`. Nếu đích đến đã tồn tại và **không phải** symlink (`!stat.isSymbolicLink()`), hoặc là symlink trỏ ra ngoài `/home/thanh/.turbo-android/`, hệ thống giữ nguyên không đụng vào, đánh dấu `conflict: "unmanaged_exists"` trên API `GET /api/registry` để người dùng quyết định trong APK: giữ riêng hay sao lưu vào `backups/<timestamp>/` rồi chuyển về kho chung.
2. **Dọn symlink cũ an toàn:**
   - Khi tắt một skill trong `registry.json`, chỉ xoá symlink ở thư mục CLI nếu `fs.readlink` trỏ đúng vào `/home/thanh/.turbo-android/skills/` hoặc `/home/thanh/.turbo-android/plugins/`.
3. **Sửa file cấu hình nguyên tử và giữ nguyên phần của người dùng:**
   - Với JSON (`settings.json`, `opencode.json`, `.claude.json`): đọc JSON hiện có, chỉ cập nhật các khoá nằm trong mảng `managedMcpKeys` của `registry.json` (giữ nguyên model mặc định, OAuth token, theme và các MCP người dùng tự cài tay), ghi ra `<file>.tmp.<pid>` rồi `rename` nguyên tử.
   - Với TOML (`~/.codex/config.toml`): chỉ thay thế đoạn văn bản nằm giữa hai dòng đánh dấu `# BEGIN TURBO-ANDROID MCP` và `# END TURBO-ANDROID MCP`; nếu người dùng đã tự khai báo `[mcp_servers.<name>]` ở ngoài khối đánh dấu thì bỏ qua `<name>` đó và báo `conflict: "unmanaged_toml_table"`.
4. **Cách ly token nội bộ:**
   - Không ghi token quản trị của daemon (`/etc/turbo-android/token`) vào bất kỳ file cấu hình nào trong `/home/thanh/`. Cấu hình MCP của `android` trong `~/.codex/config.toml`, `~/.gemini/settings.json` và `opencode.json` đọc biến môi trường `TURBO_MCP_TOKEN` và `TURBO_SESSION_ID` do chính `turbo-android-d` truyền trực tiếp vào `env` lúc `spawn` tiến trình CLI.

## 4. Quản lý Repos, Git Status/Diff và Worktrees

### 4.1. Tổ chức thư mục và thực thi Git

- Thư mục mặc định cho các dự án trên máy là `/home/thanh/repos` (cùng danh sách đường dẫn đã mở lưu trong `/var/lib/turbo-android/repos.json`, cho phép đăng ký bất kỳ thư mục nào nằm dưới `/home/thanh`).
- Mọi lệnh `git` trong `daemon/git-repos.mjs` đều chạy dưới quyền `thanh` qua `runuser -u thanh -- git ...` với `env` có `GIT_TERMINAL_PROMPT=0` và `GCM_INTERACTIVE=never` để lệnh thiếu khoá xác thực báo lỗi ngay thay vì treo chờ nhập mật khẩu.
- Kiểm tra đường dẫn bằng `fsSync.realpathSync` kết hợp `isPathInsideCwd(realPath, '/home/thanh')` để chặn truy cập ra ngoài thư mục người dùng (như `/etc`, `/proc/1/root/data`).

### 4.2. Các Endpoint HTTP bổ sung trên Daemon

1. `GET /api/repos`: Trả về danh sách repo đã đăng ký và các repo tự phát hiện ở tầng 1 của `/home/thanh/repos`, mỗi mục gồm `{ id, name, path, branch, ahead, behind, stagedCount, modifiedCount, untrackedCount, worktrees: [...] }`.
2. `POST /api/repos/open` (`{ path, initIfMissing?: boolean }`): Kiểm tra thư mục tồn tại dưới `/home/thanh`, chạy `git rev-parse --show-toplevel` (hoặc `git init -b main` nếu bật `initIfMissing`), lưu vào `repos.json`.
3. `POST /api/repos/clone` (`{ url, folderName?, depth?: number }`): Kiểm tra khuôn dạng URL (`https://`, `ssh://`, `git@...`), chạy `git clone` vào `/home/thanh/repos/<folderName>`. Hỗ trợ xác thực qua SSH key sẵn có ở `/home/thanh/.ssh` hoặc `gh auth` của user `thanh`.
4. `GET /api/repos/:id/git/status`: Chạy `git status --porcelain=v2 --branch -uall`, phân tích thành JSON có cấu trúc `{ branch, upstream, ahead, behind, staged: [{path, status}], unstaged: [{path, status}], untracked: [path] }`.
5. `GET /api/repos/:id/git/diff?path=<file>&staged=0|1`:
   - Với file đã theo dõi: chạy `git diff [--cached] --no-color --unified=3 -- <path>`.
   - Với file mới (`untracked`): đọc tối đa `128 KB` đầu của file và tạo khung diff thêm mới (`+`) để xem ngay trên APK.
   - Giới hạn kích thước phản hồi ở mức `200 KB` (cắt kèm thông báo nếu vượt ngưỡng) để tránh tràn bộ nhớ JSON trên Android.
6. `GET /api/repos/:id/worktrees`, `POST /api/repos/:id/worktrees` (`{ branch, createNewBranch: boolean, baseRef?: string }`), `DELETE /api/repos/:id/worktrees/:name`:
   - Đặt các worktree song song tại `/home/thanh/repos/.worktrees/<repoName>__<slugBranch>` bằng `git worktree add` và `git worktree remove`.

### 4.3. Gắn Worktree với Phiên đa Agent và Chính sách an toàn

Khi chạy hai agent cùng lúc trên một dự án (ví dụ phiên 1 giao Codex viết backend ở `/home/thanh/repos/.worktrees/app__backend`, phiên 2 giao Gemini hoặc Claude làm giao diện ở `/home/thanh/repos/.worktrees/app__ui`), hai tiến trình không tranh chấp `.git/index.lock` và không ghi đè file đang sửa dở của nhau. Hàm `evaluatePolicy` trong `daemon/turbo-android-d.mjs` (dòng 329-348) vốn kiểm tra `isPathInsideCwd(targetPath, session.cwd)` nên tự động khoanh vùng quyền `Edit`/`Write` không cần hỏi vào đúng worktree của từng phiên; nếu agent ở worktree A cố sửa file sang worktree B, `evaluatePolicy` chuyển sang `decision: 'ask'`.

## 5. Nhập tiếng Việt có dấu vào ứng dụng khác

### 5.1. So sánh 3 phương án trên Android 16 (ZUXOS 1.5, có Root)

| Tiêu chí | Phương án 1: `TurboImeService` riêng trong APK (`InputMethodService`) | Phương án 2: Ghi Clipboard + gửi phím `KEYCODE_PASTE` (`279`) | Phương án 3: `AccessibilityService` (`ACTION_SET_TEXT`) |
|---|---|---|---|
| **Cơ chế hoạt động** | APK khai báo một `InputMethodService` không vẽ bàn phím ảo. Khi `type_text` có ký tự ngoài ASCII (hoặc ký tự đặc biệt), root lưu IME hiện tại, chuyển tạm sang `TurboImeService` bằng `ime set`, gửi chuỗi UTF-8 dạng Base64 để gọi `currentInputConnection.commitText(text, 1)`, rồi trả lại IME cũ ngay. | Đặt nội dung UTF-8 vào `ClipboardManager` qua broadcast tới APK, sau đó chạy `input keyevent 279` (`KEYCODE_PASTE`). | Bật một `AccessibilityService` trong APK, tìm node đang có `FOCUS_INPUT` rồi gọi `performAction(ACTION_SET_TEXT, bundle)`. |
| **Độ tương thích với app đích** | Cao: `InputConnection.commitText` là chuẩn nhập liệu gốc của Android, chạy được trên `EditText` gốc, Jetpack Compose, WebView Chrome/Brave, Flutter, Zalo, Telegram, Messenger và cả ô tìm kiếm hệ thống. | Thấp hơn: Một số ô nhập custom, terminal hoặc WebView không xử lý `KEYCODE_PASTE` từ shell; dán dễ dính định dạng hoặc mất khoảng trắng. | Kém ổn định trên WebView (`contenteditable`), Flutter, game/canvas và một số phiên bản Compose; `ACTION_SET_TEXT` ghi đè toàn bộ ô thay vì chèn tại con trỏ. |
| **Tác dụng phụ lên người dùng** | Bàn phím ảo đang mở sẽ ẩn đi khoảng `200 ms` trong lúc agent gõ (phù hợp vì agent đang tự thao tác màn hình), sau đó trả về đúng bàn phím cũ (Gboard / Laban Key). | **Làm mất nội dung clipboard hiện có** của người dùng; trên Android 13-16 liên tục hiện thông báo nổi *"Turbo Android đã dán từ bảng nhớ tạm"* ở mỗi ô nhập. | **Xung đột nặng với app ngân hàng/định danh:** Nhiều app ngân hàng Việt Nam và VNeID quét danh sách `enabled_accessibility_services` và từ chối cho người dùng đăng nhập kể cả khi không chạy agent. ZUI cũng hay tự tắt dịch vụ trợ năng chạy nền. |

### 5.2. Lựa chọn kiến trúc: Phương án 1 (`TurboImeService` chuyển mạch tức thời bằng Root)

Chọn **Phương án 1 (`TurboImeService` tích hợp thẳng trong APK `vn.trungthanh.turboandroid`)** vì 3 lý do thực tế trên chiếc máy tính bảng cá nhân này:
1. Không phải bật `AccessibilityService` thường trực nên không kích hoạt cơ chế chống dịch vụ trợ năng của các ứng dụng ngân hàng, ví điện tử và VNeID khi chủ máy sử dụng bình thường.
2. Không ghi đè clipboard của chủ máy và không gây nhiễu thông báo dán clipboard của Android 16.
3. Gõ chính xác mọi tổ hợp dấu tiếng Việt dựng sẵn NFC (`ệ`, `ử`, `ẫ`, `đ`), xuống dòng và các ký tự hay làm vỡ shell của `input text` (`&`, `'`, `"`, `;`, `$`, `%s`).

**Thiết kế chi tiết luồng `type_text` mới:**
1. Thêm `TurboImeService.kt` kế thừa `InputMethodService` (`onCreateInputView` trả về `View` rỗng cao `0dp` để không che màn hình) và khai báo trong `AndroidManifest.xml` với `android:permission="android.permission.BIND_INPUT_METHOD"`, kèm `<meta-data android:name="android.view.im" android:resource="@xml/method" />`.
2. `TurboImeService` đăng ký `BroadcastReceiver` cho action `vn.trungthanh.turboandroid.IME_COMMIT` (`RECEIVER_EXPORTED` từ API 33). Theo `docs/BRIEF_VIEC_1_2.md`, không truyền token: chỉ chấp nhận `getSentFromUid()` bằng `0` (root) hoặc `2000` (shell) trên API 34+, từ chối mọi broadcast trên API cũ hơn hoặc UID không xác định. Giải mã `b64` bằng Base64 `NO_WRAP` / UTF-8, gọi `currentInputConnection?.commitText(text, 1)`; `submit=true` gọi action của ô nhập hoặc `IME_ACTION_DONE`. Ghi kết quả hoặc lý do từ chối vào logcat tag `TurboIme`, không ghi nội dung văn bản.
3. Trong `daemon/android-tools.mjs` (`typeText`):
   - Kiểm tra vùng cấm và cờ ô mật khẩu trước khi nhập hoặc truy vấn IME; chuẩn hóa văn bản về NFC.
   - Chuỗi ASCII đơn giản (`^[a-zA-Z0-9 .,/_-]+$`) dùng `input text`; `submit=true` gửi thêm `KEYCODE_ENTER`.
   - Với mọi chuỗi tiếng Việt có dấu hoặc ký tự đặc biệt:
     a. Kiểm tra `ime list -a -s` có `vn.trungthanh.turboandroid/.TurboImeService`; nếu chưa cài thì giữ thông báo lỗi tiếng Việt cũ. Đọc IME hiện tại: `PREV=$(settings get secure default_input_method)`, ghi `PREV` vào `/data/local/tmp/turbo_prev_ime` (để phòng hờ mất điện giữa chừng).
     b. Bật và chọn IME: `ime enable vn.trungthanh.turboandroid/.TurboImeService && ime set vn.trungthanh.turboandroid/.TurboImeService`.
     c. Poll `dumpsys input_method` mỗi `60 ms` cho đến khi thấy dịch vụ đã được bind và có input connection, hoặc hết `600 ms`; gửi `am broadcast -p vn.trungthanh.turboandroid -a vn.trungthanh.turboandroid.IME_COMMIT --es b64 '<base64_utf8>'`, thêm `--ez submit true` nếu cần. Schema `type_text` có `submit: boolean`, mặc định `false`.
     d. Trong khối `finally` của `typeText`: luôn chạy `ime set "$PREV"` và xoá `/data/local/tmp/turbo_prev_ime`. Khi `scripts/start.sh` hoặc watchdog khởi động lại daemon, nếu thấy file `/data/local/tmp/turbo_prev_ime` còn sót lại thì tự khôi phục ngay bàn phím cũ cho chủ máy.

**Lưu ý tương thích cần PM kiểm tra trên máy (19/11/2026):** AOSP Android 16 chỉ cung cấp UID cho receiver khi broadcast bật `BroadcastOptions.setShareIdentityEnabled(true)`; lệnh `am broadcast` chuẩn không bật tùy chọn này. Vì brief yêu cầu giữ chính xác lệnh broadcast và kiểm tra UID, bản triển khai giữ nguyên cả hai và sẽ từ chối an toàn nếu UID trả về `-1`. Không thay bằng token, không tin UID trong extras. Cần xác nhận hành vi ZUXOS trước khi kết luận nhập tiếng Việt hoạt động trên tablet; nếu giống AOSP, giao thức gửi cần được sửa trong một thay đổi tiếp theo. Tham chiếu: [ActivityManagerShellCommand](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android16-release/services/core/java/com/android/server/am/ActivityManagerShellCommand.java), [BroadcastRecord](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android16-release/services/core/java/com/android/server/am/BroadcastRecord.java), [BroadcastQueueImpl](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android16-release/services/core/java/com/android/server/am/BroadcastQueueImpl.java).

## 6. Tự khởi động và sống sót dưới ZUI / ZUXOS 1.5

Trên ZUXOS 1.5, hệ thống quản lý pin của Lenovo thường đóng băng ứng dụng nền và chặn `BOOT_COMPLETED` thông thường (đã từng làm chết Termux widget trên máy này). Vì vậy, phần giữ sống phải tách đôi: **daemon sống ở tầng root KernelSU độc lập với Android ActivityManager**, còn **APK chỉ giữ Foreground Service trong lúc có phiên đang chạy**.

### 6.1. Tầng 1: Script khởi động cùng KernelSU (`service.d`, chờ chủ máy duyệt)

- Tuân thủ quy tắc an toàn đã chốt: các script cài đặt tự động (`scripts/install.sh`) và mọi agent **không tự ý ghi** vào `/data/adb/service.d/`.
- Kho mã cung cấp sẵn file mẫu `scripts/90-turbo-android.service.sh` để chủ máy tự kiểm tra nội dung và duyệt cài một lần bằng tay (`cp scripts/90-turbo-android.service.sh /data/adb/service.d/90-turbo-android.sh && chmod 755 /data/adb/service.d/90-turbo-android.sh`).
- Nội dung `90-turbo-android.service.sh` thực hiện đúng 4 việc tối giản, không đụng chạm tới Lune Bridge hay CrossControl:
  1. Đợi hệ thống khởi động xong (`until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done`) và đợi thư mục `/data/local/linux-debian/opt/turbo-android` xuất hiện (tối đa 60 giây).
  2. Kiểm tra bằng `mountpoint -q` (hoặc `[ -e /data/local/linux-debian/proc/1 ]`): chỉ mount `/proc` vào chroot nếu script khởi động Debian sẵn có của máy chưa mount, tuyệt đối không mount đè hay sửa mount namespace của các module khác.
  3. Cập nhật lại `/data/local/linux-debian/etc/turbo-android/android.env` để khớp `BOOTCLASSPATH` nếu vừa cập nhật OTA hệ thống.
  4. Gọi `/system/bin/sh /data/local/linux-debian/opt/turbo-android/scripts/watchdog.sh &`.

### 6.2. Tầng 2: Watchdog giám sát tiến trình daemon (`scripts/watchdog.sh`)

Thay cho lệnh `nohup ... node ... &` đơn lẻ trong `scripts/start.sh`:
- `watchdog.sh` là một vòng lặp `/system/bin/sh` gọn nhẹ chạy ở ngữ cảnh root của KernelSU (`PID` ghi tại `/var/lib/turbo-android/watchdog.pid`), đặt `/proc/$$/oom_score_adj` = `-500` cho chính watchdog và `-300` cho tiến trình `node` con (thấp hơn mọi app thông thường để Low Memory Killer không giết nhầm khi mở nhiều tab trình duyệt, nhưng không tranh mức `-900`/`-1000` của `system_server` Android).
- Trước mỗi lần chạy `node /opt/turbo-android/daemon/turbo-android-d.mjs`:
  - Nếu tồn tại `/data/local/tmp/turbo_prev_ime` thì chạy `ime set` khôi phục bàn phím cho máy.
  - Nếu `/var/log/turbo-android-d.log` lớn hơn `5242880` byte (`5 MB`) thì đổi tên sang `.log.1` (chỉ giữ tối đa 2 bản log để không đầy phân vùng `/data`).
- Chạy `node` ở chế độ đồng bộ bên trong vòng lặp (`wait`). Khi `node` thoát:
  - Nếu có file cờ dừng chủ động `/var/lib/turbo-android/stop.flag` (do `scripts/stop.sh` tạo ra trước khi gửi `SIGTERM`), xoá cờ và thoát vòng lặp êm ái.
  - Nếu thoát bất ngờ (crash / OOM): tính thời gian sống của lần chạy vừa rồi; nếu sống trên 60 giây thì đặt lại thời gian nghỉ `backoff = 2` giây, nếu sập liên tiếp dưới 60 giây thì tăng `backoff` theo dãy `2s -> 5s -> 15s -> 60s`. Nếu sập quá 10 lần liên tiếp trong vòng 3 phút thì ghi lỗi vào log và dừng hẳn để không làm nóng máy hay hao pin ngầm.

### 6.3. Tầng 3: Foreground Service + Nút `STOP` nổi trên APK (`AgentRunService.kt`)

APK không cần chạy ngầm khi mọi phiên đang `idle`. Vòng đời dịch vụ `AgentRunService` gắn chặt với trạng thái làm việc thực tế:
1. **Quyền bổ sung trong `AndroidManifest.xml`:**
   - `FOREGROUND_SERVICE` và `FOREGROUND_SERVICE_SPECIAL_USE` (bắt buộc cho `targetSdk = 36` trên Android 16 cho tác vụ điều khiển thiết bị cục bộ do người dùng kích hoạt).
   - `POST_NOTIFICATIONS` (hiện thông báo tiến độ và thông báo khẩn khi cần duyệt lệnh).
   - `SYSTEM_ALERT_WINDOW` (vẽ nút `STOP` nổi đè lên ứng dụng khác).
   - `WAKE_LOCK` (giữ `PARTIAL_WAKE_LOCK` có thời hạn tối đa 15 phút mỗi lượt chỉ trong lúc `state == "running"` để CPU không ngủ đông tiến trình trong chroot khi màn hình máy tính bảng tự tắt).
2. **Hoạt động khi `state == "running"` hoặc còn `pendingApprovals`:**
   - `AgentRunService` duy trì kết nối `SseSessionStream` ngay cả khi `MainActivity` bị đẩy xuống nền hoặc bị huỷ giao diện.
   - Hiển thị thông báo thường trực trên thanh trạng thái ghi bước công cụ mới nhất (ví dụ: *"Đang chạy: Đọc cây giao diện màn hình"*) kèm nút hành động trực tiếp **`Dừng ngay`** (`PendingIntent` gọi thẳng `DaemonApi.stopSession`).
   - Khi có sự kiện `approval_request` mà `MainActivity` không nằm trên cùng: phát thông báo ưu tiên cao (`IMPORTANCE_HIGH` heads-up) kèm tóm tắt tiếng Việt; chạm vào thông báo mở thẳng `MainActivity` vào `ApprovalBottomSheet`.
   - Vẽ một viên thuốc nhỏ **`DỪNG`** màu đỏ (`WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY`, bắt buộc gắn cờ `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL` để **không chiếm tiêu điểm bàn phím** và không làm hỏng `uiautomator dump` của ứng dụng bên dưới), cho phép kéo dọc mép màn hình. Bấm vào viên thuốc này cắt lượt chạy tức thì dù đang ở YouTube, Chrome hay Cài đặt.
3. **Tự tắt khi xong việc:** Ngay khi tất cả phiên chuyển về `idle`/`error` và `pendingApprovals` rỗng, `AgentRunService` gỡ nút overlay, nhả `WakeLock` và gọi `stopForeground(STOP_FOREGROUND_REMOVE)` + `stopSelf()`.
4. **Cài đặt ZUXOS một lần cho chủ máy:** Trong `SettingsScreen`, thêm thẻ kiểm tra 3 trạng thái (`Settings.canDrawOverlays`, `PowerManager.isIgnoringBatteryOptimizations`, `NotificationManager.areNotificationsEnabled`) kèm nút mở thẳng màn hình cấp quyền tương ứng của ZUXOS (Pin -> Không hạn chế cho `Turbo Android`).

## 7. Mô hình bảo mật cho quyền Root

### 7.1. Phân tách Token xác thực (khắc phục lỗ hổng tự duyệt lệnh)

Thay thế cơ chế một token duy nhất hiện tại bằng 2 loại token tách biệt quyền hạn trong `daemon/turbo-android-d.mjs`:
1. **`appToken` (Token quản trị cho APK):** Lưu tại `/etc/turbo-android/token` (`mode 600`, `root:root` trong chroot; user `thanh` hoàn toàn không đọc được) và được `scripts/install.sh` chép sang `/data/data/vn.trungthanh.turboandroid/files/token` (`mode 600`, UID của APK). Chỉ `appToken` mới được phép gọi `/api/sessions/*`, `/api/approvals/*`, `/api/repos/*`, `/api/registry/*`, `/api/audit/*` và `/api/screen.png`.
2. **`mcpToken` (Token phạm vi hẹp cho tiến trình MCP):** Sinh ngẫu nhiên trong RAM mỗi khi daemon khởi động (hoặc theo từng `session.id`), truyền qua biến môi trường `TURBO_MCP_TOKEN` cho tiến trình con. `mcpToken` **chỉ** được phép gọi duy nhất endpoint `POST /internal/tool` kèm `X-Turbo-Session`. Nếu một tiến trình bên trong user `thanh` dùng `mcpToken` gọi vào `POST /api/approvals/:id` để tự bấm `"allow"`, daemon trả về `403 Forbidden` và ghi cảnh báo vào nhật ký bảo mật.

### 7.2. Chính sách phân quyền mở rộng từ `evaluatePolicy`

Giữ mức mặc định **"Dễ" (`easy`)** như quyết định của chủ máy tại `KE_HOACH.md` mục 7.4, và bổ sung tuỳ chọn **"Chặt" (`strict`)** trong cài đặt:
- **Sửa lỗi vượt thư mục qua symlink trong `isPathInsideCwd` (`turbo-android-d.mjs` dòng 155):** Trước khi so sánh tiền tố đường dẫn `session.cwd`, giải phân giải đường dẫn thực bằng `fsSync.realpathSync` cho phần thư mục cha gần nhất đã tồn tại. Ngăn kịch bản agent tạo symlink `ln -s /home/thanh/.ssh ./ssh_link` trong repo rồi dùng công cụ `Write`/`Edit` ghi khoá vào ngoài phạm vi dự án mà không bị hỏi.
- **Chuẩn hoá kiểm tra lệnh shell:** Trong `isHardDeniedCommand` và `isReadOnlyBashCommand`, bóc tách các lớp bọc `sh -c`, `bash -c`, `env ...` trước khi đối chiếu mẫu lệnh.
- **Bổ sung nhóm hành động bắt buộc hỏi (`decision: 'ask'`):**
  - Rủi ro cao (`risk: 'high'`): `root_shell`, `settings_put`, `chroot_bash` có chứa `sudo`/`su`/`rm -rf`, mọi thao tác cài/gỡ/xoá dữ liệu ứng dụng (`pm install`, `pm uninstall`, `pm clear`).
  - Rủi ro trung bình (`risk: 'medium'`): phím cứng `POWER`; lệnh `Edit`/`Write` ngoài `session.cwd`; lệnh `Bash`/`chroot_bash` không nằm trong `READ_ONLY_BASH_PREFIXES` (bao gồm `git push`, `curl -X POST`, xoá file); và cú chạm `tap(x, y)` rơi vào bounding box của phần tử giao diện trong lần đọc `ui_tree` gần nhất có nhãn hành động không thể hoàn tác (`Xoá`, `Delete`, `Gỡ cài đặt`, `Uninstall`, `Gửi`, `Send`, `Thanh toán`, `Đặt hàng`, `Chuyển tiền`).

### 7.3. Vùng cấm động (`daemon/deny-zones.mjs`)

Ngoài danh sách cấm tĩnh trong `HARD_DENY_COMMAND_SUBSTRINGS` và `HARD_DENY_PACKAGE_SUBSTRINGS` (`daemon/android-tools.mjs` dòng 11-36), daemon kiểm tra trạng thái thực tế của màn hình ngay trước khi thực thi `ui_tree`, `screenshot`, `tap`, `swipe`, `type_text`, `key` và `GET /api/screen.png`:

1. **Vùng cấm theo ứng dụng đang hiển thị trên cùng (`Foreground Package Deny Zone`):**
   - Gọi `getCurrentPackageFast()` (`dumpsys window`). Mở rộng danh sách mẫu package cấm:
     - Ngân hàng & ví điện tử: `bank`, `vcb`, `vietcombank`, `techcombank`, `mbbank`, `bidv`, `vietinbank`, `acb`, `vpbank`, `tpbank`, `sacombank`, `agribank`, `vib`, `shinhan`, `cake`, `timo`, `momo`, `zalopay`, `vnpay`, `shopeepay`, `paypal`, `binance`, `metamask`, `trustwallet`.
     - Định danh, xác thực 2 lớp, mật khẩu & quản trị Root: `vn.gov.eid` (VNeID), `me.weishu.kernelsu` (KernelSU Manager), `authenticator`, `authy`, `bitwarden`, `1password`, `keepass`, và hộp thoại xác thực sinh trắc học/mật khẩu khoá máy của hệ thống (`ConfirmDeviceCredentialActivity`, `BiometricPrompt`).
   - Nếu ứng dụng trên cùng khớp danh sách: từ chối ngay mọi lệnh đọc màn hình (`ui_tree`, `screenshot`, `/api/screen.png`) và mọi lệnh bơm thao tác (`tap`, `swipe`, `type_text`, `key`), trả về thông báo rõ cho agent biết đang ở màn hình vùng cấm để chờ người dùng tự xử lý.

2. **Vùng cấm ô mật khẩu (`Password Field Deny Zone`):**
   - Trong `parseUiTreeXml` (`daemon/android-tools.mjs` dòng 325): kiểm tra thuộc tính XML `attrs.password === 'true'`. Nếu đúng:
     - Thay toàn bộ `attrs.text` bằng chuỗi cố định `"[Ô MẬT KHẨU]"` (không lộ độ dài hay ký tự đang hiện) và gắn nhãn `password` vào dòng kết quả.
     - Lưu danh sách toạ độ `bounds` của các ô `password="true"` và cờ `hasFocusedPassword = (attrs.focused === 'true')` vào bộ nhớ tạm của màn hình hiện tại.
   - Trong `typeText`: kiểm tra nhanh hoặc đối chiếu trạng thái vừa đọc; nếu phần tử đang nhận con trỏ có `password="true"`, chặn cứng không cho agent gõ mật khẩu thay người dùng.
   - Trong `screenshot` và `captureScreenPng`: nếu màn hình hiện tại có ô `password="true"` đang hiển thị, truyền danh sách toạ độ `[x1, y1, x2, y2]` sang `daemon/screen.py` để tô hộp đen che kín vùng ô mật khẩu trước khi thu nhỏ ảnh PNG gửi cho model hoặc APK.

3. **Vùng cấm hạ tầng hệ thống (`Host & KernelSU Deny Zone`):**
   - Giữ nguyên và khoá cứng ở cả `evaluatePolicy` lẫn `rootShell`: `/data/adb` (module KernelSU, `service.d`, khoá ký), `lune` (Lune Bridge), `crosscontrol` và `xiaoxin-uinput`, `setenforce`, `reboot`, `fastboot`, `dd if=`, `/dev/block`, cùng chính `/etc/turbo-android` và `/var/log/turbo-android/audit.jsonl`.

### 7.4. Nhật ký kiểm toán chuỗi băm (`daemon/audit-log.mjs`, kiểu `turbo-desktop`)

- Đường dẫn lưu trữ: `/var/log/turbo-android/audit.jsonl`, quyền `0600`, chủ sở hữu `root:root` (nằm ngoài tầm đọc/ghi của user `thanh` và mọi CLI).
- Mỗi bản ghi là một dòng JSON chuẩn hoá (sắp xếp khoá theo thứ tự bảng chữ cái trước khi băm), nối móc xích SHA-256 từ bản ghi liền trước:

```json
{
  "seq": 1,
  "ts": "2026-11-19T15:00:00.120Z",
  "event": "approval_resolved",
  "session": "f47ac10b-...",
  "agent": "claude",
  "actor": "user",
  "tool": "mcp__android__root_shell",
  "args": { "command": "getprop ro.product.model" },
  "decision": "allow",
  "approvalId": "appr_8a12f90011bc",
  "prevHash": "0000000000000000000000000000000000000000000000000000000000000000",
  "hash": "sha256(seq + '\\n' + ts + '\\n' + canonicalPayload + '\\n' + prevHash)"
}
```

- Các sự kiện bắt buộc ghi vào `audit.jsonl`: `daemon_start`, `auth_failed`, `policy_deny`, `deny_zone_blocked`, `approval_request`, `approval_resolved`, `high_risk_tool_result` (`root_shell`, `settings_put`, `Bash`/`chroot_bash` được duyệt). Các trường nhạy cảm (nếu vô tình xuất hiện trong tham số) được cắt tối đa `500` ký tự.
- Chống cắt cụt đuôi (truncation detection): Mỗi khi APK mở màn hình Cài đặt hoặc gọi `GET /api/audit/verify`, daemon kiểm tra toàn bộ chuỗi từ `seq = 1` đến `head` và trả về `{ valid, count, headSeq, headHash, brokenAtSeq }`. APK lưu `{ headSeq, headHash }` mới nhất vào `SharedPreferences`; nếu lần kiểm tra sau thấy `headSeq` nhỏ hơn mốc cũ hoặc băm tại mốc cũ thay đổi, APK báo động đỏ ngay trên giao diện.

## 8. Các màn hình mở rộng trên APK và thứ tự ưu tiên

Phát triển tiếp trên nền màu tối `ObsidianBg` (`#0B0C0E`), điểm nhấn `ClaudeAmber` (`#E57C48`), thẻ bo góc `14.dp` (`DesignSystem.kt`) và điều hướng `currentScreen` trong `MainActivity.kt`, không kéo thêm thư viện điều hướng nặng:

| Ưu tiên | Màn hình / Thành phần | Tệp Kotlin sửa hoặc thêm mới | Chức năng cụ thể |
|---|---|---|---|
| **P0** | **Bộ chọn Agent & Model (`AgentModelBar` + `AgentPickerSheet`)** | Sửa `Screens.kt` (`ChatTopBar`, `AgentPickerDialog`, `SessionSidebar`, `AssistantBubble`), `DaemonClient.kt`, `MainActivity.kt` | Bỏ khoá `isClaude` ở dòng 1356 của `Screens.kt`. Trên `ChatTopBar`, tách chip thành 2 phần: tên Agent đang dùng (`Claude Code`, `Codex`, `Gemini CLI`, `OpenCode`, chỉ bật những CLI có `available == true` từ `/api/health`) và chip Model đi kèm (`sonnet`, `opus`, `gpt-5-codex`, `gemini-2.5-pro`...). Cho phép chọn Agent + Model + thư mục `cwd` khi bấm `Phiên mới`, hoặc đổi Agent/Model ngay giữa phiên (`PATCH /api/sessions/:id`). Gắn nhãn tên Agent thực tế lên từng `AssistantBubble` thay vì ghi cứng `"Claude Code"` ở dòng 766. |
| **P0** | **Nút `STOP` nổi toàn hệ thống & Thông báo duyệt lệnh nền** | Thêm `AgentRunService.kt`, cập nhật `AndroidManifest.xml` và `MainActivity.kt` | Giữ luồng SSE sống khi mở app khác, hiện nút `DỪNG` nhỏ màu đỏ (`TYPE_APPLICATION_OVERLAY`, không chiếm focus) nằm trên mép màn hình máy tính bảng và bắn thông báo heads-up khi có `approval_request` lúc `Turbo Android` đang ở nền. |
| **P1** | **Trình duyệt Repo, Git Status/Diff & Worktree (`RepoScreen`)** | Thêm `RepoScreen.kt`, mở rộng `DaemonClient.kt` và `SessionSidebar` trong `Screens.kt` | Nút chọn dự án nằm ngay trên nút `Phiên mới` ở `SessionSidebar`. Bố cục 2 cột trên màn rộng của TB375FC: cột trái liệt kê repo trong `/home/thanh/repos` kèm nút `Clone Git`, `Mở thư mục`, `Tạo Worktree`; cột phải hiển thị nhánh hiện tại, danh sách file thay đổi (`staged`, `modified`, `untracked`) và khung xem `git diff` phông chữ monospace tô nền xanh/đỏ theo dòng, kèm nút **`Mở phiên tại đây`**. |
| **P1** | **Cài đặt mở rộng & Kiểm tra Nhật ký Chuỗi băm (`SettingsScreen` v2)** | Sửa `SettingsScreen` trong `Screens.kt` (dòng 1706-2117) | Giữ 3 thẻ hiện có, nâng thẻ `MỨC ĐỘ PHÊ DUYỆT` thành nút gạt chọn giữa `Dễ` và `Chặt`; thêm thẻ thứ 4 **`QUYỀN HỆ THỐNG & ZUXOS`** (trạng thái và nút mở cấp quyền Vẽ trên ứng dụng khác, Bỏ tối ưu pin, Thông báo, trạng thái `TurboImeService` và `service.d`); thêm thẻ thứ 5 **`NHẬT KÝ BẢO MẬT (HASH-CHAIN)`** hiện số bản ghi, trạng thái toàn vẹn chuỗi băm và 20 lệnh nhạy cảm gần nhất. |
| **P2** | **Quản lý Skills, Plugins & MCP (`RegistryScreen`)** | Thêm `RegistryScreen.kt`, nối từ `SessionSidebar` | Chia 3 tab ngang: `Skills`, `MCP Servers`, `Plugins`. Mỗi thẻ hiện tên, mô tả ngắn đọc từ `SKILL.md` / `plugin.json`, công tắc bật/tắt, huy hiệu trạng thái đồng bộ của 4 CLI (`Claude`, `Codex`, `Gemini`, `OpenCode`), cảnh báo xung đột nếu trùng file tự tạo kèm nút `Sao lưu & Gộp`, công tắc bật cầu nối trình duyệt `turbo-browser` (hiện trạng thái cổng CDP `9222`), và hộp thoại cài thêm skill/plugin từ đường dẫn hoặc URL Git. |

## 9. Danh sách công việc theo thứ tự cho 3 đêm tiếp theo

Mỗi công việc dưới đây được cắt gọn cho **một lượt chạy của một agent** (tách rõ phần backend Node/shell và phần giao diện Kotlin/APK), có bài kiểm thử tự động hoặc phép đo xác định trên máy để chứng minh hoàn thành trước khi sang việc kế tiếp.

### Đêm 1: Khoá chặt bảo mật Root, gõ tiếng Việt `TurboImeService` và hoàn tất 4 Agent Adapters

1. **Việc 1.1 (Backend): Tách `appToken`/`mcpToken`, gắn `TURBO_SESSION_ID`, thêm `deny-zones.mjs` và `audit-log.mjs`**
   - Sửa `daemon/turbo-android-d.mjs`, `daemon/android-tools.mjs`, `daemon/screen.py`, `mcp/android-mcp.mjs` và `scripts/install.sh`: tách token quản trị (`0600 root:root`) khỏi `TURBO_MCP_TOKEN` chỉ gọi được `/internal/tool`; truyền `X-Turbo-Session` thay cho `findActiveSession()`; sửa `isPathInsideCwd` dùng `realpathSync`; chặn chụp/đọc/chạm/gõ khi foreground là app ngân hàng/VNeID/KernelSU hoặc ô `password="true"` (che đen hộp mật khẩu trên ảnh chụp); ghi và kiểm chứng chuỗi băm `/var/log/turbo-android/audit.jsonl` qua `GET /api/audit/verify`.
   - Kiểm thử chứng minh: Chạy `node --test test/security-audit.test.mjs` kiểm chứng đủ 4 điều kiện: (1) dùng `mcpToken` gọi `POST /api/approvals/:id` bị trả `403`; (2) symlink trỏ ra ngoài `cwd` bị `evaluatePolicy('Write', ...)` trả về `'ask'`; (3) XML có `password="true"` bị che chữ trong `parseUiTreeXml` và bị từ chối trong `type_text`; (4) sửa 1 ký tự ở dòng giữa của `audit.jsonl` làm `verifyAuditChain()` trả `{ valid: false, brokenAtSeq }`.

2. **Việc 1.2 (APK + Backend): Dịch vụ `TurboImeService` nhập tiếng Việt có dấu sang ứng dụng khác**
   - Cập nhật 19/11/2026 theo `docs/BRIEF_VIEC_1_2.md`: đã triển khai service, schema `submit`, NFC/Base64, khôi phục IME và test runner giả lập; bảo toàn kiểm tra vùng cấm/ô mật khẩu. Xem lưu ý tương thích UID ở mục 5.2. Bộ test `node --test test/backend.test.mjs test/security.test.mjs test/type-text-unicode.test.mjs`: 28 pass, 1 skip do quyền symlink Windows. `TurboImeService.kt` biên dịch độc lập thành công bằng Kotlin 2.2.20 / Android API 36; `assembleDebug --offline` chưa xác minh vì sandbox từ chối ghi lock của Gradle cache. Chưa cài APK hoặc chạy lệnh trên thiết bị.
   - Thêm `TurboImeService.kt` + `res/xml/method.xml` + khai báo trong `AndroidManifest.xml`; cập nhật `typeText` trong `daemon/android-tools.mjs` chuyển IME tạm thời bằng `ime set`, bắn broadcast Base64 UTF-8 và khôi phục IME cũ trong `finally` (kèm khôi phục dự phòng từ `/data/local/tmp/turbo_prev_ime`).
   - Kiểm thử chứng minh: `node --test test/type-text-unicode.test.mjs` kiểm chứng luồng Base64 và luôn trả lại IME cũ kể cả khi lệnh giữa chừng ném lỗi; biên dịch `./gradlew assembleDebug`, cài lên TB375FC, ra lệnh cho Claude mở Cài đặt -> bấm ô tìm kiếm -> gọi `type_text` với chuỗi `"Mạng và kết nối không dây"`, sau đó đọc lại `ui_tree` xác nhận đúng chuỗi tiếng Việt có dấu nằm trong `EditText` và bàn phím mặc định của chủ máy được trả lại nguyên vẹn.

3. **Việc 1.3 (Thiết bị + Backend): Khảo sát cờ `--help` thật trên máy, tách `AgentAdapter` và viết `CodexAdapter`**
   - Kiểm tra trực tiếp trên chroot Debian của TB375FC đầu ra `--help` / schema của các CLI đã cài (hoặc cài thêm CLI còn thiếu theo `NGHIEN_CUU.md` mục 5); tách logic Claude từ `turbo-android-d.mjs` sang `daemon/adapters/claude.mjs` (nâng cấp `vendorSessionIds`, thêm giới hạn giữ tối đa 500 sự kiện gần nhất trong RAM mỗi phiên còn lịch sử đầy đủ đọc từ đĩa khi cần); viết `daemon/adapters/codex.mjs` (`app-server` JSON-RPC + fallback `exec --json`).
   - Kiểm thử chứng minh: Toàn bộ test cũ của Claude vẫn xanh; chạy `node --test test/adapters-claude-codex.test.mjs` nạp luồng mẫu của `claude` và `codex` (gồm cả khôi phục phiên, yêu cầu duyệt lệnh shell, và bấm `STOP`), xác nhận chuỗi sự kiện phát ra trên SSE giống hệt khuôn dạng chuẩn của `SPEC_DEMO.md`.

4. **Việc 1.4 (Backend): Viết `GeminiAdapter`, `OpenCodeAdapter` và công cụ `chroot_bash` có duyệt quyền**
   - Thêm công cụ `chroot_bash` (chạy dưới user `thanh`, đi qua `evaluatePolicy`) vào `android-tools.mjs`; viết `daemon/adapters/gemini.mjs` (`stream-json` + `--resume` + `--approval-mode auto_edit`) và `daemon/adapters/opencode.mjs` (`opencode serve` cổng `4096` + SSE `/event` + trả lời permission + tự tắt sau 15 phút nghỉ); mở rộng `GET /api/health` trả danh sách `models` cho từng agent và thêm `PATCH /api/sessions/:id` đổi `agent`/`model` kèm tóm tắt chuyển giao ngữ cảnh.
   - Kiểm thử chứng minh: Chạy `node --test test/adapters-gemini-opencode.test.mjs` với luồng JSONL giả lập của Gemini và HTTP/SSE server giả lập của OpenCode: kiểm chứng gửi tin nhắn, nhận delta, chặn lệnh ghi qua `ApprovalBottomSheet`, chuyển tiếp ngữ cảnh khi đổi agent giữa phiên và tự tắt `opencode serve` khi hết hạn nghỉ.

### Đêm 2: Giao diện chuyển đổi Agent/Model, Nút `STOP` nổi toàn cục và Quản lý Repo/Worktree

5. **Việc 2.1 (APK Giao diện): Nâng cấp bộ chọn Agent & Model trong `Screens.kt`, `DaemonClient.kt`, `MainActivity.kt`**
   - Gỡ khoá `isClaude` trong `AgentPickerDialog`; thêm thanh chọn Agent + Model khi tạo phiên mới và ngay trên `ChatTopBar`; hiển thị đúng tên Agent và Model trên bong bóng trả lời (`AssistantBubble`), danh sách phiên (`SessionSidebar`) và dòng tổng kết token (`TurnResultRow`).
   - Kiểm thử chứng minh: `./gradlew assembleDebug` thành công không cảnh báo lỗi kiểu; cài lên TB375FC, tạo 1 phiên chạy Claude Code hỏi ứng dụng hiện tại, sau đó đổi sang Gemini CLI (hoặc Codex/OpenCode đã đăng nhập trên máy) ngay trong cùng phiên và hỏi tiếp câu thứ hai, xác nhận agent thứ hai nắm được kết quả câu đầu và hiển thị đúng bước công cụ trên màn hình.

6. **Việc 2.2 (APK Hệ thống): `AgentRunService.kt` giữ sống khi tắt màn, nút `STOP` overlay và thông báo duyệt lệnh**
   - Viết `AgentRunService.kt` (`specialUse` foreground service + `PARTIAL_WAKE_LOCK` có trần thời gian), cửa sổ nút `DỪNG` nổi (`TYPE_APPLICATION_OVERLAY`, `FLAG_NOT_FOCUSABLE`), thông báo heads-up khi có `approval_request` ở nền, và thẻ cấp quyền hệ thống trong `SettingsScreen`.
   - Kiểm thử chứng minh: Bắt đầu lượt chạy *"Mở Cài đặt, đợi 5 giây, rồi chạy root_shell getprop ro.build.version.release"* trên TB375FC: khi máy tự chuyển sang màn hình Cài đặt, xác nhận viên thuốc đỏ `DỪNG` vẫn nổi trên Cài đặt (không làm mất focus hay lỗi `uiautomator dump`), thông báo duyệt lệnh `root_shell` bật lên đỉnh màn hình; thử lượt thứ hai bấm thẳng viên thuốc `DỪNG` nổi khi agent đang chạy và xác nhận phiên về `idle` trong vòng dưới 2 giây.

7. **Việc 2.3 (Backend): Mô-đun `daemon/git-repos.mjs` quản lý Repo, `git status`, `git diff` và Worktree**
   - Cài đặt các endpoint `/api/repos`, `/api/repos/open`, `/api/repos/clone`, `/api/repos/:id/git/status`, `/api/repos/:id/git/diff`, `/api/repos/:id/worktrees` chạy dưới user `thanh` với `GIT_TERMINAL_PROMPT=0` và giới hạn kích thước diff `200 KB`.
   - Kiểm thử chứng minh: Chạy `node --test test/git-repos.test.mjs` tạo một kho Git tạm thời có 2 commit, sửa 1 file, thêm 1 file mới, tạo 1 worktree phụ: xác nhận API trả đúng nhánh, danh sách file thay đổi, nội dung unified diff và xác nhận `evaluatePolicy('Edit', ...)` cho phép sửa trong worktree được chọn nhưng hỏi quyền nếu chọc sang worktree gốc.

8. **Việc 2.4 (APK Giao diện): Màn hình `RepoScreen.kt` hai cột và gắn thư mục dự án vào Phiên**
   - Viết `RepoScreen.kt` (danh sách repo, hộp thoại Clone/Mở thư mục, tạo/xoá worktree, danh sách file `git status` và khung xem `git diff` tô màu dòng thêm/xoá), nối nút chọn dự án vào `SessionSidebar` và `ChatTopBar`.
   - Kiểm thử chứng minh: `./gradlew assembleDebug` thành công; trên TB375FC, mở một repo thật trong `/home/thanh`, tạo một worktree mới ngay từ giao diện APK, bấm `Mở phiên tại đây`, bảo agent sửa 1 dòng trong `README.md`, rồi mở lại `RepoScreen` xác nhận dòng diff màu xanh hiện đúng trên máy tính bảng.

### Đêm 3: Kho chung `~/.turbo-android`, Cầu nối trình duyệt CDP và Vận hành bền vững thay CloudCLI

9. **Việc 3.1 (Backend): Mô-đun `daemon/registry-sync.mjs` đồng bộ Skills, Plugins và MCP cho 4 CLI**
   - Cài đặt quản lý `/home/thanh/.turbo-android/{registry.json,skills,plugins,mcp.json,AGENTS.md}`, cơ chế tạo symlink và cập nhật khối cấu hình nguyên tử cho Claude, Codex, Gemini, OpenCode, phát hiện xung đột không ghi đè file người dùng tự tạo, và mở các endpoint `/api/registry/*`.
   - Kiểm thử chứng minh: Chạy `node --test test/registry-sync.test.mjs` trên thư mục `HOME` giả lập có sẵn 1 skill tự tạo tay và 1 file `~/.codex/config.toml` có dữ liệu riêng: chứng minh bật skill mới tạo đúng 4 symlink, tắt skill chỉ gỡ symlink quản lý, file tự tạo tay còn nguyên kèm cờ `conflict: "unmanaged_exists"`, và dữ liệu ngoài khối đánh dấu trong `config.toml` không đổi một byte nào.

10. **Việc 3.2 (Backend): Cầu nối CDP `daemon/cdp-bridge.mjs` nối Chrome/Brave Android với `turbo-browser-mcp`**
    - Đọc `/proc/1/net/unix` tìm abstract socket `@chrome_devtools_remote` (hoặc socket DevTools theo PID của Brave/Chrome Android khi trình duyệt đang mở), mở cổng cầu nối cục bộ `127.0.0.1:9222` bên trong chroot chuyển tiếp luồng byte sang socket đó, và khai báo sẵn mục `turbo-browser` trong `~/.turbo-android/mcp.json`.
    - Kiểm thử chứng minh: Mở trình duyệt Brave hoặc Chrome trên TB375FC, gọi `GET http://127.0.0.1:9222/json/version` từ bên trong chroot xác nhận trả về JSON chứa `Browser` và `webSocketDebuggerUrl`; chạy 1 phiên agent dùng công cụ của `turbo-browser-mcp` đọc nội dung trang web đang mở mà không cần chụp ảnh màn hình.

11. **Việc 3.3 (APK Giao diện): Màn hình `RegistryScreen.kt` và thẻ kiểm tra Nhật ký Chuỗi băm trong `SettingsScreen`**
    - Viết `RegistryScreen.kt` (3 tab `Skills`, `MCP Servers`, `Plugins`, công tắc bật/tắt, huy hiệu đồng bộ 4 CLI, trạng thái cầu CDP trình duyệt) và thêm thẻ `NHẬT KÝ BẢO MẬT (HASH-CHAIN)` vào `SettingsScreen`.
    - Kiểm thử chứng minh: `./gradlew assembleDebug` thành công; trên TB375FC, gạt tắt rồi bật lại 1 skill trong `RegistryScreen` và kiểm tra symlink thực tế trong `/home/thanh/.claude/skills/`; vào `SettingsScreen` bấm `Kiểm tra chuỗi băm` xác nhận hiển thị trạng thái hợp lệ cùng danh sách các lần duyệt lệnh trước đó.

12. **Việc 3.4 (Hệ thống & Vận hành): `scripts/watchdog.sh`, mẫu `scripts/90-turbo-android.service.sh` và kịch bản ngắt CloudCLI**
    - Nâng cấp `scripts/start.sh` và `scripts/stop.sh` chạy qua `watchdog.sh` (`oom_score_adj -300`, xoay vòng log ở mốc `5 MB`, khôi phục IME treo, backoff khi sập); hoàn thiện file mẫu `scripts/90-turbo-android.service.sh` để trình chủ máy duyệt trước khi chép vào `/data/adb/service.d/`; viết `scripts/disable-cloudcli.sh` (chỉ chạy khi chủ máy ra lệnh sau khi nghiệm thu xong) để dừng dịch vụ CloudCLI ở cổng `3001`.
    - Kiểm thử chứng minh: Chạy `scripts/start.sh` trên TB375FC, dùng `kill -9` giết trực tiếp tiến trình `node` của daemon trong chroot, đợi 3 giây rồi gọi `GET /api/health` xác nhận `watchdog.sh` đã tự dựng lại daemon và toàn bộ phiên cũ còn nguyên; sau đó chạy `scripts/stop.sh` xác nhận cả `watchdog.sh` lẫn `node` dừng sạch, không tự bật lại ngoài ý muốn.
