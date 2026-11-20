# Phase 11, work order 30: bounded-pipeline script region and cost (ruling 9)

Owner: `infra-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` ruling 9 (a), (b); account facts in `docs/spec/aws-account-setup.md`.
Territory: `scripts/**` (and `infra/terraform/**` if needed; it is empty today).

Read first:
- `docs/agent-runs/phase-11/common-rules.md` (binding)
- `work-order-05-report.md` (B05-6, B05-8)
- `docs/spec/aws-account-setup.md`

**R1: no AWS calls of any kind, no aws CLI, no Terraform, no reading ~/.aws.** Use syntax checks only.

## Re-issue note (2026-11-20)
The first issue made most of the script edits. Read `work-order-30-first-issue-report.md` and stopped after a banned-character refusal. Your remaining tasks:
1. Finish `scripts/config/bounded-pipeline.dev.example.conf`:
   - `SC_AWS_REGION=us-east-2`, documented as the only allowed value
   - `SC_AWS_PROFILE=scholarchain`
   - `SC_EMR_IDLE_TIMEOUT_SECONDS=900`
   - `SC_COST_EBS_USD_PER_INSTANCE_HOUR=0.02`
   - `SC_COST_S3_LOGS_USD_PER_RUN=1.00`
   - change the cap comment to 8
2. Confirm that no bare `aws` call remains. Do this by reading the whole script with Read. Do not search with any pattern that contains `(`, `)`, `\`, `$`, `|`, `>`, `;`, `[`, `]`, `*` or `?`. If you search at all, use `rg -F -n "aws "` only.
3. Run `bash -n scripts/run-bounded-pipeline.sh`.
4. Review the first issue's edits for correctness, and fix any defect in your territory.

Search ban, restated: never use a regex.

## Required (original)
1. **B05-6 (region).** In `scripts/run-bounded-pipeline.sh` and `scripts/config/*.conf`, make the region required, with `us-east-2` as the documented default. The script must refuse any other region at the configuration step, before any upload. Replace every `us-east-1` in `scripts/**`. The script must use profile `scholarchain` (temporary `aws login` credentials) explicitly, or document that `AWS_PROFILE=scholarchain` is required, and refuse otherwise. No long-term keys.
2. **B05-8 (cost).**
   - Lower `HARD_MAX_COST_CAP_USD` so that a single run cannot reach the $24 monthly account limit, and leave headroom for S3, EBS and logs. Propose a value and justify it.
   - Include S3, EBS and logs in the estimate, or document the margin.
   - Add `--auto-termination-policy IdleTimeout=<bounded>` to cluster creation, so that a cluster that never reaches its steps still terminates.
3. `scripts/run-bounded-pipeline.sh` is in the script-authority table. Its name, `--env` handling and executors stay unchanged.

## Commands
`bash -n scripts/run-bounded-pipeline.sh`. Run `shellcheck` only if it is installed and needs no network. Never execute the script.

## Report
Use your role's report contract, with the syntax-check output.
