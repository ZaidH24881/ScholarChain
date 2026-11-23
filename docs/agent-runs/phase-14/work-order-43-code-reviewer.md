# Work order 43: code-reviewer, review the ruling F6 raw-capture dev tool

Scope: two new files.
- modules/rag/src/main/scala/scholarchain/rag/runtime/dev/RawCapture.scala: a capturing transport wrapper, a dry-run transport, recording planner and synthesizer wrappers, a diagnosis replay, `RawCapture.run`, and `RawCaptureMain`. It is reached only by `sbt rag/runMain`.
- modules/rag/src/test/scala/scholarchain/rag/RawCaptureSuite.scala: 7 tests.

Context: docs/agent-runs/phase-14/human-rulings.md, "Ruling F6"; docs/agent-runs/phase-14/work-order-42-rag-engineer.md. The owner's diagnosis: the synthesis stage failed, most likely because `ModelJson.parse` (Prompts.scala:79-85) requires the trimmed text to start with `{` and end with `}`, and the reply was wrapped in a fence or prose. The same failure appeared in Phase 9 run 4 with v2.

Owner's evidence: `rag/test` 177/177 and scalafmtCheckAll passing. The orchestrator is running the full check.

Questions (security and bounds first; this tool makes paid calls with a real key, run by the human):
1. **Key safety.** Can the key reach the capture file, the audit, stdout, stderr, an exception message or toString? Check every path: the request recording, failure texts (ApiKey.redact), and the wire-logging refusal.
2. **Bounds.** Are at most 3 provider calls and $0.05 enforced in code? That is, min(--max-calls, config), min(--budget-usd, config), the process cap, and BudgetedLlm refusing past the limit, including the fallback call. Can any path, such as a retry, the fallback or verification, make a 4th call? Are both flags required?
3. **Path safety.** Does it refuse capture or audit paths inside the working directory or the repository, and existing files? Does it write nothing else?
4. **Isolation.** Is it unreachable from the service? Nothing in services, core or storage may reference `runtime.dev`. Does it change no runtime behaviour, prompt, schema or default config?
5. **Fidelity.** Does it run the service's own workflow and config (v3 prompt, v2 schema, vectors disabled), so the capture reflects the deployed failure? Does the v2 fallback, selected by override file, use identical user text?
6. **Tests.** Would they fail if the key leaked, if a 4th call were possible, or if the default prompt changed?
7. Check the diagnosis claim against Prompts.scala:79-85 and Synthesis.scala:223-255.

Return APPROVE or REQUEST_CHANGES with findings (file:line, severity, owner).
