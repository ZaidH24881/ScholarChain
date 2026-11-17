# Phase 5, work order 38: report record (orchestrator)

- **Agent:** `entity-resolution-engineer`
- **Agent status:** `BLOCKED-ON`. No files changed and no sbt was run.

## Refusal (verbatim)

```
Blocked: Executing 'modules/entity-resolution/src/test/scala/scholarchain/entityresolution/evaluation/evaluationsuite.scala' is denied: it is not an approved script location.
Command: rg -n -F "test(" /Users/zaidhaidry/ScholarChain/modules/entity-resolution/src/test/scala/scholarchain/entityresolution/evaluation/EvaluationSuite.scala
```

- **Classification:** the known false positive (banned `(` in a read-only search). Under rulings-13 item 2, the orchestrator re-issues the work order without asking the human.
- **Repeat incident:** this is the second time in a row that the same mistake ended an agent run (work orders 37 and 38).
- **Mitigation in the re-issue (work order 39):** `rg` is banned outright. The agent reads files with the Read tool and lists them with `find`/`ls`. Using Read is the designated tool for reading a file (control rule 12), so this is not a workaround.
- **Further deviation:** the agent also ran `head -n 1` on the joined file, which is outside the allowed command set. That command is read-only.

## Findings carried forward (agent-reported)

- **Joined-file columns.** The joined file's header includes `score_band` and `reason_codes`. `GoldSet.Required` lists neither, so read them as optional columns.
- **Cell formats.**
  - `score_band` is written as `LlmAdjudication`.
  - `reason_codes` are joined with ` | `.
  - The eligibility code is `MatchPolicy.Rules.LlmBandPending` = `LLM_BAND_PENDING`.
- **Decisions file.**
  - It holds core `MatchDecision` records, decoded with `Json.decode[MatchDecision]`, which is strict and rejects unknown keys.
  - Records are keyed by `provenance.sourceRecordId` (the candidate ID). `policyVersion` is an Option.
  - An adjudicated record carries `MATCH_PATH_LLM_ADJUDICATED`, plus `modelVersion` and `promptVersion`.
  - A record that failed, was refused, was incomplete, or hit the call limit has no adjudicated path. Treat it as "failed" and leave its row unchanged.
  - `LLM_INVALID_RESPONSE` is UNRESOLVED on `LLM_ADJUDICATED`. Count it as abstain.
- **Eligibility scope.** Eligibility and candidate sets must cover **every** queue row, including unlabelled ones, because decisions exist for unlabelled rows too.
- **Prompt version.** Compare against `AdjudicationPrompt.Version`.

## Planned design (agent)

| Area | Change |
|---|---|
| `LabeledPair` | New field `llmEligible: Boolean = false` |
| `GoldSet` | All-candidate and eligible-candidate sets |
| `evaluation/AdjudicationOverlay.scala` | Summary checks; refusals for duplicate, unknown, or ineligible candidates and per-decision version mismatches; counts of accept, reject, abstain, failed, no decision, and unlabelled |
| `EvaluateGoldMain` | New flags; new output printed after the baseline, so the baseline output stays byte-identical |
| Tests | `AdjudicationOverlaySuite` |
