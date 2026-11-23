# Work order 37 report (deploy-engineer): dry run 08, recorded by the orchestrator

Verdict: AGREE. Deploy command C in work-order-36-report.md is ready for the human.

## Evidence (dryrun-deploy-08.txt, 83 lines)
- Profile mode (line 10); us-east-2 (line 7); account 653749717498 (lines 31, 47).
- PSHA8 matches (line 18).
- Release tree OK at HEAD 11ef9c5b (lines 28-32).
- Image 99ea8356...5bc2 and manifest 1f3473a0...81dd8f, releasable, git_sha Z (lines 37-38).
- The data approval matches the load record, which is tracked and unmodified (line 43).
- All 17 steps OK; the AWS, push and apply actions are DRY-RUN; no FAIL or WARN.
- RESULT dry-run line (line 82) and exit=0 (line 83).

The verify-release-tree.sh rerun exited 0 at HEAD 11ef9c5b. The changes are only under docs/agent-runs/. No refusals.

## Risks
1. The agent flagged that `echo "exit=$?"` after a pipe would report tee's status without pipefail. The preamble sets `set -o pipefail` (stage-b-commands.md), which both bash and zsh honour, so `exit=` is deploy.sh's own code when the preamble is used. The RESULT line and the deployment record remain the primary evidence.
2. The live checks are not exercised by a dry run: credential export, ECR digest, the apply, and readiness. /healthz answers before ready, so the smoke test's /readyz is the proof.
