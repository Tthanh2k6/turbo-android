# Nghiên cứu: tính năng kiểu "agent IDE" cho Turbo Android

Ngày 06/12/2026. Chỉ đọc mã, không sửa. CLI trên máy: Claude Code 2.1.328, codex-cli 0.170.0, agy 1.5.25, opencode 1.19.6 (gemini 0.68.0 đã được agy thay trong app). Nguồn ngoài ghi ngay cạnh từng ý.
**[chưa chắc]** = chưa thấy trong tài liệu chính thức hoặc chưa thử trên máy.

---

## Phần 1. App và daemon đang có gì

### 1.1 Thanh trên và ô soạn tin (`Screens.kt`, `V6Controls.kt`, `ComposerPopups.kt`, `QueueStrip.kt`)

**Thanh trên:**
- `PickerButton` "Claude · Opus 5.5 · Cao" mở `ModelEffortPickerSheet` (tab agent, model, mức nghĩ Thấp/Vừa/Cao/Rất cao/Tối đa, "Áp dụng cho phiên này" / "Đặt làm mặc định").
- `ChatPermissionModeChip`: 5 chế độ; `manual` "Hỏi từng bước", `accept-edits` "Tự sửa tệp", `plan` "Lập kế hoạch", `auto` "Tự động"; `bypass` "Bỏ qua hỏi": đỏ, có hộp xác nhận; Shift+Tab xoay 4 chế độ, bỏ qua `bypass`.
- Nút: thẻ màn hình, "Lịch chạy", bảng lệnh, ⋮ (Thu gọn ngữ cảnh, Đổi tên, Ghim, Xoá).

**Ô soạn tin:**
- Nút đính kèm (ảnh gần đây/ảnh/tệp/camera), chụp màn hình, `@`, `/`.
- "Xếp hàng" (giữ nút gửi), `QueueStrip` (kéo đổi thứ tự, xoá + Hoàn tác, tạm dừng).
- Popup `@`: chỉ tìm tệp trong cwd.
- Popup `/`: 4 lệnh do app tự xử lý: `/clear`, `/model`, `/compact` (chỉ Claude), `/status`; thêm lệnh tuỳ chỉnh từ `~/.claude/commands` và `<cwd>/.claude/commands` (`daemon/v4.mjs`); lệnh khác gửi nguyên văn cho CLI.

**Bảng lệnh** (`CommandPalette.kt`): terminal, git pull/push/fetch, điều hướng, tệp/dự án/phiên. Không có lệnh nào về agent.

### 1.2 Timeline, ngữ cảnh, an toàn

**Timeline:**
- `TimelineItem` có: UserMessage, AssistantMessage, ToolStep, ApprovalNotice, TurnFileChanges ("Đã sửa N tệp" + "Bỏ sửa này"), TurnResult (chỉ in "Xong · 2 phút 13 giây"), CompactedNotice, ErrorNotice.
- Chưa có loại cho kế hoạch, việc cần làm, agent phụ, câu hỏi của agent.

**Ngữ cảnh:**
- Daemon đã tính `contextTokens`/`contextWindow` cho cả 4 agent: Claude: `contextFromAssistant` + `modelUsage`; Codex: `thread/tokenUsage/updated`; agy: `usage_update`; OpenCode: `message.updated`.
- **App chỉ hiện ở trang Thống kê** (`UsageScreen.kt` ~1272); chat không có đồng hồ ngữ cảnh.
- Tự thu gọn (`AutoCompactSettingsCard`): mốc 50–95%, theo agent và theo phiên. Thu gọn tay: `POST /api/sessions/:id/compact`. Cách thu gọn: Claude: `/compact`; Codex: `thread/compact/start`; agy: `/compact`; OpenCode: `summarize`.
- Chưa có: chi tiết kiểu `/context`, trình sửa CLAUDE.md/AGENTS.md, ghim tệp.

**An toàn:**
- `agent-policy.mjs` `evaluatePolicy` quyết định; bộ phân loại lệnh an toàn dùng cho chế độ `auto`; quy tắc cứng (deny-zones, root) bật ở mọi chế độ.
- Thẻ duyệt có "Cho phép" / "Từ chối".
- v5 snapshot và `changes/:changeId/revert` bỏ được từng lần sửa, nhưng chưa quay lại được "mọi thứ từ tin nhắn này".

### 1.3 Daemon truyền gì cho từng CLI

| Agent | Cách chạy | Đang truyền | Chế độ gốc thực tế |
|---|---|---|---|
| Claude | `claude -p --input-format stream-json --output-format stream-json --verbose --include-partial-messages --permission-prompt-tool stdio` | `--permission-mode`, `--mcp-config`, `--append-system-prompt`, `--model`, `--effort`, `--resume` | **luôn `default`** (`claudePermissionMode()`) |
| Codex | `codex app-server` (JSON-RPC), dự phòng `exec --json` | `thread/start\|resume`, `turn/start{model,effort}`, `thread/compact/start`, `turn/interrupt`, `model/list`, trả lời `requestApproval` | **luôn `untrusted` + `danger-full-access`** (`codexPermissionConfig`) |
| agy | `agy acp` | `session/new\|load`, `set_model`, `set_mode`, `prompt`, `cancel`, `/compact` | **luôn `default`** (`agyModeForPermissionMode()`) |
| OpenCode | `opencode serve` HTTP/SSE | `POST /session{permission}`, `prompt_async{model,parts,system}`, `abort`, `summarize`, trả lời permission | **luôn ask mọi thứ** |

