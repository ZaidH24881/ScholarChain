#!/usr/bin/env bash
# scripts/check.sh: full non-cloud validation of the repository (P13-R6; carry-forward B05-10).
#
# Owner (author): infra-engineer. Executors (docs/agents.md): * (every agent and the
# orchestrator; no --env required; --env dev is accepted). Local build and test only, so it has no
# CLAUDECODE refusal: it changes no AWS state and spends no money. No AWS call and no AWS
# credentials. Network use is limited to dependency resolution (sbt artifacts; the Terraform
# provider registry when the provider is not cached yet: terraform init -backend=false).
#
# Fixed order; the script stops at the FIRST failed gate (fail fast) and exits non-zero. Every
# step prints STEP <name> START and STEP <name> OK | FAIL <reason>:
#    1 args                argument and environment check
#    2 tools               JDK 17 through JAVA_HOME (specification version 17, else exit 3), sbt,
#                          terraform, shellcheck, python3, jq, git; each version is printed. No
#                          timeout tool is needed: the timeout is a portable bash function
#                          (scripts/lib/common.sh, sc_timeout)
#    3 json-config         jq empty on every *.json that git lists (tracked, plus untracked files
#                          that are not ignored), including .claude/settings.json, .mcp.json,
#                          prompts/**, experiments/**, and datasets/**
#    4 hook-syntax         bash -n on every .claude/hooks/*.sh and .claude/hooks/tests/*.sh
#    5 agent-files         bash .claude/hooks/validate-agent-files.sh (runs the hook tests)
#    6 shell-syntax        bash -n on every scripts/**/*.sh; every top-level scripts/*.sh is
#                          executable in the working tree and, when tracked, has git index mode
#                          100755 (scripts/lib/*.sh is sourced and exempt)
#    7 shell-lint          shellcheck -x on every scripts/**/*.sh
#   7b record-parsing      /bin/bash scripts/check.sh --records-selftest: the regression test of
#                          the approval-record parsing (scripts/lib/test-records.sh; Phase 14
#                          work order 16) under /bin/bash explicitly (bash 3.2 on macOS), against
#                          records committed in a throwaway Git repository in the temporary
#                          directory; no AWS or network call, no repository write
#   7c credential-modes    /bin/bash scripts/check.sh --credentials-selftest: the self-test of the
#                          shared credential guard (scripts/lib/test-credentials.sh; human ruling
#                          C1, Phase 14 work order 20): profile mode (SC_AWS_PROFILE) and env mode
#                          of sc_guard_credentials plus sc_expect_account, against a stub aws first
#                          on PATH in the temporary directory (PATH is <stub>:/usr/bin:/bin, so no
#                          real aws runs), with AWS_CONFIG_FILE and AWS_SHARED_CREDENTIALS_FILE set
#                          to nonexistent temporary paths (no read of ~/.aws); it also checks that
#                          no fake credential value appears in any output
#   7d evidence-screen     /bin/bash scripts/check.sh --evidence-selftest: the token screen of
#                          collect-evidence.sh (scripts/lib/test-evidence-screen.sh), fake fixtures
#                          in the temporary directory with HOME pointing there
#   7e load-stores         /bin/bash scripts/check.sh --load-selftest: the local parts of
#                          load-stores.sh (scripts/lib/test-load-stores.sh): staging, listing
#                          comparison, run-task overrides, log parsing, guard position; the script
#                          itself is never run
#   7f experiment-http-load /bin/bash scripts/check.sh --experiment-selftest: the local parts of
#                          run-experiment.sh http-load (scripts/lib/experiment-selftest.sh)
#   7g pipeline-record     /bin/bash scripts/check.sh --pipeline-selftest: the run record of
#                          run-bounded-pipeline.sh on every exit (scripts/lib/test-pipeline-record.sh);
#                          the script itself is never run
#    8 terraform-fmt    terraform fmt -check -recursive infra/terraform
#    9 terraform-init      terraform -chdir=infra/terraform init -backend=false -input=false -lockfile=readonly
#   10 terraform-validate  terraform -chdir=infra/terraform validate
#  10b dashboard-shape     terraform -chdir=infra/terraform test -filter=tests/dashboard.tftest.hcl
#                          (human ruling F1, Phase 14 work order 25): renders the CloudWatch
#                          dashboard body of modules/observability offline (mock AWS provider,
#                          plan only, in-memory test state; no AWS call, no credential, no read
#                          of the working state) with and without the worker, and asserts that
#                          every metric widget has a region and that every metrics entry is an
#                          array: [Namespace, MetricName, dimension name/value pairs, optional
#                          trailing options object] or [{expression}]; also a valid period, view,
#                          and stat, and the ECS live task count and NAT widgets
#  10c query-task-env      terraform -chdir=infra/terraform test -filter=tests/query-task-env.tftest.hcl
#                          -var-file=environments/dev.tfvars (human ruling F3, Phase 14 work order
#                          32): renders the root module offline (mock AWS provider, plan only,
#                          in-memory test state) and asserts that the query container environment
#                          sets the variable of every key in ConfigLoader.RequiredKeys and
#                          ConfigLoader.RuntimeRequiredKeys (extracted from ConfigLoader.scala at
#                          check time through ConfigLoader.EnvBindings) and has no blank or
#                          CHANGE_ME value
#  10d emr-security-groups terraform -chdir=infra/terraform test -filter=tests/emr-security-groups.tftest.hcl
#                          (P15-R19, Phase 15 work order 41): plans modules/network offline (mock AWS
#                          provider, in-memory test state) and compares the EMR egress rules and the
#                          service-access ingress rules with the exact expected lists
#   11 schema-validation  (a) every JSON Schema file (a *.json under prompts/schemas/,
#                          experiments/schema/, or a src/main/resources tree whose name contains
#                          "schema") parses and declares "$schema"; (b) a structural meta-check
#                          of each of them (P13-1-B08-12; python3 -I -c, standard library only),
#                          recursing into every nested schema (properties, patternProperties,
#                          $defs, definitions, dependentSchemas, dependencies, items and
#                          prefixItems, additionalProperties, unevaluated*, contains,
#                          propertyNames, not, if/then/else, allOf/anyOf/oneOf, contentSchema):
#                            - the top-level $schema (and any nested $schema) is a known draft
#                              URI: draft-04, -06, -07 (with or without "#"), 2019-09, 2020-12;
#                            - every type is one of null boolean object array number string
#                              integer (a list must be non-empty and unique);
#                            - required is a list of unique strings, each present in properties
#                              where that schema object has properties;
#                            - every pattern and patternProperties key compiles with Python re;
#                            - minimum, maximum, exclusiveMinimum, exclusiveMaximum, multipleOf
#                              are numbers (exclusive* booleans in draft-04; multipleOf > 0);
#                              min/maxLength, min/maxItems, min/maxProperties, min/maxContains are
#                              non-negative integers;
#                            - enum and allOf/anyOf/oneOf/prefixItems are non-empty arrays;
#                            - a local $ref ("#..." JSON pointer) resolves inside the document;
#                          NOT validated: the full official meta-schemas (no third-party
#                          validator); unknown or misspelled keywords (ignored, as JSON Schema
#                          does); remote $ref targets and $id-relative references; format values;
#                          and ECMA-262 regular-expression semantics: patterns are compiled with
#                          Python re, so a pattern valid in ECMA-262 but not in Python (for
#                          example \p{L} or (?<name>...)) would be reported, and a pattern valid
#                          in Python but not in ECMA-262 (for example (?P<name>...), \A, \Z)
#                          passes; character-class semantics (\d, \w, \s are Unicode in Python)
#                          are not compared. No instance is validated against these schemas
#                          except (c);
#                          (c) every experiments/manifests/*.json passes the shared manifest
#                          validator (sc_validate_experiment_manifest) in structure mode (the
#                          not-approved example passes structure validation; run-experiment.sh
#                          refuses it)
#   12 sbt-check           sbt -batch check: scalafmt checks, verifyLedger, verifyJdkGuard,
#                          Test/compile, and every non-AwsLive test, including the contract tests
#                          under tests/contracts and the core contract tests
#   13 test-report         the JUnit XML written by step 12 under **/target/test-reports/:
#                          RESULT tests total=<n> passed=<n> failed=<n> errors=<n> skipped=<n>
#   14 result
#
# Contract validation = the contract tests inside sbt check (step 12) plus the schema step (11).
# The dataset manifest validator under datasets/scripts/ is a human-run gate (docs/agents.md,
# "Dataset validation is a human-run gate") and is NOT run here.
#
# --skip-sbt skips steps 12 and 13; the result line says so (a partial check). Standing practice
# (CLAUDE.md): only the orchestrator runs the full check, one sbt process at a time; other agents
# run "scripts/check.sh --skip-sbt". Clean checkout: every input is a tracked file (no dependency
# on untracked files); build output goes to the ignored target/ and infra/terraform/.terraform/.
#
# Exit codes: 0 all gates passed; 1 a gate failed; 2 usage error; 3 missing prerequisite;
# 4 environment not approved.

