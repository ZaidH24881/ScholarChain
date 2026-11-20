# Phase 11, work order 15: personal data in reject and origin excerpts (B02b-1), repair loop round 1

Owner: `hadoop-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` repair loop; `work-order-08-report.md` failures 10 and 11; `work-order-02b-report.md` (B02b-1).
Territory: `modules/hadoop/**`. `tests/**` belongs to test-engineer: read it, never edit it.

Read `docs/agent-runs/phase-11/common-rules.md` first; it is binding. One command per Bash call. No pipes, redirects, chains, or background runs. `rg -F` fixed strings must not contain `(`, `)`, backslash, `$`, `>`, `|`, or `;`. Run sbt from the repository root, narrow tasks only.

## Finding
B02b-1. The ORCID drops (email, emails, addresses, verified-email history) apply only inside `OrcidSummaryReader`. The raw-text excerpts in `RecordOrigin.excerpt` (Builders.scala:248-253), in reject excerpts (Rejects.scala:95-96, 117), and in CONFLICTING_DUPLICATE rejects built from the origin (NormalizeJobs.scala:273) copy the raw XML unfiltered. With `hadoop.rejects.max-excerpt-chars` raised, the excerpts persist email addresses and postal addresses. Crossref abstracts flow down the same path.

Failing tests in `RedactionAdversarialSuite`:
- "20. B02b-1: a rejected ORCID summary's reject excerpt holds no email or address"
- "20. B02b-1: an accepted ORCID summary's origin excerpt, copied into conflict rejects, holds no email or address"

## Required
- Redact personal-data elements from every excerpt that leaves the reader, at any excerpt length. This covers ORCID email and address elements, and the Crossref abstract. Choose the safest approach that still keeps a useful diagnostic excerpt, for example redacting before truncation, or omitting raw text for ORCID records altogether. Explain your choice.
- Strengthen the module ORCID drop test in `SourceNormalizerSuite`. It currently checks only `payload`, so it passes even when the excerpt leaks. Add feature tests that fail without the fix, and show this where you can.
- Keep the counters and reject reasons unchanged. If the reject format version must change, say so.

## Commands
- `sbt -batch hadoop/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.RedactionAdversarialSuite scholarchain.tests.adversarial.DblpXmlAdversarialSuite scholarchain.tests.adversarial.MissingFieldsAdversarialSuite"`
- `sbt -batch scalafmtCheckAll`

## Report
Your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
