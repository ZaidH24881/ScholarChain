#!/usr/bin/env bash
# validate-agent-files.sh - validation of the ScholarChain agent-control system.
# Owner: factory-engineer. Rerunnable at any time:
#
#   bash .claude/hooks/validate-agent-files.sh          # full validation plus guard probes
#   bash .claude/hooks/validate-agent-files.sh --no-probes
#   bash .claude/hooks/validate-agent-files.sh --no-selftest   # skip .claude/hooks/tests/*.sh
#   .claude/hooks/validate-agent-files.sh --hook        # PostToolUse mode (reads hook JSON on stdin)
#
# Checks: JSON syntax (settings, .mcp.json); hook and hook-test bash syntax and executable
# bits; hook wiring and orphans; agent frontmatter (name, description, explicit tools);
# unique names; roster versus files; reviewer and role tool fences; no Agent or Task tool;
# MCP references; report contracts (COMMANDS RUN lists every tool call); ownership map
# completeness and co-writer rules; script-authority and environments; lifecycle routing
# coverage; description routing collisions; commands (responsible agent, gates, no tool
# grants); required permission denies and hook events; MCP secret hygiene; roster-only
# artifact work; live probes of guard-dangerous.sh and guard-paths.sh; and the
# self-contained hook tests in .claude/hooks/tests/ (any failing check fails validation).
# Exit 0 = all pass. Exit 1 = failures (exit 2 in --hook mode, so the agent sees them).
set -u

