package com.example.companion2

import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

// Shared usage accounting: lifetime counters (legacy fields) + today's total
// against the configured daily budget. Used by Realtime and Responses paths.
object UsageTracker {
    fun add(settings: Settings, inputTokens: Long, outputTokens: Long) {
        settings.openaiTokensIn = ((settings.openaiTokensIn.toLongOrNull() ?: 0) + inputTokens).toString()
        settings.openaiTokensOut = ((settings.openaiTokensOut.toLongOrNull() ?: 0) + outputTokens).toString()
        val today = java.time.LocalDate.now().toString()
        if (settings.tokensTodayDate != today) {
            settings.tokensTodayDate = today
            settings.tokensToday = "0"
        }
        settings.tokensToday = ((settings.tokensToday.toLongOrNull() ?: 0) + inputTokens + outputTokens).toString()
    }

    fun overBudget(settings: Settings): Boolean {
        val budget = settings.dailyTokenBudget.toLongOrNull() ?: 0
        if (budget <= 0) return false
        if (settings.tokensTodayDate != java.time.LocalDate.now().toString()) return false
        return (settings.tokensToday.toLongOrNull() ?: 0) >= budget
    }

    fun todayText(settings: Settings): String {
        val today = if (settings.tokensTodayDate == java.time.LocalDate.now().toString())
            settings.tokensToday else "0"
        val budget = settings.dailyTokenBudget.toLongOrNull() ?: 0
        return "Tokens today: $today" + (if (budget > 0) " of $budget daily budget" else " (no daily budget set)") +
            ". Lifetime: ${settings.openaiTokensIn} in / ${settings.openaiTokensOut} out."
    }
}

