# Kế hoạch tính năng kiểu agent IDE (06/12/2026)

Nguồn: `RESEARCH.md` (Phần 3).
Người làm:
- **agy (Gemini 4 Neon High)** viết code;
- **Claude Opus** điều phối, soát, build, cài và kiểm trên máy.

Trần hạn mức Claude: 60% phiên 5 giờ.

## Ràng buộc
- Daemon đang chạy bản ở `/opt/turbo-android/daemon`. Khởi động lại nó sẽ cắt mọi phiên agent đang chạy, kể cả phiên điều phối.
  Vì vậy chỉ sửa daemon trong repo (`daemon/*.mjs`, `daemon/adapters/*`). Việc triển khai và khởi động lại để người dùng tự làm khi rảnh.
- App phải chạy được với daemon cũ: sự kiện mới chưa có thì ẩn tính năng, không lỗi.
- Mỗi lô chỉ sửa các tệp của mình. Lô chạy song song không được trùng tệp.
- Kiểm tra:
  - app: `~/Projects/turbo-tools/check.sh <tệp>`;
  - daemon: `node --check <tệp>` và test trong `test/` nếu có.

## Đợt 1: chỉ sửa app, dùng ngay được
- **U1 (B1). Đồng hồ ngữ cảnh trong ô soạn tin:** vòng 20dp kèm "%".
  - Chạm vào mở popover: "Ngữ cảnh: 124K / 200K", ngưỡng tự thu gọn, nút "Thu gọn ngữ cảnh", liên kết tới cài đặt tự thu gọn.
  - Dùng dữ liệu đang có ở màn Thống kê.
- **U2 (F3). Khay thay đổi của phiên:** dòng "12 tệp đã sửa trong phiên · +340 −88" trên ô soạn tin.
  - Chạm vào mở danh sách gộp mọi `TurnFileChanges`, có diff và "Bỏ sửa này".
  - Làm sau U1 vì cùng đụng `Screens.kt`.
- **U3 (E2, phần làm được ngay).** Thêm vào nhóm "Trong app" của popup `/` và `CommandPalette`:
  - `/context` mở popover U1;
  - `/diff` mở khay U2;
  - `/effort` mở danh sách model;
  - `/compact` dùng hàm đã có.

## Đợt 2: sửa daemon trong repo, chưa triển khai
- **D1. Câu hỏi của agent:**
  - `AskUserQuestion` không còn tự được cho phép;
  - phát sự kiện `{type:'question', id, questions:[{question, options[], multiSelect}]}`;
  - thêm route `POST /api/sessions/:id/questions/:qid {answers}`;
  - Codex `requestUserInput`.
- **A1. Lập kế hoạch thật:**
  - chế độ `plan` chạy chế độ plan gốc của từng CLI;
  - bắt `ExitPlanMode` và các sự kiện plan, phát `{type:'plan_proposed', text, steps}`;
  - không tự cho phép `ExitPlanMode`.
- **F1. Việc cần làm:** gom `TodoWrite`, Codex `turn/plan/updated` và todo của OpenCode thành `{type:'todos', items:[{text,status}]}`.
- **C1. Agent phụ:** gắn `parentToolUseId` vào `tool_use`, `tool_result` và `assistant_text`.
- **E1. Danh mục lệnh:** lưu `slash_commands`, `skills` và `agents` từ `system/init` (Claude), `available_commands_update` (agy) và `GET /command` (OpenCode). Thêm `kind` cho `/api/commands?session=`.

## Đợt 3: app hiển thị các sự kiện mới (ẩn khi daemon cũ)
Gồm:
- thẻ "Agent hỏi";
- thẻ "Kế hoạch" với "Làm theo kế hoạch", "Sửa kế hoạch" và "Tiếp tục lập kế hoạch";
- dải "Việc cần làm · 3/7";
- khối gập "Agent phụ";
- popup `/` chia nhóm theo nguồn.

