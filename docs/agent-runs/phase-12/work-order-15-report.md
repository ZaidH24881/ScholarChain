# Phase 12, work order 15 report (infra-engineer), recorded by the orchestrator

STATUS: COMPLETE. B13-3 is fixed with text-only changes.

## Change
The bootstrap text in the `scripts/deploy.sh` header (steps b to d) and in the `scripts/README.md` "First deploy (bootstrap order)" paragraph is corrected. No code lines changed.

The text now says:
1. The human commits the bootstrap evidence under `docs/agent-runs/`, which makes HEAD a new commit.
2. The full plan records that new SHA as both `source_git_sha` and `image_tag`.
3. deploy.sh therefore rebuilds the image from a worktree of the new SHA and pushes it under the new tag. The application code is the same, because the commits in between touch only `docs/agent-runs/`.
4. The bootstrap image is reused only when no commit happened between the two plans.

## Validation (agent-reported)
- `bash -n scripts/deploy.sh`: exit 0, no output.
- `shellcheck -x scripts/deploy.sh`: exit 0, no output.

No Terraform changed, so plan-02 remains final.
