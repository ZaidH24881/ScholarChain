# Work order 06: domain-engineer, core configuration keys

Read common-rules.md and prep-interfaces.md section 1 first. Time-box 30 minutes. You hold the sbt slot first: narrow tasks only (`sbt -batch "core/testOnly ..."`, one at a time), then release the slot by finishing.

1. Implement the four rows of section 1 (two new enums with strict parsing and unknown-value errors, `dynamodb.index-prefix` with the same validation as table names, defaults, env bindings, `reference.conf`, documentation comments). No behavior change when unset. Contract tests that fail without the change.
2. Check the loader keys listed in section 1 (`neptune.loader.*` incl. the role ARN env, `s3-vectors.*`): which core keys and env bindings exist, and add only missing ones that WO 07 needs; report each.
3. Do not touch any other module. Report the exact config accessors (names and types) that storage, rag and services will call.
