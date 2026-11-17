Your "same work" ruling is now in LABELING-GUIDE.md and the full check passes,
  so you can start labeling. Please read the new section once before you begin.

  What changed: work order 25 touched only the guide's "Definition of "same work""
  section. No queue file (v1–v4), generator, code or test was changed, and the
  agent used only Read and Edit. The new section says:
                                          
  ▎ - Same work means the same publication in different versions. For example:
  ▎   - a preprint and its published version;
  ▎   - duplicate records of one publication.
  ▎ - Distinct publications are different works. This includes:
  ▎   - same-titled panel statements by different authors;
  ▎   - same-titled papers with different author lists, unless the evidence shows
  ▎ one publication with a recording error;
  ▎   - a short or late-breaking paper versus its later full paper;
  ▎   - a conference paper versus its extended journal version.
  ▎
  ▎ When the evidence and your checks cannot settle which of these a pair is,
  ▎ label it unsure and say in notes what you checked and what remained open.
  ▎
  ▎ Label work pairs by this definition. For researcher pairs the question is only
  ▎ whether the two mentions are one person; the definition matters there only
  ▎ when you need to decide whether two mentions are on one work.

  Full check: I ran sbt check as the only sbt process. Every suite passed (core
  391, entity-resolution 193, adversarial 47, contracts 4, hadoop 118) and the
  test marker was updated.

  Your next steps:
  1. Label modules/entity-resolution/gold/review-queue-v4.labeling.tsv. Use only
     same, different or unsure in the label column, and edit only the label and
     notes cells. The join refuses any change to an evidence cell.
     a. entity-resolution-engineer fixes the per-split weights, adds checksum
        checks to LabelJoin, refuses to regenerate a frozen queue, and adds tests
        that pin the expected pair IDs.
     b. The configurable Bedrock or Anthropic adjudication client, with a hard
        call limit and a cost estimate per run. build-engineer handles the
        dependency and domain-engineer the config keys. No call runs until you set
        the key and approve the cost estimate.
     c. The full check.
     d. The label join and the weighted gold-set evaluation on the test split.
     e. The phase-close batch for factory-engineer.

  The record is in docs/agent-runs/phase-05/work-order-25-report.md. No agents or
  sbt are running, and nothing has been committed.

  STATUS: BLOCKED-ON (owner: human; label the frozen queue v4)
