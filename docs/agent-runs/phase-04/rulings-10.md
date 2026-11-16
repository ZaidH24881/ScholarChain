# Phase 4 rulings 10 (human, on work order 12 review; recorded by orchestrator)

One repair round; after it, only true majors get another.

1. **Major 1 (work-topic link): fix now.** domain-engineer adds a work-topic link record (work ID, topic ID, score if present, provenance); hadoop-engineer maps and exports it, with a counter. ORCID/OpenAlex profile names are a carry-over to the entity-resolution phase, recorded as a known loss.
2. **Major 2 (run identity): fix now.** build-engineer embeds the git commit hash into the job jar manifest. hadoop-engineer derives the run ID from the run manifest including the commit hash, the hadoop and entity-resolution policy and key-set versions, and the config; the policy version on records reflects the real version. A test shows that changing any of these changes the run ID.
3. **Major 3 (reducer memory): fix now.** hadoop-engineer makes blocking and feature construction stream (for example with a secondary sort), never holding a whole block or full work records for every pair in memory; a test with a large synthetic common-name block under a small fixed heap.
4. **Major 4 (smoke config path): fix now.** infra-engineer defaults the smoke config path to a location outside the repository and documents it; build-engineer adds a gitignore entry for local `*.dev.conf` files.
5. **Minors fixed now:** the invisible bidi characters in UnicodeAdversarialSuite (use escapes), the DBLP venue-type bug, and the old version strings in all suites and docs. All other minors are carry-overs.
6. **Accepted:** the {A, B, B} counter change (the double count was the bug). The homonym formatting-character change (add a test).
7. **Carry-overs to the infrastructure phase:** output committer, S3A commit, jar provenance beyond the commit hash.
8. **Smoke script syntax:** the human ran `bash -n` (`human-bash-n-smoke-script.txt`; the file is empty, consistent with no syntax errors).
9. **Process.** Every work order: Read, Grep, and Glob for reading and searching; Bash only for sbt, in the foreground with the maximum timeout; never background sbt; stop on any refusal. Then the orchestrator runs `sbt check` and the local bounded pipeline, then a fresh code-reviewer re-review scoped to these items. Do not commit.

## Carry-overs added
| Carry-over | Target | Owner |
|---|---|---|
| ORCID/OpenAlex researcher-profile names not emitted (known loss) | Entity-resolution phase | domain-engineer, entity-resolution-engineer |
| Minor findings 5, 6, 7 of review 12 (S3 input path form, contentHash on venues/institutions/topics/links, unrecorded sub-record drops) | Later Hadoop work | hadoop-engineer |
| Output committer version, S3A commit, jar provenance beyond the commit hash | Infrastructure phase | infra-engineer, build-engineer |

Source: the human's message in session, 2026-11-15.
