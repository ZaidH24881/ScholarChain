# Work order 02: storage-engineer (storage-contract.md wording, P13-R11)

Owner: storage-engineer. Phase 13. Orchestrator, 2026-11-21.

Read first: `docs/agent-runs/phase-13/common-rules.md` and `docs/agent-runs/phase-12/carry-forward.md`, rows "storage-contract.md:217" and "storage-contract.md:124".

Tasks, all in `modules/storage/docs/storage-contract.md`; documentation wording only:

1. **Line ~217.** The contract says `by-target`, but the code uses `entity-link-by-target`.
   - Read the storage code (and the configuration contract in `modules/core` if needed) to confirm the exact index name the code uses.
   - Correct the contract text to match the code.
   - Terraform follows the code; do not change any code.
2. **Line ~124.** Replace "project KMS key" with the encryption that is actually used. Under P12-R4a there are no customer-managed keys.
   - State it per store, for every store the contract covers: S3 (SSE-S3), DynamoDB (AWS-owned default encryption), S3 Vectors (service default, SSE-S3), Neptune (`storage_encrypted` with the AWS-managed key), and Secrets Manager (AWS-managed key).
   - Verify each one by reading the Terraform modules under `infra/terraform/modules/` (read only), and cite the module file for each.
   - If a store's encryption cannot be confirmed from the Terraform, say so instead of guessing.
3. Search the same file for any other "KMS" or customer-managed-key wording that contradicts P12-R4a, and report it. Fix it only if it is the same wording drift.

No Scala, test, or build change. No sbt run is needed. The file is under `modules/**`, so the stop hook counts it as a source change: report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator` for the full `sbt check`. Include the exact before and after text of each change in your report.
