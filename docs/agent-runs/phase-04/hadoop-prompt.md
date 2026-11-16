Resume Phase 4. The work order is docs/agent-runs/phase-04/prompt.md; prerequisite rulings are in prereq-rulings.md; contract work (work orders 01, 04–06) is committed and approved (review-04-report.md). Continue the chain that was paused after work order 01: route the remaining work to its owners (entity-resolution-engineer for any match-feature or blocking-key functions in modules/entity-resolution that the hadoop jobs need, then hadoop-engineer for the MapReduce jobs).
Requirements carried into these work orders:

Integration tests run real Mapper/Reducer classes through LocalJobRunner; if that needs extra test dependencies, route to build-engineer.
Same-record identifier links collapse to one link: count duplicates with a Hadoop counter and keep the lexicographically smallest rawValue, so output never depends on write order.
Count rejected records, not validation errors (a blank sourceRecordId produces two errors).
Every team of two or more authors is fully expanded; large teams are only counted and reported.
Semantic Scholar is excluded (Phase 3 ruling); skip it in identifier extraction.
Run all checks inside Scala tests through sbt, not inline shell; on any refusal, stop and report BLOCKED-ON.
The EMR smoke-run script belongs to infra-engineer and is not part of hadoop-engineer’s work.
After hadoop-engineer reports, run sbt check and the local bounded pipeline yourself, then stop and report everything the work order’s “Report” line asks for. Do not commit.
