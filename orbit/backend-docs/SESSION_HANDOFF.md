# SESSION_HANDOFF (2026-12-12 ~20:20)

## Read first (order): CONTRACT.md → BACKEND_MASTER_PLAN.md → FEATURE_REGISTRY.json →
CURRENT_STATE.md → this file. Then ACCEPTANCE_TESTS.md / DECISIONS.md / BLOCKERS.md.

## Where we are
- Phase 3 (OpenAI provider) implemented + installed; B0 baseline audit in progress.
- Git HEAD: 0b1c00b (build-repo orbit/). CI 49018006128 SUCCESS. APK sha256 53B42F46...19A3.
- Device: X6525 11017373C7006696, app running (pid 13879 at last check), PSS ~302MB active,
  battery 73% 34.5C. Key sealed + validated. Session reaches Listening on gpt-realtime-2.1.

## Immediate next step (first incomplete feature: B0-03)
Owner-voice retest after upsample fix: tap eyes → speak Darija → expect audible reply;
verify openaiTokensIn/Out > 0 and conversation_log.json gains Them/Orbit lines.
Then B0-04..09, B0-12, B0-13 with owner; B0-14 CPU via `top` sampling during convo.

## Hard rules learned (do not re-pay these costs)
- adb input text of a 164-char key corrupts it: type in 16-char chunks + verify masked length.
- run-as can cat prefs but writing /data/data via sh/tee fails; prefs injection needs app-side migration path.
- CI keystore generate path must be relative to workflow working-directory (orbit/).
- GA Realtime session.update rejects unknown params (error event surfaces on status line).
- Kotlin: no @Volatile on abstract interface members; no defaults on overrides (use interface overloads).
- Monitor loops: verify run id/repo once; treat 404 as fatal.

## Paths
- Source: tools/orbit-robot/source (sync to build-repo orbit/ before push; build-repo at
  archive/bono-ai-robot-prev-2026-12-12/build-repo). ADB: tools/android-platform-tools/adb.exe.
- Old app (key source, never print): ai.bono.robot shared_prefs/bono_config.xml api_key.
