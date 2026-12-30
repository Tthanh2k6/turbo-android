package vn.trungthanh.turboandroid

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.Locale
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class AgentInfo(
    val id: String,
    val name: String,
    val available: Boolean,
    val loggedIn: Boolean = false,
    val version: String = "",
)

data class AgentModelOption(
    val id: String,
    val label: String,
    val efforts: List<String> = emptyList(),
    val defaultEffort: String = "",
    val isDefault: Boolean = false,
    val hidden: Boolean = false,
    val description: String = "",
    val family: String = "",
)

data class AgentDetail(
    val id: String,
    val name: String,
    val installed: Boolean,
    val version: String,
    val loggedIn: Boolean,
    val authKind: String, // "subscription" | "free" | "none"
    val models: List<String>,
    val defaultModel: String,
    val modelOptions: List<AgentModelOption> = emptyList(),
    val defaultEffort: String = "",
) {
    fun toAgentInfo(): AgentInfo = AgentInfo(
        id = id,
        name = name,
        available = installed,
        loggedIn = loggedIn || authKind == "free",
        version = version,
    )
}

val AutoCompactStops = listOf(50, 60, 70, 75, 80, 85, 90, 95)

fun snapToAutoCompactStop(rawPercent: Int): Int {
    if (rawPercent in AutoCompactStops) return rawPercent
    return AutoCompactStops.minByOrNull { kotlin.math.abs(it - rawPercent) } ?: 75
}

data class AutoCompactConfig(
    val enabled: Boolean = true,
    val percent: Int = 75,
) {
    val thresholdPercent: Int
        get() = percent
}

data class HealthStatus(
    val ok: Boolean,
    val version: String,
    val agents: List<AgentInfo>,
    val error: String? = null,
)

data class SessionSummary(
    val id: String,
    val agent: String,
    val title: String,
    val cwd: String,
    val state: String,
    val createdAt: String,
    val updatedAt: String = "",
    val pinned: Boolean = false,
    val messageCount: Int = 0,
    val model: String = "",
    val effort: String = "",
    val permissionMode: String? = null,
    val autoCompact: AutoCompactConfig? = null,
)

data class ProjectItem(
    val path: String,
    val name: String,
    val pinned: Boolean,
    val sessions: List<SessionSummary>,
)

data class FsDirEntry(
    val name: String,
    val path: String,
)

data class FsDirsListing(
    val path: String,
    val parent: String?,
    val dirs: List<FsDirEntry>,
    val roots: List<String>,
)

data class JobStatus(
    val id: String,
    val kind: String,
    val state: String, // "running" | "done" | "error"
    val lines: List<String>,
    val urls: List<String>,
    val codes: List<String>,
)

data class GitHubStatus(
    val ghInstalled: Boolean,
    val loggedIn: Boolean,
    val user: String,
    val gitName: String,
    val gitEmail: String,
)

data class McpServerItem(
    val name: String,
    val command: String,
    val args: List<String>,
    val env: Map<String, String>,
    val url: String,
    val enabled: Boolean,
    val agents: List<String>,
    val locked: Boolean = false,
    val readOnly: Boolean = false,
    val sourceLabel: String = "",
)

data class McpTestResult(
    val ok: Boolean,
    val tools: List<String>,
    val error: String? = null,
)

data class SkillItem(
    val name: String,
    val description: String,
    val agent: String,
    val path: String,
    val enabled: Boolean,
    val readOnly: Boolean = false,
)

data class PluginItem(
    val id: String,
    val name: String,
    val description: String,
    val agent: String,
    val version: String,
    val marketplace: String,
    val path: String,
    val enabled: Boolean,
    val isMarketplace: Boolean = false,
)

/** Một trình duyệt mà daemon nối được qua DevTools. */
data class BrowserInfo(val name: String, val packageName: String, val tabs: Int)

/** GET /api/browser: công tắc và các trình duyệt đang mở. */
data class BrowserStatus(
    val enabled: Boolean = false,
    val browsers: List<BrowserInfo> = emptyList(),
    val error: String? = null,
)

data class DaemonSettings(
    val approvalLevel: String = "easy", // "easy" | "strict"
    val permissionMode: String = "auto", // "manual" | "accept-edits" | "plan" | "auto" | "bypass"
    val browserEnabled: Boolean = false,
    val defaultAgent: String = "claude",
    val defaultCwd: String = "/home/thanh",
    val notifyOnDone: Boolean = true,
    val autoCompact: AutoCompactConfig = AutoCompactConfig(enabled = true, percent = 75),
    val autoCompactByAgent: Map<String, AutoCompactConfig> = emptyMap(),
)

data class ApprovalItem(
    val approvalId: String,
    val tool: String,
    val inputFormatted: String,
    val summary: String,
    val risk: String,
    val mode: String = "",
    val sessionId: String = "",
)

// ───────────────────────────── v3 Data Models (Tệp, Git, Terminal, Mức dùng) ─────────────────────────────

data class FileTreeEntry(
    val name: String,
    val path: String,
    val type: String, // "dir" | "file" | "symlink"
    val size: Long = 0L,
    val mtime: String = "",
    val rawMtime: Any? = null,
    val gitStatus: String = "",
)

data class FileTreeResponse(
    val path: String,
    val entries: List<FileTreeEntry>,
)

data class FileContentResponse(
    val path: String,
    val size: Long,
    val mtime: String,
    val rawMtime: Any?,
    val encoding: String, // "utf8" | "binary"
    val text: String?,
)

data class SaveFileResult(
    val ok: Boolean,
    val conflict409: Boolean = false,
    val newRawMtime: Any? = null,
    val newMtime: String = "",
    val error: String? = null,
)

data class FileSearchHit(
    val path: String,
    val name: String,
    val type: String = "file",
    val line: Int? = null,
    val column: Int? = null,
    val preview: String = "",
)

data class GitRepoItem(
    val path: String,
    val name: String,
    val branch: String = "",
)

data class GitFileChange(
    val path: String,
    val status: String, // "M" | "A" | "D" | "R" | "U" | "C"
    val oldPath: String = "",
)

data class GitStatusResponse(
    val branch: String,
    val upstream: String,
    val ahead: Int,
    val behind: Int,
    val staged: List<GitFileChange>,
    val unstaged: List<GitFileChange>,
    val untracked: List<GitFileChange>,
    val conflicts: List<GitFileChange>,
    val isRepo: Boolean = true,
)

data class GitCommitEntry(
    val hash: String,
    val shortHash: String,
    val subject: String,
    val author: String,
    val date: String,
    val refs: String = "",
)

data class GitBranchItem(
    val name: String,
    val current: Boolean,
    val isRemote: Boolean = false,
    val upstream: String = "",
    val lastCommit: String = "",
)

data class GitBranchesResponse(
    val current: String,
    val branches: List<GitBranchItem>,
)

data class TerminalSessionInfo(
    val id: String,
    val cwd: String,
    val cols: Int = 80,
    val rows: Int = 24,
    val createdAt: String = "",
    val title: String = "",
    val alive: Boolean = true,
    val state: String = "running",
)

data class UsageLimitBar(
    val label: String,
    val usedPercent: Double,
    val resetsAt: String,
    val windowMinutes: Int = 0,
)

data class UsageTokenTotals(
    val input: Long = 0L,
    val output: Long = 0L,
    val cache: Long = 0L,
    val turns: Int = 0,
) {
    val total: Long get() = input + output + cache
}

data class UsageDayPoint(
    val date: String,
    val label: String,
    val input: Long = 0L,
    val output: Long = 0L,
    val cache: Long = 0L,
    val total: Long = 0L,
    val costUsd: Double = 0.0,
)

data class AgentUsageCardData(
    val id: String,
    val name: String,
    val source: String,
    val limits: List<UsageLimitBar>,
    val tokens: UsageTokenTotals,
    val costUsd: Double?,
    val byDay: List<UsageDayPoint>,
    val note: String,
)

data class StorageMountStat(
    val mount: String,
    val usedBytes: Long,
    val totalBytes: Long,
    val usedPercent: Double,
)

data class SystemMiniStats(
    val cpuPercent: Double? = null,
    val cpuCores: Int = 0,
    val loadAvg: String = "",
    val ramUsedBytes: Long = 0L,
    val ramTotalBytes: Long = 0L,
    val dataStorage: StorageMountStat? = null,
    val sdcardStorage: StorageMountStat? = null,
    val batteryPercent: Int? = null,
    val batteryCharging: Boolean = false,
    val temperatureC: Double? = null,
    val uptimeSeconds: Long = 0L,
    val source: String = "/proc & dumpsys battery",
)

data class ListeningPortItem(
    val port: Int,
    val address: String = "127.0.0.1",
    val process: String = "",
    val pid: Int = 0,
    val proto: String = "tcp",
)

data class UsageResponse(
    val generatedAt: String,
    val range: String,
    val agents: List<AgentUsageCardData>,
    val system: SystemMiniStats? = null,
    val ports: List<ListeningPortItem> = emptyList(),
)

// ───────────────────────────── v4 Data Models (Đính kèm, Lệnh /, Thông báo, Pull Request) ─────────────────────────────

data class UploadedAttachment(
    val path: String,
    val name: String,
    val mime: String,
    val size: Long,
)

data class MessageAttachment(
    val path: String,
    val name: String,
    val mime: String = "",
    val size: Long = 0L,
    val thumbnail: ImageBitmap? = null,
) {
    val isImage: Boolean
        get() {
            val lowerMime = mime.lowercase()
            val ext = name.ifEmpty { path }.substringAfterLast('.', "").lowercase()
            return lowerMime.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
        }
}

data class SlashCommandItem(
    val name: String, // e.g. "clear", "model", "compact", "status", or custom command name without leading '/'
    val description: String,
    val isBuiltIn: Boolean = false,
    val agent: String = "",
    val source: String = "",
) {
    val displayCommand: String get() = if (name.startsWith("/")) name else "/$name"
}

data class GitHubPrCheckItem(
    val name: String,
    val status: String,
    val conclusion: String,
    val stateKind: String, // "success" | "failure" | "pending" | "neutral"
    val url: String = "",
    val workflow: String = "",
    val description: String = "",
)

data class GitHubPrSummary(
    val number: Int,
    val title: String,
    val headRefName: String,
    val baseRefName: String = "",
    val state: String, // "OPEN" | "CLOSED" | "MERGED"
    val isDraft: Boolean = false,
    val url: String = "",
    val updatedAt: String = "",
    val author: String = "",
    val checkState: String = "none", // "success" | "failure" | "pending" | "none"
    val checksPassed: Int = 0,
    val checksFailed: Int = 0,
    val checksPending: Int = 0,
    val checksTotal: Int = 0,
)

data class GitHubPrReviewItem(
    val id: String,
    val author: String,
    val state: String, // "APPROVED" | "CHANGES_REQUESTED" | "COMMENTED" | "PENDING"
    val body: String,
    val submittedAt: String,
)

data class GitHubPrCommentItem(
    val id: String,
    val author: String,
    val body: String,
    val createdAt: String,
    val path: String = "",
    val line: Int? = null,
)

data class GitHubPrFileItem(
    val path: String,
    val additions: Int = 0,
    val deletions: Int = 0,
    val status: String = "",
)

data class GitHubPrDetail(
    val summary: GitHubPrSummary,
    val body: String,
    val checks: List<GitHubPrCheckItem>,
    val reviews: List<GitHubPrReviewItem>,
    val comments: List<GitHubPrCommentItem>,
    val files: List<GitHubPrFileItem>,
)

data class GitHubCreatePrResponse(
    val job: JobStatus? = null,
    val number: Int? = null,
    val url: String = "",
)

// ───────────────────────────── v5 Data Models (Thay đổi tệp, Hàng đợi, Lịch chạy) ─────────────────────────────

data class AgentFileChangeItem(
    val changeId: String,
    val path: String,
    val diff: String,
    val added: Int,
    val removed: Int,
    val tool: String = "",
    val ts: String = "",
    val reverted: Boolean = false,
)

data class RevertFileChangeResult(
    val ok: Boolean,
    val conflict409: Boolean = false,
    val currentDiff: String = "",
    val message: String = "",
)

data class QueuedPromptItem(
    val id: String,
    val text: String,
    val attachments: List<String> = emptyList(),
    val createdAt: String = "",
)

data class SessionQueueState(
    val items: List<QueuedPromptItem> = emptyList(),
    val paused: Boolean = false,
)

data class TodoItem(
    val text: String,
    val status: String = "pending", // "pending" | "in_progress" | "completed" | "cancelled"
)

data class ScheduleNewSessionSpec(
    val agent: String = "claude",
    val cwd: String = "/home/thanh",
    val model: String = "",
)

data class ScheduleLimitGate(
    val agent: String,
    val percent: Int,
)

data class ScheduleLastRunInfo(
    val ranAt: String = "",
    val status: String = "", // "ok" | "running" | "skipped" | "error"
    val summary: String = "",
    val sessionId: String = "",
)

data class ScheduleItem(
    val id: String,
    val text: String,
    val enabled: Boolean = true,
    val at: String = "",
    val cron: String = "",
    val sessionId: String = "",
    val newSession: ScheduleNewSessionSpec? = null,
    val onlyIfLimitBelow: ScheduleLimitGate? = null,
    val lastRun: ScheduleLastRunInfo? = null,
    val createdAt: String = "",
)

data class ScheduleRunNowResult(
    val ok: Boolean,
    val sessionId: String = "",
    val schedule: ScheduleItem? = null,
    val message: String = "",
)

/** Một lựa chọn trong câu hỏi của agent (sự kiện SSE `question`). */
data class AgentQuestionOption(
    val label: String,
    val description: String = "",
)

/** Một câu hỏi con trong sự kiện SSE `question`. */
data class AgentQuestionItem(
    val id: String = "",
    val question: String,
    val header: String = "",
    val options: List<AgentQuestionOption> = emptyList(),
    val multiSelect: Boolean = false,
)

/** Một bước tóm tắt kèm theo kế hoạch đề xuất (sự kiện SSE `plan_proposed`). */
data class PlanStepItem(
    val text: String,
    val status: String = "pending",
)

sealed class TimelineItem {
    abstract val id: String
    abstract val seq: Int
    abstract val ts: String

    data class UserMessage(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val text: String,
        val attachments: List<MessageAttachment> = emptyList(),
    ) : TimelineItem()

    data class AssistantMessage(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val text: String,
        val partial: Boolean,
    ) : TimelineItem()

    data class ToolStep(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val toolUseId: String,
        val tool: String,
        val inputFormatted: String,
        val summary: String,
        val isDone: Boolean = false,
        val ok: Boolean = true,
        val resultText: String = "",
        val hasImage: Boolean = false,
    ) : TimelineItem()

    data class ApprovalNotice(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val approvalId: String,
        val summary: String,
        val decision: String,
        val by: String,
    ) : TimelineItem()

    data class TurnFileChanges(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val changes: List<AgentFileChangeItem>,
    ) : TimelineItem()

    data class TurnResult(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val costUsd: Double?,
        val costCumulative: Double? = null,
        val durationMs: Long,
        val numTurns: Int,
        val inputTokens: Int,
        val outputTokens: Int,
        val contextTokens: Long = 0L,
        val contextWindow: Long = 0L,
    ) : TimelineItem()

    data class CompactedNotice(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val beforeTokens: Long = 0L,
        val afterTokens: Long = 0L,
        val detail: String = "",
    ) : TimelineItem()

    data class ErrorNotice(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val message: String,
    ) : TimelineItem()

    data class AgentQuestion(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val questionId: String,
        val questions: List<AgentQuestionItem>,
        val resolved: Boolean = false,
        val cancelled: Boolean = false,
        val answerSummary: String = "",
    ) : TimelineItem()

    data class PlanProposal(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val planId: String,
        val text: String,
        val steps: List<PlanStepItem> = emptyList(),
        val resolved: Boolean = false,
        val decision: String = "",
        val mode: String = "",
        val cancelled: Boolean = false,
    ) : TimelineItem()

    /**
     * Thẻ Agent phụ (Agent/Task) hoặc Lệnh nền (Bash chạy nền), gộp các pha của sự kiện SSE `task`,
     * dự phòng từ `tool_use`/`tool_result` khi daemon cũ chưa gửi `task`, và gom các bước con theo `parentToolUseId`.
     */
    data class SubagentTask(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val toolUseId: String,
        val taskId: String = "",
        val toolName: String = "Agent",
        val isBackgroundBash: Boolean = false,
        val description: String = "",
        val prompt: String = "",
        val subagentType: String = "",
        val model: String = "",
        val background: Boolean = false,
        val status: String = "running",
        val tokens: Long? = null,
        val toolUses: Int? = null,
        val durationMs: Long? = null,
        val lastTool: String = "",
        val summary: String = "",
        val resultText: String = "",
        val resultOk: Boolean = true,
        val resultReceived: Boolean = false,
        val hasTaskEvents: Boolean = false,
        val inputFormatted: String = "",
        val childItems: List<TimelineItem> = emptyList(),
    ) : TimelineItem()
}

object DaemonConfig {
    private const val PREFS_NAME = "turbo_android_prefs"
    private const val KEY_URL = "daemon_url"
    private const val KEY_TOKEN = "daemon_token"
    private const val KEY_TOKEN_FILE_MTIME = "token_file_mtime"
    private const val KEY_SELECTED_AGENT = "selected_agent"
    private const val KEY_SELECTED_PROJECT = "selected_project_path"
    private const val KEY_NOTIFY_ON_DONE = "notify_on_done"
    const val DEFAULT_URL = "http://127.0.0.1:8765"
    const val DEFAULT_AGENT = "claude"
    const val DEFAULT_PROJECT_PATH = "/home/thanh"

    fun loadUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_URL, DEFAULT_URL)?.trim()?.ifEmpty { DEFAULT_URL } ?: DEFAULT_URL
    }

    fun loadSelectedAgent(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_SELECTED_AGENT, DEFAULT_AGENT)?.trim()?.lowercase().orEmpty()
        return if (saved in setOf("claude", "codex", "agy", "opencode")) saved else DEFAULT_AGENT
    }

    fun saveSelectedAgent(context: Context, agentId: String) {
        val clean = agentId.trim().lowercase().ifEmpty { DEFAULT_AGENT }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED_AGENT, clean)
            .apply()
    }

    fun loadSelectedProjectPath(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_SELECTED_PROJECT, DEFAULT_PROJECT_PATH)?.trim()?.ifEmpty { DEFAULT_PROJECT_PATH }
            ?: DEFAULT_PROJECT_PATH
    }

    fun saveSelectedProjectPath(context: Context, path: String) {
        val clean = path.trim().ifEmpty { DEFAULT_PROJECT_PATH }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED_PROJECT, clean)
            .apply()
    }

    fun loadNotifyOnDone(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_NOTIFY_ON_DONE, true)
    }

    fun saveNotifyOnDone(context: Context, notifyOnDone: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_NOTIFY_ON_DONE, notifyOnDone)
            .apply()
    }

    /**
     * Đọc token từ filesDir/token (do PM chép qua USB) hoặc từ SharedPreferences nếu người dùng
     * dán trực tiếp trong màn Cài đặt. Nếu file filesDir/token mới được cập nhật qua USB,
     * ưu tiên lấy giá trị từ file.
     */
    fun loadToken(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedToken = prefs.getString(KEY_TOKEN, "")?.trim().orEmpty()
        val lastFileMtime = prefs.getLong(KEY_TOKEN_FILE_MTIME, 0L)

        val tokenFile = File(context.filesDir, "token")
        val fileToken = try {
            if (tokenFile.exists() && tokenFile.isFile) {
                tokenFile.readText(Charsets.UTF_8).trim()
            } else {
                ""
            }
        } catch (_: Exception) {
            ""
        }

        if (fileToken.isNotEmpty()) {
            val mtime = tokenFile.lastModified()
            if (savedToken.isEmpty() || mtime > lastFileMtime) {
                prefs.edit()
                    .putString(KEY_TOKEN, fileToken)
                    .putLong(KEY_TOKEN_FILE_MTIME, mtime)
                    .apply()
                return fileToken
            }
        }
        return savedToken.ifEmpty { fileToken }
    }

    fun readTokenFromFileOnly(context: Context): String {
        val tokenFile = File(context.filesDir, "token")
        return try {
            if (tokenFile.exists()) tokenFile.readText(Charsets.UTF_8).trim() else ""
        } catch (_: Exception) {
            ""
        }
    }

    fun saveConfig(context: Context, url: String, token: String) {
        val cleanUrl = url.trim().trimEnd('/').ifEmpty { DEFAULT_URL }
        val cleanToken = token.trim()
        val tokenFile = File(context.filesDir, "token")
        var mtime = 0L
        if (cleanToken.isNotEmpty()) {
            try {
                tokenFile.writeText(cleanToken, Charsets.UTF_8)
                mtime = tokenFile.lastModified()
            } catch (_: Exception) {
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_URL, cleanUrl)
            .putString(KEY_TOKEN, cleanToken)
            .putLong(KEY_TOKEN_FILE_MTIME, mtime)
            .apply()
    }
}

object DaemonApi {

    val defaultAgents = listOf(
        AgentInfo("claude", "Claude Code", available = true, loggedIn = true, version = "2.1.312"),
        AgentInfo("codex", "Codex", available = true, loggedIn = false, version = "0.170.0"),
        AgentInfo("agy", "Antigravity (agy)", available = true, loggedIn = false, version = "1.5.12"),
        AgentInfo("opencode", "OpenCode", available = true, loggedIn = true, version = "1.19.6"),
    )

    val defaultAgentDetails = listOf(
        AgentDetail(
            id = "claude",
            name = "Claude Code",
            installed = true,
            version = "2.1.312",
            loggedIn = true,
            authKind = "subscription",
            models = listOf(
                "default",
                "opus",
                "sonnet",
                "haiku",
                "claude-opus-5-5",
                "claude-sonnet-5-5",
                "claude-haiku-5-5",
                "claude-fable-5-2",
            ),
            defaultModel = "opus",
            modelOptions = listOf(
                AgentModelOption(
                    id = "default",
                    label = "Mặc định CLI",
                    efforts = listOf("low", "medium", "high", "xhigh", "max"),
                    defaultEffort = "high",
                    isDefault = false,
                    family = "Cấu hình nhanh",
                ),
                AgentModelOption(
                    id = "opus",
                    label = "Opus 5.5",
                    efforts = listOf("low", "medium", "high", "xhigh", "max"),
                    defaultEffort = "high",
                    isDefault = true,
                    family = "Claude 5.5",
                ),
                AgentModelOption(
                    id = "sonnet",
                    label = "Sonnet 5.5",
                    efforts = listOf("low", "medium", "high", "xhigh", "max"),
                    defaultEffort = "medium",
                    isDefault = false,
                    family = "Claude 5.5",
                ),
                AgentModelOption(
                    id = "haiku",
                    label = "Haiku 5.5",
                    efforts = listOf("low", "medium", "high"),
                    defaultEffort = "medium",
                    isDefault = false,
                    family = "Claude 5.5",
                ),
                AgentModelOption(
                    id = "claude-opus-5-5",
                    label = "Claude Opus 5.5 (ID đầy đủ)",
                    efforts = listOf("low", "medium", "high", "xhigh", "max"),
                    defaultEffort = "high",
                    isDefault = false,
                    family = "Claude 5.5",
                ),
                AgentModelOption(
                    id = "claude-sonnet-5-5",
                    label = "Claude Sonnet 5.5 (ID đầy đủ)",
                    efforts = listOf("low", "medium", "high", "xhigh", "max"),
                    defaultEffort = "medium",
                    isDefault = false,
                    family = "Claude 5.5",
                ),
                AgentModelOption(
                    id = "claude-haiku-5-5",
                    label = "Claude Haiku 5.5 (ID đầy đủ)",
                    efforts = listOf("low", "medium", "high"),
                    defaultEffort = "medium",
                    isDefault = false,
                    family = "Claude 5.5",
                ),
                AgentModelOption(
                    id = "claude-fable-5-2",
                    label = "Claude Fable 5.2",
                    efforts = listOf("medium", "high", "xhigh", "max"),
                    defaultEffort = "high",
                    isDefault = false,
                    family = "Claude Fable",
                ),
            ),
            defaultEffort = "high",
        ),
        AgentDetail(
            id = "codex",
            name = "Codex",
            installed = true,
            version = "0.170.0",
            loggedIn = false,
            authKind = "none",
            models = listOf("gpt-5-codex", "o3", "o4-mini"),
            defaultModel = "gpt-5-codex",
            modelOptions = listOf(
                AgentModelOption(
                    id = "gpt-5-codex",
                    label = "GPT-5 Codex",
                    efforts = listOf("low", "medium", "high", "xhigh"),
                    defaultEffort = "medium",
                    isDefault = true,
                    family = "GPT / Codex",
                ),
                AgentModelOption(
                    id = "o3",
                    label = "OpenAI o3",
                    efforts = listOf("low", "medium", "high"),
                    defaultEffort = "medium",
                    isDefault = false,
                    family = "O-Series",
                ),
                AgentModelOption(
                    id = "o4-mini",
                    label = "OpenAI o4-mini",
                    efforts = listOf("low", "medium", "high"),
                    defaultEffort = "medium",
                    isDefault = false,
                    family = "O-Series",
                ),
            ),
            defaultEffort = "medium",
        ),
        AgentDetail(
            id = "agy",
            name = "Antigravity (agy)",
            installed = true,
            version = "1.5.12",
            loggedIn = false,
            authKind = "none",
            models = listOf(
                "gemini-4-argon",
                "gemini-4-carbon",
                "gemini-4-hydrogen",
                "claude-sonnet-5-5",
                "claude-opus-5-5",
                "gpt-oss-120b",
            ),
            defaultModel = "gemini-4-argon",
            modelOptions = listOf(
                AgentModelOption(
                    id = "gemini-4-argon",
                    label = "Gemini 4 Argon",
                    efforts = listOf("low", "medium", "high"),
                    defaultEffort = "medium",
                    isDefault = true,
                    family = "Gemini 4",
                ),
                AgentModelOption(
                    id = "gemini-4-carbon",
                    label = "Gemini 4 Carbon",
                    efforts = listOf("low", "medium", "high"),
                    defaultEffort = "medium",
                    isDefault = false,
                    family = "Gemini 4",
                ),
                AgentModelOption(
                    id = "gemini-4-hydrogen",
                    label = "Gemini 4 Hydrogen",
                    efforts = listOf("low", "medium", "high", "xhigh"),
                    defaultEffort = "medium",
                    isDefault = false,
                    family = "Gemini 4",
                ),
                AgentModelOption(
                    id = "claude-sonnet-5-5",
                    label = "Claude Sonnet 5.5 (Antigravity)",
                    efforts = listOf("low", "medium", "high"),
                    defaultEffort = "medium",
                    isDefault = false,
                    family = "Claude trên Antigravity",
                ),
                AgentModelOption(
                    id = "claude-opus-5-5",
                    label = "Claude Opus 5.5 (Antigravity)",
                    efforts = listOf("low", "medium", "high"),
                    defaultEffort = "high",
                    isDefault = false,
                    family = "Claude trên Antigravity",
                ),
                AgentModelOption(
                    id = "gpt-oss-120b",
                    label = "GPT-OSS 120B",
                    efforts = listOf("medium"),
                    defaultEffort = "medium",
                    isDefault = false,
                    family = "GPT-OSS",
                ),
            ),
            defaultEffort = "medium",
        ),
        AgentDetail(
            id = "opencode",
            name = "OpenCode",
            installed = true,
            version = "1.19.6",
            loggedIn = true,
            authKind = "free",
            models = listOf("opencode/deepseek-v4.1-flash-free", "opencode/glm-5.3-flash-free", "opencode/big-pickle"),
            defaultModel = "opencode/deepseek-v4.1-flash-free",
            modelOptions = listOf(
                AgentModelOption(
                    id = "opencode/deepseek-v4.1-flash-free",
                    label = "DeepSeek v4.1 Flash (Free)",
                    efforts = listOf("minimal", "low", "medium", "high", "max"),
                    defaultEffort = "medium",
                    isDefault = true,
                    family = "OpenCode Zen",
                ),
                AgentModelOption(
                    id = "opencode/glm-5.3-flash-free",
                    label = "GLM 5.3 Flash (Free)",
                    efforts = listOf("minimal", "low", "medium", "high", "max"),
                    defaultEffort = "medium",
                    isDefault = false,
                    family = "OpenCode Zen",
                ),
                AgentModelOption(
                    id = "opencode/big-pickle",
                    label = "Big Pickle (Free)",
                    efforts = emptyList(),
                    defaultEffort = "",
                    isDefault = false,
                    family = "OpenCode Zen",
                ),
            ),
            defaultEffort = "medium",
        ),
    )

