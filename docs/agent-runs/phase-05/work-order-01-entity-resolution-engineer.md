# Phase 5, work order 01: entity-resolution subsystem and review queue

Owner: `entity-resolution-engineer`
Issued by: orchestrator, 2026-11-16
Territory: `modules/entity-resolution/**` only. Anything else is routed back as `BLOCKED-ON` with the owner.

## Standing instructions (human, Phase 5)

- Use Read, Grep, and Glob for all reading and searching. Use Bash only for sbt, in the foreground, with the maximum timeout (600000 ms). Never run sbt in the background.
- On any refusal by a hook, a permission rule, or the permission classifier: stop that line of work and report `STATUS: BLOCKED-ON` with the verbatim refusal (control rule 12). Do not retry in another form.
- Semantic Scholar is excluded (Phase 3 ruling). Skip it everywhere, including exact-ID rules.
- Do not commit. Do not read `.env*`, credentials, or any secret store.

## Inputs to read first

- `CLAUDE.md`, `docs/agents.md`, your role file.
- `modules/core/**`: the Phase 3 contracts (MatchDecision, MatchCandidate, Provenance, stable IDs, configuration contract) and the Phase 4 Hadoop contracts.
- `modules/entity-resolution/**`: the Phase 4 blocking-key and feature functions already used by Hadoop. Keep them binary- and behavior-compatible for `modules/hadoop`, or report the break as a risk; do not edit `modules/hadoop`.
- `docs/agent-runs/phase-04/human-gate.md` (rulings and carry-overs), and the Phase 4 reports under `docs/agent-runs/phase-04/` that define the carry-overs below.
- `datasets/samples/**` and `datasets/dataset-manifest.yaml`.

## Phase 4 carry-overs you must address

1. ORCID/OpenAlex profile names: a known loss. State how the policy behaves when profile names are absent, and do not fabricate them.
2. The 0.93 boundary rule: find its definition in the Phase 4 reports, state the inclusive/exclusive semantics your thresholds use, and test the exact boundary value.
3. The TRUNCATE policy: find its definition in the Phase 4 reports and state how it affects candidate coverage and features.

## Required behavior (this work order)

1. Exact identifier rules for DOI, arXiv ID, ORCID, OpenAlex ID, and repository URL (Semantic Scholar excluded).
2. Normalization for Unicode, punctuation, whitespace, title markup, initials, name order, and DOI prefixes. Reuse the existing TextFold behavior where it exists.
3. Feature functions: researcher-name similarity, initials, author order, coauthor overlap, affiliation compatibility, ORCID or external IDs, title similarity, year distance, venue compatibility, citation-neighborhood evidence when available (absent is a distinct value, not zero), and source reliability. Document each feature's definition, range, and missing-value handling.
4. A versioned scoring policy. The policy version appears on every decision.
5. Separate thresholds for accepted, rejected, and unresolved. Thresholds come from configuration (through the `core` configuration contract), never hardcoded literals in matching logic. Ship clearly labeled provisional defaults; they will be tuned later on the calibration split only.
6. Conflict detection when authoritative identifiers disagree. Exact-ID conflicts never merge silently.
7. Outputs: accepted, rejected, unresolved, and conflict decisions, each with provenance (source dataset, snapshot, source record IDs, run ID, policy version, content hash where text is involved) and the match path (exact ID, deterministic bibliographic, probabilistic, LLM-adjudicated).
8. LLM adjudication behind an interface:
   - Invoked only for candidates inside a bounded unresolved band (band bounds and a maximum call count come from configuration).
   - Strict versioned JSON schema with outcomes `accept`, `reject`, `abstain`. Responses that fail validation are treated as `abstain`, never as accept.
   - The adjudicator may not alter source records or return any identifier not present in the candidate input. Enforce this in code and test it.
   - Cache keyed by input hash, prompt version, model version, and policy version.
   - A deterministic stub implementation for tests.
   - A Bedrock-targeted implementation shape: pure request-body construction and response parsing for Amazon Bedrock, with the model ID from configuration. Do not read credentials and do not make network calls. If a real client needs an AWS SDK dependency, do not add it: report it under `MANUAL ACTION REQUIRED` as a `build-engineer` dependency (whether real calls run is a later human decision).
   - Keep the adjudication prompt template and its JSON schema versioned inside `modules/entity-resolution` resources. (`prompts/**` belongs to `rag-engineer`; the orchestrator will ask the human for an ownership ruling. Flag this under RISKS.)
9. Evaluation harness (code and tests only; no gold labels exist yet):
   - Precision, recall, F1, confusion matrix, and coverage, separately for researcher-identity resolution and work resolution, and separately by match path. No single aggregate score.
   - Threshold sensitivity analysis.
   - Error analysis output listing false positives and false negatives with their source record IDs.
   - It reads human gold labels from a gold-label file path given as an argument. It tunes thresholds only on rows assigned to the calibration split and reports metrics only on the held-out test split.
   - Leakage guard: matching, feature, and scoring code must never read gold files or depend on evaluation code. Put evaluation code in a separate package and add a test that fails if any matching/scoring source references the evaluation package or the gold-file location.
   - Test the harness with synthetic fixture labels created inside the test sources and clearly marked synthetic. These are not gold labels.
10. Feature tests for every behavior above, written so they fail without the change. No assertions that only check non-null.

## Review queue (the deliverable that ends this work order)

Build a human review queue from the repository samples and the Phase 4 MatchCandidate records (or from running the Phase 4 entity-resolution functions on the samples through an sbt `runMain` in `entityResolution`, if that is how candidates are obtained locally). Requirements:

- At least 250 candidate pairs, stratified across match paths (exact ID, deterministic bibliographic, probabilistic, unresolved band / would-be LLM) and score bands. Report the per-stratum counts.
- Each row carries the evidence a human needs: both sides' names, coauthors, venues, years, identifiers, affiliations, titles, the computed features and score, the provisional decision, and traceable source dataset and source record IDs for both sides.
- A hand-labelable format (for example TSV or CSV) with an empty label column (`same`, `different`, `unsure`) and an empty notes column. Write a short labeling guide next to it.
- Each row is assigned to the `calibration` or `test` split now, before any labeling or tuning, by a deterministic function of a stable pair ID (target roughly 50/50, stratified). Record the split rule and its version.
- Place the queue, guide, and generator under `modules/entity-resolution/` (for example `modules/entity-resolution/gold/`). Generated files are deterministic: running the generator twice gives identical bytes.
- **No agent writes gold labels.** Leave every label cell empty. Do not pre-fill, suggest, or infer labels in the label column.
- If the repository samples cannot yield at least 250 candidate pairs, report the exact achievable count and the reason, and stop with `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: human` (the human will run the bounded fetch scripts). Do not lower the bar, synthesize pairs, or fetch data.

Do not run threshold tuning or report gold-set metrics in this work order; there are no labels yet. The gold-set evaluation is a later work order after the human labels the queue.

## Done criteria

- `sbt check` passes after your last source change, and you saw the passing output.
- Review queue generated, counts verified from the generated file.
- Report in your role's report contract, including: policy version, feature definitions, provisional thresholds, prompt version and model-ID configuration key, cache key definition, split rule, per-stratum queue counts, the three carry-over answers, and `EVALUATION METRICS BY MATCH PATH: not run (no human labels yet)`.
