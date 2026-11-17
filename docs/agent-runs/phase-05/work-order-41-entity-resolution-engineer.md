# Phase 5, work order 41: diagnose the all-abstain adjudication result and propose `er-adj-prompt-v2`

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-19
- **Territory:** `modules/entity-resolution/src/**` only

## Background

Adjudication v1 ran with prompt `er-adj-prompt-v1` and model `claude-haiku-5-5` on 61 eligible pairs. All 61 replies were `abstain`. They were schema-valid, and their cited IDs were within the allowed set.

The adjudication output is in `target/er-adjudication-v4-run1/`. It is read-only.

Output tokens averaged about 353 per call, while each reply was about 70 tokens of JSON. Adaptive thinking is the likely cause of the difference.

Read these first:

- `docs/agent-runs/phase-05/rulings-19.md`
- `docs/agent-runs/phase-05/work-order-40-report.md`
- `docs/agent-runs/phase-05/rulings-11.md`, item 3
- `docs/agent-runs/phase-05/rulings-17.md`

## Leakage constraint: calibration only (rulings-19 item 1)

Test-split labels must not inform the prompt.

- **Finding a pair's split.** Use the **unlabelled** full queue `modules/entity-resolution/gold/review-queue-v4.tsv`. It has a `split` column and empty label cells. Alternatively, compute the split with `SplitRule.assign(pair_id)`.
- **Reading labels.** You may read a human label **only for calibration-split pairs**. Look them up one pair ID at a time with `rg -F -n <pair_id>` on `target/er-eval-v4-corrected/review-queue-v4.joined.tsv`, and only after confirming that the pair is calibration.
- **What you must never do:**
  - read the joined file or the labelling copy as a whole, or in ranges that include test rows;
  - look up the label of any test-split pair.
- **Test-split pairs in general.** You may read the cached replies and source records of test-split pairs to understand failure modes in general. But no prompt wording may be tuned toward any specific test pair.
- **Reporting.** State which pairs you examined, and their split.

## Tasks

### 1. Diagnosis

1. Read the `er-adj-prompt-v1` template, the response schema, and `AdjudicationRequest` / `AdjudicationPrompt`. This shows exactly what evidence is rendered.
2. Reconstruct the evidence that was sent for a sample of at least 10 pairs, most of them calibration. You can do this in either of two ways:
   - read the run-root records with bounded Read, and apply the rendering code by reasoning;
   - add a unit test that renders a request from a fixture that mirrors one pair. If you do this, keep the test as part of the change.
3. Read the cached replies for those pairs.
4. Identify the causes. Candidates to check:
   - instructions that make abstain the default, or that set the bar too high;
   - missing evidence, for example coauthors, venues, affiliations, ORCIDs, or titles not rendered, or truncated by the bounding limits;
   - the schema or wording making accept or reject hard to express;
   - the "untrusted data" framing being read as "do not decide";
   - the effect of `max_tokens`, or of thinking.

   Rank the causes with evidence: short quotes, and field names.

### 2. Proposal: `er-adj-prompt-v2`

- **New prompt version.** Add a new prompt version, `er-adj-prompt-v2`, as a new resource. Keep v1 unchanged so the v1 run stays reproducible.
- **Version wiring.** Bump `AdjudicationPrompt.Version`, or make the version selectable, but keep v1 loadable. The cache key already includes the prompt version.
- **Allowed changes:**
  - clearer decision criteria;
  - better evidence rendering, if fields were missing or truncated;
  - neutral guidance on when to accept, reject, or abstain.
- **What must stay:**
  - the untrusted-data rule and escaping;
  - the strict JSON schema, with exactly accept, reject, and abstain;
  - `citedIds` restricted to the allowed set;
  - abstain must remain possible.
- **What the prompt must not do:**
  - push toward any outcome;
  - include examples taken from test-split pairs;
  - include any human label.
- **Schema changes.** If the response schema must change, version it as well, and explain why.

### 3. Tests

- Rendering tests for v2, covering the fields present and the escaping.
- The schema and allowed-ID enforcement still apply.
- v1 is still loadable.
- The prompt version is in the cache key.
- No API calls. Use fake transports only.

### 4. Calibration-only assessment, no API calls

For the calibration pairs you examined, state qualitatively whether the v2 evidence and instructions would plausibly allow a decision where v1 abstained. Use only calibration labels. **Do not** estimate test-split performance.

## Standing instructions

- **Reading and searching:**
  - Use Read, with offset and limit for long files.
  - Plain `find <dir> -type f` and `ls <dir>` are allowed.
  - `rg -F -n` is allowed **only** with a pattern made of letters, digits, and `: / - _ .`, searching one file or one directory.
  - Never use parentheses, spaces, `>`, `|`, or quotes in a pattern.
  - No `head`, `tail`, `cat`, `sed`, `awk`, pipes, redirects, `;`, `&&`, `cd`, or globs.
- **sbt:**
  - Allowed: `entityResolution/test`, `entityResolution/testOnly ...`, and `scalafmtCheckAll`. Run them bare, in the foreground, with timeout 600000.
  - Not allowed: `sbt fmt`, `runMain`, the full `sbt check`, and `AdjudicationMain`.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; retry it once.
- **API key:** never look for, read, or print an API key.
- **No API calls. Do not commit.**

## Report (before any dry run; rulings-19 item 4)

- The diagnosis: ranked causes, with evidence.
- The pairs examined, with their split, and confirmation that no test label was read.
- The **full v2 prompt diff** against v1: the prompt text, and any rendering or schema change.
- The tests, with `entityResolution/test` and `scalafmtCheckAll` results.
- The calibration-only qualitative assessment.
- Whether the rulings-17 settings still fit, for example whether `max-output-tokens` 1024 leaves enough room.
- `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full check, then human review of the diagnosis and diff before the dry run)`.
- `COMMANDS RUN` lists every tool call.
