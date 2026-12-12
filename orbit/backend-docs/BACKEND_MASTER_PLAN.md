# BACKEND_MASTER_PLAN — BONO Orbit Robot Autonomous Agent Backend

Order (dependency-aware, from owner spec §20):
B0 Baseline validation → B1 Native Agent Runtime → B2 Persistent Agent Workspace →
B3 Advanced Memory → B4 Context Engine + Auto Compaction → B5 OpenAI Provider/Tools →
B6 Web Search/Research → B7 Cron/Heartbeat → B8 Workflow Engine → B9 Skills System →
B10 Skill Workshop → B11 Self-Learning → B12 Autonomous Execution →
B13 Agent Management/Observability → B14 Performance/Cost → B15 Final Integration.

Cross-cutting (every phase): security (SecretBox/Keystore), persistence (SQLite/files),
testing (unit + device evidence), performance (4GB RAM budget, PSS baseline ~153-301MB
depending on active subsystems), API cost (usage counters, budgets).

Anti-skip rules: IMPLEMENTED != VERIFIED. VERIFIED only with passed acceptance evidence.
Phase complete only when all mandatory features VERIFIED. BLOCKED features reported with
alternative. No silent scope edits — registry is the contract (FEATURE_REGISTRY.json, 308 features).

Scope guard: backend only. No eyes/graphics redesign, no WebView visuals, no Graphics Lab.
Minimal settings UI allowed for backend configuration/inspection.

Checkpoint discipline: small commits to BONOHACK2/bono-x6525-build (orbit/), persistent CI
debug signing keystore (cached, commit b23ba44+) so `install -r` preserves data + sealed key.
Never uninstall/reset app data without need; never print/commit API keys.
