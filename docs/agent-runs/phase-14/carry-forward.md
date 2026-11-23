# Phase 14 carry-forward

Owners are named for each item. Source references are under docs/agent-runs/phase-14/ unless shown otherwise.

## Phase 15: first items
0. **FIRST work order of Phase 15 (human ruling, 2026-11-23; incident I-12, severity low):** factory-engineer makes guard-dangerous.sh refuse recursive search or listing under infra/terraform, or under any directory holding *.tfstate*, unless state is explicitly excluded. It adds hook tests and records the remainder as known limitation 19. Ratified at the Phase 15 gate. Until then the interim rule stays in force: searches use named file types only, and never terraform.tfstate*. This supersedes item 8 below.
1. **Track 2: the AWS-backed read path** (ruling D1). The serving backend `aws` reads exactly what the smoke query and /readyz read, from Neptune, DynamoDB and S3 Vectors. It is proven with the storageAwsLive tests against the loaded stores, and switched by config only if it passes the smoke test by Monday 2026-11-23 12:00 Central. Otherwise Track 1 (image-standin) stays, and the README and evaluation disclose that the cloud stores are loaded and live-tested while serving reads the image-baked export. Owners: storage-engineer and service-engineer; infra-engineer for config; the human for the switch.
2. **Loaders:** the D3 loader subcommand on Main (storage-engineer and service-engineer) and `scripts/load-stores.sh` (infra-engineer; human-only, `none` in the authority table). It covers the upload of the approved run and the one-off loader tasks. Track 2 needs both. It must call the shared credential helper and record `credential_mode` (work order 20).
3. **The dynamodb.index-prefix key** (G6, I6), for the aws backend. Owner: domain-engineer.
4. **The 3-service split** (spec: query, jobs and evidence services as separate ECS services). Phase 14 runs one query service with in-memory request state, query max=1 (D5/D7). Owners: service-engineer and infra-engineer.
5a. **Ruling (2026-11-23, item 2):** the running task count must be captured for the scale-out and scale-in evidence. Use Container Insights during the experiment window, or ECS service events plus Application Auto Scaling activity, with the justification stated. Add a CloudWatch alarm on running task count below desired, as the incident report suggested. Owners: infra-engineer and experiment-engineer.
5. **Elasticity:** Phase 15 experiments A-F (EMR baseline and burst, SQS backlog, ECS query load, failure and recovery) through `scripts/run-experiment.sh` (human-only). The dashboard (F1) is to be extended for the elasticity evidence. Check whether `LiveTaskCount` is published without Container Insights, or enable Container Insights. Owners: experiment-engineer and infra-engineer.
6. **An HTTP-only agent smoke mode.** `scripts/smoke-test.sh` runs `sc_guard_credentials` before the HTTP steps, so agents (who have no AWS credentials, and for whom profile mode is refused under CLAUDECODE) cannot run even /healthz and /readyz checks (work order 38). Add a mode that skips the AWS steps, so deploy-engineer can verify readiness. Owner: infra-engineer. A factory-engineer review is needed if any authority wording changes.
7. **Whole-workflow deadline.** A job can outlive the smoke test's 75 s poll window on repeated transport timeouts (3 × 30 s + backoff, about 93 s). There is no whole-workflow deadline in rag (work order 39, risk 1). Owners: rag-engineer and service-engineer.

## Control plane (factory-engineer and the human)
8. **State-read control gap** (work order 27): a recursive `grep` over infra/terraform printed Terraform state lines. The guard matches state paths only in command text. Options: add it as a known limitation, or deny recursive search under infra/terraform without a state exclusion. Human decision is open.
9. **Guard internal error:** `guard-dangerous.sh: line 1269: ARGS[@]: unbound variable` (refusal row 45). This is a bash 3.2 empty-array defect; it fails closed.
10. **False-positive refusals** this phase: rows 19-58 in refusals.md. Pattern text in rg and grep is read as program or redirect targets: parentheses, `|`, `/opt`, `$f`, and `aws login` mentioned in a pattern. Consider widening the plain-search exception (known limitation 1).
11. **The constitutional diffs listed in phase-close-report.md** need ratification.

