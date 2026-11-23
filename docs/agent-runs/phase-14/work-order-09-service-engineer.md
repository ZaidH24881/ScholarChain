# Work order 09: service-engineer (serving backend selector and image-standin startup)

Phase 14, Stage A prep, wave 1 (Scala: after work orders 05, 08 and 07). Orchestrator, 2026-11-21.
Read first: `common-rules.md`, `prep-interfaces.md` (sections 2, 4, 5 bind you), `human-rulings.md` (E1 ruling 1c, 1d, 5; D5/D7), your `work-order-03-report.md`, and the reports of work orders 05, 07 and 08 (the orchestrator pastes their key names and APIs below when issuing this order).

## Task
1. In `Main`, select the runtime by `services.runtime.serving-backend`:
   - `image-standin`: call the storage `DataIndexVerifier` on the data root, then build `RuntimePaths` from the verified `run/`, `store/`, `er/` paths, the audit root, and the prompts dir, and use the existing `RagRuntime.ports` / `LocalRuntime.open` path. Any verification or open failure: the existing unready fallback (task live, `/readyz` 503, `/v1/*` 503 NOT_READY), one log line with the failing path and reason.
   - `aws`: typed "not implemented until Track 2", unready.
   - The existing CLI flags keep working for local runs and take precedence over the config when given.
2. The startup order is synchronous (verify, open, then serve `/readyz` as ready); `/healthz` is served as soon as the HTTP server is up. Startup must finish within the 300 s health-check grace (measure on the test fixture and estimate for the real run in your report).
3. Prompts default: `/opt/scholarchain/prompts` when running from the image (through the config key), `prompts` locally.
4. API tests that fail without the change: a correct baked fixture gives `/readyz` 200 and an evidence-backed query through the real routes with the stub LLM, with the evidence ids returned by `/v1/evidence/{id}`; a tampered file, an extra file, a missing index, and `aws` each give 503 with nothing opened.
5. Disclose in the code docs (Ports.scala note) the in-memory request-state limits (D5/D7) and that audit records under `/tmp` are lost on task stop (E1 point 5).

## Limits
Only `modules/services/**`. Narrow sbt only: `sbt -batch services/test`. Report `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: orchestrator` for the full check.
