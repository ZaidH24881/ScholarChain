# Phase 12, work order 15: review round 2 repair B13-3 (documentation in scripts)

Owner: `infra-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `docs/agent-runs/phase-12/review-report.md` (Round 2, B13-3).
Territory: `scripts/**` only, comments and README text. Do not change script logic and do not touch `infra/terraform/**`; plan-02 is final. factory-engineer runs WO 14 in parallel on `.claude/**` and `docs/agents.md`.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding: no pipes, no compound commands, plain-word `rg -F` only, never execute a script)
- `docs/agent-runs/phase-12/review-report.md` (Round 2)
- `scripts/deploy.sh` (header, around :45-47), `scripts/README.md` (around :91-97), `scripts/plan.sh` (image-tag default), `scripts/lib/common.sh` (`sc_verify_plan_common`, around :567-574)

## Required
1. **B13-3.** Correct the bootstrap text in the `deploy.sh` header and in `scripts/README.md`. The bootstrap image is reused only if no commit happened between the bootstrap plan and the full plan. After the evidence commit of the runbook, the full plan's `image_tag` is the new SHA, so `deploy.sh` builds and pushes a new image tagged with that SHA. Describe the runbook order accurately. Change comments and README text only.
2. Run and report the exact output of `bash -n scripts/deploy.sh` and `shellcheck -x scripts/deploy.sh`, one call each.

## Report
Use your role's report contract.
