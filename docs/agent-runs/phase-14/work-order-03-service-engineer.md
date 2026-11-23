# Work order 03: service-engineer (Phase 14 readiness investigation, read-only)

Owner: service-engineer. Phase 14, Stage A. Orchestrator, 2026-11-21.

Read first: `docs/agent-runs/phase-14/common-rules.md`, `prompt.md` (P14-R0 to P14-R9), and
`standing-instructions.md`; then `docs/agent-runs/phase-12/carry-forward.md`,
`modules/services/**`, `docker/services/Dockerfile`, `scripts/smoke-test.sh`, and the Phase 11
rulings (`docs/agent-runs/phase-11/`, rulings 3, 4, and 5).

**This work order is read-only. Change no file.** Return your findings as your final report; the
orchestrator assembles `docs/agent-runs/phase-14/readiness-plan.md`. Parallel work orders: 01
infra-engineer (Terraform, loader runner, cost), 02 storage-engineer (loaders, data, DynamoDB
adapters).

## Questions (answer each with evidence `path:line`, effort in hours, risk, and the minimal option)

1. **Runtime stores (P14-R2 c).** Which stores do the services use for jobs, idempotency, and query
   records today (in-memory or DynamoDB), and how is the choice made (config key, composition
   code)? What would it take to wire DynamoDB-backed stores (assuming storage provides adapters),
   and what breaks if the query service runs with more than one task using in-memory stores? Is
   desired=1, max=1 sufficient for correctness of idempotency, async jobs, and the evidence
   endpoint?
2. **Readiness (Stage C expectation).** What does `/readyz` check, exactly? Confirm it returns 503
   before a COMPLETE run manifest exists and 200 after, which config keys point it at the manifest,
   and whether it checks Neptune, DynamoDB, S3 Vectors, and the secrets. Does `/healthz` depend on
   anything external?
3. **Entry points in the image.** Which main classes and service selectors does the image contain
   (query, jobs, evidence, graph, explain), which are actually deployed by Terraform (compare with
   `infra/terraform` ECS services and their commands), and are the storage loader main classes on
   the image classpath so that an `ecs run-task` command override could run them?
4. **Smoke test fit (P14-R7).** What request does `scripts/smoke-test.sh` send, which response
   fields carry evidence ids, and does `/v1/evidence` return them for a loaded run? Which inputs
   (researcher name or id, Idempotency-Key, API key header) must the human supply? Which paid calls
   (LLM, Voyage query embedding) does one query make, with the configured token bounds?
5. **Secrets at runtime (P14-R5).** Which secrets does the service read (names, config keys), when
   (startup or per request), and what happens if a value is missing (fail-closed readiness, or
   crash)? This decides whether the human must put values before the first apply's services start.

## Report
Your role file's report contract, plus one table per question. No file changes.
