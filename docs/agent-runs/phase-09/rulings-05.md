# Phase 9 rulings 05 (orchestrator, 2026-11-18)

Context:
- `work-order-07-report.md`: REQUEST_CHANGES with F1 major and F2–F4 minor.
- `check-04-evidence.txt`: full check passed, 1,345 tests, 340 s.

1. **F1 is a true major and is repaired in work order 08 (rag-engineer).** It lets a wrong community, component, or maximum-team membership show as VERIFIED, which is the same kind of defect as M1(c) and M2.
2. **F2 is repaired in the same work order** as a test of R7, plus case-insensitive matching on full names. The work order touches this code anyway and the change is small. Matching on partial names stays a known failure mode: R7 is a heuristic, and the structured anchor (M2) is the deterministic control.
3. **F3 and F4 are recorded as known failure modes for the benchmark.** They are not repaired in Phase 9. They are carry-overs to rag-engineer for the Phase 16 frozen evaluation, which is the experiment-engineer gate:
   - metric and delta expectations are derived from workflow `FactBuilder` code;
   - `RunRecords` has CSV robustness gaps.
4. **Process.** The repair is followed by the orchestrator's full check, then a final narrow re-review of F1 only. If that re-review finds a further major, the orchestrator reports it to the human instead of starting another loop.
5. **No benchmark rerun by the agent is needed** unless the gold-plans output could change. The agent may run `--gold-plans` once if its change touches the gold synthesizer. The question set must not change.
