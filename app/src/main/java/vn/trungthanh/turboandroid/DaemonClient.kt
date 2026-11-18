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
    const val DEFAULT_URL = "http://127.0.0.1:8765"
    const val DEFAULT_AGENT = "claude"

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
        AgentInfo("opencode", "OpenCode", available = true, loggedIn = false, version = "1.19.6"),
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
        readTimeoutMs: Int = 10000,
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

    private fun readBody(conn: HttpURLConnection): String {
        val stream = try {
            if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        } catch (_: Exception) {
            conn.errorStream
        } ?: return ""
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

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
            val version = obj.optString("version", "0.1.0")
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
                    val available = a.optBoolean("available", false)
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

    fun fetchSessions(baseUrl: String, token: String): Result<List<SessionSummary>> {
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(baseUrl, "/api/sessions", token)
            val code = conn.responseCode
            val raw = readBody(conn)
            if (code !in 200..299) {
                return Result.failure(IllegalStateException("HTTP $code: $raw"))
            }
            val arr = when {
                raw.trimStart().startsWith("[") -> JSONArray(raw)
                raw.trimStart().startsWith("{") -> JSONObject(raw).optJSONArray("sessions") ?: JSONArray()
                else -> JSONArray()
            }
            val list = mutableListOf<SessionSummary>()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val id = s.optString("id")
                if (id.isEmpty()) continue
                list.add(
                    SessionSummary(
                        id = id,
                        agent = s.optString("agent", "claude"),
                        title = s.optString("title", "").ifEmpty { "Phiên ${id.take(6)}" },
                        cwd = s.optString("cwd", "/home/thanh"),
                        state = s.optString("state", "idle"),
                        createdAt = s.optString("createdAt", ""),
                    ),
                )
            }
            Result.success(list)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun createSession(
        baseUrl: String,
        token: String,
        agent: String = "claude",
        cwd: String = "/home/thanh",
    ): Result<String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(baseUrl, "/api/sessions", token, method = "POST")
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body = JSONObject().put("agent", agent).put("cwd", cwd).toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val raw = readBody(conn)
            if (code !in 200..299) {
                return Result.failure(IllegalStateException(extractErrorMessage(code, raw)))
            }
            val obj = JSONObject(raw)
            val id = obj.optString("id").ifEmpty { obj.optJSONObject("session")?.optString("id").orEmpty() }
            if (id.isEmpty()) {
                Result.failure(IllegalStateException("Daemon không trả về session id"))
            } else {
                Result.success(id)
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun sendMessage(baseUrl: String, token: String, sessionId: String, text: String): Result<Unit> {
        var conn: HttpURLConnection? = null
        return try {
            val encId = URLEncoder.encode(sessionId, "UTF-8")
            conn = openConnection(baseUrl, "/api/sessions/$encId/messages", token, method = "POST")
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body = JSONObject().put("text", text).toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val raw = readBody(conn)
            if (code !in 200..299) {
                Result.failure(IllegalStateException(extractErrorMessage(code, raw)))
            } else {
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun stopSession(baseUrl: String, token: String, sessionId: String): Result<Unit> {
        var conn: HttpURLConnection? = null
        return try {
            val encId = URLEncoder.encode(sessionId, "UTF-8")
            conn = openConnection(baseUrl, "/api/sessions/$encId/stop", token, method = "POST")
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val raw = readBody(conn)
            if (code !in 200..299) {
                Result.failure(IllegalStateException("HTTP $code: $raw"))
            } else {
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun fetchApprovals(baseUrl: String, token: String): Result<List<ApprovalItem>> {
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(baseUrl, "/api/approvals", token)
            val code = conn.responseCode
            val raw = readBody(conn)
            if (code !in 200..299) {
                return Result.failure(IllegalStateException("HTTP $code: $raw"))
            }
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
            Result.success(list)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun resolveApproval(
        baseUrl: String,
        token: String,
        approvalId: String,
        decision: String,
    ): Result<Unit> {
        var conn: HttpURLConnection? = null
        return try {
            val encId = URLEncoder.encode(approvalId, "UTF-8")
            conn = openConnection(baseUrl, "/api/approvals/$encId", token, method = "POST")
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body = JSONObject().put("decision", decision).toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val raw = readBody(conn)
            if (code !in 200..299) {
                Result.failure(IllegalStateException("HTTP $code: $raw"))
            } else {
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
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
