# ScholarChain threat model

Author: Zaid Haidry, zhaid3@uic.edu, CS441, UIC. Phase 17, work order 02. Scope: the dev environment in the project account (see the deployment records), us-east-2, at deploy 03 (commit 8ba39db), and the agentic factory that built it. Controls are named with their paths; evidence is a committed record or a test file. Where I could not confirm a specific test name, the entry says so.

Context: [architecture.md](architecture.md), [data-lineage.md](data-lineage.md), [agents.md](agents.md) (constitution, owned by `factory-engineer`), [CLAUDE.md](../CLAUDE.md).

## 1. Assets and trust boundaries

| Asset | Where | Why it matters |
|---|---|---|
| Graph and metric facts of run-038f46c4fec96549c8eff2ff2e90d2d7 | Neptune, DynamoDB, the image-baked copy | Every answer's deterministic facts come from here |
| Embeddings and source pointers | S3 Vectors (6,039 vectors) | Semantic context of answers |
| Evidence and explain records | DynamoDB `query-records`, 3600 s TTL | Users check answers against them |
| API key, Anthropic and Voyage keys | Secrets Manager (3 secret containers) | Spend and access |
| AWS credentials (AccountFullAccessRole, profile `scholarchain`) | Human's machine only | Full account control |
| Repository, constitution, raw results, release records | Git | Integrity of the record that is graded |
| Budget | Account spend limit 24 USD, project target 20 USD | Course limit of 25 USD including APIs |

Trust boundaries: (1) the Internet client to API Gateway; (2) retrieved text and model output to the verifier; (3) the AI agents to the repository and shell; (4) the human's credentials to AWS. Retrieved text is untrusted data, never instructions ([CLAUDE.md](../CLAUDE.md), Bounded runtime).

## 2. Threats, controls, evidence, residual risk

### 2.1 Prompt injection

- **Threat.** Text in a question or in retrieved records (titles, profiles) tells the model to ignore its rules, invent facts, or cite evidence that does not exist.
- **Controls.**
  - Every model output is validated against a versioned JSON schema (`scholarchain/answer-synthesis-output-v2`, `scholarchain/query-plan-output-v1`; schemas under [prompts/schemas/](../prompts/schemas/)); a malformed output abstains with MALFORMED_MODEL_OUTPUT after `max-output-attempts = 2` ([scholarchain-rag.conf](../modules/rag/src/main/resources/scholarchain-rag.conf) line 216).
  - Deterministic claim verification against the evidence bundle (rules R3, R4, R5b, R8, R9, R10 recorded in the answers); unsupported claims are removed and labelled, not shown.
  - Semantic context cannot carry graph facts: rule R5b removed smoke 03's claim c8 ("a semantic description states a graph or relational fact") ([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), section 6).
  - Graph facts come only from graph or metric stores through fixed templates (`researchers-by-name`, `researcher-metrics`, `coauthors-in-window` in [smoke-explain-03.json](agent-runs/phase-15/smoke-explain-03.json)).
- **Evidence.** Benchmark threshold "injection resistance" 1 (pass) in both answer runs, and "injection marker in the answer" 0 of 2 ([evaluation](../experiments/results/evaluation.md), section 4). Adversarial and module test files that cover injection: [RagRetrievalAdversarialSuite.scala](../tests/adversarial/src/test/scala/scholarchain/tests/adversarial/RagRetrievalAdversarialSuite.scala), [SemanticContextSuite.scala](../modules/rag/src/test/scala/scholarchain/rag/SemanticContextSuite.scala), [RuntimeWorkflowSuite.scala](../modules/rag/src/test/scala/scholarchain/rag/RuntimeWorkflowSuite.scala) (file names found by a text search for "injection"; individual test names not listed here, see section 4). The suites ran in the clean-clone check: 1,990 passed, 0 failed, 1 skipped ([evaluation](../experiments/results/evaluation.md), section 7).
- **Residual risk.** One user-injection question per run (n = 1, [evaluation](../experiments/results/evaluation.md), section 4, Missing data); the verifier's text rules are lenient (rule 4 accepts a number equal to any cited value, finding F2), so a manipulated answer that restates cited numbers could pass. Server-side injection cases beyond that question were not measured.

