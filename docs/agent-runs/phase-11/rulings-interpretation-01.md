# Phase 11 rulings interpretation 01 (orchestrator, 2026-11-20)

This records the orchestrator's applications of `human-rulings.md`. None of them goes beyond a ruling. The human may overrule any of them at the gate.

## I-1. Ruling 10, "the storage timeouts plus the LLM timeout fit inside the server request timeout"
Facts (read-only): the core synchronous deadline is `operations.synchronous-deadline-ms = 15000`. The services workflow call bound is synchronous deadline × (`max-workflow-retries` 2 + 1) = 45000 ms (Phase 10 close report §4). The per-call storage bound is `storage.aws.api-call-timeout-ms = 10000`. The loader batch bound is `storage.retry.total-deadline-ms = 120000`, used by loaders only. The runtime LLM `request-timeout-ms` is 60000 (`scholarchain-rag.conf:199`).

Application:
- **"Server request timeout"** means the per-query workflow bound, synchronous deadline × (max-workflow-retries + 1). A synchronous request that passes 15 s returns 504 with a job Location and the job continues, so the work of one query is bounded by the workflow bound, not by 15 s.
- **Startup check (fail fast):** `storage.aws.api-call-timeout-ms` + rag runtime LLM `request-timeout-ms` ≤ that workflow bound. Services runs this check at startup because it is the only component that sees both configurations (WO 27).
- **Loader timeout:** `storage.retry.total-deadline-ms` is a loader batch deadline, not on the request path. It gets an upper bound only (B02b-10), not the fit check.
- **Default change:** with today's defaults, 10000 + 60000 > 45000, so the rag runtime LLM `request-timeout-ms` default is lowered to fit, to 30000 or less (rag-engineer, WO 26). The rag connect and embedding timeouts on other lines are left unchanged unless the same check covers them.
- **Server read/idle timeout (10c):** in the range [1, `operations.synchronous-deadline-ms`].

## I-2. Ruling 3 owner split
Ruling 3 names storage as the owner. Under the ownership map it is split across four agents:
- domain-engineer: the core manifest contract (WO 23)
- spark-engineer: the manifest writer (WO 24)
- storage-engineer: loaders and the active-run logic (WO 25)
- service-engineer: readiness (WO 27)

This is routing only.

## I-3. Ruling 3 "minor contract version bump"
The schema versions carry only a major number (`load-manifest-v3`). The minor bump is `load-manifest-v3.1`:
- `RecordKind.family` accepts an optional `.N`.
- v3 documents still decode, with the new fields absent.
- v3.1 documents require the new fields.
- A v3.1 frozen example is added. The v3 example stays.

This follows domain-engineer's WO 23 findings.

## Refusal record
WO 23 (domain-engineer, first issue): `rg -n "LoadManifest\(" /Users/zaidhaidry/ScholarChain/modules /Users/zaidhaidry/ScholarChain/tests` was refused. Verbatim: "ScholarChain policy BLOCKED this action. Blocked: Executing 'modules' is denied: it is not an approved script location." This is the known banned-character false positive (`(` and `\` in a regex). The agent did not retry and made no edits. Under the banned-character rule, WO 23 is re-issued to a fresh agent with the ban restated, without asking the human.
