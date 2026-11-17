# Phase 5, work order 15: report record (orchestrator)

- **Agent:** `hadoop-engineer`
- **Agent status:** `BLOCKED-ON`. A guard refused a search and the agent stopped before editing anything. No files changed and no sbt was run.

## Refusal (verbatim)

```
PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: ScholarChain policy BLOCKED this action.
Blocked: Executing 'modules/hadoop/src/main/scala/scholarchain/hadoop/normalize/builders.scala' is denied: it is not an approved script location.
Command: rg -n -e "def work" -e "Left\(" /Users/zaidhaidry/ScholarChain/modules/hadoop/src/main/scala/scholarchain/hadoop/normalize/Builders.scala
```

- **Cause:** the agent's own mistake. The work order forbids `(` in search patterns, and the pattern contained `Left\(`.
- **Same family as before:** this is the same false-positive family as the work order 10 refusal (rulings-05 item 1).
- **Incomplete step:** the intent left unfinished was reading the failure points of `RecordBuilders.work` in `Builders.scala`. That is possible with the Read tool.
- **Process deviation:** the agent ran two non-search commands in addition to reads, which goes beyond the plain read-only set:
  - `shasum -a 256` on the committed DTD;
  - `ls -R`.

  Both are read-only.

## Findings from reading (agent-reported)

### DTD, encoding, and entities

**No production change is needed.**

- **Scanner:** `DblpRecordScanner` scans bytes for record start tags and never loads the external DTD. The slice header matches the committed excerpt header.
- **Encoding:** the charset comes from the XML declaration (ISO-8859-1).
- **Entities:** named entities come from `PipelineInputs.dblpDtd`. `DblpEntities.fromDtd` turns them into an internal subset, with external entities disabled, so nothing is fetched over the network.
- **DTD identity:** the committed `datasets/samples/dblp/dblp-2023-06-28.dtd` has sha256 `03ec35cb…897d`, which is the same as the DTD next to the slice. The plan is to keep the committed DTD and refuse an input whose DOCTYPE names a different DTD file.

### Planned design (not implemented)

- **Argument parsing:** a pure function, `parseArgs`.
- **Input checks:** the input must be an existing regular file, outside the repository after resolving its real path.
- **Hashing:** a bounded, streaming sha256 of the input.
- **Run provenance:** inputs are recorded as `external:dblp/<name>#sha256=<hex>`.
- **Known gap:** reject records for an external file would still carry its absolute URI. The cause is the `TaskSettings.recordedPath` fallback at `Settings.scala:147-152`, which is production code. The agent would report this rather than change it.

### Filter inventory (partial)

| # | Filter | Where | Effect |
|---|---|---|---|
| 1 | Record type, `hadoop.dblp.record-types = ["article", "inproceedings"]` (conf:155, file only) | `NormalizeJobs.scala:112-114` | Of the slice's 85,636 records, only 5,418 (3 article plus 5,415 inproceedings) stay in scope. The other 80,218 are counted `DBLP_FILTERED_BY_RECORD_TYPE`. This matches the Phase 4 ruling "DBLP record types stay article and inproceedings". |
| 2 | `www` "Home Page" records | n/a | Skipped. The slice has none. |
| 3 | Malformed XML | n/a | Rejected. No configuration key. |
| 4 | Missing or malformed key | n/a | Rejected. No configuration key. |
| 5 | Missing title, or a title with no letters or digits | n/a | Rejected. No configuration key. |
| 6 | Malformed year | n/a | Rejected. A missing year is allowed. |
| 7 | Year range | n/a | **No year-range filter in Hadoop.** The graph window 2015-2026 is Spark configuration. |
| 8 | Invalid author name | n/a | Rejects the whole record. |
| 9 | Invalid ORCID | n/a | The ORCID is dropped; the record is kept. |
| 10 | Duplicate source keys | n/a | Deduplicated. |
| 11 | Venue | n/a | **No venue filter in Hadoop.** |
| 12 | Missing blocking key | n/a | Counted `MISSING_KEY` and `OUT_OF_SCOPE`. |
| 13 | `max-block-size = 1000` with `SPLIT` | n/a | Blocks are split, not dropped. Cross-sub-block pairs are counted. Sub-blocks of size 1 are not written. |
| 14 | Same-entity-ID pairs | J05 | Skipped. |
| 15 | Teams | n/a | `oversize-team-threshold = 100` is reporting only. Teams of size 1 produce no pairs. |
| 16 | Failure points in `RecordBuilders.work` | `Builders.scala` | Not yet checked. This is the refused step. |

## Evidence note

`human-xmllint-slice.txt` is empty. That is consistent with `xmllint --noout --valid` succeeding, since it prints nothing when there are no errors.
