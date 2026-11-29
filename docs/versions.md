# ScholarChain version record

Owner: `documentation-engineer` (Phase 17, work order 01, 2026-11-26 UTC). Written because
[`reproduce.md`](reproduce.md), section 2, records the build tools but not the Claude Code client,
the model configuration, or the AWS CLI version, which
[`docs/spec/submission-requirements.md`](spec/submission-requirements.md) names. Values marked
**CONFIRM** must be confirmed by the human.

## Agent workflow

| Item | Value | Source |
|---|---|---|
| Claude Code client | 2.1.332 at the time of writing (`claude --version`, run by this work order on 2026-11-26) | observed; **CONFIRM** for the submission |
| Claude Code versions recorded during the project | 2.1.312 (agent-type field verified, [`agents.md`](agents.md) limitation 7); 2.1.325 and 2.1.326 (Phase 5, [`work-order-48-report.md`](agent-runs/phase-05/work-order-48-report.md)) | phase records |
| Model configuration of the sessions | **NOT RECORDED** in the files read. This work order ran on `claude-opus-5-5`; which models earlier phases used is not recorded | **CONFIRM** |
| Runtime LLM (answer workflow) | `claude-haiku-5-5`, config `rag-config-1` | [`smoke-explain-03.json`](agent-runs/phase-15/smoke-explain-03.json), `modelVersions` |
| Embedding model | Voyage `voyage-4-lite`, version `ems1-8904872500bf63ee` | [`dev.tfvars`](../infra/terraform/environments/dev.tfvars), line 72 |
| MCP servers | `github` v2.0.2, `terraform` 1.3.0 (Docker images pinned by digest), `aws-docs` 1.2.3 (`uvx`) | [`.mcp.json`](../.mcp.json); [`agents.md`](agents.md), MCP section |

## Build and runtime (pinned)

| Item | Value | Source |
|---|---|---|
| Scala | 3.3.7 | [`project/Versions.scala`](../project/Versions.scala) |
| Scala standard library ceiling (Spark) | 2.13.16 | same |
| sbt | 1.13.1 | same; [`project/build.properties`](../project/build.properties) |
| scalafmt | 3.11.5 | same |
| Java release | 17 | same |
| Spark | 4.0.2 | same |
| Hadoop | 3.4.2 | same |
| EMR release | `emr-spark-8.0.0` | same; `dev.tfvars` |
| AWS SDK for Java | 2.57.8 | same |
| Anthropic Java SDK | 3.4.0 | same |
| upickle (JSON) | 4.4.3 | same |
| munit (tests) | 1.3.3 | same |
| Cask / Undertow | 0.11.3 / 2.3.27.Final | same |
| Terraform | 1.17.2 | `infra/terraform/versions.tf` ([`reproduce.md`](reproduce.md), section 2) |
| hashicorp/aws provider | 6.70.0 | same |

## Local tools (not pinned)

| Tool | Recorded | Observed by this work order, 2026-11-26 |
|---|---|---|
| JDK | 17.0.21+9 Temurin ([`reproduce.md`](reproduce.md), section 2) | `openjdk version "17.0.21" 2026-10-20` |
| Terraform | 1.17.2 | `Terraform v1.17.2` |
| AWS CLI | not recorded before | `aws-cli/2.41.1` (`aws --version`, no AWS call); **CONFIRM** |
| Docker | 29.4.0 (Phase 13 package manifest) | `Docker version 29.4.0` (`docker --version` only; no daemon call) |
| uv | not recorded before | `uv 0.13.9` |
| python3 | 3.13.1 | not rerun |
| shellcheck, jq, git, bash | 0.11.0, 1.7.1, 2.50.1, 3.2.57 | not rerun |
| gh (GitHub CLI) | not recorded | not found on the agent shell's path; needed for A7 |
