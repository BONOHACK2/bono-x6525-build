# BONO Orbit Robot — Technical Architecture Paper

Version: installed build = commit `bb1aa2a` (B11–B13 batch, installed 2026-12-12).
Repo state: `77369d9` (robustness batch) is committed but its build **failed and was
stopped at owner request — it is NOT on the device**. Sections below mark *[device]* vs
*[repo-only]* accordingly.

Target: Infinix Smart 8 X6525 · Android 13 (SDK 33) · ARM64 · 4 GB RAM · Mali GPU ·
720×1612 display. Single-module Kotlin/Jetpack Compose app, package
`io.github.dinosaurmike.orbit`, namespace `com.example.companion2`, 51 Kotlin files.

---

## 1. Layer model

```
┌──────────────────────────────────────────────────────────────────────┐
│ PRESENTATION (Compose)                                               │
│ MainActivity (host) · Face.kt (eyes) · EyeDrawing.kt · Expressions   │
│ Welcome.kt · SettingsScreen.kt · SettingsPages.kt · theme/           │
├──────────────────────────────────────────────────────────────────────┤
│ CONVERSATION PROVIDERS (AiProvider interface)                        │
│ OpenAIRealtime.kt  (default, GA WebSocket)                           │
│ GeminiLive.kt      (fallback, upstream, untouched wire format)       │
├──────────────────────────────────────────────────────────────────────┤
│ AGENT BACKEND (this project)                                         │
│ AgentCore · WorkflowEngine · Scheduler · SkillRegistry ·             │
│ LearningManager · StatusReport · ContextManager · InnerLife          │
├──────────────────────────────────────────────────────────────────────┤
│ STATE / PERSISTENCE                                                  │
│ Settings (SharedPreferences) · MemoryDb (SQLite+FTS4) ·              │
│ Workspace (Markdown/JSON files) · ConvoLog · SecretBox (Keystore)    │
├──────────────────────────────────────────────────────────────────────┤
│ SILICON / ANDROID                                                    │
│ CameraX · ML Kit · MediaPipe · Vosk/ONNX wake · AudioRecord/Track    │
│ BLE (neck) · DeskLink (UDP/TCP+EC crypto) · AlarmManager             │
└──────────────────────────────────────────────────────────────────────┘
```

Dependency rule (intended): presentation → providers → backend → state → platform.
Reality today: `MainActivity` is a god-object (1703 lines) that wires everything and
owns the camera pipelines, the 1 s UI loop, music/weather tool handlers, and the
Compose tree. The backend classes are independent and testable; the wiring is not.

## 2. File routing map (every Kotlin file)

### 2.1 Entry & presentation
| File | Lines | Role / routing |
|---|---|---|
| `MainActivity.kt` | 1703 | Single Activity (landscape, singleTask). Wires Settings→Workspace→MemoryDb→ContextManager→Scheduler→WorkflowEngine→SkillRegistry→LearningManager→provider. Owns CameraX (front analysis + MLKit face, back/front capture), the 1 s housekeeping loop (reminders, homework, music ducking, doze), voice-command handler, music/weather tool implementations. |
| `Face.kt` | 1150 | Eye composable + `FaceTracker` (gaze follows tracked face), `Mood` enum (IDLE/HEARING/LISTENING/THINKING/SPEAKING/DOZING), touch gestures (tap=talk, double-tap=sleep, long-press=settings, drag=pet). Reads provider state only via `AiProvider`. |
| `EyeDrawing.kt` | 678 | Canvas eye renderer: `EyeShape`, additive-glow strokes (`BlendMode.Plus`), blink/squint/glow parameters. Pure drawing, no state. |
| `Expressions.kt` | 420 | `Pose` (grow/squint/glow) + `IdleMove` behaviours (blink, wander, perk, yawn, startle) and named expression table (happy/nod/wink/… + `MOVE_MS`). |
| `Welcome.kt` | 190 | First-run setup pager (key setup, voice picker, permissions). Skippable → face. |
| `SettingsScreen.kt` | 1459 | Settings shell + tabs, `VoicePicker`, `KeySetup` (Gemini) and `OpenAISetup` (provider toggle, sealed key field, model/voice text fields, Test button via `ResponsesClient.validate`, token counters). |
| `SettingsPages.kt` | 1096 | Device page: `StatusChecks` (internet/key/camera/mic/neck/battery live checks), appliance/boot settings, crash report card, update card. |
| `ui/theme/{Color,Theme,Type}.kt` | 103 | Material3 theme tokens. |

