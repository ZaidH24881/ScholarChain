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

# Runtime: one query task. Phase 14 (E1 ruling, point 3): 512 CPU / 3072 MiB, because the
# approved run, the vector stand-in, and the ER decisions are baked into the image and loaded by
# the in-process stand-in. Health-check grace 0, so the attribute is not sent (ruling G1: no load
# balancer and no container health check exist, so ECS waits only for RUNNING). Autoscaling max
# 1 (ruling T3; D5/D7: the request-state stores are in memory, so a second task would not share
# them; a deploy briefly runs 2 tasks, min 100 / max 200 percent, disclosed). No worker and no
# SQS: the implemented application has no SQS consumer (docs/infra-design.md, section 3).
query_cpu                               = 512
query_memory                            = 3072
query_desired_count                     = 1
query_max_count                         = 1
query_health_check_grace_period_seconds = 0                           # 0: not sent (ruling G1)
query_serving_backend                   = "image-standin"             # SCHOLARCHAIN_SERVING_BACKEND (Track 1)
query_prompts_dir                       = "/opt/scholarchain/prompts" # SCHOLARCHAIN_PROMPTS_DIR (the image copy)

# Phase 15 (P15-R1 P0-b): graph and evidence services, same size as query, 1 to 3 tasks each on CPU
# target tracking. Request records in DynamoDB so that the evidence service is stateless. The
# Track 2 switch (P1-a) is query_serving_backend, or a *_serving_backend below, = "aws".
graph_serving_backend         = "image-standin"
evidence_serving_backend      = "image-standin"
request_records               = "dynamodb" # SCHOLARCHAIN_REQUEST_RECORDS
semantic_query_vectors        = "disabled" # SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS
reader_min_count              = 1
reader_max_count              = 3
reader_cpu_target_percent     = 50
reader_scale_cooldown_seconds = 60
reader_throttling_burst_limit = 300
reader_throttling_rate_limit  = 300
graph_latency_threshold_ms    = 2000

# Embedding model identity of the baked run's vector data (ruling F3). Provider voyage and model
# voyage-4-lite are the variable defaults; the version token is the one every vector in the baked
# stand-in store carries (target/rag-store-p14, 6039 of 6039) and the rebuild reported
# (EMBEDDING ... provider=voyage model=voyage-4-lite version=ems1-8904872500bf63ee).
embedding_model_version = "ems1-8904872500bf63ee" # SCHOLARCHAIN_EMBEDDING_MODEL_VERSION

# EMR: on-demand only, bounded.
emr_release_label         = "emr-spark-8.0.0"
emr_primary_instance_type = "m7g.xlarge"
emr_core_instance_type    = "m7g.xlarge"
emr_core_instance_count   = 1
emr_max_instances         = 3
emr_idle_timeout_seconds  = 900
