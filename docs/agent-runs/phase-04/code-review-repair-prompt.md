Rulings on work order 12 (one repair round; then only true majors get another):

Major 1: fix now. domain-engineer adds a work-topic link record (work ID, topic ID, score if present, provenance); hadoop-engineer maps and exports it, with a counter. ORCID/OpenAlex profile names are a carry-over to the entity-resolution phase, recorded as a known loss.
Major 2: fix now. build-engineer embeds the git commit hash into the job jar manifest; hadoop-engineer derives the run ID from the run manifest including the commit hash, the hadoop and entity-resolution policy and key-set versions, and the config; the policy version on records reflects the real version. Add a test that changing any of these changes the run ID.
Major 3: fix now. hadoop-engineer makes blocking and feature construction stream (for example with a secondary sort), never holding a whole block or full work records for every pair in memory; add a test with a large synthetic common-name block under a small fixed heap.
Major 4: fix now. infra-engineer defaults the smoke config path to a location outside the repository and documents it; build-engineer adds a gitignore entry for local *.dev.conf files.
Minors fixed now: the invisible bidi characters in UnicodeAdversarialSuite (use escapes), the DBLP venue-type bug, and the old version strings in all suites and docs. All other minors are carry-overs.
The {A,B,B} counter change is accepted; the double count was the bug. The homonym formatting-character change is accepted; add a test.
EMR risks (output committer, S3A commit, jar provenance beyond the commit hash) are carry-overs to the infrastructure phase.
I ran bash -n on the smoke script myself: docs/agent-runs/phase-04/human-bash-n-smoke-script.txt.
Every work order: use Read, Grep, and Glob for reading and searching; Bash only for sbt, in the foreground with the maximum timeout; never background sbt; stop on any refusal. Then run sbt check and the local bounded pipeline yourself, then a fresh code-reviewer re-review scoped to these items. Do not commit.
