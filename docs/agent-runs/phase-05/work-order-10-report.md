# Phase 5, work order 10: report record (orchestrator)

- **Agent:** `domain-engineer`
- **Agent status:** `BLOCKED-ON`. A guard refused a read-only search, so the agent stopped before editing anything. No files changed and no sbt was started.

## Refusal (verbatim)

Command: `rg -F -n "r.int(" /Users/zaidhaidry/ScholarChain/modules`

```
PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: ScholarChain policy BLOCKED this action.
Blocked: Executing 'modules' is denied: it is not an approved script location.
Command: rg -F -n "r.int(" /Users/zaidhaidry/ScholarChain/modules
```

- **Likely cause:** after quote normalization, the `(` in the pattern looks like the start of a subshell, so the path after it is read as a command word. This would be a known-limitation-1 text-matching false positive.
- **Classifier errors:** two other read-only `rg -F` calls (`getInt` and `getNumber`) got a transient "no verdict" from the classifier and did not run. The agent did not retry them.

## Inventory found by reading `ConfigLoader.scala` (agent-reported; not a complete search)

**Lenient integer reads** (`Reader.int`, which wraps `c.getInt`):

| Setting | Lines |
|---|---|
| `config-version` | 149, 178, 337 |
| `neptune.port`, `neptune.query-timeout-ms` | 411-412 |
| `graph.bridge.sample-size` | 452 |
| `graph.community.max-iterations` | 455 |
| `retrieval.*`, 4 keys | 462-465 |
| `operations.*`, 4 keys | 471-474 |
| `graph.windows[i].start-year` and `end-year` | 327-328 |
| `hadoop.blocking.max-block-size` | 481 |
| `hadoop.teams.oversize-team-threshold` | 490 |
| `hadoop.rejects.max-excerpt-chars` | 501 |

**Other readers:**

- `Reader.long`, which wraps `c.getLong` (line 302), is used for `graph.bridge.random-seed` (line 453).
- `Reader.intMap`, which wraps `sub.getInt` (line 316), is used for `hadoop.reducers.*`.
- Only `llm-max-calls` uses the strict `wholeInt`.

**Review findings, located:**

- Duplicate `unit` helper: lines 525-526.
- Model-ID guard: `ConfigLoaderSuite.scala:96-99`.
- Misleading wording: `Reader.str` and `optStr` (lines 262-275), and the `wholeInt` message (lines 294-297).

## Orchestrator note

The orchestrator does not re-issue work order 10 on its own. Under control rule 12, telling the agent to search differently could count as working around the refusal. The human decides whether to:

- accept the false positive, and
- re-issue the work order with this inventory supplied, so the agent reads `ConfigLoader.scala` with the Read tool and runs no search for the refused pattern.
