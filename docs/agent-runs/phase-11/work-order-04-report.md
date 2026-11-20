# Phase 11, work order 04 report (code-reviewer: rag, prompts, services; R5 carry-overs). Archived verbatim by the orchestrator on 2026-11-19; COMMANDS RUN is summarized.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 11, work order 04. Adversarial read-only review of modules/rag/**, prompts/** and modules/services/**, plus the R5 carry-over check (work-order-02-code-reviewer-template.md, work-order-04-code-reviewer-r5.md)
VERDICT: REQUEST_CHANGES

Two major findings were verified: B04-1 and B04-2. Nothing critical was found. Everything else is minor. Each finding below was checked against the file and line it cites.

FILES REVIEWED:
- In full, modules/services/src/main/scala/scholarchain/services/: Main.scala, Auth.scala, Resilience.scala, QueryService.scala, Views.scala, Ports.scala, Composition.scala, Routes.scala, Api.scala, Server.scala, GraphService.scala, Observability.scala.
- In full, modules/rag/src/main/scala/scholarchain/rag/runtime/: Workflow.scala, Verification.scala, Synthesis.scala, Pipeline.scala, Llm.scala, Prompts.scala, Resolver.scala, Reads.scala, SemanticStage.scala.
- modules/rag/src/main/resources/scholarchain-rag.conf, in full.
- prompts/runtime/answer-synthesis-v2.md, lines 40 to 69.
- modules/services/src/test/scala/scholarchain/services/AuthSuite.scala in full; ServicesTestSupport.scala lines 380 to 419.
- modules/rag/src/test/scala/scholarchain/rag/RuntimeWorkflowSuite.scala lines 80 to 139.
- Read to verify only: modules/core/src/main/resources/scholarchain-reference.conf lines 225 to 314; docker/services/Dockerfile (searched).
- Read for the carry-overs: docs/agent-runs/phase-10/phase-close-report.md and human-gate.md.

NOT COVERED (no findings are claimed for these):
- rag: Planner.scala, GraphStages.scala, EvidenceBuilder.scala, Model.scala (only searched), RuntimeConfig.scala (only searched), NameFold.scala, the benchmark/, ingest/, embedding/, chunking/, context/, smoke/ and templates/ packages, and schema/JsonSchema.scala (only searched).
- prompts: every file except answer-synthesis-v2.md. The prompts directory was searched for regions and access keys.
- Tests: most of the rag and services test suites. ApiExamplesSuite was only searched.

FINDINGS:

- B04-1 (item 8). SEVERITY: major
  FILE AND LINE: modules/rag/src/main/scala/scholarchain/rag/runtime/Verification.scala:589, 598-612 and 614-623. Also Workflow.scala:113-116.
  FAILURE INPUT: the synthesizer returns one claim of kind SEMANTIC_DESCRIPTION with:
    - text "This researcher is the strongest bridge in the network and never published outside their community."
    - evidenceIds holding one GRAPH_FACTS metric ID (not a semantic item)
    - all values empty
  EXPECTED IMPACT:
    - For this kind, `facts` is empty and nothing requires a cited semantic item (line 589). The R4 and R6 checks only apply to graph-fact kinds. With no numbers and no names of researchers in the bundle, `checkValues` returns nothing, so `fromValues` returns VERIFIED.
    - verify() then sets answerStatus VERIFIED, and keptText puts the model's free text into the summary.
    - Result: model text that states a graph or relational fact is labelled VERIFIED. That breaks the invariant that deterministic graph facts never come from LLM output.
    - A related gap: R7 only catches names of researchers already in the bundle. A SEMANTIC_DESCRIPTION citing one semantic hit can state "X coauthored with <someone not in the bundle>" and still verify.
    - Prompt v2 rule 6 (lines 61-62) asks for semantic claims "drawn from retrieved context", but the verifier does not enforce it.
    - No test covers a SEMANTIC_DESCRIPTION that cites a graph fact. The only semantic-claim test (RuntimeWorkflowSuite:102, 117) expects VERIFIED for a claim citing a semantic hit.
  OWNING AGENT: rag-engineer
  VERIFIED BY: Verification.scala in full; Synthesis.scala; Workflow.scala; answer-synthesis-v2.md lines 48-62; searching rag tests for SemanticDescription and SEMANTIC_DESCRIPTION.

