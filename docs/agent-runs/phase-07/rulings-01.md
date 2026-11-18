# Phase 7, rulings 01 (human, 2026-11-17)

## Ruling (verbatim)

> Rulings: (1) Spark test time of 140 s accepted; the 480 s limit applies to the full check. (2) Dropping Researcher and Work from the DynamoDB manifest is accepted: they are not among the required DynamoDB tables, Neptune and S3 hold them, and runtime name resolution uses Neptune or EntityLinkCache. Record it in the phase record. Continue with work order 04 after the check. Do not commit.

## Items

1. **Spark test time.** `sparkAnalytics/test` at 140 s (work order 03) is accepted. The stop-and-report limit is the full `sbt check` at 480 s (standing instructions).
2. **Researcher and Work out of DynamoDB.** `nodes/researchers` and `nodes/works` stay out of the `DYNAMODB` manifest (work order 03, assumption 1). They are in Neptune and the `S3` manifest. Runtime name resolution uses Neptune or `EntityLinkCache`. The orchestrator passes this to storage-engineer for work orders 04 and 05.
3. Work order 04 continues; it was issued at 22:33, after the hook-run full check that passed at 22:32.
4. Do not commit.
