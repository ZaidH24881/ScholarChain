# Phase 03 — Review 01 — code-reviewer: full Phase 3 diff

Authority: human ruling 6 in `docs/agent-runs/phase-03/rulings-06.md`. You are read-only and have no shell. The orchestrator pastes the command evidence below.

## Scope
Everything changed since the `phase-02` tag (commit 1713a4d). Nothing has been committed since; all Phase 3 changes are uncommitted in the working tree.
- **Modified:** `build.sbt`, `project/Versions.scala`, `CLAUDE.md`, `docs/agents.md`, and `tests/contracts/src/test/scala/scholarchain/tests/contracts/JsonLibraryContractSuite.scala`.
- **New under `modules/core/src/**`:** main Scala in `scholarchain/core/` and `config/`, plus `scholarchain-reference.conf`, test suites, and the frozen wire JSON under `src/test/resources/wire/`.
- **New under `datasets/**`:**
  - `dataset-manifest.yaml`
  - `scripts/` (fetch-dblp, fetch-openalex, fetch-crossref, fetch-orcid, make-samples, validate-manifest, test-validate-manifest, `lib/common.sh`)
  - `samples/` (dblp, openalex, crossref, orcid)
  - `schemas/` (dblp.md, openalex.md, crossref.md, orcid.md)
  - The `.gitkeep` placeholders were deleted.
- **Evidence:** everything under `docs/agent-runs/phase-03/`. Read these as evidence, not as review targets: work orders 01–10 and their reports, rulings 03–06, `license-verification.md`, `human-validate-manifest.txt`, and `human-test-validate-manifest.txt`.

## Review against
1. **The Phase 3 work order:** `docs/agent-runs/phase-03/prompt.md` (the dataset-engineer and domain-engineer bullets, and the requested report items).
2. **The Phase 3 gate**, in `docs/spec/project-spec.md`, "Phase 3" section, including "Required stable ID principles":
   - every record has provenance;
   - wire-format contract tests pass;
   - dataset manifest validation passes;
   - sample scripts do not silently fetch large files;
   - pair-ordering and time-window tests pass;
   - **no dataset licence, identifier, or source is invented.** Use `license-verification.md`, and spot-check the manifest against it.
3. **The human rulings** in `rulings-03.md` through `rulings-06.md`. For example:
   - Semantic Scholar is fully excluded, in both datasets and core;
   - OpenAlex is API-only with a Secrets Manager placeholder and no key value;
   - Crossref abstracts are excluded;
   - ORCID ingestion drops email, personal-address, and email-verified elements while institution location is kept;
   - schema versions stay at v1;
   - the guard line was declined, so `docs/agents.md` must contain no `datasets/scripts` script-authority rows. Check the result of work order 10.
4. **CLAUDE.md invariants:**
   - `core` has no AWS, Hadoop, Spark, or HTTP dependency;
   - one JSON library and one test framework;
   - no hardcoded buckets, endpoints, account IDs, thresholds, model IDs, windows, or algorithm parameters in code;
   - provenance;
   - determinism;
   - no secrets.
5. **Ownership:** every changed path was written by its owner per the map in `docs/agents.md`. The work order and report files name the writer of each change.

Also look for:
- tests that would still pass if the behavior broke;
- stable-ID collision or ambiguity;
- pair-canonicalization holes;
- config-precedence bugs;
- validation gaps;
- scripts that could download a full corpus without both opt-in flags;
- scripts that print or persist secrets;
- a hard-coded personal email in the Crossref `mailto`;
- sample privacy (contact details, abstracts);
- frozen wire files that disagree with the documented formulas.

## Evidence pasted by the orchestrator
- **`sbt -batch check`, last passing run** (domain-engineer, work order 07, 2026-11-12 02:43:53): core "Passed: Total 135, Failed 0"; contracts "Passed: Total 4, Failed 0"; markTestRun updated the marker; EXIT=0. No source or build file under `modules/`, `tests/`, or `project/`, nor `build.sbt`, is newer than `.claude/.last-test-run`. The orchestrator checked this with `find -newer` after work order 07.
- **Dataset validation (human-run):** validator "OK: 4 datasets, 8 samples, 199067 bytes of samples, 10 sample links"; test "33 passed, 0 failed".
- **Agent-system validator** (work order 09): exit 0, "57 passed, 0 failed" in hooktest, "335 shell-level passes, 0 shell-level failures". The work order 10 result is in `work-order-10-report.md`.

## Report
- Verdict: `APPROVE` or `REQUEST_CHANGES`.
- **Blocking (major) findings:** list them first. For each, give the file and line, the evidence, the violated requirement (work order, gate, ruling, or invariant), and the owning agent who must fix it.
- **Minor findings:** list them separately, in the same format.
- Name anything you could not verify without a shell, so the orchestrator can supply the evidence.
