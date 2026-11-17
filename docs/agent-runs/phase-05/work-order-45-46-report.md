# Phase 5, work orders 45 and 46: er-v3 adopted (orchestrator record)

## Work order 45 (`domain-engineer`)

- **Config.** `entity-resolution.policy-version = "er-v3"`. Updated in the reference config, the no-hadoop test config, and the two default-value assertions.
- **Unchanged.** Wire samples and fixtures that carry `er-v1` only as a provenance value. `config-version` stays 1.
- **Hadoop is not affected.** Hadoop's record policy version is composed only of the rbk, wbk, rft, and wft versions plus the code version, none of which changed.
- **Narrow checks.** `core/test` 420/420, `hadoop/test` 118/118, formatting clean.

## Work order 46 (`entity-resolution-engineer`)

### Policy

- **Default.** `ScoringPolicy.Version = "er-v3"` is the default policy.
- **Homonym rules and features removed.**
  - `DBLP_HOMONYM_DISTINCT` and `DBLP_PERSON_KEY_EQUAL` never fire.
  - The homonym features are left out of er-v3 decisions: no score term, and not in the feature map.
  - They stay in the Hadoop candidate (`rft-v2`).
  - No feature-set or key-set version was bumped. The Hadoop run ID is unchanged.
- **Weight.** The −4.0 `name.homonym_conflict` weight now lives only in the er-v2 evaluation variant.
- **er-v2 is still reproducible.** `--predictions redecide --policy-variant er-v2` reproduces work order 43's pinned fingerprint `c5172a17…8cd8` byte for byte.
- **Ablation variant retired.** er-v3 reproduces the ablation's fingerprint `19bd32fa…b44b`; only the label differs.
- **Production paths.** `ReviewQueueMain` and `AdjudicationMain` decide under er-v3 only. A config that names er-v2 is refused.

### Reuse of v2 decisions

New flag: `--adjudication-reuse-policy er-v2`, used with `--predictions redecide` and the four adjudication flags.

A v2 decision is reused only when all of these hold:

- the pair is eligible under er-v3;
- model, prompt, and policy all match the flags;
- the content hash equals the input hash of the er-v3 request, with only the request's `policyVersion` label set to `er-v2`.

**Interpretation flagged for the human.** The request JSON includes `policyVersion`, so a strict hash of the er-v3 request can never match. The agent substitutes that one label, which rulings-22 allows ("the policy-version difference is allowed and recorded"). Everything else must match exactly, including `score`. The model did see `"policyVersion":"er-v2"` in its evidence.

**Counts reported:**

| Counter | Meaning |
|---|---|
| `reused` (accept / reject / abstain) | decisions reused |
| `evidence_mismatch` | evidence differs |
| `key_mismatch` | model, prompt, or policy differs |
| `failed` | — |
| `no_decision` | no v2 decision exists |
| `no_matching_decision` | — |
| `ineligible_ignored` | pair not eligible under er-v3 |

Output lines: `ADJUDICATION_REUSE … reused_across_policy=er-v2->er-v3`.

### Narrow checks

- `entityResolution/test` 293/293, `hadoop/test` 118/118, formatting clean.

### Deviations (not refused)

- `rg` called with extra flags (`-i`, `-e`, `-l`, `--`, `-A4` with a quoted pattern).
- Two `find -name` glob calls that zsh rejected, so they did not run.
- One quoted `testOnly` call.

## Orchestrator full `sbt -batch check` (run alone)

| Suite | Passed | Failed |
|---|---|---|
| core | 420 | 0 |
| entityResolution | 293 | 0 |
| hadoop | 118 | 0 |
| contracts | 4 | 0 |
| adversarial | 47 | 0 |

`markTestRun` updated. Work orders 45 and 46 are accepted on the test gate.
