# Phase 5 rulings 12 (human, during labelling; recorded by orchestrator)

1. **What starts now.** Start post-labelling steps (a) and (b) now, in parallel with the human's labelling.
   - (a) The entity-resolution repairs.
   - (b) The configurable adjudication client.
2. **Gold directory is closed to agents.** No agent reads, writes, or regenerates anything under `modules/entity-resolution/gold/` while the human labels. Tests use their own fixtures.
3. **sbt rules.**
   - One sbt process at a time.
   - Agents run narrow tasks only.
   - The orchestrator then runs the full check.
4. **No real API calls.** No real API call runs.
5. **Waiting steps.** Steps (d) and (e) wait until the human reports that labelling is done.
   - (d) The label join and the gold-set evaluation.
   - (e) The phase-close batch.
6. **Do not commit.**

## Orchestrator sequencing

Because only one sbt runs at a time, the steps run one after another, in this order:

| Order | Work order | Owner | Step | Scope |
|---|---|---|---|---|
| 1 | 26 | `entity-resolution-engineer` | (a) | The repairs. |
| 2 | 27 | `domain-engineer` | (b) | Adjudication-provider configuration keys in `core`. |
| 3 | 28 | `build-engineer` | (b) | Pinned Anthropic Java SDK dependency, including its Bedrock backend, for `entityResolution`, kept out of the Hadoop job jar. |
| 4 | 29 | `entity-resolution-engineer` | (b) | Provider clients behind the existing `Adjudicator` interface, with a hard call limit and a per-run cost estimate. Tests use no network. |
| 5 | — | orchestrator | — | Full check. |
| 6 | — | `code-reviewer` | — | Review. |

## Security gate

Step (b) adds outbound network access and API-key authentication. Under the escalation table (security change), the human reviews the diff before any real call is run.