## Infrastructure and scripts (infra-engineer)
12. P14-B-1: the check.sh:31 header alignment.
13. P14-C-1 to C-3: credential-mode test gaps (quoted values and the `set ` prefix; no WARN when the environment value is set; the chmod 600 is not detected).
14. P14-F-1 to F-3: dashboard test gaps (gate name in the header; the worker run checks only shape; expression `id` not required).
15. P14-G-1 and G-2: query-task-env gate robustness (a `)` inside a key list; constant references are not extracted).
16. **The task-definition normalization drift** (hostPort, systemControls, volumesFrom, the tmp volume). It may force a replacement even without an image change (work order 28 note).
17. **The deployed Cloud Map service has no HealthCheckCustomConfig** (F2). Adding it needs a separately approved replacement in a maintenance window.
18. **The /healthz versus /readyz verify step:** deploy.sh verifies /healthz only, which answers before ready. Consider a bounded /readyz wait.
19. **The remaining `printf -v` out-parameter helpers in common.sh** were not audited for the name collision (work order 16).
20. **The experiment run record** has no `credential_mode` field.
21. **Stage B runbook (P14-3-3)**, carried from Stage A review round 3.

34. **collect-evidence.sh secret screen gap (found in Stage E; not run because of it).** `--runs-dir ~/scholarchain-runs/phase-14` would copy `smoke-api-key`, the API auth token in hex. Its name does not match the excluded patterns (`*.key`, `.env*`, `*.pem`, …; collect-evidence.sh:269), and its content matches no secret regex (collect-evidence.sh:151-154). Fix: exclude names containing key, token, secret or credential, and refuse 64-hex-only files. Owner: infra-engineer. Interim: the human moves the file out of the runs directory before collection.

## RAG (rag-engineer)
22. **RawCapture needs `sbt -J-Xmx3g`.** The default 1 GB heap runs out of memory in LocalErDecisions (human report, F7). The runbook is updated; consider a default heap in the docs.
23. P14-H-1 and H-2: the BenchmarkMain cost estimate at 4096; the 40000 input-token assumption in the test.
24. P14-I and P14-J (raw capture): the paid replies are lost if the final write fails; an exception from close escapes the guard; the nested-repository edge case.
25. A ModelJsonFenceSuite test name covers two behaviours (work order 48, minor).
26. **The planner prompt fence residual risk** (query-planner-v1.md:50-62). ACCEPTED by the human (2026-11-23): no query-planner-v2. Phase 16 note.
27. **answer-synthesis-v2 is not a fallback.** It failed the schema on the F6 capture (uncertainty longer than 300; kind not in the enum). Phase 16 note.

## Data and evaluation
28. **Gold q04:** smoke 3 named Zhenge Jia with 2 joint publications, but Zhaoyan Shen ranks first with 3. Check q04's expected top coauthor (Phase 16; entity-resolution-engineer and experiment-engineer).

## Documentation (documentation-engineer)
29. reproduce.md step 2 gate list: add record-parsing, credential-modes, dashboard-shape and query-task-env.
30. **README limitations** (Phase 17, I7):
    - /tmp audit records are lost on task stop (E1 point 5);
    - in-memory request state and the deploy overlap;
    - serving reads the image-baked stand-in until Track 2.

## Operations (human)
31. Replace `CUMULATIVE_AWS_SPEND_USD` (currently a conservative estimate of 1.25) with the Billing console figure, and confirm the LLM spend from the Anthropic console.
32. Neptune has been stopped since about 09:12Z. Start it for Track 2 work. AWS restarts a stopped cluster automatically after 7 days.
33. Remove the unused 40d85d9a package and image if desired (work order 53).
