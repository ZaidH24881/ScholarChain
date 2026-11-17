# Phase 5, work order 25: add the "same work" ruling to LABELING-GUIDE.md (guide only)

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-16
- **Authority:** rulings-11 item 2
- **Territory:** edit exactly one file, `modules/entity-resolution/gold/LABELING-GUIDE.md`.

## Hard limits

- **Queue v4 is frozen.** Do not write, regenerate, or touch these files:
  - `review-queue-v4.tsv`
  - `review-queue-v4.labeling.tsv`
  - `review-queue-v4.provenance.json`
  - any v1, v2, or v3 file
- Do not run the generator, and do not run any sbt command. This work order changes only Markdown.
- Change no Scala source, test, resource, or other file.
- Use the Read and Edit tools only. You may run a single read-only `ls` of `modules/entity-resolution/gold`. Run no other commands.
- If a hook, permission rule, or the classifier refuses anything, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. A transient "classifier gave no verdict" is not a refusal; you may retry once, unchanged.
- Do not commit.

## Required change

Read `docs/agent-runs/phase-05/rulings-10.md` (item 2), `docs/agent-runs/phase-05/rulings-11.md` (item 2), and the current `LABELING-GUIDE.md`. Then update the guide's definition of "same work" so it states the human ruling. Neutral rewording is allowed only if it keeps every element of the ruling:

- **"Same work"** means the same publication in different versions. Examples:
  - a preprint and its published version;
  - duplicate records of one publication.
- **Distinct publications are different works**, including:
  - same-titled panel statements by different authors;
  - same-titled papers with different author lists, unless the evidence shows one publication with a recording error;
  - a short or late-breaking paper versus its later full paper;
  - a conference paper versus its extended journal version (rulings-10, still in force).

The wording must be neutral:

- Do not say how the pipeline is expected to decide.
- Do not point to identifiers or scores as the answer.
- Keep `unsure` plus notes for cases the evidence cannot settle.

Do not change any other section of the guide, except to remove text that now contradicts the ruling.

## Done criteria

- Only `LABELING-GUIDE.md` changed.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`. The stop hook counts `modules/**` as source, and the orchestrator will run the full check.
- Quote the final text of the "same work" section in the report.
- `COMMANDS RUN` lists every tool call.
