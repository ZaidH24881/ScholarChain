# Phase 13 review report

## Round 1 (WO 08, code-reviewer, 2026-11-21): REQUEST_CHANGES

4 majors and 10 minors were verified. Nothing reviewed contradicts plan-02's 173 creates: there is no `*.tf` or `*.tfvars` change, no new backend, and no new resource.

| Id | Sev | Finding | Evidence | Owner |
|---|---|---|---|---|
| P13-1-B08-1 | major | `.gitignore:23 target/` matches at any depth. collect-evidence copies into `evidence/<dir>/.../target/...` (`collect-evidence.sh:106-107, 114, 196`). `git add evidence/` would commit 4 of 148 files, and archive-evidence `verify-sums` refuses on a clean clone (`archive-evidence.sh:180`). | `.gitignore`; the evidence directory (Glob) | infra-engineer (path remap); documentation-engineer |
| P13-1-B08-2 | major | `_sc_attempts` prints RETRY to stdout (`common.sh:401`). `sc_aws_stdout` captures it (`:471-479`), so run-bounded-pipeline values get corrupted (`:372, 386, 1189, 1258, 1287`): the account mismatch, `refuse_existing`, and `INDEX_KEYS` (which makes `die` fire after a paid EMR run). | `common.sh`; `run-bounded-pipeline.sh` | infra-engineer |
| P13-1-B08-3 | major | deploy.sh trusts the manifest's JSON fields and that the image ID exists (`deploy.sh:275-297`). A dirty build carries the same revision label (`package.sh:129-130`, `common.sh:1370-1371`). A hand-edited manifest under `target/package/` can therefore push a dirty image under the clean, immutable SHA tag. | `deploy.sh`; `package.sh`; `common.sh` | infra-engineer |
| P13-1-B08-4 | major (latent) | smoke-test.sh without `--terraform-outputs` runs `terraform output -json` against the local state (`smoke-test.sh:162-171`), and smoke-test.sh is agent-runnable. That contradicts Q3 (a). No script writes a sanctioned outputs file. | `smoke-test.sh`; `common.sh:1098-1112` | infra-engineer; factory-engineer and human (plan.sh row, optional) |
| P13-1-B08-5 | minor | TOCTOU: the plan file is checksummed at `deploy.sh:194` and applied at `:362`, after an image push of up to 1800 s. The same pattern is in rollback.sh. | `deploy.sh`; `rollback.sh` | infra-engineer |
| P13-1-B08-6 | minor | An existing immutable ECR tag counts as success without a digest comparison (`common.sh:1396-1401`). | `common.sh` | infra-engineer |
| P13-1-B08-7 | minor | The 30 s SIGKILL grace also applies to `terraform apply` (`common.sh:108, 337-343`). A killed apply can lose state. | `common.sh` | infra-engineer |
| P13-1-B08-8 | minor | `/deploy` bootstrap step 6 leaves out committing the deployment record (`deploy.md:69`; compare `deploy.sh:49, 434`). | `deploy.md` | factory-engineer |
| P13-1-B08-9 | minor | `docs/agents.md:190` gives verify-release-tree exit codes 0/2/4. The script also uses 3, and 1 through `sc_fail`. | `docs/agents.md`; `verify-release-tree.sh` | factory-engineer |
| P13-1-B08-10 | minor | "evidence/** is written only by collect-evidence.sh" is false: archive-evidence.sh writes `evidence/<name>-cloudwatch/` (`:146, 265`). | `docs/agents.md:60`; `reproduce.md:674-675` | factory-engineer; documentation-engineer |
| P13-1-B08-11 | minor | Stale statements in `docs/reproduce.md`: line 69 (Docker version), 705-707, 718, and 720. | `reproduce.md` | documentation-engineer |
| P13-1-B08-12 | minor | The check.sh schema-validation step only checks that `$schema` is present. It does no meta-schema check and validates no instance beyond the manifests (`check.sh:221-236`). | `check.sh` | infra-engineer |
| P13-1-B08-13 | minor | smoke-test.sh says "smoke test passed" (exit 0) when the bounded query never ran (`:513-515, 590`). | `smoke-test.sh` | infra-engineer |
| P13-1-B08-14 | minor | run-experiment.sh sets `RUN_STATUS=completed` even when every request fails (`:385`). It creates the append-only raw directory (`:313`) before the account check (`:322`). | `run-experiment.sh` | infra-engineer |

Checks that passed (no finding):
- strict mode and traps;
- the CLAUDECODE refusal runs first in all six human-only scripts;
- every aws and terraform call goes through a timeout helper, and curl uses `--max-time`;
- the dry-run paths read are pure;
- `sc_verify_release_tree` matches Q1 (ancestry, per-commit `diff-tree -m`, the record committed at HEAD and unmodified, symbolic links refused);
- the bootstrap filter allows only the ECR repository, its lifecycle policy, and the 3 secret containers;
- the normalized digest is sorted, with unknowns removed and only hashes written, and `--plan-number` refuses an overwrite;
- the budget checks;
- the jq validator mirrors the schema;
- no secret value is printed;
- only placeholder account IDs appear;
- storage-contract.md is accurate;
- the constitutional diff is within the authorized scope.

The reviewer's advice on the open questions is in the WO 08 report and summarized in `phase-close-report.md`.

## Round 2 (WO 13, code-reviewer, fresh context, 2026-11-21): REQUEST_CHANGES (8 minors, all fail safe; no critical or major)

Round-1 status:
- **CLOSED:** B08-1, 2, 3, 4, 5, 6, 7, 8, 11, 12, 13, 14.
- **PARTIAL:** B08-9 (the script header still leaves out exit 1, now P13-2-5) and B08-10 (the hook text still names one writer, now P13-2-3).

