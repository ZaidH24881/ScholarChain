# Phase 5, work order 01: report record (orchestrator)

Agent: `entity-resolution-engineer`
Result: `STATUS: BLOCKED-ON` (owner: human; secondary: factory-engineer and human for a guard refusal)
Files created or modified by the agent: none. No source change, so no test-currency check is needed.

## Blocking reason 1: the samples cannot yield 250 candidate pairs

The agent's re-count was refused (below). It relied on the recorded Phase 4 local run, which the orchestrator re-read and confirmed:
`docs/agent-runs/phase-04/work-order-09-orchestrator-pipeline-run.txt` (run `run-6408463bd95b4c41dd538e1723dafc25`, key set `rbk-v1`):

- j05 `MATCH_CANDIDATES_AUTHOR_MENTION = 41`; j07 `match-candidates/entity_type=AUTHOR_MENTION = 41`; there are no WORK match candidates.
- j04 `BLOCKS_WORK = 24`, `COMPARED_PAIRS = 394`; j05 `PAIR_OBSERVATIONS = 382`, `SAME_ENTITY_ID_PAIRS_SKIPPED = 12`.
- Author mentions: CROSSREF 34, DBLP 6, OPENALEX 36 (76 total). DBLP j01: `DBLP_RECORD_TYPE_incollection = 5`, `DBLP_FILTERED_BY_RECORD_TYPE = 7`.

Achievable count: 41 researcher pairs and 0 work pairs, against the required 250. It has not been re-confirmed under `rbk-v2`; the agent expects no change.
No queue was written, no labels were written, and no data was fetched or synthesized.

## Blocking reason 2: guard refusal (verbatim)

```
PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: ScholarChain policy BLOCKED this action.
Blocked: source would read its program from a pipe, process substitution, or the terminal, which policy cannot inspect.
Command: sbt -batch "hadoop/Test/runMain scholarchain.hadoop.LocalBoundedPipeline --run-id local-p5-er-wo01-count" 2>&1 | grep -E "run root|match-candidates|MATCH_CANDIDATES|BLOCKS_|COMPARED_PAIRS|SAME_ENTITY|author-mentions/source|works/source|PIPE
```

Orchestrator note: this is likely a text-matching false positive (`source` after `|` inside the grep pattern; known limitation 1). The command also piped sbt into grep, which goes beyond "Bash only for sbt". Future work orders say: run sbt bare, with no pipes.

## Carry-over answers proposed by the agent (not yet implemented)

1. ORCID/OpenAlex profile names: absent is a distinct value, never a name match or mismatch. A profile links to a mention only through the exact-ID path (ORCID or OpenAlex author ID). No name is ever fabricated.
2. The 0.93 boundary: accept wins at `score >= accept`, so 0.93 is accepted and never adjudicated. The band that actually reaches the LLM is `[llmBandMin, min(llmBandMax, accept))`. `score < reject` rejects, so 0.35 is unresolved. 0.65 is inside the band. Each boundary gets its own test.
3. TRUNCATE: stays unsupported (`BlockingError.UnsupportedPolicy`). Pairs left uncompared across SPLIT sub-blocks are reported against coverage.

## Dependencies found

- `domain-engineer`: core config has no `entity-resolution.llm-max-calls` or adjudication model ID key, and no loader for the entity-resolution section alone (`ConfigLoader.load` requires cloud keys).
- human ruling: whether the adjudication prompt and schema live in `modules/entity-resolution` resources or in `prompts/**` (owned by `rag-engineer`).
- `build-engineer` (later, when real calls are approved): a Bedrock runtime SDK dependency.
- `factory-engineer`: the role file lists Grep and Glob, but neither the agent nor the orchestrator had those tools in this session.

Current provisional values (`scholarchain-reference.conf`): `policy-version = "er-v1"`, accept 0.93, reject 0.35, LLM band [0.65, 0.93].
