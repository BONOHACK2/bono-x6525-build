package com.example.companion2

import android.os.SystemClock
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

// Structured debug/event logging (R16 observability foundation).
// One append-only JSON-lines file per day: workspace/logs/events-<date>.log
// plus Logcat mirror under tag ORBITEVT. Every line: monotonic ts, wall ts,
// level, component, event, correlation id, fields. Secrets/payloads are
// never logged (callers pass sizes/counts, not content). Writes go through a
// single bounded background thread so logging never blocks audio/UI paths.
// Gated by settings.diagOn (same switch as LatencyTracker).
object EventLogger {
    @Volatile var enabled = false
    @Volatile var workspaceDir: File? = null

    private val seq = AtomicLong(0)
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "event-logger") }

    fun log(level: String, component: String, event: String, corrId: String = "-", fields: Map<String, String> = emptyMap()) {
        if (!enabled) return
        val n = seq.incrementAndGet()
        val wall = java.time.LocalDateTime.now().toString()
        val mono = SystemClock.elapsedRealtime()
        val fieldStr = fields.entries.joinToString(",") { "${it.key}=${it.value}" }
        val line = """{"seq":$n,"wall":"$wall","monoMs":$mono,"level":"$level","component":"$component","event":"$event","corr":"$corrId","fields":"${fieldStr.replace("\"", "'")}"}"""
        Log.i("ORBITEVT", "[$component] $event corr=$corrId $fieldStr")
        val dir = workspaceDir ?: return
        writer.execute {
            try {
                val day = java.time.LocalDate.now().toString()
                val f = File(dir, "logs/events-$day.log")
                f.parentFile?.mkdirs()
                f.appendText(line + "\n")
            } catch (e: Exception) { }
        }
    }

    fun info(component: String, event: String, corr: String = "-", fields: Map<String, String> = emptyMap()) =
        log("info", component, event, corr, fields)

    fun warn(component: String, event: String, corr: String = "-", fields: Map<String, String> = emptyMap()) =
        log("warn", component, event, corr, fields)

    fun error(component: String, event: String, corr: String = "-", fields: Map<String, String> = emptyMap()) =
        log("error", component, event, corr, fields)

    // Recent events for debugging via tools/settings (last N lines of today's file).
    fun tail(n: Int = 40): String {
        val dir = workspaceDir ?: return "(no workspace)"
        val day = java.time.LocalDate.now().toString()
        val f = File(dir, "logs/events-$day.log")
        if (!f.exists()) return "(no events today)"
        return try { f.readLines().takeLast(n).joinToString("\n") } catch (e: Exception) { "(unreadable)" }
    }
}