**Hệ quả:**
- Cả 5 chế độ chỉ là **bộ lọc của daemon** đặt trên một agent đang ở chế độ "hỏi tất cả".
- "Lập kế hoạch" chỉ từ chối lệnh sửa. Agent không biết mình đang lập kế hoạch: nó thử sửa, bị chặn, rồi tự xoay xở.

### 1.4 Năng lực CLI có sẵn nhưng daemon chưa dùng (theo `docs/cli-help` và `--help` trên máy)

**Claude 2.1.328:**
- `--permission-mode acceptEdits|auto|bypassPermissions|manual|dontAsk|plan`.
- Cờ khác: `--fork-session`, `--session-id`, `--agent`, `--agents`, `-w/--worktree`, `--include-hook-events`, `--replay-user-messages`.
- Dòng `system/init` bị bỏ qua (chỉ lấy `session_id`).
- `parent_tool_use_id` không được đọc.
- `control_request` khác `can_use_tool` bị trả rỗng.

**Codex app-server** (`docs/cli-help/codex-schema`):
- Kế hoạch: `turn/plan/updated`, `item/plan/delta`, `CollaborationMode{mode: plan|default}`.
- Xem xét: `review/start` (uncommittedChanges/baseBranch/commit).
- Rẽ nhánh, quay lại, lái giữa lượt: `thread/fork`, `thread/revert{beforeTurnId}`, `turn/steer`.
- Agent phụ: `MultiAgentMode`, item `collabAgentToolCall` / `spawnAgent` / `subAgentActivity`.
- Khác: `thread/goal/set`, `skills/list`, `hooks/list`, `turn/diff/updated`, `item/reasoning/summaryTextDelta`.
- Trả lời duyệt có `acceptForSession`.
- Câu hỏi `item/tool/requestUserInput` hiện bị trả method-not-found.

**agy** (`docs/cli-help/agy-acp/transcript.jsonl`):
- `availableModes`: default, accept-edits, auto, plan.
- `availableCommands`: `/goal /plan /grill-me /teamwork /boost /schedule /browser /learn` cùng các skill.
- Daemon có lưu `availableCommands` nhưng không đưa ra `/api/commands`.

**OpenCode 1.19.6** (`docs/cli-help/opencode-openapi.json`):
- `prompt_async` nhận `agent` (build/plan), `variant`, `tools`.
- Có route `/session/:id/todo`, `/children`, `/diff`, `/fork`, `/revert`, `/unrevert`, `/command`, `/init`, `/share`, cùng `GET /agent` và `GET /command`.
- Daemon chưa dùng route nào trong số này.

### 1.5 Lỗi hành vi phát hiện khi đọc (nên sửa trước)
1. `AskUserQuestion` (Claude) nằm trong `READ_LIKE_CLAUDE_TOOLS`, nên được tự cho phép với `updatedInput = input`, không có câu trả lời. Người dùng không bao giờ thấy câu hỏi.
2. `ExitPlanMode` cũng được tự cho phép, nên kế hoạch không qua tay người dùng duyệt.
3. Codex `item/tool/requestUserInput` bị trả method-not-found, nên câu hỏi của Codex bị nuốt.
4. Bước công cụ của agent phụ Claude (có `parent_tool_use_id`) hiện như bước của agent chính, không có nhãn.
5. `TodoWrite` chỉ hiện "Cập nhật danh sách công việc", không vẽ danh sách. Các tool `TaskCreate/TaskUpdate…` của bản mới rơi vào nhánh "Gọi công cụ X" và bị hỏi ở `manual`.

---

## Phần 2. Các sản phẩm khác làm thế nào

