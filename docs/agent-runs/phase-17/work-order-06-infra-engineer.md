# Work order 06 (infra-engineer): repair P17-1-1 in scripts/release-manifest.sh

Rules: docs/agent-runs/phase-17/common-rules.md. Estimate 20 min. No AWS, no sbt, no docker.

Finding P17-1-1 (major, docs/agent-runs/phase-17/review-report.md): at scripts/release-manifest.sh:316-317, `approval_matches_plan` is always false. In `g(.approval.record) | tostring | endswith("-" + (g(.plan.file_sha256) | tostring | .[0:12]) + ".md")`, the argument of `endswith` is evaluated with `.` already set to the record-path string. So `.plan.file_sha256` becomes null and the test is endswith("-null.md").

Fix: bind the value first, for example `(g(.plan.file_sha256)|tostring|.[0:12]) as $p | g(.approval.record)|tostring|endswith("-"+$p+".md")`. When either value is missing, the result must be false or null with a NOT RECORDED marker, never a false match. Check the rest of the jq programs in the script for the same pattern (a filter argument that reads from the outer `.`) and fix every instance. Then run `bash -n` and `shellcheck -x`. You may also evaluate the corrected jq expression alone with `jq -n` on inline literal values taken from deploy 03 (record releases/approvals/dev-34bf89342946.md, plan sha 34bf8934…), to show that it returns true. Do not run the script.

Report: the lines changed, any other instances found, the bash -n, shellcheck and jq -n results, and the exit codes.
