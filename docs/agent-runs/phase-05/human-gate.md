# Phase 5 Human Gate

## Review
Entity-resolution subsystem, gold queue v4, evaluation, configurable LLM adjudication, er-v3, and the
control-plane batch reviewed by code-reviewer across work orders 17–51 (final er-v3 review clean; control-plane
reviews confirmed deny-only changes). Last full sbt check passed with 0 failures; no source changed since.
Validator: 449 passes, 0 failures; hook tests 296/296.

## Gold set (human-labeled)
- Queue v4: 282 candidate pairs, stratified, split calibration/test by er-split-v1 before labeling; frozen by
  checksum (human-queue-v4-sha256.txt) and freeze marker.
- I labeled 193 pairs in queue order using a personal helper that showed one pair at a time without predictions;
  evidence from on-screen fields plus DBLP record and person pages. 175 decided (116 same / 59 different),
  18 unsure. Five clear labeling errors corrected afterwards and logged (label-corrections.md); metrics reported
  before and after.
- 175 decided pairs vs the spec's 200, under the instructor's public Teams-channel guidance allowing a 170-pair
  minimum (docs/spec/instructor-approvals.md).

## Headline (test split, researcher pairs, er-v3 + adjudication v2)
Weighted precision / recall / F1 / coverage: 1.0000 / 0.4902 / 0.6579 / 0.8232. Outputs archived and reproducible.
Work-pair resolution is effectively unevaluated (most work pairs labeled unsure; OpenAlex enrichment pending).

## Rulings
- Exact-ID disagreement (two different ORCIDs) is REJECT; CONFLICT is reserved for contradictions about one entity.
- "Same work": the same publication in different versions; distinct publications (including conference vs.
  journal extension) are different works.
- LLM adjudication: Anthropic API (claude-haiku-5-5) as the approved fallback for Bedrock; client configurable;
  key only in my shell. v1 prompt abstained on all 61 pairs (finding); one prompt iteration (v2), judged on
  calibration pairs only, scored once on test: 31 accepts / 3 rejects / 27 abstains, no false accepts.
- Leakage finding: er-v2 used the DBLP homonym number, which my labels partly relied on. Ablation showed it added
  0.115 weighted recall. Adopted er-v3 (homonym-free) as the policy; er-v2 is reported as the leakage finding.
- DBLP slice: bounded 8 MiB fetch, prepared by prepare-dblp-slice.sh (human-run); incollection allowed for the
  evaluation run only via a local override.
- Agents run narrow sbt tasks; the orchestrator's full sbt check is the only test gate; one sbt at a time.
- sbt check sped up from about 12 minutes to about 2 minutes (Hadoop client poll interval and quiet test logging);
  JDK guard requires Java 17.

## Incidents
- Concurrent sbt runs (SubagentStop hook plus orchestrator) jammed twice; fixed in the control-plane batch.
- Repeated guard false positives on read-only search patterns; the standing re-issue rule applied.
- Guard bypass findings (zsh =cmd, glob qualifiers) closed deny-only; remaining shell-guard gaps documented
  (limitations 10 and 17). The file-tool fence remains the primary control.

## Cost
LLM API: $0.0481 (v1 $0.0188 + v2 $0.0293) of the $25 project cap. No AWS usage yet.

## Carry-over
See phase-05-status.md and limitation 17: wrapper and here-string shell gaps, git grep -O, zsh aliases, the
stop-hook lock race, crash-vs-deny tests, the generic-title work rule (before scale-up), the MatchDecision path
field, OpenAlex enrichment, the minors from reviews 22–51.

## Ratification
I ratify Phase 5: work orders 01–52, including the entity-resolution subsystem, er-v3, adjudication v2, and the
control-plane changes in work orders 48, 50 and 52.
Ratified by Zaid Haidry, 2026-11-17.
