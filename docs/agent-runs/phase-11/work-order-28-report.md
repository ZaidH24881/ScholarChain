# Phase 11, work order 28 report (entity-resolution-engineer): rulings 1, 2 and 9b under er-v4. Archived and summarized by the orchestrator, 2026-11-20. Results are as the agent reported them.

STATUS: BLOCKED-ON (domain-engineer config bump, then the full check). No refusals. No model calls.
OWNER: entity-resolution-engineer

## Ruling 1 (B02-1)
- New `policy/GenericTitles.scala` (list `gtl-v1`) and the amendment document `modules/entity-resolution/POLICY-AMENDMENTS.md` (er-v4, 2026-11-20, rulings 1 and 2, with the full list).
- A generic title never matches on title evidence. It matches only through the exact-ID path (DOI equality) or through venue + year + source-record-key agreement. Page numbers are not in core `WorkRecord`, so "pages/key" is implemented as the same DBLP key.
- Generic pairs with no merge evidence become UNRESOLVED with confidence 0 and are never sent to the LLM.
- New supplementary features (`sfx-v4`): `title.generic` and `source.record_key_equal`.

## Ruling 2 (B02-2), one round
- When a coauthor term rests only on surname+initial keys, its contribution is set to 0 unless an independent signal is present. The independent signals are shared affiliation, same venue, and shared researcher ID. No resolved-coauthor-ID feature or topic feature exists. Thresholds and weights are unchanged.
- In the WO 02 arithmetic without a venue, the er-v3 logit of 3.75 (ACCEPTED) becomes 1.55 under er-v4 (score 0.825, UNRESOLVED, gate named).
- **Disclosed:** the reviewer's headline case shares `conf/cvpr`, and ruling 2 lists "venue/topic overlap as already defined" as an independent signal. That case therefore stays ACCEPTED (logit 4.25). This follows the ruling text. The WO 28 expectation that "it must no longer be ACCEPTED" was the orchestrator's error. It is recorded in carry-forward for the human and for Phase 16 gold measurement.

## B02b-7
`AdjudicateMain` now:
- refuses an existing-file `--out-dir` before any send;
- persists a partial cache atomically after every reply;
- turns a final-write failure into an error that names the partial cache, so a rerun with `--cache` makes 0 sends;
- never overwrites a leftover partial cache.

## Before and after on the Phase 6/7 local slice
Same run, same reused adjudication decisions, 0 model calls.

| Researcher pairs (102,900) | er-v3 | er-v4 | Change |
|---|---|---|---|
| ACCEPTED | 13,257 | 13,222 | −35 |
| … exact ID / probabilistic / LLM | 5,198 / 8,028 / 31 | 5,198 / 7,993 / 31 | 0 / −35 / 0 |
| REJECTED | 63,057 | 63,057 | 0 |
| UNRESOLVED | 26,586 | 26,621 | +35 |
| CONFLICT | 0 | 0 | 0 |

Works (2,505 pairs): 0 ACCEPTED before and after, so ruling 1 changes no outcome on this slice.

## Gold evaluation (test split)
- Probabilistic precision stays at 1.0000. Recall goes from 0.2162 to 0.2152; F1 from 0.3556 to 0.3542. The weighted true-positive count goes from 7834.14 to 7798.14.
- The exact-ID and work results are unchanged.
- The FN error list is unchanged.

## Tests
- New `ErV4AmendmentSuite` (12 tests) and 4 B02b-7 tests in `AdjudicationClientSuite`. Fixtures and version strings were updated across the ER test suites.
- `entityResolution/test`: 317/317, run with `SCHOLARCHAIN_ER_POLICY_VERSION=er-v4` standing in for the pending core config bump. Without the override, the one end-to-end test that loads the packaged config fails on the version refusal.
- `scalafmtCheckAll`: success.
- Adversarial: CommonNameBlocking 4/4. MatchPolicyAdversarialSuite 9/11 fail, all with "entity-resolution.policy-version is 'er-v3', but this code implements 'er-v4'". These are version-refusal failures only. By reasoning, the behavioural expectations still hold.

## Pending step
domain-engineer must set `entity-resolution.policy-version = "er-v4"` in `modules/core/src/main/resources/scholarchain-reference.conf:183` and `modules/core/src/test/resources/scholarchain-no-hadoop.conf:50`, and update any core default assertions. This is routed as WO 33.

## Risks
- A caller that does not supply work records never gets the deterministic generic-title rule. All production paths supply them.
- If the partial-cache write itself fails, the reply that triggered it is lost, and the run stops before the next call.
- No er-v3 reproduction variant was added.
