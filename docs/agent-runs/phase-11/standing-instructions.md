Standing instructions for Phase 11 (copied from docs/agent-runs/phase-10/standing-instructions.md by the orchestrator, 2026-11-19, with the Phase 11 rulings added below).

## Carried from Phase 10 (human, 2026-11-18, verbatim)

Same process rules as Phases 6–9 (read-only tools for reading, narrow sbt for agents, the orchestrator runs the full check, one sbt at a time, no process tools, stop on refusal without retry). This Mac has 8 GB RAM: no parallel JVMs. Full check limit 480 s.
First items, the carry-overs: the 41 missing core config keys (domain-engineer, Phase 7) and a services main class (Phase 2).
HTTP library: one small, pinned library published for Scala 3 that works with uPickle (Cask suggested; the JDK HttpServer is acceptable), added through build-engineer. No Akka, Pekko, or other heavy frameworks.
One container image; each service (query, jobs, evidence, graph, explain/audit) is selectable by entry point or configuration, so each can run as its own ECS service and scale independently in Phase 14. Health and readiness on every service.
Authentication: an API key in a request header, read from Secrets Manager in AWS and an environment variable locally; compared in constant time; never logged or echoed. /healthz and /readyz are unauthenticated and expose no secrets or configuration.
Tests: fakes and a deterministic stub LLM only; no paid calls. The end-to-end test reaches an evidence-backed answer through the real routes using bounded fixtures.
Scope: one code-review round; afterwards only true majors get a repair. Do not commit.

Phase 11 note (orchestrator): the Phase 10-specific scope lines above (carry-over first items, HTTP library, image, authentication design, one review round) are historical. For Phase 11 the process rules (first line), the 8 GB / no parallel JVMs / 480 s limit, fakes-only testing, and "Do not commit" stay in force; the review and repair scope is set by the Phase 11 prompt (repair loop until APPROVE or escalation, at most 3 rounds per finding).

## Still in force (prompt, verbatim)

All constitutional files, control rules (including 11 and 12), hooks, the one-sbt-at-a-time rule, and the banned-character re-issue rule remain in force.

Banned-character re-issue rule (Phase 5 rulings-13 item 2, Phase 6 standing instructions): when the guard refuses a command only because a read-only search pattern contained a banned character (for example `>`, `(`, `$`), the orchestrator re-issues the work to a fresh agent with the ban restated, without asking the human, and records the case. Any other refusal stops for a human ruling.

## Phase 11 human rulings (2026-11-19, verbatim)

R1. No live AWS in Phase 11. No infrastructure exists until Phase 12, and the budget cap is $25. "Bounded AWS integration tests under the approved profile" are DEFERRED to Phases 14-15. No agent may run aws CLI commands, Terraform, or any live AWS SDK call in this phase, and no agent may read ~/.aws. Neptune timeout, DynamoDB conditional-write conflict, and S3 Vectors throttling/transient failure must be tested with fakes or stubs at the existing client seams. Record each deferred live test (e.g. storageAwsLive, PutVectors overwrite confirmation, EMR smoke runs) in the phase report as "deferred, profile scholarchain, Phase 14/15".

R2. No live paid APIs. No calls to Voyage or Anthropic. Prompt injection, malformed JSON, fabricated identifiers, and unsupported-claim tests use fake embedding and LLM clients. Phase 11 external spend must be $0.00; record that in docs/agent-runs/phase-11/cost-ledger.md.

R3. AWS account facts are now constitutional input: read docs/spec/aws-account-setup.md. The home region is us-east-2, and services outside it are denied. The code-reviewer must flag (under item 2 or 12) every hard-coded or default region of us-east-1, or any other region, in configuration, code, tests, or docs, with the owning agent. The approved profile name is scholarchain (aws login, temporary credentials). No IAM users or long-term access keys may be assumed anywhere.

R4. Web-server dependency vulnerability review (Phase 10 carry-over). Have the dependency-updater agent perform a read-only review of the Cask runtime dependency chain (Undertow, xnio, Java-WebSocket, and any other transitive web-server artifacts): exact resolved versions from the build, known advisories or CVEs, whether ScholarChain's usage is exposed, and the recommended version or mitigation. It reports; it does not change build files in the review pass. Any bump goes through the repair loop to the owning agent, followed by the full check.

R5. Phase 10 carry-overs must be included: the nested-decode carry-over and the seven Phase 10 minors (see docs/agent-runs/phase-10/phase-close-report.md and human-gate.md). The code-reviewer verifies whether each is still present, and each is either fixed in the repair loop or explicitly carried forward with a reason.

R6. Test-engineer boundaries. Only test sources, test resources, and test fixtures may be added or changed. Any change under src/main, build definitions, configuration, or agent and hook files is an ownership violation. Every new failing test that exposes a production defect stays in place, tagged or reported, and goes to the owner. A test is never weakened to pass.

R7. Coverage matrix. Produce docs/agent-runs/phase-11/coverage-matrix.md, mapping each of the 21 required categories, and each production behavior/module, to the test suites and test names that cover it. Mark any gap explicitly.

R8. Evidence. Per rule 11, after each repair round the orchestrator verifies the test marker or the full check itself, and records the exact pass, fail, and ignored counts and the duration. The final full check must pass with zero failures. Record every finding with its id, severity, owner, fix commit range or file list, and rerun evidence in docs/agent-runs/phase-11/repair-log.md.

R9. Escalation. Stop and escalate to me (do not loop more than 3 repair rounds on the same finding) for: any finding that needs a spec or contract change; any dependency major-version bump; any disagreement between the reviewer and an owner about severity; any refusal under rule 12.
