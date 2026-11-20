# Phase 11, WO 30 first-issue report (infra-engineer). Archived and summarized by the orchestrator, 2026-11-20.

STATUS: BLOCKED-ON (refusal, partial edits).

## Refusal (verbatim)
"ScholarChain policy BLOCKED this action. Blocked: 'infra-engineer' is not authorized to execute 'scripts/run-bounded-pipeline.sh' (authorized: deploy-engineer). Command: rg -n "\baws (s3|emr|sts|s3api)" /Users/zaidhaidry/ScholarChain/scripts/run-bounded-pipeline.sh"

Cause: the known banned-character false positive. A regex containing `(`, `|` and `\` made the guard split the command and read the script path as a command word. The script was never run, and the agent did not retry. Re-issued under the banned-character rule; no human ruling is needed.

## Done in `scripts/run-bounded-pipeline.sh`
**B05-6 (region, profile, credentials)**
- Defaults are `us-east-2` and `scholarchain`.
- Step 02 refuses any other region or profile with exit 4, in dry run and execute alike, before any AWS call. It also refuses a conflicting `AWS_PROFILE` or `AWS_DEFAULT_PROFILE`.
- `--execute` refuses static key environment variables (dry run only warns).
- A KMS ARN must be in us-east-2.
- An `awsp` wrapper adds `--profile` to every aws call.
- There were no `us-east-1` literals in `scripts/**`.

**B05-8 (cost)**
- `HARD_MAX_COST_CAP_USD` goes from 25 to 8: one third of the $24 monthly limit, which stays below the $12 notification.
- The estimate now adds EBS (floor $0.02 per instance-hour) and S3/logs (floor $1.00 per run), and counts hours as ceil((runtime + idle) / 3600). Worst case is about $4.24.
- New `SC_EMR_IDLE_TIMEOUT_SECONDS` (default 900, range 300 to 3600), passed to `--auto-termination-policy IdleTimeout`.

## Not done
- `scripts/config/bounded-pipeline.dev.example.conf` still has `SC_AWS_REGION=CHANGE_ME`, which the new check rejects, so dry runs regress. The new keys and the cap comment are also missing there.
- No `bash -n` run.
- No confirmation that no bare `aws` call remains.

## Unverified assumptions and risks
- Prices were not checked.
- `--auto-termination-policy` together with `--auto-terminate` on emr-spark-8.0.0 was not checked.
- NAT or other standing network cost is not in the estimate.
