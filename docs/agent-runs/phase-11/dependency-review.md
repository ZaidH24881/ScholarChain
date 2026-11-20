# Phase 11 dependency review (R4): Cask web-server chain

Work order: `work-order-06-dependency-updater.md`. Reviewer: `dependency-updater`, read-only, 2026-11-20. No file changed and no refusal occurred.
Advisory input: `r4-advisory-research.md`. The orchestrator gathered it with web search because the `github` MCP server failed to connect, so the sources are secondary. The agent fetched nothing.

## How the versions were resolved
`sbt -batch services/dependencyTree` returned [success] in 2 s. `sbt -batch "show services/Runtime/fullClasspath"` returned [success] in 1 s, and the runtime classpath matches the dependency tree.
Evictions: slf4j-api 1.7.25 → 2.0.20; jboss-logging 3.3.1/3.4.1 → 3.4.3.Final; jboss-threads 2.3.6 → 3.5.0.Final; sourcecode → 0.4.2; upickle 4.0.2 → 4.4.3. Neither Netty nor Apache HTTP client is on the services classpath.

## Exposure facts (from `Server.scala`, `Routes.scala`, `Main.scala`, core config)
- **HTTP/2:** off. There is only a plain HTTP listener, `ENABLE_HTTP2` is never set (the default is false), and there is no TLS or ALPN.
- **WebSocket:** no endpoints. Java-WebSocket arrives through cask-util and backs only Cask's client utility.
- **Host header:** never read. Routing uses the request path only, and no absolute URL is built.
- **Body size:** `MAX_ENTITY_SIZE` comes from `services.http.max-body-bytes` (default 65536, validated at ≤ 10485760).
- **Before authentication:** Undertow parses headers with its default limits (1 MiB of headers, 200 headers, 1000 parameters). `CaskRoutes.toApi` also reads the bounded body before `ServiceApp.handle` authenticates the request. This is low risk and owned by service-engineer.
- **Deployment (Phase 14):** behind a load balancer, which talks HTTP/1.1 to the target unless the target group is set to HTTP2.

## Findings
| Artifact | Resolved | Advisory | Affected? | Exposed? | Recommendation | Owner |
|---|---|---|---|---|---|---|
| undertow-core | 2.3.18.Final | CVE-2025-12543 (Host header validation; fixed 2.3.21) | probably (medium confidence) | low (Host never read; load balancer in front) | override to **2.3.27.Final** (patch) | build-engineer (ledger entry + `dependencyOverrides`), then the value is reviewed |
| undertow-core | 2.3.18.Final | CVE-2025-9784 (HTTP/2 MadeYouReset; fixed 2.3.20) | yes | no (HTTP/2 off) | same override; keep HTTP/2 off; HTTP1 target group in Phase 14 | as above; infra-engineer (Phase 14) |
| undertow-core | 2.3.18.Final | CVE-2024-4109 (HTTP/2 header reuse; fixed 2.3.20; disputed) | in range | no | same override | as above |
| undertow-core | 2.3.18.Final | CVE-2026-3260 (allocation without limits; no fix listed) | unconfirmed (single source) | partly mitigated (entity size set) | re-check when advisory tooling is back; optional explicit header and parameter limits | dependency-updater; service-engineer (optional) |
| undertow-core | 2.3.18.Final | CVE-2024-7885 (fixed 2.3.17); CVE-2022-45868, CVE-2020-13956 (test-scope dependencies) | no | — | none | — |
| xnio-api, xnio-nio | 3.8.16.Final | CVE-2023-5685 (fixed 3.8.14), CVE-2022-0084, CVE-2020-14340 | no | — | keep; follows Undertow | — |
| jboss-threads 3.5.0.Final, jboss-logging 3.4.3.Final, wildfly-common 1.5.4.Final, wildfly-client-config 1.0.1.Final | — | none known | no known | — | keep | — |
| Java-WebSocket | 1.5.3 | CVE-2020-11050 (fixed 1.5.0); CVE-2026-90584 (unverified; source returned 403) | no / unverified | no (no WebSocket endpoints; client utility only) | no action; re-check | dependency-updater |
| cask_3, cask-util_3 | 0.11.3 | none known | no | — | keep; whether a newer Cask exists could not be checked; do not rely on a Cask bump for the fix | re-check |
| castor 0.3.0, geny 1.1.1, sourcecode 0.4.2, pprint 0.9.0, fansi 0.5.0, upickle 4.4.3, logback 1.6.6, slf4j-api 2.0.20 | — | none known (the logback CVEs are fixed in 1.5.13) | no | — | keep | — |

## Risks the agent reported
- The Undertow 2.3.19 to 2.3.27 release notes were not reviewed. Stricter parsing in a nine-release patch jump could reject requests that are accepted today. Cask 0.11.3 was built against 2.3.18, so binary compatibility with 2.3.27 is expected but not verified. The services loopback-server tests must pass after the override.
- 2.3.27 may bring newer versions of xnio or jboss-threads transitively. The follow-up report must list them.
- CVE-2026-3260 and CVE-2026-90584 are unconfirmed.

## Disposition
- The Undertow override goes through the repair loop to `build-engineer` as WO 09, item B. It is a patch bump, so no human approval is needed (R4 and R9 cover only major bumps). The gate is the services tests, the full check, and code review.
- Optional explicit Undertow header and parameter limits, and authenticating before the body is read, go to service-engineer as minors. They need configuration keys from domain-engineer.
- In Phase 14, infra-engineer keeps the target-group protocol version at HTTP1.
- The re-checks of CVE-2026-3260, CVE-2026-90584 and a newer Cask are carried forward until the advisory tooling (the `github` MCP server) connects.
