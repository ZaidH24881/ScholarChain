Standing instructions for Phase 10 (human, 2026-11-18, verbatim):

Same process rules as Phases 6–9 (read-only tools for reading, narrow sbt for agents, the orchestrator runs the full check, one sbt at a time, no process tools, stop on refusal without retry). This Mac has 8 GB RAM: no parallel JVMs. Full check limit 480 s.
First items, the carry-overs: the 41 missing core config keys (domain-engineer, Phase 7) and a services main class (Phase 2).
HTTP library: one small, pinned library published for Scala 3 that works with uPickle (Cask suggested; the JDK HttpServer is acceptable), added through build-engineer. No Akka, Pekko, or other heavy frameworks.
One container image; each service (query, jobs, evidence, graph, explain/audit) is selectable by entry point or configuration, so each can run as its own ECS service and scale independently in Phase 14. Health and readiness on every service.
Authentication: an API key in a request header, read from Secrets Manager in AWS and an environment variable locally; compared in constant time; never logged or echoed. /healthz and /readyz are unauthenticated and expose no secrets or configuration.
Tests: fakes and a deterministic stub LLM only; no paid calls. The end-to-end test reaches an evidence-backed answer through the real routes using bounded fixtures.
Scope: one code-review round; afterwards only true majors get a repair. Do not commit.
