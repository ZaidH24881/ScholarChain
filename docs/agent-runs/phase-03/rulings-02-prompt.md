Before I approve anything: show me the exact diff of the proposed guard-dangerous.sh change and explain which agents and scripts it allows. Also report the status of ruling 9 (the AwsLiveExclusionTripwireSuite “1 failed, 0 total” investigation by test-engineer); if it was not done, do it now.
Rulings:
2. Institution city, region, and country are kept as affiliation evidence; ruling 5’s “address” means personal address elements only.
3. Drop the ORCID email-verified flags.
4. Defer the full dblp download and the subset counts to the Hadoop phase; record it as a carry-over.
5. Defer the OpenAlex budget measurement and key creation to the first phase that fetches data; record it as a carry-over.
6. Use the domain-engineer agent to remove SEMANTIC_SCHOLAR from the source-type enum and its tests, then run sbt check.
Have dataset-engineer apply rulings 2 and 3 to the ORCID schema note and manifest. Do not commit.
