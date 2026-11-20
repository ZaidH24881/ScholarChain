# Phase 11, work order 23: contract and configuration changes under rulings 3, 9 and 10

Owner: `domain-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` (rulings 3, 9 and 10) and `rulings-round-2-plan.md`.
Territory: `modules/core/**`.

Read first: `common-rules.md` (binding), `human-rulings.md`, `rulings-round-2-plan.md`, `review-report.md` (B03-1, B03-2), `work-order-16a-report.md` (B16a-5), `work-order-08-report.md` (B02b-10 test), and `work-order-05-report.md` (B05-4).

## Re-issue note (2026-11-20)
The first issue stopped after a banned-character refusal (a regex `rg` containing `(` and `\`). No file was changed. Read `rulings-interpretation-01.md` (I-1, I-3) and `work-order-23-first-issue-report.md`; the predecessor's design findings are there and you may adopt them.
- **Search ban, restated.** Never use a regex. Use `rg -F` only, with a fixed string containing none of `(`, `)`, `\`, `$`, `>`, `|`, `;`, `[`, `]`, `*`, `?`. To find constructor uses of `LoadManifest`, search for the fixed string `LoadManifest` and read the hits with Read.
- **Storage-timeout fit (I-1).** Give the five storage keys upper bounds. The candidate maxima in the first-issue report are acceptable. `storage.aws.api-call-timeout-ms` must be ≤ the workflow bound. The combined storage + LLM check runs in services (WO 27), so provide any core accessor it needs. `total-deadline-ms` gets an upper bound only.
- **Minor version (I-3).** Use `load-manifest-v3.1`, as described there.

## Required
1. **Ruling 3: load-manifest contract.** This is an additive change with a minor contract version bump.
   - The load manifest records the run ID and the expected per-store counts (graph, DynamoDB, vector manifest), so that loaders can mark a run COMPLETE only when every store's loaded count matches.
   - Existing readers must keep working: the new fields are additive.
   - Bump the manifest schema version minor and update its validation, codecs and Scaladoc contract docs. Add contract tests: round-trip, validation of counts ≥ 0, and that the run ID matches the manifest's run.
   - If a run-status value (COMPLETE versus not) belongs in core enums, add it additively.
2. **Ruling 10a (B02b-10).** Add upper bounds to `storage.aws.api-call-timeout-ms`, `connection-timeout-ms`, `socket-timeout-ms`, `storage.retry.max-delay-ms` and `storage.retry.total-deadline-ms`. Choose sensible maxima and document them. Out-of-range values fail fast at load with the key named. Also validate that the storage call bounds fit inside the server request timeout (`operations.synchronous-deadline-ms`). The LLM timeout lives in the rag configuration, so services enforces the combined "storage + LLM fits inside the request timeout" check at startup (WO 27). Provide whatever core values it needs. The adversarial test `ConfigOmissionAdversarialSuite` "21. B02b-10" must then pass. Read it; do not edit it.
3. **Ruling 10b (R5-7).** Add `services.query.max-records`: default 100, valid range 1 to 1000, fail fast outside it. Wire it into `RuntimeConfig`.
4. **Ruling 10c (C02-3, B16a-4).** Add a server read/idle timeout key under `services.http` (your proposed name and default) that bounds how long a connection may sit reading a request body, including unterminated chunked uploads. Fail fast on out-of-range values. It must be at most the request timeout.
5. **Configuration reference.** Document every new key, with its default, range and meaning, in `scholarchain-reference.conf`. Stay additive within config-version 1, unless the existing rules require otherwise; if they do, report it.
6. **Ruling 9c (B16a-5).** Reword the `RejectRecord.excerptTruncated` Scaladoc to "true when `excerpt` is not the verbatim raw input (bounded or redacted)". No other change.
7. **Ruling 9a (B02-3, B05-4).** In core tests, replace every `us-east-1` with `us-east-2`. Where a test deliberately needs a second, non-home region (for example Bedrock in a different region from `aws.region`), keep a non-home region other than us-east-1 and say so in a comment. Change no test's meaning.

Every behaviour change needs a feature test that fails without it. Report the exact key names and defaults; WO 25, 26 and 27 consume them.

## Commands
- `sbt -batch core/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.ConfigOmissionAdversarialSuite"`
- `sbt -batch Test/compile`, to show that every downstream module still compiles against the additive contract
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
