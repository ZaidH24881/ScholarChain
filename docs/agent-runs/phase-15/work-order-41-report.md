# Work order 41 report: infra-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (review, full check). Modified tests/emr-security-groups.tftest.hcl, modules/network/main.tf (header comment only), docs/infra-design.md, scripts/check.sh (+7, step 10d). No refusal, no AWS call, no plan.
P15-6-1: distinct prefix-list IDs, sorted-list comparison, header narrowed; swap mutation and duplicate-content-key mutation each exit 1, restored. A new rule resource on the EMR groups cannot be detected in a tftest (review only). Ingress comparison not mutated.
P15-6-2: gate 10d added. P15-6-5: header corrected. P15-6-3: rollback paragraph, checked against rollback.sh:246-256.
Auto-termination (unproven for IdleTimeout=600): AWS emr-auto-termination-policy.html requires the metrics collector to reach a public API Gateway endpoint. Port: emr-man-sec-groups.html gives 443 for emr-spark 8.0.0 and later (9443 for 5.30.0 to 7.x); the auto-termination page says 9443 for 5.30.0 and later without an upper bound; we follow the release-specific page.
Counts unchanged: add=12 change=3 destroy=3. fmt, validate, bash -n, shellcheck pass; the other two tftests not rerun; trivy not rerun.
