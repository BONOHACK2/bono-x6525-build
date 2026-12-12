package com.example.companion2

import org.json.JSONObject

// The live conversation provider behind Orbit's face. GeminiLive (fallback) and
// OpenAIRealtime (default) both implement this: same callbacks into MainActivity
// (tools, camera looks, music, weather) and same state the eyes read
// (mood/caption/expression/voice level). Nothing here knows about a protocol.
interface AiProvider {
    var status: String
    var caption: String
    var captionAt: Long

    val active: Boolean
    fun connectingFor(): Long
    fun mood(): Mood
    fun listeningGlide(now: Long): Float
    fun expression(): Pair<String, Float>?
    fun showExpression(name: String, ms: Int)

    fun voiceLevel(): Float
    fun speaking(): Boolean
    fun key(): String
    fun hasKey(): Boolean

    fun start(greet: String?, fromWakeWord: Boolean, fastEar: Boolean)
    fun prewarm()
    fun stop(why: String)
    fun tell(text: String): Boolean
    fun sayNow(pcm: ByteArray)
    fun hush()
    fun keepAlive()
    fun sendSound(sound: ByteArray, level: Float)

    var onCommand: ((String, JSONObject) -> Unit)?
    var onLook: ((Boolean, (ByteArray?) -> Unit) -> Unit)?
    var onScreenPhoto: (((ByteArray?) -> Unit) -> Unit)?
    var onMusic: ((String, JSONObject) -> String)?
    var onWeather: ((String, JSONObject) -> String)?
    var onRemindersChanged: (() -> Unit)?

    var desk: DeskLink?
    var extraContext: () -> String
    var canLookDown: () -> Boolean
    var presence: () -> String
    var seesThem: () -> Boolean
    var screenProblem: () -> String?

    // Convenience overloads (the abstract forms above carry no defaults, as
    // Kotlin forbids defaults on overrides): callers may omit the arguments.
    fun listeningGlide(): Float = listeningGlide(System.currentTimeMillis())
    fun showExpression(name: String) = showExpression(name, MOVE_MS[name] ?: EXPRESSION_MS)
    fun start() = start(null, false, true)
    fun start(greet: String?) = start(greet, false, true)
    fun start(fromWakeWord: Boolean, fastEar: Boolean) = start(null, fromWakeWord, fastEar)
    fun stop() = stop(TAP_HINT)
}