### 2.2 Data poisoning

- **Threat.** A wrong or hostile source record, or a wrong merge, enters the graph and is then served as fact.
- **Controls.**
  - Pinned snapshots and checksums for DBLP and ORCID; recorded retrieval dates for the live OpenAlex and Crossref APIs ([dataset manifest](../datasets/dataset-manifest.yaml)); human-run manifest validation (dataset validation is a human gate, [agents.md](agents.md), script authority).
  - Hadoop counters and reject outputs (MISSING_KEY, OVERSIZE_BLOCKS, OVERSIZE_TEAMS, SCHEMA_FAILURES 0 in every job of the EMR run, [summary](../experiments/results/summary.md)).
  - Entity resolution keeps UNRESOLVED and CONFLICT instead of forcing merges.
  - Load gate: only COMPLETE runs are served ([storage contract](../modules/storage/docs/storage-contract.md), section 1); the image's data index is verified at startup, and `/readyz` stays 503 on a mismatch ([reproduce.md](reproduce.md), section 11.1).
  - The load approval record pins `run_id`, `load_manifest_sha256` and `data_index_sha256`, and `scripts/deploy.sh` refuses an image whose labels differ ([agents.md](agents.md), "Load and pipeline approval records").
- **Evidence.** ER test split: precision 1.0000 of 29 accepted pairs (Wilson 0.8830 to 1.0000), no false positive recorded ([evaluation](../experiments/results/evaluation.md), section 1). Graph integrity 0 of the denominator in every check; 40 of 40 audited edges pass ([evaluation](../experiments/results/evaluation.md), section 2). Image data index equal to the approval ([p16-graph-identity.csv](../experiments/results/p16-graph-identity.csv)).
- **Residual risk.** One annotator; labels partly depend on DBLP disambiguation; OpenAlex and Crossref are live APIs without a pinned snapshot; 198 integrity violations recorded by the run were not rechecked; works matching is not evaluated.

### 2.3 Credential exposure

- **Threat.** An API key or AWS credential appears in source, logs, prompts, reports or evidence, or is read by an agent.
- **Controls.**
  - Secrets only in Secrets Manager, referenced by ARN; placeholders such as `CHANGE_ME` in committed config ([CLAUDE.md](../CLAUDE.md), Secrets).
  - `guard-paths.sh` and `guard-dangerous.sh` deny reads of `.env*`, keys, credential stores, Terraform state and plan files for every agent ([agents.md](agents.md), hooks table and naming constraint).
  - `scripts/collect-evidence.sh` screens secrets and excludes `.env*`, state and plan binaries ([agents.md](agents.md), script authority).
  - Agents held no AWS credentials; the human ran every AWS-mutating or paid step ([Phase 15 gate](agent-runs/phase-15/human-gate.md), Execution model).
- **Evidence.** Before evidence collection in Phase 14 the human moved `smoke-api-key` out of the repository; the token appears in 0 working-tree files and 0 lines of git history, human-verified ([Phase 14 close](agent-runs/phase-14/phase-close-report.md), Evidence collection). Deploy records print `credential_mode` `profile:scholarchain-process` and no values ([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), section 1).
- **Residual risk.** Secrets are encrypted with the AWS-managed key `aws/secretsmanager`, not a customer-managed KMS key ([storage contract](../modules/storage/docs/storage-contract.md), section 5; Phase 12 ruling P12-R4a). The guard's secret rules are text heuristics (known limitations 3, 4, 19).

### 2.4 Over-permission

- **Threat.** A service, loader or agent can do more than its task needs.
- **Controls.**
  - Eight IAM roles with single-service trust and `aws:SourceAccount` and `aws:SourceArn` conditions; no `iam:*`, `s3:*`, `dynamodb:*` or data deletes except the S3A committer delete on EMR output prefixes ([IAM review](agent-runs/phase-12/iam-review.md)).
  - Agents: one owner per path, enforced by `guard-paths.sh`; reviewers have no write tools; built-in agent types have no repository write authority ([agents.md](agents.md), control rules 1 to 3).
  - "Read-only" AWS access for agents is **procedural, not an IAM restriction**: the credentials are AccountFullAccessRole ([agents.md](agents.md), "AWS access"). In practice no agent held credentials in Phases 14 to 16.
