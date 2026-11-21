Rulings:

1. Add elasticmapreduce:PutAutoTerminationPolicy to the Step Functions role now, scoped as tightly as EMR supports: this account and region's clusters, with the project tag condition if EMR honours it on that action; document which condition applies. Then re-run fmt/validate and the checks, and give me the plan-02 command. I am holding plan-02 until then.

2. B08-5: confirmed. A paid smoke query invoked by an agent must FAIL loudly, not skip.

3. run-experiment.sh and archive-evidence.sh follow the clarified R7 principle: human-only (CLAUDECODE refusal) if the script calls a paid API or writes to or changes AWS; agent-runnable if it only reads and writes local files. State which applies to each, with the reason.

4. Yes, add settings.json deny entries for deploy.sh, rollback.sh, run-bounded-pipeline.sh and cleanup.sh as a second safeguard, with hook tests updated to prove they are blocked. Constitutional; I ratify at the gate.

5. Yes, narrow the deploy-engineer AWS wording in docs/agents.md and CLAUDE.md to read-only (describe/list/get/logs, when a work order authorizes it). AWS-mutating scripts are executed by the human. Constitutional; I ratify at the gate.

6. storage-contract.md wording mismatches (by-target, "project KMS key"): carry forward to Phase 14, owner storage. Note that "project KMS key" contradicts P12-R4a (no customer-managed keys) and must be corrected to the AWS-managed encryption actually used.
