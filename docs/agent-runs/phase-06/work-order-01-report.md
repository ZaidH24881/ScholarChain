# Phase 6, work order 01: report (orchestrator record of the agent's final report)

- Agent: `entity-resolution-engineer`
- Status: `BLOCKED-ON` (orchestrator: full `sbt check` pending)
- Files created: `modules/entity-resolution/src/main/scala/scholarchain/entityresolution/review/decisions/DecisionExport.scala`, `.../DecisionExportMain.scala`, `modules/entity-resolution/src/test/scala/scholarchain/entityresolution/review/decisions/DecisionExportSuite.scala` (8 tests)
- Files modified: `modules/entity-resolution/src/main/scala/scholarchain/entityresolution/evaluation/AdjudicationReuse.scala` (new `reusable`, shared `placedKinds`; `overlay` behaviour unchanged, 11/11 existing tests pass)
- Narrow tests: `entityResolution/test` Passed 301, Failed 0; `scalafmtCheckAll` success.

## Slice run (verbatim)

Output root: `target/er-decisions/slice-er-v3-adjv2/`

```
DECISION_EXPORT version=er-decision-export-v1 policy=er-v3 accept=0.93 reject=0.35 llm_band=[0.65,0.93) input_run=run-725dd1e580431baee4b60d47c123bb71 out=/Users/zaidhaidry/ScholarChain/target/er-decisions/slice-er-v3-adjv2
DECISION_TOTAL entity=AUTHOR_MENTION decisions=102900 ACCEPTED=13257 REJECTED=63057 UNRESOLVED=26586 CONFLICT=0 llm_eligible=18697
DECISION_TOTAL entity=WORK decisions=2505 ACCEPTED=0 REJECTED=2505 UNRESOLVED=0 CONFLICT=0 llm_eligible=1
DECISION_COUNT entity=AUTHOR_MENTION outcome=ACCEPTED path=EXACT_ID count=5198
DECISION_COUNT entity=AUTHOR_MENTION outcome=ACCEPTED path=PROBABILISTIC count=8028
DECISION_COUNT entity=AUTHOR_MENTION outcome=ACCEPTED path=LLM_ADJUDICATED count=31
DECISION_COUNT entity=AUTHOR_MENTION outcome=REJECTED path=EXACT_ID count=2442
DECISION_COUNT entity=AUTHOR_MENTION outcome=REJECTED path=DETERMINISTIC_BIBLIOGRAPHIC count=62
DECISION_COUNT entity=AUTHOR_MENTION outcome=REJECTED path=PROBABILISTIC count=60551
DECISION_COUNT entity=AUTHOR_MENTION outcome=REJECTED path=LLM_ADJUDICATED count=2
DECISION_COUNT entity=AUTHOR_MENTION outcome=UNRESOLVED path=PROBABILISTIC count=26559
DECISION_COUNT entity=AUTHOR_MENTION outcome=UNRESOLVED path=LLM_ADJUDICATED count=27
DECISION_COUNT entity=WORK outcome=REJECTED path=EXACT_ID count=2333
DECISION_COUNT entity=WORK outcome=REJECTED path=PROBABILISTIC count=171
DECISION_COUNT entity=WORK outcome=REJECTED path=LLM_ADJUDICATED count=1
REUSE_COUNTS from_policy=er-v2 source=sha256:6a16dfeff823a4279c9f1301e239cfbafc742407be1b00e1a1a9e360cfd3e63b reused=61 accept=31 reject=3 abstain=27 abstain_invalid=0 evidence_mismatch=0 key_mismatch=0 failed=0 no_decision=18637 no_matching_decision=18637 ineligible_ignored=0
OUTPUT researcher-decisions/part-00000.jsonl records=102900 bytes=162015173 sha256:877de2eef4ff03e6043941cf33251e7a170627cfb0fc5be4ba1affa9e96b6bcc
OUTPUT work-decisions/part-00000.jsonl records=2505 bytes=3053328 sha256:5a38880b6e3b2ff9fffc0160297d38567e6c304d8b2eb03cf25cc0915ef41ed6
```

- Adjudication source: `target/er-adjudication-v4-run2/adjudication-decisions.jsonl` (sha256 `6a16dfef…3e63b`), the file work order 47 used. Model calls: 0.
- Manifest: `_decision-manifest.json`, runManifestSha256 `sha256:1432e892…774b`, 18 input files hashed.
- `decidedAt` fixed at `2026-11-17T00:00:00Z` for reproducibility (`--decided-at` overrides).
- Match path is the first reason code; adjudication source recorded in `reasonCodes` (`LLM_REUSED_FROM_POLICY:er-v2`, `ADJUDICATION_SOURCE:<sha256>`) because core `MatchDecision` has no field for it.

## Agent-reported risks

- 18,637 LLM-band researcher pairs stay UNRESOLVED (no v2 decision outside the 61 queue pairs).
- All 2,505 work candidates are REJECTED: no work merges in the graph.
- Export holds ~165 MB of decisions in memory; larger inputs need a streaming writer (carry-over).
- Manifest records absolute paths.
- Byte-identical re-run verified on the fixture only, not on the slice.
