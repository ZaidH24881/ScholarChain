# Phase 11, work orders 02 to 05: adversarial read-only review (work order B), shared instructions

Owner: `code-reviewer` (four fresh contexts, one per area; each is an independent review)
Issued by: orchestrator, 2026-11-19. Authority: `prompt.md`, work order B, and rulings R3 and R5.
Read-only. Use Read, Grep, and Glob. Do not edit any file.

Read first: `docs/agent-runs/phase-11/prompt.md` (work order B, verbatim), `standing-instructions.md`, `common-rules.md` (the prohibitions and region sections apply to you), `CLAUDE.md`, `docs/agents.md`, `docs/spec/project-spec.md` (the sections relevant to your area), and `docs/spec/aws-account-setup.md`.

## Why the review is split
The repository has about 56,000 lines of main Scala and 35,000 lines of test Scala, too much for one context. Each work order covers one area completely, applying all twelve review items in the prompt's order to that area. The orchestrator merges the four reports into `review-report.md`. The full current diff against `HEAD` (`060e458`) is only `docs/agent-runs/version-log.md` and the new, untracked, human-owned `docs/spec/aws-account-setup.md`; WO 05 covers it.

| WO | Area |
|---|---|
| 02 | `modules/core/**`, `modules/hadoop/**`, `modules/entity-resolution/**`, `datasets/**` |
| 03 | `modules/spark/**`, `modules/storage/**` |
| 04 | `modules/rag/**`, `prompts/**`, `modules/services/**`, and the R5 carry-overs |
| 05 | Cross-cutting: `build.sbt`, `project/**`, `.scalafmt.conf`, `docker/**`, `infra/**`, `scripts/**`, `experiments/**`, `load-tests/**`, `releases/**`, `reports/**`, `tests/**`, `docs/**` (excluding `docs/agent-runs/**`), the full current diff, the repository-wide region sweep (R3), and repository-wide ownership (item 3) |

Stay in your area, except to follow a call or a contract into another module when you need to verify a finding. A finding whose defect lies in another area is still reported, with that area's owner.

## Test evidence
You cannot run tests. The latest verified full `sbt check` is Phase 10 check-04: exit 0, 1,480 tests, 0 failed, 1 skipped (gated probe), 304 s (`docs/agent-runs/phase-10/check-04-evidence.txt`). No source has changed since then. Test-engineer is adding adversarial tests in parallel; you do not review those in this round.

## Region rule (R3)
Flag every hard-coded or default AWS region other than `us-east-2` (for example `us-east-1`, `us-west-2`, `eu-west-1`), and every place that assumes IAM users or long-term access keys, in configuration, code, tests, and docs in your area, under item 2 or 12, with the owning agent. WO 05 also sweeps the whole repository for this; overlaps are fine.

## Severity
- **critical:** data loss, a secret exposure, an unbounded cost path, or an incorrect deterministic graph fact delivered to users.
- **major:** a correctness, security, contract, or stated-requirement failure, or a test that would pass with the behavior broken for a required behavior.
- **minor:** robustness, clarity, or a low-impact gap.

A verdict of `APPROVE` means no critical or major verified finding remains in your area.

## Output
Your role's report contract. For every finding give: an id (`B<WO>-<n>`, for example `B02-3`), the review item number (1 to 12), severity, file and line, the concrete failure input, the expected impact, the owning agent, and what you read to verify it. Drop anything you could not verify against the actual file. List the files you reviewed, and say which parts of your area you could not cover.