    fun prettifyModelLabel(rawId: String): String {
        val clean = rawId.trim()
        if (clean.isEmpty()) return "Mặc định"
        return when (clean.lowercase()) {
            "default" -> "Mặc định CLI"
            "opus", "claude-opus-5-5" -> "Opus 5.5"
            "sonnet", "claude-sonnet-5-5" -> "Sonnet 5.5"
            "haiku", "claude-haiku-5-5" -> "Haiku 5.5"
            "claude-fable-5-2", "fable" -> "Fable 5.2"
            "claude-opus-4-6" -> "Opus 4.6"
            "claude-sonnet-4-6" -> "Sonnet 4.6"
            "claude-haiku-4-5" -> "Haiku 4.5"
            "gemini-4-argon" -> "Gemini 4 Argon"
            "gemini-4-carbon" -> "Gemini 4 Carbon"
            "gemini-4-hydrogen" -> "Gemini 4 Hydrogen"
            "gemini-4-neon" -> "Gemini 4 Neon"
            "gpt-5-codex" -> "GPT-5 Codex"
            "gpt-6-astra" -> "GPT-6 Astra"
            else -> {
                val tail = clean.substringAfterLast('/')
                tail.split('-', '_')
                    .filter { it.isNotEmpty() }
                    .joinToString(" ") { part ->
                        when (part.lowercase()) {
                            "gpt" -> "GPT"
                            "oss" -> "OSS"
                            "glm" -> "GLM"
                            "cli" -> "CLI"
                            else -> part.replaceFirstChar { ch ->
                                if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
                            }
                        }
                    }
            }
        }
    }

