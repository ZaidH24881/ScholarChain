# Phase 5, rulings-23 (human, 2026-11-17; recorded by the orchestrator)

1. **Item 4 of the factory batch.** Work order 48 must cover the guard's `(` false positive on read-only search patterns. If it does not, the orchestrator adds a follow-up `factory-engineer` work order with block and allow probes, and confirms that no existing block probe weakens.
   - **Orchestrator note:** work order 48 already contains this as item 4, with allow probes (`rg -F -n "X(" path`, `rg -F -n 'X(' path`) and block probes (the Phase 4 bypass shapes and new ones). Work order 49 (`code-reviewer`) will confirm that no existing block probe was weakened.
2. **Status file.** The orchestrator writes `docs/agent-runs/phase-05/phase-05-status.md` and keeps it updated as work orders finish. It must cover:
   - every work order and its status;
   - every ruling;
   - the headline metrics;
   - the leakage finding;
   - the cost total;
   - the carry-overs;
   - the remaining steps.
3. **Close-out.** After work order 48, the orchestrator continues to the work order 49 review and stops for human ratification. Do not commit.
