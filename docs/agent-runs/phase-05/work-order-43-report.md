# Phase 5, work order 43: homonym ablation code (orchestrator record)

This record was written late. Work order 44 found it missing from disk.

- **Agent:** `entity-resolution-engineer`
- **Agent status:** `BLOCKED-ON` (owner: orchestrator)
- **Narrow checks:** `entityResolution/test` 278/278 and `scalafmtCheckAll` passed.

## Full check

The orchestrator ran `sbt -batch check` alone:

| Suite | Passed / failed |
|---|---|
| core | 420 / 0 |
| entityResolution | 278 / 0 |
| hadoop | 118 / 0 |
| contracts | 4 / 0 |
| adversarial | 47 / 0 |

`markTestRun` updated the marker.

## Where the homonym number reaches decisions in er-v2

**Uses:**

- **`DBLP_HOMONYM_DISTINCT`.** This is a deterministic reject. It also feeds two exact-ID rules: a shared ID plus this reject becomes CONFLICT, and an ID-disagreement REJECT lists it in `rulesFired`.
- **`DBLP_PERSON_KEY_EQUAL`.** This is a deterministic accept when both mentions carry the same number.
- **`name.homonym_conflict`.** This feature has a score weight of −4.0.
- **`name.homonym_both_present`.** This feature is used only as an input to the accept rule.

**Not used:**

- Name-similarity inputs. `NameNormalizer.parse` removes the number before similarity is computed.
- Supplementary features.
- Exact IDs. DBLP mentions carry ORCID only.
- Hadoop blocking keys. Candidate generation does not depend on the number.

## The variant

| Item | Setting |
|---|---|
| Name | `er-v2-ablate-homonym` (`PolicyVariant.AblateHomonym`) |
| Disabled rules | `DBLP_HOMONYM_DISTINCT`, `DBLP_PERSON_KEY_EQUAL` |
| Features treated as absent | `name.homonym_both_present`, `name.homonym_conflict` (no score term, and left out of decisions) |
| Recorded `policyVersion` | the variant name |
| Flag | `EvaluateGoldMain --policy-variant ablate-homonym` |

**When the flag is accepted:**

- It works only with `--predictions redecide`.
- It is refused together with the adjudication overlay.

**Output with the flag:**

- Every output line is prefixed with the variant name.
- An `LLM_ELIGIBILITY_CHANGE` line is printed.

**Safety checks:**

- Default er-v2 decisions are pinned byte-identical by a SHA-256 test.
- A source-scan test confirms that production code (`ReviewQueueMain`, `AdjudicationMain`) never selects a variant.

## Deviations

These were not refused:

- one `rg -i` call;
- one `rg -e` call;
- one quoted sbt argument.
