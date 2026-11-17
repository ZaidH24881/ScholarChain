# Phase 5, work order 21: report record (orchestrator)

- **Agent:** `entity-resolution-engineer`
- **Agent status:** `BLOCKED-ON` (owner: orchestrator).
- **Refusals:** none. There were three transient "no verdict" errors from the classifier. Each call was retried once, unchanged, and succeeded.
- **Minor deviation:** one `rg` call used a `--glob '!**/target/**'` argument that zsh rejected. That call did not run.

## Gates

| Gate | Result |
|---|---|
| Agent: `entityResolution/test` | 176/176 at 04:10:05 |
| Agent: `scalafmtCheckAll` | success at 04:09:56 |
| Orchestrator: full `sbt -batch check` (only sbt running) | core 391/0, entityResolution 176/0, hadoop 118/0, contracts 4/0, adversarial 47/0 |

`markTestRun` updated the test marker. Work orders 20 and 21 are accepted on the test gate.

## Change

- **`SAME_WORK_DISTINCT_POSITIONS`** now fires only when all three hold:
  1. the work ID matches;
  2. both mentions come from the same source dataset (`source.same_dataset = 1` and equal candidate sources);
  3. both author positions are known and different. This uses the new `sfx-v3` feature `order.distinct_positions`.

  Absent evidence means the rule does not fire.
- **New tests:** `SameWorkPositionsSuite`, 5 tests. They include the OpenAlex–Crossref same-person case, which is now ACCEPTED through the shared ORCID; before the fix it was CONFLICT.
- **Versions:** policy `er-v2`. `ScoringPolicy.Version` matches core. The `er-v1-rules-2` workaround is removed. Weights and thresholds are unchanged.

## Queue v3

- **File:** `modules/entity-resolution/gold/review-queue-v3.tsv`
- **sha256:** `24a87efb…7529`
- **Size and split:** 260 rows: 130 calibration, 130 test; 232 researcher, 28 work.
- **Lineage:** supersedes v2, lineage [v1, v2]. v1 and v2 are untouched.
- **Run IDs:** `decisionRunId` is `run-c129e835…`. Seed, pair IDs, and `er-split-v1` are unchanged.
- **Labels:** all label cells are empty.

### Differences from v2

- **Dropped:** `erp:8940c5e1…`. This was the false R_CONFLICT. It is now an exact-ID accept, but it was not sampled.
- **Added:** `erp:d1a1fa41…`, an LLM-band backfill row.
- **Unchanged:** 259 of 260 pair IDs are the same. No selected row changed stratum.

### Whole-slice decisions, v2 → v3

| Decision | v2 | v3 | Change |
|---|---|---|---|
| Researcher exact-ID accept | 5,197 | 5,198 | +1 |
| Researcher exact-ID conflict | 1 | 0 | −1 |
| Researcher deterministic reject | 7,031 | 6,996 | −35 |
| Researcher probabilistic accept | 5,974 | 6,009 | +35 |

The unresolved rate is unchanged.

## Risks raised by the agent (similar-flaw review; not fixed, need a human ruling)

1. **Raw string comparison of IDs.** `id.orcid_conflict` and `id.openalex_author_conflict`, in `ResearcherFeatures.namespaceConflict`, compare raw ID strings, while `ExactIdentifiers` normalizes them.
   - Effect: two spellings of the same ORCID would be REJECTED as `ORCID_DISAGREEMENT`.
   - Fixing it changes the feature set to `rft-v3`, which affects Hadoop outputs.
2. **Exact-ID accepts from ignored namespaces.** `id.shared_researcher_id_count` counts a shared raw ID of any namespace as an exact-ID accept. That includes `s2:` and other namespaces that `ExactIdentifiers` ignores.
3. **Weak deterministic accept for works.** `WORK_TITLE_YEAR_AUTHORS_EQUAL` accepts across sources on title, year, first-author surname, and author count alone. Generic titles could be merged. It fires 0 times on the slice.
4. **Unsampled accepts.** The 35 newly accepted cross-source pairs are not in the v3 sample.
