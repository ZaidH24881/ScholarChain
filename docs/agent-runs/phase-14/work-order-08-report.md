# Work order 08 report: storage-engineer (final report, saved by the orchestrator; command list summarized, golden values verbatim)

STATUS: BLOCKED-ON (orchestrator: full check; package.sh golden cross-check)
OWNER: storage-engineer

FILES CREATED: `modules/storage/src/main/scala/scholarchain/storage/local/DataIndexVerifier.scala`; `modules/storage/src/test/scala/scholarchain/storage/DataIndexVerifierSuite.scala` (17 tests).
FILES MODIFIED: `StorageError.scala` (enum `DataIndexFault`: BAD_JSON, BAD_SCHEMA, UNSAFE_PATH, MISSING_FILE, EXTRA_FILE, SIZE_MISMATCH, SHA256_MISMATCH, LOAD_MANIFEST_MISMATCH, RUN_ID_MISMATCH, OUT_OF_BOUNDS, IO; case `StorageError.DataIndexRefused(path, fault, detail)`, final, not retryable; message `data index refused <path> (<FAULT>): <detail>`); `RuntimeTables.scala` (`lookupByTarget` scaladoc names GSI `entity-link-by-target`; reformatted).

API: `DataIndexVerifier(maxFiles: Int, maxTotalBytes: Long, maxIndexBytes: Long = 128 MiB, maxManifestBytes: Long = 16 MiB).verify(dataRoot: Path): Either[StorageError, VerifiedDataRoot]`; `VerifiedDataRoot(dataRoot, runId, runRoot, storeRoot, erRoot, dataIndexSha256, loadManifestSha256, fileCount, totalBytes)`; `DataIndexVerifier.PackageMaxFiles = 200000`, `PackageMaxTotalBytes = 4 GiB`; `DataIndex.parse/render/loadManifestText/loadManifestSha256/pathError/isLoadManifest/sha256Hex`. Services logs `e.message` (no file content; untrusted paths escaped and cut at 200 chars).

Check order: bounds; data root real dir; index regular, not a link, within bound; strict UTF-8 JSON; exact schema and key order; safe paths; strict byte-order sort, no duplicates; canonical re-render equals bytes; count and byte bounds; at least one load manifest; loadManifestSha256 recomputes; run manifest indexed; run/, store/, er/ real dirs; every indexed path component exists, no symlink anywhere (stricter than the order), regular file of indexed size; full walk, anything unindexed is EXTRA_FILE (only top-level data-index.json exempt); streamed sha256 (1 MiB); run ids: `RunId.derive(run/_run-manifest.json .manifest)` and every load manifest's `provenance.runId` equal the index runId.
Path rule: printable ASCII, no backslash or `"`, relative, no empty/`.`/`..` segment, no leading `-`, segments `[A-Za-z0-9._=+@%,-]+`, at most 1024 chars, not `data-index.json`, under run/, store/ or er/.
Addendum: recipe covers every non-dot direct-child `run/export/manifests/*.json` (four in the real run); canonical form = `jq -c`; `.crc` and `_SUCCESS` indexed; `LocalRuntime.open` reads nothing outside the baked subsets (LocalRuntime.scala:178-191, 245-306; LocalErDecisions.scala:105-166; LocalStandIn.scala:120,170,251,317,354,495); `_run-summary.json`, `export/load/s3-vectors/**`, `s3.json`, `s3-vectors.json` baked but unread by open; embedding cache and work never read by open.

## Golden values
Fixture data root `data/`, 10 ASCII files:
| path | bytes | content |
|---|---|---|
| `er/_decision-manifest.json` | 16 | `{"decisions":1}\n` |
| `er/researcher-decisions/part-00000.jsonl` | 3 | `{}\n` |
| `run/_run-manifest.json` | 164 | `{"manifest":{"schemaVersion":"run-manifest-v1","jobName":"spark-graph","codeVersion":"abc123","configVersion":1,"inputs":["in"],"parameters":{},"nonce":"nonce-1"}}\n` |
| `run/export/manifests/.neptune.json.crc` | 4 | `crc\n` |
| `run/export/manifests/dynamodb.json` | 84 | `{"target":"DYNAMODB","provenance":{"runId":"run-6394382d0df697dbc0d0884225a702c1"}}\n` |
| `run/export/manifests/neptune.json` | 83 | `{"target":"NEPTUNE","provenance":{"runId":"run-6394382d0df697dbc0d0884225a702c1"}}\n` |
| `run/export/manifests/s3-vectors.json` | 86 | `{"target":"S3_VECTORS","provenance":{"runId":"run-6394382d0df697dbc0d0884225a702c1"}}\n` |
| `run/export/neptune/nodes/researcher/_SUCCESS` | 0 | empty |
| `run/export/neptune/nodes/researcher/part-00000.csv` | 16 | `~id,name\nr1,Ada\n` |
| `store/STANDIN.txt` | 8 | `standin\n` |

