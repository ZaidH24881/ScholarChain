# Work order 05 report: infra-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (written; bash -n and shellcheck -x clean on 3 files; the self-test has NEVER run). Not accepted.

Created: scripts/lib/experiment-http-load.sh, scripts/lib/experiment-selftest.sh. Modified: scripts/run-experiment.sh (runner v2). Until the two patches below are in, http-load manifests are refused (exit 4) and check.sh fails on them.

## PATCH 1: scripts/lib/common.sh, SC_JQ_MANIFEST
a. After the `... as $limits` line: `| (if type == "object" then .kind == "http-load" else false end) as $hl`
b. kind line: `( if has("kind") then need(.kind | oneof(["pipeline","query-load","http-load","retrieval-modes","embedding-backlog","failure-recovery"]); "kind must be one of pipeline query-load http-load retrieval-modes embedding-backlog failure-recovery") else empty end ),`
c. integer limits line: `( [["max_duration_minutes",1,240],["max_emr_instances",0,4],["max_ecs_tasks",0,(if $hl then 8 else 2 end)],["max_concurrency",1,100],["max_requests",0,(if $hl then 300000 else 20000 end)],["max_llm_calls",0,(if $hl then 20 else 5000 end)]][] as [$k, $lo, $hi]`
d. parameters select: `( to_entries[] | select(((.value | scalar) or (.value | type == "array" and all(.[]; scalar)) or ($hl and (.key == "phases" or .key == "actions") and (.value | type == "array"))) | not) | "parameters.\(.key) must be a string, number, boolean, or an array of those" )`

## PATCH 2: scripts/check.sh
Usage line `scripts/check.sh --experiment-selftest`; variable `EXPERIMENT_SELFTEST=false`; argument `--experiment-selftest) EXPERIMENT_SELFTEST=true; shift ;;`; block:
```
if [[ "$EXPERIMENT_SELFTEST" == true ]]; then
  sc_step experiment-selftest
  # shellcheck source-path=SCRIPTDIR source=lib/experiment-http-load.sh
  source "$SCRIPT_DIR/lib/experiment-http-load.sh"
  # shellcheck source-path=SCRIPTDIR source=lib/experiment-selftest.sh
  source "$SCRIPT_DIR/lib/experiment-selftest.sh"
  if ! sc_selftest_experiment; then
    sc_fail "experiment self-test failed (EVIDENCE lines above)"
  fi
  sc_step_done
  exit 0
fi
```
Gate after 7e: `sc_step experiment-http-load` then `gate /bin/bash "$SCRIPT_DIR/check.sh" --experiment-selftest`.

## Human commands (SC_EXPERIMENT_API_KEY exported; real terminal; profile mode)
`SC_AWS_PROFILE=scholarchain-process scripts/run-experiment.sh --env dev --manifest experiments/manifests/<d-query-load|f-failure-recovery>.json --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --terraform-outputs target/deploy/dev-terraform-outputs.json <--dry-run|--execute>`

## Raw files: experiments/<id>/raw/<run-id>/
manifest.json, requests.jsonl, phases.json, loadgen.log, ecs-services.jsonl, actions.jsonl, scaling-activities.json, ecs-service-events.json, metrics/*.json, run-record.json (last, with sha256 of each).

## Risks
Runner argument parsing and the Enter prompt are untested. Raw directories are untracked, so the human commits between runs (clean-tree rule). Request cap could have skipped the cooldown (sent to WO 10). `completed` is strict: any non-200 gives `partial`. Poll resolution 1 s.

Refusals 13 and 14 (refusals.md). Compound and `cat` reads disclosed. AWS reads only.