**Đổi tên / đổi hướng gần đây:**
- Cursor đổi tên thành "Grok Build"; tài liệu chuyển sang `docs.grok.com/build` ([testingcatalog](https://testingcatalog.com/cursor-becomes-grok-build-with-a-rewritten-agents-window)).
- Windsurf Cascade thành "legacy" trong Devin Desktop ([devin](https://docs.devin.ai/desktop/cascade/cascade)).
- Amp: "dial" thay các mode, bỏ Handoff ([dial](https://ampcode.com/news/the-dial), [neo](https://ampcode.com/news/neo)).
- Kilo bỏ Orchestrator, chuyển sang subagents ([kilo](https://kilo.ai/docs/code-with-ai/agents/orchestrator-mode)).
- Gemini CLI ngừng cho tài khoản miễn phí từ 18/06/2026; agy thay thế ([agy headless](https://antigravity.google/docs/cli/headless)).
- Tài liệu Codex chuyển sang `learn.chatgpt.com/docs`.

### 2.1 Chế độ (Plan / Act / Ask / tuỳ chỉnh)

**Ai có:**
- **Claude:** `manual, acceptEdits, plan, auto` (bộ phân loại), `dontAsk, bypassPermissions`. Đổi giữa phiên bằng `setPermissionMode()` qua đầu vào streaming ([permission-modes](https://code.claude.com/docs/en/permission-modes), [sdk](https://code.claude.com/docs/en/agent-sdk/typescript)).
- **Codex:** `/plan`; trong app-server là `turn/start.collaborationMode` (thử nghiệm) ([app-server](https://learn.chatgpt.com/docs/app-server)).
- **Gemini:** `--approval-mode …|plan` ([plan-mode](https://geminicli.com/docs/cli/plan-mode/)).
- **agy:** default/accept-edits/auto/plan.
- **OpenCode:** agent `build`/`plan` ([agents](https://opencode.ai/docs/agents/)).
- **Grok/Cursor:** Agent/Plan; chế độ tuỳ chỉnh nay là skill "Use as Mode" ([plan-mode](https://docs.grok.com/build/agents-window/agent/plan-mode)).
- **Roo:** Code/Ask/Architect/Debug/Orchestrator, mỗi chế độ nhớ model riêng ([modes](https://roocodeinc.github.io/Roo-Code/basic-usage/using-modes)).
- **Cline:** Plan/Act ([ide](https://docs.cline.bot/usage/ide)).
- **Copilot:** dropdown agent + `.agent.md`, có nút "handoff" sang agent kế tiếp ([custom-agents](https://code.visualstudio.com/docs/copilot/customization/custom-agents)).
- **Zed:** profile Write/Ask/Minimal ([profiles](https://zed.dev/docs/ai/agent-profiles)).
- **Aider:** code/ask/architect/help; `/ask` chỉ áp cho một tin ([modes](https://aider.chat/docs/usage/modes.html)).

**Mẫu UI:**
- Bộ chọn chế độ nằm trong hoặc sát ô soạn tin, có phím xoay (Shift+Tab, Cmd+.). Một chế độ gói quyền công cụ, đôi khi gói cả model.
- Kế hoạch là **tài liệu để duyệt**: Claude VS Code mở plan dạng Markdown, bình luận từng dòng; nút duyệt có "Yes + auto" / "Yes, duyệt tay" / "Tiếp tục lập kế hoạch" ([vs-code](https://code.claude.com/docs/en/vs-code)); Grok có nút "Build". Gemini mở plan để sửa bằng Ctrl+X.

**Hợp tablet:** rất hợp. App đã có chip chế độ; còn thiếu chế độ thật phía agent và bước duyệt kế hoạch.

### 2.2 Ngữ cảnh: đồng hồ, chi tiết, thu gọn

**Ai có:**
- **Grok/Cursor:** vòng ngữ cảnh cạnh ô nhập; `/context` chia theo loại; tự tóm tắt khi gần đầy ([context](https://docs.grok.com/build/agents-window/learn/context)).
- **VS Code Copilot:** chỉ báo trong ô nhập, rê chuột thấy token theo loại và chi phí, kèm nút "Compact Conversation" ([v1_109](https://code.visualstudio.com/updates/v1_109)).
- **Zed:** số token cạnh bộ chọn profile ([agent-panel](https://zed.dev/docs/ai/agent-panel)).
- **Cline:** chi phí ở đầu task, chi tiết trong tooltip, nút Compact, `/smol` ([v3-31](https://cline.bot/blog/cline-v3-31)).
- **Roo:** thanh trượt ngưỡng condense ([condensing](https://docs.roocode.com/features/intelligent-context-condensing)).
- **Claude:** SDK `getContextUsage()` chia theo loại/công cụ/skill; `/context` trong `-p` **[chưa chắc]** ([commands](https://code.claude.com/docs/en/commands)).
- **Aider:** `/tokens`.

**Mẫu UI:** vòng % trong hàng nút ô soạn tin; chạm vào mở bảng chi tiết có nút thu gọn.

**Hợp tablet:** rất hợp, dùng chạm thay hover.

### 2.3 `@`-mention và tệp quy tắc

**`@`-mention:**
- Grok/Cursor: tệp/thư mục, @Terminals, @Chats, @Commit (diff đang làm), @Branch, @Browser ([prompting](https://docs.grok.com/build/agents-window/agent/prompting)).
- Aider: `/add /drop /read-only /ls` ([commands](https://aider.chat/docs/usage/commands.html)).

**Tệp quy tắc:**
- Devin/Windsurf: tab Rules, kích hoạt always/glob/model/manual ([memories](https://docs.devin.ai/desktop/cascade/memories)).
- Cline: popover bật/tắt từng `.clinerules` ([rules](https://docs.cline.bot/features/cline-rules)).
- Claude `/memory`, `/init`; Codex `/init` tạo AGENTS.md; Gemini `/memory`.

**Hợp tablet:** `@` theo loại làm thành tab trong popup hiện có. Trình sửa quy tắc chỉ là sửa tệp, app đã có trình sửa mã.

### 2.4 Lệnh `/`
- **Claude:** lệnh dựng sẵn + `.claude/commands` + skills; SDK `supportedCommands()`. Trong `-p` skill và lệnh tuỳ chỉnh chạy được, lệnh chỉ dành cho terminal thì không ([headless](https://code.claude.com/docs/en/headless)).
- **Codex:** lệnh TUI (`/review /status /diff /compact /init /plan /fork…`) không qua được app-server; mỗi lệnh có method tương ứng ([developer-commands](https://learn.chatgpt.com/docs/developer-commands?surface=cli)).
- **agy:** `available_commands_update` (ACP).
- **OpenCode:** `GET /command` + `.opencode/commands/*.md` ([commands](https://opencode.ai/docs/commands/)).

**Mẫu UI:** popup tên + mô tả + nhãn nguồn.

**Hợp tablet:** đã có popup; thiếu dữ liệu thật theo agent và thiếu phân biệt lệnh "app làm" với lệnh "gửi CLI".

### 2.5 Duyệt quyền (ma trận tự duyệt)
- **Cline:** mỗi nhóm một công tắc (đọc, sửa, lệnh an toàn/mọi lệnh, trình duyệt, MCP), có mức "dự án / mọi nơi" ([auto-approve](https://docs.cline.bot/features/auto-approve)).
- **Roo:** dropdown cạnh ô nhập, thêm danh sách tiền tố lệnh cho phép/cấm, subtask, đổi mode, tự trả lời sau đếm ngược ([roo](https://roocodeinc.github.io/Roo-Code/features/auto-approving-actions)).
- **Copilot:** Manual/Assisted/Allow all; thẻ duyệt có phạm vi Once/Session/Always ([approvals](https://code.visualstudio.com/docs/agents/run/approvals)).
- **Zed:** quy tắc theo mẫu always_allow/deny/confirm ([tool-permissions](https://zed.dev/docs/ai/tool-permissions)).
- **Grok:** Auto-review (allowlist → sandbox → bộ phân loại LLM) / Allowlist / Run Everything ([run-modes](https://docs.grok.com/build/agents-window/agent/security/run-modes)).
- **Codex:** `acceptForSession`. **OpenCode:** once/always/reject ([permissions](https://opencode.ai/docs/permissions/)).

**Hợp tablet:** app đã có 5 chế độ và bộ phân loại. Còn thiếu "Cho phép trong phiên này" trên thẻ duyệt và danh sách tiền tố do người dùng tự thêm.

### 2.6 Checkpoint, quay lại, tách phiên
- **Claude:** `/rewind` quay lại mã, hội thoại hoặc cả hai; VS Code có "Fork session from here" / "Rewind code to here"; không giao diện chỉ quay lại được tệp (`enableFileCheckpointing` + `rewindFiles` / `--rewind-files`); tách phiên dùng `--resume … --fork-session` ([checkpointing](https://code.claude.com/docs/en/agent-sdk/file-checkpointing), [cli](https://code.claude.com/docs/en/cli-reference)).
- **Codex:** `thread/fork`, `thread/revert{beforeTurnId}`, `/fork` ([cli](https://learn.chatgpt.com/docs/cli/reference)).
- **OpenCode:** `/undo` `/redo` ([tui](https://opencode.ai/docs/tui/)); server 1.19.6 có `/revert`, `/unrevert`, `/fork`.
- **Gemini:** `/restore` dựa trên shadow git, mặc định tắt ([checkpointing](https://geminicli.com/docs/cli/checkpointing/)).
- **Cline:** "Compare"/"Restore" cạnh từng bước, 3 lựa chọn khôi phục.
- **Copilot:** "Restore Checkpoint" + tách phiên ([checkpoints](https://code.visualstudio.com/docs/copilot/chat/chat-checkpoints)).
- **Grok:** chỉ khôi phục tệp ([overview](https://docs.grok.com/build/agents-window/agent/overview)).

**Mẫu UI:** thao tác trên từng tin nhắn người dùng: "Quay lại đây" (tệp / hội thoại / cả hai) và "Tách phiên từ đây".

**Hợp tablet:** hợp. Snapshot v5 cho phép daemon tự quay lại tệp cho mọi agent.

### 2.7 Kế hoạch và việc cần làm

**Ai có:**
- Claude: `TodoWrite` hoặc `TaskCreate/TaskUpdate/TaskList` ([tools-reference](https://code.claude.com/docs/en/tools-reference)).
- Codex: `turn/plan/updated {explanation, plan:[{step,status}]}`.
- OpenCode: `/session/:id/todo`.
- Cline: Focus Chain ([v3-25](https://cline.bot/blog/cline-v3-25)).
- Windsurf: Todo trong hội thoại.
- ACP có cập nhật `plan` ([agent-plan](https://agentclientprotocol.com/protocol/agent-plan)); agy có gửi hay không **[chưa chắc]**.

**Mẫu UI:** danh sách có ô đánh dấu, ghim trên ô soạn tin, cập nhật tại chỗ; khi gập hiện "3/7".

**Hợp tablet:** rất hợp, có thể đặt thành cột phải.

### 2.8 Xem xét mã và diff
- **Codex:** `review/start`; `codex review --uncommitted|--base|--commit`.
- **Claude:** `/review`.
- **Kilo:** diff theo phạm vi Branch/Staged/Unstaged/Session, bình luận từng dòng để lái agent ([agent-manager](https://kilo.ai/docs/automate/agent-manager)).
- **Zed:** "Review Changes" nhận/bỏ từng hunk.
- **Copilot:** khay "working set" Keep/Undo.

**Hợp tablet:** đã có thẻ "Đã sửa N tệp" và màn Git; thiếu nút "Xem xét" và khay tổng thay đổi của phiên.

### 2.9 Agent phụ
- **Claude:** Định nghĩa trong `.claude/agents/*.md`; tool tên `Agent` (trước là `Task`); sự kiện của agent phụ mang `parent_tool_use_id`; mặc định chỉ có tool_use/tool_result; muốn có chữ thêm `--forward-subagent-text` ([sub-agents](https://code.claude.com/docs/en/sub-agents), [headless](https://code.claude.com/docs/en/headless)).
- **Codex:** `.codex/agents/*.toml`, `spawn_agent`/`wait_agent`. Schema sự kiện chưa có tài liệu ([subagents](https://learn.chatgpt.com/docs/agent-configuration/subagents)).
- **OpenCode:** `general`/`explore` chạy trong phiên con (`/children`).
- **Gemini:** `.gemini/agents` ([subagents](https://geminicli.com/docs/core/subagents/)).
- **Roo:** boomerang. Duyệt cả lúc tạo và lúc xong; agent con chỉ trả bản tóm tắt ([boomerang](https://roocodeinc.github.io/Roo-Code/features/boomerang-tasks)).
- **Claude agent teams:** bảng lead + teammate + danh sách việc chung. **Không chạy với `-p`/SDK** ([agent-teams](https://code.claude.com/docs/en/agent-teams)), nên nằm ngoài tầm của app.

**Mẫu UI:** khối "agent con" gập được (tên, trạng thái, số bước, tóm tắt); chạm vào xem bản ghi riêng.

### 2.10 Nhiều agent song song ("swarm") theo worktree
- **Cursor 3 / Grok:** Agents Window; agent chạy local, trong worktree, trên cloud hoặc qua SSH; tab xếp lưới. `/best-of-n` cho mỗi model một worktree, rồi `/apply-worktree` ([3.0](https://cursor.com/changelog/3-0), [worktrees](https://docs.grok.com/build/agents-window/configuration/worktrees)).
- **Kilo Agent Manager:** danh sách worktree chứa các tab phiên, huy hiệu PR theo màu, tối đa 4 bản cùng prompt, nút "Apply to local" / "Update from base" / Merge.
- **Cline Kanban:** mỗi thẻ một worktree và một terminal; thẻ hiện đầu ra mới nhất; diff có bình luận, Commit/PR, thẻ sau tự chạy khi thẻ trước xong ([kanban](https://docs.cline.bot/kanban/features)).
- **Vibe Kanban:** To do/In Progress/In Review/Done **[chưa chắc]**; gộp xong thì sang Done và xoá worktree ([vibe](https://vibekanban.com/docs/core-features/completing-a-task)).
- **claude-squad:** tmux + worktree ([github](https://github.com/smtg-ai/claude-squad)).
- **Conductor:** mỗi việc một workspace, diff → PR → merge → lưu trữ ([docs](https://www.conductor.build/docs/)).
- **Codex cloud:** `cloud exec --attempts 1-4`, áp vào máy bằng `codex apply`.
- **Claude:** `-w/--worktree`, agent phụ có `isolation: worktree`.
- **Ruflo** (trước là claude-flow): queen/mesh ([github](https://github.com/ruvnet/claude-flow)).

**Mẫu chung:**
- Mỗi việc một worktree, hiện dạng thẻ: trạng thái (đang chạy / chờ duyệt / rảnh / lỗi / xong), +/−, trạng thái PR.
- Thao tác: Xem diff, Lái tiếp, Cập nhật từ nhánh gốc, Gộp, Tạo PR, Lưu trữ.

**Hợp tablet:** hợp với màn ngang 2–3 cột, nhưng phải giới hạn số việc chạy cùng lúc vì tải máy.

### 2.11 Hàng đợi, lái giữa lượt, linh tinh
- **Hàng đợi:** Grok: Enter để xếp hàng, kéo đổi thứ tự, Ctrl+Enter gửi ngay, có `/side`. App đã có hàng đợi tốt.
- **Lái giữa lượt:** Codex `turn/steer` chèn tin vào lượt đang chạy. Claude nhận tin qua stdin giữa lượt **[chưa chắc ngữ nghĩa]**.
- **Output style:** Claude `/output-style`, chạy được với `-p`.
- **Hooks:** chạy được với `-p`; `--include-hook-events` cho ra sự kiện.
- **Statusline:** Claude chỉ có trên TUI, nhưng app tự dựng lại được.
- **Amp dial:** gộp model và độ nghĩ; app đã có sheet tương đương.

---

## Phần 3. Đề xuất cho Turbo Android

**Quy ước cỡ:** S ≤ 1 ngày, M 2–4 ngày, L ≥ 1 tuần.
**Nhãn:** theo `DESIGN.md` mục 6 (động từ đúng việc, "Bỏ sửa này" cho tệp, "Hoàn tác" cho thao tác của người dùng).

### A. Chế độ

**A1. P1 · M — "Lập kế hoạch" thật theo agent + thẻ duyệt kế hoạch**

*Giá trị:* agent biết mình đang lập kế hoạch nên viết kế hoạch thay vì thử sửa rồi bị chặn. Người dùng duyệt một lần rồi cho chạy.

*Agent hỗ trợ:* Claude: `--permission-mode plan`, hoặc đổi giữa phiên bằng control request `set_permission_mode` **[chưa chắc tên subtype trong stream-json]**; Codex: `collaborationMode:{mode:'plan'}` (thử nghiệm); agy: `session/set_mode plan`; OpenCode: `agent:'plan'`.

*Daemon cần sửa:* Khi chế độ là `plan`, trả chế độ gốc `plan` (các chế độ khác giữ nguyên); bắt `ExitPlanMode` (Claude) và `turn/plan/updated`/`item/plan/delta` (Codex), phát `{type:'plan_proposed', text, steps}`; **Không** tự cho phép `ExitPlanMode`.

*UI:* thẻ "Kế hoạch" trong timeline (Markdown, viền màu nhấn). Nút: `Primary` "Làm theo kế hoạch" kèm menu chọn chế độ sau đó (mặc định "Tự sửa tệp", có "Tự động"); `Ghost` "Sửa kế hoạch" (điền vào ô soạn tin); `Ghost` "Tiếp tục lập kế hoạch". "Chỉ hỏi" làm thành mục "Gửi ở chế độ lập kế hoạch" khi giữ nút gửi, không thêm chế độ thứ sáu.

**A2. P3 · S — Ghi rõ chế độ gốc trong menu chế độ.** Thêm dòng phụ "Codex: duyệt từng lệnh"…; dữ liệu từ `availableModes` (agy) và `GET /agent` (OpenCode).

### B. Ngữ cảnh

**B1. P1 · S — Đồng hồ ngữ cảnh trong ô soạn tin**

*Giá trị:* biết lúc nào nên thu gọn hoặc mở phiên mới; số này hiện chỉ có ở trang Thống kê.

*Agent / daemon:* cả 4, dữ liệu đã có. Nên phát thêm `{type:'context', tokens, window}` giữa lượt (agy, Codex có sẵn).

*UI:* Vòng 20dp + "62%" ở hàng nút bên phải, trước "Xếp hàng". Màu: `TextMuted`; vàng khi còn cách ngưỡng tự thu gọn 10%; đỏ khi vượt ngưỡng. Chạm vào mở popover: "Ngữ cảnh: 124K / 200K", "Tự thu gọn ở 75%", nút "Thu gọn ngữ cảnh" (hàm đã có), liên kết "Tuỳ chỉnh" tới `AutoCompactSettingsCard`.

**B2. P2 · M — Chi tiết ngữ cảnh (kiểu `/context`)**
- Claude có `getContextUsage` (SDK), hoặc gửi `/context` rồi đọc chữ **[chưa chắc chạy trong `-p`]**. Agent khác chỉ có tổng.
- Daemon: thử trên máy; nếu không được thì tự ước lượng (kích thước tệp quy tắc, số công cụ MCP, tệp đính kèm).
- UI: thanh chia màu trong popover B1 (Hệ thống / Công cụ-MCP / Tệp quy tắc / Hội thoại), ghi "Ước lượng" khi là số tự tính.

**B3. P2 · S — Trình sửa tệp quy tắc**
- Tệp theo agent: Claude: `CLAUDE.md`, `.claude/CLAUDE.md`, `~/.claude/CLAUDE.md`; Codex/OpenCode: `AGENTS.md`; agy: `GEMINI.md`/`AGENTS.md` **[chưa chắc]**.
- Daemon đã có `v3-files` cho tệp trong dự án; tệp ở `~` cần thêm vào danh sách cho phép.
- UI: Mục "Quy tắc cho agent" trong ⋮ của dự án. Trang mới liệt kê từng tệp bằng `ListRow` (tên, agent nào đọc, số dòng); chạm vào mở trình sửa mã; nút "Tạo bằng agent": gửi `/init` (Claude, OpenCode `POST /session/:id/init`), Codex dùng prompt tương đương.

**B4. P2 · M — `@` theo loại.** Hàng chip trong popup `@`:
- **Tệp:** như hiện nay.
- **Thay đổi:** `git diff` lấy qua v3-git.
- **Phiên:** tóm tắt hoặc bản ghi của phiên khác.
- **Terminal:** 200 dòng cuối, từ `terminals.mjs`.

App/daemon tự làm hết (chèn text), nên dùng được cho cả 4 agent.

**B5. P3 · S — Ghim tệp vào phiên.** Chip "Đã ghim 3 tệp" trên ô soạn tin; daemon nhắc các tệp này trong mỗi tin. Giá trị thấp vì agent tự đọc tệp được.

### C. Đa agent

**C1. P1 · M — Agent phụ trong timeline**

*Agent:* Claude: `parent_tool_use_id`; tool `Agent`/`Task` có `subagent_type`, `description`; Codex: `collabAgentToolCall`/`subAgentActivity` **[có trong schema, chưa có tài liệu]**; OpenCode: `GET /session/:id/children`; agy: `/teamwork`, `/boost` **[chưa rõ sự kiện]**.

*Daemon cần sửa:* gắn `parentToolUseId` vào `tool_use`/`tool_result`/`assistant_text`. Thử `--forward-subagent-text` **[chưa chắc có trong bản trên máy]**.

*UI:* khối gập "Agent phụ · Explore · Tìm chỗ gọi API" kèm "Đang chạy · 12 bước" / "Xong". Mở ra thì các bước thụt lề 16dp, viền trái màu agent; kết quả cuối ở cuối khối.

**C2. P2 · S — Trang "Agent phụ" trong Cài đặt** (cạnh Skills)
- Liệt kê `.claude/agents/*.md`, `.codex/agents/*.toml`, `.opencode/agents/*.md` (người dùng + dự án) với mô tả, model, công cụ.
- Thao tác: Bật/Tắt (đổi tên `.disabled` giống Skills), mở trình sửa.
- Daemon: thêm route đọc thư mục theo mẫu `user-files.mjs`.

**C3. P2 · L — Bảng "Việc song song" theo worktree (swarm)**

*Giá trị:* giao 2–4 việc độc lập, hoặc cùng một việc cho nhiều agent/model, rồi so sánh và gộp.

*Agent:* cả 4, vì mỗi việc là một phiên thường có `cwd` là worktree.

*Daemon cần sửa:* `POST /api/tasks {prompt, agents:[{agent,model,effort}], baseBranch, count}` tạo `git worktree add .turbo-worktrees/<id> -b turbo/<id>` và một phiên; `GET /api/tasks` (trạng thái gộp + diffstat); `POST /api/tasks/:id/merge|discard|pr`; giới hạn chạy cùng lúc (mặc định 2), phần còn lại vào hàng đợi.

*UI:* Trang mới, mở từ bảng bên và bảng lệnh; 3 cột: "Đang chạy" / "Chờ xem" / "Đã gộp hoặc bỏ"; thẻ: tên việc, chấm agent, nhánh, "+120 −34", huy hiệu "Chờ duyệt". Chạm thẻ thì mở màn Chat; nút trên thẻ: "Xem diff" (renderer của GitScreen), "Gộp vào <nhánh>", "Tạo PR" (PullRequestsPanel), "Bỏ việc này" (có xác nhận, xoá worktree); tuỳ chọn "Chạy N bản" (1–4) kiểu best-of-N; không dùng Claude agent teams (không chạy được headless).

**C4. P3 · S — "Gửi ngay vào lượt này".** Mục thêm khi giữ nút gửi lúc agent đang chạy. Codex dùng `turn/steer`; Claude ghi vào stdin **[chưa chắc]**; agent khác ẩn mục này.

### D. An toàn

**D1. P1 · S — Trả lời câu hỏi của agent** (sửa lỗi 1.5 số 1 và 3)

*Agent:* Claude `AskUserQuestion`: trả `updatedInput.answers` **[kiểm định dạng trên máy]**; Codex `item/tool/requestUserInput` và `mcpServer/elicitation/request` dạng form.

*Daemon cần sửa:* Đưa `AskUserQuestion` ra khỏi `READ_LIKE`; phát `{type:'question', id, questions:[{question, options[], multiSelect}]}`; chờ `POST /api/sessions/:id/questions/:qid {answers}`.

*UI:* thẻ "Agent hỏi": mỗi lựa chọn là một `ListRow`, thêm ô "Khác…", `Primary` "Trả lời". Thông báo đẩy "Agent đang chờ bạn trả lời".

**D2. P2 · S — "Luôn cho phép trong phiên" trên thẻ duyệt**
- Codex có sẵn `acceptForSession`, OpenCode có `always`. Với Claude/agy, daemon tự nhớ (tool + tiền tố lệnh), dựa trên `markRecentlyApproved` đã có.
- UI: thẻ duyệt có `Primary` "Cho phép", `Ghost` "Luôn cho phép trong phiên", `Ghost` "Từ chối". "Thông tin phiên" liệt kê các quyền đã cho, mỗi quyền có nút "Thu hồi".

**D3. P2 · M — Ma trận tự duyệt trong Cài đặt › An toàn** (bảng "Tuỳ chỉnh chế độ Tự động")
- Hàng: Sửa tệp trong / ngoài dự án; lệnh an toàn / mọi lệnh; công cụ Android đọc / thao tác; MCP khác; Web; agent phụ.
- Mỗi hàng là `ChoiceChip` Tự chạy / Hỏi / Chặn.
- Danh sách "Lệnh luôn cho phép" / "Lệnh luôn chặn" theo tiền tố.
- Quy tắc cứng hiện ở cuối, không sửa được.
- Daemon: `agent-policy.mjs` đọc bảng này thay cho hằng số.

**D4. P2 · M — Quay lại / tách phiên từ một tin nhắn**

*Agent:* **Tệp:** daemon tự làm cho cả 4 agent bằng snapshot v5 (đảo ngược mọi changeId sau seq của tin nhắn). Sửa qua Bash không được theo dõi, nên phải cảnh báo. **Hội thoại:** Codex `thread/revert` / `thread/fork`; OpenCode `/revert` / `/fork`; Claude chỉ tách phiên (`--resume <id> --fork-session`).

*Daemon cần sửa:* `POST /api/sessions/:id/rewind {toSeq, files, conversation}` và `POST /api/sessions/:id/fork {atSeq}`.

*UI:* dưới bong bóng người dùng (cạnh "Chép", "Sửa & gửi lại"): `Ghost` "Quay lại đây" mở hộp xác nhận chọn "Chỉ tệp" / "Chỉ hội thoại" / "Cả hai", kèm danh sách tệp sẽ bị bỏ sửa; `Ghost` "Tách phiên từ đây" tạo "<tên> (nhánh)". Ẩn lựa chọn agent không hỗ trợ.

### E. Lệnh

**E1. P1 · M — Danh mục `/` lấy từ chính CLI**

*Agent:* Claude: `system/init` (`slash_commands`, `skills`, `agents`, `mcp_servers`, `tools`) **[kiểm tên trường]**; agy: `available_commands_update` (đã lưu); OpenCode: `GET /command`; Codex: `skills/list`.

*Daemon cần sửa:* lưu danh sách theo phiên; `/api/commands?session=` trả thêm `kind`.

*UI:* Popup `/` hiện có, chia nhóm "Trong app" / "Agent" / "Skill" / "Dự án" / "Người dùng"; mỗi dòng: tên mono, mô tả, nhãn nguồn; lệnh không chạy được headless thì làm mờ, ghi "Chỉ có trên terminal".

**E2. P2 · S — Lệnh trong app thay cho lệnh TUI** (thêm vào nhóm "Trong app" và `CommandPalette`):

| Lệnh | Việc |
|---|---|
| `/plan` | gửi tin này ở chế độ lập kế hoạch |
| `/review` | F2 |
| `/diff` | khay F3 |
| `/context` | popover B1 |
| `/rewind` | D4 |
| `/fork` | tách phiên |
| `/init` | B3 |
| `/agents` | C2 |
| `/effort` | sheet model |

### F. Xem lại và đầu ra

**F1. P1 · M — "Việc cần làm" của agent**

*Agent:* Claude: `TodoWrite` hoặc `TaskCreate/TaskUpdate`; Codex: `turn/plan/updated`; OpenCode: `GET /session/:id/todo` **[kiểm tên sự kiện]**; agy: ACP `plan` **[chưa chắc]**.

*Daemon cần sửa:* chuẩn hoá thành `{type:'todos', items:[{text, status: pending|in_progress|done}]}`.

*UI:* Dải "Việc cần làm · 3/7" ghim trên `QueueStrip`; chạm vào mở danh sách, mục đang làm in đậm; màn ≥ 1100dp có thể đặt thành cột phải; trong timeline, bước `TodoWrite` gập thành "Cập nhật việc cần làm (3/7)".

**F2. P2 · S — "Nhờ agent xem xét"**
- Codex dùng `review/start` (uncommitted / baseBranch / commit). Claude dùng `/review`. Agent khác dùng prompt mẫu.
- Daemon: `POST /api/sessions/:id/review {target}`.
- UI: nút ở màn Git và trên thẻ "Đã sửa N tệp", menu chọn "Thay đổi chưa commit" / "So với nhánh…" / "Một commit…". Kết quả là tin agent có nhãn "Xem xét".

**F3. P2 · M — Khay thay đổi của phiên**
- Dòng "12 tệp đã sửa trong phiên · +340 −88" trên ô soạn tin. Chạm vào mở danh sách gộp mọi `TurnFileChanges`, có diff và "Bỏ sửa này".
- Nguồn dữ liệu: Codex `turn/diff/updated`, OpenCode `GET /session/:id/diff`; agent khác gộp từ snapshot v5.

**F4. P3 · S — Kiểu trả lời.** Chỉ Claude: mục "Kiểu trả lời" trong sheet model, gửi `/output-style <tên>`.

**F5. P3 · S — Sự kiện hook.** Claude `--include-hook-events`, Codex `hook/started|completed` hiện thành bước mờ "Hook: …".

### Không đề xuất
- **Claude agent teams:** không chạy với `-p`/SDK.
- **Codex cloud:** cần môi trường cloud; C3 làm việc tương tự ngay trên máy.
- **Max mode:** chỉ còn ở gói cũ ([usage-limits](https://docs.grok.com/build/help/models-and-usage/usage-limits)).
- **OpenCode `/share`:** tài liệu V2 không còn **[chưa chắc]**.
- **Lập chỉ mục codebase kiểu Roo:** quá nặng cho tablet.

---

## Thứ tự làm gợi ý
1. **Sửa lỗi:** D1, phần "không tự cho phép ExitPlanMode" của A1, gắn `parentToolUseId` (C1 phía daemon).
2. **P1:** B1 → F1 → A1 → C1 → E1. Cả năm dùng chung khung "sự kiện mới → TimelineItem mới" (`question`, `plan_proposed`, `todos`, `context`, `parentToolUseId`).
3. **P2:** D2, F2, B3, D4, E2, C2, F3, D3, B2, B4; cuối cùng C3.
4. **P3:** phần còn lại.

## Cần kiểm trên máy trước khi làm
- **Claude 2.1.328:** tên trường trong `system/init`; subtype control request để đổi chế độ; định dạng trả lời `AskUserQuestion`; `/context` trong `-p`; cờ `--forward-subagent-text`.
- **Codex 0.170:** `collaborationMode` trên `turn/start`; `untrusted` còn hợp lệ không (tài liệu mới nói đã bỏ, schema trên máy vẫn có); hình dạng `collabAgentToolCall`.
- **agy:** có `sessionUpdate: plan` không; `/teamwork` sinh sự kiện gì.
- **OpenCode 1.19.6:** sự kiện todo; `agent:'plan'` có chặn sửa đúng không; khác biệt với tài liệu "V2" (route `/api/...`).

## Nguồn
Đường dẫn ghi ngay tại từng mục ở trên. Nguồn trên máy: `docs/cli-help/codex-schema`, `docs/cli-help/opencode-openapi.json`, `docs/cli-help/agy-acp/transcript.jsonl`, `claude --help` (2.1.328).
