# Phase 8 status (orchestrator)

## Plan

| WO | Owner | Scope | State |
|---|---|---|---|
| 01 | build-engineer | `bedrockruntime` for `rag` (Titan alternative) | done; hook `sbt check` passed 02:11:35 |
| 02 | storage-engineer | Run-scoped reads: active-run pointer (Phase 7 carry-over 3) | done, 122/122 storage tests; hook `sbt check` passed 02:40:00; no source newer than the marker |
| 03 | storage-engineer | Manifest-driven embedding queue, batch port, skip by cache key, metadata, RunLedger, local persistence | done, 143/143 storage tests; hook `sbt check` passed 03:09:04; no source newer |
| 04 | spark-engineer | Slice rerun with `workLimit` covering every canonical work (rulings-01) | done: 6,039 units (5,419 works), 0 invariant failures; hook `sbt check` passed 03:19:04 |
| 05 | rag-engineer | Template registry and spec, chunking, model versioning, Voyage and Titan adapters, dry-run cost, human-run entry point, smoke tests, semantic-context format | done: 42/42 rag tests; agent dry run 6,039 units, 48 planned calls, est. 1,916,541 tokens, $0.0383 worst case ($0 within the free allowance) |
| — | orchestrator | full `sbt -batch check` | **passed 03:58:59: 1,274 tests, 0 failed, 258 s** (`check-01-evidence.txt`); a hook check also passed 03:54:21 |
| 06 | code-reviewer | one review round | REQUEST_CHANGES: 1 major (M1, model change skipped by the loader), 7 minors (carry-overs); secrets and bounds found sound |
| 07 | storage-engineer | Repair M1 only | done, 145/145 storage tests; **full `sbt -batch check` passed 04:19:06: 1,276 tests, 0 failed, 252 s** (`check-02-evidence.txt`) |
| 08 | code-reviewer | Narrow re-review of M1 | **APPROVE** |
| — | human | embedding run, then smoke test (`human-embedding-run-prompt.md`) | attempt 1 (04:24) stopped on 429, 0 embedded; attempt 2 (04:36, same nonce) completed: 6,038 embedded, 436,918 tokens, $0.0087 list ($0 billed); smoke passed |
| — | orchestrator | cost ledger and phase close report | `cost-ledger.md`, `phase-close-report.md`; awaiting human ratification |

## Carry-overs so far
- Review minors m1–m7 (`work-order-06-review-report.md`).
- Core configuration keys: `dynamodb.max-query-pages` (WO 02); embedding and s3-vectors keys (WO 03); rag `RagConfig.ProposedCoreKeys` (WO 05). Owner: domain-engineer.
- IAM and index definitions for Phase 14/15 (WO 02, WO 03). Owner: infra-engineer.
- `prompts/` not packaged on the classpath (WO 05 risk 2). Owner: build-engineer.
- Spark WORK selection uses an unpartitioned global window (WO 04). Owner: spark-engineer.
- Empty metadata lists and PutVectors overwrite behaviour unconfirmed until a live S3 Vectors run (WO 03 risk 1; Phase 7). Owner: storage-engineer.
- In-place re-stamping before the pointer moves (WO 02 risk 1).
- `LocalStandIn.open` adopts any existing directory as a store (reviewer risk).
- Process: shell-side `scalafmtAll` used in WO 02, 03, 05, 07 (not recorded by the stop hook, limitation 2); one piped sbt run in WO 03 (step 71); two refusals (orchestrator, WO 02 agent), neither retried.
| — | human | real embedding run, then smoke test, in their own terminal | after review |

## Rulings

- rulings-01: Spark stays the single renderer (human, 2026-11-18).

## Refusals (none retried)

2. 2026-11-18, WO 02 storage-engineer, Bash `rg -n` with a regex alternation: "Blocked: Executing 'modules' is denied: it is not an approved script location." (agent's own breach of the pattern rule).
3. 2026-11-18, orchestrator, Bash `jq` filter with parentheses over the embedding run summary: "Blocked: Executing 'target/rag-store-p8/rag-reports/embedding-execute-1794998179578.json' is denied: it is not an approved script location." Known limitation 1. Not retried; the report gives the min and max call latency read from the file with Read.

1. 2026-11-18, orchestrator, Bash: a read-only `sed` and `rg` command with a regex containing `(` and `|` was refused by `guard-dangerous.sh`: "Executing 'modules/storage/src/main/scala/scholarchain/storage/runtimetables.scala' is denied: it is not an approved script location." Known limitation 1 (parentheses split the command outside the plain-`rg` shape). Not retried; the type outline was left to storage-engineer.
