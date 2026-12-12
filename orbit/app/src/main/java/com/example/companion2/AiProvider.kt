package com.example.companion2

import org.json.JSONObject

// The live conversation provider behind Orbit's face. GeminiLive (fallback) and
// OpenAIRealtime (default) both implement this: same callbacks into MainActivity
// (tools, camera looks, music, weather) and same state the eyes read
// (mood/caption/expression/voice level). Nothing here knows about a protocol.
interface AiProvider {
    @Volatile var status: String
    @Volatile var caption: String
    @Volatile var captionAt: Long

    val active: Boolean
    fun connectingFor(): Long
    fun mood(): Mood
    fun listeningGlide(now: Long = System.currentTimeMillis()): Float
    fun expression(): Pair<String, Float>?
    fun showExpression(name: String, ms: Int = MOVE_MS[name] ?: EXPRESSION_MS)

    fun voiceLevel(): Float
    fun speaking(): Boolean
    fun key(): String
    fun hasKey(): Boolean

    fun start(greet: String? = null, fromWakeWord: Boolean = false, fastEar: Boolean = true)
    fun prewarm()
    fun stop(why: String = TAP_HINT)
    fun tell(text: String): Boolean
    fun sayNow(pcm: ByteArray)
    fun hush()
    fun keepAlive()
    fun sendSound(sound: ByteArray, level: Float)

    @Volatile var onCommand: ((String, JSONObject) -> Unit)?
    @Volatile var onLook: ((Boolean, (ByteArray?) -> Unit) -> Unit)?
    @Volatile var onScreenPhoto: (((ByteArray?) -> Unit) -> Unit)?
    @Volatile var onMusic: ((String, JSONObject) -> String)?
    @Volatile var onWeather: ((String, JSONObject) -> String)?
    @Volatile var onRemindersChanged: (() -> Unit)?

    @Volatile var desk: DeskLink?
    @Volatile var extraContext: () -> String
    @Volatile var canLookDown: () -> Boolean
    @Volatile var presence: () -> String
    @Volatile var seesThem: () -> Boolean
    @Volatile var screenProblem: () -> String?
}
