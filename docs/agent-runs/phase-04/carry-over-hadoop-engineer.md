# Phase 4 carry-over requirements for hadoop-engineer (recorded by orchestrator)

These go into the hadoop-engineer work order when the Phase 4 Hadoop jobs are routed.

1. **Same-record identifier-link duplicates** (rulings-05 item 2). A source record can yield more than one IdentifierLink observation with the same subject type, subject ID, identifier kind, normalized value, source dataset, source record ID, and derivation. These observations share one `il:` ID by design. The job that emits them must:
   - Emit exactly one IdentifierLink per `il:` ID.
   - Count every collapsed duplicate with a Hadoop counter.
   - Keep the lexicographically smallest `rawValue` (ordinal String order) among the duplicates, so the output never depends on input or write order.
2. **Team expansion** (rulings-01 item 4). Expand every team of two or more authors into n(n-1)/2 mention pairs. Teams above `hadoop.teams.oversize-team-threshold` are only counted and reported, never skipped.
3. **Reject validation** (review 03, finding 2). Build the RejectRecord validator from configuration with `Validator.rejectRecord(hadoopConfig.rejects)`. There is no unparameterized validator.
4. **Configuration entry point** (rulings-04 item 3). The Hadoop module loads its configuration with `ConfigLoader.loadHadoop`. That loader requires the `hadoop` section.

Deferred to other owners:
- Finding 6 (policy version on every pipeline record): domain-engineer, later.
- Finding 8 (`TRUNCATE` block policy): entity-resolution-engineer, for match-policy review.
