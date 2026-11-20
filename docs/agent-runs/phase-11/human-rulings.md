Human R9 rulings for Phase 11. Save verbatim to docs/agent-runs/phase-11/human-rulings.md, then execute.

Ruling 1 (B02-1, generic-title work matches): FIX NOW. Owner: entity-resolution. Generic or boilerplate titles (Editorial, Preface, Foreword, Introduction, Guest Editorial, Front Matter, Erratum, Corrigendum, In Memoriam, Message from the Chairs, and similar; keep the list in config or the ER policy doc) may not match on title evidence. They match only on DOI equality, or on venue + year + pages/key agreement; otherwise no merge. Document it in the ER policy as a policy amendment. Add tests for two distinct Editorials (no merge) and the same Editorial by DOI (merge).

Ruling 2 (B02-2, common-name merge on one surname+initial coauthor collision): FIX NOW, bounded to one repair round. Owner: entity-resolution. A coauthor collision matched only by surname+initial is weak evidence: on its own it may not push a pair over the merge threshold. A merge needs at least one additional independent signal (shared resolved coauthor id, ORCID, affiliation, or venue/topic overlap as already defined). If this cannot be done inside the scoring function plus tests in one round, stop, carry it forward as a disclosed limitation, and Phase 16 measures it on the gold pairs. Either way, report the before/after merge counts on the Phase 6/7 local slice.

Ruling 3 (B03-1, B03-2): APPROVED as additive contract changes with a minor contract version bump. Owner: storage. The load manifest records the run id and the expected per-store counts. A run is marked COMPLETE only when every store's loaded count matches. The service serves only the active COMPLETE run id. The readiness check verifies that the active run id agrees across the graph, DynamoDB and the vector manifest, and returns 503 on mismatch. Update the contract docs and tests.

Ruling 4 (B03-3): FAIL CLOSED. Owner: storage and service. Reads against a run that is not COMPLETE return 503 with a clear error code. They never return partial data. Test the partial load.

Ruling 5 (B03-4, DynamoDB stores for jobs, idempotency and query records): DEFER the implementation to Phase 14, before deploy. In Phase 11, the storage owner writes the table key schemas (PK/SK, TTL attribute, conditional-write rules) into the storage contract doc so Phase 12 Terraform can create the tables. Until Phase 14, document the in-memory stores as single-instance and non-durable. Add to the carry-forward list: owner storage, target Phase 14.

Ruling 6 (B04-2, LLM spend cap): severity MAJOR (not critical; the API requires auth and the account-level spend limits are a second guard). FIX NOW. Owner: rag (config owner for the key). Add a process-wide cumulative cap key, scholarchain-rag.runtime.llm.max-total-usd-per-process, default 2.00, enforced atomically before each call. Count query-embedding cost too if it is already metered. On exceeding the cap: no LLM call, a structured abstain/503 with a clear error code, and a log line with no secrets. Tests: concurrent queries cannot overshoot by more than one call's maximum cost. A time-window cap is not required.

Ruling 7 (B05-1, aws-api MCP server): REMOVE. This is a constitutional change I approve. No AWS MCP server is used in this project. Remove its documentation and any configuration entry (.mcp.json or settings), and replace the control text with: "AWS access occurs only through phase work orders, via the aws CLI or Terraform under profile scholarchain (aws login temporary credentials, home region us-east-2), run by the human or by the deploy/infra agents when a work order authorizes it." Add a changelog note naming this ruling.

Ruling 8 (B05-5, spec region): DONE by the human. project-spec.md now says us-east-2. Verify it with a read-only check, and record it.

Ruling 9 (minor scope): FIX NOW, in one repair round:
 (a) all region cleanup: every us-east-1 default, constant, test value or doc mention becomes us-east-2, or config-required with the us-east-2 default;
 (b) minors touching security, logging redaction, auth, timeouts, cost, or anything Phases 12-14 (Terraform/deploy) depend on;
 (c) B16a-3 (the readiness pool) and B16a-5 (the doc wording).
 Carry forward everything else to docs/agent-runs/phase-11/carry-forward.md with id, owner, target phase and reason. No minor gets a second round in Phase 11.

Ruling 10 (config keys): APPROVED, all three:
 (a) upper bounds on storage timeouts (B02b-10);
 (b) services.query.max-records (R5-7);
 (c) a server read/idle timeout covering C02-3 and B16a-4 (unterminated chunked uploads).
 Use the owners' proposed names and defaults, with these conditions:
 - startup fails fast on out-of-range values;
 - the storage timeouts plus the LLM timeout fit inside the server request timeout;
 - max-records has a hard ceiling (default 100, max 1000);
 - all keys are documented in the config reference.
 Once applied, B02b-10's test must pass.

Ruling 11 (semantic-claim check): ACCEPT the word-list check with its documented residual risk. No structural rule and no claim-contract change in this project. Carry forward: Phase 16 evaluation measures the false-VERIFIED rate for semantic claims on held-out questions, using answer-synthesis-v3, and reports it as a known limitation.

After the repairs: one full check with zero failures (rule 11 evidence), then a final code-reviewer re-read of the complete diff. Escalate only if a fix needs anything beyond these rulings. Then update phase-close-report.md and phase-11-status.md to READY-FOR-HUMAN-GATE. Do not commit.
