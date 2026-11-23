# Work order 14 report: documentation-engineer (final report, saved by the orchestrator; command list summarized)

STATUS: BLOCKED-ON (four refusals recorded; health-check grace pending a human ruling; local container check placeholder)
OWNER: documentation-engineer
FILES MODIFIED: `docs/reproduce.md` (751 insertions, 69 deletions).

Sections changed: header and contents (entries 11-14); section 5 (run logs under `~/scholarchain-runs/phase-<NN>/` or `--runs-dir`); step 3 package.sh (data flags, `--data-index-only`, releasable rule, data labels, schema `/2`, stale `/1` fixed, RESULT lines); step 7 deploy.sh (schema `/2`, `data-approval` step, refusals, digest check, 7a/7b step lists, bootstrap needs data package and committed load record, record fields); step 8 smoke-test.sh (release-gate command with `--expect-digest` and `--researcher "Mengying Zhao"`, alarms step, options, smoke=full/partial); step 9 pipeline (`--label`, `--approval-ref releases/approvals/dev-pipeline-<label>.md`); step 11a collect-evidence (`--runs-dir`, `runs/`); step 12 rollback (digest check); section 6 (ERR trap exits 1); section 8 (gathered list); new section 11 "Serving data (Phase 14, Option C)" (11.1 identity by run id and hashes; 11.2 what is baked incl. the `.crc` Option A ruling; 11.3 index format and recipes; 11.4 load approval record; 11.5 the D2 and rebuild commands with stop conditions; 11.6 status); new section 12 (flags, steps, RESULT lines, one exit-code table per script); new section 13 (15-step lifecycle with who runs each step; placeholder "Local container check (placeholder)"; secret puts names only with `read -s`; Neptune commands); new section 14 (limitations: D5/D7, `/tmp` audit loss, health-check grace "PENDING HUMAN RULING", Track 1 reads the baked export, startup time and memory unmeasured).

Refusals (not retried; refusals.md rows 10-13):
- 14: compound `cd scripts && sed ...; rg -F -n "sc_check_load_approval()" lib/common.sh`: "Blocked: 'scripts/lib/common.sh' is not listed in the script-authority table. ..." (own compound command with `()`). Then read with Read.
- 32: `scripts/package.sh --env dev --help`: "Blocked: 'documentation-engineer' is not authorized to execute 'scripts/package.sh' (authorized: infra-engineer,deploy-engineer)."
- 33: `scripts/smoke-test.sh --env dev --help`: "... not authorized to execute 'scripts/smoke-test.sh' (authorized: infra-engineer,deploy-engineer,incident-responder)."
- 34: `scripts/verify-release-tree.sh --env dev --help`: "... not authorized to execute 'scripts/verify-release-tree.sh' (authorized: deploy-engineer,infra-engineer)."

Replayed: `scripts/check.sh --help` exit 0; `scripts/collect-evidence.sh --help` exit 0 (`Usage: scripts/collect-evidence.sh [--env <name>] [--phase <NN>] [--runs-dir <dir>]`). Other flags documented from the usage text and parsers read with Read (stated in 11.6). Link check: 13 relative targets exist; anchors for 11-14 match. External: Neptune manage-console-stop-start.html and ECS API_CreateService.html via aws-docs.

Unverified: real run id and hashes (D2 not run); section 13 has no observed results; "`/readyz` under image-standin does not depend on Neptune" stated, not verified; smoke-api-key exclusion by collect-evidence read from code; secret names to re-check against final Terraform outputs.
Assumptions: releasable package before the bootstrap plan at the same commit; `--expect-unready` without SC_SMOKE_API_KEY; `<phase>` written `phase-<NN>`.

## Round 2 (2026-11-22)
docs/reproduce.md: section 13 row 6 and the heading "Local container check (step 6)" now carry the procedure from `docs/agent-runs/phase-14/local-container-check.md` (human-run, not yet run; linked as source; never POST /v1/query); section 14 health-check note replaced by ruling G1 (grace 0 / omitted; read from infra/terraform/variables.tf:409-410 and dev.tfvars:49; no container health check, ECS waits only for RUNNING; ECS does not replace a task whose /readyz is 503; readiness seen only through smoke-test.sh). No other 300 s grace claim remains. Commands: rg -F, Read, Edit, ls (all exit 0). No new refusal. Round 1 refusals already recorded (refusals.md rows 10-13).

## Orchestrator note
Refusals 32-34 are the orchestrator's work-order error: WO 14 allowed `--help` of scripts whose script-authority rows do not list documentation-engineer. The agent followed policy. The `--help` replays go to infra-engineer (an executor of all three) in the review round, not to a policy change.
