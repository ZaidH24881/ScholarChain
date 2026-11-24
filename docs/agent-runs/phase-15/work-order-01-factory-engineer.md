# Work order 01: factory-engineer, state-read guard (P0-a, carry-forward 0)

Authority: P15-R1 P0-a; docs/agent-runs/phase-14/human-rulings.md, "Ruling on the state-read control gap"; phase-14/carry-forward.md items 0, 8, 9. Common rules: docs/agent-runs/phase-15/common-rules.md. Time-box: 60 minutes.

## Task
1. `.claude/hooks/guard-dangerous.sh`: refuse recursive search or listing that would read file contents or names' contents under `infra/terraform`, or under any directory that contains a `*.tfstate*` file (at any depth the command would reach, including the repository root), unless Terraform state is explicitly excluded in the command.
   - Commands: `grep`/`egrep`/`fgrep`/`ugrep`/`zgrep` with a recursive option (`-r`, `-R`, `--recursive`, clustered forms), `rg` (recursive by default when given a directory or no path), `find ... -exec` style reads, and `cat`/`head`/`tail`/`awk`/`sed -n` with a glob that could match `*.tfstate*` (for example `infra/terraform/*`).
   - Plain listing of names (`ls`, `find` without an exec action) reveals no state content; the ruling says "search or listing", so refuse RECURSIVE listing (`ls -R`, `find infra/terraform` without a `-name`/`-path` that cannot match state or an explicit state exclusion) too. Keep `ls <dir>` (not recursive) allowed.
   - Explicit exclusion means for example `--exclude=*.tfstate*`, `-g '!*.tfstate*'`, or an inclusive filter that cannot match state (`--include=*.tf`, `-g '*.tf'`, `-t scala`, `-name '*.tf'`). Named files (`infra/terraform/main.tf`) stay allowed.
   - Note: `rg` honours .gitignore, but the guard must not rely on that.
   - Do NOT break ordinary agent searches: `rg -F -n word modules/services/src` and `rg -F -n word docs scripts` must stay allowed. `rg` with no path or `.` at the repository root is refused unless excluded, because state is reachable.
   - The designated tool `Grep` (guard-paths.sh): a Grep over `infra/terraform` or the repository root without a glob or type that excludes state must be refused too, if it can be done narrowly. If it cannot, document it in limitation 19.
   - The check is on normalized command text and the existing segment splitting; keep the change small and fail-closed. Refusal text: state the rule and show an allowed form.
2. `.claude/hooks/tests/hooktest.sh` and the probes in `validate-agent-files.sh`: block cases (each command family, wrappers the guard already resolves, the repository root, a fixture directory holding a fake `x.tfstate`) that check the refusal MESSAGE, and allow cases (listed above). Fixtures only in the system temporary directory.
3. `docs/agents.md`: known limitation 19 (what stays uncovered), the hooks-table sentence, the acceptance paragraph, and a short changelog entry ("takes effect only after human ratification and a fresh session", ratified at the Phase 15 gate). Mention it supersedes the interim rule only after ratification.
4. Nothing else. No change to tool lists, ownership, script authority, or settings. The `ARGS[@]: unbound variable` defect (carry-forward 9) may be fixed only if the fix is one line.

## Verification
`bash .claude/hooks/validate-agent-files.sh` (grants: run it; no sbt). Report the pass/fail counts verbatim, and the complete list of new block and allow cases.
