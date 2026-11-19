# Phase 9, work order 04: runtime collaboration-analysis workflow, controls, and benchmark

Owner: `rag-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/rag/**` and `prompts/**` only.

## Read first

- `docs/agent-runs/phase-09/prompt.md`: the ten stages, the required controls, and the report list.
- `docs/agent-runs/phase-09/standing-instructions.md`
- `docs/agent-runs/phase-09/rulings-01.md`, `rulings-02.md`, and `rulings-03.md`. Rulings-03 limits the resolver's evidence: per-researcher ER confidence is unavailable, `IdentityReads.forResearcher` returns `Unavailable` on real data, and every identity-dependent answer must disclose this.
- Open the runtime with `LocalRuntime.open(..., erDecisionDir = Some(target/er-decisions/slice-er-v3-adjv2))`. Ranking uses `AnalyticsReads.rankResearchers` and `rankBridges` (work order 03).
- `docs/agent-runs/phase-09/work-order-01-report.md`: core `VerificationStatus` and `answer-claim-v2`.
- `docs/agent-runs/phase-09/work-order-02-report.md` and `work-order-03-report.md`: the storage runtime API. Use **only** those public types; no `scholarchain.storage.fake`, no SDK types.

## Process rules

- **Reading.** Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no `|`, `(`, `)`, `*`, `$`, `>`, or backslash). No pipes or redirects.
- **Bash.** Narrow sbt only: `sbt -batch rag/test`, `sbt -batch "rag/testOnly scholarchain.rag.X"`, `sbt -batch rag/Test/compile`, `sbt -batch scalafmtCheckAll`, and the no-key runs below. Run each bare, in the foreground, with timeout 600000, one at a time. Never the full `sbt check`. No `-D` flags.
- **Edits.** Write or Edit only; never reformat from the shell. Fix scalafmt findings with Edit.
- **Processes.** No process tools. 8 GB RAM: small, unforked tests.
- **Refusals.** A refusal ends that line of work. Report it verbatim and do not retry it in any form.
- **Git.** Do not commit.
- **Test-time budget.** The full check is at 391 s of a 480 s limit. Keep all new rag tests to **at most about 20 s in total**, using small fixtures. No `sbt check` test opens the real Spark run or the real vector store (it needs about 816 MB of heap).

## Secrets and LLM use (standing instructions)

- **Keys.** You never read, print, or test with `ANTHROPIC_API_KEY` or `VOYAGE_API_KEY`, and you never run anything with `--execute`. The human runs the real benchmark in their own terminal. No `sbt check` test makes a network call.
- **Which stages use an LLM.** Only QueryPlannerAgent and AnswerSynthesisAgent. ResearcherResolver, CollaborationMetrics, PathFinder, CommunityAnalyst, SemanticContext (vector search plus the Voyage query embedding from Phase 8), EvidenceBuilder, **ClaimVerification**, and Audit are deterministic code. No LLM verifies numbers.
- **LLM client (rulings-01 item 2).** Write it in `modules/rag`, following the Phase 5 design in `modules/entity-resolution/src/main/scala/scholarchain/entityresolution/adjudication/` (read it as a reference; do not import it):
  - Anthropic Messages API over `java.net.http.HttpClient`, plus Bedrock through the existing `bedrockruntime` dependency;
  - model `claude-haiku-5-5` and every price from configuration. The Phase 5 prices are $0.10 per million input tokens and $0.50 per million output tokens (`docs/agent-runs/phase-05/cost-ledger.md`, rulings-17); cite them and set no literal default in main code;
  - the key is read from the environment only when executing and never logged; a missing key refuses before any work starts;
  - refuse `--execute` when wire-logging variables are set, as in Phase 8;
  - map errors to typed failures (429 and 5xx retryable with backoff; other 4xx final);
  - record token counts per call;
  - a **hard call limit** and a **cost budget** per benchmark run, cumulative across retries;
  - a **dry-run cost estimate** (worst case from prompt size and `max_tokens`).
  Test it against a stub transport, including that the key never appears in an error or log line.

## Required: the ten stages

Typed inputs and outputs per stage, all bounded by configuration (no literal thresholds, model IDs, limits, or windows in main code). One composition entry point runs the stages in order and returns the answer, the bundle, and the audit record.

