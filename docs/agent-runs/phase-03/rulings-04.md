# Phase 03 — Human rulings, round 2 (relayed to the orchestrator on 2026-11-12)

Transcribed from the human's second rulings message in the Phase 3 orchestrator session. The numbers follow the human's message. Answers to the questions in work order 06:

- **2. ORCID institution location.** Institution city, region, and country are kept as affiliation evidence. Ruling 5's "address" means personal address elements only.
- **3. ORCID email-verified flags.** Drop `history:verified-email` and `history:verified-primary-email`.
- **4. Full dblp download and subset counts.** Deferred to the Hadoop phase. Record as a carry-over.
- **5. OpenAlex budget measurement and key creation.** Deferred to the first phase that fetches data. Record as a carry-over.
- **6. Semantic Scholar in core.** domain-engineer removes `SEMANTIC_SCHOLAR` from the source-type enum and its tests, then runs `sbt check`.
- dataset-engineer applies rulings 2 and 3 to the ORCID schema note and the manifest.
- Do not commit.
- The guard-dangerous.sh change from work order 04 is NOT yet approved. The human asked for the exact diff and the list of allowed agents and scripts first.

## Carry-overs recorded by this file
- **Hadoop phase:** human-run full dblp download (`fetch-dblp.sh --full`, 1,116,142,729 bytes, snapshot 2026-11-01), then measure the smoke and functional subset counts.
- **First data-fetch phase:** the human creates the free OpenAlex API key and stores it in AWS Secrets Manager, then the human measures how many subset DOIs fit in the $1-per-day budget.
