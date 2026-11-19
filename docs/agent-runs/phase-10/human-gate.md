# Phase 10 Human Gate

## Review
RESTful microservices in Scala 3 (Cask 0.11.3; no Akka or Pekko). One review round: REQUEST_CHANGES with two
majors (constraints validated but not applied; graph traversal inside services); a third found during repair (the
default neighbors fanout exceeded the storage limit). All three fixed with failing-first tests. Gate item 4
(frozen API examples) was found missing at close and added as test-only work. Final full sbt check (check-04):
1,480 passed, 0 failed, 1 skipped (gated probe), 304 s.

## Gate
- Routes do not embed retrieval algorithms: graph traversal moved to storage; services depend on core, rag and
  storage, with no cycles.
- Error responses include request and trace IDs in one shared error shape.
- /healthz and /readyz need no key and expose only fixed check names.
- Request and response examples match contract tests: frozen examples for every route plus the shared error body
  in modules/services/src/test/resources/api-examples/; ApiExamplesSuite (18 tests) matches each live response to
  its example and fails on any renamed, removed, retyped or added field at any depth. Decoding nested answer,
  provenance and plan values with core's decoders is a minor carry-over (rulings-06.md).
- End-to-end: the Lifecycle test on a real local server goes from query to evidence to explain with a stub LLM
  and bounded fixtures.

## What was built
- One image; the service is selected by SCHOLARCHAIN_SERVICE_ROLE (query, jobs, evidence, graph, explain, all),
  so each can be deployed and