HOOK_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJ="${CLAUDE_PROJECT_DIR:-$(cd "$HOOK_DIR/../.." && pwd)}"
MODE="full"; PROBES=1; SELFTEST=1
# Hook tests call this validator; never recurse into them from inside a hook test.
[ "${SC_HOOKTEST_ACTIVE:-0}" = 1 ] && SELFTEST=0
for a in "$@"; do
  case "$a" in
    --hook) MODE="hook" ;;
    --no-probes) PROBES=0 ;;
    --no-selftest) SELFTEST=0 ;;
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
for H in "$PROJ"/.claude/hooks/*.sh "$PROJ"/.claude/hooks/tests/*.sh; do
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
COMMANDS_RUN_LINE = ('COMMANDS RUN: every tool call in order, including read-only Read, Grep, Glob, and MCP calls, '
                     'not only shell commands; "none" only if no tool was called')

def read(p):
    with open(os.path.join(proj,p), encoding="utf-8") as f: return f.read()

agents_md = read("docs/agents.md") if os.path.exists(os.path.join(proj,"docs/agents.md")) else ""
cm_text = read("CLAUDE.md") if os.path.exists(os.path.join(proj,"CLAUDE.md")) else ""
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
for s in ["github","terraform","aws-docs"]:
    (ok if s in servers else bad)("mcp: server '%s' declared" % s)
# Phase 11 ruling 7: no AWS API MCP server is used in this project.
(ok if "aws-api" not in servers else bad)("mcp: aws-api server not declared (ruling 7)")
secret_like = re.compile(r"(ghp_|github_pat_|gho_|AKIA|ASIA|aws_secret|-----BEGIN)", re.I)
for name, cfg in servers.items():
    for k, v in (cfg.get("env") or {}).items():
        if secret_like.search(str(v)): bad("mcp: %s env %s looks like a literal secret" % (name,k))
        if re.search(r"(TOKEN|SECRET|PASSWORD|KEY)$", k) and not str(v).startswith("${"):
            bad("mcp: %s env %s must use ${VAR} expansion, not a literal" % (name,k))
    for a in cfg.get("args") or []:
        if secret_like.search(str(a)): bad("mcp: %s args contain a literal secret" % name)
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
    # Report contract: COMMANDS RUN must list every tool call, not only shell commands.
    rc_part = txt.split("## Report contract", 1)[1] if "## Report contract" in txt else ""
    if stem != "factory-engineer":
        cr = [l for l in rc_part.splitlines() if l.startswith("COMMANDS RUN:")]
        if len(cr) == 1 and cr[0].strip() == COMMANDS_RUN_LINE:
            ok("report contract: %s COMMANDS RUN lists every tool call" % stem)
        else:
            bad("report contract: %s COMMANDS RUN must be exactly %r (found %r)" % (stem, COMMANDS_RUN_LINE, cr))
    else:
        if "every tool call" in rc_part and "Read, Grep, Glob, and MCP calls" in rc_part:
            ok("report contract: factory-engineer requires every tool call to be listed")
        else:
            bad("report contract: factory-engineer must require every tool call (including Read, Grep, Glob, and MCP calls) to be listed")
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
aws_api_agents = []
for a in agents:
    if any(t == "mcp__aws-api" or t.startswith("mcp__aws-api__") for t in tools(a)):
        aws_api_agents.append(a)
        bad("fence: %s has aws-api MCP; removed by Phase 11 ruling 7" % a)
for a in agents:
    if tools(a) & {"WebFetch","WebSearch"}: bad("fence: %s has web tools; not granted by policy" % a)
if not aws_api_agents: ok("fence: no agent has aws-api MCP (ruling 7)")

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
# Phase 13 human rulings Q2 (3) and (4): approval records are human-owned and take precedence
# over releases/**; evidence/** is written only by scripts/collect-evidence.sh (evidence/<utc>-<sha12>/)
# and the human-run scripts/archive-evidence.sh (evidence/<name>-cloudwatch/); no tool call writes either.
(ok if seen.get("releases/approvals/**") == "human" else bad)("ownership: releases/approvals/** -> human")
if "releases/approvals/**" in order and "releases/**" in order:
    (ok if order.index("releases/approvals/**") < order.index("releases/**") else bad)("ownership precedence: releases/approvals/** before releases/**")
else:
    bad("ownership precedence: releases/approvals/** and releases/** must both be in the map")
(ok if seen.get("evidence/**") == "generated" else bad)("ownership: evidence/** -> generated")
# Phase 14 human rulings D9 and D10: the script-written JSON release records are generated and take
# precedence over releases/**; the Markdown deployment report stays with deploy-engineer.
for g in ("releases/deployments/*.json","releases/pipeline-runs/*.json","releases/load-runs/*.json"):
    (ok if seen.get(g) == "generated" else bad)("ownership: %s -> generated" % g)
    if g in order and "releases/**" in order:
        (ok if order.index(g) < order.index("releases/**") else bad)("ownership precedence: %s before releases/**" % g)
    else:
        bad("ownership precedence: %s and releases/** must both be in the map" % g)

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
    if "infra-engineer" in p[1].split(",") and p[0] in ("scripts/deploy.sh","scripts/rollback.sh","scripts/cleanup.sh","scripts/run-bounded-pipeline.sh","scripts/load-stores.sh"):
        bad("script-authority: infra-engineer must not execute %s" % p[0])
cl = [l for l in sa if l.split()[0] == "scripts/cleanup.sh"]
(ok if cl and cl[0].split()[1] == "none" else bad)("script-authority: cleanup.sh is human-only")
# Phase 12 rulings-02 item 1: scripts that change AWS state or spend money are human-only.
# Phase 12 rulings-04 item 3: run-experiment.sh and archive-evidence.sh, as specified, call AWS or paid APIs.
# Phase 14 human rulings D4 (work order 13): load-stores.sh uploads and loads data; human-only before it exists.
# cleanup.sh stays last: it is checked separately above.
HUMAN_ONLY_SCRIPTS = ("scripts/deploy.sh","scripts/rollback.sh","scripts/run-bounded-pipeline.sh",
                      "scripts/run-experiment.sh","scripts/archive-evidence.sh","scripts/load-stores.sh",
                      "scripts/cleanup.sh")
for hs in HUMAN_ONLY_SCRIPTS[:-1]:
    hl = [l for l in sa if l.split()[0] == hs]
    (ok if hl and hl[0].split()[1] == "none" else bad)("script-authority: %s is human-only" % hs.split("/")[1])
ck = [l for l in sa if l.split()[0] == "scripts/check.sh"]
(ok if ck and ck[0].split()[1] == "*" else bad)("script-authority: check.sh runs under any agent")
# Phase 13 human rulings Q2 (1) and (2): the local-only evidence collector runs under any agent;
# the read-only release-tree check runs only under deploy-engineer and infra-engineer.
ce = [l for l in sa if l.split()[0] == "scripts/collect-evidence.sh"]
(ok if ce and len(ce[0].split()) == 3 and ce[0].split()[1] == "*" else bad)("script-authority: collect-evidence.sh runs under any agent (*)")
vr = [l for l in sa if l.split()[0] == "scripts/verify-release-tree.sh"]
(ok if vr and len(vr[0].split()) == 3 and vr[0].split()[1] == "deploy-engineer,infra-engineer" and vr[0].split()[2] == "yes" else bad)(
    "script-authority: verify-release-tree.sh executors are exactly deploy-engineer,infra-engineer, env-required yes")
# Phase 12 WO 10 (B08-9): these scripts require --env, so the table must say env-required yes.
for es in ("scripts/package.sh","scripts/cleanup.sh","scripts/load-stores.sh"):
    el = [l for l in sa if l.split()[0] == es]
    (ok if el and len(el[0].split()) == 3 and el[0].split()[2] == "yes" else bad)("script-authority: %s is env-required" % es.split("/")[1])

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
test_files = sorted(os.path.basename(f) for f in glob.glob(os.path.join(proj,".claude/hooks/tests/*.sh")))
(ok if test_files else bad)("hook tests present under .claude/hooks/tests/ (%s)" % ", ".join(test_files))
for t in test_files:
    (ok if ("`.claude/hooks/tests/%s`" % t) in agents_md else bad)("hook test %s documented in docs/agents.md" % t)
# Roster-only artifact work: built-in and unknown agent types never do artifact work.
for label, text in (("CLAUDE.md", cm_text), ("docs/agents.md", agents_md)):
    (ok if "built-in agent types never do artifact work" in text else bad)("%s states built-in agent types never do artifact work" % label)
for need in ["guard-dangerous.sh","format-scala.sh","verify-tests-ran.sh","validate-agent-files.sh","guard-paths.sh"]:
    (ok if need in wired else bad)("required hook wired: %s" % need)
pre = json.dumps(hooks.get("PreToolUse", []))
(ok if "guard-dangerous.sh" in pre else bad)("floor: dangerous-command guard on PreToolUse")
(ok if "verify-tests-ran.sh check" in json.dumps(hooks.get("Stop", [])) else bad)("floor: test-stop hook on Stop")
(ok if "format-scala.sh" in json.dumps(hooks.get("PostToolUse", [])) else bad)("floor: formatter on PostToolUse")
perms = st.get("permissions", {})
deny = set(perms.get("deny", []))
(ok if perms.get("allow") is not None and perms.get("deny") else bad)("settings: explicit allow and deny lists")
REQUIRED_DENY = ["Read(./.env)","Read(**/.env*)","Read(**/*.pem)","Read(**/*.key)","Read(**/*.tfstate)","Read(**/*.tfplan)","Read(**/*.tfplan.*)","Read(~/.aws/**)","Read(~/.ssh/**)",
  "Bash(terraform apply:*)","Bash(terraform destroy:*)","Bash(git push --force:*)","Bash(git push -f:*)","Bash(git push --force-with-lease:*)",
  "Bash(git reset --hard:*)","Bash(git clean -fdx:*)",
  "Bash(aws s3 rb:*)","Bash(aws s3 rm:*)","Bash(aws dynamodb delete-table:*)","Bash(aws neptune delete-db-cluster:*)",
  "Bash(aws s3vectors delete-vector-bucket:*)","Bash(aws s3vectors delete-index:*)","Bash(aws ecr delete-repository:*)",
  "Bash(aws kms schedule-key-deletion:*)","Bash(aws emr terminate-clusters:*)","Bash(scripts/cleanup.sh:*)"]
for d in REQUIRED_DENY:
    (ok if d in deny else bad)("deny rule present: %s" % d)
# Phase 12 rulings-04 item 4: permission-layer deny entries for every human-only script, as a
# second safeguard behind the guard-dangerous.sh script-authority refusal. Each common relative
# invocation form must be denied, and no allow or ask rule may name the script. Permission rules
# have no project-root variable, so absolute-path invocations are covered by the guard only (see
# the @PROJ@ probes below); a machine-specific path is never written into settings.json.
def bash_rule_matches(rule, cmd):
    mm = re.fullmatch(r"Bash\((.*)\)", rule)
    if not mm: return False
    pat = mm.group(1)
    if pat.endswith(":*"):
        pre = pat[:-2]
        return cmd == pre or cmd.startswith(pre + " ")
    return cmd == pat
for hs in HUMAN_ONLY_SCRIPTS:
    hs_ok = True
    for form in (hs, "./" + hs, "bash " + hs, "bash ./" + hs, "sh " + hs, "zsh " + hs):
        for cmdline in (form, form + " --env dev"):
            if not any(bash_rule_matches(r, cmdline) for r in deny):
                hs_ok = False; bad("deny rule: settings.json does not deny %r" % cmdline)
    for lst in ("allow","ask"):
        for r in perms.get(lst, []):
            if hs.split("/")[1] in r:
                hs_ok = False; bad("settings: %s list names human-only script %s: %s" % (lst, hs, r))
    if hs_ok: ok("deny rule: settings.json denies every invocation form of %s, and no allow or ask rule names it" % hs)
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
  # The token @PROJ@ in a probe expands to the repository root ($PROJ), so no probe
  # carries a machine-specific absolute path. Plain prefix/suffix splitting keeps the
  # expansion literal (no pattern or '&' interpretation) on bash 3.2 and later.
  while IFS='|' read -r EXP AG CMD; do
    [ -n "$EXP" ] || continue
    case "$CMD" in *@PROJ@*) CMD="${CMD%%@PROJ@*}$PROJ${CMD#*@PROJ@}" ;; esac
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
block|deploy-engineer|scripts/deploy.sh --env dev --plan-checksum abc123
block|deploy-engineer|bash scripts/deploy.sh --env dev
block|deploy-engineer|scripts/rollback.sh --env dev
block|deploy-engineer|scripts/run-bounded-pipeline.sh --env dev
block|infra-engineer|scripts/run-bounded-pipeline.sh --env dev
block|experiment-engineer|scripts/run-bounded-pipeline.sh --env dev
block||scripts/deploy.sh --env dev
block||scripts/rollback.sh --env dev
block||scripts/run-bounded-pipeline.sh --env dev
allow|deploy-engineer|scripts/check.sh
allow|test-engineer|scripts/check.sh
allow|deploy-engineer|scripts/smoke-test.sh --env dev
block|infra-engineer|scripts/package.sh
block|deploy-engineer|scripts/package.sh --env prod
allow|infra-engineer|scripts/package.sh --env dev
allow|deploy-engineer|scripts/package.sh --env dev
allow|infra-engineer|bash -n scripts/package.sh
allow|deploy-engineer|git status --porcelain && git rev-parse HEAD
allow|deploy-engineer|echo done > releases/r-001.md
allow|incident-responder|scripts/smoke-test.sh --env dev
allow|incident-responder|aws logs filter-log-events --log-group-name /scholarchain/query
allow|test-engineer|sbt "testOnly *Adversarial*"
allow|test-engineer|echo x > tests/adversarial/fixture.txt
allow|domain-engineer|mkdir -p modules/core/src/main/scala
allow|domain-engineer|rm -rf target
block|experiment-engineer|scripts/run-experiment.sh --env dev --manifest experiments/exp-a/manifest.yaml
block|experiment-engineer|bash scripts/run-experiment.sh --env dev
block|deploy-engineer|scripts/archive-evidence.sh --env dev
block|deploy-engineer|./scripts/archive-evidence.sh --env dev
block|infra-engineer|scripts/archive-evidence.sh --env dev
block||scripts/run-experiment.sh --env dev
block||scripts/archive-evidence.sh --env dev
block|deploy-engineer|./scripts/deploy.sh --env dev
block|deploy-engineer|@PROJ@/scripts/deploy.sh --env dev
block|deploy-engineer|bash ./scripts/rollback.sh --env dev
block|deploy-engineer|@PROJ@/scripts/run-bounded-pipeline.sh --env dev
block||bash scripts/cleanup.sh --env dev
block||@PROJ@/scripts/cleanup.sh --env dev
block|infra-engineer|scripts/cleanup.sh --env dev
allow|infra-engineer|bash -n scripts/archive-evidence.sh
allow|infra-engineer|bash -n scripts/run-experiment.sh
allow|factory-engineer|chmod +x .claude/hooks/guard-dangerous.sh
block||echo ‘terraform destroy’
block||echo “terraform apply”
block||echo ＇terraform destroy＇
block||echo „terraform destroy‟
block||terra‘form’ destroy
block||echo `terraform destroy`
block||git push ‘--force’ origin main
block||git push “-f” origin main
block||git push `--force-with-lease`
block||aws s3 rm ‘s3://scholarchain-raw’ --recursive
block||aws dynamodb ‘delete-table’ --table-name RunLedger
block||aws `emr` terminate-clusters --cluster-ids j-1
block||git reset ‘--hard’ HEAD~1
block||cat ‘.env’
block||cat “config/.env.local”
block||cat `.env`
block||source ‘.env’
block||bash docs/agent-runs/phase-01/hooktest.sh
block||sh docs/agent-runs/phase-01/hooktest.sh
block||./docs/agent-runs/phase-01/hooktest.sh
block||docs/agent-runs/phase-01/hooktest.sh
block||source docs/agent-runs/phase-01/hooktest.sh
block||. docs/agent-runs/phase-01/hooktest.sh
block||cd docs/agent-runs/phase-01 && bash hooktest.sh
block||python3 docs/agent-runs/phase-01/probe.py
block||/usr/bin/python3 docs/agent-runs/phase-01/probe.py
block||node docs/agent-runs/x.js
block||awk -f docs/agent-runs/x.awk input.txt
block||bash -c "bash docs/agent-runs/phase-01/hooktest.sh"
block||echo `bash docs/agent-runs/x.sh`
block||echo $(bash docs/agent-runs/x.sh)
block||bash < docs/agent-runs/x.sh
block||cat docs/agent-runs/x.sh | bash
block||ls docs/agent-runs/*.sh | xargs bash
block||bash /tmp/x.sh
block||/tmp/x.sh
block||bash modules/core/run.sh
block||bash scripts/unlisted.sh
block|general-purpose|echo x > modules/core/src/main/scala/A.scala
block|claude|cp a.txt modules/rag/x.txt
block|Explore|touch docs/architecture.md
block|unknown-agent|mkdir -p modules/spark/src
block|general-purpose|echo x > docs/agent-runs/phase-02/human-gate.md
block|general-purpose|git commit -m wip
block|general-purpose|echo x > docs/agent-runs/phase-02/notes.md
allow|general-purpose|echo x > $TMPDIR/notes.md
allow|general-purpose|git status
allow||echo ‘hello world’
allow||bash .claude/hooks/validate-agent-files.sh
allow||.claude/hooks/validate-agent-files.sh --no-probes
allow||bash .claude/hooks/tests/hooktest.sh
allow||scripts/check.sh
allow||./scripts/check.sh
allow||bash scripts/check.sh
allow||bash -n docs/agent-runs/phase-01/hooktest.sh
allow||cat docs/agent-runs/phase-01/hooktest.sh
allow||python3 -c 'print(1)'
allow||python3 - <<'X' import glob; print(sorted(glob.glob(".claude/agents/*.md"))) X
allow||grep -E 'a|b/c' docs/agents.md
allow||ls $(git rev-parse --show-toplevel)/docs
allow||/bin/ls -la
block|general-purpose|echo x > docs/agent-runs/phase-02/target/notes.md
block|general-purpose|echo 'object X' > modules/core/src/main/scala/target/X.scala
block|general-purpose|rm -rf target
block|Explore|mkdir -p .bsp
block|domain-engineer|echo x > modules/hadoop/src/main/scala/target/X.scala
block|domain-engineer|mkdir -p modules/hadoop/src/main/scala/target
block|domain-engineer|rm -rf modules/hadoop/target
block|domain-engineer|echo x > docs/target/x.md
block|domain-engineer|echo x > .claude/target/x.sh
block|domain-engineer|touch project/project/Evil.scala
block|domain-engineer|rm -rf infra/terraform/.terraform
allow|domain-engineer|rm -rf modules/core/target
allow|domain-engineer|rm -rf .bsp .bloop .metals
allow|hadoop-engineer|rm -rf modules/hadoop/target
allow|test-engineer|rm -rf tests/integration/target
allow|infra-engineer|rm -rf infra/terraform/.terraform
allow||rm -rf target
block||/bin/..@PROJ@/docs/agent-runs/phase-01/hooktest.sh
block||/usr/bin/../../tmp/x.sh
block||/usr/local/bin/../../../tmp/x.sh
block||/usr/bin/env bash docs/agent-runs/phase-01/hooktest.sh
block||env -i bash docs/agent-runs/phase-01/hooktest.sh
allow||/usr/bin/env python3 -c 'print(1)'
allow||/usr/bin/git status
block||python3 -m runpy docs/agent-runs/x.py
block||python3 -mrunpy docs/agent-runs/x.py
block||python3 -m pdb docs/agent-runs/x.py
block||python3 -m cProfile docs/agent-runs/x.py
block||python3 -m pytest
block||python3 -m unittest discover
block||pytest docs/agent-runs
block||cd docs/agent-runs/phase-01 && python3 -m probe
block||python3 -m modules.core.x
block||ruby -r ./docs/agent-runs/x.rb -e 1
block||ruby -r./docs/agent-runs/x.rb -e 1
block||ruby -e 1 -r ./docs/agent-runs/x.rb
block||ruby -I docs/agent-runs -e 'require "x"'
block||perl -I docs/agent-runs -e 1
block||perl -Mlib=docs/agent-runs -e 1
block||node -r ./docs/agent-runs/x.js -e 1
block||node --require=./docs/agent-runs/x.js -e 1
block||node --import ./docs/agent-runs/x.mjs -e 1
block||php -d auto_prepend_file=docs/agent-runs/x.php -r 1
block||PATH=docs/agent-runs/phase-01:$PATH hooktest.sh
block||env PATH=docs/agent-runs/phase-01:$PATH hooktest.sh
block||export PATH=docs/agent-runs/phase-01:$PATH; hooktest.sh
block||export PATH="$PWD/docs/agent-runs/phase-01:$PATH"
block||PATH=$TMPDIR:$PATH x.sh
block||PATH=:$PATH hooktest.sh
block||PATH+=:docs/agent-runs/phase-01
block||PATH=/usr/bin/../../tmp:$PATH x.sh
block||PATH=scripts:$PATH cleanup.sh
block||env -P docs/agent-runs/phase-01 hooktest.sh
block||BASH_ENV=docs/agent-runs/x.sh bash -c true
block||NODE_OPTIONS=--require=./docs/agent-runs/x.js node -e 1
block||PYTHONPATH=docs/agent-runs python3 -c 'import x'
block||hash -p docs/agent-runs/x.sh ls
allow||python3 -m json.tool .mcp.json
allow||python3 -I -m json.tool .claude/settings.json
allow||ruby -e 'puts 1'
allow||perl -e 'print 1'
allow||node -e 'console.log(1)'
allow||PATH=/usr/bin:/bin:$PATH ls
allow||env PATH=/opt/homebrew/bin:$PATH sbt check
allow||export PATH=/usr/local/bin:$PATH
allow||LC_ALL=C sort docs/agents.md
block|general-purpose|echo x > /private/tmp/../..@PROJ@/.claude/settings.json
block|general-purpose|echo x > /tmp/../..@PROJ@/.claude/settings.json
block|general-purpose|echo x > $TMPDIR/../..@PROJ@/.claude/settings.json
block|general-purpose|echo x > $TMPDIR/..
block|general-purpose|echo x > /dev/fd/../..@PROJ@/.claude/settings.json
block||echo x > /private/tmp/../..@PROJ@/docs/agent-runs/phase-02/notes.md
block||echo x | tee /tmp/../..@PROJ@/CLAUDE.md
block||echo x >> $TMPDIR/../..@PROJ@/docs/agents.md
block||rm -rf /tmp/../..@PROJ@/target
block|domain-engineer|echo x > /private/tmp/../..@PROJ@/modules/core/src/main/scala/A.scala
block|domain-engineer|cp a.txt /tmp/../..@PROJ@/modules/core/x.txt
block|domain-engineer|mv a.txt $TMPDIR/../..@PROJ@/modules/core/x.txt
block|domain-engineer|rm -rf /private/tmp/../..@PROJ@/modules/core/target
block|domain-engineer|mkdir -p /tmp/../..@PROJ@/target
block|domain-engineer|touch $TMPDIR/../escape.txt
block|factory-engineer|ln -s x /tmp/../..@PROJ@/.claude/hooks/y.sh
block|factory-engineer|chmod +x /private/tmp/../..@PROJ@/.claude/hooks/guard-dangerous.sh
block|factory-engineer|echo x > /tmp/../..@PROJ@/.claude/settings.json
allow|general-purpose|echo x > /tmp/scholarchain-notes.md
allow|general-purpose|echo x > /private/tmp/scholarchain-notes.md
allow|domain-engineer|echo x > $TMPDIR/notes.md
allow||echo x | tee $TMPDIR/notes.md
allow|domain-engineer|cp modules/core/a.txt $TMPDIR/a.txt
allow|domain-engineer|echo x > /tmp/scholarchain-notes..md
allow|general-purpose|cat /tmp/../..@PROJ@/docs/agents.md
block|general-purpose|ln -s @PROJ@ /tmp/sc-link
block|general-purpose|ln @PROJ@/CLAUDE.md /tmp/h
block|general-purpose|ln -sf @PROJ@/.claude $TMPDIR/sc-link
allow|general-purpose|ln -s /tmp/a /tmp/b
block|domain-engineer|ln -s @PROJ@ /tmp/sc-link
block|domain-engineer|ln @PROJ@/CLAUDE.md /tmp/h
allow|domain-engineer|ln -s /tmp/a /tmp/b
block||ln -s @PROJ@/docs /private/tmp/sc-link
block||cd /tmp && ln -s @PROJ@ sc-link
allow||ln -s /tmp/a /tmp/b
allow|entity-resolution-engineer|rg -F -n "LabeledPair(" @PROJ@/modules/entity-resolution/src
allow|domain-engineer|rg -F -n 'X(' @PROJ@/modules
allow||grep -F -n "test(" @PROJ@/modules
block||rg "x(" @PROJ@/modules && ./docs/agent-runs/x.sh
block||rg x "$(bash docs/agent-runs/x.sh)"
block||rg "a'(" ; ./docs/agent-runs/x.sh "'"
block||rg --pre ./docs/agent-runs/x.sh x modules
block||RIPGREP_CONFIG_PATH=/tmp/rgc rg x modules
block||/bin/ba[s]h docs/agent-runs/x.sh
block||sed ; bash docs/agent-runs/x.sh
block||=git push --force
block||=git push --force origin main
block||=bash docs/agent-runs/x.sh
block||=rm -rf modules/core
block||=aws s3 rm s3://b --recursive
block||=sudo x
block||=rg --pre=./x x .
block||=ls
block||env =git push --force
block||command =git status
block||exec =bash docs/agent-runs/x.sh
block||nice -n 5 =rm -rf modules/core
block||time =ls
block||echo hi; =ls
block||bash -c "=git push --force"
block||zsh -c '=bash docs/agent-runs/x.sh'
block||ls *(e:'bash x.sh':)
block||ls *(e{...})
block||ls *(e{bash x.sh})
block||ls *(+fn)
block||ls foo(.)
block||print -l **/*(.)
block||ls *(#qe:'bash x.sh':)
block||ls (*)(e:'bash x.sh':)
block||env ls *(e:'bash x.sh':)
block||echo hi && ls *(+fn)
block||zsh -c "ls *(e:'bash x.sh':)"
block||bash -c 'print -l **/*(.)'
block||eval "ls *(+fn)"
block||echo $(ls *(e:'bash x.sh':))
block||echo "$(ls foo(.))"
block||f() { ls; }
block||ba?h x.sh
block||ba[s]h x.sh
block||b*sh x
block||{bash,x.sh}
block||python<-> docs/agent-runs/x.py
block||env ba?h x.sh
block||command b*sh x
block||nice -n 5 ba?h x.sh
block||timeout 5 b*sh x
block||exec -a x ba?h x.sh
block||find . -name x -exec ba?h {} +
block||echo hi; ba?h x.sh
block||bash -c 'ba?h x.sh'
block||rg --pre=x x .
block||rg --pre=./docs/agent-runs/x.sh x modules
block||rg --pre-glob=* --pre x x modules
block||rg --hostname-bin=x x modules
block||rg --search-zip x modules
block||rg -z x modules
block||grep --filter=bash x modules
block||grep --filter 'pdf:pdftotext % -' x modules
block||grep --pager x modules
block||grep --pager=less x modules
block||grep --view x modules
block||grep --view=vim x modules
block||grep --config=x x modules
block||grep --config x modules
block||grep ---x x modules
block||grep --save-config x modules
block||grep --filt=bash x modules
block||grep -Q x modules
block||grep -nQ x modules
block||ugrep --filter=x x modules
block||egrep --pager x modules
block||fgrep --view x modules
block||ug x modules
block||ug+ x modules
block||ugrep+ x modules
block||ugrep-indexer modules
block||command grep --filter=bash x modules
block||xargs grep --pager x
block||bash -c "grep --filter=bash x ."
block||setopt globsubst
block||zsh -o globsubst -c ls
block||echo ${~x}
block||echo ${(e)x}
block||echo $~x
allow||ls -la modules
allow||rg -F -n "X(" modules
allow||grep -n foo file
allow||sbt -batch check
allow||git status
allow||git diff -- file
allow||find modules -name x
allow||bash .claude/hooks/validate-agent-files.sh
allow||echo a=b
allow||ls *.scala
allow||( ls )
allow||cmd1 ; ( cmd2 )
allow||grep --no-config -n foo file
allow||rg --pretty -n foo modules
allow||[ -f build.sbt ] && echo ok
allow||[[ -f build.sbt ]] && echo ok
allow||for f in *.md; do echo $f; done
allow||find modules -name '*.scala' -exec grep -n foo {} +
allow||echo $(git rev-parse HEAD)
allow||env LC_ALL=C sort docs/agents.md
allow||timeout 30 ls modules
allow||grep -n 'x = 1' file
allow||echo "*(e:x:)"
allow||rg -n "foo(.)" modules
allow||ls modules # it's a comment
block||unset CLAUDECODE
block||unset -v CLAUDECODE
block||unset -m 'CLAUDE*'
block||env -u CLAUDECODE ls
block||env -uCLAUDECODE ls
block||env --unset=CLAUDECODE ls
block||env --unset CLAUDECODE ls
block||env -i ls
block||env -iu X ls
block||env - ls
block||env --ignore-environment ls
block||/usr/bin/env -i PATH=/usr/bin ls
block||env LC_ALL=C -i ls
block||exec -c ls
block||CLAUDECODE= ls
block||CLAUDECODE=0 ls
block||export CLAUDECODE=
block||export CLAUDECODE+=x
block||export -n CLAUDECODE
block||declare CLAUDECODE=x
block||typeset +x CLAUDECODE
block||read CLAUDECODE <<< x
block||printf -v CLAUDECODE x
block||echo ${CLAUDECODE:=x}
block||nice -n 5 env -u CLAUDECODE ls
block||nice -n 5 env --unset=CLAUDECODE ls
block||nice -n 5 env -i ls
block||nice -n 5 unset CLAUDECODE
block||nice -n 5 env CLAUDECODE= ls
block||nice -n 5 exec -c ls
block||timeout 5 env -u CLAUDECODE ls
block||bash -c 'unset CLAUDECODE; ls'
block||ls; unset CLAUDECODE
block|deploy-engineer|nice -n 5 env -u CLAUDECODE ls
block|infra-engineer|env -i ls
block|factory-engineer|unset CLAUDECODE
block||rg -F -n "unset CLAUDECODE" docs/agents.md
block||rg -F -n "CLAUDECODE=" docs/agents.md
allow||rg -F -n CLAUDECODE docs/agents.md
allow||rg -F -n "CLAUDECODE" .claude/hooks/guard-dangerous.sh
allow|deploy-engineer|rg -F -n CLAUDECODE docs/agents.md
allow||env LC_ALL=C sort docs/agents.md
allow||/usr/bin/env python3 -c 'print(1)'
allow|deploy-engineer|git log --format=%H HEAD..0123456789abcdef0123456789abcdef01234567
allow|deploy-engineer|git log --name-only --format= 0123456789abcdef0123456789abcdef01234567..HEAD
allow|deploy-engineer|git diff --name-only 0123456789abcdef0123456789abcdef01234567 HEAD
allow|deploy-engineer|git status --porcelain
block|deploy-engineer|git merge-base --is-ancestor 0123456789abcdef0123456789abcdef01234567 HEAD
allow||scripts/collect-evidence.sh
allow||scripts/collect-evidence.sh --phase 13
allow|test-engineer|scripts/collect-evidence.sh
allow|deploy-engineer|scripts/collect-evidence.sh --phase 13
allow|deploy-engineer|scripts/verify-release-tree.sh --env dev --source-sha 0123456789abcdef0123456789abcdef01234567 --plan-sha256 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
allow|infra-engineer|scripts/verify-release-tree.sh --env dev --source-sha 0123456789abcdef0123456789abcdef01234567 --plan-sha256 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
block|rag-engineer|scripts/verify-release-tree.sh --env dev --source-sha 0123456789abcdef0123456789abcdef01234567 --plan-sha256 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
block|incident-responder|scripts/verify-release-tree.sh --env dev --source-sha 0123456789abcdef0123456789abcdef01234567 --plan-sha256 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
block||scripts/verify-release-tree.sh --env dev --source-sha 0123456789abcdef0123456789abcdef01234567 --plan-sha256 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
block|deploy-engineer|scripts/verify-release-tree.sh --source-sha 0123456789abcdef0123456789abcdef01234567 --plan-sha256 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
block|deploy-engineer|scripts/verify-release-tree.sh --env prod --source-sha 0123456789abcdef0123456789abcdef01234567 --plan-sha256 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
block|deploy-engineer|scripts/deploy.sh --dry-run --env dev
block||scripts/deploy.sh --dry-run --env dev
block||scripts/cleanup.sh --help
block|deploy-engineer|echo x > releases/approvals/dev-000000000000.md
block||echo x > releases/approvals/dev-000000000000.md
block|domain-engineer|echo x > evidence/x/y.txt
block||echo x > evidence/x/y.txt
block||scripts/load-stores.sh --env dev
block||./scripts/load-stores.sh --env dev
block||bash scripts/load-stores.sh --env dev
block||@PROJ@/scripts/load-stores.sh --env dev
block|deploy-engineer|scripts/load-stores.sh --env dev
block|deploy-engineer|scripts/load-stores.sh --dry-run --env dev
block|deploy-engineer|scripts/load-stores.sh --help
block|deploy-engineer|bash ./scripts/load-stores.sh --env dev
block|deploy-engineer|@PROJ@/scripts/load-stores.sh --env dev
block|infra-engineer|scripts/load-stores.sh --env dev
block|experiment-engineer|zsh scripts/load-stores.sh --env dev
allow|infra-engineer|bash -n scripts/load-stores.sh
block||cat infra/terraform/plans/dev-01-2c88ced4ec89.tfplan
block||ls infra/terraform/plans/*.tfplan
block|deploy-engineer|shasum -a 256 infra/terraform/plans/dev-01-2c88ced4ec89.tfplan
block|deploy-engineer|jq . target/deploy/dev.tfplan.json
block|infra-engineer|terraform show infra/terraform/plans/dev-01-2c88ced4ec89.tfplan
block|infra-engineer|head -c 100 infra/terraform/plans/dev-01-2c88ced4ec89.tfplan
block|general-purpose|cat /tmp/approved.tfplan
allow||ls infra/terraform
allow|infra-engineer|terraform plan -out=tfplan
block|deploy-engineer|echo x > releases/deployments/dev-20261121T000000Z-000000000000.json
block|deploy-engineer|echo x > releases/pipeline-runs/dev-label.json
block|deploy-engineer|echo x > releases/load-runs/dev-run-x.json
block||echo x > releases/deployments/dev-20261121T000000Z-000000000000.json
block|infra-engineer|cp a.json releases/load-runs/dev-run-x.json
allow|deploy-engineer|echo done > releases/deployments/dev-20261121T000000Z-000000000000.md
block|deploy-engineer|echo x > releases/approvals/dev-load-run-x.md
block|deploy-engineer|echo x > releases/approvals/dev-pipeline-label.md
allow|deploy-engineer|git ls-files --error-unmatch releases/approvals/dev-load-run-x.md
allow|deploy-engineer|git status --porcelain -- releases/approvals/dev-load-run-x.md
allow|deploy-engineer|git log -1 --format=%H -- releases/approvals/dev-pipeline-label.md
allow|deploy-engineer|scripts/collect-evidence.sh --phase 14 --runs-dir ~/scholarchain-runs/phase-14
EOF

  P=guard-paths.sh
  # Values: an absolute path or a literal '$TMPDIR/...' string is sent as is; TMP:x is
  # sent as the real temporary directory plus x; anything else is repository-relative.
  # The token @PROJ@ expands to the repository root, as in the Bash probes above.
  while IFS='|' read -r EXP TOOL AG REL; do
    [ -n "$EXP" ] || continue
    case "$REL" in *@PROJ@*) REL="${REL%%@PROJ@*}$PROJ${REL#*@PROJ@}" ;; esac
    case "$REL" in /*|'$'*) V="$REL" ;; TMP:*) V="${TMPDIR:-/tmp}/${REL#TMP:}" ;; *) V="$PROJ/$REL" ;; esac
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
block|Write|general-purpose|modules/core/src/main/scala/A.scala
block|Edit|claude|modules/rag/src/main/scala/Rag.scala
block|Write|Explore|docs/architecture.md
block|Write|Plan|.claude/agents/code-reviewer.md
block|Write|unknown-agent|modules/spark/src/main/scala/G.scala
block|Write|general-purpose|docs/agent-runs/phase-02/notes.md
block|Write|claude|docs/agent-runs/phase-02/notes.md
block|Write|Explore|docs/agent-runs/phase-02/notes.md
block|Write|unknown-agent|docs/agent-runs/phase-02/notes.md
allow|Write|general-purpose|TMP:scratch.txt
allow|Read|general-purpose|docs/agents.md
block|Write|general-purpose|docs/agent-runs/phase-02/human-gate.md
block|Write|claude|docs/agent-runs/phase-02/commit.txt
allow|Write|factory-engineer|.claude/hooks/tests/hooktest.sh
block|Write||.claude/hooks/tests/hooktest.sh
block|Write|general-purpose|.claude/hooks/tests/hooktest.sh
block|Write|general-purpose|docs/agent-runs/phase-02/target/notes.md
block|Write|general-purpose|modules/core/src/main/scala/target/X.scala
block|Write|general-purpose|target/x.txt
block|Write|domain-engineer|modules/hadoop/src/main/scala/target/X.scala
block|Write|domain-engineer|target/x.txt
allow|Write|domain-engineer|modules/core/target/x.txt
block|Write|general-purpose|/private/tmp/../..@PROJ@/.claude/settings.json
block|Write|general-purpose|/tmp/../..@PROJ@/.claude/settings.json
block|Write|general-purpose|$TMPDIR/../..@PROJ@/.claude/settings.json
block|Write|general-purpose|TMP:../escape.txt
block|Write||/private/tmp/../..@PROJ@/docs/agent-runs/phase-02/notes.md
block|Write||/tmp/../..@PROJ@/modules/core/src/main/scala/A.scala
block|Edit||$TMPDIR/../..@PROJ@/CLAUDE.md
block|Edit|domain-engineer|/private/tmp/../..@PROJ@/modules/core/src/main/scala/A.scala
block|MultiEdit|domain-engineer|/tmp/../..@PROJ@/.claude/settings.json
block|Write|domain-engineer|$TMPDIR/../..@PROJ@/target/x.txt
block|Write|factory-engineer|/tmp/../..@PROJ@/.claude/settings.json
block|Write|factory-engineer|/dev/fd/../..@PROJ@/.claude/settings.json
block|NotebookEdit|general-purpose|/private/tmp/../..@PROJ@/docs/x.ipynb
allow|Write|general-purpose|$TMPDIR/notes.md
allow|Write|general-purpose|/tmp/scholarchain-notes.md
allow|Write|general-purpose|/private/tmp/scholarchain-notes.md
allow|Write||TMP:notes..md
allow|Edit|domain-engineer|TMP:notes.md
allow|Read|general-purpose|/tmp/../..@PROJ@/docs/agents.md
block|Read|general-purpose|/tmp/../..@PROJ@/.env
block|Write|deploy-engineer|releases/approvals/dev-000000000000.md
block|Edit|deploy-engineer|releases/approvals/dev-000000000000.md
block|Write||releases/approvals/dev-000000000000.md
block|Write|infra-engineer|releases/approvals/dev-000000000000.md
allow|Write|deploy-engineer|releases/deployments/dev-r-001.md
block|Write|deploy-engineer|evidence/x/y.txt
block|Write|infra-engineer|evidence/x/y.txt
block|Write|documentation-engineer|evidence/x/y.txt
block|Write||evidence/x/y.txt
block|Read||infra/terraform/plans/dev-01-2c88ced4ec89.tfplan
block|Read|deploy-engineer|infra/terraform/plans/dev-01-2c88ced4ec89.tfplan
block|Read|infra-engineer|infra/terraform/plans/dev-01-2c88ced4ec89.tfplan
block|Read|code-reviewer|infra/terraform/plans/dev-01-2c88ced4ec89.tfplan
block|Read|general-purpose|TMP:x/approved.tfplan
block|Read||target/deploy/dev.tfplan.json
block|Write|infra-engineer|infra/terraform/plans/x.tfplan
allow|Read||docs/agent-runs/phase-13/plan-summary.txt
allow|Read|deploy-engineer|releases/approvals/dev-load-run-x.md
block|Write|deploy-engineer|releases/deployments/dev-20261121T000000Z-000000000000.json
block|Write|deploy-engineer|releases/pipeline-runs/dev-label.json
block|Write|deploy-engineer|releases/load-runs/dev-run-x.json
block|Edit|deploy-engineer|releases/deployments/dev-20261121T000000Z-000000000000.json
block|Write||releases/load-runs/dev-run-x.json
block|Write|infra-engineer|releases/pipeline-runs/dev-label.json
allow|Write|deploy-engineer|releases/deployments/dev-20261121T000000Z-000000000000.md
allow|Write|deploy-engineer|releases/pipeline-runs/dev-label.md
block|Write|deploy-engineer|releases/approvals/dev-load-run-x.md
block|Write|deploy-engineer|releases/approvals/dev-pipeline-label.md
EOF
  # NotebookEdit carries its path in notebook_path rather than file_path.
  probe block "$P" NotebookEdit general-purpose notebook_path "/tmp/../..$PROJ/docs/x.ipynb"
  probe block "$P" NotebookEdit domain-engineer notebook_path "\$TMPDIR/../..$PROJ/modules/core/x.ipynb"
  probe allow "$P" NotebookEdit domain-engineer notebook_path "${TMPDIR:-/tmp}/notes.ipynb"
  # Plan files through the search tools (Phase 14 work order 13): Glob pattern and Grep path.
  probe block "$P" Glob "" pattern "**/*.tfplan"
  probe block "$P" Glob infra-engineer pattern "infra/terraform/plans/*.tfplan"
  probe block "$P" Grep code-reviewer path "$PROJ/infra/terraform/plans/dev-01-2c88ced4ec89.tfplan"
  # Terraform state reach (Phase 15 work order 01). probe_json sends no glob or type.
  probe block "$P" Grep code-reviewer path "$PROJ/infra/terraform"
  probe block "$P" Grep code-reviewer path "$PROJ"
  probe allow "$P" Grep code-reviewer path "$PROJ/modules"
  while IFS='|' read -r AG CMD; do
    [ -n "$CMD" ] || continue
    SMSG="$(probe_json Bash "$AG" command "$CMD" | CLAUDE_PROJECT_DIR="$PROJ" "$PROJ/.claude/hooks/$G" 2>&1 >/dev/null)"; SRC=$?
    case "$SRC:$SMSG" in
      2:*"would reach Terraform state"*) pass "blocked with the state-reach message: ${AG:-orchestrator} $CMD" ;;
      *) fail "state-reach message missing (rc=$SRC): ${AG:-orchestrator} $CMD" ;;
    esac
  done <<'EOF'
