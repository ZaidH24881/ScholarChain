# Work order 44: rag-engineer, fix review findings P14-I-1 to I-4 in the raw-capture tool before the human's paid run

Authority: docs/agent-runs/phase-14/work-order-43-report.md (the code-reviewer findings) and ruling F6. The full check after work order 42 passed (1,885 tests). No sbt is running now; keep to one at a time.

Files: modules/rag/src/main/scala/scholarchain/rag/runtime/dev/RawCapture.scala and modules/rag/src/test/scala/scholarchain/rag/RawCaptureSuite.scala only.

## Fixes
1. **P14-I-1.** Guard `CollaborationWorkflow.run` and the fallback with NonFatal, as RagWorkflow.run does (services Composition.scala:311-313, read only). On an exception, still write the capture file with every raw reply already recorded, plus the exception class name (never the message if it could carry request text; use the same redaction as Llm.scala). Exit non-zero with a clear line. Add a test where the workflow throws after one recorded call: the capture is written, it contains that raw reply, and the key is absent.
2. **P14-I-2.**
   - Compare real paths: take the real path of the deepest existing ancestor of the capture and audit paths, and refuse when it is inside the real working directory, the repository root, or a case variant of it.
   - Refuse an audit directory that already exists.
   - Tests: a symlink into the repository is refused, an existing audit directory is refused, and an ordinary path under a temporary directory is accepted.
3. **P14-I-3.**
   - Add a hard ceiling in the tool: at most 3 calls and at most $0.05, whatever the flags or config say. A higher flag is refused before any data is opened, and the message names the ceiling.
   - Add a test that exercises the CLI path through the computed limits: min(flag, config) and the ceiling, so swapping min for max, or dropping the flag, fails it.
   - Also refuse non-finite or non-positive budgets cleanly; `Infinity` currently throws NumberFormatException.
4. **P14-I-4.** Correct the header comment: the class is in the rag jar and therefore bundled in the services assembly, but no service code references it, so the service cannot reach it.

## Checks
- Run `sbt -batch "rag/testOnly scholarchain.rag.RawCaptureSuite"`, then `sbt -batch rag/test`, then `sbt -batch rag/scalafmtCheckAll`, one at a time. Check that no other sbt is running before each.
- Do not pipe sbt output into rg or grep.
- Report BLOCKED-ON orchestrator for the full check.

## Constraints
- No other file changes, and no prompt, schema, parser or default config change.
- No paid call and no AWS.
- If a refusal occurs, stop that line of work; do not rerun in another form.

## Report
- STATUS;
- the diff summary for each finding;
- the tests added, with their names;
- the exact command output lines.

Also restate the human's morning commands (steps 0-3 from work order 42), corrected:
- `$HOME`, not `~`, inside quoted arguments;
- `max-output-attempts = 1` in repro.conf;
- the new ceiling;
- the expected output lines, including the exception path.
