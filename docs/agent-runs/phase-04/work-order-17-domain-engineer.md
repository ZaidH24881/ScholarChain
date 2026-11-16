# Phase 4 work order 17: domain-engineer (work-topic link record)

Owner: domain-engineer. Territory: `modules/core/**`. Follow `work-order-17-route.md` for every tool call.

## Ruling (rulings-10 item 1)
Add a work-topic link record: work ID, topic ID, score if present, provenance. hadoop-engineer will map and export it next.

## Context
- Review finding: `work-order-12-report.md` major 1. WorkRecord (Records.scala:75-89) has no topic field; Topic (:235-240) has no work reference.
- Follow the existing Phase 4 record pattern (MentionTeam, AuthorPaperRecord, IdentifierLink): versioned schema, `RecordKind`, stable ID function with documented inputs, strict decoding (`allowUnknownKeys(false)`), validator, saved JSON example, contract tests including failure cases for every validator rule. Score: optional, finite, with a documented range (OpenAlex topic scores are 0..1); reject NaN and infinities.
- Do not change existing records or frozen IDs. If you find that an existing frozen ID or fixture must change, stop and report BLOCKED-ON with owner human.
- Also decide (and document) the policy-version contract for Hadoop records: today `hadoop.policy-version` defaults to "hadoop-v1" in `scholarchain-reference.conf:128`. hadoop-engineer will make the record policy version reflect the real version (rulings-10 item 2). If a core change is needed for that (for example a documented composite version format or removal of the static default), make it here with tests; otherwise state that no core change is needed.

## Verification
Narrow sbt tasks only: `sbt -batch core/test`, `sbt -batch core/scalafmtCheck core/Test/scalafmtCheck`.

## Report
Your report contract, plus: the record shape, ID formula with full inputs, schema version, saved example, and the policy-version decision.
