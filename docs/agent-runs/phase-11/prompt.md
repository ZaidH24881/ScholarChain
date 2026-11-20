Phase 11: adversarial testing and full repository review.

First, save this entire message verbatim to docs/agent-runs/phase-11/prompt.md, and copy the standing instructions from docs/agent-runs/phase-10/standing-instructions.md to docs/agent-runs/phase-11/standing-instructions.md, adding the Phase 11 rulings below. All constitutional files, control rules (including 11 and 12), hooks, the one-sbt-at-a-time rule, and the banned-character re-issue rule remain in force.

Purpose:
Attack the implementation before the cloud bill and grading process do it for you.

Why:
Implementation agents optimize for satisfying their work orders. An independent test agent and a read-only reviewer are needed to search for assumptions, missing edge cases, ownership violations, security failures, and untested behavior.

=== Work order A: testing (verbatim) ===

Use the test-engineer agent on the complete ScholarChain repository produced through Phase 10.

Add adversarial tests without modifying production code.

Required categories:
- Malformed and truncated DBLP XML.
- Unicode normalization and confusable characters.
- Duplicate and conflicting DOI records.
- Common author names and reordered author lists.
- Very large blocking groups.
- Coauthor edges with unresolved or conflicting researcher endpoints.
- Empty and disconnected graphs.
- Distinct-degree, component, shortest-path, bridge, and k-core known-graph cases.
- Large-team pair expansion and common-name researcher-resolution cases.
- Missing topic, institution, abstract, or researcher-profile metadata.
- Duplicate vector keys and stale model versions.
- Prompt injection in title, abstract, and full-text chunks.
- LLM malformed JSON and fabricated identifiers.
- Unsupported answer claims.
- Neptune timeout.
- DynamoDB conditional-write conflict.
- S3 Vectors throttling or transient failure.
- Replayed workflow and idempotency.
- API authentication, authorization, malformed bodies, and timeouts.
- Logging redaction.
- Configuration omissions.

Run all tests that do not require live AWS. Run bounded AWS integration tests only under the approved profile.
Leave any production defect exposed by a failing test. Report it to the owning agent instead of changing production code.
Report exact test counts, failures, coverage by requirement, and residual risks.

=== Work order B: review (verbatim) ===

Use the code-reviewer agent to perform an adversarial read-only review of the complete repository and the full current diff.

Review in this order:
1. Correctness and data loss.
2. Contract and schema drift.
3. Artifact ownership violations.
4. Security, secrets, IAM assumptions, and injection risks.
5. Hadoop and Spark distribution mistakes.
6. Entity-resolution over-merging and unreported uncertainty.
7. Storage idempotency and provenance.
8. RAG grounding and unsupported claims.
9. API behavior and failure handling.
10. Tests that would pass even if the behavior were broken.
11. Documentation claims not supported by implementation.
12. Cost and cleanup risks.

Verify every candidate finding against the actual files before reporting it.
For each finding provide severity, file and line, concrete failure input, expected impact, and owning agent.
Return APPROVE or REQUEST_CHANGES. Do not edit any file.

=== Repair loop (verbatim) ===

1. Orchestrator groups findings by owner.
2. Each owning agent receives only its findings plus necessary context.
3. Agent fixes its owned artifacts and runs its gate.
4. Test engineer reruns relevant adversarial tests.
5. Code reviewer rereads the complete diff.
6. Repeat until APPROVE or human escalation.

=== Gate (verbatim) ===

- No critical or major verified finding remains.
- Every production behavior has a relevant test.
- All tests pass under their declared profiles.
- No reviewer wrote production code.
- Repair records identify owners and rerun evidence.

=== Human rulings for Phase 11 ===

R1. No live AWS in Phase 11. No infrastructure exists until Phase 12, and the budget cap is $25. "Bounded AWS integration tests under the approved profile" are DEFERRED to Phases 14-15. No agent may run aws CLI commands, Terraform, or any live AWS SDK call in this phase, and no agent may read ~/.aws. Neptune timeout, DynamoDB conditional-write conflict, and S3 Vectors throttling/transient failure must be tested with fakes or stubs at the existing client seams. Record each deferred live test (e.g. storageAwsLive, PutVectors overwrite confirmation, EMR smoke runs) in the phase report as "deferred, profile scholarchain, Phase 14/15".

R2. No live paid APIs. No calls to Voyage or Anthropic. Prompt injection, malformed JSON, fabricated identifiers, and unsupported-claim tests use fake embedding and LLM clients. Phase 11 external spend must be $0.00; record that in docs/agent-runs/phase-11/cost-ledger.md.

R3. AWS account facts are now constitutional input: read docs/spec/aws-account-setup.md. The home region is us-east-2, and services outside it are denied. The code-reviewer must flag (under item 2 or 12) every hard-coded or default region of us-east-1, or any other region, in configuration, code, tests, or docs, with the owning agent. The approved profile name is scholarchain (aws login, temporary credentials). No IAM users or long-term access keys may be assumed anywhere.

R4. Web-server dependency vulnerability review (Phase 10 carry-over). Have the dependency-updater agent perform a read-only review of the Cask runtime dependency chain (Undertow, xnio, Java-WebSocket, and any other transitive web-server artifacts): exact resolved versions from the build, known advisories or CVEs, whether ScholarChain's usage is exposed, and the recommended version or mitigation. It reports; it does not change build files in the review pass. Any bump goes through the repair loop to the owning agent, followed by the full check.

R5. Phase 10 carry-overs must be included: the nested-decode carry-over and the seven Phase 10 minors (see docs/agent-runs/phase-10/phase-close-report.md and human-gate.md). The code-reviewer verifies whether each is still present, and each is either fixed in the repair loop or explicitly carried forward with a reason.

R6. Test-engineer boundaries. Only test sources, test resources, and test fixtures may be added or changed. Any change under src/main, build definitions, configuration, or agent and hook files is an ownership violation. Every new failing test that exposes a production defect stays in place, tagged or reported, and goes to the owner. A test is never weakened to pass.

R7. Coverage matrix. Produce docs/agent-runs/phase-11/coverage-matrix.md, mapping each of the 21 required categories, and each production behavior/module, to the test suites and test names that cover it. Mark any gap explicitly.

R8. Evidence. Per rule 11, after each repair round the orchestrator verifies the test marker or the full check itself, and records the exact pass, fail, and ignored counts and the duration. The final full check must pass with zero failures. Record every finding with its id, severity, owner, fix commit range or file list, and rerun evidence in docs/agent-runs/phase-11/repair-log.md.

R9. Escalation. Stop and escalate to me (do not loop more than 3 repair rounds on the same finding) for: any finding that needs a spec or contract change; any dependency major-version bump; any disagreement between the reviewer and an owner about severity; any refusal under rule 12.

Deliverables in docs/agent-runs/phase-11/: prompt.md, standing-instructions.md, test-report.md (work order A results), review-report.md (work order B verdict and findings), dependency-review.md (R4), coverage-matrix.md, repair-log.md, cost-ledger.md, phase-close-report.md, and phase-11-status.md. Do not commit, tag, or push. I will write human-gate.md and close the phase myself.
