# Phase 11, work order 05 report (code-reviewer, cross-cutting), archived verbatim by the orchestrator, 2026-11-19

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 11, work order 05. Adversarial read-only review of the cross-cutting area, the full current diff, the repository-wide region sweep (R3), and the repository-wide ownership and module-boundary check (item 3). Shared instructions: docs/agent-runs/phase-11/work-order-02-code-reviewer-template.md.
VERDICT: REQUEST_CHANGES (one major finding, B05-1)

FILES REVIEWED:
- build.sbt (all of it), project/Versions.scala, project/plugins.sbt, project/build.properties, project/JdkGuard.scala, project/project/ledger.sbt, project/test-logging/logback-test.xml, .scalafmt.conf, .gitignore
- docker/services/Dockerfile
- scripts/run-bounded-pipeline.sh (all 1010 lines), scripts/config/bounded-pipeline.dev.example.conf, scripts/config/bounded-pipeline.inputs.conf
- infra/**, experiments/**, load-tests/**, releases/**, reports/**: only .gitkeep files. There is nothing to review there, and there is no README.md.
- tests/**: contracts (JsonLibraryContractSuite, Tags), adversarial (AdversarialSupport, AdversarialLocalConfSuite, TestSourceHygieneSuite, DblpXmlAdversarialSuite, DeterminismAdversarialSuite, GiantTeamAdversarialSuite, CommonNameBlockingAdversarialSuite). integration and end-to-end hold only .gitkeep.
- docs/** outside agent-runs: docs/agents.md, docs/spec/aws-account-setup.md, docs/spec/project-spec.md (Configuration section).
- The diff: docs/agent-runs/version-log.md and the untracked docs/spec/aws-account-setup.md.
- Read to verify sweep findings: .mcp.json, modules/rag/src/main/resources/scholarchain-rag.conf, modules/rag/.../runtime/{Reads,RuntimeConfig,Workflow}.scala, modules/services/.../Main.scala, modules/storage/.../aws/AwsAdapters.scala, modules/storage/src/test/.../AwsLiveSuite.scala, modules/core/src/main/resources/scholarchain-reference.conf (region keys, via Grep).
- Not covered: I read UnicodeAdversarialSuite, DuplicateIdsAdversarialSuite and MissingFieldsAdversarialSuite only through Grep for weak-assertion patterns, not line by line. I could not see the diff hunks (no shell), only the current text of version-log.md. I did not review the test-engineer's new Phase 11 tests, as instructed.

FINDINGS:

- B05-1. SEVERITY: major. ITEM: 4 (security, IAM assumptions)
  FILE AND LINE: docs/agents.md, MCP table, aws-api row (line 245); .mcp.json:31
  FAILURE INPUT: docs/agents.md says the aws-api server's profile "should map to a role limited to ReadOnlyAccess or narrower, never to a deployment role", and calls that IAM role the second barrier. The constitutional account facts in docs/spec/aws-account-setup.md:7 allow only one credential path: `aws login --profile scholarchain`, which gives temporary AccountFullAccessRole credentials. No read-only role exists, and no IAM users are allowed.
  EXPECTED IMPACT: The only profile that can be set in SCHOLARCHAIN_AWS_READONLY_PROFILE is a full-access role. The documented two-barrier control is then a single barrier, the server's READ_OPERATIONS_ONLY flag, and the constitution states a security property that does not hold. aws-account-setup.md:11 also says not to enable the AWS CLI's "AWS skills / AWS MCP server" integration for coding agents. A human should confirm whether awslabs.aws-api-mcp-server falls under that.
  OWNING AGENT: factory-engineer (security change, so it needs human review and ratification). If the human rates this minor, that is a severity disagreement under R9.
  VERIFIED BY: Read .mcp.json (lines 24-37), docs/agents.md aws-api row, docs/spec/aws-account-setup.md lines 6-11.

- B05-2. SEVERITY: minor. ITEM: 2 / 12 (R3 region)
  FILE AND LINE: .mcp.json:32 `"AWS_REGION": "${AWS_REGION:-us-east-1}"`; docs/agents.md:245 "AWS_REGION (optional, defaults to us-east-1)"
  FAILURE INPUT: aws-api MCP inspection with AWS_REGION unset.
  EXPECTED IMPACT: Read-only inspection goes to us-east-1, which the SCP denies. Incident and deploy diagnosis then gets access-denied errors or empty results instead of us-east-2 state.
  OWNING AGENT: factory-engineer
  VERIFIED BY: Read .mcp.json; Grep for region literals across the repository.

- B05-3. SEVERITY: minor. ITEM: 2 (R3 region in packaged main configuration)
  FILE AND LINE: modules/rag/src/main/resources/scholarchain-rag.conf:252 `aws-region = "us-east-1"`
  FAILURE INPUT: Any services start. RuntimeConfig.scala:208 and 224 read the key. Reads.scala:189-190 puts it into AwsClientSettings and NeptuneSettings of the local runtime, which Main.scala:216-219 opens in every service process.
  EXPECTED IMPACT: The local stand-in makes no AWS calls today, so the effect is wrong region metadata. It is still a packaged non-us-east-2 default in main configuration, and it would carry over if the settings are reused for the Phase 14 AWS-backed reads.
  OWNING AGENT: rag-engineer
  VERIFIED BY: Read scholarchain-rag.conf 225-274, RuntimeConfig.scala 195-234, Reads.scala 170-209, services Main.scala 130-257.

- B05-4. SEVERITY: minor. ITEM: 2 (R3 region literals in tests)
  FILE AND LINE:
  - core tests: modules/core/src/test/scala/scholarchain/core/config/{AdjudicationConfigSuite.scala:14,140-161,263-264,358; ConfigLoaderSuite.scala:11,217; EntityResolutionConfigSuite.scala:16; RuntimeConfigSuite.scala:14,255; StrictIntegerConfigSuite.scala:17}, modules/core/src/test/scala/scholarchain/core/ExportContractSuite.scala:901
  - storage tests: modules/storage/src/test/scala/scholarchain/storage/{LocalGraphSuite.scala:92; LocalRuntimeProbeSuite.scala:25,43; LocalRuntimeSuite.scala:167,182; NeptuneSuite.scala:281; SettingsAndFilesSuite.scala:35,60}, modules/storage/src/test/resources/neptune/loader-request-coauthored-with.json:5
  - services tests: modules/services/src/test/scala/scholarchain/services/{ServicesTestSupport.scala:400; AuthSuite.scala:97}
  - datasets: datasets/scripts/test-validate-manifest.sh:240
  FAILURE INPUT: Test fixtures and golden files use us-east-1, us-west-2 and eu-central-1. Some format-only uses, such as testing that any valid region parses, are legitimate. The defaults used as the "standard environment" are not.
  EXPECTED IMPACT: Fixtures and golden loader requests show a region the account denies, and they will be copied into Phase 12 to 15 configuration. There is no runtime impact.
  OWNING AGENT: domain-engineer (core), storage-engineer (storage), service-engineer (services), dataset-engineer (datasets script)
  VERIFIED BY: Grep for region patterns across the repository, excluding target/ and docs/agent-runs/.

- B05-5. SEVERITY: minor. ITEM: 2 (R3; spec inconsistency)
  FILE AND LINE: docs/spec/project-spec.md:2636 `region: "us-east-1"`
  FAILURE INPUT: The spec's recommended configuration shape contradicts docs/spec/aws-account-setup.md:6 ("All infrastructure, Terraform, and application config must use us-east-2").
  EXPECTED IMPACT: Agents that follow the spec example could reintroduce us-east-1.
  OWNING AGENT: human (docs/spec/** is human-owned and read-only for agents)
  VERIFIED BY: Read project-spec.md 2629-2649.

- B05-6. SEVERITY: minor. ITEM: 12 / 2 (R3; script region not pinned)
  FILE AND LINE: scripts/run-bounded-pipeline.sh:121 (REGION_RE accepts any region) and :455 (`check SC_AWS_REGION "$REGION_RE"`); scripts/config/bounded-pipeline.dev.example.conf:18 (`SC_AWS_REGION=CHANGE_ME`, with no statement that it must be us-east-2)
  FAILURE INPUT: SC_AWS_REGION=us-east-1 passes validation.
  EXPECTED IMPACT: The run fails later, at preflight or at create-cluster after the uploads, instead of being refused at the configuration step. The script also has no profile setting, so it relies on whatever AWS_PROFILE or default profile is set. The account check at line 784 limits the damage.
  OWNING AGENT: infra-engineer
  VERIFIED BY: Read the whole script and both config files.

- B05-7. SEVERITY: minor. ITEM: 4 (IAM and credential assumption; deferred live tests)
  FILE AND LINE: modules/storage/src/test/scala/scholarchain/storage/AwsLiveSuite.scala:43-44; GraphVectorAwsLiveSuite.scala:40 (`ProfileCredentialsProvider.create(env("SCHOLARCHAIN_AWS_LIVE_PROFILE").get)`)
  FAILURE INPUT: The approved path in aws-account-setup.md:9-10 is `aws login`, with the Scala app getting credentials through exported environment variables (`aws configure export-credentials`). ProfileCredentialsProvider ignores those variables and reads only the named profile, which holds a login session and no static keys.
  EXPECTED IMPACT: The Phase 14/15 storageAwsLive run probably fails to authenticate, unless SDK 2.57.8 resolves `aws login` profiles. I could not verify that. Production code uses DefaultCredentialsProvider (AwsAdapters.scala:29), which is consistent with the approved path.
  OWNING AGENT: storage-engineer
  VERIFIED BY: Read AwsLiveSuite.scala 1-70, AwsAdapters.scala; Grep for ProfileCredentialsProvider.

- B05-8. SEVERITY: minor. ITEM: 12 (cost and cleanup)
  FILE AND LINE: scripts/run-bounded-pipeline.sh:86 (`HARD_MAX_COST_CAP_USD=25`), :708 (the estimate excludes S3, EBS and logs), :834 (`--auto-terminate` only; no `--auto-termination-policy IdleTimeout`)
  FAILURE INPUT:
  - The account's spend limit is $24 a month and the project pauses at the limit (aws-account-setup.md:5). The script allows one run with a $25 cap.
  - If the script dies (for example, the aws login session expires during polling at line 860) while the cluster never reaches its steps, the deadline termination at line 869 never runs.
  EXPECTED IMPACT: One approved run could use the whole monthly limit and pause the account. In the rare stuck-provisioning case, the cluster has no idle bound.
  OWNING AGENT: infra-engineer
  VERIFIED BY: Read script lines 76-92, 686-724, 822-878.

- B05-9. SEVERITY: minor. ITEM: 3 (module boundary)
  FILE AND LINE: modules/rag/src/main/scala/scholarchain/rag/runtime/Workflow.scala:5 and :37 (`LocalRuntimeAudit(rt: LocalRuntime)`), runtime/Reads.scala:8 and :181-209, runtime/benchmark/BenchmarkMain.scala:16, smoke/SmokeRunner.scala:5 (`storage.fake.InMemoryVectorStore`), smoke/SmokeTestMain.scala:13, ingest/IngestionMain.scala:13
  FAILURE INPUT: CLAUDE.md says rag depends on storage "through port interfaces only". rag main code imports concrete `scholarchain.storage.local.*` and `scholarchain.storage.fake.*` classes. build.sbt:446-453 makes this possible because rag gets the whole storage project.
  EXPECTED IMPACT: This carries over Phase 8 review m2 (docs/agent-runs/phase-08/work-order-06-review-report.md:21) and has since spread into the production runtime path (Workflow, Reads). The Phase 14 AWS swap will touch rag as well as storage.
  OWNING AGENT: rag-engineer (adapters belong behind storage ports; a storage-engineer port may be needed)
  VERIFIED BY: Grep for storage imports in rag main code; Read Workflow.scala 1-40 and Reads.scala 170-209; Grep of the Phase 8 review report.
  All other boundaries in build.sbt (lines 365-466) match CLAUDE.md:
  - core has no AWS, Hadoop, Spark or HTTP dependency.
  - hadoop depends on core and entityResolution, with the Anthropic SDK excluded.
  - spark depends on core only; Hadoop and Spark are Provided.
  - services depends on core, rag and storage; nothing depends on services.
  - The tests/** projects are Test scope only.

- B05-10. SEVERITY: minor. ITEM: 11 (documentation claims)
  FILE AND LINE: CLAUDE.md, Commands table row "Full non-cloud validation | scripts/check.sh"; scripts/run-bounded-pipeline.sh:611 ("rebuild it with scripts/package.sh")
  FAILURE INPUT: Neither scripts/check.sh nor scripts/package.sh exists; scripts/ holds only run-bounded-pipeline.sh and config/.
  EXPECTED IMPACT: Documented commands fail when someone runs them.
  OWNING AGENT: factory-engineer (CLAUDE.md wording) and infra-engineer (create the scripts, or fix the script's message)
  VERIFIED BY: Glob scripts/**/*; Read the script.

