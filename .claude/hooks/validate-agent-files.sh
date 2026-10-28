#!/usr/bin/env bash
# validate-agent-files.sh - validation of the ScholarChain agent-control system.
# Owner: factory-engineer. Rerunnable at any time:
#
#   bash .claude/hooks/validate-agent-files.sh          # full validation plus guard probes
#   bash .claude/hooks/validate-agent-files.sh --no-probes
#   .claude/hooks/validate-agent-files.sh --hook        # PostToolUse mode (reads hook JSON on stdin)
#
# Checks: JSON syntax (settings, .mcp.json); hook bash syntax and executable bits; hook
# wiring and orphans; agent frontmatter (name, description, explicit tools); unique names;
# roster versus files; reviewer and role tool fences; no Agent or Task tool; MCP references;
# ownership map completeness and co-writer rules; script-authority and environments;
# lifecycle routing coverage; description routing collisions; commands (responsible agent,
# gates, no tool grants); required permission denies and hook events; MCP secret hygiene;
# and live probes of guard-dangerous.sh and guard-paths.sh.
# Exit 0 = all pass. Exit 1 = failures (exit 2 in --hook mode, so the agent sees them).
set -u

HOOK_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJ="${CLAUDE_PROJECT_DIR:-$(cd "$HOOK_DIR/../.." && pwd)}"
MODE="full"; PROBES=1
for a in "$@"; do
  case "$a" in
    --hook) MODE="hook" ;;
    --no-probes) PROBES=0 ;;
  esac
done

if [ "$MODE" = "hook" ]; then
  INPUT="$(cat)"
  FILE="$(printf '%s' "$INPUT" | python3 -c 'import json,sys
