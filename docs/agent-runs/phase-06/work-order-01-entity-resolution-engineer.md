# Phase 6, work order 01: slice-wide er-v3 decision export (input for the Spark pipeline)

Owner: `entity-resolution-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/entity-resolution/**` only.

## Standing instructions (Phase 6, `docs/agent-runs/phase-06/standing-instructions.md`)

- **Reading and searching:** Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns). No pipes, no redirects. If a search pattern would need a banned character (for example `>`, `(`, `$`), re-issue it with a simpler literal pattern; do not try variants after a refusal.
- **sbt:** narrow tasks only, bare, in the foreground, timeout 600000. Never pipe, redirect, or background sbt. Examples: `sbt -batch entityResolution/test`, `sbt -batch "entityResolution/testOnly <suite>"`, `sbt -batch fmt`, `sbt -batch "entityResolution/runMain <main> <args>"`. **Do not run the full `sbt check`.** One sbt at a time.
- **Refusals:** on any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Do not retry in another form.
- Do not commit. Do not read credentials. **Make no model API calls.**

## Background

Phase 6 builds the Spark graph from "the local slice run's Hadoop outputs and er-v3 entity-resolution decisions with adjudication v2". The orchestrator found that er-v3 decisions exist only for the 282-row gold review queue (`docs/agent-runs/phase-05/work-order-47-report.md`). There is no slice-wide decision output, and `modules/spark` may not depend on `entityResolution` (CLAUDE.md module boundaries). Spark therefore needs the decisions as versioned files described by `core` contracts.

Inputs (read-only):

- Hadoop slice run root: `target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13/` (`j07-export/match-candidates`, `author-mentions`, `works`, and whatever else the existing policy code needs). Counts: 102,900 researcher candidates and 2,505 work candidates (`docs/agent-runs/phase-05/work-order-16-report-and-slice-run.md`).
- The v2 adjudication decisions reused in work order 47 run 1 (`target/er-adjudication-v4-run*/adjudication-decisions.jsonl`; use the one work order 47 used and name it in your report with its sha256).

## Required change

1. Add a deterministic batch entry point in `modules/entity-resolution` that applies the **er-v3** policy (thresholds unchanged: accept 0.93, LLM band [0.65, 0.93), unresolved 0.35) to **every** researcher and work match candidate of the slice run and writes one `scholarchain.core.MatchDecision` per candidate, in the existing core JSON wire format.
2. Adjudication: reuse existing v2 decisions through the existing reuse logic (`AdjudicationReuse`), with the same evidence, score, prompt, and model checks as work order 47. An LLM-band pair with no matching v2 decision stays `UNRESOLVED`. No adjudicator transport is constructed; no API call is possible from this path.
3. Matching logic must not read gold files, labels, or the review queue.
4. Every decision carries provenance (input run ID, dataset snapshot, policy version, adjudication source and its content hash where used) and its match path in `reasonCodes` via `MatchPath.reasonCode`.
5. Output layout, under a caller-supplied output root (default under `target/`, for example `target/er-decisions/<run label>/`):
   - `researcher-decisions/` and `work-decisions/`: JSON lines of `MatchDecision`, sorted deterministically.
   - `_decision-manifest.json`: input run ID and path, input file hashes, policy version, adjudication source and sha256, output file hashes, counts.
   - `_decision-summary.json`: counts by entity type × outcome (`ACCEPTED`, `REJECTED`, `UNRESOLVED`, `CONFLICT`) × match path, and the reuse counters.
   Byte-identical output on re-run with the same inputs.
6. Feature tests under `modules/entity-resolution/src/test`: a tiny fixture covering each outcome, the reuse path, a no-decision LLM-band pair staying `UNRESOLVED`, deterministic ordering, and the manifest hashes. Real value assertions only.
7. Run the entry point once on the slice inputs above (one narrow `runMain`) and report the summary counts verbatim and the output path.

Do not change thresholds, features, the scoring policy, prompts, or the gold-set tooling. Do not touch other modules; if a `core` contract change is needed, stop and report `BLOCKED-ON` with `BLOCKED-ON OWNER: domain-engineer` and the exact change.

## Done criteria

- `sbt -batch entityResolution/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- The slice run completes; the summary and manifest exist.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, not `COMPLETE`.
- Include files changed, test counts, slice counts by outcome and path, wall times, and output paths. `COMMANDS RUN` lists every tool call.
