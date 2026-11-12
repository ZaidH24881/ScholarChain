Plan accepted with changes:

M1: use the dataset-engineer agent to try (a), citing an official OpenAlex page that covers API data (the orchestrator may WebFetch candidate pages and pass the verified URL to it); if none exists, apply (b), marking the API licence scope unknown with a reason. Also fix minors 7 and 8: fetch-dblp.sh must refuse a full download before making any network call, add a test that full downloads are refused without approval, and make the time-limit override consistent with the script comment.
Use the domain-engineer agent to fix minors 1, 2, 3, 4, and 9 in one work order: strict researcher-ID version parsing; reject unknown JSON fields and add tests; define what a WorkRecord content hash covers; require a content hash on answer summary text; freeze JSON wire examples for the seven missing records. Run sbt check.
Use the factory-engineer agent to fix minor 6 (the dataset-engineer role file says validation is human-run). Edit tool only; run the validator.
Minor 5 is deferred to the entity-resolution phase as a carry-over.
I will rerun the dataset validator scripts myself after step 1. Then run a fresh code-reviewer re-review scoped to these fixes and M1. Do not commit.