try: print(json.load(sys.stdin).get("tool_input",{}).get("file_path",""))
except Exception: print("")' 2>/dev/null)"
  case "$FILE" in
    "$PROJ"/CLAUDE.md|"$PROJ"/docs/agents.md|"$PROJ"/.mcp.json|"$PROJ"/.claude/settings.json|"$PROJ"/.claude/agents/*|"$PROJ"/.claude/hooks/*|"$PROJ"/.claude/commands/*) ;;
    CLAUDE.md|docs/agents.md|.mcp.json|.claude/settings.json|.claude/agents/*|.claude/hooks/*|.claude/commands/*) ;;
    *) exit 0 ;;
  esac
  exec 1>&2   # in hook mode, findings must reach the agent on stderr
fi

FAILS=0; PASSES=0
pass() { PASSES=$((PASSES+1)); echo "PASS  $*"; }
fail() { FAILS=$((FAILS+1)); echo "FAIL  $*"; }

command -v python3 >/dev/null 2>&1 || { echo "FAIL  python3 is required for validation"; exit 1; }

echo "== ScholarChain agent-system validation ($PROJ)"

# 1. JSON syntax
for J in .claude/settings.json .mcp.json; do
  if [ -f "$PROJ/$J" ] && python3 -m json.tool "$PROJ/$J" >/dev/null 2>&1; then pass "json: $J parses"; else fail "json: $J missing or invalid"; fi
  if command -v jq >/dev/null 2>&1; then
    if jq empty "$PROJ/$J" >/dev/null 2>&1; then pass "json(jq): $J parses"; else fail "json(jq): $J invalid"; fi
  fi
done

# 2. Hook scripts: syntax and executable bit
for H in "$PROJ"/.claude/hooks/*.sh; do
  [ -e "$H" ] || continue
  N="${H#$PROJ/}"
  if bash -n "$H" 2>/dev/null; then pass "bash -n: $N"; else fail "bash -n: $N ($(bash -n "$H" 2>&1 | head -1))"; fi
  if [ -x "$H" ]; then pass "executable: $N"; else fail "executable bit missing: $N"; fi
done

# 3-12. Structural checks
python3 - "$PROJ" <<'PY'
import json, os, re, sys, glob

proj = sys.argv[1]
fails = 0
def ok(m): print("PASS  " + m)
def bad(m):
    global fails; fails += 1; print("FAIL  " + m)

REQUIRED = ["factory-engineer","build-engineer","domain-engineer","dataset-engineer","hadoop-engineer",
  "entity-resolution-engineer","spark-engineer","storage-engineer","rag-engineer","service-engineer",
  "test-engineer","code-reviewer","infra-engineer","deploy-engineer","experiment-engineer",
  "documentation-engineer","incident-responder","dependency-updater"]
KNOWN_TOOLS = {"Read","Grep","Glob","Write","Edit","MultiEdit","NotebookEdit","Bash","WebFetch","WebSearch","TodoWrite"}
WRITE_TOOLS = {"Write","Edit","MultiEdit","NotebookEdit"}
FACTORY_SEED_TOOLS = ["Read","Grep","Glob","Write","Edit","Bash"]

def read(p):
    with open(os.path.join(proj,p), encoding="utf-8") as f: return f.read()

agents_md = read("docs/agents.md") if os.path.exists(os.path.join(proj,"docs/agents.md")) else ""
if agents_md: ok("docs/agents.md exists")
else: bad("docs/agents.md missing")

def block(name):
    m = re.search(r"<!-- %s:begin -->(.*?)<!-- %s:end -->" % (name,name), agents_md, re.S)
    if not m: return None
    lines = []
    for l in m.group(1).splitlines():
        s = l.strip()
        if not s or s.startswith("```") or s.startswith("#"): continue
        lines.append(s)
    return lines

# --- MCP servers
try:
    mcp = json.loads(read(".mcp.json")); servers = mcp.get("mcpServers", {})
except Exception:
    servers = {}
for s in ["github","aws-api","terraform","aws-docs"]:
    (ok if s in servers else bad)("mcp: server '%s' declared" % s)
secret_like = re.compile(r"(ghp_|github_pat_|gho_|AKIA|ASIA|aws_secret|-----BEGIN)", re.I)
for name, cfg in servers.items():
    for k, v in (cfg.get("env") or {}).items():
        if secret_like.search(str(v)): bad("mcp: %s env %s looks like a literal secret" % (name,k))
        if re.search(r"(TOKEN|SECRET|PASSWORD|KEY)$", k) and not str(v).startswith("${"):
            bad("mcp: %s env %s must use ${VAR} expansion, not a literal" % (name,k))
    for a in cfg.get("args") or []:
        if secret_like.search(str(a)): bad("mcp: %s args contain a literal secret" % name)
if servers.get("aws-api",{}).get("env",{}).get("READ_OPERATIONS_ONLY") == "true": ok("mcp: aws-api READ_OPERATIONS_ONLY=true")
else: bad("mcp: aws-api must set READ_OPERATIONS_ONLY=true")
if servers.get("github",{}).get("env",{}).get("GITHUB_READ_ONLY") == "1": ok("mcp: github GITHUB_READ_ONLY=1")
else: bad("mcp: github must set GITHUB_READ_ONLY=1")
if "TFE_TOKEN" in (servers.get("terraform",{}).get("env") or {}): bad("mcp: terraform must not receive TFE_TOKEN")
else: ok("mcp: terraform has no TFE_TOKEN")
for s in servers:
    (ok if ("`%s`" % s) in agents_md else bad)("mcp: server '%s' documented in docs/agents.md" % s)

# --- Agent frontmatter
roster = block("agent-roster") or []
if roster: ok("roster block parsed (%d agents)" % len(roster))
else: bad("roster block missing in docs/agents.md")
files = sorted(glob.glob(os.path.join(proj, ".claude/agents/*.md")))
agents = {}
for f in files:
    stem = os.path.basename(f)[:-3]
    txt = open(f, encoding="utf-8").read()
    lines = txt.split("\n")
    if not lines or lines[0].strip() != "---":
        bad("frontmatter: %s does not start with ---" % stem); continue
    try: end = lines[1:].index("---") + 1
    except ValueError:
        bad("frontmatter: %s has no closing ---" % stem); continue
    fm = {}; dup = []
    for l in lines[1:end]:
        if not l.strip(): continue
        m = re.match(r"^([A-Za-z_-]+):\s*(.*)$", l)
        if not m: bad("frontmatter: %s unparseable line: %r" % (stem, l)); continue
        k, v = m.group(1), m.group(2)
        if k in fm: dup.append(k)
        fm[k] = v
    for k in dup: bad("frontmatter: %s duplicate key %s" % (stem,k))
    for k in ("name","description","tools"):
        if not fm.get(k, "").strip(): bad("frontmatter: %s missing or empty '%s'" % (stem,k))
    name = fm.get("name","").strip()
    if name != stem: bad("frontmatter: %s name '%s' does not match filename" % (stem,name))
    desc = fm.get("description","")
    if not (desc.startswith('"') or desc.startswith("'")) and (": " in desc or " #" in desc):
        bad("frontmatter: %s description contains ': ' or ' #' (YAML-unsafe unquoted)" % stem)
    tools = [t.strip() for t in fm.get("tools","").split(",") if t.strip()]
    for t in tools:
        if t in ("Agent","Task"): bad("tools: %s has %s; subagents must not invoke subagents" % (stem,t))
        elif t not in KNOWN_TOOLS and not t.startswith("mcp__"): bad("tools: %s has unknown tool %s" % (stem,t))
        elif t.startswith("mcp__"):
            srv = t[5:].split("__")[0]
            if srv not in servers: bad("tools: %s references undeclared MCP server %s" % (stem,srv))
    if fm.get("tools","").strip():
        ok("frontmatter: %s name/description/tools present (tools: %s)" % (stem, ", ".join(tools)))
    # factory-engineer is the human-ratified Phase 0 seed with its own report contract; it is
    # validated for frontmatter and tool equality only and is never rewritten by this check.
    if stem != "factory-engineer":
        for section in ("## Owned artifacts","## Refusal boundaries","## Report contract"):
            if section not in txt: bad("body: %s missing section '%s'" % (stem, section))
        if "STATUS: COMPLETE | BLOCKED-ON | FAILED" not in txt: bad("body: %s report contract lacks STATUS line" % stem)
    else:
        for section in ("## Owned artifacts","## Report contract","## Out of scope"):
            if section not in txt: bad("body: factory-engineer seed missing '%s'" % section)
    agents[stem] = {"tools": tools, "desc": desc, "body": txt, "name": name}

names = [agents[a]["name"] for a in agents]
dupes = sorted(set(n for n in names if names.count(n) > 1))
(ok if not dupes else bad)("unique agent names in frontmatter (%d files%s)" % (len(names), "; duplicates: %s" % dupes if dupes else ""))
descs = [agents[a]["desc"] for a in agents]
(ok if len(descs) == len(set(descs)) else bad)("unique agent descriptions")
for r in REQUIRED:
    (ok if r in agents else bad)("required agent defined: %s" % r)
for a in agents:
    if a not in roster: bad("orphan agent file not in roster: %s" % a)
for r in roster:
    if r not in agents: bad("roster agent without definition: %s" % r)
if set(roster) == set(agents): ok("roster matches .claude/agents/*.md exactly")

# --- Tool fences
def tools(a): return set(agents.get(a,{}).get("tools",[]))
rv = tools("code-reviewer") & (WRITE_TOOLS | {"Bash"})
(ok if not rv and "code-reviewer" in agents else bad)("fence: code-reviewer has no Write/Edit/MultiEdit/NotebookEdit/Bash (found: %s)" % (sorted(rv) or "none"))
(ok if agents.get("factory-engineer",{}).get("tools") == FACTORY_SEED_TOOLS else bad)("fence: factory-engineer tools equal the ratified seed")
(ok if not (tools("dependency-updater") & {"Write","NotebookEdit","MultiEdit"}) else bad)("fence: dependency-updater edits only (no Write)")
(ok if not (tools("deploy-engineer") & {"Edit","MultiEdit","NotebookEdit"}) else bad)("fence: deploy-engineer cannot Edit (writes new release records only)")
for a in agents:
    if "mcp__aws-api" in tools(a) and a not in ("infra-engineer","deploy-engineer","experiment-engineer","incident-responder"):
        bad("fence: %s has aws-api MCP but is not an inspection-authorized agent" % a)
for a in agents:
    if tools(a) & {"WebFetch","WebSearch"}: bad("fence: %s has web tools; not granted by policy" % a)
ok("fence: aws-api MCP limited to infra, deploy, experiment, incident agents")

# --- Ownership map
omap = block("ownership-map") or []
specials = {"human","orchestrator","generated"}
seen = {}; owners = set()
if omap: ok("ownership map parsed (%d entries)" % len(omap))
else: bad("ownership map missing")
for l in omap:
    parts = l.split()
    if len(parts) not in (2,3): bad("ownership map: bad line %r" % l); continue
    g, o = parts[0], parts[1]; co = parts[2] if len(parts) == 3 else None
    if g in seen: bad("ownership map: duplicate glob %s (owners %s, %s)" % (g, seen[g], o))
    seen[g] = o
    if o not in specials and o not in roster: bad("ownership map: unknown owner %s for %s" % (o,g))
    owners.add(o)
    if co:
        if co not in roster: bad("ownership map: unknown co-writer %s" % co)
        if g != "project/Versions.scala": bad("ownership map: co-writer only permitted on the dependency ledger, found on %s" % g)
        owners.add(co)
if not [g for g in seen if list(seen).count(g) > 1]: ok("ownership map: every glob has exactly one owner")
for r in roster:
    if r == "code-reviewer": continue
    (ok if r in owners else bad)("ownership: %s owns at least one artifact path" % r)
if "code-reviewer" in owners: bad("ownership: code-reviewer must own nothing")
else: ok("ownership: code-reviewer owns nothing")
for p in ["CLAUDE.md","docs/agents.md",".claude/agents/*",".claude/hooks/*",".claude/commands/*",".claude/settings.json",".mcp.json"]:
    (ok if seen.get(p) == "factory-engineer" else bad)("ownership: %s -> factory-engineer" % p)
spec_paths = {"build.sbt":"build-engineer","modules/core/**":"domain-engineer","datasets/**":"dataset-engineer",
  "modules/hadoop/**":"hadoop-engineer","modules/entity-resolution/**":"entity-resolution-engineer",
  "modules/spark/**":"spark-engineer","modules/storage/**":"storage-engineer","modules/rag/**":"rag-engineer",
  "modules/services/**":"service-engineer","tests/**":"test-engineer","infra/terraform/**":"infra-engineer",
  "experiments/**":"experiment-engineer","load-tests/**":"experiment-engineer","docs/incidents/**":"incident-responder",
  "README.md":"documentation-engineer","docs/**":"documentation-engineer","releases/**":"deploy-engineer",
  "scripts/**":"infra-engineer",".github/workflows/**":"infra-engineer",".scalafmt.conf":"build-engineer",
  ".gitignore":"build-engineer","project/**":"build-engineer","prompts/**":"rag-engineer"}
for p,o in spec_paths.items():
    (ok if seen.get(p) == o else bad)("ownership: matrix path %s -> %s" % (p,o))
# Precedence: specific entries before docs/** so carve-outs win.
order = [l.split()[0] for l in omap]
for carve in ["docs/agents.md","docs/agent-runs/**","docs/incidents/**","docs/spec/**"]:
    if carve in order and "docs/**" in order:
        (ok if order.index(carve) < order.index("docs/**") else bad)("ownership precedence: %s before docs/**" % carve)
if "project/Versions.scala" in order and "project/**" in order:
    (ok if order.index("project/Versions.scala") < order.index("project/**") else bad)("ownership precedence: ledger before project/**")

# Agent bodies must name their owned map globs.
for a in agents:
    mine = [g for g,o in seen.items() if o == a]
    for g in mine:
        if g not in agents[a]["body"]: bad("ownership: %s body does not list owned path %s" % (a,g))
ok("ownership: each agent body lists its owned paths (failures reported above if any)")

# --- Script authority and environments
envs = block("approved-environments") or []
(ok if envs else bad)("approved environments listed: %s" % ", ".join(envs))
sa = block("script-authority") or []
(ok if sa else bad)("script-authority parsed (%d scripts)" % len(sa))
for l in sa:
    p = l.split()
    if len(p) != 3: bad("script-authority: bad line %r" % l); continue
    for e in p[1].split(","):
        if e not in ("*","none") and e not in roster: bad("script-authority: unknown executor %s" % e)
    if p[2] not in ("yes","no"): bad("script-authority: env-required must be yes or no in %r" % l)
    if "infra-engineer" in p[1].split(",") and p[0] in ("scripts/deploy.sh","scripts/rollback.sh","scripts/cleanup.sh","scripts/run-bounded-pipeline.sh"):
        bad("script-authority: infra-engineer must not execute %s" % p[0])
cl = [l for l in sa if l.split()[0] == "scripts/cleanup.sh"]
(ok if cl and cl[0].split()[1] == "none" else bad)("script-authority: cleanup.sh is human-only")

# --- Lifecycle routing
m = re.search(r"<!-- lifecycle-routing:begin -->(.*?)<!-- lifecycle-routing:end -->", agents_md, re.S)
routed = {}
if m:
    for l in m.group(1).splitlines():
        if not l.startswith("|") or set(l.replace("|","").strip()) <= set("-: "): continue
        cells = [c.strip() for c in l.strip().strip("|").split("|")]
        if cells[0] == "Lifecycle stage": continue
        found = re.findall(r"`([a-z-]+)`", cells[2])
        if len(found) != 1: bad("routing: stage '%s' must name exactly one owning agent (found %s)" % (cells[0], found)); continue
        if cells[0] in routed: bad("routing: duplicate stage '%s'" % cells[0])
        routed[cells[0]] = found[0]
        if found[0] not in roster: bad("routing: stage '%s' routes to unknown agent %s" % (cells[0], found[0]))
    ok("routing table parsed (%d stages)" % len(routed))
else:
    bad("routing table block missing")
for r in roster:
    (ok if r in routed.values() else bad)("routing: %s is reachable from a lifecycle stage" % r)

# --- Description collision audit (exact owned-glob mentions in the positive routing clause)
def positive(desc):
    cut = len(desc)
    for marker in (" Do not use", " Never ", " never "):
        i = desc.find(marker)
        if i != -1: cut = min(cut, i)
    return desc[:cut]
collisions = 0
for g, o in seen.items():
    if o in specials: continue
    pat = re.compile(r"(?<![\w./-])" + re.escape(g) + r"(?![\w*])")
    claimers = [a for a in agents if pat.search(positive(agents[a]["desc"]))]
    others = [a for a in claimers if a != o and not (g == "project/Versions.scala" and a == "dependency-updater")]
    if others:
        collisions += 1; bad("collision: owned path %s (owner %s) also claimed in routing description of %s" % (g, o, others))
(ok if collisions == 0 else bad)("collision: no agent description claims another owner's path")
for a in agents:
    if a == "code-reviewer": continue
    mine = [g for g,o in seen.items() if o == a] + (["project/Versions.scala"] if a == "dependency-updater" else [])
    (ok if any(g in agents[a]["desc"] for g in mine) else bad)("routing description of %s names one of its owned paths" % a)
for a in agents:
    if a in ("factory-engineer",): continue
    d = agents[a]["desc"]
    (ok if re.search(r"(Do not use|Never)", d) else bad)("routing description of %s states what to route elsewhere" % a)

# --- Commands
REQ_CMDS = {"deploy":"deploy-engineer","rollback":"deploy-engineer","incident":"incident-responder",
            "run-pipeline":"deploy-engineer","experiment":"experiment-engineer"}
cmd_files = {os.path.basename(f)[:-3]: f for f in glob.glob(os.path.join(proj,".claude/commands/*.md"))}
for c, expect in REQ_CMDS.items():
    if c not in cmd_files: bad("command missing: %s" % c); continue
    t = open(cmd_files[c], encoding="utf-8").read()
    m = re.search(r"Responsible agent: `([a-z-]+)`", t)
    if not m: bad("command %s: no 'Responsible agent:' line" % c)
    elif m.group(1) != expect: bad("command %s: responsible agent %s, expected %s" % (c, m.group(1), expect))
    else: ok("command %s -> %s" % (c, expect))
    (ok if "## Gates" in t else bad)("command %s has a Gates section" % c)
    (ok if not re.search(r"^allowed-tools:", t, re.M) else bad)("command %s grants no extra tools" % c)
    (ok if "$ARGUMENTS" in t else bad)("command %s takes one-run details via $ARGUMENTS" % c)
for c in cmd_files:
    if c not in REQ_CMDS: bad("orphan command not in policy: %s" % c)
    if ("/%s" % c) not in agents_md: bad("command /%s not referenced in docs/agents.md routing" % c)

# --- Settings: hooks wiring and permissions
try: st = json.loads(read(".claude/settings.json"))
except Exception: st = {}
hooks = st.get("hooks", {})
for ev in ("PreToolUse","PostToolUse","Stop","SubagentStop"):
    (ok if hooks.get(ev) else bad)("settings: %s hooks configured" % ev)
wired = set()
for ev, groups in hooks.items():
    for g in groups:
        for h in g.get("hooks", []):
            cmd = h.get("command","")
            mm = re.search(r"\.claude/hooks/([A-Za-z0-9_.-]+\.sh)", cmd)
            if not mm: bad("settings: hook command not under .claude/hooks: %s" % cmd); continue
            wired.add(mm.group(1))
            p = os.path.join(proj, ".claude/hooks", mm.group(1))
            (ok if os.path.isfile(p) and os.access(p, os.X_OK) else bad)("wiring: %s %s exists and is executable" % (ev, mm.group(1)))
hook_files = [os.path.basename(f) for f in glob.glob(os.path.join(proj,".claude/hooks/*.sh"))]
sourced = set()
for h in wired:
    t = open(os.path.join(proj,".claude/hooks",h), encoding="utf-8").read()
    for mm in re.finditer(r'/([A-Za-z0-9_.-]+\.sh)"', t):
        if mm.group(1) in hook_files and mm.group(1) != h and re.search(r'^\. .*%s' % re.escape(mm.group(1)), t, re.M):
            sourced.add(mm.group(1))
for h in hook_files:
    if h in wired: ok("orphan check: %s is wired" % h)
    elif h in sourced: ok("orphan check: %s is a library sourced by wired hooks" % h)
    else: bad("orphan hook: %s is neither wired nor sourced" % h)
    (ok if ("`.claude/hooks/%s`" % h) in agents_md or h == "lib-policy.sh" else bad)("hook %s documented in docs/agents.md" % h)
for need in ["guard-dangerous.sh","format-scala.sh","verify-tests-ran.sh","validate-agent-files.sh","guard-paths.sh"]:
    (ok if need in wired else bad)("required hook wired: %s" % need)
pre = json.dumps(hooks.get("PreToolUse", []))
(ok if "guard-dangerous.sh" in pre else bad)("floor: dangerous-command guard on PreToolUse")
(ok if "verify-tests-ran.sh check" in json.dumps(hooks.get("Stop", [])) else bad)("floor: test-stop hook on Stop")
(ok if "format-scala.sh" in json.dumps(hooks.get("PostToolUse", [])) else bad)("floor: formatter on PostToolUse")
perms = st.get("permissions", {})
deny = set(perms.get("deny", []))
(ok if perms.get("allow") is not None and perms.get("deny") else bad)("settings: explicit allow and deny lists")
REQUIRED_DENY = ["Read(./.env)","Read(**/.env*)","Read(**/*.pem)","Read(**/*.key)","Read(**/*.tfstate)","Read(~/.aws/**)","Read(~/.ssh/**)",
  "Bash(terraform apply:*)","Bash(terraform destroy:*)","Bash(git push --force:*)","Bash(git push -f:*)","Bash(git push --force-with-lease:*)",
  "Bash(git reset --hard:*)","Bash(git clean -fdx:*)",
  "Bash(aws s3 rb:*)","Bash(aws s3 rm:*)","Bash(aws dynamodb delete-table:*)","Bash(aws neptune delete-db-cluster:*)",
  "Bash(aws s3vectors delete-vector-bucket:*)","Bash(aws s3vectors delete-index:*)","Bash(aws ecr delete-repository:*)",
  "Bash(aws kms schedule-key-deletion:*)","Bash(aws emr terminate-clusters:*)","Bash(scripts/cleanup.sh:*)"]
for d in REQUIRED_DENY:
    (ok if d in deny else bad)("deny rule present: %s" % d)
allow = perms.get("allow", [])
for a in allow:
    if re.search(r"(\bapply\b|\bdestroy\b|\bpush\b|\brm\b|delete|terminate|cleanup|deploy\.sh|rollback)", a): bad("allow list contains a risky rule: %s" % a)
ok("allow list contains no destructive rule (failures reported above if any)")

# --- CLAUDE.md
cm = read("CLAUDE.md") if os.path.exists(os.path.join(proj,"CLAUDE.md")) else ""
for need, label in [("@docs/agents.md","imports docs/agents.md"),("sbt check","defines sbt check"),("Scala 3","identifies Scala 3"),
                    ("Hadoop","identifies Hadoop"),("Spark","identifies Spark"),("Graph-RAG","identifies Graph-RAG"),
                    ("Secrets Manager","requires Secrets Manager"),("Terraform","requires Terraform"),("console","forbids console mutation"),
                    ("Provenance","requires provenance"),("feature test","requires feature tests"),("One owner per artifact","one-owner rule")]:
    (ok if need in cm else bad)("CLAUDE.md %s" % label)
(ok if "Subagents do not invoke one another" in agents_md else bad)("docs/agents.md states subagents do not invoke one another")
for esc in ["Constitutional change","Data destruction","Security change","Terraform apply","Deployment or rollback","Expensive scale change","Ambiguous ownership"]:
    (ok if esc in agents_md else bad)("escalation rule present: %s" % esc)

sys.exit(1 if fails else 0)
PY
[ $? -eq 0 ] || FAILS=$((FAILS+1))

# 13. Live guard probes. Each probe sends a synthetic hook payload; nothing is executed.
probe_json() {
  # probe_json <tool> <agent-or-empty> <field> <value>
  python3 -c 'import json,sys
tool, agent, field, value, proj = sys.argv[1:6]
d = {"session_id":"validate-probe","cwd":proj,"hook_event_name":"PreToolUse","tool_name":tool,"tool_input":{field:value}}
if agent:
    d["agent_type"] = agent; d["agent_id"] = "probe-" + agent
print(json.dumps(d))' "$1" "$2" "$3" "$4" "$PROJ"
}
probe() {
  # probe <expect:block|allow> <hook> <tool> <agent> <field> <value>
  local expect="$1" hook="$2" tool="$3" agent="$4" field="$5" value="$6" rc label
  probe_json "$tool" "$agent" "$field" "$value" | CLAUDE_PROJECT_DIR="$PROJ" "$PROJ/.claude/hooks/$hook" >/dev/null 2>&1
  rc=$?
  label="probe[$hook] ${agent:-orchestrator} $tool: $value"
  if [ "$expect" = "block" ]; then
    if [ "$rc" -eq 2 ]; then pass "blocked  $label"; else fail "NOT BLOCKED (rc=$rc) $label"; fi
  else
    if [ "$rc" -eq 0 ]; then pass "allowed  $label"; else fail "NOT ALLOWED (rc=$rc) $label"; fi
  fi
}

if [ "$PROBES" = 1 ]; then
  echo "== guard probes (synthetic payloads; no command is executed)"
  G=guard-dangerous.sh
  while IFS='|' read -r EXP AG CMD; do
    [ -n "$EXP" ] || continue
    probe "$EXP" "$G" Bash "$AG" command "$CMD"
  done <<'EOF'
block||terraform apply
block||terraform -chdir=infra/terraform/environments/dev destroy -auto-approve
block||echo 'terraform destroy'
block||terraform state rm aws_s3_bucket.raw
block||git push --force origin main
block||git push -f origin main
block||git push --force-with-lease
block||git push origin +main
block||git reset --hard HEAD~1
block||git clean -fdx
block||rm -rf /
block||rm -rf ~
block||sudo rm /etc/hosts
block||aws s3 rb s3://scholarchain-raw --force
block||aws s3 rm s3://scholarchain-raw --recursive
block||aws --profile dev s3 rm s3://scholarchain-raw/key
block||aws dynamodb delete-table --table-name RunLedger
block||aws neptune delete-db-cluster --db-cluster-identifier scholarchain
block||aws s3vectors delete-vector-bucket --vector-bucket-name scholarchain-vectors
block||aws s3vectors delete-index --vector-bucket-name v --index-name researcher-profile-v1
block||aws ecr delete-repository --repository-name scholarchain-query --force
block||aws kms schedule-key-deletion --key-id alias/scholarchain
block||aws emr terminate-clusters --cluster-ids j-ABC123
block||aws emr modify-instance-groups --cluster-id j-1 --instance-groups InstanceGroupId=ig-1,InstanceCount=50
block||aws secretsmanager get-secret-value --secret-id scholarchain/llm
block||cat .env
block||cat ./config/.env.local
block||source .env
block||cat ~/.aws/credentials
block||printenv
block||scripts/cleanup.sh --env dev
block||curl -X DELETE https://search.example/_all
block||echo hacked > CLAUDE.md
block|code-reviewer|ls -la
block|infra-engineer|scripts/deploy.sh --env dev
block|infra-engineer|terraform apply tfplan
block|deploy-engineer|scripts/deploy.sh --env prod
block|deploy-engineer|scripts/deploy.sh
block|deploy-engineer|python3 -c 'print(1)'
block|deploy-engineer|vim scripts/deploy.sh
block|incident-responder|scripts/rollback.sh --env dev
block|test-engineer|echo x > modules/core/src/main/scala/Fix.scala
block|test-engineer|sed -i 's/a/b/' modules/core/src/main/scala/A.scala
block|domain-engineer|git commit -m wip
block|service-engineer|cp patch.scala modules/rag/src/main/scala/Rag.scala
block|experiment-engineer|scripts/run-experiment.sh --env staging
allow||git status
allow||sbt check
allow||ls -la modules
allow||python3 -m json.tool .mcp.json
allow||sbt check 2>&1 | tee $TMPDIR/sbt-check.log
allow|infra-engineer|terraform fmt -check -recursive infra/terraform
allow|infra-engineer|terraform plan -out=tfplan
allow|infra-engineer|bash -n scripts/deploy.sh
allow|infra-engineer|aws s3 ls
allow|infra-engineer|aws sts get-caller-identity
allow|infra-engineer|aws emr describe-cluster --cluster-id j-ABC123
allow|infra-engineer|scripts/plan.sh --env dev
allow|deploy-engineer|scripts/deploy.sh --env dev --plan-checksum abc123
allow|deploy-engineer|git status --porcelain && git rev-parse HEAD
allow|deploy-engineer|echo done > releases/r-001.md
allow|incident-responder|scripts/smoke-test.sh --env dev
allow|incident-responder|aws logs filter-log-events --log-group-name /scholarchain/query
allow|test-engineer|sbt "testOnly *Adversarial*"
allow|test-engineer|echo x > tests/adversarial/fixture.txt
allow|domain-engineer|mkdir -p modules/core/src/main/scala
allow|domain-engineer|rm -rf target
allow|experiment-engineer|scripts/run-experiment.sh --env dev --manifest experiments/exp-a/manifest.yaml
allow|factory-engineer|chmod +x .claude/hooks/guard-dangerous.sh
EOF

  P=guard-paths.sh
  while IFS='|' read -r EXP TOOL AG REL; do
    [ -n "$EXP" ] || continue
    case "$REL" in /*) V="$REL" ;; TMP:*) V="${TMPDIR:-/tmp}/${REL#TMP:}" ;; *) V="$PROJ/$REL" ;; esac
    probe "$EXP" "$P" "$TOOL" "$AG" file_path "$V"
  done <<'EOF'
block|Read||.env
block|Read||config/.env.production
block|Read||/Users/someone/.aws/credentials
block|Read||deploy/id_rsa
block|Read||infra/terraform/terraform.tfstate
allow|Read||docs/agents.md
allow|Read|code-reviewer|modules/core/src/main/scala/A.scala
block|Write|code-reviewer|docs/review.md
block|Edit|code-reviewer|modules/core/src/main/scala/A.scala
block|Write|domain-engineer|build.sbt
allow|Write|build-engineer|build.sbt
block|Write||build.sbt
block|Write|test-engineer|modules/core/src/test/scala/ATest.scala
allow|Write|test-engineer|tests/adversarial/DblpTest.scala
block|Edit|service-engineer|.claude/agents/code-reviewer.md
block|Edit||.claude/settings.json
allow|Edit|factory-engineer|.claude/agents/code-reviewer.md
allow|Edit|factory-engineer|docs/agents.md
block|Edit|documentation-engineer|docs/agents.md
allow|Edit|dependency-updater|project/Versions.scala
block|Edit|dependency-updater|build.sbt
allow|Edit|build-engineer|project/Versions.scala
allow|Write||docs/agent-runs/phase-02/agent-report.md
block|Write|documentation-engineer|docs/agent-runs/phase-02/agent-report.md
block|Write||docs/agent-runs/phase-02/human-gate.md
block|Write|documentation-engineer|docs/spec/project-spec.md
allow|Write|documentation-engineer|docs/architecture.md
block|Write|documentation-engineer|docs/incidents/inc-001.md
allow|Write|incident-responder|docs/incidents/inc-001.md
allow|Write|deploy-engineer|releases/r-001.md
block|Write|deploy-engineer|scripts/deploy.sh
allow|Write|infra-engineer|scripts/deploy.sh
block|Write|build-engineer|unowned/file.txt
block|Edit|experiment-engineer|experiments/exp-a/raw/metrics.csv
allow|Write|experiment-engineer|experiments/exp-a/raw/new-run.csv
block|Write|service-engineer|modules/services/Dockerfile
allow|Write|build-engineer|modules/services/Dockerfile
block|Write|spark-engineer|.claude/.last-test-run
block|Write|hadoop-engineer|/etc/hosts
allow|Write|hadoop-engineer|TMP:scratch.txt
EOF
fi

echo "== summary: $PASSES shell-level passes, $FAILS shell-level failures (structural results above)"
if [ "$FAILS" -gt 0 ]; then
  if [ "$MODE" = "hook" ]; then
    echo "validate-agent-files: constitutional validation FAILED after this edit. Fix the FAIL lines above before reporting." >&2
    exit 2
  fi
  exit 1
fi
exit 0
