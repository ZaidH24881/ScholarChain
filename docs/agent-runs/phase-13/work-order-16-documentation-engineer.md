# Work order 16: documentation-engineer (docs/reproduce.md, repair round 2)

Owner: documentation-engineer. Phase 13. Orchestrator, 2026-11-21. Common rules: `docs/agent-runs/phase-13/common-rules.md`.

Read first: `review-report.md` (the round 2 table), `work-order-14-report.md`, and `collect-evidence-pointer.md` (the second run). Then re-read the changed scripts (`scripts/lib/common.sh`, `collect-evidence.sh`, `deploy.sh`, `rollback.sh`, `verify-release-tree.sh`, `run-bounded-pipeline.sh`, `run-experiment.sh`, `archive-evidence.sh`) and `scripts/README.md`. Update `docs/reproduce.md` so it matches them exactly:

1. **P13-2-1.** Section 8 records the second collect-evidence run, `evidence/20261121T110137Z-7fcb210ff858/`: 148 collected files, 146 remapped, plus index.json and SHA256SUMS; checksums from the pointer. State that run 2 showed false FAIL markers. Those came from the bug fixed in WO 14, and a later run (run 3, after this round) is the clean one; the orchestrator will add its numbers. Also correct the text at about lines 816-818 if it no longer holds.
2. **P13-2-5.** Around line 828: verify-release-tree exit 1 is now in the header.
3. **P13-2-6.** Around line 413: `target/package/<sha12>/package-manifest.json`, where `<sha12>` is the first 12 characters of the plan's `source_git_sha`.
4. **P13-2-7.** Sections 4 and 7, and steps 12 and 13: SIGTERM-only apply and destroy with no upper bound. INT and TERM during apply are trapped: the script waits for Terraform, backs up the state, and exits 1. The repeating WARN. The operator procedure: wait; if you must stop, copy `infra/terraform/terraform.tfstate` first.
5. The outputs file is written "after every successful apply" (human ruling). A failed `terraform output` renames the old file to `.stale-<utc>`.
6. Any other WO 14 change that affects commands, steps, or exit codes.

Write only `docs/reproduce.md`. Execute only `ls` and `find`. Report the remaining disagreements.
