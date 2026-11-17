# Phase 5, work order 18: report record (orchestrator)

- **Agent:** `entity-resolution-engineer`
- **Status:** `BLOCKED-ON` (owner: orchestrator; full check and review pending). No refusals.

## Gates

- **Agent's narrow checks:** `entityResolution/test` 170/170 at 03:09:17; `scalafmtCheckAll` passed at 03:09:23.
- **Orchestrator full `sbt -batch check`** (the only sbt process): core 391/0, entityResolution 170/0, hadoop 118/0, adversarial 47/0, contracts 4/0. `markTestRun` updated the marker after the agent's last edit.
- **Result:** work orders 17 and 18 are accepted on the test gate. Code review is pending.

## Policy change (agent-reported)

### New rule order (first match wins)

1. An internal contradiction gives CONFLICT, reason code `EXACT_ID_INTERNAL_CONFLICT`. It uses the new `sfx-v2` indicators.
2. A shared ID plus a disagreeing ID of another kind, or a shared ID plus a deterministic reject, gives CONFLICT (`EXACT_ID_CONFLICT`).
3. A shared ID alone gives ACCEPT.
4. Any ID disagreement without a shared ID gives REJECT on the exact-ID path. Reason codes:
   - `ORCID_DISAGREEMENT`
   - `OPENALEX_AUTHOR_DISAGREEMENT`
   - `DOI_DISAGREEMENT`
   - `ARXIV_DISAGREEMENT`

   This rule is checked before the deterministic rules and the score bands.
5. The remaining rules are unchanged.

**Removed:** `EXACT_ID_CONFLICT_WITH_MATCH_EVIDENCE`.

### Versioning

- The policy version stays `er-v1`, with rules revision `er-v1-rules-2`.
- The revision is recorded in the code, the v2 provenance, the labelling guide, and the `decisionRunId` derivation.
- `MatchDecision.provenance.policyVersion` still reads `er-v1`. The agent recommends a `domain-engineer` config bump to `er-v2`.

### Whole-slice decision changes

| Decision | Before | After |
|---|---|---|
| Researcher CONFLICT | 39 | 1 |
| Researcher exact-ID REJECT | 2,404 | 2,442 |
| Work CONFLICT | 2 | 0 |
| Work exact-ID REJECT | 2,331 | 2,333 |

The unresolved rate is unchanged.

## Queue v2

- **File:** `modules/entity-resolution/gold/review-queue-v2.tsv`. v1 is untouched.
- **Size and split:** 260 rows: 131 calibration and 129 test; 232 researcher and 28 work pairs.
- **sha256:** `94b2182e…f597b0`
- **Overlap with v1:** 259 pair IDs are the same as in v1.

### Changes from v1

- **15 rows:** `R_CONFLICT` → `R_ID_DISAGREE_HIGH_SCORE`.
- **2 rows:** `W_CONFLICT` → `W_ID_DISAGREE_HIGH_SCORE`.
- **Added:** 1 new `R_CONFLICT` row.
- **Dropped:** 1 LLM-band backfill row.

### Unchanged

- The seed, the pair IDs, and the `er-split-v1` rule are unchanged.
- Every label cell is empty.

## Risk raised by the agent (needs a human ruling)

**`SAME_WORK_DISTINCT_POSITIONS` defect.**

- **What happens:** the rule fires on `context.same_work`, which compares work IDs only. It does not check author position or source.
- **Example:** the only remaining `R_CONFLICT` is an OpenAlex mention and a Crossref mention of the same DOI work, both at position 0, sharing an ORCID. This is a false conflict.
- **Wider impact:** cross-source mentions of the same paper can be treated as different people. That can block cross-source linking and inflate `R_DETERMINISTIC_REJECT`, which has 7,031 available pairs and 15 queue rows.
- **Proposed fix:** require `source.same_dataset`, and probably a real position comparison.
- **Effect of fixing:** it changes deterministic semantics, so strata may move again.
