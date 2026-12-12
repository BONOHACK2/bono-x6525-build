# ACCEPTANCE_TESTS (backend)

## B0 baseline (run before backend changes settle)
| ID | Test | Method | Pass criterion | Status |
|---|---|---|---|---|
| B0-01 | OpenAI auth | Device Settings>Device>Test OpenAI key | "Key works" + realtime models listed | VERIFIED 2026-12-12 |
| B0-02 | Realtime session | Tap eyes | Status Listening on gpt-realtime-2.1 | VERIFIED 2026-12-12 |
| B0-03 | Bidirectional audio | Owner speaks Darija, hears spoken reply | Reply audible; tokensIn/Out > 0; convo log lines | IN_PROGRESS (retest after upsample fix) |
| B0-04 | Darija conversation | Owner speaks Moroccan Darija | Understandable reply in Darija/AR | NOT_STARTED |
| B0-05 | Interruption | Talk over robot mid-reply | Playback stops immediately (truncate sent) | NOT_STARTED |
| B0-06 | Echo cancellation | Speak while robot speaks (interrupt on) | No self-trigger loops | NOT_STARTED |
| B0-07 | Wake-word | Say wake phrase | Conversation starts; regression vs baseline | NOT_STARTED |
| B0-08 | Camera/vision | "Look" with object/text shown | Correct description from photo | NOT_STARTED |
| B0-09 | Tool calling | Ask weather/reminder via voice | Local tool executes, result spoken | NOT_STARTED |
| B0-10 | Key persistence | Restart app + install -r | Key still sealed/valid, no re-entry | VERIFIED |
| B0-11 | Responses API | validate + ask via client | HTTP 200 text reply | VERIFIED (validate); ask exercised in B5 |
| B0-12 | Reminders/memory behavior (existing) | Set reminder, add memory via voice | Fires in-app; notes injected next session | NOT_STARTED |
| B0-13 | Network reconnection | Toggle Wi-Fi mid-session | Reconnects or clear status, no crash | NOT_STARTED |
| B0-14 | RAM/CPU | dumpsys meminfo + top | Recorded PSS/CPU at idle/active | TESTING (PSS only so far) |
| B0-15 | Existing tests | CI testDebugUnitTest | Green | VERIFIED |

## B1-B15
Per spec §19 TEST-01..40 + per-phase acceptance blocks. Status lives in
FEATURE_REGISTRY.json (B15-01..40 map to TEST-01..40). Nothing is PASS without a
physical-device run recorded with: date, device, git commit, APK version, observed output.