## Đợt 4 (P2, làm sau)
- D2 "Luôn cho phép trong phiên";
- F2 "Nhờ agent xem xét";
- B3 trình sửa tệp quy tắc;
- D4 quay lại / tách phiên;
- C2 trang Agent phụ;
- D3 ma trận tự duyệt;
- B4 `@` theo loại;
- C3 bảng "Việc song song" (swarm, theo worktree), làm cuối.

## Thiết kế: hiển thị agent phụ (thay cho C1 cũ, 06/12)
Nguồn dữ liệu: Claude CLI đã phát sẵn các sự kiện stream-json `system` sau, daemon đang bỏ qua:
- `task_started {task_id, tool_use_id, description, subagent_type, is_backgrounded}`;
- `task_progress {task_id, tool_use_id, usage:{total_tokens, tool_uses, duration_ms}, last_tool_name, summary}`;
- `task_updated {task_id, patch:{status, description, endTime…}}`;
- `task_notification {task_id, tool_use_id, status, summary, output_file, usage}`.

Ngoài ra, các bước của agent phụ chạy tiền cảnh có `parent_tool_use_id` (đã có `parentToolUseId`).

**Daemon:** chuẩn hoá thành một loại sự kiện
`{type:'task', taskId, toolUseId, phase:'started'|'progress'|'updated'|'done', description, subagentType, background, status:'running'|'completed'|'failed'|'stopped', tokens, toolUses, durationMs, lastTool, summary}`.
Chỉ gửi những trường có giá trị. Giới hạn tối đa 1 sự kiện `progress` mỗi giây cho mỗi task.

**App, thẻ "Agent phụ":** gắn vào chính hàng `tool_use` Agent/Task, hoặc Bash chạy nền, theo `toolUseId`. Thẻ thay cho dòng công cụ thường.
- **Đầu thẻ:**
  - biểu tượng agent;
  - mô tả (in đậm);
  - nhãn loại (`general-purpose`, `Explore`…);
  - nhãn model nếu `input.model` có;
  - bên phải là chip trạng thái: vòng quay "Đang chạy · 3 phút 12 giây" / ✓ "Xong · 5 phút" / ✗ "Lỗi" / "Đã dừng".
- **Dòng phụ:** "14 công cụ · 52K token · đang dùng Read". Khi chạy nền thì thêm nhãn "Chạy nền".
- **Mở rộng:**
  - "Đề bài": prompt dạng Markdown, gập sẵn, có nút Chép;
  - "Các bước": các sự kiện có `parentToolUseId` trùng, hiện thụt 16dp với viền trái màu nhấn;
  - "Kết quả": `summary` hoặc `tool_result` dạng Markdown.
- **Bash chạy nền:** thẻ "Lệnh nền" cùng kiểu: mô tả lệnh, trạng thái, mở rộng ra thì thấy lệnh.
- **Thanh trên:** chip "2 agent phụ đang chạy" khi có task đang chạy. Chạm vào mở danh sách thả xuống: mỗi dòng gồm mô tả, thời gian chạy, trạng thái; chạm dòng thì cuộn tới thẻ.
- **Daemon cũ** (chưa có sự kiện `task`): vẫn hiện thẻ từ `tool_use` và `tool_result`, nhưng không có số liệu sống.

