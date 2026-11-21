# dev environment: the course (cleanup-mode) environment required by P12-R3. It is named `dev`
# to match the approved-environment list in docs/agents.md (Phase 12 human ruling Q4); the
# cleanup-mode semantics are those P12-R3 sets for the course environment.
# No secrets, credentials, profile, or account ID. image_tag (the Git SHA) and
# allowed_account_ids are passed on the command line by plan.sh.

environment  = "dev"
cleanup_mode = true # deletion protection off, skip final snapshots, force_destroy, immediate secret deletion

owner       = "scholarchain-course-team"
cost_center = "scholarchain"

# Budget: off (the account's own 24 USD spend limit alerts at 50/75/90%).
enable_budget               = false
enable_cost_allocation_tags = false

# Network: one NAT gateway in one AZ (single-AZ egress risk accepted for dev).
nat_gateway_count = 1
enable_flow_logs  = true

# Retention and lifecycle.
log_retention_days             = 7
log_object_expiry_days         = 14
report_object_expiry_days      = 30
noncurrent_version_expiry_days = 7

# DynamoDB: PITR off in dev (every table is reloadable from the S3 exports or holds disposable
# request state; cleanup deletes the tables at the end of the course window).
dynamodb_pitr_enabled = false

# Neptune: one provisioned db.t4g.medium (cheaper per hour than serverless at minimum NCU; see
# docs/cost-estimate.md), backups kept 1 day. Stop the cluster when idle (README, "Stop Neptune
# when idle"; human runbook step).
neptune_mode                  = "provisioned"
neptune_instance_class        = "db.t4g.medium"
neptune_backup_retention_days = 1

# Runtime: one query task, smallest JVM-capable size, autoscaling max 2. No worker: the
# implemented application has no SQS consumer (docs/infra-design.md, section 3).
query_cpu           = 256
query_memory        = 1024
query_desired_count = 1
query_max_count     = 2

# EMR: on-demand only, bounded.
emr_release_label         = "emr-spark-8.0.0"
emr_primary_instance_type = "m7g.xlarge"
emr_core_instance_type    = "m7g.xlarge"
emr_core_instance_count   = 1
emr_max_instances         = 3
emr_idle_timeout_seconds  = 900
