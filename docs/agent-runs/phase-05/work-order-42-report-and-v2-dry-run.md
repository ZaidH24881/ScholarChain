# Phase 5, work order 42 and the v2 dry run (orchestrator record, 2026-11-17)

## Work order 42 (`entity-resolution-engineer`), agent-reported

### What changed

- **Homonym suffixes stripped, v2 rendering only.**
  - The four-digit DBLP homonym suffix is removed from both mention names and from every coauthor name. The rule is `NameNormalizer.withoutHomonym`, the same one `parse` uses.
  - The feature keys `name.homonym_both_present` and `name.homonym_conflict` are left out of the evidence.
- **v1 rendering is untouched.** Applying the change to v1 would have altered v1's pinned output and its input hashes.
- **Cache key and decision hash.** The cache key's input hash and the decision's `contentHash` are now the hash of the evidence actually sent.
- **Prompt text.**
  - The DBLP-suffix source convention is removed.
  - "DBLP disambiguation numbers" is removed from the weighing list.
  - The counterpart sentence is added: "a shared name and venue alone is also weak evidence, because common names are often shared by different researchers."
  - The ORCID guidance, both weak-evidence sentences, the balanced outcomes, the untrusted-data rule, the schema, the allowed IDs, and the "same work" definition are unchanged.
- **New v2 hash:** `sha256:0712124c6064ce7aa055476a3a8f3abd71f38e44b0e0e322b0771d99d33ecbba`. The version name stays `er-adj-prompt-v2`. The v1 hash is unchanged.

### Tests

7 new tests, covering:

- the template contains no suffix guidance;
- no rendered name or coauthor carries a suffix, including one hidden behind a zero-width space;
- no homonym feature keys are sent;
- digits that are not suffixes are unaffected;
- v1 is unchanged;
- the stripped-evidence content hash is the one recorded.

`entityResolution/test` passed 266/266 and `scalafmtCheckAll` passed.

### Deviations (recorded, none refused)

- One `cd … && sbt …` call.
- One `rg -F -n -i` call.

### Risks the agent raised

1. **Inconsistent use of the homonym number.** Match policy er-v2 still uses it: `DBLP_HOMONYM_DISTINCT` and the homonym features. The `score` sent to the LLM comes from that policy, which is a small indirect channel. See the rulings-20 orchestrator note.
2. **Possible false accepts on homonyms.** Pairs like "Wei Zhang 0001" vs "Wei Zhang" now look identical to the LLM. The counterweight is the "shared name and venue alone is weak evidence" sentence.

## Orchestrator full `sbt -batch check` (run alone)

core 420/0, entityResolution 266/0, hadoop 118/0, adversarial 47/0, contracts 4/0. `markTestRun` updated the marker.

## v2 dry run

Settings: rulings-17 values, with `llm-max-calls=61` from rulings-18.

Output (verbatim):

```
ADJUDICATION_DRY_RUN provider=anthropic model=claude-haiku-5-5 llm_max_calls=61 scope=queue:review-queue-v4.tsv in_scope_eligible=61 run_eligible=14585 eligible=61 cache_hits=0 no_request=0 uncached=61 planned_calls=61 max_input_tokens_per_call=3069 max_output_tokens_per_call=1024 per_call_usd=0.0008189 estimate_usd=0.0499529 max_run_usd=1.00 within_budget=true
[success] Total time: 6 s, completed Nov 17, 2026, 2:45:19 AM
```

| Measure | Value |
|---|---|
| Eligible pairs in scope | 61 (the same 61 as v1) |
| Planned calls | 61 |
| Cache hits | 0 (expected: the v2 cache key differs from v1) |
| Max input tokens per call | 3,069 |
| Max output tokens per call | 1,024 |
| Worst case per call | $0.0008189 |
| Worst-case estimate for the run | $0.0500 |
| Budget | $1.00 (within budget) |

No key was read, no client was built, and no network call was made.

## Proposed command for the human run

The new output directory is `target/er-adjudication-v4-run2`. It does not exist yet (checked with `ls target`).
