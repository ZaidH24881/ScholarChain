# Phase 11, work order 16a report (code-reviewer, re-review of the production and build diff). Archived by the orchestrator, 2026-11-20. The verdict and findings are verbatim in substance. COMMANDS RUN (62 read-only calls) is summarized.

STATUS: COMPLETE
OWNER: code-reviewer
VERDICT: REQUEST_CHANGES: 1 major (B16a-1) and 4 minor (B16a-2 to B16a-5). Every round-1 FIXED item was confirmed against the files with no regression, except that the B04-1 fix introduces B16a-1.

FINDINGS:
- **B16a-1 (major; items 1 and 8)**
  - Where: `modules/rag/src/main/scala/scholarchain/rag/runtime/Verification.scala:234-268`, which defines RelationalStems with `Stem = "\b(?:$StemWords)[a-z0-9]*"`. It is applied at :652 and :657, to both the claim text and the uncertainty text.
  - Failure input: a SEMANTIC_DESCRIPTION that cites a TOPIC or PROFILE item, such as "Her research topics include query optimization" or "She mostly works on databases". The stem `top` matches "topics" and "topology", and `most` matches "mostly", even though the header (:25) describes these as superlatives. Other stems also hit common CS area words: `network`, `path`, `edge`, `cluster`, `rank`, `communit`, `component`, `degree`. The uncertainty text is scanned too.
  - Impact: grounded semantic descriptions are judged UNSUPPORTED. An answer that holds only semantic claims then abstains (:686), so topic and profile questions mostly abstain. The prompt (answer-synthesis-v2.md:61-62) does not warn the model off these words. This fails safe, but it is incorrect.
  - Judgement: a lexical filter is acceptable as a fail-closed backstop, but not as written.
  - Minimum repair: whole-word matching for the superlatives and the short generic stems; a feature test that a description using "topics" or "mostly" stays VERIFIED; and, in a new prompt version, an instruction that SEMANTIC_DESCRIPTION text must not state relations.
  - Owner: rag-engineer.
- **B16a-2 (minor; item 8)**
  - Where: Verification.scala:234-272.
  - Failure input: paraphrases get past the filter. "co-wrote" folds to "cowrote", so SharedWork misses it. Other misses: "doctoral advisor", "close colleague of", "teamed up", "alongside".
  - Impact: a leak needs one semantic item that covers both researchers, because R7 and idsOut narrow it. Acceptable as recorded residual risk. Adding "co" prefixes and advisor, student and colleague terms would narrow it.
  - Owner: rag-engineer.
- **B16a-3 (minor; item 9)**
  - Where: `modules/services/.../Composition.scala:162-164`, a readiness pool with 3 threads and a queue of 3; rejection counts as failing (Routes.scala:95-103).
  - Failure input: three or more concurrent `/readyz` probes (ALB nodes across AZs plus the ECS health check) while a check is slow.
  - Impact: spurious 503 not_ready on a healthy task. The pool lifecycle itself is correct.
  - Suggested fix: share one in-flight evaluation, or size the queue for the expected number of probes.
  - Owner: service-engineer.
- **B16a-4 (minor; items 4 and 9; recommended to fold into C02-3)**
  - Where: Server.scala:20-27, 97-111. The per-request limit applies only when there is no Transfer-Encoding, and the server-wide limit was removed.
  - Failure input: an unauthenticated (or `/healthz`) request with `Transfer-Encoding: chunked` and a body that never ends. The 401 or 200 is answered, and Undertow then drains the body on close with no bound, holding a worker. Before WO 14, the server-wide limit stopped this.
  - Impact: the unauthenticated path should be named in C02-3, and the read- or idle-timeout ruling should cover it. The drain behaviour was inferred from the code comment and the WO 14 report.
  - Owner: service-engineer, with domain-engineer for the key under ruling 10.
- **B16a-5 (minor; item 2), answering C15-1**
  - Where: ExcerptRedaction.scala:53-56 and Rejects.scala:95-119, against the core contract in Records.scala:608-613.
  - Failure input: a redacted excerpt can be longer than the raw input while `excerptTruncated = true`.
  - Impact: contract drift in the documentation only. The field, the validator (Validation.scala:960) and the wire format are unchanged, and the new meaning ("not the verbatim raw input") is safer.
  - Repair: domain-engineer updates the Scaladoc to "true when `excerpt` is not the verbatim raw input (bounded or redacted)". No new flag and no version bump. hadoop-engineer changes nothing.
  - Owner: domain-engineer.

Round-1 FIXED findings confirmed (file and lines in the reviewer's report): C02-1, C02-2, body before auth, R5-4, R5-6, R5-3, R5-2 and QUEUE_FULL, B04-6, B04-5 and R5-1, R5-5, B04-7b, B04-1 (R5a), B04b-3, B04-7, B04b-7, B03-9, B03-11a and B03-11b, WO01-F1, B02b-1, WO01-F2/F3, R4-U1.

Flagged points judged acceptable:
- (4) The Jackson override is test-scope only, and no test under tests/ uses `com.anthropic`.
- (5) The WO 11 look-back fail-closed logic is correct, and the bounds match the scanner rule.
- (6) WO 13: all clients use `doNotRetry()`, so one attempt's connect exception proves the request was never sent. A dropped cause falls back to final, the safe direction.

TEST EVIDENCE CONSIDERED: check-07 and check-10 as pasted into WO 16. No test covers B16a-1. There is no fully passing check after WO 14 and WO 15, because B02b-10 fails by design.

RISKS (reported):
- A future cross-module test that builds the Anthropic client would run on Jackson 2.18.2.
- The dependency re-check should cover smallrye-common 2.6.0, jboss-threads 3.7.0 and jboss-logging 3.6.1.
- At the maximum comment window (256 MiB), the WO 11 look-back allocates up to 512 MiB per split.
- `readBody` maps a client abort to 413.
- Unconfirmed: whether core plan-validation messages can quote values chosen by the model.

FILES CREATED: none. FILES MODIFIED: none.
