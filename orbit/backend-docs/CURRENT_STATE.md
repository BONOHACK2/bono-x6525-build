# CURRENT_STATE (updated 2026-12-12 ~22:20)

## Device / build
- X6525 (11017373C7006696), Android 13, app running pid 26407, PSS 251054 KB (active listening),
  battery 51%, temp 38.4C. No crash in logcat tail after B13 install.
- Git HEAD: bb1aa2a (+docs). CI runs: B9 fix 49031945073 SUCCESS, B11-13 fix 49032559480 SUCCESS.
- Installed APK: apkb1113b (215608799 B). Persistent CI debug keystore (install -r works).

## Backend implemented (code + installed + smoke-verified where noted)
- B0: auth/session/keys/persistence/darija-audio VERIFIED; interruption/echo/wake/look/tool/reconnect pending owner tests.
- B1: AgentCore (persistent JSON tasks, pool, cancel, resume-on-init, budget+emergency gates).
- B2: Workspace seeded + verified on device; instructions loaded per session.
- B3: MemoryDb SQLite+FTS4 (db file on device), legacy migration ran (0 notes), memory tools wired.
- B4: ContextManager (budget, auto/manual compaction to workspace summaries, next-session injection).
- B5: provider unification done in Phase 3; UsageTracker + daily budget + responsesModel routing.
- B6: Responses web_search tasks w/ url_citation sources -> artifacts; web_fetch local tool.
- B7: Scheduler cron parser/persistence/heartbeat/AlarmReceiver; cron+heartbeat tools.
- B8: WorkflowEngine JSON defs/checkpoints/pause/resume/cancel; workflow tools; cron hook.
- B9: SkillRegistry discovery/manifests/install/rollback/health; skills_* tools.
- B10: Workshop proposals (disabled, approval-gated install), validation vs known tools/permissions.
- B11: LearningManager (procedural lessons from task DONE + learn_note), LEARNING.md mirror.
- B12: autonomy levels 0/1/2 + emergency_stop gating in AgentCore/Scheduler.
- B13: StatusReport (live session/tasks/cron/skills/memory/context/tokens/battery/thermal/workspace).
- B14: partial (counters, budgets, PSS baselines; CPU% + cost pricing pending).
- B15: NOT_RUN mostly — owner-present tests remain.

## Next
Owner voice session to exercise: agent_task_start (research), cron_add, workflow_create,
skill_create -> install, status_report. Then B15 TEST-01..40 execution + registry audit.