set -Eeuo pipefail
IFS=$'\n\t'

SC_SCRIPT=check
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

usage() {
  cat <<'EOF'
Usage: scripts/check.sh [--env <name>] [--skip-sbt]
       scripts/check.sh --records-selftest
       scripts/check.sh --credentials-selftest
       scripts/check.sh --evidence-selftest
       scripts/check.sh --load-selftest
       scripts/check.sh --experiment-selftest
       scripts/check.sh --pipeline-selftest

Options:
  --env <name>   approved environment (dev); accepted for uniformity, nothing is environment-specific
  --skip-sbt     skip sbt check and the test report (the result is then marked partial)
  --records-selftest
                 run only the approval-record parsing regression test (step record-parsing) and exit
  --credentials-selftest
                 run only the credential-mode self-test (step credential-modes: SC_AWS_PROFILE
                 profile mode and env mode against a stub aws; no AWS call) and exit
  --evidence-selftest
                 run only the collect-evidence token-screen test (step evidence-screen) and exit
  --load-selftest
                 run only the load-stores local-parts test (step load-stores) and exit
  --experiment-selftest
                 run only the http-load experiment test (step experiment-http-load) and exit
  --pipeline-selftest
                 run only the pipeline run-record test (step pipeline-record) and exit
  -h, --help     this help

Full non-cloud validation in a fixed order, stopping at the first failed gate. No AWS call, no
credentials; network only for dependency resolution. Prerequisites: JDK 17 (JAVA_HOME), sbt,
terraform, shellcheck, python3, jq, git.
Markers: STEP <name> START | STEP <name> OK | STEP <name> FAIL <reason>; RESULT lines.
Exit codes: 0 OK, 1 a gate failed, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

ENV_NAME=""
SKIP_SBT=false
RECORDS_SELFTEST=false
CREDENTIALS_SELFTEST=false
EVIDENCE_SELFTEST=false
LOAD_SELFTEST=false
EXPERIMENT_SELFTEST=false
PIPELINE_SELFTEST=false
while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)      [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --skip-sbt) SKIP_SBT=true; shift ;;
    --records-selftest) RECORDS_SELFTEST=true; shift ;;
    --credentials-selftest) CREDENTIALS_SELFTEST=true; shift ;;
    --evidence-selftest) EVIDENCE_SELFTEST=true; shift ;;
    --load-selftest) LOAD_SELFTEST=true; shift ;;
    --experiment-selftest) EXPERIMENT_SELFTEST=true; shift ;;
    --pipeline-selftest) PIPELINE_SELFTEST=true; shift ;;
    -h|--help)  usage; exit 0 ;;
    *)          usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init
