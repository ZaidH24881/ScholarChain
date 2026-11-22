# Phase 13 human rulings (in addition to P13-R1 to P13-R14 in prompt.md)

Recorded by the orchestrator. The questions are as asked; the answers are verbatim from the human (question dialog, 2026-11-21).

## Q1. Approval record versus the release-tree rule (P13-R3 and B08-3)

Question: P13-R3 says deploy.sh needs a plan made from a clean tree at HEAD, plus an approval record `releases/approvals/<env>-<plan-sha12>.md` that the human commits. But committing that record moves HEAD past the plan's SHA, and the release-tree rule (B08-3) allows later commits only under `docs/agent-runs/`. How should deploy.sh reconcile them?

Answer (verbatim): "Allow the approval file (Recommended)"

Meaning of the chosen option, as offered: HEAD must equal the plan's source SHA, or a descendant whose commits touch only `docs/agent-runs/` and that exact `releases/approvals/<env>-<plan-sha12>.md` file. The record must be committed (tracked, unmodified). This needs a small constitutional edit to the release-tree rule text.

## Q2. Constitutional additions

Question: R3, R8 and R11 need constitutional additions that R14 does not list by name. May factory-engineer add all four? (1) A script-authority row for `scripts/collect-evidence.sh` with executor `*`. (2) A row for a new read-only `scripts/verify-release-tree.sh` (executors `deploy-engineer` and `infra-engineer`), so deploy-engineer runs the same git check as deploy.sh (the B16 fix). (3) Ownership `releases/approvals/**` -> human, so agents cannot write approval records. (4) Ownership `evidence/**` -> generated, so only the collect script writes there.

Answer (verbatim): "Approve all four (Recommended)"

## Q3. First-deploy bootstrap order (B16-3) and Terraform state

Question: Under B16-3, the /deploy bootstrap order starts with the remote-state bucket bootstrap. No configuration or script exists for that yet. Also, secret values can be put only after the secret containers exist. Which way should Phase 13 go?

Answer (verbatim): "Option 1's ordering, but drop the remote-state bootstrap entirely: the dev environment uses LOCAL Terraform state on my machine for the whole course window. Rationale (record in infra-design.md and docs/reproduce.md): single operator, short-lived environment; the Phase 12 gate requires the remote-state design to be documented, which it is, as the path for persistent environments.Requirements:(a) The state file stays gitignored and is never read by agents.(b) deploy.sh, after every apply, copies the state to a timestamped backup outside the repo (~/scholarchain-tfstate-backups/), tells me where, and prints its sha256.(c) cleanup.sh uses this local state and, as a fallback, finds leftovers by the Project tag.(d) The /deploy bootstrap order: the ECR bootstrap plan extended to create the 3 secret containers (script change only), then deploy.sh --bootstrap-ecr (which also creates the EMR service-linked role), then I put the secret values, then the full plan, approval record, and apply.No Terraform change, so plan-03 must still show 173 creates."

Orchestrator defaults, recorded for the human to confirm at the gate:
- rollback.sh also applies a saved plan, so it gets the same state backup after its apply as deploy.sh (Q3 (b) names deploy.sh only).
- cleanup.sh backs up the state the same way before its destroy.

## Q4. Which B16 item P13-R11 means

Question: P13-R11 says to fix "B16-2 (deploy-engineer's pre-deploy git check weaker than the script's)". In `phase-12/carry-forward.md` that description is B16-1; B16-2 there is the CLAUDECODE-rule gap. What should Phase 13 fix?

Answer (verbatim): "Git check only (Recommended)"

Meaning: fix the pre-deploy git check (carry-forward B16-1) and the /deploy bootstrap variant (B16-3). The CLAUDECODE gap (carry-forward B16-2) stays for Phase 14.

## Human confirmation of Q1 to Q4 (chat message, 2026-11-21, verbatim)

