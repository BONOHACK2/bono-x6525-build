# IMPLEMENTATION_CHECKLIST (per-feature, mirrors FEATURE_REGISTRY.json)

Generated from registry. Status key: NS=NOT_STARTED IP=IN_PROGRESS IMP=IMPLEMENTED
TEST=TESTING VER=VERIFIED FAIL=FAILED BLK=BLOCKED. Update both files together.

## B0 Baseline
- [x] B0-01 OpenAI authentication — VERIFIED 2026-12-12 (device Test button + host /v1/models)
- [x] B0-02 Realtime session establishment — VERIFIED (Listening status, gpt-realtime-2.1)
- [~] B0-03 Bidirectional audio — IN_PROGRESS (session ok; mic->reply retest pending owner speech after upsample fix)
- [ ] B0-04 Moroccan Darija conversation — NOT_STARTED (needs owner voice)
- [ ] B0-05 Speech interruption — NOT_STARTED (needs owner voice)
- [ ] B0-06 Echo cancellation — NOT_STARTED
- [ ] B0-07 Wake-word detection — NOT_STARTED (regression after audio changes)
- [ ] B0-08 Camera and vision integration — NOT_STARTED (look tool exists in code; device test pending)
- [ ] B0-09 Existing tool calling — NOT_STARTED (dispatch implemented; live device test pending)
- [x] B0-10 API key persistence after restart — VERIFIED (sealed; survived install -r + relaunch)
- [x] B0-11 Responses API availability — VERIFIED (validate OK; reasoning exercise in B5)
- [ ] B0-12 Existing reminders and memory behavior — NOT_STARTED (code audit done Phase 2; device behavior untested)
- [ ] B0-13 Network reconnection — NOT_STARTED
- [~] B0-14 RAM/CPU — TESTING (PSS: 153MB baseline welcome / 156MB Phase3 welcome / 256-302MB active face+camera; CPU+thermal pending)
- [x] B0-15 Existing application tests — VERIFIED (CI testDebugUnitTest green, run 49018006128)

## B1-B15
All features NOT_STARTED. See FEATURE_REGISTRY.json for the full 308-feature list with
per-feature status/evidence fields. First incomplete feature overall: B0-03.