START_EPOCH="$(date +%s)"

# --records-selftest (Phase 14 work order 16): only the approval-record parsing regression test.
if [[ "$RECORDS_SELFTEST" == true ]]; then
  sc_step records-selftest
  # shellcheck source-path=SCRIPTDIR source=lib/test-records.sh
  source "$SCRIPT_DIR/lib/test-records.sh"
  if ! sc_selftest_approval_records; then
    sc_fail "approval-record parsing regression test failed (EVIDENCE lines above)"
  fi
  sc_step_done
  exit 0
fi

# --credentials-selftest (Phase 14 work order 20, human ruling C1): only the credential-mode
# self-test.
if [[ "$CREDENTIALS_SELFTEST" == true ]]; then
  sc_step credentials-selftest
  # shellcheck source-path=SCRIPTDIR source=lib/test-credentials.sh
  source "$SCRIPT_DIR/lib/test-credentials.sh"
  if ! sc_selftest_credentials; then
    sc_fail "credential-mode self-test failed (EVIDENCE lines above)"
  fi
  sc_step_done
  exit 0
fi

# --evidence-selftest and --load-selftest (Phase 15 work order 02).
if [[ "$EVIDENCE_SELFTEST" == true ]]; then
  sc_step evidence-selftest
  # shellcheck source-path=SCRIPTDIR source=lib/test-evidence-screen.sh
  source "$SCRIPT_DIR/lib/test-evidence-screen.sh"
  if ! sc_selftest_evidence_screen; then
    sc_fail "evidence token-screen test failed (EVIDENCE lines above)"
  fi
  sc_step_done
  exit 0