| Id | Sev | Finding | Evidence | Owner |
|---|---|---|---|---|
| P13-2-1 (was ORCH-1) | minor | False `STEP … FAIL` markers. `set -E` makes command substitutions inherit the ERR trap, and the `\|\| rc=$?` guard does not reach the inner `$(git check-ignore … \| tr …)`. Under pipefail the expected exit 1 runs `sc_on_err` in the subshell. The fix from round 1 (B08-1) introduced it. | `collect-evidence.sh:93, 257, 297`; `common.sh:191-196, 217`; `collect-evidence-02-output.txt` | infra-engineer; documentation-engineer |
| P13-2-2 | minor | The same mechanism, inferred: `run-bounded-pipeline.sh:1225` (`if LOG_TEXT="$(awsp s3 cp … \| gzip -dc)"`) and `:1287`. A paid run could print false ERROR and FAIL lines. Possible further case: `common.sh:872`. | as listed | infra-engineer |
| P13-2-3 | minor | Text naming one writer of `evidence/**`: `lib-policy.sh:348`, `validate-agent-files.sh:271` (comment), `collect-evidence.sh:55-56`. | as listed | factory-engineer; infra-engineer |
| P13-2-4 | minor | "after every apply" or "after each apply" where the ruling says "after every successful apply" (outputs file). | `deploy-engineer.md:28`, `incident-responder.md:18`, `deploy.md:55`, `incident.md:17`, `rollback.md:36`, `docs/agents.md:351` (changelog), `archive-evidence.sh:19`, `run-experiment.sh:123` | factory-engineer (6); infra-engineer (2) |
| P13-2-5 | minor | The `verify-release-tree.sh` header leaves out exit 1 (`:23, :44`). The `rollback.sh:39` consumer list leaves out run-bounded-pipeline. | as listed; `reproduce.md:828` | infra-engineer; documentation-engineer |
| P13-2-6 | minor (fails safe) | The manifest directory is described as `<plan sha12>`; the code uses the git SHA prefix. | `deploy.sh:27`; `reproduce.md:413` (code: `deploy.sh:300`, `package.sh:104`) | infra-engineer; documentation-engineer |
| P13-2-7 | minor | The SIGTERM-only path has no upper bound, and Ctrl-C skips the state backup (no INT or TERM trap). The watchdog can outlive the script. | `common.sh:368-370, 393, 1407-1408, 217-218` | infra-engineer; documentation-engineer |
| P13-2-8 | minor | One RETRY line goes to stdout. | `archive-evidence.sh:344` (rule at `common.sh:28, 51`) | infra-engineer |

Regression checks: no further finding (stdout and stderr, digest rules, outputs file, dry-run purity, meta-check, B08-14, WO 10 diff).

Residual risks noted by the reviewer:
- a stale outputs file if `terraform output` fails after a successful apply;
- an agent-run smoke test still needs exported credentials (fails safe);
- a `git rev-list` failure hidden at `common.sh:813` (later checks still apply);
- digest rule (c) compares config digests only (advice).

## Round 3 (WO 17, code-reviewer, fresh context, 2026-11-21): APPROVE

All of P13-2-1 to P13-2-8 are CLOSED. P13-2-7 is closed with an accepted design residual: after SIGTERM there is no upper bound, and the human should accept that at the gate. No critical or major finding remains.

Regression review:
- `sc_tf_apply` and `sc_timeout` constructs are valid in bash 3.2. The exit codes pass through correctly, and the state backup runs on every return path.
- No dry-run path can reach `sc_tf_apply`.
- No approval gate is weakened; the rev-list check is now stricter.
- No secret is printed.

New minor findings:

| Id | Sev | Finding | Evidence | Owner |
|---|---|---|---|---|
| P13-3-1 | minor (fails safe) | A failed, timed-out, or interrupted apply does not retire the old outputs file. A TERM-only interrupt in which Terraform still finishes with exit 0 produces no outputs file and no deployment record. | `common.sh:1567-1580`; `deploy.sh:399-435`; `rollback.sh:243-261` | infra-engineer; documentation-engineer |
| P13-3-2 | minor (fails safe) | `sc_on_err` does not exit, so the script ends with the failed command's status (for example 128), outside the documented 0-4 set. The headers and `docs/agents.md:190` say "1". | `common.sh:202-207, 250`; `verify-release-tree.sh:23-24` | infra-engineer; factory-engineer |
| P13-3-3 | minor (docs) | The state paragraphs in the deploy, rollback, and cleanup headers leave out the backup after an INT or TERM interruption. | `deploy.sh:85-88`; `rollback.sh:43-47`; `cleanup.sh:91-92` | infra-engineer |
| P13-3-4 | minor (cosmetic) | The verify-release-tree header does not name the exit-2 and exit-4 cases. | `verify-release-tree.sh:13-24` | infra-engineer |
| P13-3-5 | minor (safety wording) | The WARN printed after a Ctrl-C during apply says "press Ctrl-C at most once", which can be read as allowing a second press. A second Ctrl-C can lose the local state. It should say "Do not press Ctrl-C again" (as `:409` already does). | `common.sh:1530` | infra-engineer |

Residual risks noted by the reviewer:
- The signal and watchdog paths have no runtime test; first exercised in the human's real deploy.
- A tiny watchdog race at `common.sh:400-403`.
- A second signal during the backup.
- HUP is not handled during apply.

The reviewer advised a bash 3.2 probe by test-engineer. The orchestrator did not route it: no file under `tests/**` can be executed outside sbt (script authority). The fix is verified instead by a re-run of collect-evidence that shows no false FAIL lines.
