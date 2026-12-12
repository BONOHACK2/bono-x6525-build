# BLOCKERS

- BLK-2026-12-12-01 (B0-03/04/05/06/08/09): owner-voice acceptance tests require the owner
  physically speaking to the device. Agent can verify session/state/tokens/logs but cannot
  substitute for the owner's voice. Mitigation: none automated; scheduled into sessions with owner present.
- BLK-2026-12-12-02 (B7 exact scheduling): Android 13 exact alarms need SCHEDULE_EXACT_ALARM
  grant; Infinix XOS battery saver may still defer. Design must degrade gracefully (inexact +
  in-app loop + WorkManager). Precise minute-level guarantees may end BLOCKED for screen-off cases.
- BLK-2026-12-12-03 (B7-18/TEST-29 reboot recovery): full device reboot test requires owner
  physical action. Autostart also gated by SYSTEM_ALERT_WINDOW appliance mode in upstream.
- BLK-2026-12-12-04 (B9/B10 external skills): most desktop OpenClaw skills are NOT Android
  compatible; only declarative/workflow-composed skills can run on-device without APK rebuild.
  Native-code skills would need owner-approved APK changes (core engineering, separate track).
- BLK-2026-12-12-05 (B3-17 embeddings): on-device embedding model cost/benefit unproven on
  4GB RAM; SQLite FTS5 lexical retrieval is the default until benchmarks justify embeddings.
