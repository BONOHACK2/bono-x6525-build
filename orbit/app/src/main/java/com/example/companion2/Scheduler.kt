package com.example.companion2

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.concurrent.thread

// Persistent cron + heartbeat (B7). Jobs live in workspace/config/cron.json.
// A background thread ticks while the app process lives; an AlarmManager alarm
// for the next due job (when the exact-alarm grant exists) wakes the process
// via CronReceiver. Times are computed in the configured zone
// (Africa/Casablanca by default). Android may still defer work in deep doze /
// aggressive battery savers — this is documented, not hidden.
class Scheduler(private val workspace: Workspace, private val settings: Settings) {
    private val file: File get() = File(File(workspace.dir, "config").apply { mkdirs() }, "cron.json")
    @Volatile private var runningThread = false
    @Volatile var workflows: WorkflowEngine? = null
    @Volatile var lastHeartbeatAt = ""
        private set

    fun zone(): ZoneId = try { ZoneId.of(settings.cronZone.ifBlank { "Africa/Casablanca" }) }
        catch (e: Exception) { ZoneId.of("Africa/Casablanca") }

    private fun load(): JSONArray = try {
        if (file.exists()) JSONArray(file.readText()) else JSONArray()
    } catch (e: Exception) { JSONArray() }

    private fun save(arr: JSONArray) {
        try { file.writeText(arr.toString(2)) } catch (e: Exception) { Log.w("Orbit", "cron save", e) }
    }

    // --- cron field matching: *, */n, a-b, a-b/n, comma lists ---
    private fun fieldMatches(field: String, value: Int, min: Int, max: Int): Boolean {
        if (field == "*") return true
        return field.split(",").any { part ->
            try {
                val step = if (part.contains("/")) part.substringAfter("/").toInt() else 1
                val range = part.substringBefore("/")
                val lo: Int; val hi: Int
                if (range == "*") { lo = min; hi = max }
                else if (range.contains("-")) { lo = range.substringBefore("-").toInt(); hi = range.substringAfter("-").toInt() }
                else { lo = range.toInt(); hi = range.toInt() }
                if (value < lo || value > hi) false
                else if (range == "*" || range.contains("-")) (value - lo) % step == 0
                else value == lo
            } catch (e: Exception) { false }
        }
    }

    fun matches(expr: String, t: ZonedDateTime): Boolean {
        val f = expr.trim().split(Regex("\\s+"))
        if (f.size != 5) return false
        val dow = t.dayOfWeek.value % 7 // cron: 0 or 7 = Sunday
        return fieldMatches(f[0], t.minute, 0, 59) &&
            fieldMatches(f[1], t.hour, 0, 23) &&
            fieldMatches(f[2], t.dayOfMonth, 1, 31) &&
            fieldMatches(f[3], t.monthValue, 1, 12) &&
            (fieldMatches(f[4], dow, 0, 6) || fieldMatches(f[4], t.dayOfWeek.value, 0, 7))
    }

    fun nextRun(expr: String, from: ZonedDateTime = ZonedDateTime.now(zone())): ZonedDateTime? {
        var t = from.plusMinutes(1).withSecond(0).withNano(0)
        val limit = from.plusYears(2)
        while (t.isBefore(limit)) {
            if (matches(expr, t)) return t
            t = t.plusMinutes(1)
        }
        return null
    }

    fun add(name: String, expr: String, action: String): JSONObject {
        val jobs = load()
        val o = JSONObject()
            .put("id", UUID.randomUUID().toString().take(8))
            .put("name", name.take(80))
            .put("cron", expr.trim())
            .put("action", action.take(500))
            .put("enabled", true)
            .put("createdAt", System.currentTimeMillis())
            .put("lastRun", "")
            .put("history", JSONArray())
        val nr = nextRun(expr)
        o.put("nextRun", nr?.toString() ?: "")
        jobs.put(o)
        save(jobs)
        return o
    }

