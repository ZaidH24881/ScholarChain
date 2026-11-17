Rulings on work order 17:

The ( refusal is the known false positive. I ran sbt fmt myself (docs/agent-runs/phase-05/human-sbt-fmt-2.txt), and I’m installing the scalafmt CLI so the format-on-edit hook works from now on. The minor deviations (print-diff format check, chained rg, cd && before sbt) are recorded.
Yes: run entityResolution/test and scalafmtCheckAll, then the full sbt check.
Policy: two mentions with different validated ORCIDs are REJECT (strong negative evidence, with its own reason code), not CONFLICT. CONFLICT is reserved for authoritative identifiers that contradict each other about the same entity (one mention carrying two ORCIDs, or one ORCID mapped to two OpenAlex author IDs). Exact-ID conflicts still never merge. Apply it before the queue is frozen, regenerate the queue if any row’s stratum changes (labels are still empty), and keep the er-split-v1 assignment rule.
The match path stored as the first reason code is accepted, documented; a dedicated MatchDecision path field is a carry-over for domain-engineer.
Send work orders 16 and 17 to code-reviewer (in parallel, no sbt), covering leakage, determinism, the conflict rule, and stratification. I start labeling only after APPROVE.
One sbt at a time. Do not commit.
