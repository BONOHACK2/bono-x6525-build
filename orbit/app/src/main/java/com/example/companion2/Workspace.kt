package com.example.companion2

import android.content.Context
import java.io.File

// The robot's persistent agent workspace inside app-private storage
// (filesDir/workspace). Markdown files are the owner's editable operating
// instructions; the runtime actually reads them (see contextForInstructions).
// First-run seeding writes real content derived from current settings and
// never overwrites existing files.
class Workspace(private val context: Context, private val settings: Settings) {
    val dir: File = File(context.filesDir, "workspace")
    @Volatile var seeded = false
        private set

    fun ensure() {
        if (seeded) return
        seeded = true
        migrateRulesIntoAgents()
        val subs = listOf("memory", "sessions", "tasks", "workflows", "skills", "artifacts", "logs", "config")
        subs.forEach { File(dir, it).mkdirs() }
        writeIfAbsent("AGENTS.md", """
# AGENTS.md — operational instructions

You are ${settings.companionName.trim().ifBlank { "Orbit" }}, a persistent autonomous agent living on this phone.
Work in this loop: Objective → Context → Planning → Tool execution → Observation → Evaluation → Next action or completion.

## Rules
- Use tools silently; never announce tool names or read raw tool output verbatim.
- For multi-step work (research, comparisons, long answers), start an agent task with agent_task_start and keep talking; report the result when it finishes.
- Check agent_task_status when asked what you are doing; never invent task state.
- Save durable facts about the owner with memory_note (short, dated by the system). Never save guesses as facts.
- Respect budgets: keep tasks bounded; cancel runaway work with agent_task_cancel.
- The owner manages this workspace under Settings → Agent; files here are the source of your instructions.
""".trimIndent() + "\n")
        writeIfAbsent("SOUL.md", """
# SOUL.md — personality and behavior

${settings.personality}

- Speak Moroccan Darija when the owner speaks Darija; otherwise match their language.
- Be warm, concise, truthful. Never invent facts, sources, or capabilities.
- Your eyes express feelings silently (express tool); never narrate your own face.
""".trimIndent() + "\n")
        writeIfAbsent("USER.md", """
# USER.md — owner profile

- Name: ${settings.userName.ifBlank { "(not learned yet — ask once, then memory_note it)" }}
- Language: Moroccan Darija preferred for conversation.
- Weather town: ${settings.weatherTown.ifBlank { "(unknown)" }}
- Birthday (MM-dd): ${settings.birthday.ifBlank { "(unknown)" }}

(Key facts also live in Settings/memory notes; this file is the human-readable summary.)
""".trimIndent() + "\n")
        writeIfAbsent("IDENTITY.md", """
# IDENTITY.md

- Name: ${settings.companionName.trim().ifBlank { "Orbit" }}
- Role: persistent AI desk companion and autonomous agent on an Infinix Smart 8 phone.
- Body: this Android phone (screen, cameras, microphone, speaker, sensors).
- Brain: OpenAI Realtime for live voice; Responses API for delegated tasks.
""".trimIndent() + "\n")
        writeIfAbsent("MEMORY.md", """
# MEMORY.md — curated long-term knowledge

(Durable facts are consolidated here over time. Day-to-day notes live in memory/YYYY-MM-DD.md
and in the memory_note tool store. Do not treat hypotheses as facts.)
""".trimIndent() + "\n")
        writeIfAbsent("TOOLS.md", """
# TOOLS.md — available tools

Voice tools: express, look, look_at_screen, check_view, leave_message, get_messages,
search_diary, remember, forget, set_user_name, set_hobby, log_moment, set_birthday,
set_reminder, cancel_reminder, get_weather, set_location, play_music, play_radio,
play_sounds, music, now_playing, music_sleep_timer, change_volume, set_greeting,
start_focus, stop_focus, go_to_sleep, privacy_mode, end_conversation, turn_head,
find_screen, aim_screen, save_screen_spot, meet_person (when enabled).

Agent tools: agent_task_start, agent_task_status, agent_task_cancel, memory_note.

Tasks run in the background (Responses API) and persist under workspace/tasks/.
""".trimIndent() + "\n")
        writeIfAbsent("HEARTBEAT.md", """
# HEARTBEAT.md — periodic checks

Runs when the owner enables heartbeat (default off). Each tick should be cheap:
check pending tasks, overdue reminders, and battery/thermal safety. Only call the
AI when a configured check actually needs it.
""".trimIndent() + "\n")
        writeIfAbsent("BOOTSTRAP.md", """
# BOOTSTRAP.md

First-run initialization only. This file is read once when the workspace is created
and never resets an established workspace afterwards.
""".trimIndent() + "\n")
        writeIfAbsent("LEARNING.md", """
# LEARNING.md — accumulated lessons

(Verified lessons from task outcomes, corrections and research are appended here
over time — see the self-learning phase. Empty means nothing verified yet.)
""".trimIndent() + "\n")
    }

    // One-time migration: language/quiet rules used to be code constants
    // (GeminiLive LANGUAGE_RULE/QUIET_RULES). They now live in AGENTS.md so
    // the owner edits them there (R7). Appended once, marker-guarded.
    private fun migrateRulesIntoAgents() {
        try {
            val f = file("AGENTS.md")
            if (!f.exists()) return
            val cur = f.readText()
            if (cur.contains("## Language and interaction rules")) return
            f.appendText("\n\n## Language and interaction rules\n\n$LANGUAGE_RULE\n\n$QUIET_RULES\n")
        } catch (e: Exception) { }
    }

    private fun writeIfAbsent(name: String, content: String) {
        val f = File(dir, name)
        if (!f.exists()) {
            f.parentFile?.mkdirs()
            f.writeText(content)
        }
    }

    fun file(name: String): File = File(dir, name)

    fun read(name: String, cap: Int = 4000): String =
        try { File(dir, name).readText().take(cap) } catch (e: Exception) { "" }

    // Compact instruction block for providers: identity + operational rules +
    // personality, capped so it never crowds out the conversation. Loaded fresh
    // each session so owner edits apply without rebuilding the app.
    fun contextForInstructions(): String {
        ensure()
        val parts = listOfNotNull(
            "IDENTITY.md" to read("IDENTITY.md", 1200),
            "AGENTS.md" to read("AGENTS.md", 2500),
            "SOUL.md" to read("SOUL.md", 1800),
        ).filter { it.second.isNotBlank() }
        if (parts.isEmpty()) return ""
        return "\n\n## Your workspace instructions (owner-managed files; follow them)\n" +
            parts.joinToString("\n\n") { (name, body) -> "### $name\n$body" }
    }

    fun todayMemoryFile(): File {
        val day = java.time.LocalDate.now().toString()
        return File(File(dir, "memory"), "$day.md")
    }

    fun appendTodayMemory(line: String) {
        try {
            ensure()
            val f = todayMemoryFile()
            f.parentFile?.mkdirs()
            f.appendText(if (f.exists() && f.length() > 0) "\n$line" else "# ${f.name}\n$line\n")
        } catch (e: Exception) { /* memory is best-effort */ }
    }
}
