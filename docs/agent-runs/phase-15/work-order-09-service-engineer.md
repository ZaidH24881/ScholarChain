# Work order 09: service-engineer, roles, DynamoDB records, aws backend, subcommands (P0-b, P0-c, P1-a)

Read common-rules.md, prep-interfaces.md (all sections), work-order-06-, -07- and -08-report.md first. Time-box 120 minutes. You hold the sbt slot until you report (narrow `services/testOnly`).

1. Role groups per section 2 (RouteTable.serves); tests that each deployed role serves exactly its routes and 404s the rest as today.
2. `request-records = dynamodb` wiring per section 3: query role writes through on finish; evidence role reads evidence and explain from DynamoDB; memory stays the default and the query-local copy still serves; typed errors per section 3. The API GET shapes are unchanged. Tests with fakes, including a write failure that does not fail the answer.
3. `serving-backend = aws` per section 4: replaces AwsNotImplemented; opens the hybrid through storage and the rag port-typed reads; startup log line; refuses (unready, typed reason) on pointer, run or load-state mismatch. `semantic-query-vectors` selects the query-vector source; default disabled keeps today's behavior.
4. Main dispatches `load-stores` and `verify-stores` (args(0)) before the server path, with the exit codes of section 5; no server, no LLM client, no API-key source is constructed for them. Output lines exactly as specified. Tests with fakes.
5. Report the startup log line, env variables read, and the local run command for a container check.