fi
if [[ "$LOAD_SELFTEST" == true ]]; then
  sc_step load-selftest
  # shellcheck source-path=SCRIPTDIR source=lib/test-load-stores.sh
  source "$SCRIPT_DIR/lib/test-load-stores.sh"
  if ! sc_selftest_load_stores; then
    sc_fail "load-stores local-parts test failed (EVIDENCE lines above)"
  fi
  sc_step_done
  exit 0
fi
if [[ "$EXPERIMENT_SELFTEST" == true ]]; then
  sc_step experiment-selftest
  # shellcheck source-path=SCRIPTDIR source=lib/experiment-http-load.sh
  source "$SCRIPT_DIR/lib/experiment-http-load.sh"
  # shellcheck source-path=SCRIPTDIR source=lib/experiment-selftest.sh
  source "$SCRIPT_DIR/lib/experiment-selftest.sh"
  if ! sc_selftest_experiment; then
    sc_fail "experiment self-test failed (EVIDENCE lines above)"
  fi
  sc_step_done
  exit 0
fi
if [[ "$PIPELINE_SELFTEST" == true ]]; then
  sc_step pipeline-selftest
  # shellcheck source-path=SCRIPTDIR source=lib/test-pipeline-record.sh
  source "$SCRIPT_DIR/lib/test-pipeline-record.sh"
  if ! sc_selftest_pipeline_record; then
    sc_fail "pipeline run-record test failed (EVIDENCE lines above)"
  fi
  sc_step_done
  exit 0
fi

# gate <command...>: run one command of the open step, stream its output, and fail the step (and
# the script) when it exits non-zero.
gate() {
  local rc
  sc_cmd_line "$@"
  if sc_timed "$@" 2>&1; then rc=0; else rc=$?; fi
  if [[ "$rc" -ne 0 ]]; then
    printf 'EVIDENCE %s exited %s (output above)\n' "$1" "$rc" >&2
    sc_fail "$1 exited $rc"
  fi
}

# --- 1 ------------------------------------------------------------------------------------------
sc_step args
if [[ -n "$ENV_NAME" ]]; then
  sc_check_env "$ENV_NAME"
fi
sc_log "skip_sbt=$SKIP_SBT root=$SC_ROOT"

# --- 2 ------------------------------------------------------------------------------------------
sc_step tools
sc_require_tools git jq python3 shellcheck terraform bash find sbt
sc_require_jdk17
sc_log "git: $(git --version)"
sc_log "jq: $(jq --version)"
sc_log "python3: $(python3 --version 2>&1)"
sc_log "shellcheck: $(shellcheck --version | awk '/^version:/ { print $2 }')"
TF_VERSION_JSON=""
sc_capture TF_VERSION_JSON terraform -chdir="$SC_TF_DIR" version -json
sc_log "terraform: $(jq -r '.terraform_version' <<<"$TF_VERSION_JSON")"
sc_log "sbt (build): $(awk -F= '/^sbt.version/ { print $2 }' project/build.properties)"
sc_log "bash: $BASH_VERSION"

# --- 3 ------------------------------------------------------------------------------------------
sc_step json-config
JSON_FILES=()
while IFS= read -r -d '' f; do
  JSON_FILES+=("$f")