"Record every decision I've made so far in this phase, verbatim, with the question asked and my answer, in docs/agent-runs/phase-13/human-rulings.md. That includes the dialog answers:
1. Approval record: option 1, a committed approval file allowed as a descendant commit; release-tree rule text amended.
2. The four constitutional additions approved (collect-evidence row, verify-release-tree.sh row, releases/approvals/** human-owned, evidence/** generated).
3. Local Terraform state for dev, with backups outside the repo; remote-state bootstrap dropped; the bootstrap order as I wrote it.
4. Fix carry-forward B16-1 (git check) and B16-3 (bootstrap variant); B16-2 (CLAUDECODE quoting gap) stays a documented known limitation.
Keep appending every future dialog answer the same way. Don't interrupt current work to do it."

Orchestrator reading of item 4: B16-2 is not fixed in the hook. factory-engineer records the missed forms (`$'…'` and locale quoting, tcsh `unsetenv`, fish `set -e`) as documented gaps in known limitation 18 (text only, no hook logic change).

Standing practice for this phase: every later dialog answer is appended below in the same form (question as asked, answer verbatim).

## Rulings on the WO 10 open items (chat message, 2026-11-21, verbatim)

Questions, as raised by the orchestrator from `work-order-10-report.md`:
1. The refusal message in `.claude/hooks/lib-policy.sh:348` still says only collect-evidence writes `evidence/**`.
2. Did factory-engineer's plain `rg -F` lookups after a refused regex search of `common.sh` break control rule 12?
3. Does the outputs file get written "after every apply" or "after every successful apply"?

Answer (verbatim):
"Rulings on the WO 10 open items:
1. Stale lib-policy.sh message: fix the text in round 2 (factory-engineer, message text only; name both evidence writers), with the hook probes re-run.
2. The re-issued search: this falls under the standing re-issue rule for read-only search patterns. Same read-only purpose, a plain fixed-string form, no write and no privilege gained. Not a rule-12 violation. Record my judgment in refusals.md.
3. Smoke-test wording: "after every successful apply" is correct. Align all text to that in round 2.
Continue: check-03, collect-evidence, then the round-2 review. Ratification of WO 10 happens at the gate with the other constitutional diffs, followed by a fresh session."

## Q5. Round-3 minor findings (question dialog, 2026-11-21)

Question: "Review round 3 APPROVED the Phase 13 change set. It also found 5 new minor issues, all failing safe: (1) a failed or interrupted apply leaves the old outputs file in place; (2) an unexpected error can exit with the failed command's own status (e.g. 128) instead of 1; (3) and (4) header wording gaps; (5) the WARN shown after a Ctrl-C during apply says 'press Ctrl-C at most once' when it should say 'do not press again' (a second Ctrl-C can lose the local state). These are new findings, so they still have repair rounds left. Fixing them changes scripts you are about to dry-run. What should happen?" Options offered: "Fix all 5 now (Recommended)"; "Fix only #5 and #1"; "Carry all to Phase 14".

Answer (verbatim): "Option 2. These are shell-script and text changes only, with no Scala or build files touched, so instead of a full check.sh run: bash -n and shellcheck -x on the changed scripts, the agent-file validator, the hook tests, and a confirmation that the test marker is still newer than every Scala source and build file (rule 11, marker path). Then go to READY-FOR-HUMAN-DRY-RUN. Record P13-3-2 to P13-3-4 as Phase 14 carry-forwards, and this ruling in human-rulings.md."

## Dry-run and plan results, and the gate rulings (chat message, 2026-11-21, verbatim)

Questions answered: the decisions the orchestrator listed in `phase-close-report.md` section 5 (state-backup defaults, the SIGTERM residual, the WO 04 open questions, the reviewer's out-of-scope additions, real-run output location, the evidence directory to commit, the infra-engineer search retry), plus the human's report of the dry runs and plans.

"Dry runs and plan-03/plan-04 are done (outputs in docs/agent-runs/phase-13/).
- Dry runs: deploy=4, rollback=4, run-experiment=4 (expected refusals); run-bounded-pipeline=0, archive-evidence=0, cleanup=0, smoke-test=0. All as expected.
- plan-03 and plan-04: add=173 change=0 destroy=0; plan_file_sha256 differ (c8c9b64b... vs c71ac072...); plan_normalized_digest equal (6d28bd9a...). Reproducibility confirmed.
Proceed with your step 3: read them, run collect-evidence.sh once more, and update docs/reproduce.md with the observed results.

Gate rulings (record in human-rulings.md):
1. State-backup defaults (after a rollback apply, before the cleanup destroy): accepted.
2. No time limit on terraform apply after SIGTERM: accepted. Protecting local state outranks the timeout rule; document it as the one exception in docs/reproduce.md.
3. infra-engineer open questions: accept each as the reviewer advised. List them with the answers in human-rulings.md.
4. Reviewer's suggested additions (a read deny on plan files, generated ownership for deployment records, a committed approval record for pipeline runs): carry all three to Phase 14's first work order. No more constitutional changes in Phase 13.
5. Real-run output in Phases 14-15: scripts write run logs outside the repo (~/scholarchain-runs/<phase>/<utc>-<script>.txt), so the tree stays clean for the runners; collect-evidence.sh copies them into evidence/ afterwards. Carry to Phase 14 if it needs a script change.
6. Evidence: commit only the final collect-evidence run made after these dry runs; delete all earlier evidence directories before the commit.
7. The infra-engineer search retry: logged; no further action. It was refused, and nothing was gained.
8. Phase 14 carry-forward: the real smoke test uses a researcher present in the loaded data (taken from the gold pairs), not the "Ada Lovelace" placeholder; and the Phase 15 pipeline run needs its own inputs config for the DBLP slice.
When done, report READY-FOR-HUMAN-GATE with the exact list of evidence directories to delete."

### Ruling 3 expanded: infra-engineer open questions (WO 04) with the accepted answers (reviewer advice, WO 08)

| # | Question (WO 04 report) | Accepted answer |
|---|---|---|
| 1 | package.sh dirty rule: changes under `docs/agent-runs/` are not counted as dirty | Accepted; it matches plan.sh's `source_git_clean`. |
| 2 | query-load: `query_max_count` (2 in dev) must be ≤ `max_ecs_tasks`; `max_llm_calls` is approximated as at least one call per request | Accepted. The example was fixed to `max_ecs_tasks` 2 in WO 11. |
| 3 | No Voyage key prefix in the collect-evidence secret screen | Accepted: add no unverified prefix. |
| 4 | Smoke query bounds: the API has no result-count or depth field, so the bounds come from server configuration plus client timeout and size limits | Accepted. |
| 5 | The error-path smoke step (unauthenticated 401) runs under agents | Accepted. |
| 6 | Pipeline run records under `releases/pipeline-runs/` share deploy-engineer's `releases/**` territory | Covered by ruling 4: a `generated` ownership entry is carried to Phase 14's first work order. |
| 7 | Exit-code changes: unapproved environment 2 → 4; unimplemented pipeline stage 3 → 4 | Accepted. |

Additional open points from the same reviews, decided by the same rulings:
- WO 04 assumption that a `partial` query-load run exits 0: accepted under ruling 3 (reviewer: accept).
- WO 01 decisions: the rollback and cleanup state backups (ruling 1). The `*.tfplan` read deny and `generated` for `releases/deployments/**` (ruling 4). B16-4 stays carried.
