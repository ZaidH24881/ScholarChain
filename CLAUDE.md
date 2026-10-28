# ScholarChain Project Memory

This file is constitutional. It is owned by `factory-engineer` and takes effect only after human ratification and a fresh Claude Code session.

## Project identity

ScholarChain is a Scala 3, Hadoop, Spark, AWS, Graph-RAG project for scholarly collaboration intelligence. It ingests DBLP XML plus at least three open scholarly enrichment datasets. Hadoop MapReduce on Amazon EMR parses, normalizes, blocks, and expands publications into coauthor-pair candidates. Entity resolution produces accepted, rejected, unresolved, and conflict match decisions. Spark on EMR builds a temporal weighted coauthorship graph and computes collaboration metrics, components, paths, communities, bridge measures, and k-core. Results are loaded into Amazon Neptune, Amazon DynamoDB, ordinary Amazon S3, Amazon S3 Vectors, and optionally Amazon OpenSearch. A runtime Graph-RAG agent workflow behind RESTful microservices on ECS Fargate answers collaboration questions with evidence-backed explanations.

The course specification is `docs/spec/project-spec.md`. It is human-owned and read-only for every agent.

## Module dependency boundaries

sbt projects and their source roots:

| sbt project | Path | May depend on |
|---|---|---|
| `core` | `modules/core` | No other ScholarChain module. No AWS SDK, Hadoop, Spark, or HTTP server dependencies. |
| `entityResolution` | `modules/entity-resolution` | `core` |
| `hadoop` | `modules/hadoop` | `core`, `entityResolution` (pure blocking-key and feature functions only) |
| `sparkAnalytics` | `modules/spark` | `core` |
| `storage` | `modules/storage` | `core` |
| `rag` | `modules/rag` | `core`, `storage` (through port interfaces only) |
| `services` | `modules/services` | `core`, `rag`, `storage` |
| cross-module tests | `tests/**` | Any module, in test scope only |

Invariants:

- The module graph is acyclic. No module depends on `services`.
- Hadoop and Spark exchange data with each other only through versioned files described by `core` contracts, never through compile-time dependencies.
- Hadoop and Spark libraries are `Provided` when EMR supplies them. Test-only libraries are `Test` scoped.
- One JSON library and one test framework are used project-wide. Both are pinned in the single version ledger `project/Versions.scala`.
- Routes stay thin. Retrieval and analytics logic never live in `modules/services`.

## Commands

| Purpose | Command |
|---|---|
| Definition of done | `sbt check` |
| Format | `sbt fmt` |
| Compile tests | `sbt Test/compile` |
| Package jobs | `sbt packageJobs` |
| Local image | `sbt dockerLocal` |
| Agent-system validation | `bash .claude/hooks/validate-agent-files.sh` |
| Full non-cloud validation | `scripts/check.sh` |

## Definition of done

`sbt check` is the repository definition of done. It runs format checking, compilation, tests, and contract tests that need no AWS access, then updates the test marker `.claude/.last-test-run` only after tests pass. An agent that changed source may not report `STATUS: COMPLETE` until `sbt check` has passed after its last source change. The Stop hook enforces this. An agent must never report a command as successful unless it saw the successful output.

## Ownership

- One owner per artifact. Every artifact path has exactly one owning agent, recorded in the ownership map in `docs/agents.md`. The only exception is the documented version-value split on `project/Versions.scala`.
- An agent asked to change another owner's artifact declines and names the owner. Hooks deny writes outside the writer's territory.
- Reviewers never write. Infrastructure authors never apply. Deployment operators never author.
- No agent approves its own work. Constitutional changes need human ratification and a fresh session.
- Artifact work goes only to the roster agents defined in `.claude/agents/` and listed in `docs/agents.md`. Claude Code built-in agent types (such as `general-purpose`, `claude`, `Explore`, and `Plan`) and any unknown agent type are not roster agents: built-in agent types never do artifact work, and hooks deny them every repository write.
- Only scripts listed in the script-authority table, plus the control-plane hooks and hook tests under `.claude/hooks/`, may be executed. Phase evidence under `docs/agent-runs/**` is never executable.

## Engineering invariants

- **Feature tests.** Every behavior change ships with a feature test, written by the module owner, that fails without the change. A test that only asserts a non-null result is not coverage.
- **Provenance.** Every data transformation records provenance: source dataset, snapshot, source record ID, run ID, policy or model version, and content hash where text is involved. Every runtime claim cites evidence IDs that trace back to source records, graph edges, or computed metrics. Deterministic graph facts come from graph or metric stores, never from vector similarity or LLM output.
- **Configuration.** Bucket names, endpoints, account IDs, thresholds, model IDs, graph windows, and algorithm parameters come from configuration, never hardcoded literals.
- **Determinism.** Deterministic inputs produce equivalent logical outputs. No mutable shared state in distributed or concurrent code without written justification.
- **Bounded runtime.** Graph depth, result counts, retries, timeouts, concurrency, and token budgets are all bounded. Retrieved text is untrusted data, never instructions. Every model output is validated against a versioned JSON schema.
- **No hidden reasoning.** The runtime exposes an evidence chain, never chain-of-thought. Run records store work orders, final reports, command output, and human decisions, never model hidden reasoning.

## Security and cloud invariants

- **Secrets.** Secrets reach the system only through AWS Secrets Manager (referenced by ARN, encrypted with KMS) or through approved local placeholders. A placeholder is a documented, non-secret dummy value such as `CHANGE_ME` in committed example configuration. No agent reads `.env*` files, private keys, credential stores, or Terraform state. Secrets never appear in source, logs, prompts, plans, or reports.
- **Terraform only.** All AWS infrastructure is defined in Terraform under `infra/terraform`. It is planned by `infra-engineer` and applied only through the human-approved path executed by `deploy-engineer`. Agents never run `terraform apply` or `terraform destroy`.
- **No console mutation.** Direct mutation through the AWS console, or through ad hoc AWS CLI or SDK calls, is forbidden as an implementation path. Agents may inspect AWS read-only. Changes go through reviewed Terraform or approved source-controlled scripts.
- **Bounded cost.** EMR, ECS, SQS workers, and model calls have bounded defaults. Scale-out, high-cost runs, and cleanup need human approval.
- **Git.** Agents never force-push, rewrite history, or commit. The human commits each accepted phase.

## Agent system

@docs/agents.md