## Tiến độ
- [x] U1+U3 (agy): thêm đồng hồ ngữ cảnh 20dp + popover chi tiết (ngữ cảnh, ngưỡng tự thu gọn, nút Thu gọn ngữ cảnh, liên kết Tuỳ chỉnh tự thu gọn) ở composer (`ContextMeter.kt`, `Screens.kt`, `MainActivity.kt`), thêm nhóm "Trong app" với `/context`, `/compact`, `/effort` vào popup `/` (`ComposerPopups.kt`) và `CommandPalette.kt`; bỏ qua: `/diff` (chờ U2).
- [x] D1+A1 (agy, daemon, chưa triển khai): gỡ `AskUserQuestion`/`ExitPlanMode` khỏi `READ_LIKE_CLAUDE_TOOLS` (`agent-policy.mjs`), chặn và giữ chờ `AskUserQuestion` & `ExitPlanMode` của Claude (`adapters/claude.mjs`), xử lý `item/tool/requestUserInput` của Codex (`adapters/codex.mjs`), bật plan mode gốc cho Claude (`--permission-mode plan`), OpenCode (`agent:'plan'`), agy (`session/set_mode plan`) và giữ chặn sửa ở Codex, thêm `pendingQuestions`/`pendingPlans` + huỷ khi dừng phiên (`turbo-android-d.mjs`) và test `test/questions-plans.test.mjs`; định dạng sự kiện: `{type:'question', id, questions:[{id?, question, header?, options:[{label, description?}], multiSelect}]}`, `{type:'question_resolved', id, cancelled?:true}`, `{type:'plan_proposed', id, text, steps?}`, `{type:'plan_resolved', id, decision, mode?, cancelled?:true}`; route: `POST /api/sessions/:id/questions/:qid {answers}` và `POST /api/sessions/:id/plans/:pid {decision:'approve'|'reject', mode?, feedback?}`; chưa chắc: Codex 0.170 không có `collaborationMode` trong schema `TurnStartParams`/`ThreadStartParams` nên giữ hành vi chặn sửa hiện có; Claude 2.1.328 khi `ExitPlanMode` chỉ ghi tệp mà bỏ trống `input.plan` thì rơi về `lastAssistantText` (chưa đọc tệp plan từ đĩa).
- [x] Đợt 3 phần câu hỏi + kế hoạch (agy, app): thêm `TimelineItem.AgentQuestion`, `TimelineItem.PlanProposal` và 2 hàm `DaemonApi.answerQuestion` / `DaemonApi.decidePlan` (`DaemonClient.kt`), xử lý 4 sự kiện SSE `question`/`question_resolved`/`plan_proposed`/`plan_resolved` kèm replay và giữ follow-bottom (`MainActivity.kt`), tạo thẻ "Agent hỏi" (radio/AppCheckbox ≥44dp, ô "Khác…", nút "Trả lời", thu gọn sau khi trả lời/huỷ) và thẻ "Kế hoạch đề xuất" (viền trái màu nhấn, `MarkdownText`, nút "Làm theo kế hoạch" kèm menu chế độ `acceptEdits`/`auto`, "Sửa kế hoạch" mở ô phản hồi tại chỗ, "Tiếp tục lập kế hoạch") trong `AgentCards.kt`, gắn render & trạng thái chờ vào `Screens.kt`; kiểm tra `check.sh` 0 lỗi.
- [x] F1+C1+E1 (agy, daemon, chưa triển khai): thêm chuẩn hoá + khử trùng lặp việc cần làm (`adapters/base.mjs`, khôi phục `_lastTodosSig` trong `turbo-android-d.mjs`) từ Claude `TodoWrite` (vẫn giữ `tool_use`), Codex `turn/plan/updated`, OpenCode `todo.updated` (hỗ trợ cả `properties` và `data`), agy `sessionUpdate:'plan'`; gắn `parentToolUseId` vào `tool_use`/`tool_result`/`assistant_text` của Claude khi `parent_tool_use_id` khác null và giữ nguyên `input` của `Task`/`Agent` (`adapters/claude.mjs`); lưu `slash_commands`/`skills`/`agents`/`terminal_slash_commands` từ Claude `system/init`, `availableCommands` của agy và `GET /command` của OpenCode (`adapters/opencode.mjs`), mở rộng `GET /api/commands?session=<id>` (`v4.mjs`, `turbo-android-d.mjs`) và thêm `test/todos-subagents-commands.test.mjs`; định dạng: sự kiện `{type:'todos', items:[{text, status:'pending'|'in_progress'|'done'}]}`, trường tùy chọn `parentToolUseId` trên `tool_use`/`tool_result`/`assistant_text`, và `GET /api/commands?session=<id>` trả `{commands:[{name, description, builtin, source, kind:'app'|'agent'|'skill'|'project'|'user', terminalOnly?:true}], agents?:string[]}` (không đổi định dạng cũ khi không có `session`); chưa chắc: agy ACP `available_commands_update` chỉ có `{name, description}` nên mọi mục agy mặc định `kind:'agent'` (chưa tách skill trừ khi có trường `kind`/`type`), và `sessionUpdate:'plan'` chưa thấy trong bản ghi agy sẵn có nên bám chuẩn ACP `entries` (kèm dự phòng `plan`/`items`/`steps`); OpenCode `todo.status='cancelled'` gộp về `'done'`; chưa bật `--forward-subagent-text` cho Claude (cờ có trong 2.1.328) để tránh ồn khi app chưa gom agent phụ.
- [x] Bộ đệm phiên (agy): thêm bộ đệm LRU tối đa 6 phiên (`LinkedHashMap` lưu `timeline`, bản sao `seenSeqs`, `sessionState`, `sessionStatusDetail`, `currentTurnHasFileChanges`) chỉ ghi khi `replayBuffer == null`, khôi phục tức thì ở `selectSession` không bật `historyLoading` rồi nối SSE với `resetTimeline = false` (`initialAfterSeq = max seq`), khởi tạo `LazyListState` theo phiên ở cuối danh sách và gắn mã phiên vào `rowKeys` để giữ follow-bottom/tránh trộn state LazyColumn (`MainActivity.kt`, `Screens.kt`), chặn ghi chéo phiên trên các đường gửi tin/dừng/thu gọn/hàng đợi/hoàn tác/câu hỏi/kế hoạch và xoá đệm khi xoá phiên hoặc đổi URL/token daemon; kiểm tra `check.sh MainActivity.kt Screens.kt` OK 0 lỗi.
- [x] Sự kiện task (agy, daemon, chưa triển khai): map 4 subtype `system` của Claude (`task_started`→`started`/`running`, `task_progress`→`progress`, `task_updated`→`updated` lấy `patch.status`/`description`, `task_notification`→`done` chuẩn hoá `completed`|`failed`|`stopped`) thành `{type:'task', taskId?, toolUseId?, phase, description?, subagentType?, background?, status?, tokens?, toolUses?, durationMs?, lastTool?, summary?}` chỉ giữ trường có giá trị, giới hạn `task_progress` tối đa 1 sự kiện/giây mỗi `taskId` không gửi trễ (`daemon/adapters/claude.mjs`), lưu JSONL + phát lại SSE qua `emitEvent` sẵn có và thêm `test/claude-task-events.test.mjs`; kiểm tra `node --check` và toàn bộ test daemon (124 pass, 0 fail, bỏ qua `test/v2.test.mjs`).
- [x] Thẻ agent phụ (agy, app): thêm `TimelineItem.SubagentTask` (`DaemonClient.kt`), gộp các pha SSE `task` (started/progress/updated/done) theo `toolUseId`/`taskId`, dự phòng dựng từ `tool_use`/`tool_result` cho `Agent`/`Task` và `Bash` chạy nền khi daemon cũ chưa gửi `task`, và gom sự kiện có `parentToolUseId` vào `childItems` của agent cha (`MainActivity.kt`, giữ nguyên `sessionTimelineCache` và follow-bottom); tạo `SubagentCard.kt` cho thẻ "Agent phụ"/"Lệnh nền" (đầu thẻ có biểu tượng, mô tả đậm, nhãn loại/model, chip trạng thái kèm `SpinningRing` + tự đếm giây, dòng phụ số liệu + "Chạy nền", mở rộng gồm "Đề bài" gập sẵn/`Lệnh` có `MarkdownText` + Chép, "Các bước" thụt 16dp viền trái màu nhấn tái dùng `ToolStepRow`, "Kết quả" dạng `MarkdownText`) và chip "N agent phụ đang chạy" + `AppMenu` cuộn tới thẻ trên `ChatTopBar` (`Screens.kt`); kiểm tra `check.sh` 0 lỗi.
- [x] Sửa thẻ lệnh nền + thanh trên hẹp (agy)
