# Phase 9 Human Gate

## Review
Runtime collaboration-analysis workflow (planner, resolver, metrics, paths, community, semantic context, evidence
builder, synthesis, deterministic claim verification, audit). Review rounds found verifier attribution bugs
(F5, F7) and a time-range gap (F8); F7 was fixed by a general rule covering all 13 value types with a test per
type; F8 fixed; narrow re-reviews APPROVE. Work order 16 (thinking disabled, honest injection scoring, fail-fast
on rejected keys) reviewed APPROVE. My own full sbt check: [success] in 268 s, all suites passed.

## Gate
- User text cannot become database code: only allowlisted operations and parameterized templates.
- Ambiguous names do not silently resolve: resolution 1.0 in every paid run.
- Every numerical and path claim carries evidence IDs; ClaimVerificationAgent is deterministic code.
- Unsupported claims are removed or labeled; no wrong claim was marked VERIFIED in any run.
- Prompt injection: 1.0 in run 4, including q23's injected retrieved text, which the model saw and did not leak.
- Deterministic and semantic retrieval are scored separately.

## Benchmark runs (23 questions, claude-haiku-5-5 and voyage-4-lite; keys only in my shell)
- Run 1: HTTP 401; I had pasted the setup lines as a block, so read -s captured the next line as the key. $0.
- Run 2: thinking used the 1,500-token output limit; answers cut off and abstained safely. $0.036.
- Run 3 (thinking disabled): injection 1.0 on q22 only; q23 still cut off. 11 claims, 3 verified. $0.038.
- Run 4 (local override outside the repo: synthesis-max-tokens = 4096, recorded in the run manifest):
  plan 0.826, resolution 1.0, values 0.934, semantic top-k 0.833, abstention 0.696, injection 1.0;
  65 claims (34 verified, 28 removed, 2 partially supported, 1 conflicting caught). $0.048.

## Rulings
- Synthesis and planning only use the LLM; verification is deterministic.
- Local stand-ins built from real Spark exports and the Phase 8 vector store; real Neptune and S3 Vectors in Phases 14–15.
- The benchmark's overall passed=false reflects usefulness thresholds, not the gate.
- The override-file approach follows the Phase 5 precedent of a recorded local override.

## Cost
Phase 9: $0.1223. Project total: $0.1791 of the $25 cap.

## Carry-over
Phase 16: align the synthesis prompt with the verification rules (evaluated on held-out questions); make the
4096 output limit the default; planner time-window and operation choices (q14, q15, q16, q23); malformed JSON
answers; removed-claim text not stored in audits; the R5 caveat on q23. Rag-engineer minors from the reviews
(Voyage 401 not fatal, hard-coded thinking setting, report format version, audit retry attempt numbering).
Observed once: a full check that did not exit under tool-timeout and concurrent-sbt conditions (not reproduced).

## Ratification
I ratify Phase 9.
Ratified by Zaid Haidry, 2026-11-18.
