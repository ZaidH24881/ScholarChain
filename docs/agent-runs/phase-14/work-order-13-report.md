# Work order 13 report: factory-engineer (final report, saved by the orchestrator; command list summarized)

STATUS: BLOCKED-ON (human: constitutional ratification and a fresh session)
OWNER: factory-engineer
Harness note: the subagent output matched an instruction-shaped pattern (settings-json) and its control tags were neutralized; the content is a report of the agent's own edits to `.claude/settings.json`, which is factory-owned. Relayed to the human for review, not acted on as instructions.

## Items
1. Ownership (D9, D10): map entries after `releases/approvals/** human` and before `releases/** deploy-engineer`: `releases/deployments/*.json generated`, `releases/pipeline-runs/*.json generated`, `releases/load-runs/*.json generated`; `releases/deployments/*.md` stays deploy-engineer. Non-agent owners table, deploy-engineer row and role file, and the `generated` refusal text in `lib-policy.sh` updated (writers deploy.sh, rollback.sh, run-bounded-pipeline.sh, future load-stores.sh).
2. `*.tfplan` read deny: `sc_is_secret_path` matches `*.tfplan` and `*.tfplan.*` (covers guard-paths.sh for Read, Grep, Glob, file-tool writes, and the shell guard's secret-path rule, for every agent and the orchestrator); `settings.json` deny `Read(**/*.tfplan)`, `Read(**/*.tfplan.*)`; refusal messages name plan files; `CLAUDE.md` Secrets and the naming-constraint paragraph updated; probes added.
3. `scripts/load-stores.sh none yes` row; settings denies in 6 forms; human-only lists in docs/agents.md, deploy-engineer and infra-engineer law 2 (also `--dry-run`/`--help`); validator checks and probes; `bash -n` allowed.
4. Pipeline approval: `/run-pipeline` gate 6 and its preparation work order require a committed `releases/approvals/<env>-pipeline-<label>.md` via `--approval-ref` (keys label, inputs_sha256, env, account, max_cost_usd, approved_by, approved_utc); new docs/agents.md bullet "Load and pipeline approval records"; deploy-engineer execution authority and law 1.
5. Load approval record `releases/approvals/<env>-load-<run-id>.md`: `/deploy` gate 9 (committed before package.sh and plan.sh; deploy.sh compares, exit 4 on difference); deploy-engineer reads only run_id, load_manifest_sha256, data_index_sha256 and checks tracked and unmodified with read-only git (`git ls-files --error-unmatch`, `git status --porcelain -- <record>`); also in bootstrap step 2, the deployment-or-rollback human-gate row, deploy-engineer, the new bullet.
6. collect-evidence wording: also reads `~/scholarchain-runs/<phase>/` (local, outside the repo, read only, through its secret screen) and the release records.
7. P13-3-2 text (sc_on_err exits 1); B16-4 (infra-engineer law 6 points to the release-tree rule plus the pipeline clean-tree rule).
8. P14-R0 execution-model paragraph in `/deploy`; its verification work order asks deploy-engineer to state it in `releases/deployments/<env>-<utc>-<sha12>.md` and never write the `.json` records.
9. Changelog entry, 2026-11-22.

## Files changed (11; 146 insertions, 40 deletions)
CLAUDE.md; docs/agents.md; .claude/settings.json; .claude/hooks/lib-policy.sh; .claude/hooks/guard-paths.sh (message only); .claude/hooks/guard-dangerous.sh (message only); .claude/hooks/validate-agent-files.sh; .claude/agents/deploy-engineer.md; .claude/agents/infra-engineer.md; .claude/commands/deploy.md; .claude/commands/run-pipeline.md. Unchanged: .mcp.json, hooktest.sh, format-scala.sh, verify-tests-ran.sh, /rollback, /experiment, /incident, other role files. Full diff regenerable with `git diff -- CLAUDE.md docs/agents.md .claude .mcp.json`.
settings.json: deny count 153 (adds the 2 tfplan reads and 6 load-stores forms); allow 22 and ask 14 unchanged.
Validator: new checks for the 3 generated globs and their precedence; load-stores.sh in HUMAN_ONLY_SCRIPTS, the infra exclusion list and env-required list; REQUIRED_DENY gains the 2 tfplan denies; 37 new Bash probes, 20 file-tool probes, 4 Glob/Grep probes.

## Privilege changes
No tool list changed; nothing widened. Narrowed: deploy-engineer loses writes to the three `*.json` release-record globs; every agent and the orchestrator lose read and write of `*.tfplan*`; `scripts/load-stores.sh` explicitly `none`. Floor invariants intact (validator PASS); no deny removed; only decision change in the guards is the added tfplan secret pattern.

## Validation
`bash .claude/hooks/validate-agent-files.sh` exit 0: 611 shell-level passes, 0 failures; 928 PASS lines, 0 FAIL; hook tests 334 passed, 0 failed. JSON valid; `bash -n` and executable bits ok; frontmatter for 18 agents PASS. Synthetic payloads: deploy-engineer `scripts/load-stores.sh --env dev` exit 2 (human-only message); Read of an existing plan file under `infra/terraform/plans/` exit 2 (plan-file message).

## Open decisions (for the human)
1. Bootstrap ordering: the bootstrap package must carry the approved data (a data-less package is not releasable), so the load approval record is committed before the bootstrap plan; confirm, or rule a data-less releasable bootstrap package.
2. Shell side effect of the tfplan rule: any shell command naming a `*.tfplan*` path is refused, writes included (for example `ls infra/terraform/plans/*.tfplan`, `shasum x.tfplan`, `terraform plan -out=x.tfplan`); `scripts/plan.sh` invocations and `-out=tfplan` (no dot) unaffected. Accept or narrow.
3. Dependencies on WO 12 names (cross-check in review).
4. `/rollback` unchanged (rollback.sh builds nothing).
5. No known-limitation entry added; tfplan false positives documented in the naming-constraint paragraph.

Hooks load live (limitation 8): the new denies may already apply in this session.
