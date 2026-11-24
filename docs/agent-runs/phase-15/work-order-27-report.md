# Work order 27 report, reading part: infra-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (items 1, 4, 5 not started; nothing written; no missing environment variable or permission found in source).

Predicted counts: cycle 2 (new image, no tfvars change) add=3 change=3 destroy=3; cycle 3 (both lines flipped, new image tag) add=3 change=3 destroy=3. Three task definitions replaced, three services updated; stateful 0; IAM none. Review rule: change may be 4 or 5 only if the extras are exactly observability.aws_cloudwatch_dashboard.this and/or runtime.aws_apigatewayv2_stage.default, both in-place. STOP on any other address, extra add or destroy, IAM, stateful, or other replacement. Cycle 3 needs its own commit, image, package, plan.

Preconditions for cycle 3: Neptune pointer, vector manifest, and ALL FIVE vector indexes COMPLETE for the baked run, else the query task is live but unready for its life; query has no container health check, so ECS calls that deploy healthy (check /readyz, log, smoke). A stopped Neptune passes /readyz and fails at query time. tests/query-task-env.tftest.hcl needs no change. The semantic line also reaches the readers (they build the stored-document source; a failure there fails their open).

Not read: Neptune and S3 Vectors modules; live IAM and network assumed equal to source. Hybrid memory unmeasured (3072 MiB). Refusal 37; paths afterwards guessed from module names and read with Read (disclosed for judgement). Regex searches under modules and Phase 14.
