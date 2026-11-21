# Phase 12 human rulings on the WO 08 review (2026-11-20, answers recorded verbatim with the option text)

- **B08-2 (loader role):** "Decouple, created now". Option text: "Create the loader role now (ECS-task trust), not attached to any service. Adds ~2 resources to the plan; the loader identity exists for review."
- **B08-1 (deployment trust):** "Named role ARN variable (Recommended)". Option text: "deployment_trusted_role_arns variable validated as arn:aws:iam::<12>:role/... (refuses :root and *); plan.sh passes your AccountFullAccessRole ARN on the command line. Docs say the role is reserved for Phase 14 automation and currently unused."
- **B08-4 (reports GetObject):** "Grant GetObject (Recommended)". Option text: "Add s3:GetObject on the same <b>-reports/reports/* resource only (within P12-R6 'get on named prefixes')."
- **Neptune alarm:** "Retune existing to 30 min (Recommended)". Option text: "One always-present Neptune CPU alarm >80% for 30 min (6x300 s); remove the count-gated second alarm. Plan-02: one fewer create."

## Orchestrator defaults for the minors (within the reviewer's suggested fixes; no human ruling needed)
- **B08-3:**
  - plan.sh keeps writing evidence to `docs/agent-runs/<phase>/`, but the default out-dir is no longer hardcoded to phase-12.
  - deploy.sh verifies that the plan's `image_tag` equals the Git SHA recorded in the plan.
  - deploy.sh allows HEAD to be a descendant of that SHA only when every commit and file in between touches only `docs/agent-runs/**`.
  - Untracked files are tolerated only under `docs/agent-runs/**`.
- **B08-5:** the paid `POST /v1/query` step in smoke-test.sh is refused under CLAUDECODE. The read-only checks stay agent-runnable.
- **B08-6, B08-7, B08-11:** as the reviewer suggested.
- **B08-8:** the infra-engineer corrects the README. The orchestrator has already corrected the WO 06 record.
- **B08-9:** the env-required column becomes `yes` for package.sh and cleanup.sh. **B08-10:** text-only correction of the guard messages.