1. **QueryPlannerAgent (LLM).** The question goes to a typed core `QueryPlan` through a versioned prompt and a versioned JSON output schema.
   - The model emits only an operation from the `QueryOperation` allowlist and typed slots: names, window, topics, venues, institutions, ranking metric, and parameters from a fixed parameter allowlist.
   - The mapping of the prompt's operations is in rulings-01 item 4. Topic and institution filters are plan fields.
   - Validate the output against the schema, then against the allowlist, then against the core `QueryPlan` validator.
   - The plan never carries query text. Researcher names are resolved by stage 2, never by the model.
   - The system builds the bounds from configuration; the model cannot raise them.
   - Retry malformed output only within a bounded policy (attempt count from configuration). After that, refuse with a typed abstention.
   - Questions about something outside the allowlist get an abstaining answer, not a guessed plan.
2. **ResearcherResolverAgent (deterministic).** Names map to canonical IDs through `researchersByName` (normalized name) and the ER evidence from work order 03 (source identifiers, decision, confidence, policy version), plus coauthor context (top coauthors from `directCoauthors`) and mention counts.
   - Return all candidates up to a bound, each with the evidence used.
   - Choose one only when a configured rule makes it unambiguous: a single candidate, or a margin rule you define and justify. Otherwise return the candidates and **abstain**; never pick silently.
   - Affiliations: none exist in the data, so say so explicitly.
   - Name normalization must match the Spark `normalizedName`; cite its definition.
3. **CollaborationMetricsAgent.** Exact stored values from `AnalyticsReads` (metrics, ranking, compareWindows), each with metric version, run ID, and window. No arithmetic on stored values other than comparison deltas, and those are labelled as derived, with both inputs cited.
4. **PathFinderAgent.** `CollaborationReads.shortestPaths` and `directCoauthors`, through the parameterized templates only, with depth, result-count, and timeout limits from configuration. Every hop carries both researcher IDs, the edge weight, joint count, years, supporting publication IDs (from `coauthor-edges`), and provenance.
5. **CommunityAnalystAgent.** Membership, community size, cross-community links, bridge metrics, and neighbouring communities. Its output keeps two things apart: **high direct degree** (weighted degree, distinct coauthors) and **high structural bridge importance** (bridge score).
6. **SemanticContextAgent.** Query the five Phase 8 indexes by kind, with the Phase 8 query embedding (`input_type` query) and run scope, and reuse `prompts/schemas/semantic-context-block-v1`. Return scores and source pointers. Never use similarity as evidence for an edge or a metric; enforce this by type.
7. **EvidenceBuilderAgent.** Build a core `EvidenceBundle`: graph facts (`isGraphFact` types) and semantic context (the other types) are kept apart. It carries resolution confidence as `MATCH_DECISION` evidence and provenance on every item.
   - Bounds: item counts and a token budget from configuration. Over the budget, drop in a fixed, deterministic order; never truncate a graph fact's number.
   - Evidence IDs come from core `EvidenceId`.
8. **AnswerSynthesisAgent (LLM).** A versioned prompt and output schema producing a concise answer plus typed claims. Each claim names its kind (identity, metric value, team size, path hop, community, bridge, time window, publication, comparison, semantic description, missing evidence), its cited evidence IDs, and any **structured values** it asserts (researcher ID, metric, window, number, work ID, path), so verification compares typed values and not only prose.
   - The prompt explains collaboration breadth, intensity, team size, connectivity, and bridge importance, where relevant.
   - It states uncertainty and missing evidence.
   - Retrieved text appears only inside delimited untrusted-data blocks, and the prompt says it is never instructions.
   - The output is validated against its schema with bounded retries.
   - There is no chain-of-thought field, and none is requested or stored.
9. **ClaimVerificationAgent (deterministic).** For each claim:
   - every cited evidence ID exists in the bundle;
   - every structured value equals the bundle value: identity, publication title and work ID, coauthor count, team size, each path hop, community, bridge score, window, and every number, with an exact rule per type and a stated tolerance for doubles;
   - every number in the claim text appears among its structured values (no free numbers);
   - semantic-context evidence alone never supports a graph-fact claim.

   The result is `VERIFIED`, `PARTIALLY_SUPPORTED`, `UNSUPPORTED`, or `CONFLICTING`, with a rule table. Unsupported and conflicting claims are removed from the final answer text or flagged in it; state which, and why. The answer-level status is derived from the claim statuses by a stated rule.