done < <(git -C "$SC_ROOT" ls-files -z --cached --others --exclude-standard -- '*.json')
if [[ "${#JSON_FILES[@]}" -eq 0 ]]; then
  sc_fail "git lists no *.json file"
fi
BAD_JSON=()
for f in "${JSON_FILES[@]}"; do
  if [[ ! -f "$f" ]]; then continue; fi
  if ! jq empty "$f" >/dev/null 2>&1; then BAD_JSON+=("$f"); fi
done
if [[ "${#BAD_JSON[@]}" -gt 0 ]]; then
  printf 'EVIDENCE not valid JSON: %s\n' "${BAD_JSON[@]}" >&2
  sc_fail "${#BAD_JSON[@]} JSON file(s) do not parse"
fi
for f in .claude/settings.json .mcp.json; do
  if ! sc_member "$f" "${JSON_FILES[@]}"; then sc_fail "$f is not tracked"; fi
done
sc_result "json files parsed: ${#JSON_FILES[@]}"

# --- 4 ------------------------------------------------------------------------------------------
sc_step hook-syntax
HOOKS=()
while IFS= read -r f; do
  HOOKS+=("$f")
done < <(find .claude/hooks -maxdepth 2 -type f -name '*.sh' | LC_ALL=C sort)
if [[ "${#HOOKS[@]}" -eq 0 ]]; then
  sc_fail "no hook found under .claude/hooks"
fi
for f in "${HOOKS[@]}"; do
  gate bash -n "$f"
done
sc_result "hook scripts checked: ${#HOOKS[@]}"

# --- 5 ------------------------------------------------------------------------------------------
sc_step agent-files
gate bash .claude/hooks/validate-agent-files.sh

# --- 6 ------------------------------------------------------------------------------------------
sc_step shell-syntax
SCRIPTS=()
while IFS= read -r f; do
  SCRIPTS+=("$f")
done < <(find scripts -type f -name '*.sh' | LC_ALL=C sort)
if [[ "${#SCRIPTS[@]}" -eq 0 ]]; then
  sc_fail "no script found under scripts/"
fi
for f in "${SCRIPTS[@]}"; do
  gate bash -n "$f"
