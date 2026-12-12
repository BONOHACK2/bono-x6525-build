# DECISIONS (backend)

- D-2026-12-12-01 Provider abstraction: AiProvider interface; OpenAIRealtime default,
  GeminiLive fallback untouched behaviorally. Reason: minimal-diff adoption of upstream.
- D-2026-12-12-02 Key entry: SecretBox/AndroidKeyStore sealed on device; no token broker
  (standalone private device, no PC dependency). Ephemeral client_secrets deferred.
- D-2026-12-12-03 Audio: keep 16k mic pipeline (Vosk/wake/speaker-verification depend on it);
  upsample 16k->24k only in OpenAIRealtime.sendAudio branch. Speaker already 24k.
- D-2026-12-12-04 GA session shape: no audio.input.input_audio_transcription (server rejects);
  output_modalities=[audio]; server_vad turn detection. Verified live 2026-12-12.
- D-2026-12-12-05 Build/signing: persistent relative CI debug keystore + actions/cache
  (orbit/ci-keys). One-time uninstall when first adopted; install -r thereafter.
- D-2026-12-12-06 Repo layout: builds from BONOHACK2/bono-x6525-build orbit/ subdir
  (PAT scoped to that repo). Local source of truth: tools/orbit-robot/source (sync before push).
- D-2026-12-12-07 Tracking: FEATURE_REGISTRY.json (308 features) is the scope contract;
  status changes require evidence. Docs in tools/orbit-robot/.

- D-2026-12-12-08 Robustness batch (77369d9) QUARANTINED: set_language/langLock rejected by owner as non-OpenClaw-style shortcut; build failed anyway; NOT installed. Device stays on bb1aa2a. Future instruction work goes through PromptManager/preference mechanism (R6/R7), no per-preference functions.
- D-2026-12-12-09 Builds stopped at owner instruction: R0 diagnostics code written locally (LatencyTracker) but NOT built/pushed until owner approves the single diagnostics build.
- D-2026-12-12-10 Regression method: upstream Orbit is the behavioural reference; Audio.kt/WakeWord identical to upstream (proven); GeminiLive parity preserved; OpenAI path isolated as the variable.

- D-2026-12-12-11 REG-11 fix (code, unbuilt): functionOutput always resumes (response.create). Rationale: OpenAI function call ends the response (unlike Gemini NON_BLOCKING); measured 40/46 silent turns on device.
- D-2026-12-12-12 REG-02 mitigations (code, unbuilt): client audio gate (no upload below voiceThreshold+800ms hangover), server_vad threshold 0.6. Full cure = R6 lean instructions + R12 lazy tool schemas.
- D-2026-12-12-13 Diagnostics are permanent infrastructure: LatencyTracker + EventLogger stay in production builds (diagOn default on), per owner requirement for traceability.
