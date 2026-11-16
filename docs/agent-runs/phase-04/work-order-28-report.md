# Phase 4 work order 28: code-reviewer narrow re-review (summary recorded by orchestrator)

Reviewer status: COMPLETE. Verdict: **APPROVE**. Review-24 major 1: **resolved**. No critical or major regressions.

## Major 1 evidence (verified against code and sample output)
- Manifest built on both paths and written once before any job output (HadoopPipeline.scala:237-247, 263-269, WriteOnce 484-495); contents complete (196-225, 520-534); sample `_run-manifest.json` matches.
- `_run-summary.json` records commit, dirty flag, code version, record policy version, run-ID source (647-661); sample agrees.
- Label index: injective escape, path `_run-index/label=<esc>/run_id=<id>/dataset_snapshot=<tag>.json` (560-602); sample entry consistent.
- Script: label validation, no random ID (629-647); label-keyed staging (650-660); preflight (787-801); index discovery with exact key shape and stdout fallback (905-947); post-run checks under the derived prefix (954-985); success needs manifest and index-sourced ID (998-1006); script label regex (line 142) matches the job's unescaped character set.
- Tests for both paths (PipelineIntegrationSuite 344-364, 366-416, 418-440, 442-456, 466-544, 592-650) would fail if the behavior broke.

## Minor (become carry-overs under rulings-12)
1. `scripts/run-bounded-pipeline.sh:954-965, 1001-1002`: a manifest commit mismatch only warns and `build.git-dirty` is never checked, so the script can report success for a jar built from another commit or a dirty tree, while the `GitSha` tag and clean-tree check describe HEAD. The manifest stays truthful. Owner: infra-engineer (human decides whether commit match and dirty=false should be success conditions).
2. `HadoopPipeline.scala:267` (`RunIndex.checkAbsent`) has no test; removing it would leave an orphan manifest on a pre-existing index entry. Owner: hadoop-engineer.

## Carry-overs listed by the reviewer
Derived ID depends on full input URIs (contents not hashed); dirty tree recorded only as a flag; possible EMRFS `_$folder$` markers under `_run-index/` on the EMR 7.x fallback (unverified; infra-engineer); LocalBoundedPipeline deletes its own local run state by design; same-second same-commit default labels collide (second fails before a cluster); rulings-12 carry-overs remain open.

## Manual actions
- Human `bash -n` on the current `scripts/run-bounded-pipeline.sh`, recorded as `human-bash-n-smoke-script-3.txt` (missing).
- Human confirms the work order 26 success conditions and rules on minor 1.

## Regressions checked
Determinism (same run ID and counters as work order 24), existing-output refusal, outcome identities, provenance, script bounds and S3 write-once behavior, ownership.
