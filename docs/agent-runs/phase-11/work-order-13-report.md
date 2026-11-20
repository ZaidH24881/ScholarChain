# Phase 11, work order 13 report (storage-engineer): B03-9 and B03-11. Archived and summarized by the orchestrator, 2026-11-20. Results are as reported by the agent.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)
OWNER: storage-engineer

Fixes:
- B03-9 (`modules/storage/src/main/scala/scholarchain/storage/aws/AwsAdapters.scala`). `AwsErrors.neptune` now treats these as final `StorageError.Unexpected`: `ApiCallTimeoutException`, `ApiCallAttemptTimeoutException`, a socket read timeout, and a reset or any other IOException after the connection is made. The only retryable `Timeout` left is `neverConnected`: a `ConnectException`, `UnknownHostException` or `NoRouteToHostException` in the cause chain, which proves the request never reached Neptune. Connect timeouts are final too, because `UrlConnectionHttpClient` reports them as the same `SocketTimeoutException` as a read timeout. S3, DynamoDB and S3 Vectors classification is unchanged.
- B03-11a (`RuntimeTables.scala`, `RunLedger.recordProgress`). On `ConditionFailed` it re-reads the entry. If the stored entry carries this progress at revision + 1 with the same status, the write was the caller's own and the call returns `Right(entry)`. Any other state is still a `Conflict`.
- B03-11b (`RuntimeTables.scala`, `QuerySessions.recordAnswer`). A stored item with no string `planHash` returns `Left(StorageError.Invalid(...))` and writes nothing.

Feature tests:
- `ItemsSuite.scala`: "Neptune: only a failure to connect is retryable; once sent, a client failure is final" (5 final cases, 3 retryable cases).
- `RuntimeTablesSuite.scala`: the `LostResponseStore` wrapper; "RunLedger: a progress write whose response was lost is the caller's own write, not a conflict" (including a rival writer that still gets Conflict); "QuerySession: a stored item without planHash gives an Invalid error, not an exception".
- Shown to fail without the fixes. The agent temporarily reverted each fix: the 3 new tests failed with the exact old behaviour, then the fixes were restored.

Narrow results: `storage/test` Total 188, Failed 0, Passed 187, Skipped 1. `StorageFailureAdversarialSuite` 20/20, including both B03-9 and both B03-11 tests. `scalafmtCheckAll` success after `storage/scalafmtAll`, a whitespace-only shell change. No refusals. The agent agrees with every adversarial expectation, so there is nothing to escalate.

Risks reported:
- A brief connect stall now ends the call instead of being retried, because a connect timeout cannot be told apart from a read timeout.
- `neverConnected` relies on the JDK exception being in the SDK cause chain.
- An identical rival write at the same revision is treated as success.
