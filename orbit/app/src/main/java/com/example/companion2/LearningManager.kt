package com.example.companion2

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import org.json.JSONObject
import java.io.File

// Self-learning (B11): verified lessons from task outcomes and owner
// corrections, stored as procedural memories (kind=procedural, source=agent)
// and mirrored into workspace LEARNING.md. Retrieval goes through MemoryDb
// search, so lessons compete with facts on relevance instead of flooding.
class LearningManager(
    private val workspace: Workspace,
    private val settings: Settings,
    private val memoryDb: MemoryDb?
) {
    fun recordLesson(text: String, origin: String): String {
        val clean = text.trim()
        if (clean.isBlank()) return "Empty lesson ignored."
        val id = memoryDb?.add("procedural", "LESSON: $clean", "agent", 0.8f, 0.7f) ?: ""
        try {
            val f = workspace.file("LEARNING.md")
            val line = "- [${java.time.LocalDate.now()}] ($origin) $clean"
            if (f.exists() && !f.readText().contains(clean)) f.appendText(if (f.length() > 0) "\n$line\n" else "$line\n")
        } catch (e: Exception) { }
        return "Lesson saved${if (id.isNotBlank()) " (${id.take(6)})" else ""}."
    }

    fun recordFromTask(task: JSONObject) {
        if (task.optString("state") != "DONE") return
        val objective = task.optString("objective").trim()
        val result = task.optString("result").trim().lines().firstOrNull().orEmpty()
        if (objective.isBlank() || result.isBlank()) return
        recordLesson("Task done — '$objective' -> ${result.take(180)}", "task ${task.optString("id")}")
    }

    fun lessons(query: String = "", limit: Int = 10): String {
        val hits = if (query.isBlank()) {
            memoryDb?.list("procedural", limit).orEmpty()
        } else {
            memoryDb?.search(query, limit)?.filter { it.kind == "procedural" }.orEmpty()
        }
        if (hits.isEmpty()) return "No lessons learned yet."
        return hits.joinToString("\n") { "- ${it.text.removePrefix("LESSON: ").take(220)}" }
    }

    fun forgetLesson(idPrefix: String): String {
        val db = memoryDb ?: return "Memory isn't available."
        val target = db.list("procedural", 50).firstOrNull { it.id.startsWith(idPrefix) }
            ?: return "No lesson with that id."
        val ok = db.delete(target.id)
        return if (ok) "Lesson forgotten." else "Delete failed."
    }
}

// Management/observability snapshot (B13): every number comes from live
// runtime state — files, counters, BatteryManager/PowerManager — never invented.
object StatusReport {
    fun build(
        context: Context,
        settings: Settings,
        workspace: Workspace,
        agent: AgentCore?,
        scheduler: Scheduler?,
        skills: SkillRegistry?,
        memoryDb: MemoryDb?,
        contextMgr: ContextManager?,
        voiceActive: Boolean
    ): String {
        val sb = StringBuilder()
        sb.append("Voice session: ").append(if (voiceActive) "active" else "idle").append("\n")
        val tasks = agent?.list(20) ?: emptyList()
        sb.append("Tasks: ${tasks.count { it.optString("state") == "RUNNING" }} running, " +
            "${tasks.count { it.optString("state") == "PENDING" }} pending, ${tasks.size} recent total.\n")
        val pending = tasks.firstOrNull { it.optString("state") in listOf("RUNNING", "PENDING") }
        if (pending != null) sb.append("Current: ${pending.optString("id")} [${pending.optString("state")}] ${pending.optString("objective").take(120)}\n")
        sb.append("Cron: ${scheduler?.list()?.count { it.optBoolean("enabled") } ?: 0} active jobs. ")
        sb.append(scheduler?.heartbeatText() ?: "Heartbeat unavailable").append("\n")
        sb.append("Skills: ${skills?.listSkills()?.count { it.enabled } ?: 0} enabled of ${skills?.listSkills()?.size ?: 0} installed.\n")
        sb.append("Memory: ${memoryDb?.count() ?: 0} entries. ")
        sb.append(contextMgr?.statusText() ?: "").append("\n")
        sb.append(UsageTracker.todayText(settings)).append("\n")
        // Battery + thermal (real device state)
        try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val temp = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
            sb.append("Battery: $level%, temperature ${temp}°C. ")
        } catch (e: Exception) { }
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val thermal = pm.currentThermalStatus
            sb.append("Thermal status: $thermal (0=none, higher=hotter).")
        } catch (e: Exception) { }
        val wsFiles = workspace.dir.listFiles()?.filter { it.isFile }?.joinToString(", ") { it.name }.orEmpty()
        sb.append("\nWorkspace files: $wsFiles")
        sb.append("\nAutonomy level: ${settings.autonomyLevel.toInt()}${if (settings.emergencyStop) " — EMERGENCY STOP active" else ""}")
        return sb.toString()
    }
}