- B04-2 (item 12). SEVERITY: major. This is a reviewer judgement: the severity guide could call it "an unbounded cost path" (critical). Under R9, escalate if the owner disagrees.
  FILE AND LINE: modules/services/src/main/scala/scholarchain/services/Composition.scala:189-192 and 219-232 (a fresh BudgetedLlm per query) and 253-258. Also scholarchain-rag.conf:206-208 ("Hard limits of one benchmark run"). No services key exists in scholarchain-reference.conf:268-314.
  FAILURE INPUT: any holder of the role-wide API key loops POST /v1/query with distinct questions or no Idempotency-Key.
  EXPECTED IMPACT:
    - Each query gets its own $0.50 / 80-call budget, which was designed as a per-benchmark-run budget.
    - There is no limit per process, per time window, or in total, and no rate limit.
    - Worst case is about 2 workers × $0.50 per query, repeating without end.
    - The AWS $24 spend limit does not cover Anthropic API spend.
    - CLAUDE.md ("model calls have bounded defaults") is met per query only.
  OWNING AGENT: service-engineer (composition). domain-engineer would own a new configuration key.
  VERIFIED BY: Composition.scala; scholarchain-rag.conf; scholarchain-reference.conf lines 225-314; searching core conf for budget and rate-limit keys.

- B04-3 (items 2 and 12, R3). SEVERITY: minor
  FILE AND LINE: modules/rag/src/main/resources/scholarchain-rag.conf:252 (`aws-region = "us-east-1"`), passed into AwsClientSettings at Reads.scala:189-190.
  FAILURE INPUT: the local-runtime stand-in configuration is used as the template for the Phase 14 adapters.
  EXPECTED IMPACT: a hard-coded region outside the home region us-east-2. Any client built from it in AWS would be denied by the account's control policy.
  OWNING AGENT: rag-engineer
  VERIFIED BY: scholarchain-rag.conf; Reads.scala.

- B04-4 (items 2 and 12, R3). SEVERITY: minor
  FILE AND LINE: modules/services/src/test/scala/scholarchain/services/ServicesTestSupport.scala:400 (`"SCHOLARCHAIN_AWS_REGION" -> "us-east-1"`) and AuthSuite.scala:97 (a Secrets Manager ARN in us-east-1).
  FAILURE INPUT: none; these are test fixtures.
  EXPECTED IMPACT: the fixtures use a region other than us-east-2, which R3 says to flag.
  OWNING AGENT: service-engineer
  VERIFIED BY: both files.

- B04-5 (items 9 and 4). SEVERITY: minor
  FILE AND LINE: modules/services/src/main/scala/scholarchain/services/Auth.scala:69-82. A failed refresh leaves `loadedAt` unchanged.
  FAILURE INPUT: Secrets Manager throttles or is down after the TTL has passed.
  EXPECTED IMPACT:
    - Every request, and every /readyz call through auth.ready, calls `fetch` again inside the `synchronized` block.
    - Requests are processed one at a time, each blocked for up to storage.aws apiCallTimeoutMs, so the Undertow workers back up.
  OWNING AGENT: service-engineer
  VERIFIED BY: Auth.scala; Routes.scala:76-83; Composition.scala:157-163. This makes the R5 item 1 carry-over worse.

- B04-6 (item 4). SEVERITY: minor
  FILE AND LINE: Auth.scala:76-79.
  FAILURE INPUT: the secret value is a placeholder such as "CHANGE_ME".
  EXPECTED IMPACT: the secret is accepted as the live API key. EnvKeySource refuses placeholders (lines 52-53); SecretsManagerKeySource does not.
  OWNING AGENT: service-engineer
  VERIFIED BY: Auth.scala.

- B04-7 (items 11 and 9). SEVERITY: minor
  FILE AND LINE:
    - Model.scala:34: MalformedModelOutput always says "The planner output failed validation".
    - Synthesis.scala:231-232: synthesis failures use MalformedModelOutput too.
    - JsonSchema.scala:156: errors quote keys the model chose ("unexpected '$k'").
    - Views.scala:161-164 and 189-191: the explain view claims "no planner error text", yet shows `abstention.explanation`.
  FAILURE INPUT: a synthesis reply that keeps adding an unexpected key.
  EXPECTED IMPACT:
    - The abstention blames the planner when the synthesizer failed.
    - Keys chosen by the model reach the answer summary, the result and the explain record.
    - The documented "no model text in explain" claim is not fully true.
  OWNING AGENT: rag-engineer. service-engineer owns the comment in Views.scala.
  VERIFIED BY: the files above.

TEST EVIDENCE CONSIDERED: only the Phase 10 check-04 result quoted in the work order: exit 0, 1,480 tests, 0 failed, 1 skipped, 304 s (docs/agent-runs/phase-10/check-04-evidence.txt; I did not read it). I could not run tests. No Phase 11 test output was provided. I did not review the test-engineer's parallel tests.

R5 CARRY-OVERS:
1. Secret refresh under lock. STILL PRESENT. Auth.scala:69-82. Minor (made worse by B04-5). Owner: service-engineer.
2. ExpiringMap evicting in-progress entries, and O(n) insert. STILL PRESENT. Ports.scala:118-123 and 130-137.
   - When the map is full, the entry that expires first is dropped. That can be an in-progress idempotency reservation (allowing a duplicate paid run) or a running job (whose later update is lost; GET /v1/jobs returns 404).
   - `minByOption` scans the whole map on each insert while full.
   - Minor. Owner: service-engineer.