### 2.2 Conversation providers
| File | Lines | Role / routing |
|---|---|---|
| `AiProvider.kt` | 57 | Interface: status/caption state, `mood()/expression()/voiceLevel()`, lifecycle `start/prewarm/stop/tell/sendSound`, callbacks `onCommand/onLook/onScreenPhoto/onMusic/onWeather`, injected refs `desk/extraContext/presence/seesThem`. Default-arg behaviour is expressed as concrete overloads (Kotlin forbids defaults on overrides). |
| `OpenAIRealtime.kt` | 1375 | **Default provider.** GA WebSocket `wss://api.openai.com/v1/realtime?model=…`, Bearer key + `OpenAI-Safety-Identifier`. `session.update` = `{type:realtime, output_modalities:[audio], instructions, audio:{input:{pcm24k, server_vad, transcription…}, output:{pcm24k, voice}}, tools:[…]}`. Handles `response.output_audio.delta` → `Speaker`, transcript deltas → caption/ConvoLog, `response.function_call_arguments.done` → `dispatchCall()`, barge-in via `input_audio_buffer.speech_started` → `Speaker.stop()` + `conversation.item.truncate` + `response.cancel`. Builds `instructions()` from personality + rules + memory + workspace files. |
| `GeminiLive.kt` | 1731 | Upstream fallback provider (unchanged wire format, now also implements `AiProvider`). Selected only when `settings.provider == "gemini"`. Holds rules constants (`TRUTHFUL`, `LANGUAGE_RULE`, `QUIET_RULES`, `PHOTO_RULES`) reused by OpenAI instructions. |
| `ResponsesClient.kt` | 132 | Stateless REST client `POST /v1/responses`: `ask()` (optional hosted `web_search`), `askAboutPhotos()`, `validate()` (GET /v1/models). Parses `output_text`, usage, and `url_citation` annotations into `Reply.sources`. Used by agent tasks, homework, diary, screen-finding. |
| `GeminiText.kt` | 97 | Legacy Gemini REST (homework/screen-finder when provider=gemini). |

Routing rule: `MainActivity` constructs exactly one provider from
`settings.provider` (`openai` default). Everything downstream sees only `AiProvider`.
No automatic provider switching at runtime; switching requires app restart.

### 2.3 Agent backend (the OpenClaw-inspired layer)
| File | Role |
|---|---|
| `AgentCore.kt` (236) | Persistent tasks: one JSON per task in `workspace/tasks/`. Background fixed pool (2) executes a bounded Responses pass (with web search) per task; cooperative cancellation flags; `RUNNING→PENDING` resume at init; budget + emergency-stop gates before start; writes `workspace/artifacts/<id>.md` incl. `## Sources`; token accounting via `UsageTracker` (same file). |
| `WorkflowEngine.kt` (255) | JSON workflow definitions (`workspace/workflows/<id>.json`) + checkpointed runs (`runs/<runId>.json` after *every* step). Step types: `ai`, `task` (Responses), `memory_search`, `memory_note`. `conditionContains` gating, per-step retry, pause/resume/cancel flags, `RUNNING→PENDING` recovery at init, artifact `workflow-<runId>.md`. |
| `Scheduler.kt` (239) | Cron engine: 5-field parser (`*`, lists, ranges, steps), next-run computation in `settings.cronZone` (default `Africa/Casablanca`), jobs persisted to `workspace/config/cron.json`, 20 s tick thread, **advance-nextRun-before-execute** (duplicate prevention), heartbeat cheap checks (no AI calls), `CronReceiver` + `AlarmManager` arm (exact if permitted, else inexact). Actions: `remind:…` → classic reminder system; `workflow:<id>` → WorkflowEngine; otherwise → AgentCore objective. |
| `SkillRegistry.kt` (296) | Skills = folders `workspace/skills/<name>/` with `SKILL.md` + `skill.json` manifest (tools/permissions/version/optional `workflowId`). Discovery, search, info, read, enable/disable (`config/skills.json`), remove→`.trash`, `installFromProposal`, `rollback` from trash, `health()` validation against known tool/permission sets. Execute = linked workflow run, else one Responses pass with SKILL.md as system instructions. |
| `LearningManager.kt` (103) | Lessons = `procedural` MemoryDb rows (`LESSON: …`, source=agent) mirrored into `workspace/LEARNING.md`. `recordFromTask` on task DONE, `learn_note`/`what_learned`/`forget_lesson` tools. Also hosts `StatusReport.build()` (B13): live snapshot assembled from runtime objects + BatteryManager/PowerManager — every number sourced, none invented. |
| `ContextManager.kt` (103) | Token estimation (~chars/3.5), budget (`settings.contextBudgetTokens`, default 24000), auto-compact at 75% (from cumulative `response.done` usage), manual `context_compact`. Compaction = deterministic extractive summary → `workspace/memory/compactions/<stamp>.md|.json` + mirror line in `MEMORY.md`; `latestSummary()` is injected into the *next* session's instructions. Realtime sessions cannot be compacted server-side mid-call (documented limitation). |
| `InnerLife.kt` (83) | Upstream daily "homework" (learn one hobby fact/day via text model; provider-aware since Phase 3: Responses+web_search on OpenAI, GeminiText on fallback). |

