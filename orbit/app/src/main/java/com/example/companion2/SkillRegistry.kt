package com.example.companion2

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// Skills system (B9) + Skill Workshop (B10). A skill is a folder under
// workspace/skills/<name>/ with SKILL.md (instructions) and skill.json
// (manifest: tools, permissions, version, optional linked workflow).
// Execution is declarative only: run its workflow, or a Responses pass using
// the SKILL.md instructions — no arbitrary native code, no credential access.
// Workshop proposals land disabled under skills/proposals/<name>/ and are
// installed only on explicit owner approval (skills_install).
class SkillRegistry(
    private val workspace: Workspace,
    private val settings: Settings,
    private val workflows: WorkflowEngine?
) {
    private fun skillsDir(): File = File(workspace.dir, "skills").apply { mkdirs() }
    private fun proposalsDir(): File = File(skillsDir(), "proposals").apply { mkdirs() }
    private fun configFile(): File = File(File(workspace.dir, "config").apply { mkdirs() }, "skills.json")

    private fun config(): JSONObject = try {
        if (configFile().exists()) JSONObject(configFile().readText()) else JSONObject()
    } catch (e: Exception) { JSONObject() }

    private fun saveConfig(o: JSONObject) { try { configFile().writeText(o.toString(2)) } catch (e: Exception) { } }

    private fun disabledNames(): Set<String> {
        val a = config().optJSONArray("disabled") ?: JSONArray()
        return (0 until a.length()).map { a.optString(it) }.toSet()
    }

    private fun setDisabled(name: String, disabled: Boolean) {
        val c = config()
        val a = c.optJSONArray("disabled") ?: JSONArray()
        val out = JSONArray()
        for (i in 0 until a.length()) { val n = a.optString(i); if (n != name) out.put(n) }
        if (disabled) out.put(name)
        c.put("disabled", out); saveConfig(c)
    }

    private fun recordHistory(action: String, name: String, result: String) {
        val c = config()
        val h = c.optJSONArray("history") ?: JSONArray()
        h.put(JSONObject().put("at", System.currentTimeMillis()).put("action", action)
            .put("skill", name).put("result", result.take(200)))
        while (h.length() > 100) h.remove(0)
        c.put("history", h); saveConfig(c)
    }

    data class Skill(
        val name: String, val dir: File, val proposal: Boolean,
        val manifest: JSONObject, val enabled: Boolean
    ) {
        val description get() = manifest.optString("description")
        val version get() = manifest.optString("version", "1.0.0")
        val tools get() = manifest.optJSONArray("tools") ?: JSONArray()
        val permissions get() = manifest.optJSONArray("permissions") ?: JSONArray()
    }

    private fun readSkill(dir: File, proposal: Boolean): Skill? {
        val mf = File(dir, "skill.json")
        val md = File(dir, "SKILL.md")
        if (!mf.exists() && !md.exists()) return null
        val manifest = try { if (mf.exists()) JSONObject(mf.readText()) else JSONObject() } catch (e: Exception) { JSONObject() }
        if (manifest.optString("name").isBlank()) {
            // fall back to SKILL.md frontmatter-ish "name: x" / folder name
            val first = try { md.readText().lineSequence().take(10).firstOrNull { it.startsWith("name:") } } catch (e: Exception) { null }
            manifest.put("name", first?.removePrefix("name:")?.trim() ?: dir.name)
        }
        if (manifest.optString("description").isBlank()) {
            val d = try { md.readText().lineSequence().firstOrNull { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("---") } } catch (e: Exception) { null }
            manifest.put("description", d ?: "")
        }
        val name = manifest.optString("name")
        return Skill(name, dir, proposal, manifest, name !in disabledNames())
    }

    fun listSkills(includeProposals: Boolean = true): List<Skill> {
        val out = mutableListOf<Skill>()
        skillsDir().listFiles()?.filter { it.isDirectory && it.name != "proposals" }
            ?.mapNotNull { readSkill(it, false) }?.let { out.addAll(it) }
        if (includeProposals) proposalsDir().listFiles()?.filter { it.isDirectory }
            ?.mapNotNull { readSkill(it, true) }?.let { out.addAll(it) }
        return out.sortedBy { it.name }
    }

    fun find(nameOrPrefix: String): Skill? = listSkills(true)
        .firstOrNull { it.name.equals(nameOrPrefix, true) }
        ?: listSkills(true).firstOrNull { it.name.startsWith(nameOrPrefix, true) }

    fun describe(): String {
        val all = listSkills(true)
        if (all.isEmpty()) return "No skills installed yet. The workshop can create one: ask me to learn a new capability."
        return all.joinToString("\n") { s ->
            "- ${s.name} v${s.version}${if (s.proposal) " [proposal] " else " "}${if (s.enabled) "enabled" else "disabled"} — ${s.description.take(120)}"
        }
    }

    fun search(query: String): String {
        val q = query.lowercase()
        val hits = listSkills(true).filter {
            it.name.lowercase().contains(q) || it.description.lowercase().contains(q)
        }
        return if (hits.isEmpty()) "No skills match '$query'."
        else hits.joinToString("\n") { "- ${it.name}: ${it.description.take(160)}" }
    }

    fun info(name: String): String {
        val s = find(name) ?: return "No skill '$name'."
        return buildString {
            append("${s.name} v${s.version} (${if (s.proposal) "proposal" else "installed"}, ${if (s.enabled) "enabled" else "disabled"})\n")
            append("${s.description}\n")
            append("Tools: ${(0 until s.tools.length()).map { s.tools.optString(it) }.joinToString(", ")}\n")
            append("Permissions: ${(0 until s.permissions.length()).map { s.permissions.optString(it) }.joinToString(", ")}")
            val wf = s.manifest.optString("workflowId")
            if (wf.isNotBlank()) append("\nWorkflow: $wf")
        }
    }

    fun readInstructions(name: String, cap: Int = 3500): String {
        val s = find(name) ?: return "No skill '$name'."
        val md = File(s.dir, "SKILL.md")
        return try { if (md.exists()) md.readText().take(cap) else "(no SKILL.md)" } catch (e: Exception) { "(unreadable)" }
    }

    fun setEnabled(name: String, enabled: Boolean): String {
        val s = find(name) ?: return "No skill '$name'."
        setDisabled(s.name, !enabled)
        recordHistory(if (enabled) "enable" else "disable", s.name, "ok")
        return "${s.name} ${if (enabled) "enabled" else "disabled"}."
    }

    fun remove(name: String): String {
        val s = find(name) ?: return "No skill '$name'."
        val trash = File(skillsDir(), ".trash").apply { mkdirs() }
        val dest = File(trash, "${s.name}-${System.currentTimeMillis()}")
        s.dir.renameTo(dest)
        recordHistory("remove", s.name, "moved to .trash")
        return "Removed ${s.name} (kept in skills/.trash for rollback)."
    }

    fun installFromProposal(name: String): String {
        val s = find(name) ?: return "No proposal '$name'."
        if (!s.proposal) return "${s.name} is already installed."
        val dest = File(skillsDir(), s.name)
        if (dest.exists()) return "${s.name} already installed — use rollback or remove first."
        // version snapshot of any previous install handled by remove()->trash flow
        s.dir.copyRecursively(dest, overwrite = false)
        setDisabled(s.name, false)
        recordHistory("install", s.name, "from proposal")
        return "Installed ${s.name} v${s.version}. Permissions: ${(0 until s.permissions.length()).map { s.permissions.optString(it) }.joinToString(", ")}."
    }

    fun rollback(name: String): String {
        val s = find(name) ?: return "No skill '$name'."
        val trash = File(skillsDir(), ".trash")
        val prev = trash.listFiles()?.filter { it.name.startsWith("${s.name}-") }?.maxByOrNull { it.name() }
            ?: return "No previous version of ${s.name} in trash to roll back to."
        val aside = File(trash, "${s.name}-rolledback-${System.currentTimeMillis()}")
        s.dir.renameTo(aside)
        prev.copyRecursively(s.dir, overwrite = true)
        recordHistory("rollback", s.name, "restored ${prev.name}")
        return "Rolled ${s.name} back to ${prev.name}."
    }

    fun health(name: String): String {
        val s = find(name) ?: return "No skill '$name'."
        val issues = mutableListOf<String>()
        if (!File(s.dir, "SKILL.md").exists()) issues.add("missing SKILL.md")
        if (!File(s.dir, "skill.json").exists()) issues.add("missing skill.json manifest")
        for (i in 0 until s.tools.length()) {
            val t = s.tools.optString(i)
            if (t !in KNOWN_TOOLS) issues.add("unknown tool: $t")
        }
        for (i in 0 until s.permissions.length()) {
            val p = s.permissions.optString(i)
            if (p !in KNOWN_PERMISSIONS) issues.add("unknown permission: $p")
        }
        return if (issues.isEmpty()) "${s.name} healthy: manifest valid, tools/permissions known."
        else "${s.name} issues: ${issues.joinToString("; ")}"
    }

    // Execute: linked workflow run, else one Responses pass with SKILL.md as
    // system instructions. Runs on caller thread (call from background).
    fun execute(name: String, input: String): String {
        val s = find(name) ?: return "No skill '$name'."
        if (!s.enabled && !s.proposal) setDisabled(s.name, false) // executing implies intent; re-enable
        val wfId = s.manifest.optString("workflowId")
        if (wfId.isNotBlank() && workflows != null) {
            val run = workflows.startRun(wfId)
            return if (run != null) "Skill ${s.name} started workflow $wfId (run ${run.optString("runId")}). Check workflow_status for progress."
                else "Skill ${s.name} links workflow $wfId which wasn't found."
        }
        val key = settings.openaiKey.trim()
        if (key.isBlank()) return "No OpenAI key configured for skill execution."
        if (UsageTracker.overBudget(settings)) return "Daily token budget reached; skill execution skipped."
        val instructions = readInstructions(s.name, 3000)
        val prompt = (s.manifest.optString("testPrompt").takeIf { input.isBlank() } ?: input)
            .ifBlank { s.manifest.optString("testPrompt") }
        val reply = ResponsesClient.ask(key,
            settings.responsesModel.trim().ifBlank { settings.openaiModel.trim() },
            prompt.ifBlank { "Demonstrate this skill briefly." },
            system = instructions, webSearch = s.permissions.toList().contains("network"))
        UsageTracker.add(settings, reply.inputTokens, reply.outputTokens)
        recordHistory("execute", s.name, if (reply.text != null) "ok" else "fail:${reply.error}")
        return reply.text ?: "Skill ${s.name} failed: ${reply.error}"
    }

    fun test(name: String): String {
        val out = execute(name, "")
        val ok = !out.startsWith("No skill") && !out.contains("failed")
        recordHistory("test", name, if (ok) "pass" else "fail")
        return (if (ok) "TEST PASS — " else "TEST FAIL — ") + out.take(600)
    }

    // Workshop: generate a declarative skill proposal from an objective using
    // the Responses API. Proposal lands DISABLED-ish under proposals/ and is
    // installed only via installFromProposal after owner approval.
    fun generateProposal(objective: String): String {
        val key = settings.openaiKey.trim()
        if (key.isBlank()) return "No OpenAI key configured for the workshop."
        if (UsageTracker.overBudget(settings)) return "Daily token budget reached; workshop skipped."
        val prompt = buildString {
            append("Design ONE declarative skill for an Android voice robot that fulfils this objective:\n")
            append(objective).append("\n\n")
            append("Available tools: ").append(KNOWN_TOOLS.joinToString(", ")).append("\n")
            append("Allowed permissions: ").append(KNOWN_PERMISSIONS.joinToString(", ")).append("\n")
            append("Reply with ONLY a JSON object (no prose): ")
            append("""{"name":"short-kebab-name","description":"one line","version":"1.0.0","tools":["..."],"permissions":["..."],"skillMd":"# name\\n## Instructions\\n...","workflowSteps":[{"id":"s1","type":"ai","prompt":"..."}]}""")
            append("\nSkillMd must be real operating instructions using only the listed tools. Workflow steps use types ai/memory_search/memory_note/task.")
        }
        val reply = ResponsesClient.ask(key,
            settings.responsesModel.trim().ifBlank { settings.openaiModel.trim() }, prompt)
        UsageTracker.add(settings, reply.inputTokens, reply.outputTokens)
        val text = reply.text ?: return "Workshop generation failed: ${reply.error}"
        val jsonText = text.substringAfter("{").let { "{$it" }
        val spec = try { JSONObject(jsonText.substringBeforeLast("}") + "}") } catch (e: Exception) {
            return "Workshop reply wasn't valid JSON; nothing installed."
        }
        val name = spec.optString("name").lowercase().replace(Regex("[^a-z0-9-]"), "-").trim('-')
        if (name.isBlank()) return "Workshop didn't return a usable skill name."
        if (find(name) != null) return "A skill named $name already exists."
        // validate tools/permissions against known sets (drop unknowns, report)
        val tools = spec.optJSONArray("tools") ?: JSONArray()
        val perms = spec.optJSONArray("permissions") ?: JSONArray()
        val dropped = mutableListOf<String>()
        val cleanTools = JSONArray()
        for (i in 0 until tools.length()) { val t = tools.optString(i); if (t in KNOWN_TOOLS) cleanTools.put(t) else dropped.add(t) }
        val cleanPerms = JSONArray()
        for (i in 0 until perms.length()) { val p = perms.optString(i); if (p in KNOWN_PERMISSIONS) cleanPerms.put(p) else dropped.add(p) }
        val dir = File(proposalsDir(), name).apply { mkdirs() }
        File(dir, "SKILL.md").writeText(spec.optString("skillMd", "# $name\n"))
        val manifest = JSONObject()
            .put("name", name).put("description", spec.optString("description"))
            .put("version", spec.optString("version", "1.0.0"))
            .put("tools", cleanTools).put("permissions", cleanPerms)
            .put("objective", objective.take(300))
            .put("generatedBy", "skill-workshop")
        val steps = spec.optJSONArray("workflowSteps")
        if (steps != null && steps.length() > 0) {
            val wf = workflows?.create(name, objective, steps.toString())
            if (wf != null) manifest.put("workflowId", wf.optString("id")).put("workflowName", wf.optString("name"))
        }
        File(dir, "skill.json").writeText(manifest.toString(2))
        setDisabled(name, true) // proposals never auto-enable
        recordHistory("propose", name, "awaiting approval")
        val extra = if (dropped.isNotEmpty()) " Dropped unknown: ${dropped.joinToString(", ")}." else ""
        return "Proposal ready: $name v${manifest.optString("version")} — ${manifest.optString("description")} " +
            "Permissions: ${(0 until cleanPerms.length()).map { cleanPerms.optString(it) }.joinToString(", ")}.$extra " +
            "It is NOT installed yet. Say 'install the $name skill' to approve, or test it first with skills_test."
    }

    companion object {
        val KNOWN_TOOLS = setOf(
            "express", "look", "look_at_screen", "check_view", "leave_message", "get_messages",
            "search_diary", "remember", "forget", "set_user_name", "set_hobby", "log_moment",
            "set_birthday", "set_reminder", "cancel_reminder", "get_weather", "set_location",
            "play_music", "play_radio", "play_sounds", "music", "now_playing", "music_sleep_timer",
            "change_volume", "set_greeting", "start_focus", "stop_focus", "go_to_sleep",
            "privacy_mode", "end_conversation", "turn_head", "find_screen", "aim_screen",
            "save_screen_spot", "meet_person", "agent_task_start", "agent_task_status",
            "agent_task_cancel", "memory_note", "memory_search", "memory_get", "memory_list",
            "memory_delete", "web_fetch", "research_start", "research_results",
            "context_status", "context_compact", "cron_add", "cron_list", "cron_delete",
            "cron_pause", "cron_resume", "cron_run", "cron_history", "heartbeat_status",
            "heartbeat_configure", "workflow_create", "workflow_list", "workflow_run",
            "workflow_status", "workflow_pause", "workflow_resume", "workflow_cancel", "workflow_delete"
        )
        val KNOWN_PERMISSIONS = setOf("network", "memory", "camera", "microphone", "speech", "files", "reminders", "music", "location")
    }
}

private fun JSONArray.toList(): List<String> = (0 until length()).map { optString(it) }