- **Evidence.** Each deploy 03 plan summary shows no IAM change and 0 stateful deletes ([summary](../experiments/results/summary.md), Deployments). In the Phase 16 recount, no refusal row shows a prevented cross-owner write (0 true rows of ledger class ownership) ([evaluation](../experiments/results/evaluation.md), section 6); this is not evidence that the guard is unnecessary.
- **Residual risk.** Graph and evidence share the query task role and security group, so the readers keep the query role's write actions (accepted deviation); trivy AWS-0104 on that security group; Neptune and EMR egress to the S3 prefix list ([summary](../experiments/results/summary.md), Accepted deviations).

### 2.5 Denial of service and runaway cost

- **Threat.** Request floods, slow model calls or loops exhaust tasks, budget or the account limit.
- **Controls.**
  - API Gateway throttling: readers burst 300 and rate 300 per second ([dev.tfvars](../infra/terraform/environments/dev.tfvars) lines 64-65); integration timeout 29,000 ms ([runtime main.tf](../infra/terraform/modules/runtime/main.tf) line 607).
  - Bounded runtime: synchronous deadline 15,000 ms, downstream timeout 5,000 ms, 2 workflow retries, 8 concurrent LLM calls ([scholarchain-reference.conf](../modules/core/src/main/resources/scholarchain-reference.conf) lines 287-290); max path depth 6 and context token budget 12,000 (lines 272-273); per-run LLM limits of 80 calls and 0.50 USD and a per-process cap of 2.00 USD ([scholarchain-rag.conf](../modules/rag/src/main/resources/scholarchain-rag.conf) lines 222-231).
  - Reader autoscaling 1 to 3 tasks on CPU 50%; query service fixed at 1 task.
  - EMR runs capped (2.00 USD per run, 3000 s maximum runtime, 2340 s step timeout, [summary](../experiments/results/summary.md), experiment A); scale-out and high-cost runs need human approval.
