package vn.trungthanh.turboandroid

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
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

data class AgentDetail(
    val id: String,
    val name: String,
    val installed: Boolean,
    val version: String,
    val loggedIn: Boolean,
    val authKind: String, // "subscription" | "free" | "none"
    val models: List<String>,
    val defaultModel: String,
) {
    fun toAgentInfo(): AgentInfo = AgentInfo(
        id = id,
        name = name,
        available = installed,
        loggedIn = loggedIn || authKind == "free",
        version = version,
    )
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

data class DaemonSettings(
    val approvalLevel: String = "easy", // "easy" | "strict"
    val browserEnabled: Boolean = false,
    val defaultAgent: String = "claude",
    val defaultCwd: String = "/home/thanh",
    val notifyOnDone: Boolean = true,
)

data class ApprovalItem(
    val approvalId: String,
    val tool: String,
    val inputFormatted: String,
    val summary: String,
    val risk: String,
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

    data class TurnResult(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val costUsd: Double,
        val durationMs: Long,
        val numTurns: Int,
        val inputTokens: Int,
        val outputTokens: Int,
    ) : TimelineItem()

    data class ErrorNotice(
        override val id: String,
        override val seq: Int,
        override val ts: String,
        val message: String,
    ) : TimelineItem()
}

object DaemonConfig {
    private const val PREFS_NAME = "turbo_android_prefs"
    private const val KEY_URL = "daemon_url"
    private const val KEY_TOKEN = "daemon_token"
    private const val KEY_TOKEN_FILE_MTIME = "token_file_mtime"
    private const val KEY_SELECTED_AGENT = "selected_agent"
    private const val KEY_SELECTED_PROJECT = "selected_project_path"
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
        return if (saved in setOf("claude", "codex", "gemini", "opencode")) saved else DEFAULT_AGENT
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
        AgentInfo("gemini", "Gemini CLI", available = true, loggedIn = false, version = "0.68.0"),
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
            models = listOf("claude-opus-4-6", "claude-sonnet-4-6", "claude-haiku-4-5"),
            defaultModel = "claude-sonnet-4-6",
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
        ),
        AgentDetail(
            id = "gemini",
            name = "Gemini CLI",
            installed = true,
            version = "0.68.0",
            loggedIn = false,
            authKind = "none",
            models = listOf("gemini-2.5-pro", "gemini-2.5-flash"),
            defaultModel = "gemini-2.5-pro",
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
        ),
    )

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
                            "gemini" -> "Gemini CLI"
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
    ): Result<String> {
        val body = JSONObject()
            .put("agent", agent)
            .put("cwd", cwd)
        if (model.isNotBlank()) {
            body.put("model", model.trim())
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
    ): Result<Unit> {
        val encId = URLEncoder.encode(sessionId, "UTF-8")
        val body = JSONObject()
        if (title != null) body.put("title", title)
        if (pinned != null) body.put("pinned", pinned)
        return requestJson(baseUrl, "/api/sessions/$encId", token, method = "PATCH", bodyObj = body).map { }
    }

    fun deleteSession(baseUrl: String, token: String, sessionId: String): Result<Unit> {
        val encId = URLEncoder.encode(sessionId, "UTF-8")
        return requestJson(baseUrl, "/api/sessions/$encId", token, method = "DELETE").map { }
    }

    fun sendMessage(baseUrl: String, token: String, sessionId: String, text: String): Result<Unit> {
        val encId = URLEncoder.encode(sessionId, "UTF-8")
        val body = JSONObject().put("text", text)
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
                val models = mutableListOf<String>()
                val mArr = a.optJSONArray("models")
                if (mArr != null) {
                    for (j in 0 until mArr.length()) {
                        val mItem = mArr.opt(j)
                        when (mItem) {
                            is JSONObject -> {
                                val mId = mItem.optString("id").ifEmpty { mItem.optString("name") }
                                if (mId.isNotEmpty()) models.add(mId)
                            }
                            is String -> if (mItem.isNotBlank()) models.add(mItem.trim())
                        }
                    }
                }
                val defaultModel = a.optString("defaultModel", "").ifEmpty { models.firstOrNull().orEmpty() }
                list.add(
                    AgentDetail(
                        id = id,
                        name = name,
                        installed = installed,
                        version = version,
                        loggedIn = loggedIn,
                        authKind = authKind,
                        models = models,
                        defaultModel = defaultModel,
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

    fun updateAgentDefaultModel(baseUrl: String, token: String, agentId: String, defaultModel: String): Result<Unit> {
        val enc = URLEncoder.encode(agentId, "UTF-8")
        val body = JSONObject().put("defaultModel", defaultModel.trim())
        return requestJson(baseUrl, "/api/agents/$enc", token, method = "PATCH", bodyObj = body).map { }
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
                agents.addAll(listOf("claude", "codex", "gemini", "opencode"))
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
                        agents = listOf("claude", "codex", "gemini", "opencode"),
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

    fun fetchSettings(baseUrl: String, token: String): Result<DaemonSettings> {
        return requestJson(baseUrl, "/api/settings", token).mapCatching { raw ->
            val obj = JSONObject(raw)
            DaemonSettings(
                approvalLevel = obj.optString("approvalLevel", "easy").ifEmpty { "easy" },
                browserEnabled = obj.optBoolean("browserEnabled", false),
                defaultAgent = obj.optString("defaultAgent", "claude").ifEmpty { "claude" },
                defaultCwd = obj.optString("defaultCwd", "/home/thanh").ifEmpty { "/home/thanh" },
                notifyOnDone = obj.optBoolean("notifyOnDone", true),
            )
        }
    }

    fun updateSettings(
        baseUrl: String,
        token: String,
        approvalLevel: String? = null,
        browserEnabled: Boolean? = null,
        defaultAgent: String? = null,
        defaultCwd: String? = null,
        notifyOnDone: Boolean? = null,
    ): Result<DaemonSettings> {
        val body = JSONObject()
        if (approvalLevel != null) body.put("approvalLevel", approvalLevel)
        if (browserEnabled != null) body.put("browserEnabled", browserEnabled)
        if (defaultAgent != null) body.put("defaultAgent", defaultAgent)
        if (defaultCwd != null) body.put("defaultCwd", defaultCwd)
        if (notifyOnDone != null) body.put("notifyOnDone", notifyOnDone)
        return requestJson(baseUrl, "/api/settings", token, method = "PATCH", bodyObj = body).mapCatching { raw ->
            val obj = JSONObject(raw.ifBlank { "{}" })
            DaemonSettings(
                approvalLevel = obj.optString("approvalLevel", approvalLevel ?: "easy"),
                browserEnabled = obj.optBoolean("browserEnabled", browserEnabled ?: false),
                defaultAgent = obj.optString("defaultAgent", defaultAgent ?: "claude"),
                defaultCwd = obj.optString("defaultCwd", defaultCwd ?: "/home/thanh"),
                notifyOnDone = obj.optBoolean("notifyOnDone", notifyOnDone ?: true),
            )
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
                list.add(ApprovalItem(id, tool, formatted, summary, risk))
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
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var cancelled = false
    @Volatile
    private var activeConnection: HttpURLConnection? = null
    @Volatile
    private var lastSeq: Int = initialAfterSeq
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

                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    val dataLines = mutableListOf<String>()
                    while (!cancelled) {
                        val line = reader.readLine() ?: break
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

    private fun handlePayload(payload: String) {
        if (payload.isEmpty() || !payload.startsWith("{")) return
        try {
            val json = JSONObject(payload)
            val seq = json.optInt("seq", -1)
            if (seq > lastSeq) {
                lastSeq = seq
            }
            mainHandler.post {
                if (!cancelled) {
                    onEvent(json)
                }
            }
        } catch (_: Exception) {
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
