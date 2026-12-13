package com.example.companion2

import java.io.File

// The single logical conversation (R8). One file, appended with FINALIZED
// turns only (never per-delta): workspace/sessions/main-conversation.md.
// Provider sessions come and go underneath; this store is the continuity.
// The logical conversation id is stable for the lifetime of the workspace.
class ConversationStore(private val workspace: Workspace) {
    private val file: File get() = File(File(workspace.dir, "sessions").apply { mkdirs() }, "main-conversation.md")
    private val lock = Any()

    val logicalId: String get() = "main"

    fun appendTurn(who: String, text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        synchronized(lock) {
            try {
                val f = file
                val prefix = if (f.exists() && f.length() > 0) "\n" else "# Main conversation\n\n"
                f.appendText("$prefix$who: $clean")
            } catch (e: Exception) { }
        }
    }

    fun fullText(): String = try { if (file.exists()) file.readText() else "" } catch (e: Exception) { "" }

    fun sizeChars(): Int = try { if (file.exists()) file.length().toInt() else 0 } catch (e: Exception) { 0 }

    fun tail(maxChars: Int = 2500): String {
        val t = fullText()
        return if (t.length <= maxChars) t else t.takeLast(maxChars)
    }

    // Replace the whole store (used by compaction): summary header + recent tail.
    fun replaceWith(summary: String, recentTail: String) {
        synchronized(lock) {
            try { file.writeText("# Main conversation\n\n$summary\n\n$recentTail") } catch (e: Exception) { }
        }
    }
}
