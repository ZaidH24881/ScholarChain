# Phase 5, work order 36: pre-run hardening of the adjudication client, and scoping a run to the frozen queue

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-17 items 1 and 3
- **Territory:** `modules/entity-resolution/src/**` only

## Read first

- `docs/agent-runs/phase-05/rulings-17.md`
- `docs/agent-runs/phase-05/work-order-34-review-report.md`, findings 3, 4, 6, and 8
- `docs/agent-runs/phase-05/work-order-29-report.md`
- `docs/agent-runs/phase-05/work-order-35-domain-engineer.md`. Its report may be pending.
- Under `src/`: `adjudication/*`, `review/AdjudicationMain.scala`, `AdjudicationClientSuite`, and `LeakageGuardSuite`

## Required changes

### 1. Refuse `--execute` in unsafe environments

The refusals below come from findings 6 and 8 of the review.

- **Logging variable set.** Refuse to start `--execute` if the environment variable `ANTHROPIC_LOG` is set to any non-empty value. The message tells the human to unset it.
- **Missing key.** Refuse to start `--execute` if the provider is `anthropic` and the variable named by `api-key-env` is unset or blank.
- **Ordering.** Both checks run before any output directory is created and before any call is made.
- **What the code may read.** Check only whether each variable is present and non-blank. Never read, store, compare, or print the key's value beyond that presence check.
- **Dry run.** Dry run performs neither check and stays as it is: no client, no key read.

### 2. Never cache invalid or truncated replies

This is finding 3.

- **Not cached:** invalid JSON, schema failures, replies truncated at `max_tokens` or ending for any other non-normal stop reason, refusals, and transport failures.
- **Cached:** only schema-valid replies.
- **Docs.** Fix the doc comment so it matches this behaviour.

### 3. Mark cache hits in the decision

This is finding 4.

- A decision served from the cache gets a distinct reason code, for example `LLM_CACHE_HIT`, and the summary counts cache hits.
- A fresh call is distinguishable from a cache hit in the output.

### 4. Scope the run to a frozen queue

This is rulings-17 item 3. Add an optional `--queue <path>` option to `review/AdjudicationMain`.

- **Input file.** The option reads only the **unlabelled full queue TSV** (`review-queue-v4.tsv`).
- **What the run sees.** Only the candidates whose pair or candidate ID appears in that queue (both splits) and whose decision is LLM-eligible.
- **Leakage guard.**
  - Read only the ID columns that the join needs, such as `pair_id` and `candidate_id`. Read no `label`, `notes`, or `split` cell.
  - Refuse a file whose header includes `label` with any non-empty value in that column, or a file that looks like a labelling copy or a joined file. Choose the checks and document them.
  - The prompt is built from the run-root records only, as today.
- **Package boundary.** The scoping lives in the `review` package, because the leakage guard forbids `adjudication` from depending on `review`. Pass a plain set of candidate IDs into the adjudication code.
- **Output reporting.** Dry run and execute both print `scope=queue:<file name>` and the count of in-scope eligible pairs.
- **Tests.**
  - A synthetic queue limits the eligible set.
  - A file with labels is refused.
  - Labels and notes never appear in the requests a fake transport captures.

### 5. Tests for every item

- Every item above has a test with a fake transport and an injected environment map. No real environment is read, and no network is used.
- Each test must fail without its change.

### 6. Carry-overs

Leave findings 1, 5, 7, 9, 10, and 12 as carry-overs and change nothing else. Optionally, if trivial and safe, rename `AdjudicateMain.scala` to `AdjudicationRunner.scala` (finding 12). You can create the new file and leave the old one, but report it if you cannot delete the old file.

## Standing instructions

- **Reading and searching.** Use Read, plus single read-only `ls`, `find`, or `rg -F` commands, scoped to `modules/entity-resolution/src`, `modules/core/src`, or `docs/agent-runs/phase-05`.
  - Search patterns must never contain `(`, `)`, `>`, or `==>`.
  - Do not use `;`, `&&`, pipes, redirects, `cd`, `sed`, or glob characters.
- **Gold files.** Do not read `gold/` contents. Tests use synthetic queues.
- **sbt.** Allowed: `entityResolution/test`, `testOnly`, `hadoop/test`, and `scalafmtCheckAll`, run bare and in the foreground with timeout 600000.
  - Not allowed: `sbt fmt`, `runMain`, or the full `sbt check`.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Refusals.** On any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; retry once, unchanged.
- **No real API calls, no secrets, and do not commit.**

## Done criteria

- `entityResolution/test`, `hadoop/test`, and `scalafmtCheckAll` pass.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full check, then dry run)`.
- Include the exact dry-run command, with the `--queue` option.
- `COMMANDS RUN` lists every tool call.
