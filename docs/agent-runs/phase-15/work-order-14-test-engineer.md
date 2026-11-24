# Work order 14: test-engineer, role expectations in the adversarial suite

Read common-rules.md, prep-interfaces.md section 2, work-order-09-report.md. Time-box 30 minutes; you hold the sbt slot; narrow tasks only, no process tools; tests/** only.

ServiceAuthAdversarialSuite.scala (about 127-143) asserts that the query role answers jobs routes like unknown routes. Phase 15 (P15-R1 P0-b, section 2) makes query serve query and jobs, and evidence serve evidence and explain. Update the expectation to the new contract WITHOUT weakening it: for each deployed role (query, graph, evidence) every route it does not serve must still answer exactly like an unknown route, unauthenticated callers must still learn nothing about which routes exist, and the jobs routes must be authenticated. Keep every other assertion. Run that suite and any other tests/** suite that compiles against services or rag (narrow). Report exact counts; a failing product behavior stays failing and is routed to its owner.
