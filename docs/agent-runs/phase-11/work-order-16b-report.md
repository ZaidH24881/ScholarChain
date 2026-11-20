# Phase 11, work order 16b report (code-reviewer, re-review of the test diff). Archived by the orchestrator, 2026-11-20. Verdict and findings are verbatim in substance. COMMANDS RUN is summarized: 50 read-only Read, Grep and Glob calls, all listed by the reviewer.

STATUS: COMPLETE
OWNER: code-reviewer
VERDICT: APPROVE. No critical or major finding in the 16b scope; 2 minor findings.

FINDINGS:
- B16b-1 (minor, item 10). `modules/services/src/test/scala/scholarchain/services/TransportSuite.scala:130-155`, test "413 on an oversized chunked body: the rest of the body never becomes the next request", with a stale comment at 140-141.
  - Failure input: a server that closes with no bytes, or hangs, gives `response(in)` = None, so `refused.foreach` checks nothing and the test passes with no 413. The comment still says Undertow terminates the connection itself (UT000020), which WO 14 made untrue.
  - Impact: small. The strict C02-2 tests (TransportSuite:157-181 and ServiceAuthAdversarialSuite:256-266) require Some(413).
  - Owner: service-engineer.
- B16b-2 (minor, item 10 / R3). `tests/adversarial/.../ConfigOmissionAdversarialSuite.scala:122-132` asserts that us-east-1, eu-central-1 and ap-southeast-2 load. This locks in the behaviour R3 and B02-5 call a defect. When the region is pinned (B02-5, escalated), the test must be inverted, not deleted (R6).
  - Owners: test-engineer (test); domain-engineer (B02-5).

Checks with no finding:
- Item 10: every repaired finding has a test that is sensitive to its fix through exact equality: R5-2/3/4/6, B04-6, B04-5/R5-1, B04-1 (exact R5a and R5b reasons; the uncertainty-text path is really exercised), B04b-3, B04-7, B04b-7, B03-9, B03-11 (including the rival-writer Conflict), B02b-1 (at limit 65536, so the redaction itself does the work, not the 512 cut), and WO01-F1 (every split position and size; J01 with ≥2 map tasks).
- R6: no test weakened. The SemanticContextSuite assertion became stricter, the DblpCommentSuite changes are API renames, and the failing B02b-10 test is intact.
- Every test name maps to a category or a finding ID.
- Tests are deterministic and bounded: fake clocks, seeded Random, bounded waits.
- Fixtures run through the production path in services, rag, storage, hadoop and spark. Injected smaller capacities are production classes with test parameters, not a bypass.

TEST EVIDENCE CONSIDERED: check-07 and check-10 as pasted in WO 16. The fails-without-fix claims come from the reports: WO 13, 14 and 15 reverted their fixes to show it; for WO 11 and 12 it was judged by reading the assertions against the pre-fix failure lists.

RISKS (reported):
- Wall-clock timing assertions may flake on the loaded 8 GB host (B05-11): RepairRoundOneSuite:334, 361, 382; TransportSuite:193; ServiceAuthAdversarialSuite:273, 326.
- RejectsSuite:141 and :228 pin the WO 15 meaning of `excerptTruncated`. If C15-1 is ruled to be contract drift, those assertions change through hadoop-engineer, and that does not count as weakening.
- RagRetrievalAdversarialSuite:96 matches by the reason prefix "R5", which now also covers R5a and R5b. It is still sensitive today.
- Two adversarial tests are looser than their module counterparts: RagModelOutput:119-127 and :330-357. The module RuntimeRepairSuite covers the wording.
- B02b-10 still fails by design, so the R8 zero-failure gate cannot pass before the human rules.

FILES CREATED: none. FILES MODIFIED: none.
