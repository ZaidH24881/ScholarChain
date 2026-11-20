# Phase 11 common rules for every work order (orchestrator, 2026-11-19)

Every Phase 11 work order includes these rules by reference. Read `docs/agent-runs/phase-11/prompt.md` and `standing-instructions.md` first.

## Process (agents with Bash)
- Read files with `Read`. List with `ls` or `find`.
- Search only with `rg -F -n "<fixed string>" <path>`, one command per Bash call, no pipes, redirects, or compound commands. The fixed string must not contain `(`, `)`, `>`, `<`, `$`, `|`, `&`, `;`, backslash, or backquote. If you need one of those, search for a simpler literal substring instead (banned-character re-issue rule).
- Update of 2026-11-20: banned-character refusals have recurred (WO 01, 07, 08, 12, 14, 23, 25, 30, 31). Prefer Read with `find`/`ls` over `rg`. If you use `rg -F`, the fixed string must be a plain word or identifier: letters, digits, spaces, `-`, `_`, `.`. It must never contain the word `aws`.
- sbt: narrow tasks only, in the foreground, one at a time, with `-batch` (for example `sbt -batch adversarialTests/test`, `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.XSuite"`, `sbt -batch scalafmtCheckAll`). Never run `sbt check`; the orchestrator runs it alone. The Mac has 8 GB RAM: never start a second JVM. Use no process tools (`ps`, `kill`, `pkill`, `lsof`).
- Run every sbt command from the repository root `/Users/zaidhaidry/ScholarChain`. Your shell may start elsewhere, so if it does, use `env -C /Users/zaidhaidry/ScholarChain sbt -batch ...` (added 2026-11-20 after WO 11).
- A refusal by a hook, a permission rule, or the classifier ends that line of work (control rule 12). Report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Never retry the intent in another form.

## Phase 11 prohibitions (R1, R2)
- No live AWS: no `aws` CLI, no Terraform, no live AWS SDK client, no reading `~/.aws`. Neptune, DynamoDB, S3, and S3 Vectors failures are tested only with fakes or stubs at the existing client seams.
- No paid or network APIs: no Voyage, no Anthropic, no HTTP to anything except a loopback server started by a test. Fake embedding and LLM clients only.
- No commits, tags, or pushes.

## Region (R3)
The AWS home region is `us-east-2` (`docs/spec/aws-account-setup.md`). The approved profile is `scholarchain` (temporary credentials from `aws login`). No IAM users or long-term access keys.