### 2.4 State & workspace
| File | Role |
|---|---|
| `Settings.kt` (642) | SharedPreferences `companion_settings` with Compose-observable delegates. Holds personality, voice, userName, legacy memory lines, journal, reminders list, all feature toggles, token counters, provider/model/voice/budget fields, `langLock` *[repo-only, see §7]*. Secret prefs via `SecretBox`. |
| `SecretBox.kt` (58) | AndroidKeyStore AES-256-GCM sealing (`v1:<iv>:<cipher>`, alias `orbit_secrets`). Legacy plaintext values migrate to sealed on first read. |
| `MemoryDb.kt` (140) | SQLite `bono_memory.db`: `memories(id,kind,text,source,confidence,importance,created_at,updated_at)` + FTS4 index with insert/delete/update triggers. Kinds: fact/preference/episodic/task/procedural. Dedupe-on-add, ranked search (FTS + importance + recency), top-k retrieval. One-time legacy import from Settings notes. |
| `Workspace.kt` (144) | `filesDir/workspace/` manager. Seeds (never overwrites) `AGENTS/SOUL/USER/IDENTITY/MEMORY/TOOLS/HEARTBEAT/BOOTSTRAP/LEARNING.md` + dirs `memory/sessions/tasks/workflows/skills/artifacts/logs/config`. `contextForInstructions()` loads IDENTITY+AGENTS+SOUL (capped) fresh per session. Daily memory appends to `memory/YYYY-MM-DD.md`. |
| `ConvoLog.kt` (140) | JSON conversation diary (`files/conversation_log.json`): heard/said/tool/photo/note lines. |
| `CrashReport.kt` (38) | Last-crash text file shown in settings. |

