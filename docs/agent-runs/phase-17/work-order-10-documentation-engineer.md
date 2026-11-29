# Work order 10 (documentation-engineer): correct the extension date

Rules: docs/agent-runs/phase-17/common-rules.md. Estimate 5 min. Human correction (human-rulings.md): the extension was reported on 2026-11-24, not 2026-11-26.

In README.md:376 and docs/deliverables.md:130, change "extended by the instructor according to the project owner (2026-11-26)" to "extended by the instructor according to the project owner (reported 2026-11-24)". Change nothing else. Then run `rg -F -n "according to the project owner" README.md docs/deliverables.md reports/final-report.md`. Every hit must read "reported 2026-11-24". Do not edit docs/agent-runs/**.

Report: the edits with file and line, and the rg output.
