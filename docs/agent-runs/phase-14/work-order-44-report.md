# Work orders 44 and 45 (rag-engineer fixes to the raw-capture tool; code-reviewer re-review APPROVE), recorded by the orchestrator

## Fixes (work order 44)
- **P14-I-1:**
  - NonFatal guards on the workflow, the fallback, each call's diagnosis, and building the document (with a `minimal` last-resort document);
  - no fallback call after a workflow exception;
  - only class names are kept;
  - exit 3 when the capture is written after an exception.
- **P14-I-2:**
  - real-path containment against the working directory (as given and resolved) and the nearest repository root, compared case-insensitively by whole components;
  - dangling links refused;
  - an existing capture or audit path refused;
  - a re-check before writing, and CREATE_NEW.
- **P14-I-3:**
  - ceilings of 3 calls and $0.05, checked before any data is opened;
  - the budget parse refuses non-finite and non-positive values;
  - limits = min(flag, config, ceiling), with a test that fails on max or on a dropped flag.
- **P14-I-4:** the header comment corrected: bundled in the services jar, not referenced.
- **Tests and checks:** RawCaptureSuite has 12 tests; `rag/test` 182/182; scalafmtCheckAll passes.

## Re-review (work order 45): APPROVE
Minor findings, carried to Phase 15 (rag-engineer):
- P14-J-1: if the write-time re-check or the write fails, the paid replies are lost. Mitigation: the human uses a fresh path outside the repository, which the morning commands do.
- P14-J-2: an exception from `llm.close()` in the finally block escapes the guard.
- P14-J-3: only the nearest `.git` counts (the submodule edge case). Not relevant when the tool runs from the repository root.

## Orchestrator correction to the morning commands
repro.conf adds `scholarchain-rag.runtime.llm.max-transport-attempts = 1`, so a transient provider error does not use up a call on a transport retry and crowd out the v2 fallback. The 3-call ceiling holds either way.