### 2.5 Hardware & platform (mostly upstream, preserved)
| File | Role |
|---|---|
| `Audio.kt` (233) | `Microphone` (AudioRecord 16 kHz mono, AEC+NS, 50 ms chunks + RMS level) and `Speaker` (AudioTrack 24 kHz, generation-counter queue flush = instant barge-in stop, call-mode echo path, loudness queue for lip-sync). |
| `OrbitAudio.kt` (566) | Higher-level playback orchestration, ducking, chimes integration. |
| `Sounds.kt` (249) | Procedural UI sounds. |
| `WakeWord.kt` (315) + `OrbitEar.kt` (112) | Local wake-word: Vosk model (downloaded to `filesDir/vosk`) + custom ONNX embedding ear (~70 ms), `onMaybe` (prewarm/duck/perk) and `onHeard` callbacks, owner-voice gating data. |
| `VoiceSamples.kt` (415) / `VoiceTraining.kt` (123) / `VoiceDirection.kt` (243) | Voice enrollment (`filesDir/my_voice`), cached wake replies (PCM in `filesDir/wake_replies`), voice-direction heuristics. Note: samples are Gemini-generated — key handling patched in Phase 3 to use the Gemini key explicitly. |
| `Face.kt` tracker parts + `People.kt` (172) | ML Kit face detection in MainActivity analysis; MediaPipe face-embedder model (downloaded) for known-people recognition, embeddings stored in prefs `people`. |
| `Gestures.kt` (78) | MediaPipe gesture recognizer (downloaded `.task`), 2-consecutive-frame confirmation, ~3 Hz duty cycle. |
| `Models.kt` (48) | Download-on-first-use helper into `filesDir/models` with progress. |
| `Neck.kt` (898) | Bluetooth LE servo neck: pose engine, face-follow, screen-finding aim, gesture tilt synced to provider mood/expression. |
| `DeskLink.kt` (465) + `AgentNews.kt` (132) + `ScreenFinder.kt` (139) | Desktop bridge: UDP discovery + TCP with EC keypair crypto (`DeskCrypto`) to Orbit Desk on the owner's PC; PC agent news events delivered on return; screen-photo capture (MediaProjection or Desk screenshot) feeding `look_at_screen`. **This is the only MCP-adjacent surface (desktop-side); there is no MCP client in the Android app.** |
| `MusicControl.kt` (496) / `MusicListener` (service) / `SpotifyConnect.kt` (292) / `MusicSense.kt` (123) | Media-session control, notification listener for playback state, Spotify OAuth connect. |
| `Weather.kt` (320) | Open-Meteo weather (saved town + geocode), morning greeting line. |
| `DayCalendar.kt` (74) | Phone calendar reader (permission-gated). |
| `Heat.kt` (46) | Thermal watcher used to defer homework. |
| `BootStart.kt` (24) | BOOT_COMPLETED/QUICKBOOT receiver → opens app if appliance mode on. |
| `Updates.kt` (60) | GitHub release check (upstream Orbit releases). |

## 3. Runtime data flows

### 3.1 Voice turn (the hot path)
```
Mic 16kHz/50ms ─▶ MainActivity ─▶ provider.sendSound()
  ├─ OpenAI: upsample 16k→24k (branch-local; mic/Vosk stay 16k)
  │          └▶ input_audio_buffer.append (base64) ──▶ wss api.openai.com/v1/realtime
  └─ Gemini: realtimeInput.audio (native 16k)
Server VAD speech_started ─▶ speaker.stop() + conversation.item.truncate + response.cancel
response.output_audio.delta ─▶ Speaker.play() (24k, generation-guarded queue)
transcript deltas ─▶ caption (Face.kt) + ConvoLog + in-memory transcript
response.done(usage) ─▶ UsageTracker.add() → lifetime + today counters → auto-compact check
```
Turn-taking is server-side (GA `server_vad`). Our client additionally gates sending
while speaking when `allowInterrupt=false` (echo guard) and holds ≤5 s of early audio
while connecting.

### 3.2 Function calling (single dispatcher, two dialects)
Both providers converge on the same handler surface in MainActivity
(`onCommand/onWeather/onMusic/onLook/onScreenPhoto`). Gemini dialect:
`toolCall.functionCalls[]` → `functionResponses`. OpenAI dialect:
`response.function_call_arguments.done` → `conversation.item.create(function_call_output)`
+ `response.create` (except silent tools: express/memory writes resume=false).
Async tools (weather/music/look/turn_head/agent tasks) answer from worker threads so
speech never blocks. **This dual-dialect dispatcher is the single most valuable
structure in the backend** — new tools register once in `toolDeclarations()` +
one `dispatchCall` branch.

### 3.3 Agent task (background, survives conversation)
Voice → `agent_task_start` → AgentCore JSON task → pool thread →
`ResponsesClient.ask(model, prompt, webSearch=true)` → artifact
`workspace/artifacts/<id>.md` (+`## Sources` from url_citations) → task DONE →
`LearningManager.recordFromTask()`. Restart: `init()` flips RUNNING→PENDING and resubmits.
Conversation continues meanwhile (separate threads, no shared lock with audio path).

