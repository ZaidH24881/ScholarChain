# Work order 35b report: infra-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (review, full check). primary-to-s3 and core-to-s3 are tcp 0-65535 to the S3 prefix list, no CIDR; other seven rules and all 9 addresses unchanged. Tests pin the range; mutations (narrowed to 443; destination 0.0.0.0/0) both exit 1, restored; the two S3 rules were mutated together. Both Terraform files fmt pass, validate pass, 3 offline files pass. trivy not rerun.
Correction to the orchestrator's premise: AWS documents the all-TCP minimum for the CORE group only; the primary section lists no S3 rule. The primary width matches core by choice. **Human decision (P15-R19): keep all TCP for primary-to-s3, or narrow either rule to 443.**
Counts: cycle 2 add=12 change=3 destroy=3, unchanged.
Node role: no grant for EMR's system buckets (repo, al2023-repos, aws157-*). AWS lists them as required for the VPC endpoint policy and does not name the principal; the least-privilege page shows customer buckets only. UNPROVEN: nodes depend on public, pre-signed or EMR-provided access; if EMR uses the node role for aws157-*, bootstrap or log shipping could fail. Only a run can tell.
S3 gateway endpoint: confirmed in source, not live: all app route tables associated; default policy (none set). EMR uses app_subnet_ids[0].
No refusal, no AWS call.
