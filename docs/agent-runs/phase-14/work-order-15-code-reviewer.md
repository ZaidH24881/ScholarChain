# Work order 15: code-reviewer (Phase 14 Stage A prep, review round 1)

Phase 14. Orchestrator, 2026-11-22. Read-only, verified findings (P14-R3). Return APPROVE or REQUEST_CHANGES.

Read first: `docs/agent-runs/phase-14/prompt.md` (P14-R0 to P14-R9), `human-rulings.md` (D1 to D12, E1 ruling, G1, the pre-rulings, notes I1 to I7), `prep-interfaces.md` (the binding interfaces, incl. the `.crc` ruling), `readiness-plan.md`, every `work-order-NN-*.md` and `work-order-NN-report*.md` in that directory, `build-verification-01.md`, `local-container-check.md`, `refusals.md`, and `check-01-output.txt` (the orchestrator's full check; pasted result below when available).

Scope: every file changed since commit 00b8ce3 (the orchestrator lists them below), in:
- `modules/core/**` (serving config; WO 05)
- `modules/storage/**` (DataIndexVerifier; WO 08)
- `modules/rag/**` (IngestionMain summary, D11 config; WO 07)
- `modules/services/**` (ServingRuntime, Main.compose; WO 09)
- `docker/services/Dockerfile`, `build.sbt` (WO 10)
- `infra/terraform/**` (T1, T2, T3, task size, grace G1, D6, env; WO 11)
- `scripts/**` (package.sh data, deploy.sh data approval and digest, rollback, smoke-test, collect-evidence, run-bounded-pipeline, headers; WO 12)
- `docs/reproduce.md` (WO 14)
- constitutional: `CLAUDE.md`, `docs/agents.md`, `.claude/**` (WO 13; for the human's ratification list)

Check at least:
1. Correctness of the data path end to end: package.sh selection, staging, index recipe and approval binding versus `DataIndexVerifier` versus `ServingRuntime` versus the Dockerfile layout; any file `LocalRuntime.open` needs that is not baked; any way an unverified or partly verified tree reaches `/readyz` 200.
2. Release safety: deploy.sh data-approval check (missing, uncommitted, modified, mismatched record; label vs manifest), digest check, the bootstrap path, dry-run purity (no AWS or network call in `--dry-run`), timeouts and retry rules on every new `aws` call, no secret printed.
3. Terraform: T1 ordering safety, T2, T3, the cpu/memory validation, the grace null, D6 scope, env values versus core keys, no new resource (plan still 173), no stateful replacement.
4. Config drift: Terraform env names and values versus core keys (`SCHOLARCHAIN_SERVING_BACKEND`, `SCHOLARCHAIN_PROMPTS_DIR`, `SCHOLARCHAIN_SYNTHESIS_MODEL_ID`), region us-east-2 only.
5. Tests that would pass if the behaviour broke; feature tests present for every behaviour change.
6. `docs/reproduce.md` claims versus the actual scripts and code (flags, exit codes, order of steps, the D2 and rebuild commands, the local container check), and the pre-ruling order.
7. Ownership: every changed file is within its writer's territory; the constitutional diff narrows only, and its text matches the scripts (load record, pipeline record, generated globs).
8. Secrets and provenance: no secret value in any file or command; the placeholder-key rebuild cannot reach the real key; the local container check uses throwaway values.
9. Cost: the task-size cost arithmetic and projections.

Report each finding with id (P14-1-N), severity (blocker, major, minor), file:line evidence, the owning agent, and the minimal fix. Verify every finding against the code before reporting it. List separately the constitutional changes for the human's ratification.
