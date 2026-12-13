package com.example.companion2

import android.util.Log
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

// Context engine (B4): estimates token usage, compacts old conversation into
// a durable summary stored in the workspace, and exposes status/history.
// Realtime sessions cannot be compacted server-side mid-call, so compaction
// writes a summary that the NEXT session's instructions include (plus memory
// extraction), which is the compatible strategy for the GA Realtime API.
class ContextManager(private val workspace: Workspace, private val settings: Settings) {

    // Rough chars-per-token for mixed Arabic/English voice transcripts.
    private fun estTokens(text: String) = (text.length / 3.5).toInt()

    fun budgetTokens(): Int = settings.contextBudgetTokens.toIntOrNull()?.takeIf { it > 0 } ?: 24000

    data class Status(val estTokens: Int, val budget: Int, val lastCompactAt: String, val compactions: Int, val memoryCount: Int)

    fun status(transcriptApprox: String = "", instructionsApprox: String = ""): Status {
        val est = estTokens(transcriptApprox) + estTokens(instructionsApprox)
        val hist = history()
        return Status(
            estTokens = est,
            budget = budgetTokens(),
            lastCompactAt = hist.firstOrNull()?.optString("at").orEmpty(),
            compactions = hist.size,
            memoryCount = 0 // filled by caller with MemoryDb count when available
        )
    }

    fun history(): List<JSONObject> {
        val dir = File(workspace.dir, "memory/compactions")
        if (!dir.exists()) return emptyList()
        return dir.listFiles()?.filter { it.extension == "json" }
            ?.mapNotNull { try { JSONObject(it.readText()) } catch (e: Exception) { null } }
            ?.sortedByDescending { it.optString("at") } ?: emptyList()
    }

    fun shouldCompact(estTokens: Int): Boolean = estTokens > (budgetTokens() * 0.75).toInt()

    // Deterministic extractive summary (always available, no API cost):
    // user-stated lines (Them:) carry facts; keep first/last turns + facts.
    private fun extractiveSummary(transcript: String): String {
        val lines = transcript.lines().map { it.trim() }.filter { it.isNotBlank() }
        val userLines = lines.filter { it.startsWith("Them:") }.take(40)
        val head = lines.take(6).joinToString("\n")
        val tail = lines.takeLast(10).joinToString("\n")
        return buildString {
            append("## Conversation summary (auto-compacted)\n")
            append("- Session span: ${lines.size} lines\n")
            if (head.isNotBlank()) append("\n### Opening\n$head\n")
            if (userLines.isNotEmpty()) {
                append("\n### Key things the owner said\n")
                userLines.forEach { append("- ").append(it.removePrefix("Them:").trim()).append("\n") }
            }
            if (tail.isNotBlank()) append("\n### Recent tail\n$tail\n")
        }
    }

    // Full compaction: extractive summary always; MemoryDb facts already stored
    // separately remain authoritative. Persists summary + history record.
    fun compact(transcript: String, reason: String = "manual"): JSONObject {
        val summary = extractiveSummary(transcript)
        val at = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        val dir = File(workspace.dir, "memory/compactions").apply { mkdirs() }
        val stamp = at.replace(":", "-")
        File(dir, "$stamp.md").writeText(summary)
        val rec = JSONObject()
            .put("at", at).put("reason", reason)
            .put("transcriptChars", transcript.length)
            .put("estTokensBefore", estTokens(transcript))
            .put("summaryChars", summary.length)
            .put("file", "$stamp.md")
        File(dir, "$stamp.json").writeText(rec.toString(2))
        // Template v2: ONE rolling compaction section in MEMORY.md, replaced
        // on each compaction (never appended per event — that produced 43
        // duplicate sections on device).
        try {
            val mem = workspace.file("MEMORY.md")
            val existing = if (mem.exists()) mem.readText() else ""
            val marker = "## Latest compaction"
            val legacy = "\n\n## Compacted "
            val cut = listOf(existing.indexOf(marker), existing.indexOf(legacy)).filter { it >= 0 }.minOrNull() ?: existing.length
            val head = existing.substring(0, cut).trimEnd()
            mem.writeText(head + "\n\n" + marker + "\n" + at + " (" + reason + ") — see memory/compactions/" + stamp + ".md\n")
        } catch (e: Exception) { Log.w("Orbit", "memory mirror", e) }
        return rec
    }

    fun latestSummary(maxChars: Int = 2000): String {
        val dir = File(workspace.dir, "memory/compactions")
        val latest = dir.listFiles()?.filter { it.extension == "md" }?.maxByOrNull { it.name } ?: return ""
        return try { latest.readText().take(maxChars) } catch (e: Exception) { "" }
    }

    fun statusText(transcriptApprox: String = ""): String {
        val s = status(transcriptApprox)
        val pct = if (s.budget > 0) (s.estTokens * 100 / s.budget) else 0
        return "Context: about ${s.estTokens} tokens of ${s.budget} budget ($pct%). " +
            "Compactions so far: ${s.compactions}" +
            (if (s.lastCompactAt.isNotBlank()) ", last at ${s.lastCompactAt}" else "") + "."
    }
}
