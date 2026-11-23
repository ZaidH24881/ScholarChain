# Work order 45: code-reviewer, re-review of the P14-I-1 to I-4 fixes in the raw-capture tool

Scope: the work order 44 changes to modules/rag/src/main/scala/scholarchain/rag/runtime/dev/RawCapture.scala and modules/rag/src/test/scala/scholarchain/rag/RawCaptureSuite.scala, which goes from 7 to 12 tests. Your findings are in docs/agent-runs/phase-14/work-order-43-report.md. The orchestrator is running the full check; the owner reports `rag/test` 182/182 and scalafmtCheckAll passing.

Check each fix:
1. **I-1.** NonFatal guards on the workflow, the fallback, the per-call diagnosis and document building; the `minimal` last-resort document; exit code 3; only the class name kept. Can a key or a request text reach the capture through an exception path? Is any paid call made after a workflow exception?
2. **I-2.** `realOf` real-path containment against the working directory, its real path, and the repository root (nearest `.git`), compared case-insensitively by whole components. Check the existing-audit refusal and the re-check before writing. Any bypass left beyond the disclosed time-of-check race?
3. **I-3.** The ceilings MaxCallsCeiling = 3 and BudgetCeilingUsd = 0.05, checked before any data is opened; the budget parse refusing non-finite and non-positive values; `limitsOf` = min(flag, config, ceiling). Does the new test fail if min becomes max, or if the flag is dropped?
4. **I-4.** Is the header comment now accurate?
5. Anything else that changed, especially a new public API (`writeCapture` and `lineOf` are now public)?

Return APPROVE or REQUEST_CHANGES with findings (file:line, severity, owner). Be quick.
