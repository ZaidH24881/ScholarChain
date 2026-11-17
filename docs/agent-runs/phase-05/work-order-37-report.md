# Phase 5, work order 37: report record (orchestrator)

- **Agent:** `entity-resolution-engineer`
- **Agent status:** `BLOCKED-ON`
- **Changes:** none. No files changed, no sbt ran, and no outputs were written.

## Refusal (verbatim)

```
PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: ScholarChain policy BLOCKED this action.
Blocked: Executing 'modules/entity-resolution/src' is denied: it is not an approved script location.
Command: rg -n -F "LabeledPair(" /Users/zaidhaidry/ScholarChain/modules/entity-resolution/src
```

**Classification: known false positive.** The guard refused a read-only search only because its pattern contained a banned `(`. Under the standing rule (rulings-13 item 2), the orchestrator re-issues the work to a fresh agent, restates the ban, and records the case here. The human is not asked.

**Further deviations in the same run:** two earlier searches also used `(`, in calls 17 and 31. The guard allowed both, but they still broke the ban.

## Findings carried into the re-issue

### Step 1 needs code

`EvaluateGoldMain` has no adjudication overlay. The `Predictions` doc says "LLM adjudication is not applied".

### Inputs

**`adjudication-summary.json`:**

| Field | Value |
|---|---|
| scope | `queue:review-queue-v4.tsv` |
| modelId | `claude-haiku-5-5` |
| policyVersion | `er-v2` |
| promptVersion | `er-adj-prompt-v1` |
| eligible | 61 |
| callsMade | 61 |
| failures | 0 |
| refusals | 0 |
| incomplete | 0 |

**`adjudication-decisions.jsonl`:**

- It holds core `MatchDecision` records in the `match-decision-v1` format.
- Each record is keyed by `provenance.sourceRecordId`, which is the candidate ID.
- Adjudicated records carry the reason code `MATCH_PATH_LLM_ADJUDICATED`.

**Cache:** it holds the reply JSON, including `citedIds`. There is no free-text rationale.

### Eligibility rule in the frozen queue

A pair is eligible when all of these hold:

- `match_path=PROBABILISTIC`
- `provisional_outcome=UNRESOLVED`
- `score_band=LlmAdjudication`
- the reason codes contain `LLM_BAND_PENDING`

### Agent's planned design

- **Overlay.** A new `evaluation/AdjudicationOverlay`. The overlay refuses on a mismatch in scope, model, policy, or prompt, and on a duplicate pair or a decision for a pair that is not eligible.
- **Decision mapping:**

  | LLM decision | Recorded outcome |
  |---|---|
  | accept | ACCEPTED / LLM_ADJUDICATED |
  | reject | REJECTED / LLM_ADJUDICATED |
  | abstain | UNRESOLVED / LLM_ADJUDICATED |
  | no decision | unchanged |

- **Gold rows.** A new `LabeledPair.llmEligible` field.
- **Totals.** Per-entity `EntityTotals`.
- **Command-line flags:** `--adjudication`, `--adjudication-summary`, `--adjudication-model`, and `--adjudication-scope`.
- **Tests.** A new `AdjudicationOverlaySuite`.

### Note for step 3

Cache line 30, for `mc:b601a28c…`, is an abstain. It cites `dblp:conf/dac/...` record IDs, not `am:` IDs. Check whether these IDs are allowed.

### Key material

None was seen.

## Next steps

1. Work order 38 (code): the agent builds the overlay.
2. The orchestrator runs the full check.
3. Work order 39 (run): the evaluation and the injection review.
