# Phase 10, work order 04: code review (one round)

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-18
Read-only. Use Read, Grep, Glob.

## Scope
The Phase 10 diff (uncommitted against `d5e4480`):
- WO 01 (domain-engineer): `modules/core/src/main/resources/scholarchain-reference.conf`, `modules/core/src/main/scala/scholarchain/core/config/{ConfigLoader,RuntimeConfig,RuntimeConfigValidation}.scala`, `modules/core/src/test/scala/scholarchain/core/config/RuntimeConfigSuite.scala`.
- WO 02 (build-engineer): `build.sbt`, `project/Versions.scala`, `docker/services/Dockerfile`.
- WO 03 (service-engineer): everything under `modules/services/src/`.

Read first: `docs/agent-runs/phase-10/prompt.md`, `standing-instructions.md`, `rulings-01.md`, the three work orders and their reports (`work-order-0{1,2,3}-report.md`).

## Verified command evidence (orchestrator)
- `check-02-evidence.txt` and `check-02-output.txt`: full `sbt check` exit 0, 1,447 tests, 0 failed, 1 skipped; services 38/38.
- `sbt -batch services/assembly`: success; jar `scholarchain-services-assembly.jar` 38,897,827 bytes; manifest `Main-Class: scholarchain.services.Main`; merges: 79 Rename, 6 FilterDistinctLines, 167 Discard.

## Review focus
1. Every requirement in `prompt.md` and the standing instructions: routes, versioning, request and trace IDs, Idempotency-Key, cursoring, timeouts/retries/breakers, typed errors, auth, no secrets in responses or logs, thin routes, each required test.
2. Authentication: constant-time comparison, fail-closed startup, the key never logged or echoed (including exceptions, SDK errors, and Secrets Manager failure paths), /healthz and /readyz exposing nothing.
3. Idempotency and job state races (concurrent identical POSTs, release on failure, TTL eviction), bounded queues and stores, executor and thread leaks, interrupt handling.
4. Explain and audit: no hidden reasoning or claim text leaks; evidence content traces to the bundle.
5. Graph bounds and cursor integrity; any user text reaching a query template.
6. Ownership and module boundaries (`CLAUDE.md`): retrieval or analytics logic in services; module graph; ledger split; config literals hardcoded in Scala.
7. Tests that would pass if the behaviour broke.
8. Core config: additive under config-version 1, validation correctness, the 41 + 4 reconciliation.

## Output
`APPROVE` or `REQUEST_CHANGES`. Each finding: severity (major / minor), file:line, the defect, a concrete failure scenario, and the owning agent. Only true majors will be repaired this phase (standing instructions), so classify carefully: a major is a correctness, security, or requirement failure, not a style or robustness preference.
