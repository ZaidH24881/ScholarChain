# Phase 03 — Work order 04 — factory-engineer report

Agent status: BLOCKED-ON, owner human. The work is partly done.

## Done
- `docs/agents.md`: the script-authority block gains two rows, both with executor `dataset-engineer` and env-required `no`:
  - `datasets/scripts/validate-manifest.sh`
  - `datasets/scripts/test-validate-manifest.sh`
- New prose covers three points:
  - Authorship and ownership: both scripts are authored and owned by dataset-engineer; the ownership map is unchanged.
  - `fetch-*.sh`, `make-samples.sh`, and `lib/common.sh` are human-run only.
  - The nested `validate-manifest.sh` call inside the test is unseen by the guard (limitation 10).
- The validator `bash .claude/hooks/validate-agent-files.sh` exits 0: "57 passed, 0 failed" in hooktest, and "335 shell-level passes, 0 shell-level failures". It parsed script-authority with 12 scripts.

## Blocked
- `guard-dangerous.sh` `exec_check` refuses any path outside `.claude/hooks/*.sh` and `scripts/*` before it consults the table. The two new rows therefore have no effect yet.
- The proposed one-line fix goes in the `case "$rl" in` block, right after `scripts/*) ;;`:
  ```
      datasets/scripts/validate-manifest.sh|datasets/scripts/test-validate-manifest.sh) ;;
  ```
- The Claude Code auto-mode permission classifier DENIED this Edit, with no reason given. The agent did not retry it or use any other route. Its two comment-only edits to the guard were reverted, and `git diff .claude/` is empty.
- The probes and the optional validator check were deferred because they depend on the hook line. Proposed probe rows (rc = return code):
  - allow: dataset-engineer runs either script.
  - block: domain-engineer, test-engineer, or the orchestrator runs either script.
  - block: dataset-engineer runs `fetch-dblp.sh` or `make-samples.sh`, or `source`s `lib/common.sh`.
- Current probes: every listed case returns rc=2, including the dataset-engineer cases that should be allowed.

## Open decisions for the human
1. Approve the hook line (or apply it personally), then rerun factory-engineer for the probes, the validator check, and the comments.
2. `.claude/settings.json` has no allow rule for `bash datasets/scripts/...`, so a permission prompt is possible. The agent did not widen permissions.
3. Neither script has the execute bit set; the `bash <path>` form works without it.
4. Ratification of the `docs/agents.md` change, followed by a fresh session.
