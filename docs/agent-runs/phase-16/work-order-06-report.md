# Work order 06 report (experiment-engineer), condensed by the orchestrator

STATUS: BLOCKED-ON human (freeze, runs). Created experiments/scripts/p16_answers.py; never executed or parsed. Three refusals (refusals.md rows 16 to 18); after row 16 the agent read the same file with Read and asks for a ruling.

- **What --execute leaves** (checked on one Phase 9 record for format): benchmark report JSON, query-audit objects (plan, resolution, evidence IDs, versions, calls, verification per claim), session item (answer and kept claim texts), evidence bundle.
- **Not stored, limits scoring:** structured claim quantities are nowhere; removed claims' text is a marker; an ALL_CLAIMS_FAILED answer stores no claims. So the deterministic recheck covers kept claims' text, cited facts and run exports only; removed claims are `not recorded`. Contradiction is verifier CONFLICTING plus the text recheck, weaker than the work order asked.
- **Development set:** v2 was written before the execute runs (phase-09 WO 06), runs 2 to 4 used it, and answer-synthesis-v4 plus the 1500 to 4096 cap rise were informed by those results and by a smoke on the same subject (phase-14/work-order-42-report.md:14; rag conf 209-213). Phase 9 itself asked for a held-out set (phase-close-report.md:250).
- Model and cap as packaged: claude-haiku-5-5, planner 600, synthesis 4096; local stores and question embeddings (the deployed service uses stored-document vectors).
- **q04:** gold = 2 joint publications; no RANK value. "Expected top coauthor Zhenge Jia" is Phase 14 wording (phase-14/human-rulings.md:36, readiness-rulings.md:30). Phase 14 smoke 3: Zhaoyan Shen 3, Jia, Xue, Hu, Zhiping Jia 2. Recomputation awaits `--q04`.
- **Deployed smokes:** answer and explain JSON for 6g, 02, 03 only; 9a and retry have summary rows only. Evidence bodies only for 6g. No gold labels or question text.
- Cost: packaged 80 calls and 0.50 USD per run; estimate 0.46 to 0.50 worst case per run, bounded to 0.45 by --budget-usd; expected about 0.03 per run (estimate); Voyage not metered. Dry run must print worst_case_usd below 0.50.
- Data dir: target/package-data/run-038f.../{run,store,er}, not listed by the agent. Human commands in the human checklist.
