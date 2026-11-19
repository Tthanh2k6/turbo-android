# Báo cáo Rà soát Lỗi Ứng dụng Android (`app/`) — 19/11/2026

Tài liệu này ghi lại toàn bộ các lỗi và điểm rủi ro tìm thấy khi rà soát mã nguồn Kotlin trong `app/src/main/java/vn/trungthanh/turboandroid/`, phân loại theo các nhóm yêu cầu trong `docs/BRIEF_FIX_19-11_APP.md`.

---

## 1. Mất trạng thái khi xoay màn hình / chuyển tab & Dồn ứ tab `bash` trong Terminal

### 1.1. Tự động spawn thêm tab `bash` khi `GET /api/terminals` lỗi hoặc khi quay lại tab Terminal
- **Vị trí cũ**: `TerminalScreen.kt:103-106`, `TerminalScreen.kt:261-279`
- **Hiện tượng**:
  1. Danh sách `terminals` và map `streams` được giữ trong `remember` cục bộ của `TerminalScreen`. Mỗi lần người dùng chuyển sang tab khác (Chat, Tệp, Git) rồi quay lại Terminal hoặc xoay màn hình, state cục bộ bị xoá và tạo lại.
  2. Trong `LaunchedEffect(daemonUrl, daemonToken)`, code lấy `val existing = res.getOrNull().orEmpty()` rồi gọi `spawnNewTerminal(projectRoot)` bất cứ khi nào `existing.isEmpty()` — kể cả khi `res.isFailure` (timeout hoặc daemon đang khởi động lại).
  3. Khi chọn dự án trong `ProjectQuickSwitchDialog` hoặc `FolderPickerDialog`, app gọi thẳng `spawnNewTerminal(path)` mà không kiểm tra xem đã có tab nào đang mở ở cùng `cwd` hay chưa.
- **Cách tái hiện**: Mở tab Terminal, chuyển qua lại giữa tab Chat và Terminal khi kết nối mạng chập chờn hoặc chuyển dự án qua lại nhiều lần -> các tab `bash` mới tự động sinh thêm liên tục.
- **Trạng thái**: **Đã sửa** (`TerminalScreen.kt`, `DaemonClient.kt`).
  - Hoist toàn bộ danh sách phiên, `activeTerminalId`, luồng SSE và bộ đệm lịch sử base64 lên `TerminalSessionStore`.
  - Chỉ auto-spawn 1 terminal khi `GET /api/terminals` trả về `Result.isSuccess` và danh sách terminal đang chạy thực sự rỗng. Khi `res.isFailure`, hiển thị thẻ báo lỗi kèm nút **"Thử lại"**.
  - Hàm `focusOrSpawnForCwd` đối chiếu với danh sách local và `GET /api/terminals` để chuyển vào tab đang chạy cùng `cwd` thay vì tạo tab trùng; chỉ tạo tab mới khi người dùng chủ động bấm nút **`+ Mới`** (`forceNew = true`) hoặc chọn một `cwd` chưa có terminal nào đang chạy.

### 1.2. Không lọc các terminal có `state == "exited"` và nhãn tab trùng tên `bash`
- **Vị trí cũ**: `DaemonClient.kt:3369-3406`, `TerminalScreen.kt:671-728`
- **Hiện tượng**: `parseTerminalObject` chỉ kiểm tra cờ boolean `exited`/`closed`/`alive` mà bỏ qua trường chuỗi `state: "exited"` (hoặc `status: "exited"` / `exitCode`) từ daemon. Ngoài ra, tiêu đề mặc định luôn gắn tiền tố `"bash · ..."`, khiến thanh tab khó phân biệt.
- **Cách tái hiện**: Chạy lệnh `exit` trong một số phiên terminal hoặc để daemon giữ lịch sử phiên đã thoát rồi mở lại tab Terminal -> các tab đã chết vẫn xuất hiện trên thanh tab.
- **Trạng thái**: **Đã sửa** (`DaemonClient.kt:3374-3430`, `TerminalScreen.kt`).
  - Bổ sung trường `state` vào `TerminalSessionInfo`, nhận diện `state == "exited"` / `exitCode` và lọc bỏ các phiên đã thoát khi đồng bộ `GET /api/terminals`.
  - Đặt nhãn tab theo tên thư mục cuối của `cwd` (`App`, `thanh`, …) kèm đánh số `#2`, `#3` nếu mở nhiều tab ở cùng một thư mục, và gắn huy hiệu nhỏ **"Đã thoát"** nếu một tab đang mở vừa kết thúc tiến trình.

