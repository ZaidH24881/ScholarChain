# Phase 5, work order 42: edit `er-adj-prompt-v2` (single v2 iteration): no DBLP suffix, balanced evidence wording

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-20
- **Territory:** `modules/entity-resolution/src/**` only

## Read first

- `docs/agent-runs/phase-05/rulings-20.md`, including the orchestrator notes
- `docs/agent-runs/phase-05/rulings-19.md`
- `docs/agent-runs/phase-05/work-order-41-report.md`
- These source files:
  - `adjudication/AdjudicationPrompt.scala`
  - `adjudication/AdjudicationRequest.scala`
  - `review/AdjudicationMain.scala`, especially `side`
  - the v1 and v2 prompt resources
  - `AdjudicationSuite`
- The name-normalization code that already parses DBLP homonym numbers. Look in `NameNormalizer` / `Normalization` and the `name.homonym_*` features. Reuse it; do not write a new regex if a parser exists.

## Required changes

### 1. Strip DBLP homonym suffixes from all evidence sent to the LLM

- Remove a trailing four-digit DBLP homonym suffix, for example `"Wei Zhang 0001"` → `"Wei Zhang"`, from:
  - both mention names;
  - every coauthor name.

  Apply this in the request-building path, so it covers every prompt version that renders evidence from now on. If applying it to v1 would change v1's pinned rendering, apply it to v2 rendering only, and say which you chose.
- Leave homonym-derived features out of the feature map sent to the LLM, for example any `name.homonym_*` key. Name each key you left out.
- Do not change source records, the run root, the match policy, the features used by scoring, or the queue.
- Add these tests:
  - No rendered v2 prompt contains a four-digit homonym suffix in any name or coauthor. Use a fixture with suffixed names and coauthors.
  - No rendered v2 prompt contains a homonym-derived feature key.
  - Non-suffix digits elsewhere are unaffected, for example years, and title text that contains numbers.

### 2. Prompt text: edit the v2 resource in place

This is still the single v2 iteration.

- Remove the DBLP four-digit suffix guidance from "Source conventions". Keep the ORCID guidance.
- Keep the sentence that the absence of one kind of overlap is weak evidence on its own.
- Add its counterpart: a shared name and venue alone is also weak evidence, because common names are often shared by different researchers.
- Keep the accept, reject, and abstain definitions balanced and unchanged in meaning.
- Keep all of the following unchanged:
  - the untrusted-data rule;
  - the escaping;
  - the strict schema;
  - the allowed-ID rule;
  - the "same work" definition;
  - the abstain option.
- Leave the v1 resource unchanged.

### 3. Hash and version

- Update `AdjudicationPrompt.V2`'s pinned content hash to the edited text, so the cache key and the run ID carry the new hash.
- The version string stays `er-adj-prompt-v2`. The v2 template was never used for an API call, so no v2 cache entries exist.
- Report the new hash.

### 4. Pinned tests

Update the v2 pinned tests: the hash, and that the template contains no suffix guidance.

## Standing instructions

- **Allowed commands:**
  - Read, with offset and limit for long files.
  - Plain `find <dir> -type f` and `ls <dir>`.
  - `rg -F -n`, only with patterns made of letters, digits, and `: / - _ .`, run on one file or one directory.
- **Not allowed:**
  - parentheses, spaces, `>`, `|`, or quotes in a pattern;
  - `head`, `tail`, `cat`, `sed`, `awk`, pipes, redirects, `;`, `&&`, `cd`, or globs.
- **sbt:**
  - Allowed: `entityResolution/test`, `entityResolution/testOnly ...`, and `scalafmtCheckAll`. Run them bare, in the foreground, with timeout 600000.
  - Not allowed: `sbt fmt`, `runMain`, `AdjudicationMain`, or the full `sbt check`.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Data you must not read:** gold labels, test-split labels, or API keys.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; retry it once.
- **No API calls. Do not commit.**

## Report

Include:

- the full edited v2 text;
- the diff against the work order 41 v2 text;
- the rendering change and the feature keys that were left out;
- the new hash;
- the test results;
- the estimated input tokens per call, as before and after this change;
- `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full check, then dry run)`;
- `COMMANDS RUN`, listing every tool call.
