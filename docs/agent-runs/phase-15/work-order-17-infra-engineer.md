# Work order 17: infra-engineer, script integration and verification (starts only after WO 01 reports the guard repaired)

Read common-rules.md and work-order-02-, -03-, -04-, -05-, -16-report.md. Time-box 60 minutes. Owned: `scripts/**`, `infra/terraform/**` (fixes only). One simple command per Bash call; a refusal ends that line of work.

The checks below were refused earlier by a guard crash, not by policy; the policy owner has repaired the guard, so this is a new request in a fresh context (control rule 9). If the same crash recurs, stop and report.

1. Apply WO 05 patches 1 and 2 (work-order-05-report.md).
2. `chmod 755 scripts/load-stores.sh`; `bash -n` and `shellcheck -x` on every changed script (load-stores, collect-evidence, run-bounded-pipeline, run-experiment, deploy, rollback, smoke-test, check, lib files).
3. `scripts/check.sh --evidence-selftest`, `--load-selftest`, `--experiment-selftest` (narrow gates, no sbt). Fix defects and rerun.
4. `terraform fmt -check -recursive`, `terraform validate`, the offline tests, and the repository's security scan in its existing form if the tool is installed; triage each finding.
5. Reread every edit in run-bounded-pipeline.sh (WO 04 could not) and list consumers of run-record schema /2.
6. `aws s3 cp --no-overwrite`: confirm from AWS documentation (aws-docs) whether it sends If-None-Match; if not established, replace it with put-object --if-none-match per object with bounded concurrency.
Report exact results, including anything not run.
