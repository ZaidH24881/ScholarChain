# Work order 43 report (code-reviewer): F6 raw-capture tool, recorded by the orchestrator

VERDICT: APPROVE, with no critical or major findings.

- **Key safety:** no leak path. The key lives only in ApiKey, which prints redacted, and goes only into the x-api-key header. Failures are redacted and exceptions are reduced to their class name. The capture records no headers. The wire-log guard runs before the key is read, in the right (unforked) JVM. The leak test would catch a regression.
- **Bounds:** every call (planner, synthesis, retries, transport retries, fallback) goes through one BudgetedLlm that refuses at calls >= max or spend + worst > budget. A 4th call is impossible with `--max-calls 3`. Verification and embedding make no call.
- **Isolation:** nothing in services, core or storage references the tool. No prompt, schema or default changed.
- **Fidelity:** it runs the same workflow composition as the service, and the fallback uses identical user text.
- **Diagnosis:** plausible, not proven; the capture's verdicts will distinguish the causes.

## Minor findings
The orchestrator routes 1-3 to rag-engineer before the human's one-shot paid run, because each concerns the reliability or bounds of that run.

| ID | Finding | Disposition |
|---|---|---|
| P14-I-1 | An exception inside the workflow or the fallback loses the capture after the paid calls are made (no NonFatal guard, unlike RagWorkflow.run). | Fix now (work order 44). |
| P14-I-2 | The outside-the-repository check is lexical: a symlink or a case variant on APFS bypasses it, and an existing audit directory is accepted. | Fix now (work order 44). |
| P14-I-3 | No fixed ceiling (`--max-calls 80` is accepted), and no test of the min(flag, config) limit. | Fix now (work order 44): a hard ceiling of 3 calls and $0.05, plus a test. |
| P14-I-4 | The class ships in the services jar, because services depends on rag. It is unreachable, but the header comment overstates "runMain only". | Fix the comment now (work order 44). |

Reviewer notes for the human's commands: use `$HOME`, not `~`, inside the quoted sbt argument; set max-output-attempts = 1 so the fallback fits in 3 calls.
