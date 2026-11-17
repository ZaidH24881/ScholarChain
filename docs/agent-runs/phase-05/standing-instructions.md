Standing instructions for Phase 5:

Every work order, and you as orchestrator: use Read, Grep, and Glob for reading and searching; Bash only for sbt, in the foreground with the maximum timeout; never background sbt; stop on any refusal and report BLOCKED-ON.
Semantic Scholar is excluded (Phase 3 ruling); skip it.
Phase 4 carry-overs for this phase: ORCID/OpenAlex profile names (known loss), the 0.93 boundary rule, the TRUNCATE policy.
Gold set: entity-resolution-engineer builds a review queue of at least 250 candidate pairs, stratified across match paths and score bands, each with the evidence a human needs (names, coauthors, venues, years, identifiers, affiliations) and traceable source record IDs, in a format I can label by hand. Then stop. I label every pair myself. No agent writes gold labels.
The gold labels are split into a calibration set and a held-out test set before any tuning. Thresholds are tuned only on calibration; reported metrics come only from the held-out set. Matching logic must never read the gold files.
LLM adjudication: implement it behind an interface with a deterministic stub for tests, targeting Amazon Bedrock for real calls. No credentials are read. Whether real calls run is my decision later.
If the repository samples cannot yield at least 250 candidate pairs, report that and stop. I will run the bounded fetch scripts myself.
Do not commit.
