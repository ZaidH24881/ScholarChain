# Work order 13: deploy-engineer, Phase 15 command sheet

Read common-rules.md, plan.md, prep-interfaces.md, human-rulings.md, WO 02-05, 10, 12, 16-20 reports, docs/reproduce.md section 15, docs/agent-runs/phase-14/stage-b-commands.md (style), and the headers of the scripts (Read). Time-box 45 minutes. Run no script. Return the sheet as text (the orchestrator saves it).

Unwrapped copy-paste blocks, each self-contained (no reliance on earlier shell variables; where a value is only known later, a command that derives it from the file or git in the same line). Approval records: one variable-free command per record, in the form used in Phase 14. In order, with expected output and stop conditions:
1. Billing figure into phase-15/cost-ledger.md; H0 standing-instructions (skip if done).
2. Start Neptune and wait for `available` (before plan, deploy and smoke).
3. Prep commit (one; list the paths to review; mode of load-stores.sh 100755); clean tree.
4. Values to pin (data index only), then the releasable package with the four data flags; sbt and docker alone; `sbt packageJobs` for the EMR jars at the same commit.
5. Local container checks: usage exit 2; graph role without model keys /readyz 200; normal role as Phase 14.
6. plan.sh (NN 01 of phase 15; expect add 25 change 3 destroy 1, stateful 0); plan approval record; release-tree check (the agent runs it later); dry run; deploy; readiness of three services; smoke (`--graph-node sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c`, researcher Mengying Zhao, key path ~/scholarchain-secrets/smoke-api-key read into the environment without printing).
7. load-stores: dry run, upload-only, load-only, verify-only; LoadedRunAwsLiveSuite command with env values derived from Terraform outputs; stop conditions; how to rerun after FAILED (no repair).
8. EMR A: dry runs, approval records, Hadoop run, download to a directory NOT under ~/scholarchain-runs/phase-15, ER step, Spark run; fallback (one emr-7.x attempt) with its own label and record; commit each record before the next.
9. Experiments D and F (approval flip with evidence ids from the smoke answer; the commit between runs; profile scholarchain-process; F stop-task in a second terminal), E command, derive.py, collect-evidence.
10. Neptune stop; what to send back at each step.
Mark P15-R6 human-only steps and where the human must wait for an agent. Flag anything the scripts contradict.
