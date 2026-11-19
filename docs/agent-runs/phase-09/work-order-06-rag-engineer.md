# Phase 9, work order 06: repair of review majors M1–M4

Owner: `rag-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/rag/**` and `prompts/**` only.

Read first:
- `docs/agent-runs/phase-09/work-order-05-report.md` (the review findings)
- `docs/agent-runs/phase-09/rulings-04.md`
- your own `docs/agent-runs/phase-09/work-order-04-report.md`
- `docs/agent-runs/phase-09/standing-instructions.md`

Process rules are the same as in work order 04:
- narrow sbt only (`rag/test`, `rag/Test/compile`, `scalafmtCheckAll`), one sbt at a time;
- `rg -F` patterns hold no `|`, `(`, `*`, `$`, `>`, or backslash;
- no interpreters, pipes, or shell variables;
- if `scalafmtCheckAll` fails, fix the files with Edit;
- a refusal ends that line of work (control rule 12).

The full check is at 344 s of 480 s, so keep new tests small and fixture-based.

## Required

1. **M1: no unverified text in the answer.**
   - (a) Model `missingEvidence` strings never reach the summary. Missing-evidence notes in the answer come only from the deterministic stages, from the bundle's `missing` list.
   - (b) A MISSING_EVIDENCE claim is kept only when it corresponds to a deterministic missing-evidence entry it cites, or it is dropped.
   - (c) A graph-fact claim (PATH_HOP, IDENTITY, COMMUNITY, METRIC, …) must carry at least one checkable value and cite a fact whose kind fits the claim type. Otherwise it is UNSUPPORTED and removed. Write down the claim-type-to-fact-kind table.
   - (d) Any NotFound value makes the claim UNSUPPORTED.
   - Under rulings-04 item 4, removed claims do not keep their text in `AnswerResponse.claims`: either redact it to a fixed marker, or drop the claims and record them only by status and count in the audit. Also, `unsupportedReason` becomes fixed text.
2. **M2: quantities are anchored.**
   - Every quantity on a researcher-scoped field must name its `researcherId`, and its window when the cited fact is windowed.
   - A missing anchor makes the quantity unverifiable, so the claim is UNSUPPORTED.
   - Update `answer-synthesis-output-v1` accordingly. Because the output contract changes, bump it and the synthesis prompt to v2 rather than editing v1 in place.
   - The quantity's researcherId must be among the claim's `researcherIds`.
3. **M3: no silent homonym choice** (rulings-04 item 2).
   - Any probe hit makes a bare name ambiguous, unless the user typed the exact numbered name.
   - The candidate list and the identity disclosure state the probe bound.
4. **M4: independent expected answers** (rulings-04 item 3).
   - The generator derives the expected ambiguous candidates and the expected rankings without `ResearcherResolver`, the rank index, or workflow code.
   - Regenerate the frozen question set and report the old and new hashes.
5. **Tests.** Every repair gets a test that fails without it:
   - a model `missingEvidence` assertion absent from the summary;
   - an R9-style hop claim citing a METRIC fact being removed;
   - a mixed match-plus-NotFound claim being removed;
   - a quantity without a researcherId being UNSUPPORTED;
   - a probe-hit name returning candidates;
   - generator expectations computed independently, for example a fixture in which a deliberately broken resolver would disagree.

## Done criteria
- `sbt -batch rag/test` and `sbt -batch scalafmtCheckAll` pass after your last source change. Report the counts and time.
- Run `--dry-run` once and `--gold-plans` once on the final code, with `sbt -J-Xmx2g -batch "rag/runMain scholarchain.rag.runtime.benchmark.BenchmarkMain ..."`, and report their full output lines. Do not run `--execute`.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- The report gives:
  - the per-major change and the files changed;
  - the updated verification-rule table;
  - the prompt and schema versions;
  - the new question-set hash;
  - the human `--execute` command with its worst-case cost;
  - `COMMANDS RUN`, listing every tool call.