- B05-11. SEVERITY: minor. ITEM: 12 (local resource bound)
  FILE AND LINE: build.sbt:218-226 (forked test JVMs with `-Xmx2g`), applied at :386, :399 and :484 (hadoop, sparkAnalytics, and the four tests/** projects)
  FAILURE INPUT: `sbt check` runs every aggregated Test/test. The build sets no `concurrentRestrictions`, so up to six forked 2 GB JVMs plus sbt can run at once on the 8 GB host.
  EXPECTED IMPACT: Risk of memory pressure or out-of-memory during the full check. This conflicts with the "no parallel JVMs" standing rule. check-04 passed in 304 s, so this has not been observed as a failure.
  OWNING AGENT: build-engineer
  VERIFIED BY: Read build.sbt in full; it contains no concurrentRestrictions or Tags.limit.

- B05-12. SEVERITY: minor. ITEM: 10 (test that passes with the behavior broken)
  FILE AND LINE: tests/adversarial/src/test/scala/scholarchain/tests/adversarial/TestSourceHygieneSuite.scala:42-48 and :80
  FAILURE INPUT: A tests/** file that is not valid UTF-8, for example Latin-1 holding a soft hyphen U+00AD (category Cf) or a forbidden version literal.
  EXPECTED IMPACT: `utf8` returns None and the file is skipped silently, so the hygiene checks pass on it.
  OWNING AGENT: test-engineer
  VERIFIED BY: Read the suite.

- B05-13. SEVERITY: minor. ITEM: 11 (the diff)
  FILE AND LINE: docs/agent-runs/version-log.md:13 (`- AWS CLI 2.41.1 (Python 3.15.2, Darwin arm64)`)
  FAILURE INPUT: The new entry is a bullet below the table. It has no Date, Phase or Item column.
  EXPECTED IMPACT: The record cannot be dated and is out of format. The untracked docs/spec/aws-account-setup.md is human-owned, and its content is consistent with R3. I found no defect in it, apart from the conflicts with other files reported in B05-1, B05-5 and B05-8.
  OWNING AGENT: orchestrator
  VERIFIED BY: Read version-log.md and aws-account-setup.md.

No other findings verified. Detail by area:
- Ownership: git status shows changes only in orchestrator-owned and human-owned paths, so I see no ownership violation in the current diff.
- The ledger split looks sound. Versions.scala holds string values only, and the mirrors in build.properties, .scalafmt.conf and the Dockerfile agree with it.
- Dockerfile: non-root, read-only jar, pinned digest, linux/arm64 enforced in dockerLocal.
- run-bounded-pipeline.sh never deletes or overwrites S3 data (`--if-none-match '*'`, refuses existing prefixes) and bounds instances and runtime.
- I found no IAM user or long-term access key assumption in configuration, code, tests or docs. Production uses DefaultCredentialsProvider and Secrets Manager by ARN.

TEST EVIDENCE CONSIDERED: Only the evidence in the work order: Phase 10 check-04, exit 0, 1,480 tests, 0 failed, 1 skipped, 304 s (docs/agent-runs/phase-10/check-04-evidence.txt; I did not open it). I ran no tests. No Phase 11 test output was provided.

FILES CREATED: none
FILES MODIFIED: none

COMMANDS RUN (all read-only, in order): 68 Read, Glob and Grep calls. Orchestrator note: the reviewer listed each one. The list is shortened here to the calls that verified findings: Read of build.sbt, project/Versions.scala, project/plugins.sbt, project/build.properties, docker/services/Dockerfile, .scalafmt.conf, project/JdkGuard.scala, scripts/run-bounded-pipeline.sh (1-1010), both bounded-pipeline config files, docs/agent-runs/version-log.md, the seven tests/** suites listed above, scholarchain-rag.conf 225-274, Reads.scala 170-209, RuntimeConfig.scala 195-234, services Main.scala 130-259, .mcp.json, AwsLiveSuite.scala 1-70, project-spec.md 2620-2649, AwsAdapters.scala, .gitignore, project/project/ledger.sbt, project/test-logging/logback-test.xml, Workflow.scala 1-40, CommonNameBlockingAdversarialSuite.scala; Grep for weak assertions, PairExpansion, region literals, aws-region, LocalRuntime, credential and IAM patterns, Region constants, storage imports in rag, "port interfaces only", storage.local, hadoop imports of entityresolution, AWS_PROFILE and --profile, and script references in .claude/commands; Glob over the area paths.

ASSUMPTIONS:
- The current docs/agent-runs/version-log.md line 13 is the added line in the diff. I could not view git diff output.
- "Services outside us-east-2 are denied" applies to the aws-api MCP's default region.
- Whether AWS SDK for Java 2.57.8 supports `aws login` profiles is unverified (B05-7).

RISKS:
- R5 carry-overs and deeper module internals are covered by WO 02 to 04, not here.
- B05-1's severity may be disputed (R9).
- infra/terraform is empty, so the Phase 12 Terraform must be checked for region and IAM again.

MANUAL ACTION REQUIRED:
- The human decides the aws-api MCP credential model under the single-role account (B05-1).
- The human may want to align project-spec.md:2636 (B05-5).

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: owner repair (factory-engineer for B05-1, B05-2 and B05-10; rag-engineer for B05-3 and B05-9; domain-engineer, storage-engineer, service-engineer and dataset-engineer for B05-4; human for B05-5; infra-engineer for B05-6, B05-8 and B05-10; storage-engineer for B05-7; build-engineer for B05-11; test-engineer for B05-12; orchestrator for B05-13), then re-review.

## Orchestrator actions
- B05-13: fixed by the orchestrator on 2026-11-19. The bullet became a table row dated 2026-11-19; its content is unchanged.
- The orchestrator archived this report verbatim, except for the COMMANDS RUN list, which is summarized as noted above.