3. Query records keyed by (session, question), not by job. STILL PRESENT. QueryService.scala:184, 191-193 and 296; Ports.scala:166. queryIdOf is in Pipeline.scala:93-94.
   - Failure: job A and a later job B use the same sessionId and question, and B has a windowName constraint that is broken.
   - B's record overwrites A's, so GET /v1/jobs/A/result returns B's CONSTRAINT_NOT_SATISFIED body with jobId B.
   - Minor as carried. Owner: service-engineer.
4. Reservation release on exception. STILL PRESENT. QueryService.scala:405-416 has no try/finally.
   - If run or respond throws, ServiceApp.handle returns 500, but the key stays InProgress for idempotency-ttl-seconds (86400).
   - Minor. Owner: service-engineer.
5. Readiness without a timeout. STILL PRESENT. Routes.scala:76-83; Composition.scala:157-163. The checks call auth.ready (which may fetch the secret) and an unguarded `reads.graphRunId`. Minor. Owner: service-engineer.
6. Replayed 504 body IDs. STILL PRESENT. QueryService.scala:402-404 and 408-411. The replayed body carries the first request's error.requestId and traceId, while the headers carry the replaying request's IDs (Routes.scala:255). Minor. Owner: service-engineer.
7. InMemoryLimits.MaxRecords constant. STILL PRESENT. Ports.scala:200-201; Composition.scala:44 and 48. Core has no `services.query.max-records` key (searched). Minor. Owners: domain-engineer (key), then service-engineer.
8. Nested decode in ApiExamplesSuite. STILL PRESENT. ApiExamplesSuite has only the four "decode:" tests (lines 273, 319, 326, 339). The embedded answer, provenance and plan values are not decoded with core decoders. Minor. Owner: service-engineer.

Other section 9 carry-overs in my area:
- Caller constraints into the planner. STILL PRESENT. QueryService.scala:184 passes only question, session and createdAt. The constraints are checked only afterwards (Views.scala:48-58 and 82-83), so a broken constraint abstains after a paid run. Minor. Owner: rag-engineer (planner input), then service-engineer.
- Public query-embedding factory. STILL PRESENT. Main.scala:244 uses QueryVectorSource.Disabled, so SEMANTIC_CONTEXT questions with no subject always abstain (Pipeline.scala:199-201). Minor. Owner: rag-engineer.
- Service audit mode. STILL PRESENT. Main.scala:252 passes "execute". Minor. Owner: rag-engineer.
- Read-limit drift. STILL PRESENT.
  - GraphBounds uses core rc.reads and retrieval.graph-limit (Composition.scala:143-148).
  - Storage is opened with the rag local-runtime reads and neptune values (scholarchain-rag.conf:278-287, Reads.scala:207).
  - The values match today, but if they diverge, default requests get 400 BOUND_EXCEEDED.
  - Minor. Owner: rag-engineer.
- Phase 14 wiring. STILL PRESENT.
  - docker/services/Dockerfile copies only app.jar (line 22), and Main.scala:88 defaults to the relative path "prompts", so a container is live but never ready.
  - WireLogGuard is not applied to the Secrets Manager client (Auth.scala:87-106).
  - Path IDs that contain "/" need %2F, but the server splits the decoded path (Server.scala:51; Routes.scala:38).
  - Minor. Owners: build-engineer (image) and service-engineer.

FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: 59 read-only Read, Grep and Glob calls, all listed by the reviewer. Summary by the orchestrator: the work order files, the Phase 10 close and gate records, and the services and rag files named under FILES REVIEWED; Grep for regions, credentials, budget and rate keys, SemanticDescription, MalformedModelOutput, decoders in ApiExamplesSuite, read limits, max-records, and the Dockerfile.

ASSUMPTIONS:
- Core config defaults are as read in scholarchain-reference.conf.
- No source has changed since Phase 10 check-04, as the work order states.
- I did not confirm whether a core JSON reader exists for AnswerResponse, Provenance or QueryPlan. Views.scala uses `Json.encode` for them.

RISKS:
- Large parts of rag were not covered (see NOT COVERED), and some findings may remain there.
- The B04-2 severity may need a human ruling under R9.

MANUAL ACTION REQUIRED: a human ruling on the B04-2 severity, and whether to fix or carry forward each R5 carry-over (R5).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: owner repair (rag-engineer: B04-1, B04-3, B04-7; service-engineer: B04-2, B04-4, B04-5, B04-6 and the R5 items), then re-review.

## Orchestrator note
The rag code not covered is reviewed by supplementary work order 04b.
