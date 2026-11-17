Rulings on work order 08:

Yes, send work orders 06–08 to code-reviewer now.
The verifyJdkGuard step in the check alias is accepted. At phase close, factory-engineer updates CLAUDE.md and docs/agents.md to describe what sbt check runs, in one constitutional batch with item 4.
Yes, send the domain-engineer repair now: the three minor review findings, plus every integer setting that still accepts decimals (for example config-version = 1.5). Narrow sbt tasks only; then you run the full sbt check.
Phase-close factory-engineer batch (record now, do at phase close): the SubagentStop hook must not start sbt while another sbt is already running (refuse the stop, or wait for that run’s result, rather than launching a second); role-file tool lists matched to the tools agents actually have; the sbt check description from item 2.
Data is ready: a bounded DBLP slice (8 MiB, snapshot 2026-11-01, size verified) is at ~/scholarchain-data/dblp/snapshot_date=2026-11-01/. It has 2,443 inproceedings, 1 article, and 8,993 incollection records (docs/agent-runs/phase-05/human-dblp-slice-types.txt). After the domain-engineer repair passes the full check, run the local pipeline on this slice (output under target/) and report researcher and work candidate counts, noting whether any year or venue filter reduced them. If researcher pairs are at least 250, re-issue work order 01 with the standing instructions. OpenAlex is still pending.
One sbt at a time. Do not commit.