runId `run-6394382d0df697dbc0d0884225a702c1`; file_count 10; total_bytes 464; loadManifestSha256 `397dd5395544df901f44456c729a6324c893d0c3fb8ededeffa33149f6de6d02` (sha256 of the three lines `34045356115aeb440b60b9c0c5d2a5953500fb99c6cd1a3dbb730a14f49c2d8f  run/export/manifests/dynamodb.json`, `beae28f35d6b529a0da3c53de2e4b9a552a53d80515ded893534fef4aaaec7a3  run/export/manifests/neptune.json`, `9494fa5c228d1bd16cf3c65438142775fb69342b46459e0ed0bc339af3bbd162  run/export/manifests/s3-vectors.json`); dataIndexSha256 `0f5938c1e1060f7ceb0b481bd2ff726d3aa16c027fd8c5bc7161081e725eac8b`; data-index.json 1509 bytes, one line plus LF:
```
{"schemaVersion":"scholarchain-data-index-v1","runId":"run-6394382d0df697dbc0d0884225a702c1","loadManifestSha256":"397dd5395544df901f44456c729a6324c893d0c3fb8ededeffa33149f6de6d02","files":[{"path":"er/_decision-manifest.json","size":16,"sha256":"1eefc427befa004e6a864ce36e856ad86838a12b85bad6ced2193abd462993bc"},{"path":"er/researcher-decisions/part-00000.jsonl","size":3,"sha256":"ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"},{"path":"run/_run-manifest.json","size":164,"sha256":"287fa6299d62eb9b41d4dbd6fd118a3ab0f9456bd50aeaabc5f5971b368c3473"},{"path":"run/export/manifests/.neptune.json.crc","size":4,"sha256":"4a3a77c155901bcfea2cd78b92435873d5f7b3b8359e67ad8285dfabfc88119d"},{"path":"run/export/manifests/dynamodb.json","size":84,"sha256":"34045356115aeb440b60b9c0c5d2a5953500fb99c6cd1a3dbb730a14f49c2d8f"},{"path":"run/export/manifests/neptune.json","size":83,"sha256":"beae28f35d6b529a0da3c53de2e4b9a552a53d80515ded893534fef4aaaec7a3"},{"path":"run/export/manifests/s3-vectors.json","size":86,"sha256":"9494fa5c228d1bd16cf3c65438142775fb69342b46459e0ed0bc339af3bbd162"},{"path":"run/export/neptune/nodes/researcher/_SUCCESS","size":0,"sha256":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"},{"path":"run/export/neptune/nodes/researcher/part-00000.csv","size":16,"sha256":"78d10d88098a0edb888ed62d0a18bd780620b8d73f40cf553bada07993adff5a"},{"path":"store/STANDIN.txt","size":8,"sha256":"65019116c933294c351a8cd3c4546a26af2f93212bf717e5667033dfdb16936d"}]}
```
A copy of the tree was left in the session scratchpad (`golden/`). The golden tree is not a full Spark run; it exercises the verifier, not `LocalRuntime.open`.

COMMANDS RUN: 69 steps. Step 62 `sbt -batch storage/scalafmtAll` exit 1 ("unclosed comment": a slash-star in scaladoc), fixed at 64; step 66 one own test expectation wrong, fixed; final `sbt -batch storage/scalafmtAll storage/scalafmtCheckAll` success; final `sbt -batch storage/test` "Passed: Total 229, Failed 0, Errors 0, Passed 228, Skipped 1" (AwsLive suites show as disabled, not failures).
The orchestrator's earlier stop-hook check (23:13) caught the unclosed-comment state mid-work; superseded by the agent's later fix.

ASSUMPTIONS: symlinks refused even inside the root; byte-identical canonical render; run ids from the derive of `_run-manifest.json` and every manifest's provenance; run manifest and at least one load manifest required.
RISKS: bounds are constructor parameters, not core keys (services passes the PackageMax constants); hashing about 390 MB adds a few seconds; TOCTOU accepted (read-only image).

## Round 2 (storage-engineer, package.sh golden fixture)
Only `DataIndexVerifierSuite.scala` changed: new test "the exact package.sh-produced tree and index pass with package.sh's values" (14-file tree built in the test temp dir; the 2000-byte index from work-order-12-report.md as a fixed string; asserts pass, runId, loadManifestSha256 `397dd539...`, dataIndexSha256 `e53e6ecf5cfb254b610416c04449ccd8bf969d939e43647373806fd240b92811`, fileCount 14, totalBytes 475; Scala parse-then-render equals the package.sh bytes). First golden test kept. `sbt -batch storage/scalafmtAll` success; `storage/scalafmtCheckAll` success; `sbt -batch storage/test` "Passed: Total 230, Failed 0, Errors 0, Passed 229, Skipped 1".

## Orchestrator note on the cross-check
The golden tree lacks files that package.sh's data-select requires (`_run-summary.json`, `store/kv/`, `store/vectors/`, `export/load/**`), so package.sh cannot be run on it directly. Cross-check route: infra-engineer (an executor of package.sh) runs `--data-index-only` on an augmented copy; storage-engineer then adds the package.sh-produced tree and index as a second golden fixture that the verifier must accept.
