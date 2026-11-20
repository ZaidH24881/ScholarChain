# Phase 11, work order 15 report (hadoop-engineer): B02b-1, personal data in excerpts. Archived and summarized by the orchestrator, 2026-11-20. Results are as the agent reported them.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)
OWNER: hadoop-engineer

Fix:
- New file: `modules/hadoop/src/main/scala/scholarchain/hadoop/ExcerptRedaction.scala`.
- `Rejects.scala` (`RejectFactory.build`) and `normalize/Builders.scala` (`RecordBuilders.envelope`) now build excerpts with `ExcerptRedaction.excerpt(source, text, max)`.
- Text is redacted before it is bounded, so the excerpt limit never matters. Redaction is pure, deterministic and idempotent, so conflict rejects rebuilt from an origin excerpt are identical.
- ORCID: the content of every `OrcidDrops.Elements` element (emails, email, addresses, address, verified-email, verified-primary-email) becomes `[REDACTED]`. Matching is textual: any prefix, any case, with same-name depth counting, because rejected XML may be malformed. An unclosed element is redacted to the end of the text. Over-redaction is deliberate; for example, institution `common:address` is also redacted in excerpts.
- Crossref: every `"abstract"` string value becomes `"[REDACTED]"`. An unterminated value is redacted to the end of the text.
- Every source: email-shaped text is masked. The regex uses bounded quantifiers, so it runs in linear time.
- ORCID raw text is kept, redacted, for its diagnostic value. The adversarial test also requires a non-empty reject excerpt.
- Counters, reject reasons, `reject-v1` and `source-envelope-v2` are unchanged. `provenance.contentHash` is still the hash of the raw bytes.

Tests:
- `SourceNormalizerSuite`: the ORCID drop test now checks the whole envelope, origin excerpt included, at limits 512 and 65536. A new Crossref abstract test was added.
- `RejectsSuite`: 5 B02b-1 tests (reject excerpt; origin excerpt and conflict reject, plus idempotence; malformed XML; Crossref terminated or not; email masking for every source).
- With the fix reverted: "Failed: Total 27, Failed 7". The strengthened ORCID test failed even at the default 512 limit, with "envelope leaks '<h:verified-email>true'". So the leak existed at the shipped default as well, not only at a raised limit.

Narrow results:
- `hadoop/test`: Total 133, Failed 0.
- Adversarial Redaction 6/6, DblpXml 8/8, MissingFields 3/3. Total 17, Failed 0.
- `scalafmtCheckAll`: success after `hadoop/scalafmtAll`.
- No refusals. One zsh glob error came from the agent's own command.

Semantic change, flagged for re-review as a possible contract drift: `excerptTruncated` is now true when the excerpt was cut **or redacted**. The core contract says "true when excerpt is shorter than the raw input". If a separate redaction flag or a version bump is needed, that is a core change owned by domain-engineer. Recorded as C15-1.

Risks reported:
- Redaction is heuristic: escaped JSON keys, entity-encoded emails outside drop elements, and very long email local parts can slip through.
- `RejectRecord.detail` is not redacted. Today it holds parser and validation messages only.