    fun inferModelFamily(agentId: String, modelId: String, label: String): String {
        val lower = modelId.lowercase()
        val labelLower = label.lowercase()
        return when {
            lower == "default" -> "Mặc định"
            lower.contains("gemini-4") || labelLower.contains("gemini 4") -> "Gemini 4"
            lower.contains("gemini") -> "Gemini"
            lower.contains("fable") -> "Claude Fable"
            lower.contains("opus") || lower.contains("sonnet") || lower.contains("haiku") || lower.startsWith("claude") -> {
                if (agentId.equals("agy", ignoreCase = true)) "Claude trên Antigravity"
                else if (lower.contains("5-5") || lower in setOf("opus", "sonnet", "haiku")) "Claude 5.5"
                else "Claude"
            }
            lower.contains("codex") || lower.contains("astra") || lower.startsWith("gpt-5") || lower.startsWith("gpt-6") -> "GPT / Codex"
            lower.startsWith("o1") || lower.startsWith("o3") || lower.startsWith("o4") -> "Dòng O-Series"
            lower.contains("gpt-oss") -> "GPT-OSS"
            lower.contains("/") -> {
                val provider = modelId.substringBefore('/').trim()
                when (provider.lowercase()) {
                    "opencode" -> "OpenCode Zen"
                    "anthropic" -> "Anthropic"
                    "openai" -> "OpenAI"
                    "google", "gemini" -> "Google Gemini"
                    "deepseek" -> "DeepSeek"
                    else -> provider.replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale.US) else it.toString() }
                }
            }
            else -> when (agentId.lowercase()) {
                "claude" -> "Claude"
                "codex" -> "Codex"
                "agy" -> "Antigravity"
                "opencode" -> "OpenCode"
                else -> "Khác"
            }
        }
    }

    private fun defaultEffortsForAgent(agentId: String, modelId: String): List<String> {
        val lowerModel = modelId.lowercase()
        return when (agentId.lowercase()) {
            "claude" -> listOf("low", "medium", "high", "xhigh", "max")
            "codex" -> listOf("low", "medium", "high", "xhigh")
            "opencode" -> if (lowerModel.contains("big-pickle")) emptyList() else listOf("minimal", "low", "medium", "high", "max")
            "agy" -> {
                when {
                    lowerModel.contains("orchestrator") -> emptyList()
                    lowerModel.contains("hydrogen") -> listOf("low", "medium", "high", "xhigh")
                    lowerModel.contains("gemini") || lowerModel.contains("claude") -> listOf("low", "medium", "high")
                    else -> emptyList()
                }
            }
            else -> emptyList()
        }
    }

    fun parseAutoCompactObject(rawNode: Any?): AutoCompactConfig? {
        return when (rawNode) {
            is JSONObject -> {
                val enabled = rawNode.optBoolean("enabled", true)
                val pct = snapToAutoCompactStop(rawNode.optInt("percent", rawNode.optInt("threshold", 75)))
                AutoCompactConfig(enabled = enabled, percent = pct)
            }
            is Boolean -> AutoCompactConfig(enabled = rawNode, percent = 75)
            is Number -> AutoCompactConfig(enabled = true, percent = snapToAutoCompactStop(rawNode.toInt()))
            else -> null
        }
    }

    private fun parseAutoCompactByAgentMap(obj: JSONObject?): Map<String, AutoCompactConfig> {
        if (obj == null) return emptyMap()
        val result = LinkedHashMap<String, AutoCompactConfig>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next().trim().lowercase()
            if (k.isEmpty()) continue
            val parsed = parseAutoCompactObject(obj.opt(k))
            if (parsed != null) {
                result[k] = parsed
            }
        }
        return result
    }

    private fun extractErrorMessage(code: Int, raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            try {
                val obj = JSONObject(trimmed)
                val err = obj.optString("error").ifEmpty { obj.optString("message") }
                if (err.isNotBlank()) return err
            } catch (_: Exception) {
            }
        }
        return if (trimmed.isNotEmpty()) "HTTP $code: $trimmed" else "HTTP $code"
    }

    private fun openConnection(
        baseUrl: String,
        path: String,
        token: String,
        method: String = "GET",
        connectTimeoutMs: Int = 5000,
        readTimeoutMs: Int = 15000,
    ): HttpURLConnection {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val conn = (URL("$cleanBase$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            setRequestProperty("Accept", "application/json")
            if (token.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${token.trim()}")
            }
        }
        return conn
    }

    private fun requestJson(
        baseUrl: String,
        path: String,
        token: String,
        method: String = "GET",
        bodyObj: JSONObject? = null,
        readTimeoutMs: Int = 15000,
    ): Result<String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(
                baseUrl = baseUrl,
                path = path,
                token = token,
                method = method,
                readTimeoutMs = readTimeoutMs,
            )
            if (bodyObj != null || method == "POST" || method == "PATCH" || method == "PUT") {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val payload = (bodyObj?.toString() ?: "{}").toByteArray(Charsets.UTF_8)
                conn.outputStream.use { it.write(payload) }
            }
            val code = conn.responseCode
            val raw = readBody(conn)
            if (code !in 200..299) {
                Result.failure(IllegalStateException(extractErrorMessage(code, raw)))
            } else {
                Result.success(raw)
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = try {
            if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        } catch (_: Exception) {
            conn.errorStream
        } ?: return ""
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun parseSessionObject(s: JSONObject, fallbackCwd: String = "/home/thanh"): SessionSummary? {
        val id = s.optString("id")
        if (id.isEmpty()) return null
        val createdAt = s.optString("createdAt", "")
        val updatedAt = s.optString("updatedAt", "").ifEmpty { createdAt }
        val permMode = if (s.has("permissionMode") && !s.isNull("permissionMode")) {
            s.optString("permissionMode", "").trim().takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val effort = s.optString("effort", s.optString("reasoningEffort", "")).trim()
        val autoCompact = parseAutoCompactObject(s.opt("autoCompact"))
        return SessionSummary(
            id = id,
            agent = s.optString("agent", "claude"),
            title = s.optString("title", "").ifEmpty { "Phiên ${id.take(6)}" },
            cwd = s.optString("cwd", fallbackCwd).ifEmpty { fallbackCwd },
            state = s.optString("state", "idle"),
            createdAt = createdAt,
            updatedAt = updatedAt,
            pinned = s.optBoolean("pinned", false),
            messageCount = s.optInt("messageCount", 0),
            model = s.optString("model", ""),
            effort = effort,
            permissionMode = permMode,
            autoCompact = autoCompact,
        )
    }

    private fun parseJobResponse(raw: String, fallbackKind: String = "job"): Result<JobStatus> {
        return try {
            val root = JSONObject(raw.ifBlank { "{}" })
            val obj = root.optJSONObject("job") ?: root
            val id = obj.optString("id").ifEmpty { obj.optString("jobId") }
            if (id.isEmpty()) {
                return Result.failure(IllegalStateException("Daemon không trả về job id"))
            }
            val lines = mutableListOf<String>()
            val linesArr = obj.optJSONArray("lines")
            if (linesArr != null) {
                for (i in 0 until linesArr.length()) {
                    lines.add(linesArr.optString(i))
                }
            }
            val urls = mutableListOf<String>()
            val urlsArr = obj.optJSONArray("urls")
            if (urlsArr != null) {
                for (i in 0 until urlsArr.length()) {
                    val u = urlsArr.optString(i).trim()
                    if (u.isNotEmpty()) urls.add(u)
                }
            }
            val codes = mutableListOf<String>()
            val codesArr = obj.optJSONArray("codes")
            if (codesArr != null) {
                for (i in 0 until codesArr.length()) {
                    val c = codesArr.optString(i).trim()
                    if (c.isNotEmpty()) codes.add(c)
                }
            }
            Result.success(
                JobStatus(
                    id = id,
                    kind = obj.optString("kind", fallbackKind).ifEmpty { fallbackKind },
                    state = obj.optString("state", "running").ifEmpty { "running" },
                    lines = lines,
                    urls = urls,
                    codes = codes,
                ),
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ───────────────────────────── Health ─────────────────────────────

    fun fetchHealth(baseUrl: String, token: String): HealthStatus {
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(baseUrl, "/api/health", token)
            val code = conn.responseCode
            val raw = readBody(conn)
            if (code !in 200..299) {
                val msg = try {
                    JSONObject(raw).optString("error").ifEmpty { "HTTP $code" }
                } catch (_: Exception) {
                    if (code == 401 || code == 403) "Sai hoặc thiếu token xác thực (HTTP $code)" else "HTTP $code"
                }
                return HealthStatus(ok = false, version = "", agents = defaultAgents, error = msg)
            }
            val obj = JSONObject(raw)
            val ok = obj.optBoolean("ok", true)
            val version = obj.optString("version", "0.2.0")
            val arr = obj.optJSONArray("agents")
            val parsedAgents = mutableListOf<AgentInfo>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val id = a.optString("id")
                    val name = a.optString("name").ifEmpty {
                        when (id) {
                            "claude" -> "Claude Code"
                            "codex" -> "Codex"
                            "agy" -> "Antigravity (agy)"
                            "opencode" -> "OpenCode"
                            else -> id
                        }
                    }
                    val available = a.optBoolean("installed", a.optBoolean("available", false))
                    val loggedIn = if (a.has("loggedIn")) a.optBoolean("loggedIn", false) else available
                    parsedAgents.add(
                        AgentInfo(
                            id = id,
                            name = name,
                            available = available,
                            loggedIn = loggedIn,
                            version = a.optString("version", ""),
                        ),
                    )
                }
            }
            HealthStatus(
                ok = ok,
                version = version,
                agents = parsedAgents.ifEmpty { defaultAgents },
                error = null,
            )
        } catch (e: Exception) {
            HealthStatus(
                ok = false,
                version = "",
                agents = defaultAgents,
                error = "Không kết nối được daemon (${e.javaClass.simpleName}: ${e.message ?: "kiểm tra daemon đã chạy chưa"})",
            )
        } finally {
            conn?.disconnect()
        }
    }

    // ───────────────────────────── Projects & File System ─────────────────────────────

    fun fetchProjects(baseUrl: String, token: String): Result<List<ProjectItem>> {
        val res = requestJson(baseUrl, "/api/projects", token)
        return res.mapCatching { raw ->
            val trimmed = raw.trim()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> JSONObject(trimmed).optJSONArray("projects") ?: JSONArray()
                else -> JSONArray()
            }
            val projects = mutableListOf<ProjectItem>()
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val path = p.optString("path").ifEmpty { "/home/thanh" }
                val name = p.optString("name").ifEmpty {
                    path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
                }
                val pinned = p.optBoolean("pinned", false)
                val sArr = p.optJSONArray("sessions")
                val sessions = mutableListOf<SessionSummary>()
                if (sArr != null) {
                    for (j in 0 until sArr.length()) {
                        val sObj = sArr.optJSONObject(j) ?: continue
                        val parsed = parseSessionObject(sObj, fallbackCwd = path)
                        if (parsed != null) sessions.add(parsed)
                    }
                }
                projects.add(
                    ProjectItem(
                        path = path,
                        name = name,
                        pinned = pinned,
                        sessions = sessions,
                    ),
                )
            }
            projects
        }
    }

    fun addProject(baseUrl: String, token: String, path: String): Result<Unit> {
        val body = JSONObject().put("path", path.trim())
        return requestJson(baseUrl, "/api/projects", token, method = "POST", bodyObj = body).map { }
    }

    fun removeProject(baseUrl: String, token: String, path: String): Result<Unit> {
        val enc = URLEncoder.encode(path.trim(), "UTF-8")
        return requestJson(baseUrl, "/api/projects?path=$enc", token, method = "DELETE").map { }
    }

    fun updateProjectPin(baseUrl: String, token: String, path: String, pinned: Boolean): Result<Unit> {
        val body = JSONObject().put("path", path.trim()).put("pinned", pinned)
        return requestJson(baseUrl, "/api/projects", token, method = "PATCH", bodyObj = body).map { }
    }

    fun fetchFsDirs(baseUrl: String, token: String, path: String = "/home/thanh"): Result<FsDirsListing> {
        val enc = URLEncoder.encode(path.trim().ifEmpty { "/home/thanh" }, "UTF-8")
        return requestJson(baseUrl, "/api/fs/dirs?path=$enc", token).mapCatching { raw ->
            val obj = JSONObject(raw)
            val resolvedPath = obj.optString("path", path)
            val parentVal = if (obj.isNull("parent")) null else obj.optString("parent", "").takeIf { it.isNotEmpty() }
            val dirs = mutableListOf<FsDirEntry>()
            val dirsArr = obj.optJSONArray("dirs")
            if (dirsArr != null) {
                for (i in 0 until dirsArr.length()) {
                    val item = dirsArr.opt(i)
                    when (item) {
                        is JSONObject -> {
                            val dPath = item.optString("path")
                            val dName = item.optString("name").ifEmpty {
                                dPath.trimEnd('/').substringAfterLast('/')
                            }
                            if (dName.isNotEmpty() && dPath.isNotEmpty()) {
                                dirs.add(FsDirEntry(name = dName, path = dPath))
                            }
                        }
                        is String -> {
                            val dName = item.trimEnd('/').substringAfterLast('/').ifEmpty { item }
                            val dPath = if (item.startsWith("/")) {
                                item
                            } else {
                                "${resolvedPath.trimEnd('/')}/$item"
                            }
                            dirs.add(FsDirEntry(name = dName, path = dPath))
                        }
                    }
                }
            }
            val roots = mutableListOf<String>()
            val rootsArr = obj.optJSONArray("roots")
            if (rootsArr != null) {
                for (i in 0 until rootsArr.length()) {
                    val r = rootsArr.optString(i).trim()
                    if (r.isNotEmpty()) roots.add(r)
                }
            }
            if (roots.isEmpty()) {
                roots.addAll(listOf("/home/thanh", "/sdcard", "/"))
            }
            FsDirsListing(
                path = resolvedPath,
                parent = parentVal,
                dirs = dirs,
                roots = roots,
            )
        }
    }

    // ───────────────────────────── Sessions ─────────────────────────────

    fun fetchSessions(baseUrl: String, token: String, query: String? = null): Result<List<SessionSummary>> {
        val path = if (!query.isNullOrBlank()) {
            "/api/sessions?query=${URLEncoder.encode(query.trim(), "UTF-8")}"
        } else {
            "/api/sessions"
        }
        return requestJson(baseUrl, path, token).mapCatching { raw ->
            val trimmed = raw.trimStart()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> JSONObject(trimmed).optJSONArray("sessions") ?: JSONArray()
                else -> JSONArray()
            }
            val list = mutableListOf<SessionSummary>()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val parsed = parseSessionObject(s)
                if (parsed != null) list.add(parsed)
            }
            list
        }
    }

    fun searchSessions(baseUrl: String, token: String, query: String): Result<List<SessionSummary>> {
        return fetchSessions(baseUrl, token, query = query)
    }

    fun createSession(
        baseUrl: String,
        token: String,
        agent: String = "claude",
        cwd: String = "/home/thanh",
        model: String = "",
        effort: String = "",
        permissionMode: String? = null,
    ): Result<String> {
        val body = JSONObject()
            .put("agent", agent)
            .put("cwd", cwd)
        if (model.isNotBlank()) {
            body.put("model", model.trim())
        }
        if (effort.isNotBlank()) {
            body.put("effort", effort.trim())
        }
        if (!permissionMode.isNullOrBlank()) {
            body.put("permissionMode", permissionMode.trim())
        }
        return requestJson(baseUrl, "/api/sessions", token, method = "POST", bodyObj = body).mapCatching { raw ->
            val obj = JSONObject(raw)
            val id = obj.optString("id").ifEmpty { obj.optJSONObject("session")?.optString("id").orEmpty() }
            if (id.isEmpty()) throw IllegalStateException("Daemon không trả về session id")
            id
        }
    }

    fun updateSession(
        baseUrl: String,
        token: String,
        sessionId: String,
        title: String? = null,
        pinned: Boolean? = null,
        model: String? = null,
        effort: String? = null,
        permissionMode: String? = null,
        clearPermissionMode: Boolean = false,
        autoCompact: AutoCompactConfig? = null,
        clearAutoCompact: Boolean = false,
    ): Result<Unit> {
        val encId = URLEncoder.encode(sessionId, "UTF-8")
        val body = JSONObject()
        if (title != null) body.put("title", title)
        if (pinned != null) body.put("pinned", pinned)
        if (model != null) body.put("model", model.trim())
        if (effort != null) {
            if (effort.isBlank()) body.put("effort", JSONObject.NULL) else body.put("effort", effort.trim())
        }
        if (clearPermissionMode) {
            body.put("permissionMode", JSONObject.NULL)
        } else if (permissionMode != null) {
            body.put("permissionMode", permissionMode.trim())
        }
        if (clearAutoCompact) {
            body.put("autoCompact", JSONObject.NULL)
        } else if (autoCompact != null) {
            body.put(
                "autoCompact",
                JSONObject()
                    .put("enabled", autoCompact.enabled)
                    .put("percent", snapToAutoCompactStop(autoCompact.percent)),
            )
        }
        return requestJson(baseUrl, "/api/sessions/$encId", token, method = "PATCH", bodyObj = body).map { }
    }

    fun compactSession(
        baseUrl: String,
        token: String,
        sessionId: String,
    ): Result<Unit> {
        val encId = URLEncoder.encode(sessionId.trim(), "UTF-8")
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$encId/compact",
            token = token,
            method = "POST",
            bodyObj = JSONObject(),
            readTimeoutMs = 45000,
        ).map { }
    }

    fun deleteSession(baseUrl: String, token: String, sessionId: String): Result<Unit> {
        val encId = URLEncoder.encode(sessionId, "UTF-8")
        return requestJson(baseUrl, "/api/sessions/$encId", token, method = "DELETE").map { }
    }

    fun uploadAttachment(
        baseUrl: String,
        token: String,
        sessionId: String,
        name: String,
        mime: String,
        dataBase64: String,
    ): Result<UploadedAttachment> {
        val encId = URLEncoder.encode(sessionId, "UTF-8")
        val body = JSONObject()
            .put("name", name.trim().ifEmpty { "attachment.bin" })
            .put("mime", mime.trim().ifEmpty { "application/octet-stream" })
            .put("dataBase64", dataBase64)
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$encId/attachments",
            token = token,
            method = "POST",
            bodyObj = body,
            readTimeoutMs = 45000,
        ).mapCatching { raw ->
            val root = JSONObject(raw.ifBlank { "{}" })
            val obj = root.optJSONObject("attachment") ?: root
            val savedPath = obj.optString("path").ifEmpty { obj.optString("file") }
            if (savedPath.isEmpty()) {
                throw IllegalStateException("Daemon không trả về đường dẫn tệp đính kèm")
            }
            val savedName = obj.optString("name").ifEmpty {
                savedPath.trimEnd('/').substringAfterLast('/').ifEmpty { name }
            }
            val savedMime = obj.optString("mime").ifEmpty { mime }
            val savedSize = obj.optLong("size", 0L)
            UploadedAttachment(
                path = savedPath,
                name = savedName,
                mime = savedMime,
                size = savedSize,
            )
        }
    }

    fun sendMessage(
        baseUrl: String,
        token: String,
        sessionId: String,
        text: String,
        attachments: List<String> = emptyList(),
    ): Result<Unit> {
        val encId = URLEncoder.encode(sessionId, "UTF-8")
        val body = JSONObject().put("text", text)
        if (attachments.isNotEmpty()) {
            val arr = JSONArray()
            attachments.forEach { p ->
                val clean = p.trim()
                if (clean.isNotEmpty()) arr.put(clean)
            }
            body.put("attachments", arr)
        }
        return requestJson(baseUrl, "/api/sessions/$encId/messages", token, method = "POST", bodyObj = body).map { }
    }

    fun stopSession(baseUrl: String, token: String, sessionId: String): Result<Unit> {
        val encId = URLEncoder.encode(sessionId, "UTF-8")
        return requestJson(baseUrl, "/api/sessions/$encId/stop", token, method = "POST", bodyObj = JSONObject()).map { }
    }

    // ───────────────────────────── Agents & Jobs ─────────────────────────────

    fun fetchAgents(baseUrl: String, token: String): Result<List<AgentDetail>> {
        return requestJson(baseUrl, "/api/agents", token).mapCatching { raw ->
            val trimmed = raw.trimStart()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> JSONObject(trimmed).optJSONArray("agents") ?: JSONArray()
                else -> JSONArray()
            }
            val list = mutableListOf<AgentDetail>()
            val agyEffortSuffixRegex = Regex("^(.*)-(low|medium|high|xhigh)$", RegexOption.IGNORE_CASE)

            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val id = a.optString("id")
                if (id.isEmpty()) continue
                val name = a.optString("name").ifEmpty { agentVisualFor(id).displayName }
                val installed = a.optBoolean("installed", a.optBoolean("available", false))
                val version = a.optString("version", "")
                val loggedIn = a.optBoolean("loggedIn", false)
                val authKind = a.optString(
                    "authKind",
                    when {
                        id == "opencode" -> "free"
                        loggedIn -> "subscription"
                        else -> "none"
                    },
                )

                val flatModels = mutableListOf<String>()
                val parsedOptions = mutableListOf<AgentModelOption>()
                val flatStringsForFallback = mutableListOf<String>()

                val mArr = a.optJSONArray("models") ?: a.optJSONArray("modelIds")
                if (mArr != null) {
                    for (j in 0 until mArr.length()) {
                        when (val mItem = mArr.opt(j)) {
                            is JSONObject -> {
                                val mId = mItem.optString("id")
                                    .ifEmpty { mItem.optString("model") }
                                    .ifEmpty { mItem.optString("name") }
                                    .trim()
                                if (mId.isEmpty()) continue
                                val hidden = mItem.optBoolean("hidden", false)
                                val label = mItem.optString("label")
                                    .ifEmpty { mItem.optString("displayName") }
                                    .ifEmpty { prettifyModelLabel(mId) }
                                    .trim()
                                val hasExplicitEffortsKey = mItem.has("efforts") ||
                                    mItem.has("supportedReasoningEfforts") ||
                                    mItem.has("variants")
                                val effortsArr = mItem.optJSONArray("efforts")
                                    ?: mItem.optJSONArray("supportedReasoningEfforts")
                                    ?: mItem.optJSONArray("variants")
                                val efforts = mutableListOf<String>()
                                if (effortsArr != null) {
                                    for (k in 0 until effortsArr.length()) {
                                        when (val eItem = effortsArr.opt(k)) {
                                            is String -> if (eItem.isNotBlank()) efforts.add(eItem.trim().lowercase())
                                            is JSONObject -> {
                                                val eId = eItem.optString("reasoningEffort")
                                                    .ifEmpty { eItem.optString("id") }
                                                    .ifEmpty { eItem.optString("level") }
                                                    .ifEmpty { eItem.optString("name") }
                                                    .trim()
                                                    .lowercase()
                                                if (eId.isNotEmpty()) efforts.add(eId)
                                            }
                                        }
                                    }
                                } else if (!hasExplicitEffortsKey) {
                                    efforts.addAll(defaultEffortsForAgent(id, mId))
                                }
                                val defEffort = mItem.optString("defaultEffort")
                                    .ifEmpty { mItem.optString("defaultReasoningEffort") }
                                    .trim()
                                    .lowercase()
                                    .ifEmpty {
                                        efforts.firstOrNull { it == "medium" } ?: efforts.firstOrNull().orEmpty()
                                    }
                                val isDef = mItem.optBoolean("isDefault", false)
                                val desc = mItem.optString("description", "").trim()
                                val family = mItem.optString("family", "").trim()
                                    .ifEmpty { inferModelFamily(id, mId, label) }

                                flatModels.add(mId)
                                parsedOptions.add(
                                    AgentModelOption(
                                        id = mId,
                                        label = label,
                                        efforts = efforts.distinct(),
                                        defaultEffort = defEffort,
                                        isDefault = isDef,
                                        hidden = hidden,
                                        description = desc,
                                        family = family,
                                    ),
                                )
                            }
                            is String -> {
                                val cleanStr = mItem.trim()
                                if (cleanStr.isNotEmpty()) {
                                    flatModels.add(cleanStr)
                                    flatStringsForFallback.add(cleanStr)
                                }
                            }
                        }
                    }
                }

                // Nếu models rỗng nhưng có modelIds dạng mảng chuỗi riêng
                val modelIdsArr = a.optJSONArray("modelIds")
                if (modelIdsArr != null) {
                    for (j in 0 until modelIdsArr.length()) {
                        val s = modelIdsArr.optString(j).trim()
                        if (s.isNotEmpty() && s !in flatModels) {
                            flatModels.add(s)
                            if (parsedOptions.isEmpty()) {
                                flatStringsForFallback.add(s)
                            }
                        }
                    }
                }

                var rawDefaultModel = a.optString("defaultModel", "").trim()
                var rawDefaultEffort = a.optString("defaultEffort", a.optString("defaultReasoningEffort", "")).trim().lowercase()

                // Fallback: nếu daemon cũ chỉ trả danh sách chuỗi phẳng
                if (parsedOptions.isEmpty() && flatStringsForFallback.isNotEmpty()) {
                    if (id.equals("agy", ignoreCase = true) && flatStringsForFallback.any { agyEffortSuffixRegex.matches(it) }) {
                        val grouped = LinkedHashMap<String, MutableList<String>>()
                        for (rawId in flatStringsForFallback) {
                            val m = agyEffortSuffixRegex.find(rawId)
                            if (m != null) {
                                val base = m.groupValues[1]
                                val eff = m.groupValues[2].lowercase()
                                grouped.getOrPut(base) { mutableListOf() }.add(eff)
                            } else {
                                grouped.getOrPut(rawId) { mutableListOf() }
                            }
                        }
                        if (rawDefaultModel.isNotEmpty()) {
                            val defMatch = agyEffortSuffixRegex.find(rawDefaultModel)
                            if (defMatch != null) {
                                rawDefaultModel = defMatch.groupValues[1]
                                if (rawDefaultEffort.isEmpty()) {
                                    rawDefaultEffort = defMatch.groupValues[2].lowercase()
                                }
                            }
                        }
                        for ((baseId, effList) in grouped) {
                            val orderedEfforts = listOf("minimal", "low", "medium", "high", "xhigh", "max")
                                .filter { it in effList }
                            val label = prettifyModelLabel(baseId)
                            val defEff = when {
                                rawDefaultModel == baseId && rawDefaultEffort in orderedEfforts -> rawDefaultEffort
                                "medium" in orderedEfforts -> "medium"
                                else -> orderedEfforts.firstOrNull().orEmpty()
                            }
                            parsedOptions.add(
                                AgentModelOption(
                                    id = baseId,
                                    label = label,
                                    efforts = orderedEfforts,
                                    defaultEffort = defEff,
                                    isDefault = baseId == rawDefaultModel,
                                    family = inferModelFamily(id, baseId, label),
                                ),
                            )
                        }
                    } else {
                        for (mId in flatStringsForFallback) {
                            val label = prettifyModelLabel(mId)
                            val effs = defaultEffortsForAgent(id, mId)
                            val defEff = effs.firstOrNull { it == "medium" } ?: effs.firstOrNull().orEmpty()
                            parsedOptions.add(
                                AgentModelOption(
                                    id = mId,
                                    label = label,
                                    efforts = effs,
                                    defaultEffort = defEff,
                                    isDefault = mId == rawDefaultModel,
                                    family = inferModelFamily(id, mId, label),
                                ),
                            )
                        }
                    }
                }

                val defaultModel = rawDefaultModel
                    .ifEmpty { parsedOptions.firstOrNull { it.isDefault }?.id.orEmpty() }
                    .ifEmpty { parsedOptions.firstOrNull()?.id.orEmpty() }
                    .ifEmpty { flatModels.firstOrNull().orEmpty() }

                val matchedDefaultOption = parsedOptions.firstOrNull { it.id == defaultModel }
                    ?: parsedOptions.firstOrNull { it.isDefault }
                val defaultEffort = rawDefaultEffort
                    .ifEmpty { matchedDefaultOption?.defaultEffort.orEmpty() }
                    .ifEmpty {
                        when (id.lowercase()) {
                            "claude" -> "high"
                            "codex", "agy", "opencode" -> "medium"
                            else -> ""
                        }
                    }

                val normalizedOptions = parsedOptions
                    .filterNot { it.hidden }
                    .map { opt ->
                        if (opt.id == defaultModel && !opt.isDefault) opt.copy(isDefault = true) else opt
                    }

                val effectiveModelsList = if (normalizedOptions.isNotEmpty()) {
                    normalizedOptions.map { it.id }
                } else {
                    flatModels
                }

                list.add(
                    AgentDetail(
                        id = id,
                        name = name,
                        installed = installed,
                        version = version,
                        loggedIn = loggedIn,
                        authKind = authKind,
                        models = effectiveModelsList,
                        defaultModel = defaultModel,
                        modelOptions = normalizedOptions,
                        defaultEffort = defaultEffort,
                    ),
                )
            }
            list.ifEmpty { defaultAgentDetails }
        }
    }

    fun installAgent(baseUrl: String, token: String, agentId: String): Result<JobStatus> {
        val enc = URLEncoder.encode(agentId, "UTF-8")
        return requestJson(baseUrl, "/api/agents/$enc/install", token, method = "POST")
            .fold(
                onSuccess = { parseJobResponse(it, fallbackKind = "install:$agentId") },
                onFailure = { Result.failure(it) },
            )
    }

    fun updateAgent(baseUrl: String, token: String, agentId: String): Result<JobStatus> {
        val enc = URLEncoder.encode(agentId, "UTF-8")
        return requestJson(baseUrl, "/api/agents/$enc/update", token, method = "POST")
            .fold(
                onSuccess = { parseJobResponse(it, fallbackKind = "update:$agentId") },
                onFailure = { Result.failure(it) },
            )
    }

    fun loginAgent(baseUrl: String, token: String, agentId: String): Result<JobStatus> {
        val enc = URLEncoder.encode(agentId, "UTF-8")
        return requestJson(baseUrl, "/api/agents/$enc/login", token, method = "POST")
            .fold(
                onSuccess = { parseJobResponse(it, fallbackKind = "login:$agentId") },
                onFailure = { Result.failure(it) },
            )
    }

    fun updateAgentDefaultModel(
        baseUrl: String,
        token: String,
        agentId: String,
        defaultModel: String,
        defaultEffort: String? = null,
    ): Result<Unit> {
        val enc = URLEncoder.encode(agentId, "UTF-8")
        val body = JSONObject().put("defaultModel", defaultModel.trim())
        if (defaultEffort != null) {
            body.put("defaultEffort", defaultEffort.trim())
        }
        return requestJson(baseUrl, "/api/agents/$enc", token, method = "PATCH", bodyObj = body).map { }
    }

    fun refreshAgentModels(
        baseUrl: String,
        token: String,
        agentId: String,
    ): Result<Unit> {
        val enc = URLEncoder.encode(agentId, "UTF-8")
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/agents/$enc/models/refresh",
            token = token,
            method = "POST",
            bodyObj = JSONObject(),
            readTimeoutMs = 30000,
        ).map { }
    }

    fun fetchJob(baseUrl: String, token: String, jobId: String): Result<JobStatus> {
        val enc = URLEncoder.encode(jobId, "UTF-8")
        return requestJson(baseUrl, "/api/jobs/$enc", token).fold(
            onSuccess = { parseJobResponse(it) },
            onFailure = { Result.failure(it) },
        )
    }

    fun sendJobInput(baseUrl: String, token: String, jobId: String, text: String): Result<Unit> {
        val enc = URLEncoder.encode(jobId, "UTF-8")
        val body = JSONObject().put("text", text)
        return requestJson(baseUrl, "/api/jobs/$enc/input", token, method = "POST", bodyObj = body).map { }
    }

    fun cancelJob(baseUrl: String, token: String, jobId: String): Result<Unit> {
        val enc = URLEncoder.encode(jobId, "UTF-8")
        return requestJson(baseUrl, "/api/jobs/$enc", token, method = "DELETE").map { }
    }

    // ───────────────────────────── GitHub ─────────────────────────────

    fun fetchGitHub(baseUrl: String, token: String): Result<GitHubStatus> {
        return requestJson(baseUrl, "/api/github", token).mapCatching { raw ->
            val obj = JSONObject(raw)
            GitHubStatus(
                ghInstalled = obj.optBoolean("ghInstalled", obj.optBoolean("installed", false)),
                loggedIn = obj.optBoolean("loggedIn", false),
                user = obj.optString("user", obj.optString("username", "")),
                gitName = obj.optString("gitName", ""),
                gitEmail = obj.optString("gitEmail", ""),
            )
        }
    }

    fun loginGitHub(baseUrl: String, token: String): Result<JobStatus> {
        return requestJson(baseUrl, "/api/github/login", token, method = "POST").fold(
            onSuccess = { parseJobResponse(it, fallbackKind = "github:login") },
            onFailure = { Result.failure(it) },
        )
    }

    fun logoutGitHub(baseUrl: String, token: String): Result<Unit> {
        return requestJson(baseUrl, "/api/github/logout", token, method = "POST").map { }
    }

    fun updateGitHubConfig(baseUrl: String, token: String, gitName: String, gitEmail: String): Result<Unit> {
        val body = JSONObject()
            .put("gitName", gitName.trim())
            .put("gitEmail", gitEmail.trim())
        return requestJson(baseUrl, "/api/github", token, method = "PATCH", bodyObj = body).map { }
    }

    // ───────────────────────────── MCP Servers ─────────────────────────────

    private fun parseMcpServerEntry(nameFallback: String, obj: JSONObject, forceReadOnly: Boolean = false): McpServerItem {
        val name = obj.optString("name").ifEmpty { nameFallback }
        val command = obj.optString("command", "")
        val url = obj.optString("url", "")
        val args = mutableListOf<String>()
        val argsArr = obj.optJSONArray("args")
        if (argsArr != null) {
            for (i in 0 until argsArr.length()) {
                val a = argsArr.optString(i)
                if (a.isNotEmpty()) args.add(a)
            }
        }
        val env = linkedMapOf<String, String>()
        val envObj = obj.optJSONObject("env")
        if (envObj != null) {
            val keys = envObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                env[k] = envObj.optString(k, "")
            }
        }
        val agents = mutableListOf<String>()
        val agentsArr = obj.optJSONArray("agents")
        if (agentsArr != null) {
            for (i in 0 until agentsArr.length()) {
                val ag = agentsArr.optString(i).trim()
                if (ag.isNotEmpty()) agents.add(ag)
            }
        } else {
            val singleAgent = obj.optString("agent", "").trim()
            if (singleAgent.isNotEmpty()) {
                agents.add(singleAgent)
            } else {
                agents.addAll(listOf("claude", "codex", "agy", "opencode"))
            }
        }
        val isAndroidBuiltIn = name.equals("android", ignoreCase = true) || obj.optBoolean("builtin", false)
        val source = obj.optString("source", obj.optString("foundIn", ""))
        val readOnly = forceReadOnly || obj.optBoolean("readOnly", false) ||
            (source.isNotEmpty() && source != "registry" && !isAndroidBuiltIn)
        val locked = isAndroidBuiltIn || obj.optBoolean("locked", false)
        val enabled = if (isAndroidBuiltIn) true else obj.optBoolean("enabled", true)

        return McpServerItem(
            name = name,
            command = command,
            args = args,
            env = env,
            url = url,
            enabled = enabled,
            agents = agents,
            locked = locked,
            readOnly = readOnly,
            sourceLabel = when {
                isAndroidBuiltIn -> "Mặc định · Luôn bật"
                readOnly && source.isNotEmpty() -> "Cấu hình $source (chỉ đọc)"
                readOnly -> "Tìm thấy trong cấu hình agent (chỉ đọc)"
                else -> ""
            },
        )
    }

    fun fetchMcpServers(baseUrl: String, token: String): Result<List<McpServerItem>> {
        return requestJson(baseUrl, "/api/mcp", token).mapCatching { raw ->
            val trimmed = raw.trimStart()
            val list = mutableListOf<McpServerItem>()
            when {
                trimmed.startsWith("[") -> {
                    val arr = JSONArray(trimmed)
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        list.add(parseMcpServerEntry("server-$i", item))
                    }
                }
                trimmed.startsWith("{") -> {
                    val root = JSONObject(trimmed)
                    val serversNode = root.opt("servers")
                    when (serversNode) {
                        is JSONArray -> {
                            for (i in 0 until serversNode.length()) {
                                val item = serversNode.optJSONObject(i) ?: continue
                                list.add(parseMcpServerEntry("server-$i", item))
                            }
                        }
                        is JSONObject -> {
                            val keys = serversNode.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                val item = serversNode.optJSONObject(k) ?: continue
                                list.add(parseMcpServerEntry(k, item))
                            }
                        }
                    }
                    // Các mục chỉ đọc tìm thấy trong cấu hình từng agent (discovered / found / readOnly / external)
                    for (extraKey in listOf("discovered", "found", "agentConfigs", "external", "readOnly")) {
                        val extraArr = root.optJSONArray(extraKey) ?: continue
                        for (i in 0 until extraArr.length()) {
                            val item = extraArr.optJSONObject(i) ?: continue
                            list.add(parseMcpServerEntry("ext-$i", item, forceReadOnly = true))
                        }
                    }
                }
            }
            if (list.none { it.name.equals("android", ignoreCase = true) }) {
                list.add(
                    0,
                    McpServerItem(
                        name = "android",
                        command = "turbo-android-mcp",
                        args = emptyList(),
                        env = emptyMap(),
                        url = "",
                        enabled = true,
                        agents = listOf("claude", "codex", "agy", "opencode"),
                        locked = true,
                        readOnly = false,
                        sourceLabel = "Mặc định · Luôn bật",
                    ),
                )
            }
            list
        }
    }

    private fun buildMcpJsonBody(
        name: String? = null,
        command: String? = null,
        args: List<String>? = null,
        env: Map<String, String>? = null,
        url: String? = null,
        enabled: Boolean? = null,
        agents: List<String>? = null,
    ): JSONObject {
        val body = JSONObject()
        if (name != null) body.put("name", name.trim())
        if (command != null) body.put("command", command.trim())
        if (args != null) {
            val arr = JSONArray()
            args.forEach { if (it.isNotBlank()) arr.put(it) }
            body.put("args", arr)
        }
        if (env != null) {
            val envObj = JSONObject()
            env.forEach { (k, v) -> if (k.isNotBlank()) envObj.put(k.trim(), v) }
            body.put("env", envObj)
        }
        if (url != null) body.put("url", url.trim())
        if (enabled != null) body.put("enabled", enabled)
        if (agents != null) {
            val agArr = JSONArray()
            agents.forEach { agArr.put(it) }
            body.put("agents", agArr)
        }
        return body
    }

    fun addMcpServer(
        baseUrl: String,
        token: String,
        name: String,
        command: String,
        args: List<String>,
        env: Map<String, String>,
        url: String,
        enabled: Boolean,
        agents: List<String>,
    ): Result<Unit> {
        val body = buildMcpJsonBody(name, command, args, env, url, enabled, agents)
        return requestJson(baseUrl, "/api/mcp", token, method = "POST", bodyObj = body).map { }
    }

    fun updateMcpServer(
        baseUrl: String,
        token: String,
        name: String,
        command: String? = null,
        args: List<String>? = null,
        env: Map<String, String>? = null,
        url: String? = null,
        enabled: Boolean? = null,
        agents: List<String>? = null,
    ): Result<Unit> {
        val enc = URLEncoder.encode(name, "UTF-8")
        val body = buildMcpJsonBody(null, command, args, env, url, enabled, agents)
        return requestJson(baseUrl, "/api/mcp/$enc", token, method = "PATCH", bodyObj = body).map { }
    }

    fun deleteMcpServer(baseUrl: String, token: String, name: String): Result<Unit> {
        val enc = URLEncoder.encode(name, "UTF-8")
        return requestJson(baseUrl, "/api/mcp/$enc", token, method = "DELETE").map { }
    }

    fun testMcpServer(baseUrl: String, token: String, name: String): Result<McpTestResult> {
        val enc = URLEncoder.encode(name, "UTF-8")
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/mcp/$enc/test",
            token = token,
            method = "POST",
            readTimeoutMs = 25000,
        ).mapCatching { raw ->
            val obj = JSONObject(raw)
            val err = obj.optString("error").takeIf { it.isNotBlank() }
            val ok = obj.optBoolean("ok", err == null)
            val tools = mutableListOf<String>()
            val tArr = obj.optJSONArray("tools")
            if (tArr != null) {
                for (i in 0 until tArr.length()) {
                    val item = tArr.opt(i)
                    when (item) {
                        is JSONObject -> {
                            val tName = item.optString("name")
                            if (tName.isNotEmpty()) tools.add(tName)
                        }
                        is String -> if (item.isNotBlank()) tools.add(item)
                    }
                }
            }
            McpTestResult(ok = ok, tools = tools, error = err)
        }
    }

    // ───────────────────────────── Skills ─────────────────────────────

    fun fetchSkills(baseUrl: String, token: String): Result<List<SkillItem>> {
        return requestJson(baseUrl, "/api/skills", token).mapCatching { raw ->
            val trimmed = raw.trimStart()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> JSONObject(trimmed).optJSONArray("skills") ?: JSONArray()
                else -> JSONArray()
            }
            val list = mutableListOf<SkillItem>()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val path = s.optString("path")
                val name = s.optString("name").ifEmpty {
                    path.trimEnd('/').substringAfterLast('/').removeSuffix(".disabled")
                }
                if (name.isEmpty() && path.isEmpty()) continue
                list.add(
                    SkillItem(
                        name = name,
                        description = s.optString("description", ""),
                        agent = s.optString("agent", "claude"),
                        path = path,
                        enabled = s.optBoolean("enabled", !path.endsWith(".disabled")),
                        readOnly = s.optBoolean("readOnly", false),
                    ),
                )
            }
            list
        }
    }

    fun setSkillEnabled(baseUrl: String, token: String, path: String, enabled: Boolean): Result<Unit> {
        val body = JSONObject().put("path", path).put("enabled", enabled)
        return requestJson(baseUrl, "/api/skills", token, method = "PATCH", bodyObj = body).map { }
    }

    fun installSkill(baseUrl: String, token: String, gitUrl: String): Result<JobStatus> {
        val clean = gitUrl.trim()
        val body = JSONObject().put("gitUrl", clean).put("url", clean)
        return requestJson(baseUrl, "/api/skills/install", token, method = "POST", bodyObj = body).fold(
            onSuccess = { parseJobResponse(it, fallbackKind = "skill:install") },
            onFailure = { Result.failure(it) },
        )
    }

    fun deleteSkill(baseUrl: String, token: String, path: String): Result<Unit> {
        val enc = URLEncoder.encode(path, "UTF-8")
        return requestJson(baseUrl, "/api/skills?path=$enc", token, method = "DELETE").map { }
    }

    // ───────────────────────────── Plugins ─────────────────────────────

    private fun parsePluginObject(p: JSONObject, defaultAgent: String = "claude", isMarketplace: Boolean = false): PluginItem? {
        val name = p.optString("name").ifEmpty { p.optString("id") }
        val id = p.optString("id").ifEmpty { name }
        if (name.isEmpty()) return null
        return PluginItem(
            id = id,
            name = name,
            description = p.optString("description", p.optString("summary", "")),
            agent = p.optString("agent", defaultAgent).ifEmpty { defaultAgent },
            version = p.optString("version", ""),
            marketplace = p.optString("marketplace", p.optString("source", p.optString("repo", ""))),
            path = p.optString("path", ""),
            enabled = p.optBoolean("enabled", p.optString("status", "enabled") != "disabled"),
            isMarketplace = isMarketplace || p.optBoolean("isMarketplace", p.optString("kind") == "marketplace"),
        )
    }

    fun fetchPlugins(baseUrl: String, token: String): Result<List<PluginItem>> {
        return requestJson(baseUrl, "/api/plugins", token).mapCatching { raw ->
            val trimmed = raw.trimStart()
            val list = mutableListOf<PluginItem>()
            when {
                trimmed.startsWith("[") -> {
                    val arr = JSONArray(trimmed)
                    for (i in 0 until arr.length()) {
                        val p = arr.optJSONObject(i) ?: continue
                        parsePluginObject(p)?.let { list.add(it) }
                    }
                }
                trimmed.startsWith("{") -> {
                    val root = JSONObject(trimmed)
                    val pluginsArr = root.optJSONArray("plugins")
                    if (pluginsArr != null) {
                        for (i in 0 until pluginsArr.length()) {
                            val p = pluginsArr.optJSONObject(i) ?: continue
                            parsePluginObject(p)?.let { list.add(it) }
                        }
                    }
                    val claudeNode = root.opt("claude")
                    when (claudeNode) {
                        is JSONArray -> {
                            for (i in 0 until claudeNode.length()) {
                                val p = claudeNode.optJSONObject(i) ?: continue
                                parsePluginObject(p, defaultAgent = "claude")?.let { list.add(it) }
                            }
                        }
                        is JSONObject -> {
                            val cp = claudeNode.optJSONArray("plugins")
                            if (cp != null) {
                                for (i in 0 until cp.length()) {
                                    val p = cp.optJSONObject(i) ?: continue
                                    parsePluginObject(p, defaultAgent = "claude")?.let { list.add(it) }
                                }
                            }
                            val cm = claudeNode.optJSONArray("marketplaces")
                            if (cm != null) {
                                for (i in 0 until cm.length()) {
                                    val p = cm.optJSONObject(i) ?: continue
                                    parsePluginObject(p, defaultAgent = "claude", isMarketplace = true)?.let { list.add(it) }
                                }
                            }
                        }
                    }
                    val codexNode = root.opt("codex")
                    when (codexNode) {
                        is JSONArray -> {
                            for (i in 0 until codexNode.length()) {
                                val p = codexNode.optJSONObject(i) ?: continue
                                parsePluginObject(p, defaultAgent = "codex")?.let { list.add(it) }
                            }
                        }
                        is JSONObject -> {
                            val cxp = codexNode.optJSONArray("plugins")
                            if (cxp != null) {
                                for (i in 0 until cxp.length()) {
                                    val p = cxp.optJSONObject(i) ?: continue
                                    parsePluginObject(p, defaultAgent = "codex")?.let { list.add(it) }
                                }
                            }
                        }
                    }
                    val mpArr = root.optJSONArray("marketplaces")
                    if (mpArr != null) {
                        for (i in 0 until mpArr.length()) {
                            val p = mpArr.optJSONObject(i) ?: continue
                            parsePluginObject(p, defaultAgent = "claude", isMarketplace = true)?.let { list.add(it) }
                        }
                    }
                }
            }
            list
        }
    }

    fun installPlugin(
        baseUrl: String,
        token: String,
        specOrUrl: String,
        agent: String = "claude",
        kind: String = "plugin", // "plugin" | "marketplace"
    ): Result<JobStatus?> {
        val clean = specOrUrl.trim()
        val body = JSONObject()
            .put("name", clean)
            .put("plugin", clean)
            .put("spec", clean)
            .put("url", clean)
            .put("gitUrl", clean)
            .put("agent", agent)
            .put("kind", kind)
        val primary = requestJson(baseUrl, "/api/plugins/install", token, method = "POST", bodyObj = body)
        val finalRes = if (primary.isFailure) {
            requestJson(baseUrl, "/api/plugins", token, method = "POST", bodyObj = body)
        } else {
            primary
        }
        return finalRes.map { raw ->
            parseJobResponse(raw, fallbackKind = "plugin:install").getOrNull()
        }
    }

    fun setPluginEnabled(
        baseUrl: String,
        token: String,
        plugin: PluginItem,
        enabled: Boolean,
    ): Result<JobStatus?> {
        val action = if (enabled) "enable" else "disable"
        val body = JSONObject()
            .put("id", plugin.id)
            .put("name", plugin.name)
            .put("plugin", plugin.name)
            .put("agent", plugin.agent)
            .put("path", plugin.path)
            .put("enabled", enabled)
            .put("action", action)

        val encName = URLEncoder.encode(plugin.id.ifEmpty { plugin.name }, "UTF-8")
        // Thử lần lượt các route chuẩn trong SPEC_V2: PATCH /api/plugins, POST /api/plugins/:id/enable|disable, POST /api/plugins/enable|disable
        val r1 = requestJson(baseUrl, "/api/plugins", token, method = "PATCH", bodyObj = body)
        if (r1.isSuccess) {
            return r1.map { parseJobResponse(it, fallbackKind = "plugin:$action").getOrNull() }
        }
        val r2 = requestJson(baseUrl, "/api/plugins/$encName/$action", token, method = "POST", bodyObj = body)
        if (r2.isSuccess) {
            return r2.map { parseJobResponse(it, fallbackKind = "plugin:$action").getOrNull() }
        }
        val r3 = requestJson(baseUrl, "/api/plugins/$action", token, method = "POST", bodyObj = body)
        if (r3.isSuccess) {
            return r3.map { parseJobResponse(it, fallbackKind = "plugin:$action").getOrNull() }
        }
        val r4 = requestJson(baseUrl, "/api/plugins/$encName", token, method = "PATCH", bodyObj = body)
        return r4.map { parseJobResponse(it, fallbackKind = "plugin:$action").getOrNull() }
    }

    fun uninstallPlugin(
        baseUrl: String,
        token: String,
        plugin: PluginItem,
    ): Result<JobStatus?> {
        val target = plugin.id.ifEmpty { plugin.name }
        val encName = URLEncoder.encode(target, "UTF-8")
        val encAgent = URLEncoder.encode(plugin.agent, "UTF-8")
        val encPath = URLEncoder.encode(plugin.path, "UTF-8")
        val body = JSONObject()
            .put("id", plugin.id)
            .put("name", plugin.name)
            .put("plugin", plugin.name)
            .put("agent", plugin.agent)
            .put("path", plugin.path)

        val r1 = requestJson(baseUrl, "/api/plugins?name=$encName&agent=$encAgent&path=$encPath", token, method = "DELETE")
        if (r1.isSuccess) {
            return r1.map { parseJobResponse(it, fallbackKind = "plugin:uninstall").getOrNull() }
        }
        val r2 = requestJson(baseUrl, "/api/plugins/$encName?agent=$encAgent", token, method = "DELETE")
        if (r2.isSuccess) {
            return r2.map { parseJobResponse(it, fallbackKind = "plugin:uninstall").getOrNull() }
        }
        val r3 = requestJson(baseUrl, "/api/plugins/uninstall", token, method = "POST", bodyObj = body)
        return r3.map { parseJobResponse(it, fallbackKind = "plugin:uninstall").getOrNull() }
    }

    // ───────────────────────────── Settings ─────────────────────────────

    private fun parseDaemonSettingsObject(
        obj: JSONObject,
        fallback: DaemonSettings = DaemonSettings(),
    ): DaemonSettings {
        val rawApproval = obj.optString("approvalLevel", fallback.approvalLevel).ifEmpty { fallback.approvalLevel }
        val rawPermMode = obj.optString("permissionMode", "").trim().lowercase()
        val permMode = when {
            rawPermMode in setOf("manual", "accept-edits", "plan", "auto", "bypass") -> rawPermMode
            obj.has("approvalLevel") && rawApproval == "strict" -> "manual"
            fallback.permissionMode.isNotEmpty() -> fallback.permissionMode
            else -> "auto"
        }
        val autoCompact = parseAutoCompactObject(obj.opt("autoCompact")) ?: fallback.autoCompact
        val byAgent = if (obj.has("autoCompactByAgent") && !obj.isNull("autoCompactByAgent")) {
            parseAutoCompactByAgentMap(obj.optJSONObject("autoCompactByAgent"))
        } else {
            fallback.autoCompactByAgent
        }
        return DaemonSettings(
            approvalLevel = rawApproval,
            permissionMode = permMode,
            browserEnabled = obj.optBoolean("browserEnabled", fallback.browserEnabled),
            defaultAgent = obj.optString("defaultAgent", fallback.defaultAgent).ifEmpty { fallback.defaultAgent },
            defaultCwd = obj.optString("defaultCwd", fallback.defaultCwd).ifEmpty { fallback.defaultCwd },
            notifyOnDone = obj.optBoolean("notifyOnDone", fallback.notifyOnDone),
            autoCompact = autoCompact,
            autoCompactByAgent = byAgent,
        )
    }

    fun fetchBrowserStatus(baseUrl: String, token: String): Result<BrowserStatus> {
        return requestJson(baseUrl, "/api/browser", token).mapCatching { raw ->
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("browsers")
            val browsers = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                arr?.optJSONObject(i)?.let { b ->
                    BrowserInfo(
                        name = b.optString("name"),
                        packageName = b.optString("package"),
                        tabs = b.optInt("tabs", 0),
                    )
                }
            }
            BrowserStatus(
                enabled = obj.optBoolean("enabled", false),
                browsers = browsers,
                error = if (obj.isNull("error")) null else obj.optString("error").ifEmpty { null },
            )
        }
    }

    fun fetchSettings(baseUrl: String, token: String): Result<DaemonSettings> {
        return requestJson(baseUrl, "/api/settings", token).mapCatching { raw ->
            val obj = JSONObject(raw)
            parseDaemonSettingsObject(obj)
        }
    }

    fun updateSettings(
        baseUrl: String,
        token: String,
        approvalLevel: String? = null,
        permissionMode: String? = null,
        browserEnabled: Boolean? = null,
        defaultAgent: String? = null,
        defaultCwd: String? = null,
        notifyOnDone: Boolean? = null,
        autoCompact: AutoCompactConfig? = null,
        autoCompactByAgent: Map<String, AutoCompactConfig?>? = null,
    ): Result<DaemonSettings> {
        val body = JSONObject()
        if (approvalLevel != null) body.put("approvalLevel", approvalLevel)
        if (permissionMode != null) body.put("permissionMode", permissionMode)
        if (browserEnabled != null) body.put("browserEnabled", browserEnabled)
        if (defaultAgent != null) body.put("defaultAgent", defaultAgent)
        if (defaultCwd != null) body.put("defaultCwd", defaultCwd)
        if (notifyOnDone != null) body.put("notifyOnDone", notifyOnDone)
        if (autoCompact != null) {
            body.put(
                "autoCompact",
                JSONObject()
                    .put("enabled", autoCompact.enabled)
                    .put("percent", snapToAutoCompactStop(autoCompact.percent)),
            )
        }
        if (autoCompactByAgent != null) {
            val mapObj = JSONObject()
            for ((ag, cfg) in autoCompactByAgent) {
                if (cfg == null) {
                    mapObj.put(ag, JSONObject.NULL)
                } else {
                    mapObj.put(
                        ag,
                        JSONObject()
                            .put("enabled", cfg.enabled)
                            .put("percent", snapToAutoCompactStop(cfg.percent)),
                    )
                }
            }
            body.put("autoCompactByAgent", mapObj)
        }
        val fallback = DaemonSettings(
            approvalLevel = approvalLevel ?: "easy",
            permissionMode = permissionMode ?: "auto",
            browserEnabled = browserEnabled ?: false,
            defaultAgent = defaultAgent ?: "claude",
            defaultCwd = defaultCwd ?: "/home/thanh",
            notifyOnDone = notifyOnDone ?: true,
            autoCompact = autoCompact ?: AutoCompactConfig(),
            autoCompactByAgent = autoCompactByAgent?.mapNotNull { (k, v) -> v?.let { k to it } }?.toMap().orEmpty(),
        )
        return requestJson(baseUrl, "/api/settings", token, method = "PATCH", bodyObj = body).mapCatching { raw ->
            val obj = JSONObject(raw.ifBlank { "{}" })
            parseDaemonSettingsObject(obj, fallback = fallback)
        }
    }

    // ───────────────────────────── Approvals & Screen ─────────────────────────────

    fun fetchApprovals(baseUrl: String, token: String): Result<List<ApprovalItem>> {
        return requestJson(baseUrl, "/api/approvals", token).mapCatching { raw ->
            val arr = when {
                raw.trimStart().startsWith("[") -> JSONArray(raw)
                raw.trimStart().startsWith("{") -> JSONObject(raw).optJSONArray("approvals") ?: JSONArray()
                else -> JSONArray()
            }
            val list = mutableListOf<ApprovalItem>()
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val id = a.optString("approvalId").ifEmpty { a.optString("id") }
                if (id.isEmpty()) continue
                val tool = a.optString("tool", "tool")
                val inputVal = a.opt("input")
                val formatted = formatJsonInput(inputVal)
                val summary = a.optString("summary").ifEmpty { buildFallbackSummary(tool, inputVal) }
                val risk = a.optString("risk", "medium")
                val mode = a.optString("mode", a.optString("permissionMode", "")).trim()
                val sessionId = a.optString("sessionId", "").trim()
                list.add(ApprovalItem(id, tool, formatted, summary, risk, mode, sessionId))
            }
            list
        }
    }

    fun resolveApproval(
        baseUrl: String,
        token: String,
        approvalId: String,
        decision: String,
    ): Result<Unit> {
        val encId = URLEncoder.encode(approvalId, "UTF-8")
        val body = JSONObject().put("decision", decision)
        return requestJson(baseUrl, "/api/approvals/$encId", token, method = "POST", bodyObj = body).map { }
    }

    fun fetchScreenBitmap(baseUrl: String, token: String, maxSide: Int = 480): ImageBitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(
                baseUrl = baseUrl,
                path = "/api/screen.png?max=$maxSide",
                token = token,
                connectTimeoutMs = 4000,
                readTimeoutMs = 8000,
            )
            conn.setRequestProperty("Accept", "image/png")
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) return null
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            bmp.asImageBitmap()
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun formatJsonInput(input: Any?): String {
        return when (input) {
            null, JSONObject.NULL -> "{}"
            is JSONObject -> {
                val cmd = input.optString("command", "")
                if (cmd.isNotEmpty() && input.length() <= 2) {
                    cmd
                } else {
                    try {
                        input.toString(2)
                    } catch (_: Exception) {
                        input.toString()
                    }
                }
            }
            is JSONArray -> try {
                input.toString(2)
            } catch (_: Exception) {
                input.toString()
            }
            else -> input.toString()
        }
    }

    fun buildFallbackSummary(tool: String, input: Any?): String {
        val short = tool.removePrefix("mcp__android__")
        val obj = input as? JSONObject
        return when (short) {
            "tap" -> "Chạm (${obj?.optInt("x") ?: 0}, ${obj?.optInt("y") ?: 0})"
            "swipe" -> "Vuốt (${obj?.optInt("x1") ?: 0}, ${obj?.optInt("y1") ?: 0}) → (${obj?.optInt("x2") ?: 0}, ${obj?.optInt("y2") ?: 0})"
            "ui_tree" -> "Đọc cây giao diện màn hình"
            "screenshot" -> "Chụp ảnh màn hình"
            "open_app" -> "Mở ứng dụng ${obj?.optString("package").orEmpty()}"
            "list_apps" -> "Liệt kê danh sách ứng dụng"
            "current_app" -> "Kiểm tra ứng dụng hiện tại"
            "type_text" -> "Nhập văn bản: \"${obj?.optString("text").orEmpty().take(36)}\""
            "key" -> "Nhấn phím ${obj?.optString("key").orEmpty()}"
            "wait" -> "Chờ ${obj?.optInt("ms", 1000) ?: 1000} ms"
            "root_shell" -> "Chạy lệnh root: ${obj?.optString("command").orEmpty().take(60)}"
            "settings_put" -> "Đặt cài đặt ${obj?.optString("namespace")}.${obj?.optString("key")} = ${obj?.optString("value")}"
            "Bash" -> "Chạy lệnh: ${obj?.optString("command").orEmpty().take(60)}"
            else -> "$short ${obj?.toString()?.take(48).orEmpty()}".trim()
        }
    }

    // ───────────────────────────── v3: 1. Tệp (Explorer & Editor) ─────────────────────────────

    fun fetchFileTree(
        baseUrl: String,
        token: String,
        root: String,
        path: String = root,
    ): Result<FileTreeResponse> {
        val cleanRoot = root.trim().ifEmpty { "/home/thanh" }
        val cleanPath = path.trim().ifEmpty { cleanRoot }
        val encRoot = URLEncoder.encode(cleanRoot, "UTF-8")
        val encPath = URLEncoder.encode(cleanPath, "UTF-8")
        return requestJson(baseUrl, "/api/files/tree?root=$encRoot&path=$encPath", token).mapCatching { raw ->
            val trimmed = raw.trim()
            var resolvedPath = cleanPath
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val obj = JSONObject(trimmed)
                    resolvedPath = obj.optString("path", cleanPath).ifEmpty { cleanPath }
                    obj.optJSONArray("entries")
                        ?: obj.optJSONArray("files")
                        ?: obj.optJSONArray("items")
                        ?: JSONArray()
                }
                else -> JSONArray()
            }
            val entries = mutableListOf<FileTreeEntry>()
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val name = e.optString("name").ifEmpty {
                    e.optString("path").trimEnd('/').substringAfterLast('/')
                }
                if (name.isEmpty() || name == "." || name == "..") continue
                val entryPath = e.optString("path").ifEmpty {
                    "${resolvedPath.trimEnd('/')}/$name"
                }
                val rawType = e.optString("type", "").lowercase()
                val type = when {
                    rawType == "dir" || rawType == "directory" || rawType == "folder" -> "dir"
                    rawType == "symlink" || rawType == "link" -> "symlink"
                    e.optBoolean("isDirectory", false) || e.optBoolean("isDir", false) -> "dir"
                    else -> "file"
                }
                val size = e.optLong("size", 0L)
                val rawMtime = if (e.has("mtime") && !e.isNull("mtime")) e.opt("mtime") else null
                val mtimeStr = rawMtime?.toString().orEmpty()
                val gitStatus = e.optString("gitStatus", e.optString("status", "")).trim()
                entries.add(
                    FileTreeEntry(
                        name = name,
                        path = entryPath,
                        type = type,
                        size = size,
                        mtime = mtimeStr,
                        rawMtime = rawMtime,
                        gitStatus = gitStatus,
                    ),
                )
            }
            val sorted = entries.sortedWith(
                compareBy<FileTreeEntry> { it.type != "dir" }
                    .thenBy { it.name.startsWith(".") }
                    .thenBy { it.name.lowercase() },
            )
            FileTreeResponse(path = resolvedPath, entries = sorted)
        }
    }

    fun fetchFileContent(
        baseUrl: String,
        token: String,
        path: String,
        root: String = "",
    ): Result<FileContentResponse> {
        val cleanPath = path.trim()
        val encPath = URLEncoder.encode(cleanPath, "UTF-8")
        val rootQuery = if (root.isNotBlank()) "&root=${URLEncoder.encode(root.trim(), "UTF-8")}" else ""
        return requestJson(baseUrl, "/api/files/content?path=$encPath$rootQuery", token).mapCatching { raw ->
            val obj = JSONObject(raw)
            val resolvedPath = obj.optString("path", cleanPath).ifEmpty { cleanPath }
            val size = obj.optLong("size", 0L)
            val rawMtime = if (obj.has("mtime") && !obj.isNull("mtime")) obj.opt("mtime") else null
            val mtimeStr = rawMtime?.toString().orEmpty()
            val hasText = (obj.has("text") && !obj.isNull("text")) || (obj.has("content") && !obj.isNull("content"))
            val textVal = when {
                obj.has("text") && !obj.isNull("text") -> obj.optString("text", "")
                obj.has("content") && !obj.isNull("content") -> obj.optString("content", "")
                else -> null
            }
            val rawEnc = obj.optString("encoding", "").lowercase()
            val encoding = when {
                rawEnc == "binary" || obj.optBoolean("binary", false) -> "binary"
                rawEnc == "utf8" || rawEnc == "utf-8" || hasText -> "utf8"
                else -> "binary"
            }
            FileContentResponse(
                path = resolvedPath,
                size = size,
                mtime = mtimeStr,
                rawMtime = rawMtime,
                encoding = encoding,
                text = if (encoding == "binary") null else (textVal ?: ""),
            )
        }
    }

    fun fetchFileRawBytes(
        baseUrl: String,
        token: String,
        path: String,
        root: String = "",
    ): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            val encPath = URLEncoder.encode(path.trim(), "UTF-8")
            val rootQuery = if (root.isNotBlank()) "&root=${URLEncoder.encode(root.trim(), "UTF-8")}" else ""
            conn = openConnection(
                baseUrl = baseUrl,
                path = "/api/files/raw?path=$encPath$rootQuery",
                token = token,
                connectTimeoutMs = 5000,
                readTimeoutMs = 30000,
            )
            conn.setRequestProperty("Accept", "*/*")
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { it.readBytes() }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun fetchFileRawBitmap(
        baseUrl: String,
        token: String,
        path: String,
        root: String = "",
    ): ImageBitmap? {
        val bytes = fetchFileRawBytes(baseUrl, token, path, root) ?: return null
        if (bytes.isEmpty()) return null
        return try {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            bmp.asImageBitmap()
        } catch (_: Exception) {
            null
        }
    }

    fun saveFileContent(
        baseUrl: String,
        token: String,
        path: String,
        text: String,
        expectedMtime: Any?,
        root: String = "",
    ): Result<SaveFileResult> {
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(
                baseUrl = baseUrl,
                path = "/api/files/content",
                token = token,
                method = "PUT",
                readTimeoutMs = 20000,
            )
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body = JSONObject()
                .put("path", path.trim())
                .put("text", text)
            if (root.isNotBlank()) body.put("root", root.trim())
            if (expectedMtime != null && expectedMtime != JSONObject.NULL) {
                body.put("expectedMtime", expectedMtime)
            }
            val payload = body.toString().toByteArray(Charsets.UTF_8)
            conn.outputStream.use { it.write(payload) }

            val code = conn.responseCode
            val raw = readBody(conn)
            when {
                code == 409 -> {
                    val obj = try {
                        JSONObject(raw)
                    } catch (_: Exception) {
                        JSONObject()
                    }
                    val latestRawMtime = if (obj.has("mtime") && !obj.isNull("mtime")) obj.opt("mtime") else null
                    Result.success(
                        SaveFileResult(
                            ok = false,
                            conflict409 = true,
                            newRawMtime = latestRawMtime,
                            newMtime = latestRawMtime?.toString().orEmpty(),
                            error = extractErrorMessage(code, raw),
                        ),
                    )
                }
                code in 200..299 -> {
                    val obj = try {
                        JSONObject(raw.ifBlank { "{}" })
                    } catch (_: Exception) {
                        JSONObject()
                    }
                    val newRawMtime = if (obj.has("mtime") && !obj.isNull("mtime")) obj.opt("mtime") else expectedMtime
                    Result.success(
                        SaveFileResult(
                            ok = true,
                            conflict409 = false,
                            newRawMtime = newRawMtime,
                            newMtime = newRawMtime?.toString().orEmpty(),
                        ),
                    )
                }
                else -> {
                    Result.failure(IllegalStateException(extractErrorMessage(code, raw)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun createFileOrDir(
        baseUrl: String,
        token: String,
        path: String,
        type: String, // "file" | "dir"
        root: String = "",
    ): Result<Unit> {
        val body = JSONObject()
            .put("path", path.trim())
            .put("type", if (type == "dir" || type == "directory") "dir" else "file")
        if (root.isNotBlank()) body.put("root", root.trim())
        return requestJson(baseUrl, "/api/files", token, method = "POST", bodyObj = body).map { }
    }

    fun renameFileOrDir(
        baseUrl: String,
        token: String,
        from: String,
        to: String,
        root: String = "",
    ): Result<Unit> {
        val body = JSONObject()
            .put("from", from.trim())
            .put("to", to.trim())
        if (root.isNotBlank()) body.put("root", root.trim())
        return requestJson(baseUrl, "/api/files/rename", token, method = "POST", bodyObj = body).map { }
    }

    fun deleteFileOrDir(
        baseUrl: String,
        token: String,
        path: String,
        permanent: Boolean = false,
        root: String = "",
    ): Result<Unit> {
        val encPath = URLEncoder.encode(path.trim(), "UTF-8")
        val permParam = if (permanent) "&permanent=true" else ""
        val rootParam = if (root.isNotBlank()) "&root=${URLEncoder.encode(root.trim(), "UTF-8")}" else ""
        return requestJson(baseUrl, "/api/files?path=$encPath$permParam$rootParam", token, method = "DELETE").map { }
    }

    fun searchFiles(
        baseUrl: String,
        token: String,
        root: String,
        query: String,
        mode: String = "name", // "name" | "content"
        allowEmptyQuery: Boolean = false,
    ): Result<List<FileSearchHit>> {
        val cleanRoot = root.trim().ifEmpty { "/home/thanh" }
        val cleanQ = query.trim()
        if (cleanQ.isEmpty() && !allowEmptyQuery) return Result.success(emptyList())
        val encRoot = URLEncoder.encode(cleanRoot, "UTF-8")
        val encQ = URLEncoder.encode(cleanQ, "UTF-8")
        val encMode = URLEncoder.encode(if (mode == "content") "content" else "name", "UTF-8")
        val searchRes = requestJson(baseUrl, "/api/files/search?root=$encRoot&q=$encQ&mode=$encMode", token).mapCatching { raw ->
            val trimmed = raw.trim()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val obj = JSONObject(trimmed)
                    obj.optJSONArray("results")
                        ?: obj.optJSONArray("matches")
                        ?: obj.optJSONArray("hits")
                        ?: obj.optJSONArray("entries")
                        ?: obj.optJSONArray("files")
                        ?: JSONArray()
                }
                else -> JSONArray()
            }
            val hits = mutableListOf<FileSearchHit>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                when (item) {
                    is String -> {
                        val p = if (item.startsWith("/")) item else "${cleanRoot.trimEnd('/')}/$item"
                        val n = p.trimEnd('/').substringAfterLast('/').ifEmpty { p }
                        hits.add(FileSearchHit(path = p, name = n))
                    }
                    is JSONObject -> {
                        val rawPath = item.optString("path").ifEmpty { item.optString("file") }
                        if (rawPath.isEmpty()) continue
                        val p = if (rawPath.startsWith("/")) rawPath else "${cleanRoot.trimEnd('/')}/$rawPath"
                        val n = item.optString("name").ifEmpty {
                            p.trimEnd('/').substringAfterLast('/').ifEmpty { p }
                        }
                        val type = item.optString("type", "file").lowercase().let {
                            if (it == "dir" || it == "directory") "dir" else "file"
                        }
                        val line = when {
                            item.has("line") && !item.isNull("line") -> item.optInt("line", 0).takeIf { it > 0 }
                            item.has("lineNumber") -> item.optInt("lineNumber", 0).takeIf { it > 0 }
                            else -> null
                        }
                        val col = when {
                            item.has("column") && !item.isNull("column") -> item.optInt("column", 0).takeIf { it > 0 }
                            item.has("col") -> item.optInt("col", 0).takeIf { it > 0 }
                            else -> null
                        }
                        val preview = item.optString("text")
                            .ifEmpty { item.optString("preview") }
                            .ifEmpty { item.optString("snippet") }
                            .ifEmpty { item.optString("lineText") }
                            .ifEmpty { item.optString("match") }
                            .trim()
                        hits.add(
                            FileSearchHit(
                                path = p,
                                name = n,
                                type = type,
                                line = line,
                                column = col,
                                preview = preview,
                            ),
                        )
                    }
                }
            }
            hits
        }

        if (cleanQ.isEmpty() && (searchRes.isFailure || searchRes.getOrNull().isNullOrEmpty())) {
            val treeFallback = fetchFileTree(baseUrl, token, root = cleanRoot, path = cleanRoot).map { tree ->
                tree.entries
                    .filter { it.name != ".git" && it.name != "node_modules" && it.name != ".turbo-trash" }
                    .map { e ->
                        val fullP = if (e.path.startsWith("/")) e.path else "${cleanRoot.trimEnd('/')}/${e.path}"
                        FileSearchHit(
                            path = fullP,
                            name = e.name,
                            type = if (e.type == "dir") "dir" else "file",
                        )
                    }
            }
            if (treeFallback.isSuccess) return treeFallback
        }
        return searchRes
    }

    // ───────────────────────────── v3: 2. Git (Source Control) ─────────────────────────────

    fun fetchGitRepos(
        baseUrl: String,
        token: String,
        root: String,
    ): Result<List<GitRepoItem>> {
        val cleanRoot = root.trim().ifEmpty { "/home/thanh" }
        val encRoot = URLEncoder.encode(cleanRoot, "UTF-8")
        return requestJson(baseUrl, "/api/git/repos?root=$encRoot", token).mapCatching { raw ->
            val trimmed = raw.trim()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> JSONObject(trimmed).optJSONArray("repos") ?: JSONArray()
                else -> JSONArray()
            }
            val list = mutableListOf<GitRepoItem>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                when (item) {
                    is String -> {
                        val p = item.trim()
                        if (p.isNotEmpty()) {
                            val n = p.trimEnd('/').substringAfterLast('/').ifEmpty { p }
                            list.add(GitRepoItem(path = p, name = n))
                        }
                    }
                    is JSONObject -> {
                        val p = item.optString("path").ifEmpty { item.optString("repo") }.trim()
                        if (p.isNotEmpty()) {
                            val n = item.optString("name").ifEmpty {
                                p.trimEnd('/').substringAfterLast('/').ifEmpty { p }
                            }
                            val b = item.optString("branch", "")
                            list.add(GitRepoItem(path = p, name = n, branch = b))
                        }
                    }
                }
            }
            list
        }
    }

    private fun parseGitChangeList(arr: JSONArray?, defaultStatus: String): List<GitFileChange> {
        if (arr == null) return emptyList()
        val list = mutableListOf<GitFileChange>()
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            when (item) {
                is String -> {
                    val p = item.trim()
                    if (p.isNotEmpty()) {
                        list.add(GitFileChange(path = p, status = defaultStatus))
                    }
                }
                is JSONObject -> {
                    val p = item.optString("path").ifEmpty { item.optString("file") }.trim()
                    if (p.isNotEmpty()) {
                        val st = item.optString("status", defaultStatus).trim().ifEmpty { defaultStatus }
                        val oldP = item.optString("oldPath", item.optString("from", "")).trim()
                        list.add(GitFileChange(path = p, status = st, oldPath = oldP))
                    }
                }
            }
        }
        return list
    }

    fun fetchGitStatus(
        baseUrl: String,
        token: String,
        repo: String,
    ): Result<GitStatusResponse> {
        val encRepo = URLEncoder.encode(repo.trim(), "UTF-8")
        return requestJson(baseUrl, "/api/git/status?repo=$encRepo", token).mapCatching { raw ->
            val obj = JSONObject(raw)
            val isRepo = obj.optBoolean("isRepo", true)
            GitStatusResponse(
                branch = obj.optString("branch", "").ifEmpty { "HEAD" },
                upstream = obj.optString("upstream", ""),
                ahead = obj.optInt("ahead", 0),
                behind = obj.optInt("behind", 0),
                staged = parseGitChangeList(obj.optJSONArray("staged"), "M"),
                unstaged = parseGitChangeList(obj.optJSONArray("unstaged") ?: obj.optJSONArray("modified"), "M"),
                untracked = parseGitChangeList(obj.optJSONArray("untracked"), "U"),
                conflicts = parseGitChangeList(obj.optJSONArray("conflicts"), "C"),
                isRepo = isRepo,
            )
        }
    }

    private fun extractDiffString(raw: String): String {
        val trimmed = raw.trimStart()
        if (trimmed.startsWith("{")) {
            try {
                val obj = JSONObject(trimmed)
                for (key in listOf("diff", "patch", "text", "content", "output")) {
                    if (obj.has(key) && !obj.isNull(key)) {
                        return obj.optString(key, "")
                    }
                }
            } catch (_: Exception) {
            }
        }
        // The daemon returns the diff as a JSON string literal, not as plain text.
        if (trimmed.startsWith("\"")) {
            try {
                val v = org.json.JSONTokener(trimmed).nextValue()
                if (v is String) return v
            } catch (_: Exception) {
            }
        }
        return raw
    }

    fun fetchGitDiff(
        baseUrl: String,
        token: String,
        repo: String,
        path: String = "",
        staged: Boolean = false,
    ): Result<String> {
        val encRepo = URLEncoder.encode(repo.trim(), "UTF-8")
        val pathParam = if (path.isNotBlank()) "&path=${URLEncoder.encode(path.trim(), "UTF-8")}" else ""
        val stagedParam = "&staged=${if (staged) "true" else "false"}"
        return requestJson(baseUrl, "/api/git/diff?repo=$encRepo$pathParam$stagedParam", token).map { raw ->
            extractDiffString(raw)
        }
    }

    fun gitStage(
        baseUrl: String,
        token: String,
        repo: String,
        paths: List<String>,
    ): Result<Unit> {
        val arr = JSONArray()
        paths.forEach { if (it.isNotBlank()) arr.put(it) }
        val body = JSONObject()
            .put("repo", repo.trim())
            .put("paths", arr)
        return requestJson(baseUrl, "/api/git/stage", token, method = "POST", bodyObj = body).map { }
    }

    fun gitUnstage(
        baseUrl: String,
        token: String,
        repo: String,
        paths: List<String>,
    ): Result<Unit> {
        val arr = JSONArray()
        paths.forEach { if (it.isNotBlank()) arr.put(it) }
        val body = JSONObject()
            .put("repo", repo.trim())
            .put("paths", arr)
        return requestJson(baseUrl, "/api/git/unstage", token, method = "POST", bodyObj = body).map { }
    }

    fun gitDiscard(
        baseUrl: String,
        token: String,
        repo: String,
        paths: List<String>,
    ): Result<Unit> {
        val arr = JSONArray()
        paths.forEach { if (it.isNotBlank()) arr.put(it) }
        val body = JSONObject()
            .put("repo", repo.trim())
            .put("paths", arr)
        return requestJson(baseUrl, "/api/git/discard", token, method = "POST", bodyObj = body).map { }
    }

    fun gitCommit(
        baseUrl: String,
        token: String,
        repo: String,
        message: String,
    ): Result<Unit> {
        val body = JSONObject()
            .put("repo", repo.trim())
            .put("message", message.trim())
        return requestJson(baseUrl, "/api/git/commit", token, method = "POST", bodyObj = body).map { }
    }

    fun fetchGitLog(
        baseUrl: String,
        token: String,
        repo: String,
        limit: Int = 50,
    ): Result<List<GitCommitEntry>> {
        val encRepo = URLEncoder.encode(repo.trim(), "UTF-8")
        return requestJson(baseUrl, "/api/git/log?repo=$encRepo&limit=$limit", token).mapCatching { raw ->
            val trimmed = raw.trim()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val obj = JSONObject(trimmed)
                    obj.optJSONArray("log")
                        ?: obj.optJSONArray("commits")
                        ?: obj.optJSONArray("entries")
                        ?: JSONArray()
                }
                else -> JSONArray()
            }
            val list = mutableListOf<GitCommitEntry>()
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val hash = c.optString("hash").ifEmpty { c.optString("sha") }.ifEmpty { c.optString("id") }
                if (hash.isEmpty()) continue
                val shortHash = c.optString("shortHash").ifEmpty { hash.take(7) }
                val subject = c.optString("subject").ifEmpty { c.optString("message") }.ifEmpty { "(Không có tiêu đề)" }
                val author = c.optString("author").ifEmpty { c.optString("authorName") }
                val date = c.optString("date").ifEmpty { c.optString("isoDate") }.ifEmpty { c.optString("time") }
                val refsNode = c.opt("refs")
                val refs = when (refsNode) {
                    is JSONArray -> {
                        val parts = mutableListOf<String>()
                        for (j in 0 until refsNode.length()) {
                            val r = refsNode.optString(j).trim()
                            if (r.isNotEmpty()) parts.add(r)
                        }
                        parts.joinToString(", ")
                    }
                    is String -> refsNode.trim()
                    else -> ""
                }
                list.add(
                    GitCommitEntry(
                        hash = hash,
                        shortHash = shortHash,
                        subject = subject,
                        author = author,
                        date = date,
                        refs = refs,
                    ),
                )
            }
            list
        }
    }

    fun fetchGitShow(
        baseUrl: String,
        token: String,
        repo: String,
        hash: String,
    ): Result<String> {
        val encRepo = URLEncoder.encode(repo.trim(), "UTF-8")
        val encHash = URLEncoder.encode(hash.trim(), "UTF-8")
        return requestJson(baseUrl, "/api/git/show?repo=$encRepo&hash=$encHash", token).map { raw ->
            extractDiffString(raw)
        }
    }

    fun fetchGitBranches(
        baseUrl: String,
        token: String,
        repo: String,
    ): Result<GitBranchesResponse> {
        val encRepo = URLEncoder.encode(repo.trim(), "UTF-8")
        return requestJson(baseUrl, "/api/git/branches?repo=$encRepo", token).mapCatching { raw ->
            val trimmed = raw.trim()
            var currentBranch = ""
            val branches = mutableListOf<GitBranchItem>()

            fun parseBranchItem(item: Any?, defaultRemote: Boolean = false) {
                when (item) {
                    is String -> {
                        val rawName = item.trim()
                        val isCur = rawName.startsWith("* ")
                        val cleanName = rawName.removePrefix("* ").trim()
                        if (cleanName.isNotEmpty()) {
                            if (isCur) currentBranch = cleanName
                            val isRem = defaultRemote || cleanName.startsWith("remotes/") || cleanName.startsWith("origin/")
                            branches.add(
                                GitBranchItem(
                                    name = cleanName.removePrefix("remotes/"),
                                    current = isCur || cleanName == currentBranch,
                                    isRemote = isRem,
                                ),
                            )
                        }
                    }
                    is JSONObject -> {
                        val name = item.optString("name").ifEmpty { item.optString("branch") }.trim()
                        if (name.isNotEmpty()) {
                            val isCur = item.optBoolean("current", item.optBoolean("active", name == currentBranch))
                            if (isCur) currentBranch = name
                            val isRem = defaultRemote || item.optBoolean("remote", item.optBoolean("isRemote", false))
                            val upstream = item.optString("upstream", "")
                            val lastCommit = item.optString("subject", item.optString("hash", item.optString("commit", "")))
                            branches.add(
                                GitBranchItem(
                                    name = name,
                                    current = isCur,
                                    isRemote = isRem,
                                    upstream = upstream,
                                    lastCommit = lastCommit,
                                ),
                            )
                        }
                    }
                }
            }

            when {
                trimmed.startsWith("[") -> {
                    val arr = JSONArray(trimmed)
                    for (i in 0 until arr.length()) {
                        parseBranchItem(arr.opt(i))
                    }
                }
                trimmed.startsWith("{") -> {
                    val obj = JSONObject(trimmed)
                    currentBranch = obj.optString("current", obj.optString("branch", ""))
                    val localArr = obj.optJSONArray("branches") ?: obj.optJSONArray("local")
                    if (localArr != null) {
                        for (i in 0 until localArr.length()) {
                            parseBranchItem(localArr.opt(i), defaultRemote = false)
                        }
                    }
                    val remoteArr = obj.optJSONArray("remotes") ?: obj.optJSONArray("remote")
                    if (remoteArr != null) {
                        for (i in 0 until remoteArr.length()) {
                            parseBranchItem(remoteArr.opt(i), defaultRemote = true)
                        }
                    }
                }
            }
            if (currentBranch.isEmpty()) {
                currentBranch = branches.firstOrNull { it.current }?.name.orEmpty()
            }
            val normalized = branches.map {
                if (it.name == currentBranch && !it.isRemote) it.copy(current = true) else it
            }
            GitBranchesResponse(current = currentBranch, branches = normalized)
        }
    }

    fun gitCheckout(
        baseUrl: String,
        token: String,
        repo: String,
        branch: String,
        create: Boolean = false,
    ): Result<Unit> {
        val body = JSONObject()
            .put("repo", repo.trim())
            .put("branch", branch.trim())
            .put("create", create)
        return requestJson(baseUrl, "/api/git/checkout", token, method = "POST", bodyObj = body).map { }
    }

    private fun runGitRemoteJob(
        baseUrl: String,
        token: String,
        repo: String,
        action: String, // "fetch" | "pull" | "push"
    ): Result<JobStatus?> {
        val body = JSONObject().put("repo", repo.trim())
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/git/$action",
            token = token,
            method = "POST",
            bodyObj = body,
            readTimeoutMs = 30000,
        ).map { raw ->
            parseJobResponse(raw, fallbackKind = "git:$action").getOrNull()
        }
    }

    fun gitFetch(baseUrl: String, token: String, repo: String): Result<JobStatus?> =
        runGitRemoteJob(baseUrl, token, repo, "fetch")

    fun gitPull(baseUrl: String, token: String, repo: String): Result<JobStatus?> =
        runGitRemoteJob(baseUrl, token, repo, "pull")

    fun gitPush(baseUrl: String, token: String, repo: String): Result<JobStatus?> =
        runGitRemoteJob(baseUrl, token, repo, "push")

    // ───────────────────────────── v3: 3. Terminal ─────────────────────────────

    private fun parseTerminalObject(obj: JSONObject, fallbackCwd: String = "/home/thanh"): TerminalSessionInfo? {
        val id = obj.optString("id").ifEmpty { obj.optString("terminalId") }
        if (id.isEmpty()) return null
        val cwd = obj.optString("cwd", fallbackCwd).ifEmpty { fallbackCwd }
        val cols = obj.optInt("cols", 80).coerceAtLeast(20)
        val rows = obj.optInt("rows", 24).coerceAtLeast(5)
        val createdAt = obj.optString("createdAt", "")
        val folderLabel = cwd.trim().trimEnd('/').substringAfterLast('/').ifEmpty { "/" }
        val rawTitle = obj.optString("title", "").trim()
        val title = when {
            rawTitle.isEmpty() || rawTitle.equals("bash", ignoreCase = true) || rawTitle.equals("sh", ignoreCase = true) || rawTitle.equals("zsh", ignoreCase = true) ->
                folderLabel
            rawTitle.startsWith("bash · ", ignoreCase = true) ->
                rawTitle.removePrefix("bash · ").trim().ifEmpty { folderLabel }
            else -> rawTitle
        }
        val rawState = obj.optString("state", obj.optString("status", "")).trim().lowercase()
        val hasExitCode = obj.has("exitCode") && !obj.isNull("exitCode")
        val isExited = rawState == "exited" ||
            rawState == "closed" ||
            rawState == "dead" ||
            obj.optBoolean("exited", false) ||
            obj.optBoolean("closed", false) ||
            !obj.optBoolean("alive", true) ||
            hasExitCode
        val state = if (isExited) "exited" else rawState.ifEmpty { "running" }
        val alive = !isExited
        return TerminalSessionInfo(
            id = id,
            cwd = cwd,
            cols = cols,
            rows = rows,
            createdAt = createdAt,
            title = title,
            alive = alive,
            state = state,
        )
    }

    fun fetchTerminals(
        baseUrl: String,
        token: String,
        includeExited: Boolean = false,
    ): Result<List<TerminalSessionInfo>> {
        return requestJson(baseUrl, "/api/terminals", token).mapCatching { raw ->
            val trimmed = raw.trim()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> JSONObject(trimmed).optJSONArray("terminals") ?: JSONArray()
                else -> JSONArray()
            }
            val list = mutableListOf<TerminalSessionInfo>()
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                val info = parseTerminalObject(t) ?: continue
                if (includeExited || (info.alive && info.state != "exited")) {
                    list.add(info)
                }
            }
            list
        }
    }

    fun createTerminal(
        baseUrl: String,
        token: String,
        cwd: String,
        cols: Int = 96,
        rows: Int = 28,
    ): Result<TerminalSessionInfo> {
        val cleanCwd = cwd.trim().ifEmpty { "/home/thanh" }
        val body = JSONObject()
            .put("cwd", cleanCwd)
            .put("cols", cols)
            .put("rows", rows)
        return requestJson(baseUrl, "/api/terminals", token, method = "POST", bodyObj = body).mapCatching { raw ->
            val root = JSONObject(raw)
            val obj = root.optJSONObject("terminal") ?: root
            parseTerminalObject(obj, fallbackCwd = cleanCwd)
                ?: throw IllegalStateException("Daemon không trả về terminal id")
        }
    }

    fun sendTerminalInput(
        baseUrl: String,
        token: String,
        terminalId: String,
        data: String,
    ): Result<Unit> {
        val encId = URLEncoder.encode(terminalId, "UTF-8")
        val body = JSONObject().put("data", data)
        return requestJson(baseUrl, "/api/terminals/$encId/input", token, method = "POST", bodyObj = body).map { }
    }

    fun resizeTerminal(
        baseUrl: String,
        token: String,
        terminalId: String,
        cols: Int,
        rows: Int,
    ): Result<Unit> {
        val encId = URLEncoder.encode(terminalId, "UTF-8")
        val body = JSONObject()
            .put("cols", cols.coerceIn(20, 300))
            .put("rows", rows.coerceIn(5, 150))
        return requestJson(baseUrl, "/api/terminals/$encId/resize", token, method = "POST", bodyObj = body).map { }
    }

    fun killTerminal(
        baseUrl: String,
        token: String,
        terminalId: String,
    ): Result<Unit> {
        val encId = URLEncoder.encode(terminalId, "UTF-8")
        return requestJson(baseUrl, "/api/terminals/$encId", token, method = "DELETE").map { }
    }

    // ───────────────────────────── v3: 4. Mức dùng (Usage), Hệ thống & Cổng TCP ─────────────────────────────

    private fun parseSystemStatsObject(sys: JSONObject?): SystemMiniStats? {
        if (sys == null) return null
        val cpuPct = when {
            sys.has("cpuPercent") && !sys.isNull("cpuPercent") -> sys.optDouble("cpuPercent")
            sys.has("cpuUsage") && !sys.isNull("cpuUsage") -> sys.optDouble("cpuUsage")
            sys.optJSONObject("cpu") != null -> {
                val c = sys.optJSONObject("cpu")!!
                when {
                    c.has("percent") -> c.optDouble("percent")
                    c.has("usage") -> c.optDouble("usage")
                    else -> Double.NaN
                }
            }
            else -> Double.NaN
        }.takeIf { !it.isNaN() }

        val cpuObj = sys.optJSONObject("cpu")
        val cores = sys.optInt("cpuCores", cpuObj?.optInt("cores", cpuObj?.optInt("count", 0) ?: 0) ?: 0)
        val loadAvg = when (val loadNode = sys.opt("loadAvg") ?: cpuObj?.opt("loadAvg") ?: sys.opt("loadavg")) {
            is JSONArray -> {
                val parts = mutableListOf<String>()
                for (i in 0 until minOf(3, loadNode.length())) {
                    parts.add(String.format(java.util.Locale.US, "%.2f", loadNode.optDouble(i, 0.0)))
                }
                parts.joinToString(" / ")
            }
            is String -> loadNode
            else -> ""
        }

        val ramObj = sys.optJSONObject("ram") ?: sys.optJSONObject("memory") ?: sys.optJSONObject("mem")
        val ramUsed = when {
            sys.has("ramUsedBytes") -> sys.optLong("ramUsedBytes", 0L)
            sys.has("memUsed") -> sys.optLong("memUsed", 0L)
            ramObj != null && (ramObj.has("usedBytes") || ramObj.has("used")) -> ramObj.optLong("usedBytes", ramObj.optLong("used", 0L))
            // Daemon sends {totalBytes, availableBytes}
            ramObj != null && ramObj.has("availableBytes") -> (ramObj.optLong("totalBytes", 0L) - ramObj.optLong("availableBytes", 0L)).coerceAtLeast(0L)
            else -> 0L
        }
        val ramTotal = when {
            sys.has("ramTotalBytes") -> sys.optLong("ramTotalBytes", 0L)
            sys.has("memTotal") -> sys.optLong("memTotal", 0L)
            ramObj != null -> ramObj.optLong("totalBytes", ramObj.optLong("total", 0L))
            else -> 0L
        }

        fun parseMount(node: JSONObject?, defaultMount: String): StorageMountStat? {
            if (node == null) return null
            val total = node.optLong("totalBytes", node.optLong("total", node.optLong("size", 0L)))
            val used = if (node.has("usedBytes") || node.has("used")) node.optLong("usedBytes", node.optLong("used", 0L))
                else if (node.has("availableBytes")) (total - node.optLong("availableBytes", 0L)).coerceAtLeast(0L) else 0L
            if (total <= 0L && used <= 0L) return null
            val pct = if (node.has("usedPercent")) {
                node.optDouble("usedPercent", 0.0)
            } else if (total > 0L) {
                (used.toDouble() / total.toDouble()) * 100.0
            } else {
                0.0
            }
            return StorageMountStat(
                mount = node.optString("mount", node.optString("path", defaultMount)).ifEmpty { defaultMount },
                usedBytes = used,
                totalBytes = total,
                usedPercent = pct,
            )
        }

        val storageObj = sys.optJSONObject("storage") ?: sys.optJSONObject("disks") ?: sys.optJSONObject("fs")
        var dataMount = parseMount(
            sys.optJSONObject("dataStorage") ?: storageObj?.optJSONObject("/data") ?: storageObj?.optJSONObject("data"),
            "/data",
        )
        var sdcardMount = parseMount(
            sys.optJSONObject("sdcardStorage") ?: storageObj?.optJSONObject("/sdcard") ?: storageObj?.optJSONObject("sdcard"),
            "/sdcard",
        )
        val storageArr = sys.optJSONArray("storage") ?: sys.optJSONArray("disks") ?: sys.optJSONArray("mounts")
        if (storageArr != null) {
            for (i in 0 until storageArr.length()) {
                val m = storageArr.optJSONObject(i) ?: continue
                val path = m.optString("mount", m.optString("path", ""))
                if (path.contains("sdcard") || path.contains("storage/emulated")) {
                    if (sdcardMount == null) sdcardMount = parseMount(m, "/sdcard")
                } else if (path.contains("data") || path == "/") {
                    if (dataMount == null) dataMount = parseMount(m, "/data")
                }
            }
        }

        val batObj = sys.optJSONObject("battery")
        val batPct = when {
            sys.has("batteryPercent") && !sys.isNull("batteryPercent") -> sys.optInt("batteryPercent", -1).takeIf { it >= 0 }
            batObj != null && (batObj.has("percent") || batObj.has("level")) ->
                batObj.optInt("percent", batObj.optInt("level", -1)).takeIf { it >= 0 }
            else -> null
        }
        val batCharging = sys.optBoolean("batteryCharging", batObj?.optBoolean("charging", batObj?.optString("status") == "Charging") ?: false)
        val tempC = when {
            sys.has("temperatureC") && !sys.isNull("temperatureC") -> sys.optDouble("temperatureC")
            sys.has("temperature") && !sys.isNull("temperature") -> sys.optDouble("temperature")
            batObj != null && (batObj.has("temperatureC") || batObj.has("temperature") || batObj.has("tempC")) ->
                batObj.optDouble("temperatureC", batObj.optDouble("tempC", batObj.optDouble("temperature", Double.NaN)))
            else -> Double.NaN
        }.takeIf { !it.isNaN() }?.let { rawT ->
            // dumpsys battery temperature is often in tenths of a degree C (e.g. 345 -> 34.5)
            if (rawT > 120.0) rawT / 10.0 else rawT
        }

        val uptimeSec = when {
            sys.has("uptimeSeconds") -> sys.optLong("uptimeSeconds", 0L)
            sys.has("uptime") -> sys.optLong("uptime", 0L)
            else -> 0L
        }

        return SystemMiniStats(
            cpuPercent = cpuPct,
            cpuCores = cores,
            loadAvg = loadAvg,
            ramUsedBytes = ramUsed,
            ramTotalBytes = ramTotal,
            dataStorage = dataMount,
            sdcardStorage = sdcardMount,
            batteryPercent = batPct,
            batteryCharging = batCharging,
            temperatureC = tempC,
            uptimeSeconds = uptimeSec,
            source = sys.optString("source", "/proc & dumpsys battery").ifEmpty { "/proc & dumpsys battery" },
        )
    }

    private fun parsePortsArray(arr: JSONArray?): List<ListeningPortItem> {
        if (arr == null) return emptyList()
        val list = mutableListOf<ListeningPortItem>()
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            when (item) {
                is Number -> {
                    val p = item.toInt()
                    if (p in 1..65535) list.add(ListeningPortItem(port = p))
                }
                is JSONObject -> {
                    val p = item.optInt("port", 0)
                    if (p in 1..65535) {
                        val addr = item.optString("address", item.optString("host", item.optString("ip", "127.0.0.1"))).ifEmpty { "127.0.0.1" }
                        val proc = item.optString("process", item.optString("command", item.optString("name", "")))
                        val pid = item.optInt("pid", 0)
                        val proto = item.optString("proto", "tcp").ifEmpty { "tcp" }
                        list.add(ListeningPortItem(port = p, address = addr, process = proc, pid = pid, proto = proto))
                    }
                }
            }
        }
        return list.distinctBy { it.port }.sortedBy { it.port }
    }

    fun fetchSystemStats(baseUrl: String, token: String): SystemMiniStats? {
        for (route in listOf("/api/system", "/api/system/info", "/api/system/status")) {
            val res = requestJson(baseUrl, route, token)
            if (res.isSuccess) {
                try {
                    val root = JSONObject(res.getOrNull().orEmpty())
                    val sysObj = root.optJSONObject("system") ?: root
                    val parsed = parseSystemStatsObject(sysObj)
                    if (parsed != null) return parsed
                } catch (_: Exception) {
                }
            }
        }
        return null
    }

    fun fetchListeningPorts(baseUrl: String, token: String): List<ListeningPortItem> {
        for (route in listOf("/api/ports", "/api/system/ports", "/api/system")) {
            val res = requestJson(baseUrl, route, token)
            if (res.isSuccess) {
                try {
                    val trimmed = res.getOrNull().orEmpty().trim()
                    val arr = when {
                        trimmed.startsWith("[") -> JSONArray(trimmed)
                        trimmed.startsWith("{") -> {
                            val obj = JSONObject(trimmed)
                            obj.optJSONArray("ports")
                                ?: obj.optJSONArray("listeningPorts")
                                ?: obj.optJSONObject("system")?.optJSONArray("ports")
                        }
                        else -> null
                    }
                    val parsed = parsePortsArray(arr)
                    if (parsed.isNotEmpty() || arr != null) return parsed
                } catch (_: Exception) {
                }
            }
        }
        return emptyList()
    }

    /** Runs one tiny Haiku turn on the device to read Claude Code's own rate_limit_event. */
    fun refreshClaudeLimits(baseUrl: String, token: String): Result<Unit> =
        requestJson(baseUrl, "/api/usage/claude/refresh", token, method = "POST", bodyObj = JSONObject()).map { }

    fun fetchUsage(
        baseUrl: String,
        token: String,
        range: String = "7d", // "today" | "7d" | "30d"
    ): Result<UsageResponse> {
        val cleanRange = if (range in setOf("today", "7d", "30d")) range else "7d"
        return requestJson(baseUrl, "/api/usage?range=$cleanRange", token).mapCatching { raw ->
            val root = JSONObject(raw)
            val generatedAt = root.optString("generatedAt", "")
            val agentsNode = root.opt("agents")
            val agentsArr = when (agentsNode) {
                is JSONArray -> agentsNode
                is JSONObject -> {
                    val converted = JSONArray()
                    val keys = agentsNode.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val item = agentsNode.optJSONObject(k) ?: continue
                        if (!item.has("id")) item.put("id", k)
                        converted.put(item)
                    }
                    converted
                }
                else -> JSONArray()
            }

            val cards = mutableListOf<AgentUsageCardData>()
            for (i in 0 until agentsArr.length()) {
                val a = agentsArr.optJSONObject(i) ?: continue
                val id = a.optString("id", "agent-$i")
                val defaultName = when (id.lowercase()) {
                    "claude" -> "Claude Code"
                    "codex" -> "Codex"
                    "agy" -> "Antigravity (agy)"
                    "opencode" -> "OpenCode"
                    "turbo-android", "turbo" -> "Turbo Android (Phiên nội bộ)"
                    else -> id
                }
                val name = a.optString("name", defaultName).ifEmpty { defaultName }
                val source = a.optString("source", "")
                val note = a.optString("note", "")

                val limits = mutableListOf<UsageLimitBar>()
                val limArr = a.optJSONArray("limits") ?: a.optJSONArray("rateLimits")
                if (limArr != null) {
                    for (j in 0 until limArr.length()) {
                        val l = limArr.optJSONObject(j) ?: continue
                        val label = l.optString("label", l.optString("name", "Hạn mức ${j + 1}"))
                        val usedPct = l.optDouble(
                            "usedPercent",
                            l.optDouble("used_percent", l.optDouble("percent", 0.0)),
                        ).let { if (it.isNaN()) 0.0 else it.coerceIn(0.0, 100.0) }
                        val resetsAt = l.opt("resetsAt")?.takeIf { it != JSONObject.NULL }?.toString()
                            ?: l.opt("resets_at")?.takeIf { it != JSONObject.NULL }?.toString()
                            ?: ""
                        val windowMin = l.optInt("windowMinutes", l.optInt("window_minutes", 0))
                        limits.add(
                            UsageLimitBar(
                                label = label,
                                usedPercent = usedPct,
                                resetsAt = resetsAt,
                                windowMinutes = windowMin,
                            ),
                        )
                    }
                }

                val tokObj = a.optJSONObject("tokens") ?: a.optJSONObject("usage")
                val inTok = tokObj?.optLong("input", tokObj.optLong("inputTokens", 0L))
                    ?: a.optLong("inputTokens", 0L)
                val outTok = tokObj?.optLong("output", tokObj.optLong("outputTokens", 0L))
                    ?: a.optLong("outputTokens", 0L)
                val cacheTok = tokObj?.optLong(
                    "cache",
                    tokObj.optLong("cacheTokens", tokObj.optLong("cacheRead", tokObj.optLong("cached", 0L))),
                ) ?: a.optLong("cacheTokens", 0L)
                val turns = tokObj?.optInt("turns", a.optInt("turns", 0)) ?: a.optInt("turns", 0)

                val costUsd = when {
                    a.has("costUsd") && !a.isNull("costUsd") -> a.optDouble("costUsd")
                    a.has("cost") && !a.isNull("cost") -> a.optDouble("cost")
                    tokObj != null && tokObj.has("costUsd") -> tokObj.optDouble("costUsd")
                    else -> Double.NaN
                }.takeIf { !it.isNaN() }

                val byDay = mutableListOf<UsageDayPoint>()
                val dayArr = a.optJSONArray("byDay") ?: a.optJSONArray("daily") ?: a.optJSONArray("days")
                if (dayArr != null) {
                    for (j in 0 until dayArr.length()) {
                        val d = dayArr.optJSONObject(j) ?: continue
                        val dateStr = d.optString("date", d.optString("day", ""))
                        val shortLabel = if (dateStr.length >= 10) {
                            "${dateStr.substring(8, 10)}/${dateStr.substring(5, 7)}"
                        } else {
                            dateStr.ifEmpty { "D${j + 1}" }
                        }
                        val dTokObj = d.optJSONObject("tokens")
                        val dIn = dTokObj?.optLong("input", 0L) ?: d.optLong("input", d.optLong("inputTokens", 0L))
                        val dOut = dTokObj?.optLong("output", 0L) ?: d.optLong("output", d.optLong("outputTokens", 0L))
                        val dCache = dTokObj?.optLong("cache", 0L) ?: d.optLong("cache", d.optLong("cacheTokens", 0L))
                        val dTotal = d.optLong("total", d.optLong("tokens", dIn + dOut + dCache)).let {
                            if (it > 0L) it else (dIn + dOut + dCache)
                        }
                        val dCost = d.optDouble("costUsd", d.optDouble("cost", 0.0)).let { if (it.isNaN()) 0.0 else it }
                        byDay.add(
                            UsageDayPoint(
                                date = dateStr,
                                label = shortLabel,
                                input = dIn,
                                output = dOut,
                                cache = dCache,
                                total = dTotal,
                                costUsd = dCost,
                            ),
                        )
                    }
                }

                cards.add(
                    AgentUsageCardData(
                        id = id,
                        name = name,
                        source = source,
                        limits = limits,
                        tokens = UsageTokenTotals(
                            input = inTok,
                            output = outTok,
                            cache = cacheTok,
                            turns = turns,
                        ),
                        costUsd = costUsd,
                        byDay = byDay,
                        note = note,
                    ),
                )
            }

            val embeddedSystem = parseSystemStatsObject(root.optJSONObject("system"))
            val embeddedPorts = parsePortsArray(root.optJSONArray("ports") ?: root.optJSONArray("listeningPorts"))

            val finalSystem = embeddedSystem ?: fetchSystemStats(baseUrl, token)
            val finalPorts = if (embeddedPorts.isNotEmpty() || root.has("ports")) {
                embeddedPorts
            } else {
                fetchListeningPorts(baseUrl, token)
            }

            UsageResponse(
                generatedAt = generatedAt,
                range = cleanRange,
                agents = cards,
                system = finalSystem,
                ports = finalPorts,
            )
        }
    }

    /** Optional v4 Codex live limit refresh route if supported by backend. */
    fun refreshCodexLimits(baseUrl: String, token: String): Result<Unit> =
        requestJson(baseUrl, "/api/usage/codex/refresh", token, method = "POST", bodyObj = JSONObject()).map { }

    // ───────────────────────────── v4: 2. Thumbnail Helper cho Attachments ─────────────────────────────

    fun fetchAttachmentBitmap(
        baseUrl: String,
        token: String,
        rawPath: String,
        sessionCwd: String = "/home/thanh",
    ): ImageBitmap? {
        val cleanPath = rawPath.trim()
        if (cleanPath.isEmpty()) return null
        val cleanCwd = sessionCwd.trim().trimEnd('/').ifEmpty { "/home/thanh" }
        val relativeToCwd = when {
            cleanPath.startsWith("$cleanCwd/") -> cleanPath.removePrefix("$cleanCwd/")
            cleanPath.startsWith("/") -> cleanPath.trimStart('/')
            else -> cleanPath
        }
        // Thử tải với path tương đối theo chuẩn V3_API.md trước, sau đó thử trực tiếp
        fetchFileRawBitmap(baseUrl, token, path = relativeToCwd, root = cleanCwd)?.let { return it }
        if (relativeToCwd != cleanPath) {
            fetchFileRawBitmap(baseUrl, token, path = cleanPath, root = cleanCwd)?.let { return it }
        }
        return null
    }

    // ───────────────────────────── v4: 3. Composer Commands (GET /api/commands) ─────────────────────────────

    fun builtInCommandsFor(agentId: String): List<SlashCommandItem> {
        val cleanAgent = agentId.trim().lowercase().ifEmpty { "claude" }
        val list = mutableListOf(
            SlashCommandItem(
                name = "clear",
                description = "Tạo phiên trò chuyện mới trong thư mục dự án hiện tại",
                isBuiltIn = true,
                agent = cleanAgent,
                source = "Mặc định",
            ),
            SlashCommandItem(
                name = "model",
                description = "Chọn hoặc đổi model cho phiên và agent hiện tại",
                isBuiltIn = true,
                agent = cleanAgent,
                source = "Mặc định",
            ),
        )
        if (cleanAgent == "claude") {
            list.add(
                SlashCommandItem(
                    name = "compact",
                    description = "Thu gọn ngữ cảnh hội thoại Claude Code để tiết kiệm token",
                    isBuiltIn = true,
                    agent = "claude",
                    source = "Claude Code",
                ),
            )
        }
        list.add(
            SlashCommandItem(
                name = "status",
                description = "Xem trạng thái phiên, thư mục làm việc, model và kết nối daemon",
                isBuiltIn = true,
                agent = cleanAgent,
                source = "Mặc định",
            ),
        )
        return list
    }

    fun fetchCommands(
        baseUrl: String,
        token: String,
        agent: String,
        cwd: String,
    ): Result<List<SlashCommandItem>> {
        val cleanAgent = agent.trim().lowercase().ifEmpty { "claude" }
        val cleanCwd = cwd.trim().ifEmpty { "/home/thanh" }
        val encAgent = URLEncoder.encode(cleanAgent, "UTF-8")
        val encCwd = URLEncoder.encode(cleanCwd, "UTF-8")
        val builtIns = builtInCommandsFor(cleanAgent)

        return requestJson(baseUrl, "/api/commands?agent=$encAgent&cwd=$encCwd", token).mapCatching { raw ->
            val trimmed = raw.trim()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val obj = JSONObject(trimmed)
                    val merged = JSONArray()
                    for (key in listOf("commands", "builtins", "builtIns", "custom", "items")) {
                        val sub = obj.optJSONArray(key) ?: continue
                        for (i in 0 until sub.length()) {
                            merged.put(sub.opt(i))
                        }
                    }
                    merged
                }
                else -> JSONArray()
            }

            val parsed = LinkedHashMap<String, SlashCommandItem>()
            // Đưa built-ins chuẩn lên đầu trước
            for (b in builtIns) {
                parsed[b.name.lowercase()] = b
            }

            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                when (item) {
                    is String -> {
                        val n = item.trim().removePrefix("/").trim()
                        if (n.isNotEmpty() && !parsed.containsKey(n.lowercase())) {
                            parsed[n.lowercase()] = SlashCommandItem(
                                name = n,
                                description = "Lệnh /$n",
                                isBuiltIn = n.lowercase() in setOf("clear", "model", "compact", "status"),
                                agent = cleanAgent,
                            )
                        }
                    }
                    is JSONObject -> {
                        val rawName = item.optString("name")
                            .ifEmpty { item.optString("command") }
                            .ifEmpty { item.optString("id") }
                            .trim()
                            .removePrefix("/")
                            .trim()
                        if (rawName.isEmpty()) continue
                        val key = rawName.lowercase()
                        if (key == "compact" && cleanAgent != "claude") continue
                        val existing = parsed[key]
                        val desc = item.optString("description")
                            .ifEmpty { item.optString("summary") }
                            .ifEmpty { item.optString("title") }
                            .ifEmpty { existing?.description.orEmpty() }
                            .ifEmpty { "Lệnh tuỳ chỉnh /$rawName" }
                        val kind = item.optString("kind", item.optString("type", "")).lowercase()
                        val isBuiltIn = existing?.isBuiltIn == true ||
                            item.optBoolean("builtin", item.optBoolean("builtIn", false)) ||
                            kind == "builtin" ||
                            key in setOf("clear", "model", "compact", "status")
                        val src = item.optString("source")
                            .ifEmpty { item.optString("scope") }
                            .ifEmpty { item.optString("path") }
                            .ifEmpty { existing?.source.orEmpty() }
                        parsed[key] = SlashCommandItem(
                            name = rawName,
                            description = desc,
                            isBuiltIn = isBuiltIn,
                            agent = item.optString("agent", cleanAgent).ifEmpty { cleanAgent },
                            source = src,
                        )
                    }
                }
            }
            parsed.values.toList()
        }.recover {
            builtIns
        }
    }

    // ───────────────────────────── v4: 6. GitHub Pull Requests (/api/github/pr*) ─────────────────────────────

    private fun normalizeRelativeRepo(root: String, repo: String): String {
        val cleanRoot = root.trim().trimEnd('/')
        val cleanRepo = repo.trim().trimEnd('/')
        if (cleanRepo.isEmpty() || cleanRepo == cleanRoot) return ""
        if (cleanRoot.isNotEmpty() && cleanRepo.startsWith("$cleanRoot/")) {
            return cleanRepo.removePrefix("$cleanRoot/").trim('/')
        }
        return cleanRepo
    }

    private fun classifySingleCheckState(statusRaw: String, conclusionRaw: String, stateRaw: String): String {
        val status = statusRaw.trim().uppercase()
        val conclusion = conclusionRaw.trim().uppercase()
        val state = stateRaw.trim().uppercase()

        if (conclusion in setOf("FAILURE", "TIMED_OUT", "CANCELLED", "ACTION_REQUIRED", "STARTUP_FAILURE", "ERROR") ||
            state in setOf("FAILURE", "ERROR")
        ) {
            return "failure"
        }
        if (status in setOf("IN_PROGRESS", "QUEUED", "PENDING", "WAITING", "REQUESTED") ||
            state in setOf("PENDING", "EXPECTED") ||
            (status.isNotEmpty() && status != "COMPLETED" && conclusion.isEmpty())
        ) {
            return "pending"
        }
        if (conclusion in setOf("SUCCESS", "NEUTRAL", "SKIPPED") || state == "SUCCESS") {
            return "success"
        }
        return "neutral"
    }

    private fun parsePrChecksList(prObj: JSONObject): List<GitHubPrCheckItem> {
        val arr = prObj.optJSONArray("checks")
            ?: prObj.optJSONArray("statusCheckRollup")
            ?: prObj.optJSONObject("statusCheckRollup")?.optJSONArray("contexts")
            ?: prObj.optJSONObject("statusCheckRollup")?.optJSONArray("nodes")
            ?: return emptyList()

        val list = mutableListOf<GitHubPrCheckItem>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val name = c.optString("name")
                .ifEmpty { c.optString("context") }
                .ifEmpty { c.optString("title") }
                .ifEmpty { "Check #${i + 1}" }
            val status = c.optString("status", "")
            val conclusion = c.optString("conclusion", "")
            val state = c.optString("state", "")
            val kind = classifySingleCheckState(status, conclusion, state)
            val url = c.optString("detailsUrl")
                .ifEmpty { c.optString("targetUrl") }
                .ifEmpty { c.optString("url") }
            val workflow = c.optString("workflowName", "")
            val desc = c.optString("description", c.optString("summary", ""))
            list.add(
                GitHubPrCheckItem(
                    name = name,
                    status = status,
                    conclusion = conclusion.ifEmpty { state },
                    stateKind = kind,
                    url = url,
                    workflow = workflow,
                    description = desc,
                ),
            )
        }
        return list
    }

    private fun parsePrAuthor(node: Any?): String {
        return when (node) {
            is JSONObject -> node.optString("login").ifEmpty { node.optString("name") }
            is String -> node.trim()
            else -> ""
        }
    }

    private fun parsePrSummaryObject(obj: JSONObject): GitHubPrSummary? {
        val number = obj.optInt("number", 0)
        if (number <= 0) return null
        val title = obj.optString("title", "PR #$number").ifEmpty { "PR #$number" }
        val headRef = obj.optString("headRefName")
            .ifEmpty { obj.optString("head") }
            .ifEmpty { obj.optString("branch") }
        val baseRef = obj.optString("baseRefName")
            .ifEmpty { obj.optString("base") }
        val rawState = obj.optString("state", "OPEN").uppercase()
        val isDraft = obj.optBoolean("isDraft", obj.optBoolean("draft", false))
        val url = obj.optString("url", obj.optString("htmlUrl", ""))
        val updatedAt = obj.optString("updatedAt", obj.optString("createdAt", ""))
        val author = parsePrAuthor(obj.opt("author") ?: obj.opt("user"))

        val checks = parsePrChecksList(obj)
        var passed = 0
        var failed = 0
        var pending = 0
        for (ch in checks) {
            when (ch.stateKind) {
                "failure" -> failed++
                "pending" -> pending++
                "success" -> passed++
            }
        }

        // Hỗ trợ trường hợp backend trả sẵn chuỗi hoặc object tóm tắt check
        val explicitCheckState = obj.optString("checkState", obj.optString("checksState", obj.optString("checkStatus", ""))).lowercase()
        val rollupObj = obj.optJSONObject("statusCheckRollup")
        val rollupState = rollupObj?.optString("state", "")?.lowercase().orEmpty()

        val computedCheckState = when {
            failed > 0 || explicitCheckState in setOf("failure", "failed", "error") || rollupState in setOf("failure", "error") -> "failure"
            pending > 0 || explicitCheckState in setOf("pending", "in_progress", "running") || rollupState == "pending" -> "pending"
            passed > 0 || explicitCheckState in setOf("success", "passed", "ok") || rollupState == "success" -> "success"
            else -> "none"
        }

        val total = if (checks.isNotEmpty()) checks.size else (passed + failed + pending)
        return GitHubPrSummary(
            number = number,
            title = title,
            headRefName = headRef,
            baseRefName = baseRef,
            state = rawState,
            isDraft = isDraft,
            url = url,
            updatedAt = updatedAt,
            author = author,
            checkState = computedCheckState,
            checksPassed = passed,
            checksFailed = failed,
            checksPending = pending,
            checksTotal = total,
        )
    }

    fun fetchGitHubPrs(
        baseUrl: String,
        token: String,
        root: String,
        repo: String,
    ): Result<List<GitHubPrSummary>> {
        val cleanRoot = root.trim().ifEmpty { "/home/thanh" }
        val relRepo = normalizeRelativeRepo(cleanRoot, repo)
        val encRoot = URLEncoder.encode(cleanRoot, "UTF-8")
        val encRepo = URLEncoder.encode(relRepo, "UTF-8")
        return requestJson(baseUrl, "/api/github/prs?root=$encRoot&repo=$encRepo", token).mapCatching { raw ->
            val trimmed = raw.trim()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val obj = JSONObject(trimmed)
                    obj.optJSONArray("prs")
                        ?: obj.optJSONArray("pullRequests")
                        ?: obj.optJSONArray("items")
                        ?: JSONArray()
                }
                else -> JSONArray()
            }
            val list = mutableListOf<GitHubPrSummary>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                parsePrSummaryObject(item)?.let { list.add(it) }
            }
            list
        }
    }

    fun fetchGitHubPrDetail(
        baseUrl: String,
        token: String,
        root: String,
        repo: String,
        number: Int,
    ): Result<GitHubPrDetail> {
        val cleanRoot = root.trim().ifEmpty { "/home/thanh" }
        val relRepo = normalizeRelativeRepo(cleanRoot, repo)
        val encRoot = URLEncoder.encode(cleanRoot, "UTF-8")
        val encRepo = URLEncoder.encode(relRepo, "UTF-8")
        return requestJson(baseUrl, "/api/github/pr?root=$encRoot&repo=$encRepo&number=$number", token).mapCatching { raw ->
            val rootObj = JSONObject(raw)
            val obj = rootObj.optJSONObject("pr") ?: rootObj.optJSONObject("pullRequest") ?: rootObj
            val summary = parsePrSummaryObject(obj.apply { if (!has("number")) put("number", number) })
                ?: GitHubPrSummary(
                    number = number,
                    title = obj.optString("title", "PR #$number"),
                    headRefName = obj.optString("headRefName", ""),
                    baseRefName = obj.optString("baseRefName", ""),
                    state = obj.optString("state", "OPEN"),
                )
            val body = obj.optString("body", rootObj.optString("body", ""))
            val checks = parsePrChecksList(obj).ifEmpty { parsePrChecksList(rootObj) }

            val reviews = mutableListOf<GitHubPrReviewItem>()
            val revArr = obj.optJSONArray("reviews") ?: rootObj.optJSONArray("reviews")
            if (revArr != null) {
                for (i in 0 until revArr.length()) {
                    val r = revArr.optJSONObject(i) ?: continue
                    val author = parsePrAuthor(r.opt("author") ?: r.opt("user"))
                    val state = r.optString("state", "COMMENTED").uppercase()
                    val rBody = r.optString("body", "").trim()
                    val submittedAt = r.optString("submittedAt", r.optString("createdAt", ""))
                    if (rBody.isNotEmpty() || state != "COMMENTED") {
                        reviews.add(
                            GitHubPrReviewItem(
                                id = r.optString("id", "rev-$i"),
                                author = author.ifEmpty { "reviewer" },
                                state = state,
                                body = rBody,
                                submittedAt = submittedAt,
                            ),
                        )
                    }
                }
            }

            val comments = mutableListOf<GitHubPrCommentItem>()
            for (cKey in listOf("comments", "reviewComments")) {
                val cArr = obj.optJSONArray(cKey) ?: rootObj.optJSONArray(cKey) ?: continue
                for (i in 0 until cArr.length()) {
                    val c = cArr.optJSONObject(i) ?: continue
                    val author = parsePrAuthor(c.opt("author") ?: c.opt("user"))
                    val cBody = c.optString("body", "").trim()
                    if (cBody.isEmpty()) continue
                    val createdAt = c.optString("createdAt", c.optString("updatedAt", ""))
                    val path = c.optString("path", "")
                    val line = if (c.has("line") && !c.isNull("line")) c.optInt("line", 0).takeIf { it > 0 } else null
                    comments.add(
                        GitHubPrCommentItem(
                            id = c.optString("id", "$cKey-$i"),
                            author = author.ifEmpty { "user" },
                            body = cBody,
                            createdAt = createdAt,
                            path = path,
                            line = line,
                        ),
                    )
                }
            }

            val files = mutableListOf<GitHubPrFileItem>()
            val fArr = obj.optJSONArray("files") ?: rootObj.optJSONArray("files")
            if (fArr != null) {
                for (i in 0 until fArr.length()) {
                    val fItem = fArr.opt(i)
                    when (fItem) {
                        is String -> {
                            if (fItem.isNotBlank()) files.add(GitHubPrFileItem(path = fItem.trim()))
                        }
                        is JSONObject -> {
                            val p = fItem.optString("path").ifEmpty { fItem.optString("filename") }.trim()
                            if (p.isNotEmpty()) {
                                files.add(
                                    GitHubPrFileItem(
                                        path = p,
                                        additions = fItem.optInt("additions", 0),
                                        deletions = fItem.optInt("deletions", 0),
                                        status = fItem.optString("status", ""),
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            GitHubPrDetail(
                summary = summary,
                body = body,
                checks = checks,
                reviews = reviews,
                comments = comments,
                files = files,
            )
        }
    }

    fun createGitHubPr(
        baseUrl: String,
        token: String,
        root: String,
        repo: String,
        title: String,
        body: String,
        base: String,
        draft: Boolean,
    ): Result<GitHubCreatePrResponse> {
        val cleanRoot = root.trim().ifEmpty { "/home/thanh" }
        val relRepo = normalizeRelativeRepo(cleanRoot, repo)
        val payload = JSONObject()
            .put("root", cleanRoot)
            .put("repo", relRepo)
            .put("title", title.trim())
            .put("body", body)
            .put("base", base.trim())
            .put("draft", draft)
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/github/pr",
            token = token,
            method = "POST",
            bodyObj = payload,
            readTimeoutMs = 30000,
        ).mapCatching { raw ->
            val maybeJob = parseJobResponse(raw, fallbackKind = "github:pr:create").getOrNull()
            val obj = try {
                JSONObject(raw.ifBlank { "{}" })
            } catch (_: Exception) {
                JSONObject()
            }
            val num = obj.optInt("number", 0).takeIf { it > 0 }
                ?: obj.optJSONObject("pr")?.optInt("number", 0)?.takeIf { it > 0 }
            val url = obj.optString("url")
                .ifEmpty { obj.optJSONObject("pr")?.optString("url").orEmpty() }
                .ifEmpty { maybeJob?.urls?.firstOrNull().orEmpty() }
            GitHubCreatePrResponse(
                job = maybeJob,
                number = num,
                url = url,
            )
        }
    }

    fun checkoutGitHubPr(
        baseUrl: String,
        token: String,
        root: String,
        repo: String,
        number: Int,
    ): Result<JobStatus?> {
        val cleanRoot = root.trim().ifEmpty { "/home/thanh" }
        val relRepo = normalizeRelativeRepo(cleanRoot, repo)
        val payload = JSONObject()
            .put("root", cleanRoot)
            .put("repo", relRepo)
            .put("number", number)
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/github/pr/checkout",
            token = token,
            method = "POST",
            bodyObj = payload,
            readTimeoutMs = 30000,
        ).map { raw ->
            parseJobResponse(raw, fallbackKind = "github:pr:checkout").getOrNull()
        }
    }

    // ───────────────────────────── v5: 7. Thay đổi tệp trong Chat & Hoàn tác (Snapshot Revert) ─────────────────────────────

    fun parseSseFileChangeEvent(json: JSONObject, seq: Int, ts: String): AgentFileChangeItem? {
        val rawPath = json.optString("path")
            .ifEmpty { json.optString("file") }
            .ifEmpty { json.optString("filePath") }
            .trim()
        if (rawPath.isEmpty()) return null
        val changeId = json.optString("changeId")
            .ifEmpty { json.optString("change_id") }
            .ifEmpty { json.optString("id") }
            .ifEmpty { "chg-$seq-${rawPath.hashCode()}" }
            .trim()
        val diff = json.optString("diff")
            .ifEmpty { json.optString("patch") }
            .ifEmpty { json.optString("unifiedDiff") }
        var added = json.optInt("added", json.optInt("additions", json.optInt("linesAdded", -1)))
        var removed = json.optInt("removed", json.optInt("deletions", json.optInt("linesRemoved", -1)))
        if ((added < 0 || removed < 0) && diff.isNotBlank()) {
            var a = 0
            var r = 0
            var inHunk = false
            for (line in diff.lines()) {
                when {
                    line.startsWith("@@") -> inHunk = true
                    inHunk && line.startsWith("+") && !line.startsWith("+++") -> a++
                    inHunk && line.startsWith("-") && !line.startsWith("---") -> r++
                }
            }
            if (added < 0) added = a
            if (removed < 0) removed = r
        }
        val tool = json.optString("tool", "").ifEmpty { json.optString("kind", "Edit") }
        val reverted = json.optBoolean("reverted", false)
        return AgentFileChangeItem(
            changeId = changeId,
            path = rawPath,
            diff = diff,
            added = added.coerceAtLeast(0),
            removed = removed.coerceAtLeast(0),
            tool = tool,
            ts = ts,
            reverted = reverted,
        )
    }

    fun revertFileChange(
        baseUrl: String,
        token: String,
        sessionId: String,
        changeId: String,
    ): Result<RevertFileChangeResult> {
        var conn: HttpURLConnection? = null
        return try {
            val encSession = URLEncoder.encode(sessionId.trim(), "UTF-8")
            val encChange = URLEncoder.encode(changeId.trim(), "UTF-8")
            conn = openConnection(
                baseUrl = baseUrl,
                path = "/api/sessions/$encSession/changes/$encChange/revert",
                token = token,
                method = "POST",
                readTimeoutMs = 20000,
            )
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val raw = readBody(conn)
            when {
                code == 409 -> {
                    var currentDiff = ""
                    var msg = "Tệp đã bị thay đổi sau lượt sửa này (HTTP 409)"
                    val trimmed = raw.trim()
                    if (trimmed.startsWith("{")) {
                        try {
                            val obj = JSONObject(trimmed)
                            for (k in listOf("diff", "currentDiff", "patch", "current", "unifiedDiff")) {
                                if (obj.has(k) && !obj.isNull(k)) {
                                    currentDiff = obj.optString(k, "")
                                    if (currentDiff.isNotEmpty()) break
                                }
                            }
                            val err = obj.optString("error").ifEmpty { obj.optString("message") }
                            if (err.isNotBlank()) msg = err
                        } catch (_: Exception) {
                        }
                    } else if (trimmed.isNotEmpty()) {
                        currentDiff = extractDiffString(trimmed)
                    }
                    Result.success(
                        RevertFileChangeResult(
                            ok = false,
                            conflict409 = true,
                            currentDiff = currentDiff,
                            message = msg,
                        ),
                    )
                }
                code in 200..299 -> {
                    Result.success(
                        RevertFileChangeResult(
                            ok = true,
                            conflict409 = false,
                        ),
                    )
                }
                else -> {
                    Result.failure(IllegalStateException(extractErrorMessage(code, raw)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    // ───────────────────────────── v5: 8A. Hàng đợi tin nhắn theo phiên (Session Queue) ─────────────────────────────

    private fun parseQueuedItemObject(obj: JSONObject, fallbackIdx: Int): QueuedPromptItem? {
        val id = obj.optString("id")
            .ifEmpty { obj.optString("itemId") }
            .ifEmpty { obj.optString("queueId") }
            .ifEmpty { "q-$fallbackIdx" }
            .trim()
        val text = obj.optString("text")
            .ifEmpty { obj.optString("prompt") }
            .ifEmpty { obj.optString("message") }
        val attachments = mutableListOf<String>()
        val attArr = obj.optJSONArray("attachments")
        if (attArr != null) {
            for (i in 0 until attArr.length()) {
                when (val a = attArr.opt(i)) {
                    is String -> if (a.isNotBlank()) attachments.add(a.trim())
                    is JSONObject -> {
                        val p = a.optString("path").ifEmpty { a.optString("file") }.ifEmpty { a.optString("name") }.trim()
                        if (p.isNotEmpty()) attachments.add(p)
                    }
                }
            }
        }
        if (text.isEmpty() && attachments.isEmpty()) return null
        val createdAt = obj.optString("createdAt")
            .ifEmpty { obj.optString("addedAt") }
            .ifEmpty { obj.optString("ts") }
        return QueuedPromptItem(
            id = id,
            text = text,
            attachments = attachments,
            createdAt = createdAt,
        )
    }

    fun parseQueueStateFromJson(raw: String, fallbackPaused: Boolean = false): SessionQueueState {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return SessionQueueState(emptyList(), fallbackPaused)
        var paused = fallbackPaused
        val items = mutableListOf<QueuedPromptItem>()

        fun parseItemsArray(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                when (val entry = arr.opt(i)) {
                    is JSONObject -> parseQueuedItemObject(entry, i)?.let { items.add(it) }
                    is String -> if (entry.isNotBlank()) {
                        items.add(QueuedPromptItem(id = "q-$i", text = entry))
                    }
                }
            }
        }

        when {
            trimmed.startsWith("[") -> {
                parseItemsArray(JSONArray(trimmed))
            }
            trimmed.startsWith("{") -> {
                val root = JSONObject(trimmed)
                val queueSubObj = root.optJSONObject("queue")
                paused = when {
                    root.has("paused") -> root.optBoolean("paused", fallbackPaused)
                    queueSubObj != null && queueSubObj.has("paused") -> queueSubObj.optBoolean("paused", fallbackPaused)
                    root.optString("state").equals("paused", ignoreCase = true) -> true
                    else -> fallbackPaused
                }
                val arr = root.optJSONArray("items")
                    ?: root.optJSONArray("queue")
                    ?: queueSubObj?.optJSONArray("items")
                    ?: root.optJSONArray("prompts")
                    ?: root.optJSONArray("messages")
                if (arr != null) {
                    parseItemsArray(arr)
                } else {
                    val singleObj = root.optJSONObject("item") ?: root
                    parseQueuedItemObject(singleObj, 0)?.let { items.add(it) }
                }
            }
        }
        return SessionQueueState(items = items, paused = paused)
    }

    fun fetchSessionQueue(
        baseUrl: String,
        token: String,
        sessionId: String,
    ): Result<SessionQueueState> {
        val encId = URLEncoder.encode(sessionId.trim(), "UTF-8")
        return requestJson(baseUrl, "/api/sessions/$encId/queue", token).mapCatching { raw ->
            parseQueueStateFromJson(raw)
        }
    }

    fun enqueueSessionPrompt(
        baseUrl: String,
        token: String,
        sessionId: String,
        text: String,
        attachments: List<String> = emptyList(),
    ): Result<SessionQueueState> {
        val encId = URLEncoder.encode(sessionId.trim(), "UTF-8")
        val body = JSONObject().put("text", text)
        if (attachments.isNotEmpty()) {
            val arr = JSONArray()
            attachments.forEach { p ->
                val clean = p.trim()
                if (clean.isNotEmpty()) arr.put(clean)
            }
            body.put("attachments", arr)
        }
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$encId/queue",
            token = token,
            method = "POST",
            bodyObj = body,
        ).mapCatching { raw ->
            val parsed = parseQueueStateFromJson(raw)
            if (parsed.items.isNotEmpty()) {
                parsed
            } else {
                fetchSessionQueue(baseUrl, token, sessionId).getOrDefault(parsed)
            }
        }
    }

    fun deleteSessionQueueItem(
        baseUrl: String,
        token: String,
        sessionId: String,
        itemId: String,
    ): Result<SessionQueueState> {
        val encSession = URLEncoder.encode(sessionId.trim(), "UTF-8")
        val encItem = URLEncoder.encode(itemId.trim(), "UTF-8")
        val r1 = requestJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$encSession/queue/$encItem",
            token = token,
            method = "DELETE",
        )
        val finalRes = if (r1.isSuccess) {
            r1
        } else {
            requestJson(
                baseUrl = baseUrl,
                path = "/api/sessions/$encSession/queue?itemId=$encItem&id=$encItem",
                token = token,
                method = "DELETE",
            )
        }
        return finalRes.mapCatching { raw ->
            fetchSessionQueue(baseUrl, token, sessionId).getOrElse {
                parseQueueStateFromJson(raw)
            }
        }
    }

    fun clearSessionQueue(
        baseUrl: String,
        token: String,
        sessionId: String,
    ): Result<SessionQueueState> {
        val encSession = URLEncoder.encode(sessionId.trim(), "UTF-8")
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$encSession/queue",
            token = token,
            method = "DELETE",
        ).mapCatching { raw ->
            parseQueueStateFromJson(raw)
        }
    }

    fun reorderSessionQueue(
        baseUrl: String,
        token: String,
        sessionId: String,
        orderedIds: List<String>,
    ): Result<SessionQueueState> {
        val encSession = URLEncoder.encode(sessionId.trim(), "UTF-8")
        val arr = JSONArray()
        orderedIds.forEach { if (it.isNotBlank()) arr.put(it.trim()) }
        val body = JSONObject().put("order", arr)
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$encSession/queue",
            token = token,
            method = "PATCH",
            bodyObj = body,
        ).mapCatching { raw ->
            val parsed = parseQueueStateFromJson(raw)
            if (parsed.items.isNotEmpty()) {
                parsed
            } else {
                fetchSessionQueue(baseUrl, token, sessionId).getOrDefault(parsed)
            }
        }
    }

    fun setSessionQueuePaused(
        baseUrl: String,
        token: String,
        sessionId: String,
        paused: Boolean,
    ): Result<SessionQueueState> {
        val encSession = URLEncoder.encode(sessionId.trim(), "UTF-8")
        val patchBody = JSONObject().put("paused", paused)
        val r1 = requestJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$encSession/queue",
            token = token,
            method = "PATCH",
            bodyObj = patchBody,
        )
        if (r1.isSuccess) {
            return r1.mapCatching { raw ->
                fetchSessionQueue(baseUrl, token, sessionId).getOrElse {
                    parseQueueStateFromJson(raw, fallbackPaused = paused)
                }
            }
        }
        val subAction = if (paused) "pause" else "resume"
        val r2 = requestJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$encSession/queue/$subAction",
            token = token,
            method = "POST",
            bodyObj = patchBody,
        )
        return r2.mapCatching { raw ->
            fetchSessionQueue(baseUrl, token, sessionId).getOrElse {
                parseQueueStateFromJson(raw, fallbackPaused = paused)
            }
        }
    }

    // ───────────────────────────── v5: 8B. Lịch chạy tự động (Schedules) ─────────────────────────────

    private fun parseScheduleObject(obj: JSONObject, fallbackIdx: Int = 0): ScheduleItem? {
        val id = obj.optString("id")
            .ifEmpty { obj.optString("scheduleId") }
            .ifEmpty { "sched-$fallbackIdx" }
            .trim()
        val text = obj.optString("text")
            .ifEmpty { obj.optString("prompt") }
            .ifEmpty { obj.optString("message") }
            .trim()
        if (id.isEmpty() && text.isEmpty()) return null

        val enabled = obj.optBoolean("enabled", true)
        val at = obj.optString("at", "").trim()
        val cron = obj.optString("cron", "").trim()
        val sessionId = obj.optString("sessionId", "").trim()

        val nsObj = obj.optJSONObject("newSession")
        val newSession = when {
            nsObj != null -> ScheduleNewSessionSpec(
                agent = nsObj.optString("agent", "claude").ifEmpty { "claude" },
                cwd = nsObj.optString("cwd", "/home/thanh").ifEmpty { "/home/thanh" },
                model = nsObj.optString("model", ""),
            )
            sessionId.isEmpty() && (obj.has("agent") || obj.has("cwd")) -> ScheduleNewSessionSpec(
                agent = obj.optString("agent", "claude").ifEmpty { "claude" },
                cwd = obj.optString("cwd", "/home/thanh").ifEmpty { "/home/thanh" },
                model = obj.optString("model", ""),
            )
            else -> null
        }

        val limitObj = obj.optJSONObject("onlyIfLimitBelow") ?: obj.optJSONObject("limitBelow")
        val limitGate = if (limitObj != null) {
            val ag = limitObj.optString("agent", newSession?.agent ?: "claude").ifEmpty { "claude" }
            val pct = limitObj.optInt("percent", limitObj.optInt("maxPercent", limitObj.optInt("threshold", 0)))
            if (pct > 0) ScheduleLimitGate(agent = ag, percent = pct.coerceIn(1, 100)) else null
        } else {
            null
        }

        val lastRunNode = obj.opt("lastRun") ?: obj.opt("lastResult")
        val lastRun: ScheduleLastRunInfo? = when (lastRunNode) {
            is JSONObject -> {
                val ranAt = lastRunNode.optString("at")
                    .ifEmpty { lastRunNode.optString("ranAt") }
                    .ifEmpty { lastRunNode.optString("ts") }
                    .ifEmpty { lastRunNode.optString("time") }
                    .ifEmpty { obj.optString("lastRunAt", "") }
                val rawStatus = lastRunNode.optString("status")
                    .ifEmpty { lastRunNode.optString("state") }
                    .ifEmpty { lastRunNode.optString("result") }
                    .ifEmpty {
                        when {
                            lastRunNode.optBoolean("skipped", false) -> "skipped"
                            lastRunNode.has("ok") -> if (lastRunNode.optBoolean("ok", true)) "ok" else "error"
                            lastRunNode.has("error") && !lastRunNode.isNull("error") -> "error"
                            else -> ""
                        }
                    }
                val summary = lastRunNode.optString("reason")
                    .ifEmpty { lastRunNode.optString("message") }
                    .ifEmpty { lastRunNode.optString("error") }
                    .ifEmpty { lastRunNode.optString("summary") }
                    .ifEmpty { obj.optString("lastReason", obj.optString("lastError", "")) }
                val runSessId = lastRunNode.optString("sessionId")
                    .ifEmpty { obj.optString("lastSessionId", sessionId) }
                if (ranAt.isNotEmpty() || rawStatus.isNotEmpty() || summary.isNotEmpty() || runSessId.isNotEmpty()) {
                    ScheduleLastRunInfo(
                        ranAt = ranAt,
                        status = rawStatus,
                        summary = summary,
                        sessionId = runSessId,
                    )
                } else {
                    null
                }
            }
            is String -> {
                val str = lastRunNode.trim()
                val ranAt = obj.optString("lastRunAt", if (str.contains("T") || str.startsWith("20")) str else "")
                val statusStr = obj.optString("lastStatus", obj.optString("lastResult", if (ranAt != str) str else "ok"))
                val summary = obj.optString("lastReason")
                    .ifEmpty { obj.optString("skipReason") }
                    .ifEmpty { obj.optString("lastError") }
                    .ifEmpty { if (ranAt != str && statusStr != str) str else "" }
                val runSessId = obj.optString("lastSessionId").ifEmpty { sessionId }
                if (str.isNotEmpty() || ranAt.isNotEmpty() || summary.isNotEmpty()) {
                    ScheduleLastRunInfo(
                        ranAt = ranAt,
                        status = statusStr,
                        summary = summary,
                        sessionId = runSessId,
                    )
                } else {
                    null
                }
            }
            else -> {
                val ranAt = obj.optString("lastRunAt", "")
                val statusStr = obj.optString("lastStatus", "")
                val summary = obj.optString("lastReason", obj.optString("skipReason", obj.optString("lastError", "")))
                val runSessId = obj.optString("lastSessionId", "")
                if (ranAt.isNotEmpty() || statusStr.isNotEmpty() || summary.isNotEmpty() || runSessId.isNotEmpty()) {
                    ScheduleLastRunInfo(
                        ranAt = ranAt,
                        status = statusStr.ifEmpty { "ok" },
                        summary = summary,
                        sessionId = runSessId.ifEmpty { sessionId },
                    )
                } else {
                    null
                }
            }
        }

        return ScheduleItem(
            id = id,
            text = text,
            enabled = enabled,
            at = at,
            cron = cron,
            sessionId = sessionId,
            newSession = newSession,
            onlyIfLimitBelow = limitGate,
            lastRun = lastRun,
            createdAt = obj.optString("createdAt", ""),
        )
    }

    fun fetchSchedules(baseUrl: String, token: String): Result<List<ScheduleItem>> {
        return requestJson(baseUrl, "/api/schedules", token).mapCatching { raw ->
            val trimmed = raw.trim()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val obj = JSONObject(trimmed)
                    obj.optJSONArray("schedules")
                        ?: obj.optJSONArray("items")
                        ?: JSONArray()
                }
                else -> JSONArray()
            }
            val list = mutableListOf<ScheduleItem>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                parseScheduleObject(item, i)?.let { list.add(it) }
            }
            list
        }
    }

    fun createSchedule(
        baseUrl: String,
        token: String,
        text: String,
        at: String? = null,
        cron: String? = null,
        enabled: Boolean = true,
        sessionId: String? = null,
        newSession: ScheduleNewSessionSpec? = null,
        onlyIfLimitBelow: ScheduleLimitGate? = null,
    ): Result<ScheduleItem> {
        val body = JSONObject()
            .put("text", text.trim())
            .put("enabled", enabled)
        if (!at.isNullOrBlank()) {
            body.put("at", at.trim())
        }
        if (!cron.isNullOrBlank()) {
            body.put("cron", cron.trim())
        }
        if (!sessionId.isNullOrBlank()) {
            body.put("sessionId", sessionId.trim())
        } else if (newSession != null) {
            val nsObj = JSONObject()
                .put("agent", newSession.agent.trim().ifEmpty { "claude" })
                .put("cwd", newSession.cwd.trim().ifEmpty { "/home/thanh" })
            if (newSession.model.isNotBlank()) {
                nsObj.put("model", newSession.model.trim())
            }
            body.put("newSession", nsObj)
        }
        if (onlyIfLimitBelow != null && onlyIfLimitBelow.percent > 0) {
            body.put(
                "onlyIfLimitBelow",
                JSONObject()
                    .put("agent", onlyIfLimitBelow.agent.trim().ifEmpty { "claude" })
                    .put("percent", onlyIfLimitBelow.percent.coerceIn(1, 100)),
            )
        }
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/schedules",
            token = token,
            method = "POST",
            bodyObj = body,
        ).mapCatching { raw ->
            val root = JSONObject(raw.ifBlank { "{}" })
            val obj = root.optJSONObject("schedule") ?: root
            parseScheduleObject(obj, 0) ?: ScheduleItem(
                id = obj.optString("id", "sched-${System.currentTimeMillis()}"),
                text = text.trim(),
                enabled = enabled,
                at = at.orEmpty(),
                cron = cron.orEmpty(),
                sessionId = sessionId.orEmpty(),
                newSession = newSession,
                onlyIfLimitBelow = onlyIfLimitBelow,
            )
        }
    }

    fun updateSchedule(
        baseUrl: String,
        token: String,
        scheduleId: String,
        text: String? = null,
        at: String? = null,
        cron: String? = null,
        enabled: Boolean? = null,
        sessionId: String? = null,
        newSession: ScheduleNewSessionSpec? = null,
        onlyIfLimitBelow: ScheduleLimitGate? = null,
        clearLimitGate: Boolean = false,
    ): Result<ScheduleItem> {
        val encId = URLEncoder.encode(scheduleId.trim(), "UTF-8")
        val body = JSONObject()
        if (text != null) body.put("text", text.trim())
        if (enabled != null) body.put("enabled", enabled)
        if (at != null) {
            if (at.isBlank()) body.put("at", JSONObject.NULL) else body.put("at", at.trim())
        }
        if (cron != null) {
            if (cron.isBlank()) body.put("cron", JSONObject.NULL) else body.put("cron", cron.trim())
        }
        if (sessionId != null) {
            if (sessionId.isBlank()) body.put("sessionId", JSONObject.NULL) else body.put("sessionId", sessionId.trim())
        }
        if (newSession != null) {
            val nsObj = JSONObject()
                .put("agent", newSession.agent.trim().ifEmpty { "claude" })
                .put("cwd", newSession.cwd.trim().ifEmpty { "/home/thanh" })
            if (newSession.model.isNotBlank()) {
                nsObj.put("model", newSession.model.trim())
            }
            body.put("newSession", nsObj)
        }
        if (clearLimitGate) {
            body.put("onlyIfLimitBelow", JSONObject.NULL)
        } else if (onlyIfLimitBelow != null && onlyIfLimitBelow.percent > 0) {
            body.put(
                "onlyIfLimitBelow",
                JSONObject()
                    .put("agent", onlyIfLimitBelow.agent.trim().ifEmpty { "claude" })
                    .put("percent", onlyIfLimitBelow.percent.coerceIn(1, 100)),
            )
        }
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/schedules/$encId",
            token = token,
            method = "PATCH",
            bodyObj = body,
        ).mapCatching { raw ->
            val root = JSONObject(raw.ifBlank { "{}" })
            val obj = root.optJSONObject("schedule") ?: root
            parseScheduleObject(obj, 0) ?: ScheduleItem(
                id = scheduleId,
                text = text.orEmpty(),
                enabled = enabled ?: true,
                at = at.orEmpty(),
                cron = cron.orEmpty(),
                sessionId = sessionId.orEmpty(),
                newSession = newSession,
                onlyIfLimitBelow = onlyIfLimitBelow,
            )
        }
    }

    fun deleteSchedule(
        baseUrl: String,
        token: String,
        scheduleId: String,
    ): Result<Unit> {
        val encId = URLEncoder.encode(scheduleId.trim(), "UTF-8")
        val r1 = requestJson(baseUrl, "/api/schedules/$encId", token, method = "DELETE")
        if (r1.isSuccess) return r1.map { }
        return requestJson(baseUrl, "/api/schedules?id=$encId", token, method = "DELETE").map { }
    }

    fun runScheduleNow(
        baseUrl: String,
        token: String,
        scheduleId: String,
    ): Result<ScheduleRunNowResult> {
        val encId = URLEncoder.encode(scheduleId.trim(), "UTF-8")
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/schedules/$encId/run",
            token = token,
            method = "POST",
            bodyObj = JSONObject(),
            readTimeoutMs = 30000,
        ).mapCatching { raw ->
            val root = JSONObject(raw.ifBlank { "{}" })
            val ok = root.optBoolean("ok", true)
            val schedObj = root.optJSONObject("schedule")
            val parsedSched = schedObj?.let { parseScheduleObject(it) }
            val sessionId = root.optString("sessionId")
                .ifEmpty { root.optJSONObject("lastRun")?.optString("sessionId").orEmpty() }
                .ifEmpty { root.optJSONObject("result")?.optString("sessionId").orEmpty() }
                .ifEmpty { parsedSched?.lastRun?.sessionId.orEmpty() }
                .ifEmpty { parsedSched?.sessionId.orEmpty() }
            val msg = root.optString("message")
                .ifEmpty { root.optString("reason") }
                .ifEmpty { root.optJSONObject("lastRun")?.optString("reason").orEmpty() }
            ScheduleRunNowResult(
                ok = ok,
                sessionId = sessionId,
                schedule = parsedSched,
                message = msg,
            )
        }
    }

    /** Gửi câu trả lời cho câu hỏi đang chờ của agent (POST /api/sessions/:id/questions/:qid). */
    fun answerQuestion(
        baseUrl: String,
        token: String,
        sessionId: String,
        questionId: String,
        answers: Map<String, Any>,
    ): Result<Unit> {
        val encSid = URLEncoder.encode(sessionId.trim(), "UTF-8")
        val encQid = URLEncoder.encode(questionId.trim(), "UTF-8")
        val answersObj = JSONObject()
        for ((k, v) in answers) {
            when (v) {
                is List<*> -> {
                    val arr = JSONArray()
                    for (elem in v) {
                        if (elem != null) arr.put(elem.toString())
                    }
                    answersObj.put(k, arr)
                }
                else -> answersObj.put(k, v.toString())
            }
        }
        val body = JSONObject().put("answers", answersObj)
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$encSid/questions/$encQid",
            token = token,
            method = "POST",
            bodyObj = body,
        ).map { }
    }

    /** Gửi quyết định duyệt hoặc yêu cầu sửa kế hoạch (POST /api/sessions/:id/plans/:pid). */
    fun decidePlan(
        baseUrl: String,
        token: String,
        sessionId: String,
        planId: String,
        decision: String,
        mode: String? = null,
        feedback: String? = null,
    ): Result<String?> {
        val encSid = URLEncoder.encode(sessionId.trim(), "UTF-8")
        val encPid = URLEncoder.encode(planId.trim(), "UTF-8")
        val body = JSONObject().put("decision", decision)
        if (!mode.isNullOrBlank()) {
            body.put("mode", mode.trim())
        }
        if (!feedback.isNullOrBlank()) {
            body.put("feedback", feedback)
        }
        return requestJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$encSid/plans/$encPid",
            token = token,
            method = "POST",
            bodyObj = body,
        ).mapCatching { raw ->
            val root = JSONObject(raw.ifBlank { "{}" })
            root.optString("mode", "").trim().takeIf { it.isNotEmpty() }
        }
    }
}