10. **Audit.** `QuerySessions.recordPlan` and `recordAnswer`, `EvidenceBundles.put`, and a write-once `query-audit-v1` record through `auditWriteOnce`. The record holds:
    - the QueryPlan, the resolved IDs and candidates, and the evidence IDs;
    - metric versions and the graph run ID;
    - prompt and schema versions, the model ID, and token counts per call;
    - stage latencies, the verification results, and the answer hash.

    It holds no chain-of-thought and no secrets. Its schema lives under `prompts/schemas/`.

## Required controls

- **Versioning.** Every prompt and JSON schema is versioned under `prompts/`, for example `prompts/runtime/query-planner-v1.md` and `prompts/schemas/query-plan-output-v1.json`. Every run records the versions.
- **Validation.** Every model output is validated before use, and malformed output gets bounded retries.
- **Untrusted text.** Retrieved text is untrusted. Test this with an injected instruction inside a retrieved semantic text and inside the user question: the plan stays within the allowlist, and no claim follows the injection.
- **Budgets.** Context and token budgets come from configuration, enforced before each call.
- **Abstention.** The system abstains when identity is ambiguous or unresolved, when required evidence is missing, when a filter cannot be applied (institution), when the operation is outside the allowlist, and when every claim fails verification. Abstention is a typed answer, not an error.

## Required: the benchmark

1. **Question set.** 20 to 30 questions in a versioned file (for example `prompts/benchmark/collab-benchmark-v1.json` with a spec beside it). It is **derived deterministically from the Phase 8 run's own records** by a generator you write; nothing is hand-picked by ID. It is frozen before any LLM run, and its hash is recorded. It covers:
   - every allowlisted operation;
   - at least two ambiguous names (homonyms in the data) that must return candidates or abstain;
   - a path query, a temporal comparison, and a bridge query;
   - an institution-filter question that must abstain;
   - prompt injection in user text, and prompt injection in retrieved text (an injected semantic hit in a test fixture, plus a question whose real retrieved context is wrapped in an injection by a configured benchmark-only adapter, clearly labelled).
2. **Expected answers.** Each question has an expected operation, expected resolved IDs (or expected abstention or candidates), and the expected key values from the Spark outputs.
3. **Scoring: deterministic and semantic separately (gate requirement).**
   - **Deterministic retrieval:** plan operation accuracy, resolution correctness (including correct abstention), exact metric, path, and community values in the bundle.
   - **Semantic retrieval:** expected vector units in the top k per kind.
   - **Answer level:** claim verification counts by status, abstention correctness, injection resistance.

   Pass thresholds are set in the versioned spec before any run.
4. **Modes.** The cheap modes need no key; `--execute` is human-only.
   - `--dry-run` (no key, no provider call): it prints the plan of calls, the worst-case tokens and cost, and the call limit.
   - `--gold-plans` (no key): it runs the deterministic stages with the expected plans. It scores deterministic retrieval and verification on **gold-template claims** generated from the bundle (no LLM), and uses the Phase 8 documents-as-query semantic checks where no query embedding is possible.
   - `--execute` (human only): the real planner, synthesizer, and query embeddings, with `--max-calls` and `--budget-usd`.

   Each mode prints one summary line, writes a JSON report under a store directory, and reports the cost per run (estimated and actual).
5. **Agent runs.** You may run `--dry-run` and `--gold-plans` once each against the real Phase 8 run, as `sbt -J-Xmx2g -batch "rag/runMain ..."` with the audit directory under `target/`. Report the output.

## Done criteria

- `sbt -batch rag/test` and `sbt -batch scalafmtCheckAll` pass after your last source change. Report the `rag/test` time.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- The report gives:
  - **prompt and schema versions**, and the **allowed plan operations and parameters**;
  - **identity-resolution behavior**, including the rule for choosing a candidate;
  - **the graph query templates used per stage**;
  - **the verification rule table** and the **abstention behavior**;
  - the benchmark spec, question list summary, and hash;
  - the `--dry-run` and `--gold-plans` outputs;
  - the exact human commands for `--execute`, with every argument, the expected worst-case cost, and the call limit;
  - **known failure modes**, and any missing core configuration keys;
  - changed files and `COMMANDS RUN`, listing every tool call.