### 1.3. Xoay màn hình làm mất tab đang mở (`currentScreen`, `selectedSettingsTab`, `activeSessionId`, `previewPort`)
- **Vị trí cũ**: `MainActivity.kt:73-75`, `MainActivity.kt:97`, `MainActivity.kt:127-128`
- **Hiện tượng**: Các biến `currentScreen`, `selectedSettingsTab`, `activeSessionId`, `previewPort`, `previewPath` là thuộc tính `mutableStateOf` trên `MainActivity` nhưng chưa được lưu trong `onSaveInstanceState`. Khi xoay ngang/dọc máy tính bảng hoặc điện thoại, Activity tạo lại và đẩy người dùng về màn hình `"chat"` mặc định.
- **Cách tái hiện**: Mở tab **Terminal**, **Git**, **Xem trước** hoặc một mục con trong **Cài đặt**, sau đó xoay màn hình thiết bị 90 độ.
- **Trạng thái**: **Đã sửa** (`MainActivity.kt:175-193`, `MainActivity.kt:798-806`). Đã lưu và khôi phục đầy đủ trong `onSaveInstanceState` / `onCreate`.

---

## 2. Lỗi hiển thị VT100 / TUI & Đứt gãy ký tự UTF-8 đa byte giữa các chunk SSE

### 2.1. Bộ giả lập `Vt100Emulator` tự viết bị vỡ giao diện với ứng dụng TUI và đứt UTF-8
- **Vị trí cũ**: `TerminalScreen.kt:1209-1645`, `DaemonClient.kt:5436-5508`
- **Hiện tượng**:
  1. `Vt100Emulator` chỉ hỗ trợ một tập con nhỏ mã ANSI, không xử lý đầy đủ alternate screen buffer nâng cao, chuột, scroll region phức tạp, bracketed paste và reflow của các chương trình TUI (`htop`, `vim`, `lazygit`, `claude`, `codex`).
  2. `TerminalSseStream` giải mã từng chunk base64 sang `String(bytes, Charsets.UTF_8)` độc lập. Khi một ký tự tiếng Việt (3 byte UTF-8) hoặc ký tự khung viền bị cắt đôi giữa 2 lần đọc PTY, cả 2 nửa đều biến thành ký tự lỗi `` (`U+FFFD`).
- **Cách tái hiện**: Chạy `htop`, `vim` hoặc in nhanh văn bản tiếng Việt dài trong Terminal.
- **Trạng thái**: **Đã sửa** (`app/src/main/assets/xterm/terminal.html`, `TerminalScreen.kt`, `DaemonClient.kt:5466-5525`).
  - Thay thế hoàn toàn `Vt100Emulator` bằng `xterm.js` 5.5.0 + `addon-fit.js` 0.10.0 chạy trong `WebView` nội bộ (`file:///android_asset/xterm/terminal.html`), khoá toàn bộ truy cập mạng/file ngoài thư mục `xterm/`.
  - `TerminalSseStream` giữ nguyên mảng byte thô (base64) của từng chunk và chuyển thẳng sang `window.write(base64)` để bộ giải mã UTF-8 dạng luồng (streaming) của `xterm.js` ghép nối chính xác các ký tự đa byte bị cắt qua ranh giới chunk.

---

## 3. Rò rỉ Coroutine / Luồng SSE / WebView & Cập nhật Compose State sai luồng

