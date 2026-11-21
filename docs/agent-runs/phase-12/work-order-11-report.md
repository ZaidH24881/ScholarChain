# Phase 12, work order 11 report (infra-engineer), recorded by the orchestrator

STATUS: COMPLETE. No refusals. No AWS calls.

## Change
`modules/workflow/main.tf` adds statement `SetAutoTerminationPolicy` to the states role:
- Action: `elasticmapreduce:PutAutoTerminationPolicy`.
- Resource: `arn:aws:elasticmapreduce:us-east-2:<account>:cluster/*`.
- Condition: `StringEquals elasticmapreduce:ResourceTag/Project = scholarchain`.

## Which condition applies
The Service Authorization Reference (https://docs.aws.amazon.com/service-authorization/latest/reference/list_emr.html) lists resource `cluster*` for this action, with the condition keys `aws:ResourceTag/${TagKey}` and `elasticmapreduce:ResourceTag/${TagKey}`. So the tag condition is honoured. The EMR-specific key matches the existing `DriveOwnClusters` statement.

## Why it is needed, and what is not granted
- The grant follows the auto-termination guide's "Permissions to use auto-termination" (https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-auto-termination-policy.html).
- Get and Remove AutoTerminationPolicy are not granted, because the state machine never calls them.
- `PutManagedScalingPolicy` is not granted. The reference lists only RunJobFlow, AddTags, and PassRole for RunJobFlow, and the managed scaling guide names no extra permission when the policy is set at launch.

## Docs
`iam-review.md` section 7 and `infra-design.md` 3.2 are updated with the sources.

## Validation (agent-reported)
- fmt -check: exit 0.
- validate: Success.
- trivy: the same 14 findings, none in IAM.
- Expected plan-02: add=173 change=0 destroy=0. The change is policy content only.

## Risk
No document says whether EMR evaluates the resource-tag condition before or after it attaches the RunJobFlow tags. If before, the first run fails at CreateCluster with AccessDenied, before any cluster exists, so it is safe. The fix would be to drop the tag condition and keep the account and region scope.