    fun list(): List<JSONObject> {
        val arr = load()
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    fun setEnabled(idPrefix: String, enabled: Boolean): Boolean {
        val jobs = load()
        for (i in 0 until jobs.length()) {
            val o = jobs.getJSONObject(i)
            if (o.optString("id").startsWith(idPrefix)) {
                o.put("enabled", enabled)
                save(jobs); return true
            }
        }
        return false
    }

    fun delete(idPrefix: String): Boolean {
        val jobs = load()
        val out = JSONArray()
        var removed = false
        for (i in 0 until jobs.length()) {
            val o = jobs.getJSONObject(i)
            if (o.optString("id").startsWith(idPrefix)) removed = true else out.put(o)
        }
        if (removed) save(out)
        return removed
    }

    fun describe(): String {
        val jobs = list()
        if (jobs.isEmpty()) return "No cron jobs. Example: cron_add with cron '0 8 * * *' runs every day at 08:00."
        return jobs.joinToString("\n") { o ->
            "- [${o.optString("id")}] ${o.optString("name")} · `${o.optString("cron")}` · ${if (o.optBoolean("enabled")) "on" else "paused"} · next ${o.optString("nextRun")} · last ${o.optString("lastRun")} · ${o.optString("action").take(80)}"
        }
    }

    fun historyText(idPrefix: String): String {
        val o = list().firstOrNull { it.optString("id").startsWith(idPrefix) } ?: return "No such job."
        val h = o.optJSONArray("history") ?: JSONArray()
        if (h.length() == 0) return "Job ${o.optString("id")} has not run yet."
        return (0 until h.length()).map { h.optJSONObject(it)?.optString("at").orEmpty() }.joinToString(", ")
    }

    fun heartbeatText(): String =
        "Heartbeat ${if (settings.heartbeatOn) "on" else "off"} every ${settings.heartbeatMinutes.toInt().coerceAtLeast(1)} min. Last tick: ${lastHeartbeatAt.ifBlank { "never" }}. Jobs: ${list().count { it.optBoolean("enabled") }} active of ${list().size}."

    // One tick: run due jobs (advance nextRun first to prevent duplicates),
    // then heartbeat cheap checks if due. Called from the scheduler thread
    // and from CronReceiver after an alarm wake.
    fun tick(agent: AgentCore?, tell: ((String) -> Unit)? = null) {
        val now = ZonedDateTime.now(zone())
        val jobs = load()
        var changed = false
        for (i in 0 until jobs.length()) {
            val o = jobs.getJSONObject(i)
            if (!o.optBoolean("enabled")) continue
            val nextStr = o.optString("nextRun")
            val due = try {
                nextStr.isBlank() || !ZonedDateTime.parse(nextStr).isAfter(now)
            } catch (e: Exception) { matches(o.optString("cron"), now) }
            if (!due) continue
            // advance first: duplicate execution prevention even if we crash after
            val nr = nextRun(o.optString("cron"), now)
            o.put("nextRun", nr?.toString() ?: "")
            o.put("lastRun", now.toString())
            o.optJSONArray("history")?.put(JSONObject().put("at", now.toString()))
            changed = true
            val action = o.optString("action")
            if (settings.emergencyStop) continue
            try {
                when {
                    action.startsWith("workflow:") -> workflows?.startRun(action.removePrefix("workflow:").trim())
                    action.startsWith("remind:") -> settings.addReminder(
                        System.currentTimeMillis() + 1000, action.removePrefix("remind:").trim())
                    agent != null -> agent.start(action)
                    else -> tell?.invoke(action)
                }
            } catch (e: Exception) { Log.w("Orbit", "cron run failed", e) }
        }
        if (changed) save(jobs)
        heartbeatTick()
        // Autonomy level >=2: keep approved pending work moving (no idle AI calls).
        if (!settings.emergencyStop && settings.autonomyLevel >= 2f) {
            try { agent?.resumePending() } catch (e: Exception) { }
        }
    }

    private var lastHeartbeatMs = 0L
    private fun heartbeatTick() {
        if (!settings.heartbeatOn) return
        val intervalMs = settings.heartbeatMinutes.toLong().coerceAtLeast(1) * 60_000
        val now = System.currentTimeMillis()
        if (now - lastHeartbeatMs < intervalMs) return
        lastHeartbeatMs = now
        lastHeartbeatAt = LocalDateTime.now().toString()
        try {
            val pending = settings.reminderList().count { it.first <= now }
            workspace.appendTodayMemory("heartbeat: ${lastHeartbeatAt} · reminders due now: $pending · jobs: ${list().size}")
        } catch (e: Exception) { /* best effort */ }
    }

    fun start(agent: AgentCore?, tell: ((String) -> Unit)? = null) {
        if (runningThread) return
        runningThread = true
        thread(name = "scheduler") {
            while (runningThread) {
                try { tick(agent, tell) } catch (e: Exception) { Log.w("Orbit", "scheduler tick", e) }
                try { Thread.sleep(20_000) } catch (e: InterruptedException) { break }
            }
        }
    }

    // Arm a one-shot alarm for the next due job (exact when permitted).
    fun armAlarm(context: android.content.Context) {
        try {
            val at = nextDueEpochMs() ?: return
            val am = context.getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager
            val pi = android.app.PendingIntent.getBroadcast(context, 4211,
                android.content.Intent(context, CronReceiver::class.java),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: Exception) { Log.w("Orbit", "alarm arm failed", e) }
    }

    fun nextDueEpochMs(): Long? = list().filter { it.optBoolean("enabled") }
        .mapNotNull { try { ZonedDateTime.parse(it.optString("nextRun")).toInstant().toEpochMilli() } catch (e: Exception) { null } }
        .minOrNull()
}

// Alarm wake-up: starts a minimal scheduler tick in this process. If the app
// process was killed, the receiver still runs jobs due (agent tasks created
// here are picked up by AgentCore.init on next full launch).
class CronReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: android.content.Context, intent: android.content.Intent?) {
        try {
            val settings = Settings(context)
            val ws = Workspace(context, settings).also { it.ensure() }
            val agent = AgentCore(ws, settings)
            val sched = Scheduler(ws, settings)
            sched.tick(agent, null)
            sched.armAlarm(context)
        } catch (e: Exception) { android.util.Log.w("Orbit", "cron receiver", e) }
    }
}
