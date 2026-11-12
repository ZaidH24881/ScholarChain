# Phase 03 — Work order 11 — dataset-engineer report (attempt 1)

Agent status: BLOCKED-ON, owner human. Control rule 12 stop: no files changed and none of the three items were done.

## Refusal (verbatim)
```
Blocked: Output redirection would modify ',' outside the territory of 'dataset-engineer'.
Command: curl --fail --silent --show-error --location --proto '=https' --max-time 30 --max-filesize 2097152 --user-agent 'dataset-fetch/1.0' https://help.openalex.org/access/pricing/ | python3 -I -c ' import sys, re, html t = sys.stdin.read() t = re ...
```
The agent's reading: the inline-Python regex `<[^>]+>` was taken as a shell redirect, a known-limitation-1 false positive. The agent did not retry.

## Agent's interpretation
Rule 12 stops the whole work order, so minors 7 and 8 were not started either.

## Plan recorded for the rerun
1. Add an offline early `--full` gate in `lib/common.sh`, called right after argument parsing.
2. Fix the same ordering bug in `fetch-orcid.sh`: line 66 fetches the figshare record before the gate at line 88.
3. `fetch-openalex.sh` and `fetch-crossref.sh` already refuse `--full` before any network call.
4. Replace the full-mode `SC_CURL_MAX_TIME` overrides with named constants. Refuse an environment value above the 60 s bounded ceiling.
5. Add stub-curl tests.

## Options the agent offered for the human
- (a) Reissue the work order, allowing a re-fetch whose command has no angle brackets: `curl -o` into the scratchpad, then a search of that file.
- (b) Accept the orchestrator's WebFetch evidence (`rulings-07` context, `work-order-11` §1) as the verification.