/**
 * Kết nối SSE toàn cục tới GET /api/events?since=<seq> (SPEC_V4 Mục 4).
 * Nhận các sự kiện: session_state, approval, turn_done, error trên tất cả các phiên;
 * tự động nối lại với since=<lastSeq>.
 */
class GlobalEventsSseStream(
    private val baseUrl: String,
    private val token: String,
    initialSinceSeq: Int = 0,
    private val onConnectionState: (connected: Boolean) -> Unit = {},
    private val onEvent: (JSONObject) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var cancelled = false
    @Volatile
    private var activeConnection: HttpURLConnection? = null
    @Volatile
    private var lastSeq: Int = initialSinceSeq
    @Volatile
    private var replayUntilMs: Long = 0L
    private var workerThread: Thread? = null

    fun currentSeq(): Int = lastSeq

    fun start() {
        if (workerThread != null) return
        workerThread = Thread({ runLoop() }, "TurboAndroid-GlobalEventsSSE").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        cancelled = true
        try {
            activeConnection?.disconnect()
        } catch (_: Exception) {
        }
        workerThread?.interrupt()
        workerThread = null
    }

    private fun runLoop() {
        var attempt = 0
        while (!cancelled) {
            var conn: HttpURLConnection? = null
            try {
                val cleanBase = baseUrl.trim().trimEnd('/')
                val sinceQuery = if (lastSeq > 0) "?since=$lastSeq" else ""
                val url = URL("$cleanBase/api/events$sinceQuery")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 50000
                    setRequestProperty("Accept", "text/event-stream")
                    setRequestProperty("Cache-Control", "no-cache")
                    if (lastSeq > 0) {
                        setRequestProperty("Last-Event-ID", lastSeq.toString())
                    }
                    if (token.isNotBlank()) {
                        setRequestProperty("Authorization", "Bearer ${token.trim()}")
                    }
                }
                activeConnection = conn
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("Global SSE HTTP $code")
                }

                attempt = 0
                // Nối khi chưa có mốc seq thì daemon xả lại toàn bộ sự kiện còn trong bộ đệm.
                // Đánh dấu loạt đó là "phát lại" để nơi nhận không báo lại chuyện cũ.
                replayUntilMs = if (lastSeq <= 0) System.nanoTime() / 1_000_000L + REPLAY_WINDOW_MS else 0L
                mainHandler.post {
                    if (!cancelled) onConnectionState(true)
                }

                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    var currentEventName = ""
                    val dataLines = mutableListOf<String>()
                    while (!cancelled) {
                        val line = reader.readLine() ?: break
                        when {
                            line.startsWith(":") -> {
                                // Heartbeat
                            }
                            line.startsWith("event:") -> {
                                currentEventName = line.removePrefix("event:").trim()
                            }
                            line.startsWith("id:") -> {
                                val idSeq = line.removePrefix("id:").trim().toIntOrNull()
                                if (idSeq != null && idSeq > lastSeq) {
                                    lastSeq = idSeq
                                }
                            }
                            line.startsWith("data:") -> {
                                dataLines.add(line.removePrefix("data:").trimStart())
                            }
                            line.isEmpty() -> {
                                if (dataLines.isNotEmpty()) {
                                    val payload = dataLines.joinToString("\n").trim()
                                    val ev = currentEventName
                                    dataLines.clear()
                                    currentEventName = ""
                                    handleGlobalEventPayload(ev, payload)
                                }
                            }
                        }
                    }
                    if (!cancelled && dataLines.isNotEmpty()) {
                        val payload = dataLines.joinToString("\n").trim()
                        val ev = currentEventName
                        dataLines.clear()
                        handleGlobalEventPayload(ev, payload)
                    }
                }
            } catch (_: Exception) {
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Exception) {
                }
                activeConnection = null
            }

            if (cancelled) break
            attempt++
            mainHandler.post {
                if (!cancelled) onConnectionState(false)
            }
            val backoffMs = (1500L * attempt.coerceAtMost(5))
            try {
                Thread.sleep(backoffMs)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun handleGlobalEventPayload(eventName: String, payload: String) {
        if (payload.isEmpty() || !payload.startsWith("{")) return
        try {
            val json = JSONObject(payload)
            if (!json.has("type") && eventName.isNotEmpty()) {
                json.put("type", eventName)
            }
            val seq = json.optInt("seq", -1)
            if (seq > lastSeq) {
                lastSeq = seq
            }
            if (replayUntilMs > 0L) {
                if (System.nanoTime() / 1_000_000L < replayUntilMs) {
                    json.put(REPLAYED_KEY, true)
                } else {
                    replayUntilMs = 0L
                }
            }
            mainHandler.post {
                if (!cancelled) {
                    onEvent(json)
                }
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        /** Cờ gắn vào sự kiện cũ được daemon phát lại ngay sau khi nối lần đầu. */
        const val REPLAYED_KEY = "_replayed"
        private const val REPLAY_WINDOW_MS = 2000L
    }
}

/**
 * Kết nối SSE tới GET /api/sessions/:id/events?after=<seq> trên luồng riêng.
 * Khi rớt mạng hoặc đóng luồng bất ngờ, tự động báo trạng thái "đang nối lại"
 * và kết nối lại với after=<lastSeq>.
 */
class SseSessionStream(
    private val baseUrl: String,
    private val token: String,
    private val sessionId: String,
    initialAfterSeq: Int = 0,
    private val onConnectionState: (connected: Boolean, reconnecting: Boolean) -> Unit,
    private val onEvent: (JSONObject) -> Unit,
    /**
     * Có thì sự kiện được giao theo lô (đúng thứ tự) thay cho onEvent từng cái: phiên dài phát lại
     * hàng nghìn sự kiện, bên nhận áp cả lô vào trạng thái một lần thay vì N lần ghi state, mỗi lần O(n).
     * Khi stream trực tiếp, lô thường chỉ có 1 sự kiện.
     */
    private val onEvents: ((List<JSONObject>) -> Unit)? = null,
) {
    companion object {
        /** Khoá chứa input công cụ đã định dạng sẵn trên luồng SSE (tránh toString(2) trên luồng chính). */
        const val PREFORMATTED_INPUT_KEY = "_inputFormatted"
        /**
         * Sự kiện giả đặt vào cuối hàng đợi khi đã nhận hết phần phát lại (luồng SSE chờ dữ liệu mới).
         * Bên nhận lô dùng nó để biết lúc nạp lịch sử xong; không phải sự kiện của daemon.
         */
        const val CAUGHT_UP_TYPE = "__turbo_caught_up"
        // Ngân sách mỗi lô trên luồng chính; cỡ lô tự điều chỉnh theo thời gian đo được.
        private const val BATCH_BUDGET_MS = 40L
        private const val MIN_BATCH = 32
        private const val MAX_BATCH = 5000
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var cancelled = false
    @Volatile
    private var activeConnection: HttpURLConnection? = null
    @Volatile
    private var lastSeq: Int = initialAfterSeq
    // Chỉ đọc/ghi trên luồng chính (trong drainRunnable).
    private var batchLimit = 256
    private var workerThread: Thread? = null

    fun start() {
        if (workerThread != null) return
        workerThread = Thread({ runLoop() }, "TurboAndroid-SSE-$sessionId").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        cancelled = true
        try {
            activeConnection?.disconnect()
        } catch (_: Exception) {
        }
        workerThread?.interrupt()
        workerThread = null
    }

    private fun runLoop() {
        var attempt = 0
        while (!cancelled) {
            var conn: HttpURLConnection? = null
            try {
                val cleanBase = baseUrl.trim().trimEnd('/')
                val encId = URLEncoder.encode(sessionId, "UTF-8")
                val url = URL("$cleanBase/api/sessions/$encId/events?after=$lastSeq")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    // Heartbeat từ daemon gửi mỗi 15 giây; timeout 45 giây để phát hiện đứt kết nối ngầm.
                    readTimeout = 45000
                    setRequestProperty("Accept", "text/event-stream")
                    setRequestProperty("Cache-Control", "no-cache")
                    if (token.isNotBlank()) {
                        setRequestProperty("Authorization", "Bearer ${token.trim()}")
                    }
                }
                activeConnection = conn
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("SSE HTTP $code")
                }

                attempt = 0
                postState(connected = true, reconnecting = false)
                startCaughtUpWatchdog()

                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    val dataLines = mutableListOf<String>()
                    while (!cancelled) {
                        readStartedAt = android.os.SystemClock.uptimeMillis()
                        inRead = true
                        val line = try {
                            reader.readLine()
                        } finally {
                            inRead = false
                        }
                        line ?: break
                        when {
                            line.startsWith(":") -> {
                                // Heartbeat comment every 15s
                            }
                            line.startsWith("data:") -> {
                                dataLines.add(line.removePrefix("data:").trimStart())
                            }
                            line.isEmpty() -> {
                                if (dataLines.isNotEmpty()) {
                                    val payload = dataLines.joinToString("\n").trim()
                                    dataLines.clear()
                                    handlePayload(payload)
                                }
                            }
                        }
                    }
                    if (!cancelled && dataLines.isNotEmpty()) {
                        val payload = dataLines.joinToString("\n").trim()
                        dataLines.clear()
                        handlePayload(payload)
                    }
                }
            } catch (_: Exception) {
                // Sẽ tự động nối lại bên dưới nếu chưa bị huỷ
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Exception) {
                }
                activeConnection = null
            }

            if (cancelled) break
            attempt++
            postState(connected = false, reconnecting = true)
            val backoffMs = (1200L * attempt.coerceAtMost(4))
            try {
                Thread.sleep(backoffMs)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    // Phát hiện "đã nhận hết phần phát lại" (daemon không gửi mốc riêng), một trong hai:
    // - gặp sự kiện có ts trong 20 giây gần đây: đã tới phần đang diễn ra;
    // - luồng SSE phải chờ dữ liệu quá 1 giây (1,5 giây nếu phiên trống).
    // Đo trên luồng SSE nên không bị ảnh hưởng khi luồng chính bận.
    @Volatile private var inRead = false
    @Volatile private var readStartedAt = 0L
    @Volatile private var receivedSinceConnect = 0
    @Volatile private var caughtUpSent = false

    private fun startCaughtUpWatchdog() {
        receivedSinceConnect = 0
        caughtUpSent = false
        Thread({
            val startedAt = android.os.SystemClock.uptimeMillis()
            while (!cancelled && !caughtUpSent) {
                try {
                    Thread.sleep(50)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                val now = android.os.SystemClock.uptimeMillis()
                // Ngưỡng lặng 1 giây: máy bận đôi khi làm luồng dữ liệu ngắt vài trăm ms giữa phần phát lại.
                val idle = inRead && now - readStartedAt > (if (receivedSinceConnect > 0) 1000L else 1500L)
                if (idle || now - startedAt > 30_000L) {
                    caughtUpSent = true
                    enqueueEvent(JSONObject().put("type", CAUGHT_UP_TYPE))
                }
            }
        }, "TurboAndroid-SSE-caughtup").apply {
            isDaemon = true
            start()
        }
    }

    private fun isRecentEvent(json: JSONObject): Boolean {
        val ts = json.optString("ts", "")
        if (ts.isBlank()) return false
        return try {
            System.currentTimeMillis() - java.time.Instant.parse(ts).toEpochMilli() < 20_000L
        } catch (_: Exception) {
            false
        }
    }

    private fun enqueueEvent(json: JSONObject) {
        pendingEvents.add(json)
        // Gom sự kiện: chỉ một lệnh post cho cả loạt. Trước đây mỗi sự kiện một post, phiên dài phát lại
        // hàng nghìn sự kiện khiến luồng SSE giữ khoá MessageQueue và giao diện đứng ~5 giây.
        if (drainScheduled.compareAndSet(false, true)) {
            mainHandler.post(drainRunnable)
        }
    }

    private fun handlePayload(payload: String) {
        if (payload.isEmpty() || !payload.startsWith("{")) return
        try {
            val json = JSONObject(payload)
            val seq = json.optInt("seq", -1)
            if (seq > lastSeq) {
                lastSeq = seq
            }
            // Định dạng input công cụ ngay trên luồng SSE (input lớn như Write tốn vài ms mỗi lần).
            if (json.optString("type") == "tool_use") {
                try {
                    json.put(PREFORMATTED_INPUT_KEY, DaemonApi.formatJsonInput(json.opt("input")))
                } catch (_: Exception) {
                }
            }
            receivedSinceConnect++
            enqueueEvent(json)
            if (!caughtUpSent && isRecentEvent(json)) {
                caughtUpSent = true
                enqueueEvent(JSONObject().put("type", CAUGHT_UP_TYPE))
            }
        } catch (_: Exception) {
        }
    }

    private val pendingEvents = java.util.concurrent.ConcurrentLinkedQueue<JSONObject>()
    private val drainScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    private val drainRunnable = object : Runnable {
        override fun run() {
            val batchHandler = onEvents
            if (batchHandler != null) {
                // Giao một lô (tối đa batchLimit sự kiện) rồi nhường luồng chính để vẽ khung hình.
                // Mỗi lô chỉ ghi timeline một lần nên chỉ kéo theo một lần recompose.
                val batch = ArrayList<JSONObject>(minOf(batchLimit, 256))
                while (!cancelled && batch.size < batchLimit) {
                    batch.add(pendingEvents.poll() ?: break)
                }
                if (!cancelled && batch.isNotEmpty()) {
                    val t0 = android.os.SystemClock.uptimeMillis()
                    batchHandler(batch)
                    val took = android.os.SystemClock.uptimeMillis() - t0
                    // Điều chỉnh cỡ lô để mỗi lô tốn khoảng BATCH_BUDGET_MS.
                    val next = if (took <= 0L) {
                        batchLimit * 2
                    } else {
                        (batch.size * BATCH_BUDGET_MS / took).toInt()
                    }
                    batchLimit = next.coerceIn(MIN_BATCH, MAX_BATCH)
                }
            } else {
                // Xử lý theo lát ~8ms rồi nhường luồng chính để chạm và vẽ khung hình vẫn được phục vụ.
                val deadline = android.os.SystemClock.uptimeMillis() + 8
                while (!cancelled) {
                    val next = pendingEvents.poll() ?: break
                    if (next.optString("type") == CAUGHT_UP_TYPE) continue
                    onEvent(next)
                    if (android.os.SystemClock.uptimeMillis() >= deadline) break
                }
            }
            if (cancelled) {
                pendingEvents.clear()
                drainScheduled.set(false)
                return
            }
            if (pendingEvents.isNotEmpty()) {
                mainHandler.post(this)
            } else {
                drainScheduled.set(false)
                // Sự kiện đến đúng lúc vừa hạ cờ: tự lên lịch lại để không bỏ sót.
                if (pendingEvents.isNotEmpty() && drainScheduled.compareAndSet(false, true)) {
                    mainHandler.post(this)
                }
            }
        }
    }

    private fun postState(connected: Boolean, reconnecting: Boolean) {
        mainHandler.post {
            if (!cancelled) {
                onConnectionState(connected, reconnecting)
            }
        }
    }
}

/**
 * Kết nối SSE tới GET /api/terminals/:id/stream?since=<seq>
 * Nhận các khối dữ liệu base64 (hoặc utf8) kèm seq và tự động nối lại từ since=<lastSeq>.
 */
class TerminalSseStream(
    private val baseUrl: String,
    private val token: String,
    private val terminalId: String,
    initialSinceSeq: Int = 0,
    private val onConnectionState: (connected: Boolean) -> Unit = {},
    private val onOutput: (textChunk: String, seq: Int) -> Unit = { _, _ -> },
    private val onOutputBase64: ((base64Chunk: String, seq: Int) -> Unit)? = null,
    private val onExited: (exitCode: Int?) -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var cancelled = false
    @Volatile
    private var activeConnection: HttpURLConnection? = null
    @Volatile
    private var lastSeq: Int = initialSinceSeq
    private var workerThread: Thread? = null

    fun currentSeq(): Int = lastSeq

    fun start() {
        if (workerThread != null) return
        workerThread = Thread({ runLoop() }, "TurboAndroid-TermSSE-$terminalId").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        cancelled = true
        try {
            activeConnection?.disconnect()
        } catch (_: Exception) {
        }
        workerThread?.interrupt()
        workerThread = null
    }

    private fun runLoop() {
        var attempt = 0
        while (!cancelled) {
            var conn: HttpURLConnection? = null
            try {
                val cleanBase = baseUrl.trim().trimEnd('/')
                val encId = URLEncoder.encode(terminalId, "UTF-8")
                val url = URL("$cleanBase/api/terminals/$encId/stream?since=$lastSeq")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 60000
                    setRequestProperty("Accept", "text/event-stream")
                    setRequestProperty("Cache-Control", "no-cache")
                    if (token.isNotBlank()) {
                        setRequestProperty("Authorization", "Bearer ${token.trim()}")
                    }
                }
                activeConnection = conn
                val code = conn.responseCode
                if (code == 404 || code == 410) {
                    cancelled = true
                    mainHandler.post { onExited(null) }
                    break
                }
                if (code !in 200..299) {
                    throw IllegalStateException("Terminal SSE HTTP $code")
                }

                attempt = 0
                mainHandler.post {
                    if (!cancelled) onConnectionState(true)
                }

                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    var currentEventName = ""
                    val dataLines = mutableListOf<String>()
                    while (!cancelled) {
                        val line = reader.readLine() ?: break
                        when {
                            line.startsWith(":") -> {
                                // Heartbeat comment
                            }
                            line.startsWith("event:") -> {
                                currentEventName = line.removePrefix("event:").trim()
                            }
                            line.startsWith("id:") -> {
                                val idSeq = line.removePrefix("id:").trim().toIntOrNull()
                                if (idSeq != null && idSeq > lastSeq) {
                                    lastSeq = idSeq
                                }
                            }
                            line.startsWith("data:") -> {
                                dataLines.add(line.removePrefix("data:").trimStart())
                            }
                            line.isEmpty() -> {
                                if (dataLines.isNotEmpty()) {
                                    val payload = dataLines.joinToString("\n").trim()
                                    val ev = currentEventName
                                    dataLines.clear()
                                    currentEventName = ""
                                    handleTerminalPayload(ev, payload)
                                }
                            }
                        }
                    }
                    if (!cancelled && dataLines.isNotEmpty()) {
                        val payload = dataLines.joinToString("\n").trim()
                        val ev = currentEventName
                        dataLines.clear()
                        handleTerminalPayload(ev, payload)
                    }
                }
            } catch (_: Exception) {
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Exception) {
                }
                activeConnection = null
            }

            if (cancelled) break
            attempt++
            mainHandler.post {
                if (!cancelled) onConnectionState(false)
            }
            val backoffMs = (1000L * attempt.coerceAtMost(4))
            try {
                Thread.sleep(backoffMs)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun extractChunkBytes(rawStr: String, encodingHint: String): ByteArray {
        if (rawStr.isEmpty()) return ByteArray(0)
        if (encodingHint == "utf8" || encodingHint == "utf-8" || encodingHint == "raw" || encodingHint == "text") {
            return rawStr.toByteArray(Charsets.UTF_8)
        }
        return try {
            Base64.decode(rawStr, Base64.DEFAULT)
        } catch (_: Exception) {
            rawStr.toByteArray(Charsets.UTF_8)
        }
    }

    private fun handleTerminalPayload(eventName: String, payload: String) {
        if (payload.isEmpty()) return
        if (payload.startsWith("{")) {
            try {
                val json = JSONObject(payload)
                val seq = json.optInt("seq", -1)
                if (seq > lastSeq) {
                    lastSeq = seq
                }
                val type = json.optString("type", eventName).lowercase()
                val enc = json.optString("encoding", "base64").lowercase()

                val chunkBytes = when {
                    json.has("b64") && !json.isNull("b64") ->
                        extractChunkBytes(json.optString("b64", ""), "base64")
                    json.has("data") && !json.isNull("data") ->
                        extractChunkBytes(json.optString("data", ""), enc)
                    json.has("chunk") && !json.isNull("chunk") ->
                        extractChunkBytes(json.optString("chunk", ""), enc)
                    json.has("text") && !json.isNull("text") ->
                        json.optString("text", "").toByteArray(Charsets.UTF_8)
                    json.has("output") && !json.isNull("output") ->
                        extractChunkBytes(json.optString("output", ""), enc)
                    else -> ByteArray(0)
                }

                if (chunkBytes.isNotEmpty()) {
                    val deliveredSeq = if (seq > 0) seq else lastSeq
                    val b64Chunk = Base64.encodeToString(chunkBytes, Base64.NO_WRAP)
                    val chunkText = String(chunkBytes, Charsets.UTF_8)
                    mainHandler.post {
                        if (!cancelled) {
                            onOutputBase64?.invoke(b64Chunk, deliveredSeq)
                            onOutput(chunkText, deliveredSeq)
                        }
                    }
                }

                val isExit = type == "exit" || type == "close" || type == "closed" ||
                    json.optBoolean("exited", false) || json.optBoolean("closed", false) ||
                    json.has("exitCode")
                if (isExit) {
                    val code = if (json.has("exitCode") && !json.isNull("exitCode")) json.optInt("exitCode", 0) else null
                    cancelled = true
                    mainHandler.post {
                        onExited(code)
                    }
                }
                return
            } catch (_: Exception) {
            }
        }

        // Trường hợp server trả về chuỗi base64 trực tiếp trong data:
        val rawBytes = extractChunkBytes(payload, "base64")
        if (rawBytes.isNotEmpty()) {
            val b64Chunk = Base64.encodeToString(rawBytes, Base64.NO_WRAP)
            val decoded = String(rawBytes, Charsets.UTF_8)
            val deliveredSeq = lastSeq
            mainHandler.post {
                if (!cancelled) {
                    onOutputBase64?.invoke(b64Chunk, deliveredSeq)
                    onOutput(decoded, deliveredSeq)
                }
            }
        }
    }
}
