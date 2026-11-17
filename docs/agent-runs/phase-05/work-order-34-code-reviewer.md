# Phase 5, work order 34: review of the post-labelling repairs, the adjudication client, and the gold-set evaluation

- **Owner:** `code-reviewer` (read-only)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-16 item 4

## Scope

### Code

| Work order | Owner | What changed |
|---|---|---|
| 26 | `entity-resolution-engineer` | Per-split weights, `LabelJoin` checksums, frozen-version refusal, golden pair IDs. Files are listed in `work-order-26-report.md`. |
| 30 | `domain-engineer`; re-issue of 27 | `AdjudicationConfig` and the provider and cost keys in `modules/core/.../config/` |
| 28 | `build-engineer` | `build.sbt` and `project/Versions.scala`: Anthropic SDK 3.4.0, and the hadoop exclusion |
| 29 | `entity-resolution-engineer` | `adjudication/*`: `CostModel`, `AdjudicatorSelection`, `SdkTransports`, `AdjudicateMain.scala` (object `AdjudicationRunner`), `Adjudicator.scala`, `Adjudication.scala`, `AdjudicationPrompt.scala`. Also `review/AdjudicationMain.scala` and `AdjudicationClientSuite`. |
| 31 | `entity-resolution-engineer` | Decided-label weights, label coverage, `no-decided-labels` |

### Evaluation

- Work order 32: before the label corrections.
- Work order 33: after the label corrections.

Read the reports and the label-corrections log:

- `docs/agent-runs/phase-05/work-order-32-report.md`
- `docs/agent-runs/phase-05/work-order-33-report.md`
- `docs/agent-runs/phase-05/label-corrections.md`

You may read the joined files in bounded ranges:

- `target/er-eval-v4/review-queue-v4.joined.tsv`
- `target/er-eval-v4-corrected/review-queue-v4.joined.tsv`

### Context

Under `docs/agent-runs/phase-05/`:

- `rulings-11.md` through `rulings-16.md`
- `work-order-24-review-report.md`
- each work order and report named above

## Test evidence (orchestrator-run, pasted per known limitation 9)

The full `sbt -batch check` was run alone by the orchestrator on 2026-11-17 at about 00:34. It covers work orders 26 and 28 to 31.

| Suite | Passed | Failed |
|---|---|---|
| core | 416 | 0 |
| entityResolution | 227 | 0 |
| contracts | 4 | 0 |
| hadoop | 118 | 0 |
| adversarial | 47 | 0 |

`markTestRun` updated the marker. An earlier attempt was killed when it overlapped a hook-started sbt run (`sbt-concurrency-incident-2026-11-17.md`).

The evaluations ran with `EvaluateGoldMain`, using frozen predictions with a redecide cross-check. The two runs gave identical results, and no LLM calls were made.

## Review focus

1. **Security of the adjudication client.** This comes before the human's own security review.
   - **API key handling:**
     - the key is read only at call time, from the configured environment variable;
     - it is never logged or stored, and never appears in an exception, `toString`, the summary, or the cache;
     - tests use injected environment maps.
   - **Network:**
     - no network access outside the SDK transports;
     - the request timeout and retries are bounded;
     - dry run builds no client.
   - **SDK logging:** check whether SDK or OkHttp logging could expose headers. The agent flagged this as unverified.
   - **Bedrock:** uses only the default AWS credential chain.
2. **Cost controls.**
   - The hard call limit is enforced in the client wrapper, and cache hits are not counted.
   - The pre-run estimate is a true upper bound. Check whether the input-token estimate of ceil(bytes/2)+32 is conservative.
   - The run refuses to start if over budget.
   - Each call is admitted only within the budget, and reserved spend is tracked correctly.
   - A timeout is charged at worst case.
   - `max-run-usd` is at most 25, and that limit is validated.
   - No path can call the provider when `llm-max-calls = 0` or the provider is `none`.
3. **Schema and safety.**
   - An invalid, truncated, or refused response, or one citing an unknown ID, leads to abstain.
   - No failure ever produces accept or reject.
   - The LLM never alters source records.
   - The cache key covers input, prompt, model, and policy.
4. **Configuration contract (work order 30).**
   - Strict readers.
   - Required keys for each provider.
   - The sentinel test.
   - The documented default exception.
5. **Build (work order 28).**
   - The SDK is excluded from the hadoop classpath and jar.
   - The ledger pins the SDK.
   - Decide whether the latent Jackson 2.19 vs `jackson-module-scala` 2.18 conflict on the cross-module test classpaths needs action now.
6. **Evaluation correctness (work orders 26 and 31).**
   - Weights equal available / decided-in-split.
   - Unsure and unlabelled rows are excluded and reported.
   - Absent strata are flagged.
   - Tuning uses calibration rows only; metrics use test rows only.
   - `LabelJoin` checksum verification.
   - The frozen-version refusal.
   - Golden pair IDs.
7. **Evaluation reporting.**
   - The before and after numbers in the two reports are consistent with the formulas.
   - The bias note and caveats are present and accurate.
   - The 175 vs 200 shortfall is cited as public channel guidance, not as an individual approval.
   - Precision and recall are reported separately, by entity type and path.
8. **Leakage.** Matching code never reads gold or evaluation data. The `LeakageGuardSuite` still holds with the new `review/AdjudicationMain.scala`.
9. **Ownership.** Every file is in its owner's territory.

## Verdict

Return `APPROVE` or `REQUEST_CHANGES` with verified findings. Give each finding a severity, a file:line, the triggering input, and the owning agent.

State explicitly whether the adjudication client is safe to use for a human-approved dry run and a real run, subject to the human's security review.
