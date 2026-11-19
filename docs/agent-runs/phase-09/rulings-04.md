# Phase 9 rulings 04 (orchestrator, 2026-11-18)

Context: `work-order-05-report.md` (REQUEST_CHANGES: 4 majors, 8 minors) and `check-03-evidence.txt` (full check passed: 1,339 tests, 344 s).

1. **All four majors are true majors and are repaired in work order 06 (rag-engineer).** Each one lets unverified content reach the answer, or makes the benchmark circular.
2. **The M3 repair stays inside rag, with no new storage read in Phase 9.** The resolver treats a name as ambiguous whenever any probe "name 0001"–"name N" finds a researcher, unless the user typed the numbered name exactly. It returns the candidates or abstains, and it says that the candidate list may be incomplete beyond probe N. A bare name with no probe hits may still resolve, and the identity disclosure states the probe bound. A bounded prefix or numbered-name read (a new openCypher template and DynamoDB index) is a carry-over to storage-engineer for Phases 14–15.
3. **The M4 repair** derives expected candidates and rankings independently of `ResearcherResolver`, the rank index, and the workflow code. It uses a separate, simple derivation over the run's exported records, such as a direct scan with an explicit sort and name-normalization step written in the generator. The frozen question set is regenerated, so its hash changes. That is allowed, and both hashes are reported.
4. **Minors.** Under the standing scope, only the minors that a major's repair naturally covers are fixed:
   - minor 6: tests for M1 and M2;
   - minor 1: removed claims must not keep their text in `AnswerResponse.claims`, or they must be clearly marked, under the M1 rationale;
   - minor 3: `unsupportedReason` is replaced by fixed text, under M1.

   Minors 2, 4, 5, 7 and 8 are recorded as known failure modes or carry-overs:
   - 4 and 5 are failure modes;
   - 7 is a carry-over to service-engineer and rag-engineer in the services phase;
   - 2 and 8 are low-risk; rag-engineer may fix them only if a fix takes a single line.
5. **Benchmark reruns.** After the repair, rag-engineer may run `--dry-run` once and `--gold-plans` once on the final code. The orchestrator re-runs the full check, then a fresh code-reviewer does a narrow re-review of the repair only.
