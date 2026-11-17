# Phase 5, work order 25: report record (orchestrator)

- **Agent:** `entity-resolution-engineer`
- **Agent status:** `BLOCKED-ON` (owner: orchestrator, full check pending). There were no refusals.
- **File changed:** only `modules/entity-resolution/gold/LABELING-GUIDE.md`, in its "Definition of "same work"" section.
- **Files not touched:** the queue files for v1 to v4, the generator, and all code, tests, and resources.
- **Tool calls:** the agent used Read and Edit only.

## Final section text (verbatim, from the agent report)

```
## Definition of "same work"

For this gold set (rulings-10 item 2, rulings-11 item 2):

- **Same work** means the same publication in different versions. For example:
  - a preprint and its published version;
  - duplicate records of one publication.
- **Distinct publications are different works.** This includes:
  - same-titled panel statements by different authors;
  - same-titled papers with different author lists, unless the evidence shows one publication
    with a recording error;
  - a short or late-breaking paper versus its later full paper;
  - a conference paper versus its extended journal version.

When the evidence and your checks cannot settle which of these a pair is, label it `unsure` and
say in `notes` what you checked and what remained open.

Label work pairs by this definition. For researcher pairs the question is only whether the two
mentions are one person; the definition matters there only when you need to decide whether two
mentions are on one work.
```

## Orchestrator full `sbt -batch check`

The orchestrator was the only sbt process running. Every suite passed and `markTestRun` updated the test marker.

| Suite | Passed | Failed |
|---|---|---|
| core | 391 | 0 |
| entityResolution | 193 | 0 |
| adversarial | 47 | 0 |
| contracts | 4 | 0 |
| hadoop | 118 | 0 |

**Result:** work order 25 is accepted. The guide is ready for labelling.
