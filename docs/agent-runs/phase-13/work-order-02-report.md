# Work order 02 report (storage-engineer), as returned

STATUS: BLOCKED-ON
BLOCKED-ON OWNER: orchestrator (full `sbt check`; the file is under `modules/**`)
WORK ORDER: docs/agent-runs/phase-13/work-order-02-storage-engineer.md

FILES MODIFIED: modules/storage/docs/storage-contract.md (documentation only; no Scala, test, build, or Terraform change)

## Changes (exact before and after)

Change 1 (line 124, section 3 "Common to all three tables"):
Before:
```
- Billing on demand; server-side encryption with the project KMS key; no local secondary index.
```
After:
```
- Billing on demand; server-side encryption with the DynamoDB default AWS-owned key (no
  customer-managed key, Phase 12 ruling P12-R4a; see section 5); no local secondary index.
```

Change 2 (lines 217-220, section 4) plus new section 5:
Before:
```
`run-ledger`, `entity-link-cache` (GSI `by-target`), `query-session`, `evidence-bundle`, and
`artifact-registry` keep the key schemas in `RuntimeTableSpecs`
```
After:
```
`run-ledger`, `entity-link-cache` (GSI `entity-link-by-target`, the logical name
`EntityLinkCache.ByTargetIndex`; physical name `dynamodb.index-prefix` + that name),
`query-session`, `evidence-bundle`, and `artifact-registry` keep the key schemas in
`RuntimeTableSpecs`
```
New section "5. Encryption at rest (Phase 12 ruling P12-R4a)", with one row per store:

| Store | Encryption at rest | Terraform source |
|---|---|---|
| S3 | SSE-S3 (`AES256`) | data-lake/main.tf |
| DynamoDB | AWS-owned default key (no `server_side_encryption` block) | dynamodb/main.tf |
| S3 Vectors | SSE-S3 (`sse_type = "AES256"`) | s3-vectors/main.tf |
| Neptune | `storage_encrypted = true`, no `kms_key_arn` (AWS-managed key) | neptune/main.tf |
| Secrets Manager | AWS-managed key `aws/secretsmanager` (no `kms_key_id`) | identity/main.tf |

## Verification evidence
- `RuntimeTables.scala:548`: `val ByTargetIndex: String = "entity-link-by-target"`. Terraform `dynamodb/main.tf:59` agrees.
- S3: `data-lake/main.tf:96-105`.
- DynamoDB: `dynamodb/main.tf:145-202`.
- S3 Vectors: `s3-vectors/main.tf:46-48`, `64-66`.
- Neptune: `neptune/main.tf:190`.
- Secrets Manager: `identity/main.tf:181-191`.

Task 3: no other contradicting KMS wording. `StorageError.scala:231` classifies the AWS `Kms*` error codes; it makes no claim about encryption and was left unchanged.

## Commands run
23 tool calls: Reads, several `rg` searches, and two Edits. No refusals. Steps 12, 17, and 20 were `rg` searches not in the plain `-F -n` form; all were read-only and allowed. No tests were run.

## Risks reported
- `emr/main.tf:218-220` sets `EnableAtRestEncryption = false`. EMR is not a store in this contract. The orchestrator notes this was triaged and accepted in Phase 12 (`security-scan.md`, EMR encryption limits on emr-spark-8).
- The SQS queues use SQS-managed SSE (`workflow/main.tf:620`, `630`), and the contract does not cover them.