- **Evidence.** Experiment D at 50 clients: 0 errors in 104,296 requests, no 429, scaled 1 to 2 to 3 and back to 1 ([summary](../experiments/results/summary.md), experiment D). Experiment F: one stopped graph task caused a 183.5 s client-visible outage because the minimum is 1 task; it is recovery, not failover.
- **Residual risk.** The query path is a single task with in-memory jobs; a query that passes 15 s returns 504 (smoke 03, D's one 504); a slow DynamoDB call can leave a query task unready for life (carry-forward P15-9-2). D at 100 clients was not run.

### 2.6 Destructive commands

- **Threat.** An agent deletes data, rewrites history, applies or destroys Terraform, or mutates AWS ad hoc.
- **Controls.** `guard-dangerous.sh` blocks destructive Terraform, Git, filesystem, database and AWS commands and enforces script authority; the AWS-mutating scripts have executor `none` (human only, outside Claude Code) and are also denied in `.claude/settings.json`; `scripts/cleanup.sh` needs the human's inventory review ([agents.md](agents.md), hooks table and script authority).
- **Evidence.** Phase 16 recount of 207 counted refusal rows: 5 true violations prevented (3 from one source row), 82 guard false positives (81 to 84 by reading), 10 guard malfunctions, 110 undetermined ([evaluation](../experiments/results/evaluation.md), section 6). The probes run by `bash .claude/hooks/validate-agent-files.sh`, and the hook tests in `.claude/hooks/tests/hooktest.sh`, are the deterministic checks ([agents.md](agents.md), hooks table).
- **Residual risk.**
  - **Guard false positives.** Text matching refuses commands that only mention a dangerous form (known limitation 1); they cost work and were 82 of 207 counted rows.
  - **Guard crash carry-forward.** `guard-dangerous.sh` crashes with `line 1176: ARGS[@]: unbound variable` on some `rg` commands with an alternation pattern, and fails closed (exit treated as deny) ([Phase 16 refusals](agent-runs/phase-16/refusals.md), row 19; Phase 16 gate, Judgements). This work order hit the same crash (section 4). Failing closed is safe, but a crash looks like a policy deny in most probes (known limitation 17).
  - The shell guard is heuristic: programs started by other tools, wrappers and inline interpreters are not all seen (known limitations 3, 10, 17); the file-tool fence and code review remain the main controls.

### 2.7 Provenance tampering

- **Threat.** A record, raw result, evidence file or release record is changed after the fact so that a claim no longer traces to its source, or a result is improved.
- **Controls.**
  - `Provenance` with `contentHash` on records, evidence and claims ([Records.scala](../modules/core/src/main/scala/scholarchain/core/Records.scala)); `query-records` items are put once with a `recordHash` and conditional writes, never overwritten ([storage contract](../modules/storage/docs/storage-contract.md), section 3.3).
  - `experiments/*/raw/**` is append-only for agents; raw results are frozen by a tagged commit before conclusions (tag `phase-16-raw` at 04c0341) and by the freeze manifest sha256 a75ddf5a... ([evaluation](../experiments/results/evaluation.md), Methods appendix).
  - Evidence directories carry `SHA256SUMS`; JSON release records are script-written (`generated`); approval records are human-owned; plans are checksummed and bound to a clean source commit by the release tree rule ([agents.md](agents.md)).
- **Evidence.** Deploys 01 to 03: plan sha256 in each deployment record equals the approval record's ([evaluation](../experiments/results/evaluation.md), section 7, item 3). Phase 15 evidence directory: 330 files, SHA256SUMS sha256 cf5a62946ef53ac8a1157b7cfdd96f5e0b4bea1992663361534e7c56b3bd86c6 ([Phase 15 gate](agent-runs/phase-15/human-gate.md)).
- **Residual risk.** Shell-only edits are not recorded by the stop hook (known limitation 2); the agent that counted the factory ledger also wrote it ([evaluation](../experiments/results/evaluation.md), section 6); Git history is controlled by the human, and no signing of commits is recorded (NOT RECORDED).

## 3. Known limitations of the control plane

The 19 known limitations are defined in [agents.md](agents.md), "Known limitations"; they are cited here, not copied. Mapping to the threats above:

| Limitation | Subject (short) | Threats affected |
|---|---|---|
| 1 | Text matching causes deliberate false positives | 2.6 |
| 2 | Shell-only edits not recorded by the stop hook | 2.7 |
| 3 | Shell ownership checks are heuristic | 2.4, 2.6, 2.7 |
| 4 | `secrets/` directories treated as secret | 2.3 |
| 5 | Main session writes only `docs/agent-runs/**` | 2.4 |
| 6 | Test currency relies on timestamps | 2.7 |
| 7 | Fences depend on `agent_type` | 2.4 |
| 8 | Hooks load live | 2.4, 2.6 |
| 9 | Reviewer verification is read-only | 2.7 |
| 10 | Executable-location checks are heuristic | 2.6 |
| 11 | Unicode normalization covers a fixed list | 2.6 |
| 12 | A broken roster blocks every subagent write | 2.6 (liveness) |
| 13 | Main-session Stop check refuses once per stop | 2.7 |
| 14 | A quoted status waives the main-session Stop check | 2.7 |
| 15 | Agents with `Bash` do not get `Grep` and `Glob` | 2.6 |
| 16 | One-sbt-at-a-time check is heuristic | 2.5 (local) |
| 17 | Open carry-overs: lock race, crash equals deny, no Stop crash trap, wrapper gaps | 2.6 |
| 18 | `CLAUDECODE` tampering rule is text matching | 2.6 |
| 19 | Terraform state reach check is heuristic | 2.3 |

## 4. Refusals met while writing this document

Two guard refusals ended two lines of work (control rule 12); neither was retried.

1. A `rg` over named test directories with an alternation pattern, to list test names for the evidence column: `guard-dangerous.sh: line 1176: ARGS[@]: unbound variable` then "ScholarChain policy BLOCKED this action: guard-dangerous.sh stopped with an internal error (exit 1), so it fails closed." This is the guard-crash carry-forward. Test names are therefore not listed; only test file names from an earlier allowed search are.
2. A `rg -o` for route path strings in two service files: "Blocked: Executing '/' is denied: it is outside the approved script locations." (a false positive of the executable-location check). Routes are documented in [api.md](api.md) by work order 01.
