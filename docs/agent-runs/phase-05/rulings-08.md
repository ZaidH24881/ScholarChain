# Phase 5 rulings 08 (human, after work order 17; recorded by orchestrator)

1. **Refusal and formatting.**
   - The work order 17 `(` refusal is the known false positive.
   - The human ran `sbt fmt` (`docs/agent-runs/phase-05/human-sbt-fmt-2.txt`).
   - The human is installing the scalafmt CLI so the format-on-edit hook works from now on.
   - The minor deviations are recorded:
     - the print-diff format check;
     - chained `rg`;
     - `cd &&` before sbt.
2. **Checks.** The orchestrator runs `entityResolution/test` and `scalafmtCheckAll`, then the full `sbt check`.
3. **ORCID policy change.**
   - Two mentions with different validated ORCIDs are REJECT, not CONFLICT. This is strong negative evidence and gets its own reason code.
   - CONFLICT is reserved for authoritative identifiers that contradict each other about the same entity. Examples:
     - one mention carrying two ORCIDs;
     - one ORCID mapped to two OpenAlex author IDs.
   - Exact-ID conflicts still never merge.
   - Apply this before the queue is frozen. If any row's stratum changes, regenerate the queue (labels are still empty).
   - Keep the `er-split-v1` assignment rule.
4. **Match path.** Storing the match path as the first reason code is accepted and documented. A dedicated `MatchDecision` path field is a carry-over for `domain-engineer`.
5. **Review before labelling.**
   - Send work orders 16 and 17 to `code-reviewer`, in parallel, with no sbt.
   - The review covers leakage, determinism, the conflict rule, and stratification.
   - The human starts labelling only after APPROVE.
6. **Process.** One sbt at a time. Do not commit.
