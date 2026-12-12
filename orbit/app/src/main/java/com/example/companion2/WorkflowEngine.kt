package com.example.companion2

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

// Persistent multi-step workflows (B8). Definitions are JSON files in
// workspace/workflows/<id>.json; each run is checkpointed to
// workspace/workflows/runs/<runId>.json after every step, so pause/resume/
// restart recovery work by re-reading the run file. Steps: "ai" (Responses),
// "memory_search", "memory_note", "task" (delegates to AgentCore objectives).
// Sequential execution; conditions are simple "key contains text" checks on
// the previous step output (enough for research/compare flows).
class WorkflowEngine(
    private val workspace: Workspace,
    private val settings: Settings,
    private val memoryDb: MemoryDb?
) {
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "workflow-worker") }
    private val cancelled = mutableMapOf<String, AtomicBoolean>()
    private val paused = mutableMapOf<String, AtomicBoolean>()

    @Volatile var onWorkflowEvent: ((JSONObject) -> Unit)? = null

    private fun defsDir(): File = File(workspace.dir, "workflows").apply { mkdirs() }
    private fun runsDir(): File = File(defsDir(), "runs").apply { mkdirs() }
    private fun defFile(id: String): File = File(defsDir(), "$id.json")
    private fun runFile(id: String): File = File(runsDir(), "$id.json")

    fun create(name: String, objective: String, stepsJson: String): JSONObject {
        val steps = try { JSONArray(stepsJson) } catch (e: Exception) { JSONArray() }
        val o = JSONObject()
            .put("id", UUID.randomUUID().toString().take(8))
            .put("name", name.take(80))
            .put("objective", objective.take(500))
            .put("steps", steps)
            .put("vars", JSONObject())
            .put("permissions", JSONArray().put("network").put("memory"))
            .put("retry", 1)
            .put("createdAt", System.currentTimeMillis())
        if (steps.length() == 0) {
            val arr = JSONArray()
                .put(JSONObject().put("id", "s1").put("type", "ai").put("prompt", objective))
            o.put("steps", arr)
        }
        defFile(o.getString("id")).writeText(o.toString(2))
        return o
    }

    fun listDefs(): List<JSONObject> = defsDir().listFiles()?.filter { it.extension == "json" }
        ?.mapNotNull { try { JSONObject(it.readText()) } catch (e: Exception) { null } }
        ?.sortedByDescending { it.optLong("createdAt") } ?: emptyList()

    fun describe(): String {
        val defs = listDefs()
        if (defs.isEmpty()) return "No workflows yet. Ask me to create one, e.g. a daily research workflow."
        return defs.joinToString("\n") { o ->
            "- [${o.optString("id")}] ${o.optString("name")} · ${o.optJSONArray("steps")?.length() ?: 0} steps · ${o.optString("objective").take(100)}"
        }
    }

    fun delete(idPrefix: String): Boolean {
        val f = listDefs().firstOrNull { it.optString("id").startsWith(idPrefix) } ?: return false
        return defFile(f.optString("id")).delete()
    }

    fun startRun(defIdPrefix: String): JSONObject? {
        val def = listDefs().firstOrNull { it.optString("id").startsWith(defIdPrefix) } ?: return null
        val run = JSONObject()
            .put("runId", UUID.randomUUID().toString().take(8))
            .put("defId", def.optString("id"))
            .put("name", def.optString("name"))
            .put("state", "PENDING")
            .put("stepIndex", 0)
            .put("outputs", JSONObject())
            .put("log", JSONArray())
            .put("startedAt", System.currentTimeMillis())
            .put("updatedAt", System.currentTimeMillis())
        saveRun(run)
        submit(run)
        return run
    }

    private fun saveRun(run: JSONObject) {
        run.put("updatedAt", System.currentTimeMillis())
        try { runFile(run.getString("runId")).writeText(run.toString(2)) } catch (e: Exception) { Log.w("Orbit", "run save", e) }
        try { onWorkflowEvent?.invoke(JSONObject(run.toString())) } catch (e: Exception) { }
    }

    private fun loadRun(runId: String): JSONObject? =
        trySteal { JSONObject(runFile(runId).readText()) }

    private inline fun <T> trySteal(block: () -> T): T? = try { block() } catch (e: Exception) { null }

    fun loadRunByPrefix(prefix: String): JSONObject? =
        runsDir().listFiles()?.filter { it.extension == "json" }
            ?.mapNotNull { trySteal { JSONObject(it.readText()) } }
            ?.firstOrNull { it.optString("runId").startsWith(prefix) }

    fun pause(runIdPrefix: String): Boolean {
        val run = loadRunByPrefix(runIdPrefix) ?: return false
        paused.getOrPut(run.getString("runId")) { AtomicBoolean(false) }.set(true)
        run.put("state", "PAUSED"); saveRun(run); return true
    }

    fun resume(runIdPrefix: String): Boolean {
        val run = loadRunByPrefix(runIdPrefix) ?: return false
        paused[run.getString("runId")]?.set(false)
        submit(run)
        return true
    }

    fun cancel(runIdPrefix: String): Boolean {
        val run = loadRunByPrefix(runIdPrefix) ?: return false
        cancelled.getOrPut(run.getString("runId")) { AtomicBoolean(false) }.set(true)
        paused[run.getString("runId")]?.set(false)
        run.put("state", "CANCELLED"); saveRun(run); return true
    }

    fun statusText(which: String): String {
        val run = (if (which.isBlank()) latestRun() else loadRunByPrefix(which))
            ?: return "No such workflow run."
        val def = listDefs().firstOrNull { it.optString("id") == run.optString("defId") }
        val total = def?.optJSONArray("steps")?.length() ?: 0
        return "Workflow '${run.optString("name")}' run ${run.optString("runId")} [${run.optString("state")}] " +
            "step ${run.optInt("stepIndex")}/$total. Last output: ${run.optString("lastOutput").take(300)}"
    }

    private fun latestRun(): JSONObject? = runsDir().listFiles()?.filter { it.extension == "json" }
        ?.mapNotNull { trySteal { JSONObject(it.readText()) } }
        ?.maxByOrNull { it.optLong("updatedAt") }

    private fun submit(run: JSONObject) {
        val runId = run.getString("runId")
        val cancelFlag = cancelled.getOrPut(runId) { AtomicBoolean(false) }
        val pauseFlag = paused.getOrPut(runId) { AtomicBoolean(false) }
        pool.execute { execute(runId, cancelFlag, pauseFlag) }
    }

    fun init() {
        // Recovery: RUNNING runs from a previous process go back to PENDING and resume.
        runsDir().listFiles()?.filter { it.extension == "json" }?.forEach { f ->
            val run = trySteal { JSONObject(f.readText()) } ?: return@forEach
            when (run.optString("state")) {
                "RUNNING" -> { run.put("state", "PENDING"); saveRun(run); submit(run) }
                "PENDING" -> submit(run)
            }
        }
    }

    private fun execute(runId: String, cancelFlag: AtomicBoolean, pauseFlag: AtomicBoolean) {
        var run = loadRun(runId) ?: return
        val def = listDefs().firstOrNull { it.optString("id") == run.optString("defId") }
        if (def == null) { run.put("state", "FAILED"); saveRun(run); return }
        val steps = def.optJSONArray("steps") ?: JSONArray()
        run.put("state", "RUNNING"); saveRun(run)
        var lastOutput = ""
        var idx = run.optInt("stepIndex")
        while (idx < steps.length()) {
            if (cancelFlag.get()) { run.put("state", "CANCELLED"); saveRun(run); return }
            while (pauseFlag.get()) {
                run.put("state", "PAUSED"); saveRun(run)
                try { Thread.sleep(1000) } catch (e: Exception) { return }
                if (cancelFlag.get()) { run.put("state", "CANCELLED"); saveRun(run); return }
            }
            run.put("state", "RUNNING")
            val step = steps.optJSONObject(idx) ?: JSONObject()
            try {
                val cond = step.optString("conditionContains")
                if (cond.isNotBlank() && !lastOutput.contains(cond, ignoreCase = true)) {
                    run.optJSONArray("log")?.put(JSONObject().put("step", step.optString("id"))
                        .put("at", System.currentTimeMillis()).put("note", "skipped: condition not met"))
                    idx++; run.put("stepIndex", idx); saveRun(run); continue
                }
                lastOutput = runStep(step, lastOutput, run)
                run.optJSONObject("outputs")?.put(step.optString("id", "s$idx"), lastOutput.take(2000))
                run.put("lastOutput", lastOutput.take(500))
                run.optJSONArray("log")?.put(JSONObject().put("step", step.optString("id"))
                    .put("at", System.currentTimeMillis()).put("ok", true))
            } catch (e: Exception) {
                Log.e("Orbit", "workflow step failed", e)
                val retries = step.optInt("retry", def.optInt("retry", 1))
                val tries = run.optInt("stepTries")
                if (tries < retries) {
                    run.put("stepTries", tries + 1)
                    saveRun(run)
                    continue
                }
                run.put("state", "FAILED").put("error", "${step.optString("id")}: ${e.message}")
                saveRun(run); return
            }
            run.put("stepTries", 0)
            idx++
            run.put("stepIndex", idx)
            saveRun(run)
        }
        run.put("state", "DONE").put("finishedAt", System.currentTimeMillis())
        saveRun(run)
        try {
            val artDir = File(workspace.dir, "artifacts").apply { mkdirs() }
            val outs = run.optJSONObject("outputs") ?: JSONObject()
            val sb = StringBuilder("# Workflow ${run.optString("name")} (${run.optString("runId")})\n\nObjective: ${def.optString("objective")}\n")
            outs.keys().forEach { k -> sb.append("\n## Step $k\n").append(outs.optString(k)).append("\n") }
            File(artDir, "workflow-${run.optString("runId")}.md").writeText(sb.toString())
        } catch (e: Exception) { Log.w("Orbit", "workflow artifact", e) }
    }

    private fun runStep(step: JSONObject, prev: String, run: JSONObject): String {
        val type = step.optString("type", "ai")
        return when (type) {
            "memory_search" -> {
                val hits = memoryDb?.search(step.optString("query", prev), 6).orEmpty()
                if (hits.isEmpty()) "(no memories found)" else hits.joinToString("\n") { "- ${it.text}" }
            }
            "memory_note" -> {
                val text = step.optString("text", prev).trim()
                if (text.isNotBlank()) {
                    memoryDb?.add("procedural", text, "agent")
                    workspace.appendTodayMemory(text)
                }
                "saved: ${text.take(200)}"
            }
            "task" -> {
                // Delegated objective run synchronously through Responses (bounded by caller patience)
                val key = settings.openaiKey.trim()
                if (key.isBlank()) throw IllegalStateException("no OpenAI key")
                val prompt = step.optString("prompt", prev)
                val reply = ResponsesClient.ask(key,
                    settings.responsesModel.trim().ifBlank { settings.openaiModel.trim() },
                    prompt, webSearch = step.optBoolean("webSearch", true))
                UsageTracker.add(settings, reply.inputTokens, reply.outputTokens)
                reply.text ?: throw IllegalStateException(reply.error ?: "empty result")
            }
            else -> { // "ai"
                val key = settings.openaiKey.trim()
                if (key.isBlank()) throw IllegalStateException("no OpenAI key")
                val prompt = buildString {
                    append("Workflow: ").append(run.optString("name")).append("\n")
                    append(step.optString("prompt", "Continue the workflow."))
                    if (prev.isNotBlank()) append("\n\nPrevious step output:\n").append(prev.take(3000))
                }
                val reply = ResponsesClient.ask(key,
                    settings.responsesModel.trim().ifBlank { settings.openaiModel.trim() },
                    prompt, webSearch = step.optBoolean("webSearch", false))
                UsageTracker.add(settings, reply.inputTokens, reply.outputTokens)
                reply.text ?: throw IllegalStateException(reply.error ?: "empty result")
            }
        }
    }
}
