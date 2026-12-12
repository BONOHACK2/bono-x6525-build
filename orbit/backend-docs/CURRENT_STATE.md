# CURRENT_STATE (updated 2026-12-12 ~20:20)

## Device / build
- Device: Infinix X6525 (11017373C7006696), Android 13 SDK33, arm64, 4GB RAM, Mali, 720x1612.
- App: io.github.dinosaurmike.orbit (Orbit v0.1.2 base + Phase 3 OpenAI provider).
- Git HEAD (build repo BONOHACK2/bono-x6525-build, orbit/ subdir): 0b1c00b08e4f5daecbfbbaad5e70a1744cbf31d7
- CI: run 49018006128 SUCCESS (testDebugUnitTest + assembleDebug). Persistent CI debug
  keystore cached (orbit/ci-keys, key orbit-debug-keystore-v1) — install -r works in place.
- Installed APK sha256: 53B42F46E1E0CC3FDA5AA778F6A8C658589577D02DDF3B886C2DF3BD4D8C19A3 (215461283 B debug).
- App running: pid 13879, MainActivity topResumed. PSS 301629 KB (face+camera active;
  welcome-only baseline was 153133 KB). Battery 73%, temp 34.5C.

## Provider state
- Default provider: openai (settings.provider default; explicit value may be unwritten).
- Model: gpt-realtime-2.1 (verified available on account), voice marin. Mini models also available.
- Key: sealed on device (openaiKeySealed), validated live twice (one-shot adb typing corrupted
  it -> 401; chunked typing + masked-length 164/164 verify fixed). Source of truth also in old
  app prefs (ai.bono.robot bono_config.xml api_key) — never print/commit it.
- Live session: tap-to-talk reaches Listening (GA fix: no input_audio_transcription param,
  output_modalities=[audio]). Tokens still 0: owner speech retest pending after upsample fix
  (16k->24k interpolation corrected; was emitting 5n bytes).

## Code state (tools/orbit-robot/source == build-repo orbit/)
- AiProvider.kt interface; GeminiLive = fallback; OpenAIRealtime = default (GA WS, server_vad,
  PCM24k, barge-in truncate+cancel, function calling mirroring Gemini tools, image look items,
  usage counters openaiTokensIn/Out in settings).
- ResponsesClient.kt (ask/askAboutPhotos/validate). InnerLife homework via Responses when
  provider=openai. ScreenFinder provider-aware.
- Memory today: SharedPreferences lists (notes max 80 injected whole, journal, reminders fired
  by 1s in-app loop only), ConvoLog JSON file. SQLite migration is B3.

## Known limitations now
- Bidirectional audio reply not yet owner-verified post-fix (B0-03 IN_PROGRESS).
- No Agent Core/workspace/SQLite/cron/skills yet (B1+ NOT_STARTED).
- PSS variance high (153MB welcome -> ~302MB active) — watch in B14.
