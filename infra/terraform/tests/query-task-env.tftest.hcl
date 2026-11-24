# Offline gate: the query task definition carries every configuration key the services require at
# startup (human ruling F3, Phase 14 work order 32).
#
# Run by scripts/check.sh (gate query-task-env) as
#   terraform -chdir=infra/terraform test -filter=tests/query-task-env.tftest.hcl \
#     -var-file=environments/dev.tfvars
# The AWS provider is mocked and terraform test keeps its own in-memory state, so there is no AWS
# call, no credential, and no read or write of the working state. The run renders the whole root
# module, so the values checked are the ones the root wiring and the environment's tfvars produce.
#
# The required-key list is not copied here. It is extracted at check time from the services'
# own configuration loader, modules/core ConfigLoader.scala:
#   - ConfigLoader.RequiredKeys (keys with no packaged default, refused by ConfigLoader.load) and
#   - ConfigLoader.RuntimeRequiredKeys (refused by ConfigLoader.loadRuntime, which services Main
#     calls at startup), mapped to their environment variables through ConfigLoader.EnvBindings.
# Reader.str refuses a missing, blank, or CHANGE_ME value of each of them, so the services exit 1.
# The serving keys (services.runtime.*) all have packaged defaults and are not required.

mock_provider "aws" {
  # The computed attributes that feed the query container definition are made known at plan time
  # (placeholder values), so the rendered environment can be checked in a plan. Every other
  # computed attribute stays unknown, as in a real first plan.
  mock_resource "aws_ecr_repository" {
    override_during = plan
    defaults = {
      repository_url = "000000000000.dkr.ecr.us-east-2.amazonaws.com/scholarchain-test-services"
    }
  }
  mock_resource "aws_secretsmanager_secret" {
    override_during = plan
    defaults = {
      arn = "arn:aws:secretsmanager:us-east-2:000000000000:secret:scholarchain-test/placeholder-AbCdEf"
    }
  }
  mock_resource "aws_neptune_cluster" {
    override_during = plan
    defaults = {
      endpoint = "scholarchain-test-graph.cluster-placeholder.us-east-2.neptune.amazonaws.com"
    }
  }

  # Data sources the root preconditions or the provider validate; values are placeholders.
  mock_data "aws_caller_identity" {
    defaults = {
      account_id = "000000000000"
    }
  }
  mock_data "aws_partition" {
    defaults = {
      partition = "aws"
    }
  }
  mock_data "aws_iam_policy_document" {
    defaults = {
      json = "{}"
    }
  }
}

variables {
  # plan.sh passes the Git SHA; any 40-hex value renders the same environment.
  image_tag = "0000000000000000000000000000000000000000"
  # plan.sh passes the human's role ARN; a placeholder account renders the same environment.
  deployment_trusted_role_arns = ["arn:aws:iam::000000000000:role/scholarchain-test-human"]
}

