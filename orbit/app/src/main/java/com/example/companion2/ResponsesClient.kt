package com.example.companion2

import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// OpenAI Responses API client: the reasoning/research path, separate from the
// realtime voice session so long tasks never block talking. Used by InnerLife
// homework now; the Agent Core (Phase 4) builds on ask().
object ResponsesClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
    private val JSON = "application/json".toMediaType()

    data class Reply(val text: String?, val inputTokens: Long, val outputTokens: Long, val error: String?, val sources: List<String> = emptyList())

    // One-shot text request. system may be blank; webSearch adds the hosted tool.
    fun ask(key: String, model: String, prompt: String, system: String = "", webSearch: Boolean = false): Reply {
        if (key.isBlank()) return Reply(null, 0, 0, "No OpenAI key")
        val body = JSONObject().put("model", model).put("input", prompt)
        if (system.isNotBlank()) body.put("instructions", system)
        if (webSearch) body.put("tools", JSONArray().put(JSONObject().put("type", "web_search")))
        val request = Request.Builder()
            .url("https://api.openai.com/v1/responses")
            .header("Authorization", "Bearer ${key.trim()}")
            .post(body.toString().toRequestBody(JSON))
            .build()
        return try {
            client.newCall(request).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e("Orbit", "Responses HTTP ${resp.code}: ${text.take(300)}")
                    return@use Reply(null, 0, 0, "HTTP ${resp.code}")
                }
                parse(JSONObject(text))
            }
        } catch (e: Exception) {
            Log.e("Orbit", "Responses failed", e)
            Reply(null, 0, 0, e.message ?: "network error")
        }
    }

    // A question about several photos (numbered in order), for ScreenFinder.
    fun askAboutPhotos(key: String, model: String, prompt: String, photos: List<ByteArray>): String? {
        if (key.isBlank()) return null
        val content = JSONArray()
        photos.forEachIndexed { i, photo ->
            content.put(JSONObject().put("type", "input_text").put("text", "Photo ${i + 1}:"))
            content.put(JSONObject().put("type", "input_image")
                .put("image_url", "data:image/jpeg;base64," + android.util.Base64.encodeToString(photo, android.util.Base64.NO_WRAP)))
        }
        content.put(JSONObject().put("type", "input_text").put("text", prompt))
        val body = JSONObject().put("model", model)
            .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val request = Request.Builder()
            .url("https://api.openai.com/v1/responses")
            .header("Authorization", "Bearer ${key.trim()}")
            .post(body.toString().toRequestBody(JSON))
            .build()
        return try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) { Log.e("Orbit", "Responses vision HTTP ${resp.code}"); return@use null }
                parse(JSONObject(resp.body?.string().orEmpty())).text
            }
        } catch (e: Exception) { Log.e("Orbit", "Responses vision failed", e); null }
    }

    private fun parse(root: JSONObject): Reply {
        val usage = root.optJSONObject("usage")
        val inTok = usage?.optLong("input_tokens", 0) ?: 0
        val outTok = usage?.optLong("output_tokens", 0) ?: 0
        val direct = root.optString("output_text")
        if (direct.isNotBlank()) return Reply(direct, inTok, outTok, null)
        val out = root.optJSONArray("output") ?: return Reply(null, inTok, outTok, "empty response")
        val sb = StringBuilder()
        val sources = LinkedHashSet<String>()
        for (i in 0 until out.length()) {
            val content = out.optJSONObject(i)?.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.optJSONObject(j)
                val t = part?.optString("text")
                if (!t.isNullOrBlank()) sb.append(t)
                val anns = part?.optJSONArray("annotations")
                if (anns != null) for (k in 0 until anns.length()) {
                    val a = anns.optJSONObject(k) ?: continue
                    if (a.optString("type") == "url_citation") {
                        val url = a.optString("url")
                        val title = a.optString("title")
                        if (url.isNotBlank()) sources.add(if (title.isNotBlank()) "$title — $url" else url)
                    }
                }
            }
        }
        val text = sb.toString().trim()
        return Reply(text.ifBlank { null }, inTok, outTok, if (text.isBlank()) "empty response" else null, sources.toList())
    }

    // Validates a key against GET /v1/models and reports the realtime-capable
    // models this account can see. Runs on the caller's thread.
    fun validate(key: String, done: (String) -> Unit) {
        if (key.isBlank()) { done("✗ No key entered"); return }
        try {
            val request = Request.Builder()
                .url("https://api.openai.com/v1/models")
                .header("Authorization", "Bearer ${key.trim()}")
                .get()
                .build()
            client.newCall(request).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    done("✗ HTTP ${resp.code}: ${text.take(160)}")
                    return@use
                }
                val data = JSONObject(text).optJSONArray("data")
                val ids = mutableListOf<String>()
                if (data != null) for (i in 0 until data.length()) {
                    data.optJSONObject(i)?.optString("id")?.let { if (it.contains("realtime")) ids.add(it) }
                }
                done("✓ Key works. Realtime models: ${if (ids.isEmpty()) "(none listed)" else ids.joinToString(", ")}")
            }
        } catch (e: Exception) {
            done("✗ ${e.message ?: "couldn't reach OpenAI"}")
        }
    }
}