### 3.4 Workflow run
`workflow_run` → WorkflowEngine executes steps sequentially; **checkpoint after every
step** (`runs/<runId>.json`: stepIndex/outputs/log/state). Pause = flag checked between
steps; cancel = flag + state; resume re-submits from checkpoint. Cron action
`workflow:<id>` starts runs unattended.

### 3.5 Cron/heartbeat
Scheduler thread (20 s) + AlarmManager one-shot for next due job.
Tick order: due-jobs (advance nextRun **first** → dedupe) → heartbeat (cheap local
checks only, writes daily-memory line) → autonomy≥2 resumes oldest PENDING task.
Emergency stop (`settings.emergencyStop`) blocks new starts in AgentCore + Scheduler.

### 3.6 Memory & context assembly (per session, at `instructions()` build)
```
1. personality (Settings) + TRUTHFUL/LANGUAGE_RULE/QUIET_RULES constants
2. date/time, expression rules, tool-silence rule, weather/vision/screen rules
3. pending reminders list (Settings)
4. memory: MemoryDb.recent(12) top-k [device build] — NOT the whole DB
5. friendship/moments/diary(takeLast 8)/journal summaries (Settings)
6. workspace files: IDENTITY+AGENTS+SOUL (capped)  [B2]
7. latest compaction summary                      [B4]
8. extraContext() — people/calendar/music facts from MainActivity
```
Everything is rebuilt **per session start**, never per turn. In-session learning
(memory_note/remember) affects *future* sessions, not the live one — by design of the
Realtime API (instructions are a session property).

## 4. Threading model
- **Main/UI thread**: Compose, face rendering (60 fps target), touch.
- **Mic thread** (`Audio.kt`): AudioRecord loop → 50 ms callbacks.
- **Speaker executor**: single-thread playback queue (generation flush for barge-in).
- **OkHttp WebSocket threads**: provider events; audio appends never block UI.
- **Agent/workflow pools** (2 threads each): Responses calls, file IO.
- **Scheduler thread** (20 s loop) + alarm receiver (main thread, brief).
- **Camera executor**: CameraX analysis (KEEP_ONLY_LATEST backpressure).
No coroutines in the backend (upstream style is threads + volatiles); the 1 s
housekeeping loop in MainActivity is a coroutine only by inheritance.

## 5. Persistence map (what survives what)
| Store | Location | Survives restart | Survives install -r | Survives uninstall |
|---|---|---|---|---|
| Settings + sealed keys | `shared_prefs/companion_settings.xml` | ✓ | ✓ | ✗ |
| MemoryDb (SQLite+FTS4) | `databases/bono_memory.db` | ✓ | ✓ | ✗ |
| Workspace (md/json/tasks/workflows/skills) | `files/workspace/` | ✓ | ✓ | ✗ |
| ConvoLog | `files/conversation_log.json` | ✓ | ✓ | ✗ |
| Downloaded models (Vosk/MediaPipe/ONNX cache) | `files/vosk`, `files/models` | ✓ | ✓ | ✗ (re-download) |
| Transcript tails *[repo-only]* | `workspace/sessions/` | ✓ | ✓ | ✗ |

Signing: persistent CI debug keystore cached in GitHub Actions
(`orbit/ci-keys/debug.keystore`, cache key `orbit-debug-keystore-v1`) — every CI build
signs identically, so `install -r` preserves all of the above. (Adopted once via a
single uninstall on 2026-12-12.)