run "query_container_has_every_required_startup_key" {
  command = plan

  # 1. The code's lists parse: both blocks exist, and every required key has exactly one binding.
  assert {
    condition = (
      length(module.runtime.query_container_environment) > 0 &&
      length(regexall("\"([a-z0-9.-]+)\"", regex("val RequiredKeys: Vector\\[String\\] = Vector\\(([^)]*)\\)", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0])) > 0 &&
      length(regexall("\"([a-z0-9.-]+)\"", regex("val RuntimeRequiredKeys: Vector\\[String\\] = Vector\\(([^)]*)\\)", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0])) > 0 &&
      alltrue([
        for k in concat(
          regexall("\"([a-z0-9.-]+)\"", regex("val RequiredKeys: Vector\\[String\\] = Vector\\(([^)]*)\\)", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0]),
          regexall("\"([a-z0-9.-]+)\"", regex("val RuntimeRequiredKeys: Vector\\[String\\] = Vector\\(([^)]*)\\)", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0])
        ) :
        length([
          for b in regexall("\"(SCHOLARCHAIN_[A-Z0-9_]+)\"\\s*->\\s*\"([a-z0-9.-]+)\"", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala")) : b if b[1] == k[0]
        ]) == 1
      ])
    )
    error_message = "Cannot extract ConfigLoader.RequiredKeys, ConfigLoader.RuntimeRequiredKeys, or exactly one ConfigLoader.EnvBindings entry per required key from modules/core ConfigLoader.scala."
  }

  # 2. Every required key's environment variable is set in the rendered query container.
  assert {
    condition = length(setsubtract(
      toset([
        for b in regexall("\"(SCHOLARCHAIN_[A-Z0-9_]+)\"\\s*->\\s*\"([a-z0-9.-]+)\"", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala")) : b[0]
        if contains([
          for k in concat(
            regexall("\"([a-z0-9.-]+)\"", regex("val RequiredKeys: Vector\\[String\\] = Vector\\(([^)]*)\\)", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0]),
            regexall("\"([a-z0-9.-]+)\"", regex("val RuntimeRequiredKeys: Vector\\[String\\] = Vector\\(([^)]*)\\)", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0])
          ) : k[0]
        ], b[1])
      ]),
      toset(keys(module.runtime.query_container_environment))
    )) == 0
    error_message = "The query task definition does not set every required startup key. Missing: ${join(", ", sort(setsubtract(toset([for b in regexall("\"(SCHOLARCHAIN_[A-Z0-9_]+)\"\\s*->\\s*\"([a-z0-9.-]+)\"", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala")) : b[0] if contains([for k in concat(regexall("\"([a-z0-9.-]+)\"", regex("val RequiredKeys: Vector\\[String\\] = Vector\\(([^)]*)\\)", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0]), regexall("\"([a-z0-9.-]+)\"", regex("val RuntimeRequiredKeys: Vector\\[String\\] = Vector\\(([^)]*)\\)", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0])) : k[0]], b[1])]), toset(keys(module.runtime.query_container_environment)))))}"
  }

  # 3. No value in the rendered query container environment is blank or the placeholder CHANGE_ME.
  assert {
    condition = length([
      for k, v in module.runtime.query_container_environment : k if trimspace(v) == "" || trimspace(v) == "CHANGE_ME"
    ]) == 0
    error_message = "The query task definition has a blank or CHANGE_ME value: ${join(", ", sort([for k, v in module.runtime.query_container_environment : k if trimspace(v) == "" || trimspace(v) == "CHANGE_ME"]))}"
  }

  # 4. The runtime format rules that loadRuntime applies at startup (work order 32 addendum item 2).
  #    The patterns are read from the code at check time (ConfigValidation.Bucket, .NoSpace and
  #    .SecretArn in ConfigLoader.scala; Provider in RuntimeConfigValidation.scala), with the Scala
  #    string escape "\\" turned back into "\". Which key uses which rule follows
  #    RuntimeConfigValidation: bucket(storage.reports-bucket / logs-bucket), Provider
  #    (models.embedding-provider), NoSpace (models.embedding-model-version), SecretArn
  #    (services.auth.api-key-secret-arn).
  assert {
    condition = (
      can(regex(replace(regex("val Bucket\\s*=\\s*\"([^\"]+)\"\\.r", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0], "\\\\", "\\"), module.runtime.query_container_environment["SCHOLARCHAIN_REPORTS_BUCKET"])) &&
      can(regex(replace(regex("val Bucket\\s*=\\s*\"([^\"]+)\"\\.r", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0], "\\\\", "\\"), module.runtime.query_container_environment["SCHOLARCHAIN_LOGS_BUCKET"])) &&
      can(regex(replace(regex("val Provider\\s*=\\s*\"([^\"]+)\"\\.r", file("../../modules/core/src/main/scala/scholarchain/core/config/RuntimeConfigValidation.scala"))[0], "\\\\", "\\"), module.runtime.query_container_environment["SCHOLARCHAIN_EMBEDDING_PROVIDER"])) &&
      can(regex(replace(regex("val NoSpace\\s*=\\s*\"([^\"]+)\"\\.r", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0], "\\\\", "\\"), module.runtime.query_container_environment["SCHOLARCHAIN_EMBEDDING_MODEL_VERSION"])) &&
      can(regex(replace(regex("val SecretArn\\s*=\\s*\"([^\"]+)\"\\.r", file("../../modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala"))[0], "\\\\", "\\"), module.runtime.query_container_environment["SCHOLARCHAIN_API_KEY_SECRET_ARN"]))
    )
    error_message = "A query container value breaks a runtime format rule of the code (reports or logs bucket name, embedding provider, embedding model version, or API key secret ARN), or a pattern could not be read from ConfigLoader.scala or RuntimeConfigValidation.scala."
  }

  # 5. Phase 15: each service has its own role and the same required environment as query (the
  #    reader environments differ from query only in the role and the backend), no blank value.
  assert {
    condition = (
      module.runtime.query_container_environment["SCHOLARCHAIN_SERVICE_ROLE"] == "query" &&
      toset(keys(module.runtime.reader_containers)) == toset(["graph", "evidence"]) &&
      alltrue([
        for s, c in module.runtime.reader_containers : (
          c.name == s &&
          c.environment["SCHOLARCHAIN_SERVICE_ROLE"] == s &&
          toset(keys(c.environment)) == toset(keys(module.runtime.query_container_environment)) &&
          alltrue([for k, v in c.environment : trimspace(v) != "" && trimspace(v) != "CHANGE_ME"]) &&
          alltrue([for k, v in c.environment : v == module.runtime.query_container_environment[k] || contains(["SCHOLARCHAIN_SERVICE_ROLE", "SCHOLARCHAIN_SERVING_BACKEND"], k)])
        )
      ])
    )
    error_message = "The query, graph, and evidence containers must each set their own SCHOLARCHAIN_SERVICE_ROLE and otherwise share one complete environment."
  }

  # 6. Phase 15: the evidence service needs DynamoDB request records.
  assert {
    condition     = alltrue([for c in module.runtime.reader_containers : c.environment["SCHOLARCHAIN_REQUEST_RECORDS"] == "dynamodb" && contains(["disabled", "stored-document"], c.environment["SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS"])])
    error_message = "The services must keep request records in DynamoDB and set a valid semantic-query-vectors value."
  }

  # 7. Phase 15: container health check on /readyz within the ECS limits; 1 to 3 tasks.
  assert {
    condition = alltrue([
      for c in module.runtime.reader_containers : (
        c.health_check.command[0] == "CMD" && c.health_check.command[1] == "bash" &&
        strcontains(c.health_check.command[3], "GET /readyz HTTP/1.1\\r\\nHost: localhost\\r\\n") &&
        strcontains(c.health_check.command[3], "/dev/tcp/127.0.0.1/8080") &&
        c.health_check.startPeriod == 300 && c.health_check.timeout < c.health_check.interval && c.health_check.retries <= 10
      )
    ]) && alltrue([for s in module.runtime.reader_scaling : s.min == 1 && s.max == 3])
    error_message = "The graph and evidence tasks need the /readyz container health check (start period 300) and autoscaling 1 to 3."
  }

  # 8. Phase 15 (P15-1-12): the readers get no injected secret and no model key in the environment,
  #    and keep the API auth token ARN; query still gets both model keys.
  assert {
    condition = (
      toset(module.runtime.container_secret_names["query"]) == toset(["ANTHROPIC_API_KEY", "VOYAGE_API_KEY"]) &&
      alltrue([
        for s in ["graph", "evidence"] : (
          length(module.runtime.container_secret_names[s]) == 0 &&
          !contains(keys(module.runtime.reader_containers[s].environment), "ANTHROPIC_API_KEY") &&
          !contains(keys(module.runtime.reader_containers[s].environment), "VOYAGE_API_KEY") &&
          contains(keys(module.runtime.reader_containers[s].environment), "SCHOLARCHAIN_API_KEY_SECRET_ARN")
        )
      ])
    )
    error_message = "The graph and evidence containers must have no injected secret and keep SCHOLARCHAIN_API_KEY_SECRET_ARN; the query container must have exactly ANTHROPIC_API_KEY and VOYAGE_API_KEY."
  }
}
