# Work order 12 report: documentation-engineer (saved by the orchestrator; condensed)

STATUS: COMPLETE per the agent (pending review). docs/reproduce.md: new section 15; stale text fixed (360 insertions, 27 deletions). Nothing replayed; link check 150 links, 0 bad, before one final sentence removal. Says "first real run: Phase 15".

Findings: (1) smoke-test.sh requires Neptune `available`; (2) a stopped cluster cannot be modified, start before plan/apply; (3) scholarchain-store-load.conf comment stale (7200 s; storage-engineer); (4) raw output goes to experiments/<id>/raw, not ~/scholarchain-runs (P15-R3 wording); (5) exp-a downloads under ~/scholarchain-runs/phase-15/ would be scanned by collect-evidence: use another directory; (6) .gz ruling open.
Deviations: compound and regex reads, one inline python link check. No refusals.
