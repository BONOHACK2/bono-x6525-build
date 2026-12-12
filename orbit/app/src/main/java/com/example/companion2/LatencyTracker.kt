package com.example.companion2

import android.os.SystemClock
import android.util.Log
import java.io.File

// Lightweight latency diagnostics (R0/R16 observability). Monotonic
// timestamps keyed by correlation ids; appends one line per event to
// workspace/logs/latency-<date>.log + Logcat "ORBITLATENCY". Gated by
// settings.diagOn. Never logs secrets, keys, or audio/image payloads.
object LatencyTracker {
    @Volatile var enabled = false
    @Volatile var workspaceDir: File? = null

    private val marks = mutableMapOf<String, Long>()

    fun mark(key: String) {
        if (!enabled) return
        marks[key] = SystemClock.elapsedRealtime()
    }

    fun elapsedSince(key: String): Long {
        if (!enabled) return -1
        val t = marks[key] ?: return -1
        return SystemClock.elapsedRealtime() - t
    }

    fun event(turnId: String, stage: String, extra: String = "") {
        if (!enabled) return
        val now = SystemClock.elapsedRealtime()
        val sinceTurnStart = marks["turn:$turnId"]?.let { now - it } ?: -1
        val line = "t=$turnId stage=$stage sinceTurnStartMs=$sinceTurnStart $extra".trim()
        Log.i("ORBITLATENCY", line)
        try {
            val dir = workspaceDir ?: return
            val day = java.time.LocalDate.now().toString()
            val f = File(dir, "logs/latency-$day.log")
            f.parentFile?.mkdirs()
            f.appendText("$line\n")
        } catch (e: Exception) { }
    }

    fun beginTurn(turnId: String) {
        if (!enabled) return
        marks["turn:$turnId"] = SystemClock.elapsedRealtime()
    }
}
