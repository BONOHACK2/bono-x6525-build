# LATENCY TRACES (R0 instrumentation)

Code: LatencyTracker.kt (monotonic elapsedRealtime, correlation ids:
provider call id = session, turn id t<n>, tool names). Gated by settings.diagOn
(default on). Output: Logcat ORBITLATENCY + workspace/logs/latency-<date>.log.
Events: connect_start (includes instructionsChars + tool count!), session.created,
session.updated, speech_started/stopped, response_created, first_audio_delta
(sinceRespMs), tool_call, tool_output_sent, response_done.
Status: CODE WRITTEN, NOT BUILT (owner stopped builds 2026-12-12). Next build must be
a single diagnostics build, then VOICE-01 traces on device:
turns: normal Q, interruption, camera look. Publish medians per stage; localize delay
before any fix (Gate A exit criterion).


## Measured 2026-12-12 (guided session, diagnostics build 49037792100... actually apkdiag2/377b2ed)
- Session: instructionsChars=6391, tools=79 (connect_start event)
- 46 turns in ~4 min (incl. ambient TV/room triggers)
- Endpointing speech_stopped→response_created: median 37ms, min 3ms, max 700ms (n=46) — VAD is NOT the bottleneck
- TTFA response_created→first_audio_delta: median 931ms (627/692/840/1022/1190), one cold outlier 7397ms (first turn t10)
- Only 6/46 turns produced audio — REG-11 silent-turn bug (express ends response, no resume)
- Tool dispatch local cost: tool_call→tool_output_sent 1-3ms (express) — local execution is NOT the delay
- Provider errors: 2x "Cancellation failed: no active response found" (REG-12)
- Tokens today reached 608875 (cumulative In 906423) — ambient turns + 79 tool schemas + 6391-char instructions (REG-02)
Conclusion: 30s perception = silent dead turns (REG-11) + 30s quiet session-end/cold restart (REG-01) + ambient-turn waste (REG-02). NOT microphone, NOT endpointing, NOT local tool execution.


## Post-fix guided session (2026-12-12 23:33+, build 377b2ed)
- Owner report: replies lighter/faster ✓ (subjective) — tokens today 608875→714845 during session
- Turns with audio: 17 (log cumulative incl. pre-fix turns; post-fix segment t10+ shows audio on most real turns)
- TTFA median 899ms (n=17 incl. pre-fix), endpointing median 37ms — local pipeline is NOT the bottleneck
- look turn: capture+upload 459ms ✓, but ZERO audio after result (REG-14)
- go_to_sleep called by model 2x → session resets (REG-15)
- transcript capture broken by REG-13 (wrong GA key removed instead of corrected)
Fixes written (unbuilt): REG-13 correct transcription key; REG-14 look speak-now instructions; REG-11/12 already in this build.
