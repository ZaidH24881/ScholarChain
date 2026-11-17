Rulings:

Adopt er-v3 in Phase 5: the homonym-free policy (every DBLP homonym-number rule and feature removed), with domain-engineer bumping entity-resolution.policy-version to er-v3 and entity-resolution-engineer making it the default. Evaluate it against the frozen labels by re-deciding by pair_id, reusing the v2 adjudication decisions where the cache key matches. Run no new API calls; the 3 newly LLM-eligible pairs stay unresolved and are reported. The reported Phase 5 headline metrics are er-v3 + adjudication v2; er-v2 and the ablation are reported as the leakage finding, with the caveat that my labels partly relied on DBLP disambiguation.
Accept as documented findings: the 2 calibration false negatives, the injection-review evidence gap (2 of 31 checked against raw records), and the 3 pairs without a v2 decision.
After er-v3 passes the full check, start the approved phase-close factory-engineer batch (SubagentStop concurrency fix, role-file tool lists, sbt check description, the guard’s ( false positive). Then a final code-reviewer pass over er-v3 and the batch, and stop for my ratification.
Do not commit.
