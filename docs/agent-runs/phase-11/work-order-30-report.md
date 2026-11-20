# Phase 11, work order 30 report (infra-engineer, re-issue): B05-6, B05-8. Archived and summarized by the orchestrator, 2026-11-20.

STATUS: COMPLETE (scripts/** only; no source or build files changed)
OWNER: infra-engineer

The re-issue completed the first issue's work (see `work-order-30-first-issue-report.md`).

Changes to `scripts/config/bounded-pipeline.dev.example.conf`:
- `SC_AWS_REGION=us-east-2`, documented as the only allowed value.
- `SC_AWS_PROFILE=scholarchain`.
- `SC_EMR_IDLE_TIMEOUT_SECONDS=900` (range 300..3600).
- `SC_COST_EBS_USD_PER_INSTANCE_HOUR=0.02` and `SC_COST_S3_LOGS_USD_PER_RUN=1.00`.
- The cap comment now says 8, and refers to the $24 account limit.

Change to `scripts/run-bounded-pipeline.sh`: one comment correction only. The worst case is 3 × 4 × (0.25 + 0.02) + 1.00 = 4.24 USD.

Verification:
- **Whole-script read:** every AWS CLI call goes through `awsp` (`aws --profile "$SC_AWS_PROFILE"`, line 265) with `--region "$SC_AWS_REGION"`. There is no bare call outside the wrapper.
- **Region:** `rg -F "us-east-1" scripts` finds no matches.
- **Syntax:** `bash -n` exits 0. shellcheck is not installed.
- **First-issue logic:** the re-issue agent reviewed it and found no defects.
- **Process:** no refusals, the script was never executed, and there was no AWS access.

Manual action for the human:
- Review the script and example-config diff.
- Sign off on the per-run cap of 8 USD.
- Before the first `--execute`, confirm that `--auto-termination-policy` together with `--auto-terminate` is accepted on emr-spark-8.0.0. If it is not, create-cluster fails before any cluster exists, so the failure costs nothing.

Assumptions and risks:
- The 0.25 USD per instance-hour rate is an assumption; the human supplies the real rate.
- The EBS and S3 allowances are estimates.
- NAT and other standing network costs are excluded from the estimate.
