# Work order 38: code-reviewer, round 6 (cycle 2 source diff since 95a4aca)

Read common-rules.md, human-rulings.md (P15-R19 to R21), review-report.md, and reports 35, 35b, 37 and 40. Review by reading only; read each file in full where you can. Grep over infra/terraform needs a named file or a glob that excludes state.

Files: infra/terraform/modules/network/main.tf, infra/terraform/tests/emr-security-groups.tftest.hcl, infra/terraform/docs/infra-design.md (section 3.4 end, section 4 chain); experiments/scripts/derive.py, experiments/README.md. Module source under modules/ is unchanged since 95a4aca (check-03 covers it).

Check:
1. EMR SG: are the 9 rules exactly the ones needed; is the source or destination right for each (primary, core, service-access; which group owns the endpoint); egress direction to the endpoint plus its ingress; S3 all-TCP to the prefix list only (justification present); no cidr, no 0.0.0.0/0; ignore_changes kept; nothing that replaces or updates the existing groups; description changes none; tag requirement for EMR managed policies. Does a rule duplicate one that EMR adds (InvalidPermission.Duplicate)? What else would stop exp-a-hadoop-002 at cluster creation that nobody has checked (IAM for the EMR service role with custom SGs; service-access needing egress or ingress on the endpoint; DNS settings on the VPC; NAT; the leftover endpoint from 001 blocking or duplicating)? Say what is checked by reading and what is not.
2. The tftest: exact sets; each rule removal fails; no weakened assert; mock provider correctness; overlaps with existing tests.
3. derive.py F1 and F2 against the WO 37 text and D's raw shapes; the clamp flag; no shifted column or slice (check every `scale_f[...]` and header use); self-test cases fail on old code (by reading); no other user of the poll rows changes; results unchanged for shapes without ts_end.
4. README and infra-design claims: no unproven result, no change that contradicts a ruling.
5. Plan prediction add=12 change=3 destroy=3: your own count from the diff. Is the new test a gate anywhere (it is not in scripts/check.sh)?
6. Reproducibility and rollback: can the human undo the SG change with the rollback procedure, or only with another cycle?

APPROVE or REQUEST_CHANGES, findings P15-6-N with severity, owner and what blocks the commit; what was not read.
