# Phase 11, R4 advisory research (orchestrator, 2026-11-19)

Collected by the orchestrator with web search because the `github` MCP server, the dependency-updater's only advisory tool, failed to connect this session ("Connection closed"). This is public advisory data with no project information in the queries. It is untrusted secondary data: the dependency-updater checks it against the resolved build and states its confidence. It is not a verdict.

## Versions in the local Coursier cache (to be confirmed from the build)
- `io.undertow:undertow-core` 2.3.18.Final (2024-10-16)
- `org.jboss.xnio:xnio-api` 3.8.16.Final (2024-06-14)
- `org.java-websocket:Java-WebSocket` 1.5.3
- Cask 0.11.3 is the ledger pin (`project/Versions.scala:116`). Undertow, xnio and Java-WebSocket have no ledger entry; they arrive transitively through Cask.

## Undertow 2.3.x releases (Maven Central directory listing, fetched 2026-11-19)
2.3.18.Final 2024-10-16; 2.3.19 2025-09-06; 2.3.20 2025-10-10; 2.3.21 2026-01-14; 2.3.22 2026-01-16; 2.3.23 2026-02-06; 2.3.24 2026-03-21; 2.3.25 2026-06-27; 2.3.26 2026-07-10; **2.3.27.Final 2026-10-21 (newest, older than two weeks)**.

## Advisories reported against undertow-core 2.3.18 (secondary sources)
| CVE | Topic | 2.3-line fix | Notes |
|---|---|---|---|
| CVE-2025-9784 | HTTP/2 "MadeYouReset" DoS | 2.3.20.Final | Affected range 2.3.0.Alpha1 to below 2.3.20 (Mend, Snyk). Relevant only if HTTP/2 is enabled. |
| CVE-2024-4109 | HTTP/2 request header reuse | 2.3.20.Final | WildFly Core WFCORE-7375 upgrades 2.3.18 to 2.3.20 for this. Red Hat called it "not a security vulnerability" (Aqua); disputed. |
| CVE-2025-12543 | Improper input validation (Host header) | 2.3.21.Final | Affected range conflicts between sources (OSV, Wiz, Kodem). |
| CVE-2026-3260 | Allocation without limits | unclear; one source says below 2.4.0.Beta1, with no fix listed | Unconfirmed; may be stale. |
| CVE-2024-7885 | Race condition | 2.3.17.Final | 2.3.18 is past the fix. |
| CVE-2022-45868, CVE-2020-13956 | test dependencies of Undertow | n/a | Maintainer says they are test-scope only (undertow-dev list). |

## xnio-api 3.8.16.Final
No advisory found against 3.8.16. CVE-2023-5685 is fixed in 3.8.14, CVE-2022-0084 in 3.8.8, and CVE-2020-14340 affected up to 3.8.1.

## Java-WebSocket 1.5.3
CVE-2020-11050 (client hostname verification) is fixed in 1.5.0, so 1.5.3 is not affected. One source (Feedly, CVE-2026-90584, not verified; the page returned 403) reports a resource-allocation weakness in the fragmentation handler (`Draft_6455.processFrameContinuousAndNonFin`) affecting versions up to 1.6.1, with no fix merged. Confirm whether ScholarChain's server uses WebSockets at all.

## Sources
- https://repo1.maven.org/maven2/io/undertow/undertow-core/
- https://issues.redhat.com/browse/WFCORE-7375
- https://advisories.gitlab.com/maven/io.undertow/undertow-core/CVE-2025-9784/
- https://advisories.gitlab.com/maven/io.undertow/undertow-core/CVE-2024-7885/
- https://advisories.gitlab.com/maven/io.undertow/undertow-core/CVE-2025-12543/
- https://osv.dev/vulnerability/CVE-2025-12543
- https://www.kodemsecurity.com/cve-archive/cve-2026-3260
- https://avd.aquasec.com/nvd/2024/cve-2024-4109
- https://lists.jboss.org/archives/list/undertow-dev@lists.jboss.org/message/7E3IRUJP7UQTKIDPJQTPIOE3F2I7ZBHI
- https://github.com/advisories/GHSA-7f88-5hhx-67m2 (xnio CVE-2023-5685)
- https://security.snyk.io/package/maven/org.jboss.xnio%3Axnio-api
- https://nvd.nist.gov/vuln/detail/cve-2020-11050
- https://feedly.com/cve/CVE-2026-90584 (search snippet only; fetch returned 403)
