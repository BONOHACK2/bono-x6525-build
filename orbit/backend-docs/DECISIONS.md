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