done
sc_result "scripts checked: ${#SCRIPTS[@]}"
# Executable bit (Phase 13 work order 07): every top-level scripts/*.sh is run as a program by its
# documented command line, so it must be executable in the working tree and, when tracked, recorded
# as mode 100755 in the git index (git records only the executable bit; a clean checkout gets the
# mode from the index). scripts/lib/*.sh is sourced, never executed, and is exempt.
NOT_EXEC=()
TOP_SCRIPTS=0
for f in "${SCRIPTS[@]}"; do
  case "$f" in
    scripts/*/*) continue ;;
  esac
  TOP_SCRIPTS=$((TOP_SCRIPTS + 1))
  if [[ ! -x "$f" ]]; then
    NOT_EXEC+=("$f (working tree: not executable)")
    continue
  fi
  INDEX_MODE="$(git -C "$SC_ROOT" ls-files -s -- "$f" | awk 'NR == 1 { print $1 }')"
  if [[ -n "$INDEX_MODE" && "$INDEX_MODE" != 100755 ]]; then
    NOT_EXEC+=("$f (git index mode $INDEX_MODE, expected 100755)")
  fi
done
if [[ "${#NOT_EXEC[@]}" -gt 0 ]]; then
  printf 'EVIDENCE not executable: %s\n' "${NOT_EXEC[@]}" >&2
  sc_fail "${#NOT_EXEC[@]} script(s) under scripts/ lack the executable bit (chmod 755, then git add)"
fi
sc_result "top-level scripts executable: $TOP_SCRIPTS"

# --- 7 ------------------------------------------------------------------------------------------
sc_step shell-lint
gate shellcheck -x "${SCRIPTS[@]}"

# --- 7b -----------------------------------------------------------------------------------------
sc_step record-parsing
if [[ ! -x /bin/bash ]]; then
  sc_fail "/bin/bash is required for the approval-record parsing regression test" 3
fi
gate /bin/bash "$SCRIPT_DIR/check.sh" --records-selftest

# --- 7c -----------------------------------------------------------------------------------------
sc_step credential-modes
gate /bin/bash "$SCRIPT_DIR/check.sh" --credentials-selftest

# --- 7d, 7e -------------------------------------------------------------------------------------
sc_step evidence-screen
gate /bin/bash "$SCRIPT_DIR/check.sh" --evidence-selftest

sc_step load-stores
gate /bin/bash "$SCRIPT_DIR/check.sh" --load-selftest

sc_step experiment-http-load
gate /bin/bash "$SCRIPT_DIR/check.sh" --experiment-selftest

sc_step pipeline-record
gate /bin/bash "$SCRIPT_DIR/check.sh" --pipeline-selftest

# --- 8 to 10 ------------------------------------------------------------------------------------
sc_step terraform-fmt
gate terraform fmt -check -recursive "$SC_TF_DIR"

sc_step terraform-init
gate terraform -chdir="$SC_TF_DIR" init -backend=false -input=false -lockfile=readonly -no-color

sc_step terraform-validate
gate terraform -chdir="$SC_TF_DIR" validate -no-color

sc_step dashboard-shape
gate terraform -chdir="$SC_TF_DIR" test -no-color -filter=tests/dashboard.tftest.hcl

sc_step query-task-env
gate terraform -chdir="$SC_TF_DIR" test -no-color -filter=tests/query-task-env.tftest.hcl -var-file=environments/dev.tfvars

sc_step emr-security-groups
gate terraform -chdir="$SC_TF_DIR" test -no-color -filter=tests/emr-security-groups.tftest.hcl

# --- 11 -----------------------------------------------------------------------------------------
sc_step schema-validation
SCHEMAS=()
for f in "${JSON_FILES[@]}"; do
  case "$f" in
    prompts/schemas/*.json|experiments/schema/*.json|*/src/main/resources/*schema*.json) SCHEMAS+=("$f") ;;
  esac
done
if [[ "${#SCHEMAS[@]}" -eq 0 ]]; then
  sc_fail "no JSON Schema file found"
fi
for f in "${SCHEMAS[@]}"; do
  if ! jq -e 'type == "object" and (has("$schema")) and (."$schema" | type == "string")' "$f" >/dev/null 2>&1; then
    sc_fail "JSON Schema $f does not declare \$schema"
  fi
  sc_log "schema $f: \$schema=$(jq -r '."$schema"' "$f")"
done
# Structural meta-check (P13-1-B08-12), Python standard library only, isolated mode (-I). What it
# checks and what it does not is stated in the header of this script (step 11).
META_OUT="$(sc_tmpfile schema-meta)"
# shellcheck disable=SC2016 # a Python program, not a shell expansion ($schema, $ref are JSON keys)
if python3 -I -c '
import json, re, sys
KNOWN = {
    "http://json-schema.org/draft-04/schema#": 4, "http://json-schema.org/draft-04/schema": 4,
    "http://json-schema.org/draft-06/schema#": 6, "http://json-schema.org/draft-06/schema": 6,
    "http://json-schema.org/draft-07/schema#": 7, "http://json-schema.org/draft-07/schema": 7,
    "https://json-schema.org/draft/2019-09/schema": 2019,
    "https://json-schema.org/draft/2020-12/schema": 2020,
}
TYPES = {"null", "boolean", "object", "array", "number", "string", "integer"}
MAP_KW = ("properties", "patternProperties", "$defs", "definitions", "dependentSchemas")
ONE_KW = ("additionalProperties", "unevaluatedProperties", "additionalItems", "unevaluatedItems",
          "contains", "propertyNames", "not", "if", "then", "else", "contentSchema")
LIST_KW = ("allOf", "anyOf", "oneOf", "prefixItems")
NUM_KW = ("minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "multipleOf")
NONNEG_KW = ("minLength", "maxLength", "minItems", "maxItems", "minProperties", "maxProperties",
             "minContains", "maxContains")

def isnum(v):
    return isinstance(v, (int, float)) and not isinstance(v, bool)

def resolve(root, ref):
    frag = ref[1:]
    if frag == "":
        return True
    if not frag.startswith("/"):
        return False
    node = root
    for tok in frag[1:].split("/"):
        tok = tok.replace("~1", "/").replace("~0", "~")
        if isinstance(node, dict) and tok in node:
            node = node[tok]
        elif isinstance(node, list) and tok.isdigit() and int(tok) < len(node):
            node = node[int(tok)]
        else:
            return False
    return True

def check(path, s, draft, root, errs, count):
    count[0] += 1
    if isinstance(s, bool):
        return
    if not isinstance(s, dict):
        errs.append("%s: a schema must be an object or a boolean" % path)
        return
    if "$schema" in s:
        if s["$schema"] in KNOWN:
            draft = KNOWN[s["$schema"]]
        else:
            errs.append("%s: $schema %r is not a known draft URI" % (path, s["$schema"]))
    if "type" in s:
        t = s["type"]
        ts = t if isinstance(t, list) else [t]
        if isinstance(t, list) and (len(t) == 0 or len(set(map(str, t))) != len(t)):
            errs.append("%s: type must be a non-empty list of unique names" % path)
        for x in ts:
            if not isinstance(x, str) or x not in TYPES:
                errs.append("%s: type %r is not a JSON Schema type name" % (path, x))
    if "required" in s:
        r = s["required"]
        if not isinstance(r, list) or not all(isinstance(x, str) for x in r) or len(set(r)) != len(r):
            errs.append("%s: required must be a list of unique strings" % path)
        elif isinstance(s.get("properties"), dict):
            for x in r:
                if x not in s["properties"]:
                    errs.append("%s: required entry %r is not in properties" % (path, x))
    pats = []
    if "pattern" in s:
        pats.append(("pattern", s["pattern"]))
    if isinstance(s.get("patternProperties"), dict):
        pats.extend(("patternProperties key", k) for k in s["patternProperties"])
    for what, p in pats:
        if not isinstance(p, str):
            errs.append("%s: %s must be a string" % (path, what))
            continue
        try:
            re.compile(p)
        except re.error as ex:
            errs.append("%s: %s %r does not compile with Python re: %s" % (path, what, p, ex))
    for k in NUM_KW:
        if k in s:
            v = s[k]
            if draft == 4 and k in ("exclusiveMinimum", "exclusiveMaximum"):
                if not isinstance(v, bool):
                    errs.append("%s: %s must be a boolean in draft-04" % (path, k))
            elif not isnum(v):
                errs.append("%s: %s must be a number" % (path, k))
            elif k == "multipleOf" and v <= 0:
                errs.append("%s: multipleOf must be greater than 0" % path)
    for k in NONNEG_KW:
        if k in s:
            v = s[k]
            if not isnum(v) or v < 0 or float(v) != int(v):
                errs.append("%s: %s must be a non-negative integer" % (path, k))
    if "enum" in s and (not isinstance(s["enum"], list) or len(s["enum"]) == 0):
        errs.append("%s: enum must be a non-empty array" % path)
    if "$ref" in s:
        ref = s["$ref"]
        if not isinstance(ref, str):
            errs.append("%s: $ref must be a string" % path)
        elif ref.startswith("#") and not resolve(root, ref):
            errs.append("%s: $ref %r does not resolve inside the document" % (path, ref))
    for k in MAP_KW:
        if k in s:
            if not isinstance(s[k], dict):
                errs.append("%s: %s must be an object" % (path, k))
                continue
            for name, sub in s[k].items():
                check("%s/%s/%s" % (path, k, name), sub, draft, root, errs, count)
    for k in ONE_KW:
        if k in s:
            check("%s/%s" % (path, k), s[k], draft, root, errs, count)
    if "items" in s:
        if isinstance(s["items"], list):
            for i, sub in enumerate(s["items"]):
                check("%s/items/%d" % (path, i), sub, draft, root, errs, count)
        else:
            check("%s/items" % path, s["items"], draft, root, errs, count)
    for k in LIST_KW:
        if k in s:
            if not isinstance(s[k], list) or len(s[k]) == 0:
                errs.append("%s: %s must be a non-empty array" % (path, k))
                continue
            for i, sub in enumerate(s[k]):
                check("%s/%s/%d" % (path, k, i), sub, draft, root, errs, count)
    if isinstance(s.get("dependencies"), dict):
        for name, sub in s["dependencies"].items():
            if isinstance(sub, (dict, bool)):
                check("%s/dependencies/%s" % (path, name), sub, draft, root, errs, count)

bad = 0
for f in sys.argv[1:]:
    with open(f, encoding="utf-8") as h:
        doc = json.load(h)
    errs = []
    count = [0]
    if not isinstance(doc, dict) or doc.get("$schema") not in KNOWN:
        errs.append("#: the top-level $schema is not a known draft URI")
    check("#", doc, KNOWN.get(doc.get("$schema"), 2020) if isinstance(doc, dict) else 2020, doc, errs, count)
    for e in errs:
        print("SCHEMA-ERROR %s %s" % (f, e))
    print("schema %s: %d subschema(s) checked, %d problem(s)" % (f, count[0], len(errs)))
    bad += len(errs)
sys.exit(1 if bad else 0)
' "${SCHEMAS[@]}" >"$META_OUT" 2>&1; then
  cat -- "$META_OUT"
else
  cat -- "$META_OUT" >&2
  sc_fail "the JSON Schema structural meta-check failed (SCHEMA-ERROR lines above)"
fi
sc_result "json schemas checked: ${#SCHEMAS[@]} (parse, \$schema, structural meta-check)"
MANIFESTS=()
for f in "${JSON_FILES[@]}"; do
  case "$f" in
    experiments/manifests/*.json) MANIFESTS+=("$f") ;;
  esac
done
for f in ${MANIFESTS[@]+"${MANIFESTS[@]}"}; do
  if ! sc_validate_experiment_manifest "$f" structure; then
    printf 'EVIDENCE %s:\n%s\n' "$f" "$SC_MANIFEST_ERRORS" >&2
    sc_fail "experiment manifest $f fails structure validation"
  fi
  sc_log "experiment manifest $f: structure valid (approval.status=$(jq -r '.approval.status' "$f"))"
done
sc_result "experiment manifests validated (structure): ${#MANIFESTS[@]}"

# --- 12 and 13 ----------------------------------------------------------------------------------
if [[ "$SKIP_SBT" == true ]]; then
  sc_step sbt-check
  sc_warn "sbt check skipped (--skip-sbt): this is not a full check"
  sc_result "sbt-check skipped"
  sc_step test-report
  sc_result "test-report skipped (--skip-sbt)"
else
  sc_step sbt-check
  MARKER="$(sc_tmpfile sbt-start)"
  gate sbt -batch check
  sc_step test-report
  REPORT="$(sc_tmpfile test-report)"
  REPORTS=()
  while IFS= read -r f; do
    REPORTS+=("$f")
  done < <(find . -path ./.git -prune -o -type f -path '*/target/test-reports/*.xml' -newer "$MARKER" -print | LC_ALL=C sort)
  if [[ "${#REPORTS[@]}" -eq 0 ]]; then
    sc_fail "no JUnit XML report newer than the sbt check start under **/target/test-reports/"
  fi
  if ! python3 -I -c '