### 3.1. Rò rỉ luồng `SseSessionStream` và phiên tạm trên daemon khi huỷ tạo commit message bằng AI
- **Vị trí**: `GitScreen.kt:453-502`
- **Hiện tượng**: Trong `generateCommitMessageWithAgent()`, hàm khởi chạy `stream.start()` và chờ vòng lặp `while (!finished && waitedMs < 18_000L) { delay(400L) }`, sau đó mới gọi `stream.stop()` và `DaemonApi.deleteSession(...)`. Nếu người dùng chuyển sang tab khác hoặc đóng màn hình Git trong lúc đang chờ (trong vòng 18 giây), coroutine bị huỷ tại `delay(400L)` khiến `stream.stop()` và `deleteSession` không bao giờ chạy.
- **Cách tái hiện**: Trong màn hình Git, bấm nút tạo gợi ý commit bằng AI rồi lập tức bấm chuyển sang tab Chat hoặc Tệp.
- **Trạng thái**: **Đã sửa** (`GitScreen.kt:483-508`). Bọc khối gửi và chờ trong `try { ... } finally { stream.stop(); withContext(NonCancellable + Dispatchers.IO) { DaemonApi.deleteSession(...) } }`.

### 3.2. `PreviewScreen` không vượt qua cổng bị chặn và không gọi `WebView.destroy()` khi đóng màn hình
- **Vị trí**: `PreviewScreen.kt:172-196`, `PreviewScreen.kt:258-265`
- **Hiện tượng**:
  1. Trong `navigateWebView()`, khi `cleanPort in BlockedPreviewPorts` (`8765`, `9222`, `9224`), hàm gán thông báo lỗi vào `lastErrorMsg` nhưng thiếu lệnh `return`, dẫn đến `wv.loadUrl(targetUrl)` vẫn được gọi tới cổng bị cấm.
  2. Trong `DisposableEffect(Unit)`, khối `onDispose` chỉ gọi `webViewInstance?.stopLoading()` mà không gọi `webViewInstance?.destroy()` và xoá tham chiếu, gây rò rỉ bộ nhớ native của `WebView` mỗi lần người dùng rời tab Xem trước.
- **Cách tái hiện**: Nhập cổng `8765` trong ô cổng Xem trước và nhấn Đi; hoặc chuyển qua lại giữa tab Xem trước và tab Chat nhiều lần.
- **Trạng thái**: **Đã sửa** (`PreviewScreen.kt:179-184`, `PreviewScreen.kt:259-268`). Đã dừng tải và `return` ngay khi gặp cổng bị chặn, đồng thời gọi `destroy()` trong `onDispose`.

### 3.3. Cập nhật Compose state `pendingApprovals` từ luồng nền `Dispatchers.IO` khi bấm duyệt trên thông báo hệ thống
- **Vị trí**: `AgentNotifications.kt:79-89`, `AgentNotifications.kt:220-222`, `MainActivity.kt:182-184`
- **Hiện tượng**: `ApprovalActionReceiver.onReceive` khởi chạy coroutine trên `Dispatchers.IO` để gọi `DaemonApi.resolveApproval(...)`, sau đó gọi thẳng `AgentNotificationCenter.notifyApprovalResolvedFromAction(approvalId, decision)` ngay trên luồng IO. Callback này ghi trực tiếp vào biến Compose state `pendingApprovals` trong `MainActivity`, có thể gây lỗi `IllegalStateException` (snapshot mutation off main thread) khi Activity đang mở.
- **Cách tái hiện**: Khi ứng dụng đang mở ở nền trước hoặc chia đôi màn hình, kéo thanh thông báo hệ thống xuống và bấm nút **"Cho phép"** hoặc **"Từ chối"** trên thông báo phê duyệt.
- **Trạng thái**: **Đã sửa** (`AgentNotifications.kt:222-230`). Chuyển lời gọi `onApprovalResolvedListener` về `Looper.getMainLooper()` qua `Handler`.

---

## 4. Tác vụ I/O trên Main Thread (UI Jank)

### 4.1. Đọc thống kê ổ đĩa (`StatFs`) và bộ nhớ trực tiếp trên luồng UI trong `UsageScreen`
- **Vị trí**: `UsageScreen.kt:97-112`
- **Hiện tượng**: Hàm `loadUsageData()` gọi `readLocalAndroidSystemStats(context)` đồng bộ ngay trên Main Thread trước khi vào `scope.launch`. Hàm này gọi `StatFs("/data")`, `StatFs("/sdcard")`, `ActivityManager.getMemoryInfo` và `context.registerReceiver` cho pin, gây khựng khung hình (frame drop) khi mở tab Mức dùng hoặc bấm Làm mới.
- **Cách tái hiện**: Chuyển sang tab **Mức dùng** hoặc bấm nút làm mới thống kê trên thiết bị đang có tải I/O bộ nhớ trong.
- **Trạng thái**: **Đã sửa** (`UsageScreen.kt:97-114`). Đã chuyển `readLocalAndroidSystemStats(context)` vào trong khối `withContext(Dispatchers.IO)`.

