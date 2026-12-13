package com.example.companion2

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// Single authoritative prompt assembly (R6). Providers (OpenAI today, Gemini
// later) consume the assembled text; they never invent their own personality.
//
// Layout = cache-friendly two zones:
//   STABLE PREFIX (byte-identical across sessions while files unchanged →
//   provider prompt-cache hits): USER.md, MEMORY.md, TOOLS.md, LEARNING.md,
//   AGENTS.md, IDENTITY.md, SOUL.md — owner-editable md files, capped.
//   DYNAMIC TAIL: date, wake context, pending reminders, top-k memories,
//   pending tasks, compaction summary, recent conversation tail, extra context.
// Auto-compaction: when the conversation store exceeds the budget, it is
// compacted HERE at assembly time (extractive, cheap, no extra LLM call) and
// the store is rewritten as summary + recent tail. One logical main session
// forever; provider sessions are disposable transports underneath it.
class PromptManager(
    private val workspace: Workspace,
    private val settings: Settings,
    private val memoryDb: MemoryDb?,
    private val store: ConversationStore,
    private val compactor: ContextManager
) {
    private fun md(name: String, cap: Int): String = workspace.read(name, cap).trim()

    // Stable prefix: identical bytes session after session (no timestamps).
    fun stablePrefix(): String {
        workspace.ensure()
        val parts = listOf(
            "AGENTS.md" to md("AGENTS.md", 2500),
            "USER.md" to md("USER.md", 1500),
            "MEMORY.md" to md("MEMORY.md", 2000),
            "TOOLS.md" to md("TOOLS.md", 1200),
            "LEARNING.md" to md("LEARNING.md", 1200),
            "IDENTITY.md" to md("IDENTITY.md", 600),
            "SOUL.md" to md("SOUL.md", 1000),
        ).filter { it.second.isNotBlank() }
        if (parts.isEmpty()) return ""
        return parts.joinToString("\n\n") { (name, body) -> "## $name\n$body" }
    }

    fun assemble(wokenByName: Boolean, extraContext: () -> String = { "" }): String {
        maybeCompact()
        return buildString {
            val prefix = stablePrefix()
            if (prefix.isNotBlank()) append(prefix).append("\n\n")
            append(TRUTHFUL).append("\n\n")
            val now = ZonedDateTime.now()
                .format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, h:mm a (zzzz)", Locale.getDefault()))
            append("It is currently $now.\n")
            if (wokenByName) {
                append("\nThey've just called you by name to start this conversation, and usually say what " +
                    "they want in the same breath. Don't greet them or say hello: answer what they ask " +
                    "straight away. If they haven't asked anything yet, wait quietly for them to.\n")
            }
            val pending = settings.reminderList()
            if (pending.isNotEmpty()) {
                val clock = DateTimeFormatter.ofPattern("EEE h:mm a", Locale.getDefault())
                append("\nReminders you've set for them:\n")
                pending.forEach { (at, what) ->
                    val time = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
                    append("- ${clock.format(time)}: $what\n")
                }
            }
            if (settings.memoryOn) {
                val name = settings.userName.trim()
                if (name.isNotBlank()) append("\nThe person you're talking with is called $name. Use their name only now and then.\n")
                val memories = memoryDb?.recent(6).orEmpty()
                if (memories.isNotEmpty()) {
                    append("\nRelevant things you remember (use memory_search for more when needed):\n")
                    memories.forEach { append("- [${it.kind}] ${it.text}\n") }
                }
            }
            compactor.latestSummary(1500).takeIf { it.isNotBlank() }?.let {
                append("\n## Compacted history of this conversation\n$it\n")
            }
            val tail = store.tail(2500)
            if (tail.isNotBlank()) {
                append("\n## Recent conversation (this same main conversation — continue naturally, do not recite)\n$tail\n")
            }
            val extra = extraContext()
            if (extra.isNotBlank()) append("\n$extra\n")
        }
    }

    // Size-triggered auto-compaction of the single main conversation.
    // Budget is in tokens; store size estimated at ~3.5 chars/token.
    fun maybeCompact(): Boolean {
        val budgetChars = compactor.budgetTokens() * 7 / 2
        if (store.sizeChars() <= budgetChars) return false
        val full = store.fullText()
        if (full.length < 500) return false
        compactor.compact(full, "auto size threshold")
        val summary = compactor.latestSummary(2500)
        store.replaceWith("## Compacted history\n$summary", full.takeLast(2000))
        return true
    }

    fun storeChars(): Int = store.sizeChars()
}
