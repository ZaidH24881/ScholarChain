# Phase 11, work order 06: read-only web-server dependency vulnerability review (R4)

Owner: `dependency-updater`
Issued by: orchestrator, 2026-11-19. Authority: `prompt.md`, ruling R4.
**Read-only review pass. Do not edit any file, including `project/Versions.scala`.** Any bump goes through the repair loop afterwards.

Read first: `docs/agent-runs/phase-11/common-rules.md` (binding), `prompt.md` (R4), `r4-advisory-research.md` (advisory data the orchestrator collected, because the `github` MCP server failed to connect this session), `project/Versions.scala`, `build.sbt` (the `cask` and `services` definitions), and `docs/agent-runs/phase-10/work-order-02-report.md`.

## Tasks
1. **Exact resolved versions from the build.** Resolve the `services` runtime classpath with one narrow sbt task, for example `sbt -batch "show services/Runtime/fullClasspath"`, or `sbt -batch services/dependencyTree` if that task exists in this build (check `project/plugins.sbt` first; do not add plugins). List every web-server artifact with its exact version: Cask, `cask-util`, Undertow (`undertow-core` and any others), xnio (`xnio-api`, `xnio-nio`), Java-WebSocket, `jboss-threads`, `jboss-logging`, `wildfly-common`, `wildfly-client-config`, and anything else in the HTTP stack. Also list the versions of `castor`, `geny`, `sourcecode`, and `upickle` if Cask pulls them.
2. **Known advisories.** For each artifact, list known CVEs or advisories and whether the resolved version is affected. Use `r4-advisory-research.md` and your own knowledge. Say which data is secondary or unconfirmed and how confident you are. Do not fetch anything from the network yourself.
3. **Exposure.** Read `modules/services/src/main/**` and decide, for each affected advisory, whether ScholarChain's usage is exposed. Consider whether HTTP/2 is enabled, whether WebSocket endpoints exist, Host-header handling, body-size limits, request parsing before authentication, and the deployment shape (ECS Fargate behind a load balancer, Phase 14).
4. **Recommendation.** For each artifact give the recommended version or mitigation, and classify it as patch, minor, or major against the resolved version. These transitive artifacts have no ledger entry. If a bump needs a new ledger entry or a `dependencyOverrides` line, say that the change needs `build-engineer` (structure) and then `dependency-updater` (value), and name the gate. Also say whether a newer Cask release would carry the fix. Flag anything that needs human approval (any major).

## Done criteria
Report with your role's contract. Use `STATUS: COMPLETE` if no file changed. List, in VULNERABILITY REVIEW, a table of artifact | resolved version | advisories | affected? | exposed? | recommendation | owner.