---

## 5. Khả năng tiếp cận giao diện (Reachability) trên máy tính bảng (2944×1840) & điện thoại / chia đôi màn hình

### 5.1. Thẻ phê duyệt `ApprovalBottomSheet` chưa hiển thị rõ lý do hỏi quyền ở chế độ "Tự động" và thiếu cuộn dọc
- **Vị trí**: `Screens.kt:2340-2524`, `MainActivity.kt:700-709`, `MainActivity.kt:2226-2244`
- **Hiện tượng**:
  1. Khi phiên ở chế độ **Tự động (`auto`)**, người dùng dễ hiểu nhầm vì sao các lệnh `bash` hoặc thao tác rủi ro vẫn hiện bảng hỏi quyền.
  2. `Column` ngoài cùng của `ApprovalBottomSheet` không có `.verticalScroll(rememberScrollState())`, nên khi mở ở chế độ chia đôi màn hình hoặc màn hình ngang thấp, hai nút **"Từ chối"** / **"Cho phép"** ở đáy có thể bị đẩy xuống dưới mép màn hình.
- **Cách tái hiện**: Đặt chế độ quyền là **Tự động**, yêu cầu Agent chạy một lệnh shell có rủi ro trung bình/cao trên cửa sổ chia đôi màn hình.
- **Trạng thái**: **Đã sửa** (`DaemonClient.kt:185-193`, `DaemonClient.kt:2528-2540`, `MainActivity.kt:717-737`, `MainActivity.kt:980-1012`, `Screens.kt:2340-2590`).
  - Parse trường `mode` và `sessionId` từ sự kiện SSE `approval_request` và API `/api/approvals`.
  - Hiển thị rõ dòng `"Đang ở chế độ: <nhãn chế độ>"` kèm giải thích tương ứng và liên kết một chạm **"Chuyển sang Bỏ qua hỏi cho phiên này"** (mở `BypassConfirmDialog` xác nhận trước khi chuyển phiên sang `"bypass"`).
  - Bổ sung `.verticalScroll(rememberScrollState())` cho `ApprovalBottomSheet`.

### 5.2. Một số hộp thoại (`Dialog`) thiếu `.verticalScroll` khi danh sách dài hoặc màn hình thấp
- **Vị trí**:
  - `ExplorerScreen.kt:2001` (`FileContextMenuDialog`)
  - `ExplorerScreen.kt:2266` (`ProjectQuickSwitchDialog` — lặp toàn bộ `projects.forEach` không cuộn)
  - `ProjectsSidebar.kt:852` (`ProjectActionDialog`)
  - `ProjectsSidebar.kt:921` (`SessionActionDialog`)
  - `V6Controls.kt:318` (`PermissionModeMenuDialog`)
  - `JobSheet.kt:191` (`JobSheet`)
- **Hiện tượng**: Khi người dùng có nhiều dự án (ví dụ > 7 dự án trong `ProjectQuickSwitchDialog`) hoặc dùng máy ở chiều cao hạn chế (split-screen / điện thoại xoay ngang), phần dưới của hộp thoại bị cắt mất và không cuộn xuống được.
- **Cách tái hiện**: Thêm 8 dự án vào danh sách rồi bấm nút chuyển dự án nhanh trong Tệp hoặc Terminal; hoặc mở `JobSheet` có cả mã xác thực lẫn URL đăng nhập ở chế độ chia đôi màn hình.
- **Trạng thái**: **Đã sửa** (`ExplorerScreen.kt`, `ProjectsSidebar.kt`, `V6Controls.kt`, `JobSheet.kt`). Đã bổ sung `.verticalScroll(rememberScrollState())` cho toàn bộ các hộp thoại trên.