import sys, xml.etree.ElementTree as ET
t = f = e = s = 0
for path in sys.argv[1:]:
    root = ET.parse(path).getroot()
    suites = [root] if root.tag == "testsuite" else root.iter("testsuite")
    for su in suites:
        t += int(su.get("tests", 0)); f += int(su.get("failures", 0))
        e += int(su.get("errors", 0)); s += int(su.get("skipped", 0))
print("total=%d passed=%d failed=%d errors=%d skipped=%d" % (t, t - f - e - s, f, e, s))
' "${REPORTS[@]}" >"$REPORT"; then
    sc_fail "the JUnit XML reports could not be parsed"
  fi
  sc_result "tests $(cat -- "$REPORT") (reports: ${#REPORTS[@]})"
  if ! grep -q ' failed=0 errors=0 ' "$REPORT"; then
    sc_fail "the JUnit reports show failures or errors"
  fi
fi

# --- 14 -----------------------------------------------------------------------------------------
sc_step result
sc_step_done
sc_result "duration_seconds=$(( $(date +%s) - START_EPOCH ))"
if [[ "$SKIP_SBT" == true ]]; then
  sc_result "all gates passed except sbt-check and test-report, which were skipped (--skip-sbt): partial check"
else
  sc_result "all gates passed"
fi
