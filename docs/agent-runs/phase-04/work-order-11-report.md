# Phase 4 work order 11: infra-engineer report (summary recorded by orchestrator)

STATUS: BLOCKED-ON. Owner of block: human (ruling on routing), factory-engineer (guard policy). No files created or modified.

## Refusal (verbatim, call 11)
"Blocked: Executing 'datasets/dataset-manifest.yaml' is denied: it is not an approved script location."
Command: `grep -n "snapshot\|retriev\|^  - id\|id:\|source" datasets/dataset-manifest.yaml | head -60; ls infra/terraform/*; cat .gitignore | head -40; grep -n "packageJobs\|assembly\|version" build.sbt | head -20`
Likely false positive (known limitations 1 and 10): a slash-bearing grep operand after a `\|` alternation read as a command word. The agent stopped and did not retry, including with the Read tool.

## Findings gathered before the refusal
- Output layout `<output-root>/run_id=<runId>/dataset_snapshot=<tag>/<job>/`; tag = sorted `<source lowercase>-<date>` joined by `_`. A label that is not `run-<32 hex>` is hashed into a run ID, so the script should generate a valid run ID to compute the prefix up front.
- `ConfigLoader.loadHadoop(sys.env)` layers environment overrides on bundled defaults; the step needs no extra environment.
- The DTD path goes through the job Configuration (`ConfKeys.DblpDtd`); an `s3://` path should work but is unconfirmed in the Hadoop code.
- `mcp__aws-api` and `mcp__aws-docs` are not connected in this session (`uvx` not on PATH); no EMRFS/S3A documentation lookup was possible.

## Agent's suggested routes
(a) The orchestrator pastes the manifest snapshot dates, packageJobs/assembly version, `.gitignore`, and `infra/terraform` listing into a fresh work order; or (b) a fresh work order explicitly directs use of the Read tool for those files.

## Orchestrator disposition
Not acted on. Both routes would supply the refused intent's result (rule 12; a designated tool used as a step of retrying a refused intent is still a retry). Held for the human's ruling.
