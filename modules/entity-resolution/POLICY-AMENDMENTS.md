# Entity-resolution match policy amendments

Owner: `entity-resolution-engineer`. The code is authoritative: `policy/MatchPolicy.scala`,
`policy/ScoringPolicy.scala`, `policy/GenericTitles.scala`, `policy/SupplementaryFeatures.scala`.
This file records each amendment, its authority, and what it changes.

## er-v4 (2026-11-20, Phase 11 human rulings 1 and 2; work order 28)

Policy version `er-v3` becomes `er-v4`. Supplementary feature set `sfx-v3` becomes `sfx-v4`.
Generic-title list `gtl-v1` is new. Thresholds, weights, bias, the Hadoop feature sets
(`rft-v2`, `wft-v2`), and the blocking key sets (`rbk-v2`, `wbk-v2`) are unchanged, so the Hadoop
run identity is unchanged. The `er-v2` reproduction variant applies neither amendment.

Activation needs `entity-resolution.policy-version = "er-v4"` in the packaged core configuration
(`modules/core/src/main/resources/scholarchain-reference.conf`, owner `domain-engineer`). Until then
the policy refuses the packaged `er-v3` configuration, so no decision can carry the wrong label.

### Ruling 1: generic or boilerplate titles (review finding B02-1)

A work title is generic when its folded form equals an entry of the `gtl-v1` list. The list
(display form; matching is on the whole folded title, case and punctuation ignored):

Editorial; Guest Editorial; Editorial Note; Editor's Note; Editors' Note; From the Editor;
Letter from the Editor; Guest Editors' Introduction; Introduction to the Special Issue; Preface;
Foreword; Introduction; Front Matter; Frontmatter; Back Matter; Erratum; Errata; Corrigendum;
Correction; Addendum; Retraction; Retraction Notice; In Memoriam; Obituary;
Message from the Chairs; Message from the Chair; Message from the General Chair;
Message from the General Chairs; Message from the Program Chair; Message from the Program Chairs;
Message from the Program Committee Chairs; Message from the Conference Chairs; Welcome Message;
Table of Contents; Contents; Author Index; Subject Index; Index; Reviewers; List of Reviewers;
Acknowledgment to Reviewers; Acknowledgement to Reviewers; Editorial Board; Committees;
Organizing Committee; Program Committee; Title Page; Copyright Page; Call for Papers; Announcement;
Announcements; Keynote; Keynote Address; Invited Talk; Panel.

When either title of a work pair is generic, title evidence never merges the pair:

- DOI equality merges it (exact-ID path, unchanged). A DOI disagreement rejects it (unchanged).
- Venue + year + key agreement merges it: rule `GENERIC_TITLE_VENUE_YEAR_KEY_EQUAL` (same venue
  ID, same year, and the same non-blank source record key within one source dataset, for DBLP the
  DBLP key). Page numbers are not in the core `WorkRecord` contract, so page agreement cannot be
  checked; adding it needs a `domain-engineer` contract change and a `hadoop-engineer` normalizer
  change.
- Otherwise rule `GENERIC_TITLE_NO_MERGE` blocks the merge: a score in the accept band or the LLM
  band becomes UNRESOLVED with confidence 0 and is never sent to the LLM. A score in the reject or
  unresolved band keeps its outcome.

`WORK_TITLE_YEAR_AUTHORS_EQUAL` now fires only when the generic-title indicator is present and 0.
The indicator is computed from both work records (`SupplementaryFeatures.workRecords`); every
production path reads the records through `ReviewQueueMain.supplementary`. A caller that does not
read the records gets no indicator, so the deterministic title rule never fires for it.

### Ruling 2: weak coauthor evidence (review finding B02-2)

Every coauthor identity in `rft-v2` is a `surname|firstInitial` key, so a shared coauthor is only a
name collision. When a researcher pair shares a coauthor key and has no independent signal (a
shared affiliation ID, the same venue, or a shared researcher ID), the coauthor terms
(`context.shared_coauthor_count`, `context.coauthor_jaccard`) contribute 0 to the score and the
decision names `COAUTHOR_COLLISION_UNCORROBORATED` in `rulesFired`. A collision on its own therefore
cannot push a pair over any threshold. `rft-v2` has no resolved coauthor ID and no topic feature, so
neither can serve as the independent signal.

Disclosed limitation: ruling 2 lists venue overlap as an independent signal. The review's headline
case ("Wei Wang 0001" and "Wei Wang 0003", one `zhang|y` collision, both at `conf/cvpr`) shares its
venue, so the gate does not apply and it stays ACCEPTED (score 0.986). The same case without the
shared venue is no longer ACCEPTED (score 0.825, LLM band). Whether a bare same-venue match should
count as a signal is carried forward for human decision and Phase 16 gold-set measurement.
