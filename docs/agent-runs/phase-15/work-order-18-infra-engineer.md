# Work order 18: infra-engineer, repairs from review round 1

Read common-rules.md and review-report.md. Time-box 60 minutes. scripts/** only. No sbt, no IAM or Terraform change.

1. P15-1-1 (blocks the commit): in execute mode, once CLUSTER_ID is set, ANY exit of run-bounded-pipeline.sh writes the write-once record with failed status, step, reason, exit code, cluster and step IDs. Never overwrite an existing record; a record-write failure prints loudly. Also cover the case where create-cluster was sent but returned no ID. Put the record writer somewhere testable and add a check.sh self-test with stubs (no AWS); run it.
2. P15-1-3: collect-evidence.sh collects every file of experiments/*/raw run directories through the secret screen. Files over the per-file bound are gzipped (sha256 of original and of the gzip recorded) or listed as excluded with sha256 and bytes; never silently dropped. Tests.
3. P15-1-5 (unknown, not false, after run-task was sent), P15-1-6 (wait >= the sum of the loader bounds, bounded, say so), P15-1-7 (wait for VERIFY_RESULT and require it), P15-1-10 (runner side), P15-1-11 only if it is a small change.
4. Update scripts/README.md (pipeline-run-record/3 and the new flags of WO 02, 05, 16, 17).
5. bash -n, shellcheck, and all check.sh self-tests INCLUDING records and credentials (not rerun since common.sh changed). Report exact counts.
