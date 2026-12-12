# Test results (evidence-based)

## 2026-12-12 Phase 1 baseline
- CI: run 49004977466 conclusion=success (testDebugUnitTest + assembleDebug). APK 215362979 B sha256 F105923EBFBDC587ED2171ADFE4FF12F377A8DDD25AABB1C056C472FE4F87D20.
- Device: adb install Success; pidof 1084; topResumedActivity=io.github.dinosaurmike.orbit/.MainActivity.
- Visual: orbit1.png welcome + animated eyes; orbit3.png full-screen immersive face after Skip setup.
- Memory: dumpsys meminfo TOTAL PSS 153133 KB, RSS 279136 KB (debug build, welcome screen).
- NOT yet tested: voice conversation (needs Gemini key in settings), camera/mic live paths, wake word, face/gesture on-device, battery/thermal.

## 2026-12-12 Phase 3 install (no-key portion)
- CI 49012012539 success; install -r incompatible (ephemeral key) -> uninstall+install Success.
- Launch: pidof 6313, topResumedActivity MainActivity. PSS 155800 KB / RSS 271700 KB (baseline 153133/279136).
- UI: welcome->Skip->face; long-press settings; Device page StatusChecks "No OpenAI key yet (below)"; OpenAISetup rendered (model/voice fields prefilled, test disabled without key, warning text) - screenshots p3-6/p3-7.
- PENDING owner key: auth test #1, Darija/EN/AR convo, interruption, echo, wake-word-after-change, look vision + follow-up, tool call, Responses reasoning, disconnect/recovery, restart persistence, latency/cost/token totals, standalone.

## 2026-12-12 Phase 3 live (key + GA fix)
- Key source: old app prefs (ai.bono.robot bono_config.xml api_key, len 164). Typed via adb in one shot CORRUPTED it (401 Incorrect API key on device). Chunked 16-char typing + masked-length verify (164/164) fixed it. Host-side GET /v1/models with same key: OK, realtime models incl gpt-realtime-2.1 + 2.1-mini.
- Device Test button after chunked typing: "Key works. Realtime models: ... gpt-realtime-2.1" - PASS (test #1 auth).
- First live session (build 1c99c80) FAILED protocol: Unknown parameter session.audio.input.input_audio_transcription. Fixed in 999c1f9/b23ba44 (drop param + output_modalities=[audio]).
- Build 49015020481 SUCCESS; installed with persistent CI debug keystore (one-time uninstall). PSS check pending rerun.
- Live tap-to-talk after fix: status "Listening... (tap to end)" - GA session established PASS. Tokens 0 (no speech yet).
- PENDING owner voice: Darija convo, interruption/barge-in, echo, look vision, tool call, Responses, disconnect/recovery, restart persistence (key sealed survives restart - verify), latency/cost.

## 2026-12-12 B0 live voice (owner-present)
- B0-03 VERIFIED: owner spoke, heard spoken replies. Counters: openaiTokensIn=233355, openaiTokensOut=15077.
- B0-04 VERIFIED: Moroccan Darija conversation with audible replies (owner report).
- ConvoLog file empty at check time (writes on end/flush - to confirm in B3 migration).
- Pending owner quick tests: B0-05 interruption (talk over mid-reply), B0-08 look (show object), B0-09 tool (weather/reminder), B0-07 wake word.

## 2026-12-12 B1+B2 on device (build 49022615094, commit 9c65355)
- install -r Success (persistent CI key). PSS 246889 KB at face.
- Workspace seeded: ls files/workspace = AGENTS/BOOTSTRAP/HEARTBEAT/IDENTITY/LEARNING/MEMORY/SOUL/TOOLS/USER.md + 8 dirs. AGENTS.md head verified.
- Tap-to-talk: Listening (workspace instructions now loaded into OpenAI session).
- B2-01..10 VERIFIED (seed); B2-13 dynamic-edit behavior test pending owner edit; B1 core IMPLEMENTED (task execution via voice pending owner ask).
- B3 (MemoryDb) built in run 49024222553; artifact download slow - install when complete.

## 2026-12-12 B9+B11+B12+B13 builds
- 49031717946 FAILED (SkillRegistry maxByOrNull { it.name() }) -> fixed eb846e7 -> 49031945073 SUCCESS.
- 49032301777 FAILED (agent used before declaration) -> fixed bb1aa2a -> 49032559480 SUCCESS.
- Installed apkb1113b: install -r Success; launch pid 26407; tap-talk Listening (screenshot b1113-live.png, squinting listen mood); no FATAL/AndroidRuntime crash lines in logcat tail; PSS 251054 KB; battery 51% temp 38.4C.
- Voice-exercised backend tools (agent_task/cron/workflow/skills/status_report) still need an owner voice session to move IMPLEMENTED -> VERIFIED.