// Lightweight persistent agent runtime (B1 foundation): tasks are JSON files
// under workspace/tasks/, executed on a background pool via the Responses API
// so the voice conversation continues uninterrupted. State survives restart:
// RUNNING tasks found at boot are reset to PENDING and resumed. Execution is
// bounded (max steps / wall-clock) with cooperative cancellation.
class AgentCore(private val workspace: Workspace, private val settings: Settings) {
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "agent-worker") }
    private val cancelled = ConcurrentHashMap<String, AtomicBoolean>()
    private val listeners = mutableListOf<(JSONObject) -> Unit>()

    @Volatile var onTaskEvent: ((JSONObject) -> Unit)? = null
    @Volatile var learning: LearningManager? = null

    fun init() {
        workspace.ensure()
        // Resume: anything left RUNNING by a crash/restart goes back to PENDING.
        taskFiles().forEach { f ->
            try {
                val o = JSONObject(f.readText())
                if (o.optString("state") == "RUNNING") {
                    o.put("state", "PENDING").put("note", "resumed after restart")
                    f.writeText(o.toString(2))
                }
            } catch (e: Exception) { Log.w("Orbit", "task resume skip ${f.name}", e) }
        }
        taskFiles().forEach { f ->
            try {
                val o = JSONObject(f.readText())
                if (o.optString("state") == "PENDING") submitStored(o)
            } catch (e: Exception) { /* skip bad file */ }
        }
    }

    private fun tasksDir(): File = File(workspace.dir, "tasks").apply { mkdirs() }
    private fun taskFiles(): List<File> = tasksDir().listFiles { f -> f.extension == "json" }?.toList() ?: emptyList()
    private fun taskFile(id: String): File = File(tasksDir(), "$id.json")

    private fun emit(o: JSONObject) {
        EventLogger.info("agent", "task_${o.optString("state").lowercase()}", o.optString("id"), mapOf("progress" to o.optInt("progress").toString()))
        try { onTaskEvent?.invoke(o) } catch (e: Exception) { }
        synchronized(listeners) { listeners.forEach { try { it(o) } catch (e: Exception) { } } }
    }

    fun resultText(idPrefix: String): String {
        val t = list(20).firstOrNull { it.optString("id").startsWith(idPrefix) }
            ?: return "No such task."
        val id = t.optString("id")
        val art = File(File(workspace.dir, "artifacts"), "$id.md")
        val body = try { if (art.exists()) art.readText() else t.optString("result") } catch (e: Exception) { t.optString("result") }
        return "Task $id [${t.optString("state")}]: ${t.optString("objective")}\n\n${body.take(3500)}"
    }

    // Resume the oldest PENDING task if nothing is running (autonomy level 2).
    fun resumePending(): Boolean {
        val tasks = list(20)
        if (tasks.any { it.optString("state") == "RUNNING" }) return false
        val next = tasks.firstOrNull { it.optString("state") == "PENDING" } ?: return false
        submitStored(next)
        return true
    }

    fun start(objective: String): JSONObject {
        val now = System.currentTimeMillis()
        val o = JSONObject()
            .put("id", UUID.randomUUID().toString().take(8))
            .put("objective", objective.take(500))
            .put("state", "PENDING")
            .put("progress", 0)
            .put("createdAt", now)
            .put("updatedAt", now)
            .put("result", "")
            .put("error", "")
            .put("steps", 0)
        taskFile(o.getString("id")).writeText(o.toString(2))
        submitStored(o)
        emit(JSONObject(o.toString()))
        return o
    }

    private fun submitStored(o: JSONObject) {
        val id = o.getString("id")
        val flag = AtomicBoolean(false)
        cancelled[id] = flag
        pool.execute { runTask(id, flag) }
    }

    fun cancel(id: String): Boolean {
        cancelled[id]?.set(true)
        val o = load(id) ?: return false
        if (o.optString("state") in listOf("PENDING", "RUNNING")) {
            save(o.put("state", "CANCELLED").put("updatedAt", System.currentTimeMillis()))
            emit(o)
            return true
        }
        return false
    }

    fun load(id: String): JSONObject? = try { JSONObject(taskFile(id).readText()) } catch (e: Exception) { null }

    fun list(limit: Int = 10): List<JSONObject> = taskFiles()
        .mapNotNull { try { JSONObject(it.readText()) } catch (e: Exception) { null } }
        .sortedByDescending { it.optLong("updatedAt") }
        .take(limit)

    fun statusText(which: String): String {
        val tasks = list(10)
        if (tasks.isEmpty()) return "No agent tasks yet. Ask me to research or work on something and I'll start one."
        val pick = if (which.isBlank()) tasks.firstOrNull { it.optString("state") in listOf("RUNNING", "PENDING") } ?: tasks.first()
                    else tasks.firstOrNull { it.optString("id").startsWith(which) } ?: tasks.first()
        return buildString {
            append("Task ${pick.optString("id")} [${pick.optString("state")}] ${pick.optInt("progress")}%. ")
            append(pick.optString("objective").take(160))
            val r = pick.optString("result")
            if (r.isNotBlank()) append(" Result: ").append(r.take(400))
            val e = pick.optString("error")
            if (e.isNotBlank()) append(" Error: ").append(e.take(160))
        }
    }

    private fun save(o: JSONObject) {
        o.put("updatedAt", System.currentTimeMillis())
        try { taskFile(o.getString("id")).writeText(o.toString(2)) } catch (e: Exception) { Log.w("Orbit", "task save", e) }
    }

    private fun setState(o: JSONObject, state: String, progress: Int? = null, note: String? = null) {
        o.put("state", state)
        if (progress != null) o.put("progress", progress)
        if (note != null) o.put("note", note)
        save(o)
        emit(JSONObject(o.toString()))
    }

    // One bounded reasoning pass via Responses (web search allowed): objective ->
    // result text saved to the task + workspace/artifacts/<id>.md. Later phases
    // extend this into multi-step tool loops; the persistence/cancel/resume
    // contract stays the same.
    private fun runTask(id: String, flag: AtomicBoolean) {
        val o = load(id) ?: return
        if (settings.emergencyStop) {
            o.put("error", "Emergency stop is active")
            setState(o, "FAILED", note = "emergency stop")
            return
        }
        val key = settings.openaiKey.trim()
        if (key.isBlank()) {
            setState(o, "FAILED", note = "no OpenAI key")
            o.put("error", "No OpenAI key configured")
            save(o); emit(o)
            return
        }
        if (UsageTracker.overBudget(settings)) {
            o.put("error", "Daily token budget reached (${settings.tokensToday}/${settings.dailyTokenBudget}). Raise it in Settings or wait until tomorrow.")
            setState(o, "FAILED", 100)
            return
        }
        setState(o, "RUNNING", 10)
        val startedAt = System.currentTimeMillis()
        val deadlineMs = 10 * 60 * 1000L
        try {
            val wsContext = workspace.contextForInstructions().take(1500)
            val prompt = buildString {
                append("Complete this objective thoroughly and return a concise, well-structured result with sources when you use web search.\n\nObjective: ")
                append(o.optString("objective"))
                append("\n\nWorkspace context:\n").append(wsContext)
                append("\n\nCite sources inline when you use web search. Never invent sources or URLs.")
            }
            val model = settings.responsesModel.trim().ifBlank { settings.openaiModel.trim() }
            val reply = ResponsesClient.ask(key, model, prompt, webSearch = true)
            if (flag.get() || System.currentTimeMillis() > startedAt + deadlineMs) {
                setState(o, "CANCELLED", note = "cancelled or timed out")
                return
            }
            o.put("steps", o.optInt("steps") + 1)
            UsageTracker.add(settings, reply.inputTokens, reply.outputTokens)
            val text = reply.text
            if (text.isNullOrBlank()) {
                o.put("error", reply.error ?: "empty result")
                setState(o, "FAILED", 100)
                return
            }
            val artDir = File(workspace.dir, "artifacts").apply { mkdirs() }
            val srcBlock = if (reply.sources.isNotEmpty()) "\n\n## Sources\n" + reply.sources.distinct().joinToString("\n") { "- $it" } else ""
            File(artDir, "$id.md").writeText("# Task $id\n\n${o.optString("objective")}\n\n$text\n$srcBlock\n")
            o.put("sources", org.json.JSONArray(reply.sources.distinct()))
            o.put("result", text.take(2000))
            setState(o, "DONE", 100)
            try { learning?.recordFromTask(JSONObject(o.toString())) } catch (e: Exception) { }
        } catch (e: Exception) {
            Log.e("Orbit", "agent task failed", e)
            o.put("error", e.message ?: "failed")
            setState(o, "FAILED", 100)
        } finally {
            cancelled.remove(id)
        }
    }
}