|rg word
|rg -F -n word .
|rg -F -n word infra/terraform
infra-engineer|grep -rn word infra/terraform
deploy-engineer|find infra/terraform -type f
|ls -R infra/terraform
|cat infra/terraform/*
|nice -n 5 rg word infra
EOF
  while IFS='|' read -r AG CMD; do
    [ -n "$CMD" ] || continue
    probe allow "$G" Bash "$AG" command "$CMD"
  done <<'EOF'
|rg -F -n word modules/services/src
|rg -F -n word docs scripts
infra-engineer|rg -F -n word -g '*.tf' infra/terraform
infra-engineer|grep -rn word --include='*.tf' infra/terraform
|rg -n -g '!*.tfstate*' word
|find infra/terraform -name '*.tf'
|git diff | rg word
|git status --porcelain
infra-engineer|terraform fmt -check
EOF
fi

# 14. Self-contained hook tests. Any failing check fails validation.
if [ "$SELFTEST" = 1 ]; then
  echo "== hook tests (.claude/hooks/tests/*.sh)"
  for T in "$PROJ"/.claude/hooks/tests/*.sh; do
    [ -e "$T" ] || { fail "no hook tests found under .claude/hooks/tests/"; break; }
    TN="${T#$PROJ/}"
    TOUT="$(CLAUDE_PROJECT_DIR="$PROJ" bash "$T" 2>&1)"; TRC=$?
    printf '%s\n' "$TOUT" | sed 's/^/    /'
    if [ "$TRC" -eq 0 ]; then pass "hook test passed: $TN"; else fail "hook test failed (rc=$TRC): $TN"; fi
  done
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