## 6. OpenClaw mapping — borrowed vs adapted vs absent
| OpenClaw concept | Here | Verdict |
|---|---|---|
| Workspace files (AGENTS/SOUL/USER/IDENTITY/MEMORY…) | `Workspace.kt` seeds same-named files; loaded per session | **Adapted** (files are real inputs, not just docs) |
| Memory (daily notes + curated MEMORY.md) | Daily files + MemoryDb top-k retrieval + MEMORY.md mirror | **Adapted** (SQLite where OpenClaw uses files+search) |
| Skills (SKILL.md) | `SkillRegistry` parses SKILL.md + `skill.json` manifest; execution = workflow or instructed Responses pass | **Adapted** (declarative only — no code execution, by design) |
| Cron/heartbeat | `Scheduler` (JSON jobs, cron parser, AlarmManager) + heartbeat cheap checks | **Adapted** (Android constraints: Doze/XOS may defer; documented) |
| Sessions/subagents | AgentCore background tasks separate from voice session; persisted + resumable | **Adapted** (threads+files instead of processes) |
| Context compaction | Extractive summaries persisted; injected next session; GA Realtime has no mid-session compaction endpoint | **Adapted honestly** (not equivalent to OpenClaw's in-session compaction) |
| Tools/MCP | Function calling via both providers; MCP exists only desktop-side via DeskLink | **Partial** (no in-app MCP client) |
| Gateway/daemon model | Single app process + BootStart receiver + alarm receiver | **Different** (Android forbids the OpenClaw daemon shape) |

## 7. Known structural weaknesses (honest list)
1. **`MainActivity` god-object** (1703 lines): camera, wiring, tools, loop. Any provider
   change touches it. Extraction path: `CameraPipeline`, `ToolHandlers`, `HousekeepingLoop`.
2. **`set_language` / `langLock`** *[repo-only, build failed, NOT installed]*: a shortcut —
   OpenClaw-style would be *regenerating instructions from session state* (USER.md preference
   written by a memory tool, applied next session) rather than a dedicated lock + live
   `session.update`. Owner rejected the shortcut; treat that commit as quarantined.
3. **Session fragility**: idle-end at 30 s (device build), reconnect capped at 3 tries,
   no `wantsSession` intent flag — all fixed in the quarantined batch, not yet rebuilt.
4. **Instruction bloat**: diary(8→20 in device build) + moments + journal + workspace +
   notes can reach ~6–8k chars before the first turn; hurts first-audio latency and
   per-session input cost. Top-k memory (B3) mitigates only the memory slice.
5. **Context continuity**: live-session transcript is memory-only; across sessions only
   diary lines + compaction summaries survive (device build). Raw-transcript persistence
   exists only in the quarantined batch.
6. **No in-app MCP client**; DeskLink is a bespoke EC-crypto protocol, not MCP wire format.
7. **Scheduler precision**: in-process tick dies with the process; exact alarms need the
   user-granted permission and XOS battery saver may still defer. No WorkManager yet.
8. **PSS 250–300 MB active** (camera+models+Compose): acceptable on 4 GB, but every new
   subsystem must justify its resident cost (B14).

## 8. Cost/latency levers already present
- `UsageTracker`: lifetime + per-day token counters; `dailyTokenBudget` hard gate in AgentCore.
- `responsesModel` routing: cheap model for background work, full model for voice.
- Top-k memory retrieval instead of whole-DB injection; capped workspace context.
- Responses image inputs downscaled before upload *[repo-only]*; local tools preferred —
  time/skills/status/reminders never call the API.
- Idle disconnect (`quietTimeout`) ends paid sessions; heartbeat does zero AI calls.

## 9. Where to change what (routing cheat-sheet)
| I want to change… | Edit |
|---|---|
| Personality / default behaviour | Settings UI (`personality`) + `workspace/SOUL.md` |
| Operational rules for the agent | `workspace/AGENTS.md` (live, no rebuild) |
| Voice model / voice / provider | Settings → Device → OpenAI (`openaiModel`, `openaiVoice`, `provider`) |
| Background-task model | Settings `responsesModel` (blank = voice model) |
| A voice tool | `OpenAIRealtime.toolDeclarations()` + `dispatchCall()` (+ GeminiLive mirror if fallback must keep parity) |
| Memory behaviour | `MemoryDb.kt` (schema/search) + `memory_*` tools |
| Compaction policy | `ContextManager.kt` + `settings.contextBudgetTokens` |
| Schedules | `Scheduler.kt` + `workspace/config/cron.json` (or voice `cron_add`) |
| Workflow steps | `WorkflowEngine.runStep()` |
| Skills/workshop | `SkillRegistry.kt` (+ `workspace/skills/`) |
| Eyes/face | `Face.kt` / `EyeDrawing.kt` / `Expressions.kt` — **off-limits without approval** |
