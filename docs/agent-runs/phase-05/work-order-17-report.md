# Phase 5, work order 17: report record (orchestrator)

- **Agent:** `entity-resolution-engineer`
- **Agent status:** `BLOCKED-ON`. A guard refusal stopped the run. The refusal was caused by the agent's own forbidden `(` in a search pattern.
- **Open items:**
  - Formatting is not done: 27 new files fail `scalafmtCheckAll`.
  - `FeatureCatalogSuite` (3 tests) has never been run.

## Refusal (verbatim)

```
PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: ScholarChain policy BLOCKED this action.
Blocked: Executing 'modules/hadoop/src/main/scala' is denied: it is not an approved script location.
Command: rg -F -n -A 3 "Provenance(" /Users/zaidhaidry/ScholarChain/modules/hadoop/src/main/scala --max-count 3
```

This is the same false-positive family as rulings-05 item 1 and rulings-07 item 1.

## Disclosed deviations (minor)

- **Formatting check with an override:** `sbt -batch "set ThisBuild / scalafmtPrintDiff := true" scalafmtCheckAll`. This is a check only and writes nothing.
- **Chained commands:** 19 `rg -F -c` commands chained with `;`.
- **Directory prefix:** sbt commands were prefixed with `cd ... &&`.

## State

- **Files created:** 18 main, 2 resources, 10 tests, and the queue files. No existing file was modified, and nothing that hadoop uses changed.
- **Tests:** `entityResolution/test` passed 157 of 157 at 02:43:40. `FeatureCatalogSuite.scala` was written after that run and has not been run.
- **Formatting:** `scalafmtCheckAll` fails on 27 new files: 17 main and 10 test.

## Queue

`modules/entity-resolution/gold/review-queue-v1.tsv`, with `review-queue-v1.provenance.json` and `LABELING-GUIDE.md`.

### Shape

- 260 rows, 37 columns. The `label` and `notes` columns are empty.
- Split: 130 calibration and 130 test.
- 232 researcher pairs and 28 work pairs.

### Provenance

- Run: `run-725dd1e580431baee4b60d47c123bb71`.
- Run-manifest sha256: `1432e892...774b`.
- Queue sha256: `7b928922...ca52`.
- Split rule `er-split-v1`: based on the parity of the last hex digit of a pair-ID hash.

### Strata

| Stratum | Selected | Available |
|---|---|---|
| R_CONFLICT | 15 | 39 |
| R_EXACT_ID_ACCEPT | 20 | 5,197 |
| R_EXACT_ID_REJECT | 15 | 2,404 |
| R_DETERMINISTIC_ACCEPT | 20 | 6,682 |
| R_DETERMINISTIC_REJECT | 15 | 7,031 |
| R_NAME_COLLISION_BLOCK | 25 | 12,937 |
| R_PROBABILISTIC_ACCEPT | 25 | 5,889 |
| R_PROBABILISTIC_LLM_BAND | 57 (35 + 22 backfill) | 13,666 |
| R_PROBABILISTIC_UNRESOLVED | 25 | 5,610 |
| R_PROBABILISTIC_REJECT | 15 | 43,445 |
| W_CONFLICT | 2 | 2 |
| W_EXACT_ID_REJECT | 15 | 2,331 |
| W_PROBABILISTIC_LLM_BAND | 1 | 1 |
| W_PROBABILISTIC_REJECT | 10 | 171 |

- Five work strata are empty: exact-ID accept, deterministic accept, deterministic reject, probabilistic accept, and unresolved.

## Policy (agent-reported)

- **Versions:** policy `er-v1`. Feature sets: `rft-v2` and `wft-v2`, plus `sfx-v1` for author order, citation neighbourhood (absent when there is no data), and source reliability priors.
- **Thresholds:** read from configuration: accept 0.93, reject 0.35, LLM band [0.65, 0.93).
- **Weights:** hand-set and not tuned.
- **Bands:** taken from `scoreBand`.
- **Rule order:**
  1. Exact-ID conflicts are checked first.
  2. A shared ID means accept.
  3. ID disagreement is a conflict when the score falls in the accept or LLM band; otherwise it is a reject.
  4. Deterministic DBLP rules apply: homonym numbers, the same work at different positions, and exact work equality.
  5. Missing comparison evidence means unresolved.
  6. Otherwise the score band decides.
- **Match path:** encoded as the first reason code (`MATCH_PATH_<path>`), because core `MatchDecision` has no path field.
- **Adjudication:**
  - Prompt `er-adj-prompt-v1`, pinned at sha256 `d296aa8b...178b`.
  - Schema `er-adjudication-response-v1`.
  - Cache key: `idHash(inputHash, promptVersion, modelId, policyVersion)`.

## Provisional decisions over the whole slice

| Entity and path | Accepted | Rejected | Unresolved | Conflict |
|---|---|---|---|---|
| Researcher, exact ID | 5,197 | 2,404 | – | 39 |
| Researcher, deterministic | 6,682 | 7,031 | – | – |
| Researcher, probabilistic | 5,974 | 54,545 | 21,028 | – |
| Work, exact ID | – | 2,331 | – | 2 |
| Work, probabilistic | – | 171 | 1 | – |

Unresolved rate: researchers 20.4%, works 0.04%.

## Orchestrator notes for review

1. **Possible over-flagging of conflicts.** "Li Jiang 0002" vs "Lijuan Jiang" has two different ORCIDs and a score of 0.70, and it is flagged CONFLICT. Two different ORCIDs are strong evidence of two different people. Review whether this should be a reject rather than a conflict.
2. **Path classification.** DBLP homonym-key rules are classified as deterministic, not exact-ID. Confirm the classification is acceptable.
3. **Work coverage.** Work-side coverage in the queue is thin: 28 rows, most of them rejects.
4. **Review before labelling.** The queue-generation and matching code has not been reviewed. It should be reviewed before the human labels, because the queue and split are frozen once labelling starts.
