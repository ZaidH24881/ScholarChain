# Phase 03 — Human rulings, round 5 (relayed to the orchestrator on 2026-11-12)

The plan in response to review 01 is accepted, with these changes:

1. **M1 (OpenAlex API licence):**
   - The dataset-engineer agent tries option (a) first: cite an official OpenAlex page that covers API data. The orchestrator may WebFetch candidate pages and pass a verified URL to the agent.
   - If no such page exists, apply option (b): mark the API licence scope as unknown, with a reason.
   - In the same work order, dataset-engineer also fixes minors 7 and 8:
     - `fetch-dblp.sh` must refuse a full download before making any network call.
     - Add a test that full downloads are refused without approval.
     - Make the time-limit override consistent with the script comment.
2. **Domain fixes (minors 1, 2, 3, 4, and 9):** one domain-engineer work order covering:
   - strict researcher-ID version parsing;
   - rejecting unknown JSON fields, with tests;
   - defining what a WorkRecord content hash covers;
   - requiring a content hash on answer summary text;
   - frozen JSON wire examples for the seven missing records.

   Run `sbt check`.
3. **Minor 6:** factory-engineer updates the dataset-engineer role file to say validation is human-run. Use the Edit tool only, then run the validator.
4. **Minor 5:** deferred to the entity-resolution phase as a carry-over.
5. **Revalidation:** the human reruns the dataset validator scripts after item 1.
6. **Re-review:** then a fresh code-reviewer re-review, scoped to these fixes and M1.
7. Do not commit.
