# Standing instructions for Phase 7 (verbatim from the human, 2026-11-17)

> Same process rules as Phase 6: Read/Grep/Glob or plain single read-only commands for reading; agents run narrow sbt tasks in the foreground; the orchestrator runs the full sbt check, one sbt at a time; stop on refusal without retrying the same intent; the standing re-issue rule applies. No process tools.
> First items: the Phase 6 carry-overs (the DynamoDB sort key and S3 Vectors metadata must use loadable scalar fields, not structs; loaders decide "changed" by the logical content hash, never the file hash).
> No AWS account exists yet. All storage tests in sbt check run against in-memory fakes (S3, DynamoDB, S3 Vectors) and golden-file tests (Neptune bulk-load CSV and parameterized openCypher). AWS integration tests are written behind the AwsLive tag and an explicit profile, excluded from sbt check, and run in Phase 14/15. No Docker containers in sbt check.
> Service limits: you (orchestrator) fetch the current official AWS documentation pages for S3 Vectors, DynamoDB, and Neptune bulk load with WebFetch, record the limits with URLs and retrieval dates in docs/agent-runs/phase-07/service-limits.md, and storage-engineer designs against that file.
> OpenSearch is not implemented (optional; no hybrid retrieval is planned). Document that.
> storage-engineer lists the exact IAM actions each runtime role needs (including read-only Neptune access) for infra-engineer in Phase 12; it writes no infrastructure.
> Test time: the full check is 398 s. Keep new tests small. If the full check passes 480 s, stop and report so I can approve a build-engineer speed-up.
> Scope: one code-review round; afterwards only true majors get a repair, and everything else is a carry-over. Do not commit.

> This Mac has 8 GB of RAM. Never run test groups or JVMs in parallel, keep each test JVM's heap modest, and if a speed-up is needed, prefer smaller fixtures and leaner JVM settings over parallelism.

## Phase 6 standing rules carried forward (from `docs/agent-runs/phase-06/standing-instructions.md`)

- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`). No pipes, no redirects.
- Bash: only narrow sbt tasks, run bare in the foreground. Never the full `sbt check` (orchestrator only). One sbt at a time.
- Edits: Write or Edit only, never a shell command.
- No process tools (`ps`, `jstack`, `kill`, and similar).
- A refusal ends that line of work; report it verbatim, never retry it in another form.
- Do not commit.
