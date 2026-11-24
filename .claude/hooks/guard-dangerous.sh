#!/usr/bin/env bash
# guard-dangerous.sh - PreToolUse guard for the Bash tool.
# Owner: factory-engineer. Constitutional floor. Never weaken; only strengthen.
#
# Blocks, for every caller (orchestrator and every subagent):
#   - terraform/tofu/terragrunt apply, destroy, import, taint, state mutation, -auto-approve
#   - force pushes, history rewrites, hard resets, git clean -f, working-tree discards
#   - broad recursive deletes, disk and permission wipes, sudo
#   - destructive database, graph, and search-index commands
#   - every AWS CLI call that is not a read-only verb (delete, terminate, remove,
#     purge, scale-out, and all other mutations), plus secret and credential retrieval
#   - shell reads of .env*, keys, credential stores, and Terraform state
#   - scripts/ executions not authorized by the script-authority table
#   - unsetting, reassigning, or hiding CLAUDECODE (unset, env -u, any assignment) and
#     emptying the environment (env -i, env -, exec -c)
#   - executing any program file outside the approved locations (script-authority entries
#     under scripts/, and hooks and hook tests under .claude/hooks/), whether run directly,
#     through a shell, source or '.', an interpreter (python, node, ruby, perl, php, awk -f,
#     and others), an input redirect, a pipe into a shell, or xargs
#   - indirect program loading: system-binary paths with '..' segments, PATH entries other
#     than standard system directories, code-loading variables (BASH_ENV, PYTHONPATH,
#     NODE_OPTIONS, RUBYLIB, PERL5LIB, LD_PRELOAD, and others), hash -p, enable -f,
#     python -m outside a small standard-library allowlist, pytest, and interpreter
#     preload flags (ruby -r/-I, perl -I/-Mlib, node -r/--require/--import/--loader, php -c)
#   - shell writes (redirects, tee, rm, mv, cp, touch, mkdir, ln) outside the caller's
#     owned territory, and in-place editors (sed -i, perl -i, patch, dd). Agent types that
#     are not in the roster (built-ins such as general-purpose, claude, Explore, Plan, and
#     unknown names) have no write authority in the repository; that deny runs before the
#     root-level build-scratch exception (target/, .bsp/, .bloop/, .metals/, .scala-build/).
# Plus per-agent shell fences (code-reviewer: no shell; deploy-engineer and
# incident-responder: approved scripts plus read-only inspection only; subagents: no git
# mutation).
#
# Matching runs on normalized commands: lowercase, ASCII quotes and backslashes removed,
# Unicode quote-like characters and backticks either replaced by separators or deleted
# (both variants are checked), Unicode spaces turned into spaces, and zero-width
# characters deleted. Text that only mentions a dangerous command, for example
# echo 'terraform destroy' or echo ‘terraform destroy’, is also blocked.
# Exit 0 = allow, exit 2 = block with an actionable message on stderr.
set -u

# Fail closed. Claude Code treats any exit code other than 2 as a non-blocking error and
# runs the command, so an internal error (for example an unbound variable under set -u,
# which exits 1) would allow it. Every exit other than 0 (allow) or 2 (deny) becomes a deny.
guard_exit() {
  local rc=$?
  if [ "$rc" -ne 0 ] && [ "$rc" -ne 2 ]; then
    echo "ScholarChain policy BLOCKED this action: guard-dangerous.sh stopped with an internal error (exit $rc), so it fails closed. Report the command shape to factory-engineer." >&2
    exit 2
  fi
}
trap guard_exit EXIT

. "$(dirname "$0")/lib-policy.sh"
sc_require_json_tool
set -f   # never glob-expand tokens taken from the command

INPUT="$(cat)"
TOOL="$(sc_json_get "$INPUT" .tool_name)"
[ "$TOOL" = "Bash" ] || exit 0
CMD="$(sc_json_get "$INPUT" .tool_input.command)"
[ -n "$CMD" ] || exit 0
WRITER="$(sc_writer "$INPUT")"
CWD="$(sc_json_get "$INPUT" .cwd)"
[ -n "$CWD" ] || CWD="$SC_PROJECT_DIR"

# Byte-level processing from here on, so Unicode never causes tr or sed errors.
export LC_ALL=C

# Unicode quote-like characters. Bash does not treat them as quotes, but they must never
# hide a dangerous word from matching, so they are removed before matching. Two variants
# are checked: SP (each one becomes a space) and JOIN (each one is deleted).
#   U+2018 U+2019 U+201A U+201B U+201C U+201D U+201E U+201F   single and double curly quotes
#   U+2032 U+2033 U+2035 U+2036                               primes and reversed primes
#   U+2039 U+203A U+00AB U+00BB                               angle quotation marks
#   U+00B4 U+02B9 U+02BA U+02BB U+02BC U+02C8                 acute accent and modifier letters
#   U+FF02 U+FF07 U+FF40                                      fullwidth " ' and `
#   U+300C U+300D U+301D U+301E U+301F                        CJK corner and double prime quotes
UQ_OCT='\342\200\230 \342\200\231 \342\200\232 \342\200\233 \342\200\234 \342\200\235 \342\200\236 \342\200\237
\342\200\262 \342\200\263 \342\200\265 \342\200\266 \342\200\271 \342\200\272 \302\253 \302\273
\302\264 \313\271 \313\272 \313\273 \313\274 \313\210 \357\274\202 \357\274\207 \357\275\200
\343\200\214 \343\200\215 \343\200\235 \343\200\236 \343\200\237'
# Unicode spaces become a space in both variants: U+00A0, U+2000-U+200A, U+2028, U+2029,
# U+202F, U+205F, U+3000. Zero-width characters are deleted in both variants: U+200B,
# U+200C, U+200D, U+2060, U+FEFF.
US_OCT='\302\240 \342\200\200 \342\200\201 \342\200\202 \342\200\203 \342\200\204 \342\200\205
\342\200\206 \342\200\207 \342\200\210 \342\200\211 \342\200\212 \342\200\250 \342\200\251
\342\200\257 \342\201\237 \343\200\200'
UZ_OCT='\342\200\213 \342\200\214 \342\200\215 \342\201\240 \357\273\277'
SED_SP=(-e 's/x\{0\}//'); SED_JOIN=(-e 's/x\{0\}//')
for o in $US_OCT; do c="$(printf "$o")"; SED_SP+=(-e "s/$c/ /g"); SED_JOIN+=(-e "s/$c/ /g"); done
for o in $UZ_OCT; do c="$(printf "$o")"; SED_SP+=(-e "s/$c//g"); SED_JOIN+=(-e "s/$c//g"); done
for o in $UQ_OCT; do c="$(printf "$o")"; SED_SP+=(-e "s/$c/ /g"); SED_JOIN+=(-e "s/$c//g"); done
SEP="$(printf '\001')"   # internal segment marker; stripped from commands below

# normalize <text> <backtick-replacement>: lowercase, one line, ASCII quotes and
# backslashes removed, backticks replaced, whitespace squeezed.
normalize() {
  printf '%s' "$1" | tr -d '\001\002' | tr '[:upper:]' '[:lower:]' | tr '\n\t\r' '   ' \
    | sed -e "s/\`/$2/g" | tr -d "\"'\\\\" | sed -e 's/  */ /g' -e 's/^ //' -e 's/ $//'
}
# NORM: quote-likes become spaces and backticks become command separators, so command
# substitution in backticks is inspected as its own command. NORM_JOIN: quote-likes and
# backticks are deleted, which matches the historical straight-quote behavior.
NORM="$(normalize "$(printf '%s' "$CMD" | sed "${SED_SP[@]}")" ' ; ')"
NORM_JOIN="$(normalize "$(printf '%s' "$CMD" | sed "${SED_JOIN[@]}")" '')"
# Interpreter -c strings are inspected as their own commands: "bash -c x" -> "bash -c ; x".
split_shell_c() {
  printf '%s' "$1" | sed -E 's/(^|[ ;&|(\/])(bash|sh|zsh|dash|ksh|fish)( +-[-a-z]+)* +-[a-z]*c[a-z]* /& ; /g'
}
NORM="$(split_shell_c "$NORM")"
SHORT="$(printf '%s' "$CMD" | tr '\n' ' ' | cut -c1-240)"

block() {
  local why="$1"; shift
  sc_deny "Blocked: $why" "Command: $SHORT" "$@"
}

ROUTE_TF="Terraform changes are planned by infra-engineer and applied only through the human-approved scripts/deploy.sh path, which the human runs outside Claude Code; agents prepare the exact command and verify its output."
ROUTE_AWS="AWS changes go through reviewed Terraform (infra-engineer) or approved scripts that the human runs outside Claude Code after approval; agents prepare the exact commands and verify their output. For inspection, use read-only verbs (describe-, list-, get-) when a work order authorizes AWS access."
ROUTE_GIT="The human commits and pushes accepted phases. Agents never rewrite history or force-push."

# grep_n <ere>: match against both normalized variants (one per line).
grep_n() { printf ' %s \n %s \n' "$NORM" "$NORM_JOIN" | grep -Eq -- "$1"; }

# --- zsh expansions that hide the program (raw-text scan) ----------------------------
# Phase 5 work order 50. The checks further down split the normalized text, which has
# lost its quoting, so they cannot see zsh forms that turn a word into another program or
# run code while globbing. This scan reads the raw command with shell quoting (single and
# double quotes, $'...', backslashes, here-documents, comments, command and process
# substitution, and backquotes) and refuses:
#   - a command word that begins with '=' (EQUALS expansion: '=git' becomes /usr/bin/git);
#   - an unquoted '(' directly after word or glob text, which zsh reads as a glob
#     qualifier list (*(e:'cmd':), *(+fn), foo(.)), unless the group holds an unquoted
#     '|' or '(' (zsh never reads such a group as qualifiers); and '(#' (glob flags and
#     (#q...)) everywhere. This also refuses function definitions 'f() {', array
#     assignments 'a=(x y)', and zsh process substitution '=(cmd)';
#   - glob or wildcard characters (* ? [ ] { } ^ <n-m>, and ~ or # after the first
#     character) in a command word, including the word after a wrapper (env, command,
#     exec, nice, time, timeout, xargs, nohup, noglob, find -exec), except the test
#     commands '[' and '[['. A command word with glob grouping but no wildcard can match
#     only an existing path of the same literal name, so it is refused when that path
#     exists in the working or project directory, or when the command changes directory;
#   - ${(flags)...}, ${~...}, $~..., setopt, unsetopt, emulate, and any word that names
#     the GLOB_SUBST option, which turn variable values into glob patterns or code.
# It recurses into command substitutions, backquotes, process substitutions, every word
# after a shell or eval in the same simple command (so -c strings are scanned as
# commands), the joined arguments of eval, and here-document bodies read by a shell.
# Bodies of other here-documents are scanned for substitutions when the delimiter is
# unquoted and skipped when it is quoted (they are data). The scan only ever refuses;
# any failure of the scan is a refusal.
read -r -d '' ZSCAN_AWK <<'AWK'
BEGIN {
  UNTERM = "The command has an unterminated quote or backquote, so its words cannot be inspected."
  UNBAL = "The command has an unbalanced parenthesis or brace, so its words cannot be inspected."
  PFLAG = "zsh parameter flags ${(...)} and the forms ${~...} and $~... can evaluate or glob a variable value, which policy cannot inspect."
  PH = "\001"; US = "\037"
  m = split("bash sh zsh dash ksh fish csh tcsh eval", a, " "); for (k = 1; k <= m; k++) SHELLS[a[k]] = 1
  m = split("then do else elif if while until ! { } time nohup command builtin exec noglob nocorrect - coproc", a, " "); for (k = 1; k <= m; k++) PRE[a[k]] = 1
  m = split("env nice timeout xargs stdbuf sudo doas", a, " "); for (k = 1; k <= m; k++) WRAP[a[k]] = 1
  m = split("-u -C -S -P -n -s -k -I -L -E -d -a --unset --chdir --signal --kill-after --adjustment", a, " "); for (k = 1; k <= m; k++) VALFLAG[a[k]] = 1
  m = split("setopt unsetopt emulate", a, " "); for (k = 1; k <= m; k++) ZOPT[a[k]] = 1
}
{ S = (NR == 1) ? $0 : S "\n" $0 }
END {
  if (scan(S, 1)) { gsub(/[\n\t]/, " ", REASON); print "DENY " REASON }
  exit 0
}
function deny(r) { REASON = r; return 1 }
function sq_end(s, i,    j) { j = index(substr(s, i + 1), "'"); return j ? i + j : 0 }
function ansi_end(s, i, n,    j, c) {
  j = i + 1
  while (j <= n) { c = substr(s, j, 1); if (c == "\\") { j += 2; continue }; if (c == "'") return j; j++ }
  return 0
}
function bt_end(s, i, n,    j, c) {
  j = i + 1
  while (j <= n) { c = substr(s, j, 1); if (c == "\\") { j += 2; continue }; if (c == "`") return j; j++ }
  return 0
}
function dq_end(s, i, n,    j, c, k) {
  j = i + 1
  while (j <= n) {
    c = substr(s, j, 1)
    if (c == "\\") { j += 2; continue }
    if (c == "\"") return j
    if (c == "`") { k = bt_end(s, j, n); if (!k) return 0; j = k + 1; continue }
    if (c == "$" && substr(s, j + 1, 1) == "(") { k = paren_end(s, j + 1, n); if (!k) return 0; j = k + 1; continue }
    if (c == "$" && substr(s, j + 1, 1) == "{") { k = brace_end(s, j + 1, n); if (!k) return 0; j = k + 1; continue }
    j++
  }
  return 0
}
function paren_end(s, i, n,    j, c, k, dep) {
  dep = 1; j = i + 1
  while (j <= n) {
    c = substr(s, j, 1)
    if (c == "\\") { j += 2; continue }
    if (c == "$" && substr(s, j + 1, 1) == "'") { k = ansi_end(s, j + 1, n); if (!k) return 0; j = k + 1; continue }
    if (c == "'") { k = sq_end(s, j); if (!k) return 0; j = k + 1; continue }
    if (c == "\"") { k = dq_end(s, j, n); if (!k) return 0; j = k + 1; continue }
    if (c == "`") { k = bt_end(s, j, n); if (!k) return 0; j = k + 1; continue }
    if (c == "(") dep++
    else if (c == ")") { dep--; if (dep == 0) return j }
    j++
  }
  return 0
}
function brace_end(s, i, n,    j, c, k, dep) {
  dep = 1; j = i + 1
  while (j <= n) {
    c = substr(s, j, 1)
    if (c == "\\") { j += 2; continue }
    if (c == "$" && substr(s, j + 1, 1) == "'") { k = ansi_end(s, j + 1, n); if (!k) return 0; j = k + 1; continue }
    if (c == "'") { k = sq_end(s, j); if (!k) return 0; j = k + 1; continue }
    if (c == "\"") { k = dq_end(s, j, n); if (!k) return 0; j = k + 1; continue }
    if (c == "`") { k = bt_end(s, j, n); if (!k) return 0; j = k + 1; continue }
    if (c == "$" && substr(s, j + 1, 1) == "(") { k = paren_end(s, j + 1, n); if (!k) return 0; j = k + 1; continue }
    if (c == "{") dep++
    else if (c == "}") { dep--; if (dep == 0) return j }
    j++
  }
  return 0
}
function dq_unescape(t,    n, j, c, nx, o) {
  n = length(t); o = ""
  for (j = 1; j <= n; j++) {
    c = substr(t, j, 1)
    if (c == "\\" && j < n) {
      nx = substr(t, j + 1, 1)
      if (nx == "$" || nx == "`" || nx == "\"" || nx == "\\") { o = o nx; j++; continue }
      if (nx == "\n") { j++; continue }
    }
    o = o c
  }
  return o
}
function bt_unescape(t,    n, j, c, nx, o) {
  n = length(t); o = ""
  for (j = 1; j <= n; j++) {
    c = substr(t, j, 1)
    if (c == "\\" && j < n) {
      nx = substr(t, j + 1, 1)
      if (nx == "$" || nx == "`" || nx == "\\") { o = o nx; j++; continue }
    }
    o = o c
  }
  return o
}
# grp_safe <group text>: 1 when the group holds an unquoted '|' or a bare '(' at its top
# level, so zsh never reads it as a glob qualifier list.
function grp_safe(t,    n, j, c, k, dep, pc) {
  n = length(t); j = 1; dep = 0; pc = ""
  while (j <= n) {
    c = substr(t, j, 1)
    if (c == "\\") { j += 2; pc = "x"; continue }
    if (c == "'") { k = sq_end(t, j); if (!k) return 0; j = k + 1; pc = "x"; continue }
    if (c == "\"") { k = dq_end(t, j, n); if (!k) return 0; j = k + 1; pc = "x"; continue }
    if (c == "`") { k = bt_end(t, j, n); if (!k) return 0; j = k + 1; pc = "x"; continue }
    if (c == "(") { if (dep == 0 && pc != "$" && pc != "<" && pc != ">" && pc != "=") return 1; dep++ }
    else if (c == ")") dep--
    else if (c == "|" && dep == 0) return 1
    pc = c; j++
  }
  return 0
}
# grp_wild <group text>: 1 when the group holds an unquoted wildcard or alternation.
function grp_wild(t,    n, j, c, k) {
  n = length(t); j = 1
  while (j <= n) {
    c = substr(t, j, 1)
    if (c == "\\") { j += 2; continue }
    if (c == "'") { k = sq_end(t, j); if (!k) return 1; j = k + 1; continue }
    if (c == "\"") { k = dq_end(t, j, n); if (!k) return 1; j = k + 1; continue }
    if (index("*?[]{}^|~#<", c)) return 1
    j++
  }
  return 0
}
# scan_text <text> <depth>: double-quoted text, unquoted here-document bodies, and glob
# groups. Only substitutions run code there, so each one is scanned as a command.
function scan_text(t, d,    n, j, c, k, u) {
  n = length(t); j = 1
  while (j <= n) {
    c = substr(t, j, 1)
    if (c == "\\") { j += 2; continue }
    if (c == "`") {
      k = bt_end(t, j, n); if (!k) return deny(UNTERM)
      if (scan(bt_unescape(substr(t, j + 1, k - j - 1)), d + 1)) return 1
      j = k + 1; continue
    }
    if (c == "$" && substr(t, j + 1, 1) == "(") {
      k = paren_end(t, j + 1, n); if (!k) return deny(UNBAL)
      if (scan(substr(t, j + 2, k - j - 2), d + 1)) return 1
      j = k + 1; continue
    }
    if (c == "$" && substr(t, j + 1, 1) == "{") {
      k = brace_end(t, j + 1, n); if (!k) return deny(UNBAL)
      u = substr(t, j + 2, k - j - 2)
      if (u ~ /^[(~]/) return deny(PFLAG)
      if (scan_text(u, d)) return 1
      j = k + 1; continue
    }
    j++
  }
  return 0
}
# emit <depth>: print the simple command just read, for the Terraform state check.
function emit(d) {
  if (WL[d] != "") print "CMD" US d US (PP[d] && !XA[d] ? 1 : 0) WL[d]
  WL[d] = ""; PP[d] = 0; XA[d] = 0
}
# wl <word> <glob flag>: one word for emit (newlines and separators become spaces).
function wl(t, g) { gsub(/[\n\037]/, " ", t); return US (g ? "G" : "-") t }
function endcmd(d) {
  emit(d)
  if (EV[d] && EVT[d] != "" && scan(EVT[d], d + 1)) return 1
  EXP[d] = 1; LF[d] = 0; SH[d] = 0; REDIR[d] = 0; EV[d] = 0; EVT[d] = ""; SER[d]++
  return 0
}
# endword <depth>: judge the word just completed. EXP is 1 while the next word is the
# command word, 2 while it follows a wrapper (flags, numbers, and option values are
# skipped), and 0 for arguments.
function endword(d,    t, g, gr, b, h, lw, lit) {
  if (!INW[d]) return 0
  t = WT[d]; g = WG[d]; gr = WGRP[d]
  if (WB[d] && t != "{" && t != "}" && t != "{}") g = 1
  INW[d] = 0; WT[d] = ""; WG[d] = 0; WB[d] = 0; WGRP[d] = 0
  lw = tolower(t); gsub(/_/, "", lw)
  if (index(lw, "globsubst")) return deny("The word '" t "' names the zsh GLOB_SUBST option, which turns variable values into glob patterns that can run code.")
  if (REDIR[d]) { REDIR[d] = 0; return 0 }
  if (WL[d] != "") WL[d] = WL[d] wl(t, g)
  if (SH[d] && scan(t, d + 1)) return 1
  if (EV[d]) EVT[d] = EVT[d] " " t
  b = t; sub(/.*\//, "", b); b = tolower(b)
  if (b in SHELLS) {
    SH[d] = 1
    for (h = 1; h <= NH[d]; h++) if (HSER[d, h] == SER[d]) HSH[d, h] = 1
  }
  if (EXP[d] == 0) {
    if (t == "-exec" || t == "-execdir" || t == "-ok" || t == "-okdir") EXP[d] = 1
    return 0
  }
  if (t ~ /^[A-Za-z_][A-Za-z0-9_]*\+?=/) { LF[d] = 0; return 0 }
  if (t == "[" || t == "[[") { EXP[d] = 0; return 0 }
  if (substr(t, 1, 1) == "=" && t ~ /[^=]/) return deny("The command word '" t "' begins with '=', which zsh replaces with the path of a program (EQUALS expansion), so the program cannot be checked.")
  if (g) return deny("The command word '" t "' contains glob or wildcard characters, so the program it runs cannot be checked.")
  if (EXP[d] == 2) {
    if (substr(t, 1, 1) == "-") { LF[d] = (t in VALFLAG); return 0 }
    if (t ~ /^[0-9][0-9.]*[smhd]?$/) { LF[d] = 0; return 0 }
    if (LF[d]) { LF[d] = 0; return 0 }
  } else {
    if (b in PRE) return 0
    if (b in WRAP) { EXP[d] = 2; LF[d] = 0; if (b == "xargs") XA[d] = 1; return 0 }
    if (substr(t, 1, 1) == "-") { EXP[d] = 2; LF[d] = (t in VALFLAG); return 0 }
  }
  if (b in ZOPT) return deny("'" t "' changes zsh options (for example GLOB_SUBST), which can make later words run code.")
  EXP[d] = 0
  if (WL[d] == "") WL[d] = wl(t, g)
  if (b == "eval") EV[d] = 1
  if (gr) {
    lit = t; gsub(/[()"'\\]/, "", lit)
    if (lit == "" || index(lit, "\n")) return deny("The command word '" t "' uses zsh glob grouping, so the program it runs cannot be checked.")
    print "GROUP " lit
  }
  return 0
}
# scan <text> <depth>: one shell command list. Returns 1 (with REASON) to refuse.
function scan(s, d,    n, i, c, k, t, h, e, line, cc, body, delim, hq, hs, nx) {
  if (d > 12) return deny("The command nests shells, substitutions, or here-documents too deeply to inspect.")
  n = length(s); i = 1
  INW[d] = 0; WT[d] = ""; WG[d] = 0; WB[d] = 0; WGRP[d] = 0; NH[d] = 0; SER[d] = 0; PB[d] = 1
  WL[d] = ""; PP[d] = 0; print "ENTER" US d
  EXP[d] = 1; LF[d] = 0; SH[d] = 0; REDIR[d] = 0; EV[d] = 0; EVT[d] = ""
  while (i <= n) {
    c = substr(s, i, 1)
    if (c == "\\") {
      nx = substr(s, i + 1, 1)
      if (nx != "\n") { WT[d] = WT[d] nx; INW[d] = 1; PB[d] = 0 }
      i += 2; continue
    }
    if (c == " " || c == "\t") { if (endword(d)) return 1; PB[d] = 1; i++; continue }
    if (c == "\n") {
      if (endword(d) || endcmd(d)) return 1
      i++
      for (h = 1; h <= NH[d]; h++) {
        body = ""
        while (i <= n) {
          e = index(substr(s, i), "\n")
          line = e ? substr(s, i, e - 1) : substr(s, i)
          i = e ? i + e : n + 1
          cc = line; if (HS[d, h]) sub(/^\t+/, "", cc)
          if (cc == HD[d, h]) break
          body = body line "\n"
        }
        if (HSH[d, h]) { if (scan(body, d + 1)) return 1 }
        else if (!HQ[d, h]) { if (scan_text(body, d)) return 1 }
      }
      NH[d] = 0; PB[d] = 1
      continue
    }
    if (c == "#" && !INW[d] && PB[d]) { e = index(substr(s, i), "\n"); i = e ? i + e - 1 : n + 1; continue }
    if (c == ";" || c == "|") {
      if (endword(d) || endcmd(d)) return 1
      PP[d] = (c == "|" && substr(s, i + 1, 1) != "|" && substr(s, i - 1, 1) != "|")
      PB[d] = 1; i++; continue
    }
    if (c == "&") {
      if (substr(s, i + 1, 1) == ">") {
        if (endword(d)) return 1
        i += 2; if (substr(s, i, 1) == ">") i++
        REDIR[d] = 1; PB[d] = 1; continue
      }
      if (endword(d) || endcmd(d)) return 1
      PB[d] = 1; i++; continue
    }
    if (c == "<" && match(substr(s, i), /^<[0-9]*-[0-9]*>/)) {
      WT[d] = WT[d] substr(s, i, RLENGTH); WG[d] = 1; INW[d] = 1; PB[d] = 0; i += RLENGTH; continue
    }
    if ((c == "<" || c == ">") && substr(s, i + 1, 1) == "(") {
      if (endword(d)) return 1
      k = paren_end(s, i + 1, n); if (!k) return deny(UNBAL)
      if (scan(substr(s, i + 2, k - i - 2), d + 1)) return 1
      WT[d] = PH; INW[d] = 1; PB[d] = 0; i = k + 1; continue
    }
    if (c == "<" || c == ">") {
      if (INW[d] && WT[d] ~ /^[0-9]+$/ && !WG[d]) { INW[d] = 0; WT[d] = "" }
      else if (endword(d)) return 1
      if (c == "<") PP[d] = 0   # a redirected stdin replaces the pipe
      if (substr(s, i, 3) == "<<<") { REDIR[d] = 1; i += 3; PB[d] = 1; continue }
      if (substr(s, i, 2) == "<<") {
        i += 2; hs = 0
        if (substr(s, i, 1) == "-") { hs = 1; i++ }
        while (substr(s, i, 1) == " " || substr(s, i, 1) == "\t") i++
        delim = ""; hq = 0
        while (i <= n) {
          cc = substr(s, i, 1)
          if (index(" \t\n;&|<>()", cc)) break
          if (cc == "'") { k = sq_end(s, i); if (!k) return deny(UNTERM); delim = delim substr(s, i + 1, k - i - 1); hq = 1; i = k + 1; continue }
          if (cc == "\"") { k = dq_end(s, i, n); if (!k) return deny(UNTERM); delim = delim substr(s, i + 1, k - i - 1); hq = 1; i = k + 1; continue }
          if (cc == "\\") { delim = delim substr(s, i + 1, 1); hq = 1; i += 2; continue }
          delim = delim cc; i++
        }
        if (delim == "") return deny("A here-document has no delimiter, so its body cannot be located.")
        h = ++NH[d]; HD[d, h] = delim; HQ[d, h] = hq; HS[d, h] = hs; HSH[d, h] = SH[d]; HSER[d, h] = SER[d]
        PB[d] = 1; continue
      }
      i++
      while (i <= n && index("<>&|", substr(s, i, 1))) i++
      REDIR[d] = 1; PB[d] = 1; continue
    }
    if (c == "'") {
      k = sq_end(s, i); if (!k) return deny(UNTERM)
      WT[d] = WT[d] substr(s, i + 1, k - i - 1); INW[d] = 1; PB[d] = 0; i = k + 1; continue
    }
    if (c == "\"") {
      k = dq_end(s, i, n); if (!k) return deny(UNTERM)
      t = substr(s, i + 1, k - i - 1)
      if (scan_text(t, d)) return 1
      WT[d] = WT[d] dq_unescape(t); INW[d] = 1; PB[d] = 0; i = k + 1; continue
    }
    if (c == "`") {
      k = bt_end(s, i, n); if (!k) return deny(UNTERM)
      if (scan(bt_unescape(substr(s, i + 1, k - i - 1)), d + 1)) return 1
      WT[d] = WT[d] PH; INW[d] = 1; PB[d] = 0; i = k + 1; continue
    }
    if (c == "$") {
      nx = substr(s, i + 1, 1)
      if (nx == "(") {
        k = paren_end(s, i + 1, n); if (!k) return deny(UNBAL)
        if (scan(substr(s, i + 2, k - i - 2), d + 1)) return 1
        WT[d] = WT[d] PH; INW[d] = 1; PB[d] = 0; i = k + 1; continue
      }
      if (nx == "{") {
        k = brace_end(s, i + 1, n); if (!k) return deny(UNBAL)
        t = substr(s, i + 2, k - i - 2)
        if (t ~ /^[(~]/) return deny(PFLAG)
        if (scan_text(t, d)) return 1
        WT[d] = WT[d] PH; INW[d] = 1; PB[d] = 0; i = k + 1; continue
      }
      if (nx == "'") {
        k = ansi_end(s, i + 1, n); if (!k) return deny(UNTERM)
        WT[d] = WT[d] substr(s, i + 2, k - i - 2); INW[d] = 1; PB[d] = 0; i = k + 1; continue
      }
      if (nx == "~") return deny(PFLAG)
      WT[d] = WT[d] "$"; INW[d] = 1; PB[d] = 0; i++; continue
    }
    if (c == "(") {
      if (substr(s, i + 1, 1) == "#") return deny("'(#' starts zsh glob flags or a (#q...) qualifier list, which can run code.")
      k = paren_end(s, i, n); if (!k) return deny(UNBAL)
      t = substr(s, i + 1, k - i - 1)
      if (!INW[d] && PB[d] && EXP[d] >= 1 && !REDIR[d]) {
        if (scan(t, d + 1)) return 1
        PB[d] = 0; EXP[d] = 0; i = k + 1; continue
      }
      if (index(t, "(#")) return deny("'(#' starts zsh glob flags or a (#q...) qualifier list, which can run code.")
      if (!grp_safe(t)) return deny("'(" t ")' directly after word or glob text is a zsh glob qualifier list (for example *(e:'cmd':) or *(+fn)), which can run code. A function definition 'f() {' and an array assignment 'a=(...)' have the same shape and are refused too.")
      if (scan_text(t, d)) return 1
      if (grp_wild(t)) WG[d] = 1
      WT[d] = WT[d] "(" t ")"; WGRP[d] = 1; INW[d] = 1; PB[d] = 0; i = k + 1; continue
    }
    if (c == ")") {
      emit(d)
      INW[d] = 0; WT[d] = ""; WG[d] = 0; WB[d] = 0; WGRP[d] = 0
      EXP[d] = 1; LF[d] = 0; REDIR[d] = 0; PB[d] = 1; i++; continue
    }
    WT[d] = WT[d] c
    if (c == "*" || c == "?" || c == "[" || c == "]" || c == "^") WG[d] = 1
    else if (c == "{" || c == "}") WB[d] = 1
    else if ((c == "~" || c == "#") && INW[d]) WG[d] = 1
    INW[d] = 1; PB[d] = 0; i++
  }
  if (endword(d) || endcmd(d)) return 1
  return 0
}
AWK
ROUTE_ZSH="Write every command word literally (no glob or wildcard characters and no leading '='), keep parentheses that are data inside quotes, and do not use zsh glob qualifiers, glob flags, parameter flags, or option changes. Known limitation 10 in docs/agents.md lists what this check covers."
ZSCAN_OUT="$(printf '%s' "$CMD" | awk "$ZSCAN_AWK")" \
  || block "The zsh expansion scan of the command failed, so the command cannot be inspected." "$ROUTE_ZSH"
ST_LINES=""   # simple commands for the Terraform state check at the end of this file
while IFS= read -r ZL; do
  [ -n "$ZL" ] || continue
  case "$ZL" in
    "CMD$(printf '\037')"*|"ENTER$(printf '\037')"*) ST_LINES="$ST_LINES$ZL
" ;;
    'DENY '*) block "${ZL#DENY }" "$ROUTE_ZSH" ;;
    'GROUP '*)
      ZW="${ZL#GROUP }"
      case "$ZW" in *'$'*|*"$SEP"*)
        block "The command word '$ZW' combines zsh glob grouping with an expansion, so the program it runs cannot be checked." "$ROUTE_ZSH" ;;
      esac
      if grep_n '(^|[ ;&|(])(cd|pushd|popd)( |$)'; then
        block "The command word '$ZW' uses zsh glob grouping in a command that changes directory, so the program it runs cannot be checked." "$ROUTE_ZSH"
      fi
      for ZB in "$CWD" "$SC_PROJECT_DIR"; do
        case "$ZW" in /*) ZP="$ZW" ;; *) ZP="${ZB%/}/$ZW" ;; esac
        if [ -e "$ZP" ] || [ -L "$ZP" ]; then
          block "The command word '$ZW' uses zsh glob grouping that matches the existing path '$ZP', so the program it runs cannot be checked." "$ROUTE_ZSH"
        fi
      done ;;
    *) block "The zsh expansion scan returned unexpected output, so the command cannot be inspected." "$ROUTE_ZSH" ;;
  esac
done <<EOF
$ZSCAN_OUT
EOF

# --- Reviewer fence --------------------------------------------------------------
if [ "$WRITER" = "code-reviewer" ]; then
  block "code-reviewer has no shell authority." "Ask the orchestrator for test-engineer output. Report findings with their owners instead."
fi

# --- CLAUDECODE tampering (Phase 12, work order 14, review finding B13-2) -------------
# Claude Code sets CLAUDECODE in every Bash command it runs, and the human-only scripts
# refuse to run when it is set (P12-R7). For every writer, and anywhere in the normalized
# text (so also behind any wrapper, in -c strings, and in substitutions), this refuses:
#   - removing it: unset (and pattern unset or typeset with -m), env -u, -uNAME,
#     --unset NAME, --unset=NAME (and abbreviations of --unset);
#   - emptying the environment: env -i (in any option cluster), env -, env
#     --ignore-environment (and abbreviations), an attached env -S string holding -i, and
#     exec -c;
#   - any assignment: NAME=, NAME+=, ${NAME:=...}, ${NAME=...}, and the builtins that
#     assign or change a variable (export, declare, typeset, local, readonly, integer,
#     float, read, printf -v, getopts, mapfile, readarray, vared, for, select).
# It matches text, so a command that only mentions such a form is refused too (known
# limitation 1); a search for the bare word, such as rg -F -n CLAUDECODE <path>, is
# allowed. Other ways to clear the environment are not seen (known limitation 18).
ROUTE_CC="CLAUDECODE tells the human-only scripts that Claude Code started them, so they refuse to run (P12-R7). Agents never unset, reassign, or hide it, and never start a command with an emptied environment. Prepare the command for the human to run outside Claude Code instead. Known limitation 18 in docs/agents.md lists what this check covers."
CCW='claudecode([^a-z0-9_]|$)'
if grep_n "(-[a-z]*u ?|--u[a-z]*[ =]?)$CCW" \
  || grep_n '(^|[^a-z0-9_])claudecode(\+|:)?=' \
  || grep_n "(^|[ ;&|(])(unset|export|declare|typeset|local|readonly|integer|float|read|printf|getopts|mapfile|readarray|vared|for|select)( [^;&|()]*)? [+-]*$CCW"; then
  block "Unsetting, reassigning, or hiding CLAUDECODE is denied." "$ROUTE_CC"
fi
if grep_n '(^|[ ;&|(])(unset|typeset|declare|export|local|readonly)( [^;&|()]*)? -[a-z]*m[a-z]*([ ;&|)]|$)'; then
  block "Pattern-based unset or typeset (-m) is denied, because a pattern can remove or change CLAUDECODE without naming it." "$ROUTE_CC"
fi
if grep_n '(^|[ ;&|(/])env( +(-[a-z]*[ucsp]|--(unset|chdir|split-string)) +[^ ;&|()-][^ ;&|()]*| +-[^ ;&|()]+| +[a-z_][a-z0-9_]*=[^ ;&|()]*)* +(-[a-z]*i[a-z]*|--i[a-z-]*|-|-s[^ ;&|()]*-i[^ ;&|()]*)([ ;&|)]|$)' \
  || grep_n '(^|[ ;&|(])exec( +-a +[^ ;&|()]+| +-[a-z]+)* +-[a-z]*c[a-z]*([ ;&|)]|$)'; then
  block "Starting a command with an emptied environment (env -i, env -, exec -c) is denied, because it removes CLAUDECODE." "$ROUTE_CC"
fi

# --- Terraform and other IaC ------------------------------------------------------
TFRE='(terraform|tofu|terragrunt)( +-[^ ]+)*'
if grep_n "(^|[^a-z0-9_.-])$TFRE +(apply|destroy|import|taint|untaint|force-unlock|run-all)( |$)"; then
  block "terraform apply, destroy, import, taint, and force-unlock are denied for every agent." "$ROUTE_TF"
fi
if grep_n "(^|[^a-z0-9_.-])$TFRE +state +(rm|mv|push|replace-provider)( |$)"; then
  block "Terraform state mutation is denied." "$ROUTE_TF"
fi
if grep_n "(^|[^a-z0-9_.-])$TFRE +workspace +delete( |$)"; then
  block "Terraform workspace deletion is denied." "$ROUTE_TF"
fi
if grep_n ' -auto-approve( |=|$)'; then
  block "-auto-approve bypasses the human plan review." "$ROUTE_TF"
fi
if grep_n '(^|[^a-z])(cdk|cdktf) +destroy( |$)|(^|[^a-z])sam +delete( |$)|(^|[^a-z])pulumi +(destroy|up)( |$)|(^|[^a-z])eksctl +delete( |$)'; then
  block "Infrastructure teardown outside Terraform is denied." "$ROUTE_TF"
fi

# --- Filesystem, disk, and privilege wipes ------------------------------------------
if grep_n '(^|[ ;&|(])(sudo|doas)( |$)'; then
  block "Privilege escalation (sudo or doas) is denied." "Agents never need root. Ask the human to run it."
fi
if grep_n '(^|[ ;&|(])(mkfs[a-z0-9.]*|wipefs|fdisk|sfdisk|shred)( |$)|diskutil +(erase|zero|secureerase|partitiondisk|reformat)|(^|[ ;&|(])dd( [^;&|]*)? of=/dev/|> ?/dev/(sd|disk|nvme|hd)'; then
  block "Disk wipe or raw device write is denied." "This never belongs in an agent workflow."
fi
if grep_n ':\(\) ?\{'; then
  block "Fork bomb pattern detected." "This never belongs in an agent workflow."
fi
if grep_n '(^|[ ;&|(])(chmod|chown|chgrp)( +-[a-z]*)* +-[a-z]*r[a-z]*( [^;&|]*)? (/|~|~/|\.|\./|\.\.|\$home|/\*)( |$)'; then
  block "Recursive permission or ownership change on a broad path is denied." "Change permissions only on specific owned files."
fi
if grep_n '(^|[ ;&|(])chmod( [^;&|]*)? (0?777|a\+rwx|ugo\+rwx)( |$)'; then
  block "World-writable permissions are denied." "Use the narrowest mode, for example chmod +x on an owned script."
fi

# --- Destructive database, graph, and index commands ---------------------------------
if grep_n '(^|[^a-z])drop +(table|database|schema|keyspace|index|graph)( |$)|truncate +table|delete +from|\.drop\(\)|detach +delete|initiatedatabasereset|performdatabasereset|resetdatabase|flushall|flushdb'; then
  block "Destructive database, graph, or index command." "Data destruction needs explicit human approval and an approved script. See the escalation policy in docs/agents.md."
fi
if grep_n '(^|[ ;&|(])curl( [^;&|]*)? (-x ?|--request ?)(delete|put|patch|post)( |$)'; then
  if [ "$WRITER" = "deploy-engineer" ] || [ "$WRITER" = "incident-responder" ] || grep_n '(-x ?|--request ?)delete( |$)'; then
    block "Mutating HTTP request (DELETE, or a write verb from an operator agent)." "Search-index and graph data changes go through storage loaders and approved scripts."
  fi
fi

# --- Shell-level secret access --------------------------------------------------------
if grep_n '(^|[ ;&|(])(printenv|compgen +-v|export +-p|declare +-[a-z]*[px])( |$)|(^ ?|[;&|(] ?)env( *$| *[;&|])|/proc/[^ ]*/environ|(^|[ ;&|(])gh +auth +token|git +credential|credential\.helper|security +find-(generic|internet)-password'; then
  block "Dumping the environment or credential stores is denied." "Secrets reach ScholarChain only through AWS Secrets Manager or approved placeholders."
fi

# --- Tokenized checks ---------------------------------------------------------------
READERS=" cat less more head tail grep egrep fgrep rg ag awk gawk sed cut base64 xxd od hexdump strings source . cp scp rsync tar zip unzip openssl gpg vim vi nvim nano emacs code open bat nl tac sort uniq diff cmp jq yq python python3 node ruby perl php sqlite3 xargs "

CONTM="$(printf '\002')"
split_segs() {
  # A ')' directly followed by a word character marks the next segment as the rest of a
  # word that starts with a command substitution, for example $(dirname x)/run.
  printf '%s' "$1" | sed -E "s/\)([^ ;&|()])/)$CONTM\1/g" | tr ';|&()' '\n\n\n\n\n'
}
# plain_search_parens <command> : the Phase 5 '(' false positive. split_segs treats every
# '(' and ')' as a command boundary, even inside quotes, so the word after a quoted '('
# in a search pattern was judged as a program path. When the raw command is one plain
# rg or grep command, print it with every '(' and ')' inside quotes replaced by a space
# and return 0; only command splitting then uses that text. Plain means all of:
#   - at most 4096 bytes of printable ASCII (no newline, tab, control character,
#     Unicode quote-like, Unicode space, or zero-width character);
#   - it starts with the literal word 'rg ' or 'grep ' (no assignment, wrapper, or path);
#   - unquoted text uses only letters, digits, space, and - _ . / : , = + @ %;
#   - single-quoted text may hold any printable character except ' ` $ and backslash;
#   - double-quoted text may hold any printable character except " ` $ ! and backslash;
#   - every quote is closed, and at least one '(' or ')' is inside quotes.
# bash and zsh parse such text as one simple command with literal arguments: no
# separator, pipe, redirect, subshell, substitution, expansion, glob, brace, tilde,
# comment, here-document, here-string, history expansion, or escape. Anything else
# returns 1 and the command is split exactly as before. Every other check still runs on
# NORM and NORM_JOIN unchanged, so this changes only where commands are split.
plain_search_parens() {
  local s="$1" n i=0 ch q="" out="" hit=0
  n=${#s}
  [ "$n" -le 4096 ] || return 1
  case "$s" in *[!\ -~]*) return 1 ;; esac
  case "$s" in 'rg '*|'grep '*) ;; *) return 1 ;; esac
  case "$s" in *'('*|*')'*) ;; *) return 1 ;; esac
  while [ "$i" -lt "$n" ]; do
    ch="${s:$i:1}"
    case "$q" in
      "'")
        case "$ch" in
          "'") q="" ;;
          '`'|'$'|'\') return 1 ;;
          '('|')') ch=' '; hit=1 ;;
        esac ;;
      '"')
        case "$ch" in
          '"') q="" ;;
          '`'|'$'|'!'|'\') return 1 ;;
          '('|')') ch=' '; hit=1 ;;
        esac ;;
      *)
        case "$ch" in
          "'"|'"') q="$ch" ;;
          [a-zA-Z0-9]|' '|'-'|'_'|'.'|'/'|':'|','|'='|'+'|'@'|'%') ;;
          *) return 1 ;;
        esac ;;
    esac
    out="$out$ch"
    i=$((i+1))
  done
  [ -z "$q" ] && [ "$hit" = 1 ] || return 1
  printf '%s' "$out"
}
SEG_SRC="$CMD"; SEG_NORM="$NORM"; SEG_JOIN="$NORM_JOIN"
if PS_CMD="$(plain_search_parens "$CMD")"; then
  SEG_SRC="$PS_CMD"
  SEG_NORM="$(split_shell_c "$(normalize "$PS_CMD" ' ; ')")"
  SEG_JOIN="$SEG_NORM"   # printable ASCII without backticks: both variants are equal
fi
SEGS="$(split_segs "$SEG_NORM")"
if [ "$SEG_JOIN" != "$SEG_NORM" ]; then
  # Inspect the JOIN variant too. The marker line resets the tracked working directory.
  SEGS="$SEGS
$SEP
$(split_segs "$SEG_JOIN")"
fi
# bash and zsh end a command at an unquoted newline, but normalize joins lines with a
# space. For a multi-line command, the lines are also inspected as separate commands
# (newline -> ';'). These segments are added to the ones above, never substituted, so a
# newline inside quotes, a line continuation, or a here-document body can only add
# checks (and false positives), never remove one.
NL='
'
case "$SEG_SRC" in
  *"$NL"*)
    NLV="$(printf '%s' "$SEG_SRC" | sed "${SED_SP[@]}")"
    NLV="$(split_shell_c "$(normalize "${NLV//$NL/ ; }" ' ; ')")"
    NLJ="$(printf '%s' "$SEG_SRC" | sed "${SED_JOIN[@]}")"
    NLJ="$(normalize "${NLJ//$NL/ ; }" '')"
    SEGS="$SEGS
$SEP
$(split_segs "$NLV")
$SEP
$(split_segs "$NLJ")" ;;
esac
EFF_CWD="$CWD"

is_flag() { case "$1" in -*) return 0 ;; esac; return 1; }
is_assign() { case "$1" in [a-z_]*=*) case "${1%%=*}" in *[!a-z0-9_]*) return 1 ;; esac; return 0 ;; esac; return 1; }

# Standard system binary directories. A command word in one of them may run by absolute
# path, and PATH may contain only these directories. A path with a '..' segment never
# qualifies, so /bin/../anything cannot borrow the allowlist.
SYSDIRS="/bin /sbin /usr/bin /usr/sbin /usr/libexec /usr/local/bin /opt/homebrew/bin /library/developer/commandlinetools/usr/bin /applications/xcode.app/contents/developer/usr/bin"
has_dotdot() { case "$1" in ..|../*|*/..|*/../*) return 0 ;; esac; return 1; }
is_sysbin() {
  local d
  has_dotdot "$1" && return 1
  for d in $SYSDIRS; do case "$1" in "$d"/?*) return 0 ;; esac; done
  return 1
}

ROUTE_PATH="Run standard tools by name or from the system directories ($SYSDIRS), and approved scripts by their literal repository path. PATH may name only those system directories and the existing \$PATH, so a bare command name can never resolve to a file outside the approved locations."
# path_check <value> : PATH may contain only system directories and $PATH itself. An empty
# entry means the current directory and is refused.
path_check() {
  local v="$1" e d okd oldifs
  case "$v" in ''|:*|*:|*::*) block "PATH value '$v' has an empty entry, which means the current directory." "$ROUTE_PATH" ;; esac
  oldifs="$IFS"; IFS=:
  for e in $v; do
    IFS="$oldifs"
    okd=0
    case "$e" in
      '$path'|'${path}') okd=1 ;;
      *)
        if ! has_dotdot "$e"; then
          for d in $SYSDIRS; do case "$e" in "$d"|"$d"/) okd=1 ;; esac; done
        fi ;;
    esac
    [ "$okd" = 1 ] || block "PATH entry '$e' is not a standard system directory, so a bare command name could run a file outside the approved locations." "$ROUTE_PATH"
    IFS=:
  done
  IFS="$oldifs"
}
# assign_check <token> : environment assignments that change where programs or code load from.
assign_check() {
  local t="$1" name val
  case "$t" in [a-z_]*=*) ;; *) return 0 ;; esac
  name="${t%%=*}"; name="${name%+}"
  case "$name" in ''|*[!a-z0-9_]*) return 0 ;; esac
  val="${t#*=}"
  case "$name" in
    path) case "$t" in path+=*) val="\$path$val" ;; esac; path_check "$val" ;;
    bash_env|zdotdir|pythonpath|pythonstartup|pythonhome|pythonuserbase|rubylib|rubyopt|perl5lib|perllib|perl5opt|node_path|node_options|ld_preload|ld_library_path|dyld_insert_libraries|dyld_library_path|dyld_framework_path|ripgrep_config_path)
      block "Setting ${name} makes a shell or interpreter load code from '$val', which policy cannot inspect." "$ROUTE_EXEC" ;;
  esac
  return 0
}

check_target() {
  # check_target <path> <what>
  local p="$1" what="$2"
  case "$p" in '') return 0 ;; esac
  # A '..' segment is refused before every allow decision (temporary directory, /dev,
  # build scratch, ownership), because /tmp/../../<repo>/x passes a temp-prefix test.
  if sc_has_dotdot "$p"; then
    block "$what targets '$p', which contains a '..' segment and can leave the temporary directory or the caller's territory." "Use a literal path without '..' (inside the repository, or under the system temporary directory)."
  fi
  case "$p" in -*) return 0 ;; esac
  sc_resolve_rel "$p" "$EFF_CWD"
  case "$SC_LOC" in
    tmp|dev) return 0 ;;
    tmplink) block "$what targets '$p', which is under the temporary directory but does not physically land on an ordinary temporary file." "$SC_REASON" ;;
    outside) block "$what targets '$p', which is outside the repository." "Write outside the repo only under the system temporary directory." ;;
    unknown) block "$what targets '$p', which cannot be resolved to a literal repository path." "Use a literal repository path, or use the Write and Edit tools so the ownership fence applies." ;;
  esac
  # The non-roster deny runs first, so no exception below can reach a non-roster writer.
  if [ "$WRITER" != "orchestrator" ] && ! sc_in_roster "$WRITER"; then
    sc_can_write "$WRITER" "$SC_REL"
    block "$what would modify '$SC_REL', but '$WRITER' has no write authority in the repository." "$SC_REASON"
  fi
  sc_is_generated_scratch "$WRITER" "$SC_REL" && return 0
  if ! sc_can_write "$WRITER" "$SC_REL"; then
    block "$what would modify '$SC_REL' outside the territory of '$WRITER'." "$SC_REASON"
  fi
}

ln_sources_check() {
  # ln_sources_check : when ln's destination (the last operand) is in the temporary
  # directory, every source operand must physically resolve under a temp root, outside the
  # repository, and not to a multiply hard-linked file. This covers both 'ln -s' (a link in
  # temp that leads into the repository) and hard 'ln' (a second name for a repository
  # file). A symbolic source that is relative is read against the link's directory, as ln
  # does; with -r or a hard link, against the current directory. Fails closed.
  local a sym=0 relf=0 last="" dabs base sabs k nops=0 pl
  for a in "${ARGS[@]}"; do
    case "$a" in
      --target-directory*|--no-target-directory)
        block "ln $a hides which operand is the destination." "Give the destination as the last operand." ;;
      --symbolic) sym=1 ;;
      --relative) relf=1 ;;
      --*) ;;
      -*t*) block "ln $a hides which operand is the destination." "Give the destination as the last operand." ;;
      -*) case "$a" in *s*) sym=1 ;; esac; case "$a" in *r*) relf=1 ;; esac ;;
      *) last="$a"; nops=$((nops+1)) ;;
    esac
  done
  [ "$nops" -ge 2 ] || return 0
  sc_resolve_rel "$last" "$EFF_CWD"
  [ "$SC_LOC" = "tmp" ] || return 0
  dabs="$(sc_phys_path "$SC_ABS")" || block "ln destination '$last' cannot be resolved physically." "Use a literal destination path under the system temporary directory."
  if [ "$sym" = 1 ] && [ "$relf" = 0 ]; then
    if [ -d "$dabs" ]; then base="$dabs"; else base="${dabs%/*}"; fi
  else
    base="$EFF_CWD"
  fi
  k=0
  for a in "${ARGS[@]}"; do
    is_flag "$a" && continue
    k=$((k+1)); [ "$k" -lt "$nops" ] || break
    if sc_has_dotdot "$a"; then
      block "ln source '$a' contains a '..' segment, so where a link in the temporary directory leads cannot be verified." "Use a literal source path under the system temporary directory."
    fi
    case "$a" in
      '$tmpdir'/*|'${tmpdir}'/*) sabs="${TMPDIR:-/tmp}"; sabs="${sabs%/}/${a#*/}" ;;
      *'$'*|'~'*) block "ln source '$a' cannot be resolved to a literal path." "Use a literal source path under the system temporary directory." ;;
      /*) sabs="$a" ;;
      *) sabs="${base%/}/${a#./}" ;;
    esac
    pl="$(sc_lower "${SC_PROJECT_DIR%/}")"
    case "$(sc_lower "$sabs")" in
      "$pl"|"$pl"/*) block "ln would make '$last' in the temporary directory lead to the repository path '$a'." "Links and hard links from the temporary directory into the repository bypass the ownership fence. Copy the file instead (cp), or work on a new temporary file." ;;
    esac
    if ! sc_tmp_phys_ok "$sabs"; then
      block "ln source '$a' does not physically resolve to an ordinary file under the system temporary directory." "$SC_REASON" "Links in the temporary directory may point only to other temporary files."
    fi
  done
  return 0
}

into_dir_check() {
  # into_dir_check <what> : when the last operand of cp, mv, install, or ln is an existing
  # directory in the temporary directory, the command writes <dir>/<source basename>.
  # Each such entry is checked like any other write target, so an existing link or hard
  # link with that name cannot carry the write into the repository.
  local a b k=0 nops=0 last="" dabs
  for a in "${ARGS[@]}"; do is_flag "$a" || { last="$a"; nops=$((nops+1)); }; done
  [ "$nops" -ge 2 ] || return 0
  sc_resolve_rel "$last" "$EFF_CWD"
  [ "$SC_LOC" = "tmp" ] || return 0
  dabs="$(sc_phys_path "$SC_ABS")" || block "$1 destination '$last' cannot be resolved physically." "Use a literal destination path under the system temporary directory."
  [ -d "$dabs" ] || return 0
  for a in "${ARGS[@]}"; do
    is_flag "$a" && continue
    k=$((k+1)); [ "$k" -lt "$nops" ] || break
    b="$a"; while [ "${#b}" -gt 1 ] && [ "${b%/}" != "$b" ]; do b="${b%/}"; done
    b="${b##*/}"
    [ -n "$b" ] || continue
    check_target "${dabs%/}/$b" "$1"
  done
  return 0
}

ROUTE_EXEC="Executable locations: scripts listed in the script-authority table of docs/agents.md, and the control-plane hooks and hook tests under .claude/hooks/. Phase evidence under docs/agent-runs/** is never executable. To add a script, route to infra-engineer (authoring) and factory-engineer (authority entry) for human ratification."

exec_check() {
  # exec_check <path> <token-index> : the path is about to be executed as a program.
  local p="$1" idx="$2" rl auth ex needenv envv k nmsg
  sc_resolve_rel "$p" "$EFF_CWD"
  case "$SC_LOC" in
    repo) ;;
    tmp) block "Executing '$p' from the temporary directory is denied." "$ROUTE_EXEC" ;;
    dev) block "Executing a program from '$p' is denied; policy cannot inspect it." "$ROUTE_EXEC" ;;
    outside) block "Executing '$p' is denied: it is outside the approved script locations." "$ROUTE_EXEC" ;;
    *) block "Executing '$p' is denied: it cannot be resolved to a literal repository path." "$ROUTE_EXEC" ;;
  esac
  rl="$(sc_lower "$SC_REL")"
  case "$rl" in
    .claude/hooks/*.sh) return 0 ;;
    scripts/*) ;;
    *) block "Executing '$SC_REL' is denied: it is not an approved script location." "$ROUTE_EXEC" ;;
  esac
  ISSCRIPT=1
  auth="$(sc_script_authority "$SC_REL")" || block "'$SC_REL' is not listed in the script-authority table." "Only scripts listed in docs/agents.md may be executed. Route to factory-engineer to propose an entry."
  ex="${auth%% *}"; needenv="${auth##* }"
  case "$ex" in
    none)
      # Message text only (Phase 12 WO 10, B08-10): every none script is refused the same way.
      nmsg="It is human-only: the human runs it personally, outside Claude Code. Prepare the exact command for the human and verify the output the human records (docs/agents.md)."
      if [ "$rl" = "scripts/cleanup.sh" ]; then nmsg="$nmsg Cleanup lists resources first and needs human confirmation."; fi
      block "'$SC_REL' requires explicit human invocation outside Claude Code." "$nmsg" ;;
    \*) ;;
    *) case ",$ex," in *",$WRITER,"*) ;; *) block "'$WRITER' is not authorized to execute '$SC_REL' (authorized: $ex)." "Return BLOCKED-ON with the authorized agent as owner." ;; esac ;;
  esac
  if [ "$needenv" = "yes" ]; then
    envv=""; k=$((idx+1))
    while [ "$k" -lt "$N" ]; do
      case "${TOK[$k]}" in
        --env) envv="${TOK[$((k+1))]:-}"; break ;;
        --env=*) envv="${TOK[$k]#--env=}"; break ;;
      esac
      k=$((k+1))
    done
    [ -n "$envv" ] || block "'$SC_REL' must be invoked with --env <approved-environment>." "Approved environments are listed in docs/agents.md."
    sc_env_approved "$envv" || block "Environment '$envv' is not an approved environment." "Approved environments are listed in docs/agents.md. Adding one needs human ratification."
  fi
  return 0
}

# python -m runs a module found on sys.path, which starts with the current directory, so
# any module name can resolve to a repository file. Only these standard-library modules,
# which read data but never run a program file, are allowed, and only when the current
# directory holds nothing that could shadow them.
PY_MODULES="json.tool base64 gzip zipfile tarfile calendar platform sysconfig uuid timeit ast dis tokenize"
pymod_check() {
  # pymod_check <module>
  local m="$1" top okm x
  m="${m%%[ ;&|]*}"
  case "$m" in
    pytest|py.test|unittest|unittest.*|nose|nose2)
      block "python -m $m discovers and runs repository files as test code, which policy cannot inspect." "ScholarChain tests run through sbt check. $ROUTE_EXEC" ;;
    runpy|pdb|cprofile|profile|trace|doctest)
      block "python -m $m runs a program file or module chosen by its arguments, which policy cannot inspect." "$ROUTE_EXEC" ;;
  esac
  okm=0
  for x in $PY_MODULES; do [ "$m" = "$x" ] && okm=1; done
  [ "$okm" = 1 ] || block "python -m '$m' is not an allowed module, and python -m can run any module file reachable from the current directory." "Allowed modules: $PY_MODULES. Use inline code (python3 -c) or an approved script. $ROUTE_EXEC"
  top="${m%%.*}"
  if [ -e "${EFF_CWD%/}/$top" ] || [ -e "${EFF_CWD%/}/$top.py" ]; then
    block "python -m $m would load '$top' from the current directory '$EFF_CWD' instead of the standard library." "$ROUTE_EXEC"
  fi
  return 0
}

# Redirection targets (>, >>, N>, &>), excluding fd duplication like 2>&1.
# check_redirs <text> : check every redirect target in <text> against EFF_CWD. It runs once
# on the whole command (initial directory) and again on each segment that follows a cd, so
# a relative redirect after 'cd <dir>' is judged where it will land.
check_redirs() {
  local R
  while read -r R; do
    [ -n "$R" ] || continue
    case "$R" in *[!0-9]*) ;; *) continue ;; esac   # numeric comparisons such as $1>5
    case "$R" in =*|\$[0-9]*|\$nf|\$nr) continue ;; esac   # awk comparisons such as NR>=2, $3>$2
    check_target "$R" "Output redirection"
  done <<EOF
$(printf ' %s \n' "$1" | grep -oE '[0-9&]?>>?\|? ?[^ ;&|<>()]+' | sed -e 's/^[0-9&]\{0,1\}>\{1,2\}|\{0,1\} \{0,1\}//')
EOF
}
check_redirs "$NORM
$NORM_JOIN"

aws_classify() {
  local svc="$1" op="$2"
  [ -n "$svc" ] || return 0
  case "$svc" in help) return 0 ;; esac
  case "$op" in help|'') [ "$svc" = "configure" ] || return 0 ;; esac
  case "$svc" in
    configure|sso|login)
      block "aws $svc touches local AWS credentials." "Credentials are configured by the human outside Claude Code." ;;
  esac
  case "$svc $op" in
    "secretsmanager get-secret-value"|"secretsmanager batch-get-secret-value"|ssm\ get-parameter*|\
    "ecr get-login-password"|"ecr get-authorization-token"|"ecr-public get-login-password"|\
    "sts get-session-token"|"sts get-federation-token"|sts\ assume-role*|"codeartifact get-authorization-token"|\
    "rds generate-db-auth-token"|"kms decrypt"|kms\ generate-data-key*|"cognito-identity get-credentials-for-identity"|"sso get-role-credentials")
      block "aws $svc $op retrieves secret or credential material." "Secrets are injected at runtime from Secrets Manager by the deployed roles, never read by agents." ;;
  esac
  if [ "$svc" = "s3" ]; then
    case "$op" in
      ls) return 0 ;;
      rb|rm) block "aws s3 $op is a destructive S3 operation (bucket removal or object deletion, including --recursive)." "$ROUTE_AWS" ;;
      *) block "aws s3 $op mutates S3 or creates access URLs." "$ROUTE_AWS" ;;
    esac
  fi
  case "$op" in
    describe-*|list-*|get-*|head-*|batch-get-*|lookup-*|search-*|query|query-*|scan|filter-log-events|tail|wait|validate-*|estimate-*|simulate-*)
      return 0 ;;
  esac
  case "$svc $op" in
    *" delete-"*|*" delete"|*" batch-delete-"*|*" terminate-"*|*" remove-"*|*" purge-"*|*" schedule-key-deletion"|*" disable-key"|*" deregister-"*|*" detach-"*|*" revoke-"*|*" cancel-"*|*" stop-"*)
      block "aws $svc $op is a destructive AWS operation (delete, terminate, remove, purge, or similar)." "$ROUTE_AWS" "Destructive operations require explicit human approval per docs/agents.md." ;;
    "emr modify-instance-groups"|"emr modify-instance-fleet"|"emr put-managed-scaling-policy"|"emr add-instance-groups"|"emr add-instance-fleet"|"emr run-job-flow"|"emr put-auto-scaling-policy"|\
    "ecs update-service"|"application-autoscaling register-scalable-target"|"application-autoscaling put-scaling-policy"|"autoscaling set-desired-capacity"|"autoscaling update-auto-scaling-group")
      block "aws $svc $op is a scale or capacity change." "$ROUTE_AWS" "Expensive scale changes need human cost approval per docs/agents.md." ;;
  esac
  block "aws $svc $op is not a read-only AWS operation." "$ROUTE_AWS"
}

operator_allowed() {
  # operator_allowed <cmd> <index>: read-only inspection for deploy-engineer and incident-responder
  local c="$1" i="$2" a sub
  case "$c" in
    cd|ls|cat|head|tail|wc|grep|egrep|fgrep|rg|jq|shasum|sha256sum|md5|md5sum|date|pwd|echo|printf|test|\[|true|false|sort|uniq|cut|tr|column|basename|dirname|realpath|stat|file|diff|aws|which|type) return 0 ;;
    find)
      for a in "${TOK[@]}"; do case "$a" in -delete|-exec|-execdir|-ok|-okdir|-fprint*|-fls) return 1 ;; esac; done
      return 0 ;;
    curl)
      local prev=""
      for a in "${TOK[@]}"; do
        case "$a" in -d|--data*|-f|--form*|-t|--upload-file|-o|--output|-o?*|-x?*|--request=*) return 1 ;; esac
        case "$prev" in -x|--request) case "$a" in get|head) ;; *) return 1 ;; esac ;; esac
        prev="$a"
      done
      return 0 ;;
    git)
      sub="$GIT_SUB"
      case "$sub" in
        status|log|diff|show|rev-parse|describe|ls-files|blame|shortlog|remote|cat-file) return 0 ;;
        config) for a in "${TOK[@]}"; do case "$a" in --get|--get-all|--list|-l) return 0 ;; esac; done; return 1 ;;
        branch|tag) for a in "${TOK[@]:$((i+2))}"; do case "$a" in --list|-l|-a|-r|--show-current|--contains|--points-at) ;; *) return 1 ;; esac; done; return 0 ;;
      esac
      return 1 ;;
  esac
  return 1
}

while read -r SEG; do
  [ -n "$SEG" ] || continue
  if [ "$SEG" = "$SEP" ]; then EFF_CWD="$CWD"; continue; fi
  CONT=0
  case "$SEG" in "$CONTM"*) SEG="${SEG#"$CONTM"}"; CONT=1 ;; esac
  XARGS_SEEN=0
  TOK=($SEG)
  GIT_SUB=""
  N=${#TOK[@]}
  [ "$N" -gt 0 ] || continue

  # zsh EQUALS expansion: a word that begins with '=' becomes the path of a program
  # ('=git' -> /usr/bin/git). Refused in every position and every segment, including -c
  # strings, newline segments, and words after wrappers (Phase 5 work order 50).
  for T in "${TOK[@]}"; do
    case "$T" in =*[!=]*)
      block "The word '$T' begins with '=', which zsh replaces with the path of a program (EQUALS expansion), so the program cannot be checked." "Write the command name without a leading '='. To create text that contains such a word, use the Write tool." ;;
    esac
  done

  # Secret paths anywhere in the segment.
  FIRST="${TOK[0]}"
  READER=0; case "$READERS" in *" $FIRST "*) READER=1 ;; esac
  for T in "${TOK[@]}"; do
    T2="${T#<}"; T2="${T2#@}"; T2="${T2##*=}"; T2="${T2#file://}"
    case "$T2" in ''|-*) continue ;; esac
    if [ "$READER" = 1 ] || case "$T2" in */*|*.*) true ;; *) false ;; esac; then
      if sc_is_secret_path "$T2"; then
        block "Shell access to secret material '$T2' is denied (.env*, keys, credential stores, Terraform state and plan files)." \
              "Secrets reach ScholarChain only through AWS Secrets Manager or approved placeholders. Ask the human for a non-secret placeholder."
      fi
    fi
  done

  # AWS CLI invocations anywhere in the segment.
  i=0
  while [ "$i" -lt "$N" ]; do
    T="${TOK[$i]}"; T="${T#\$}"
    case "$T" in
      aws|*/aws)
        j=$((i+1)); SVC=""; OP=""
        while [ "$j" -lt "$N" ]; do
          A="${TOK[$j]}"
          case "$A" in
            --profile|--region|--output|--endpoint-url|--color|--ca-bundle|--cli-read-timeout|--cli-connect-timeout|--cli-binary-format|--query) j=$((j+2)); continue ;;
            -*) j=$((j+1)); continue ;;
          esac
          if [ -z "$SVC" ]; then SVC="$A"; else OP="$A"; break; fi
          j=$((j+1))
        done
        aws_classify "$SVC" "$OP" ;;
    esac
    i=$((i+1))
  done

  # Git floor and subagent git fence.
  i=0
  while [ "$i" -lt "$N" ]; do
    if [ "${TOK[$i]}" = "git" ]; then
      j=$((i+1))
      while [ "$j" -lt "$N" ]; do
        case "${TOK[$j]}" in
          -c|-C|--git-dir|--work-tree|--namespace) j=$((j+2)) ;;
          -*) j=$((j+1)) ;;
          *) break ;;
        esac
      done
      SUB="${TOK[$j]:-}"
      REST=" ${TOK[*]:$((j+1))} "
      case "$SUB" in
        push)
          case "$REST" in
            *" --force"*|*" -f "*|*" --mirror "*|*" --delete "*|*" -d "*|*" --prune "*|*" +"*|*" :"*)
              block "Force push, mirror push, or remote ref deletion is denied." "$ROUTE_GIT" ;;
          esac
          for A in $REST; do case "$A" in --*) ;; -*f*) block "Force push (short flag $A) is denied." "$ROUTE_GIT" ;; esac; done ;;
        reset)
          case "$REST" in *" --hard"*|*" --merge"*|*" --keep"*) block "git reset --hard discards work." "$ROUTE_GIT" ;; esac ;;
        clean)
          for A in $REST; do case "$A" in --force|-*f*) case "$A" in --*) [ "$A" = "--force" ] && block "git clean -f deletes untracked files." "$ROUTE_GIT" ;; *) block "git clean -f deletes untracked files." "$ROUTE_GIT" ;; esac ;; esac; done ;;
        checkout|restore)
          case "$REST" in *" . "*|*" -- . "*|*" --force "*|*" -f "*|*" --worktree "*) block "Discarding working-tree changes is denied." "$ROUTE_GIT" ;; esac ;;
        filter-branch|filter-repo|replace) block "History rewriting is denied." "$ROUTE_GIT" ;;
        update-ref) case "$REST" in *" -d "*) block "Ref deletion is denied." "$ROUTE_GIT" ;; esac ;;
        reflog) case "$REST" in *" expire "*|*" delete "*) block "Reflog expiry is denied." "$ROUTE_GIT" ;; esac ;;
        gc) case "$REST" in *"--prune"*) block "git gc --prune is denied." "$ROUTE_GIT" ;; esac ;;
        stash) case "$REST" in *" drop "*|*" clear "*) block "Dropping stashes is denied." "$ROUTE_GIT" ;; esac ;;
        branch) case "$REST" in *" -d "*|*" -D "*|*" --delete "*|*" -f "*|*" --force "*) block "Branch deletion or forced branch moves are denied." "$ROUTE_GIT" ;; esac ;;
      esac
      if [ "$WRITER" != "orchestrator" ]; then
        case "$SUB" in
          commit|push|reset|checkout|switch|restore|stash|apply|am|rebase|merge|cherry-pick|revert|clean|rm|mv|gc|update-ref|reflog|worktree|add|notes|submodule|clone|init|pull|fetch)
            block "Subagent '$WRITER' may not run 'git $SUB'. Git state changes belong to the human." "$ROUTE_GIT" ;;
          tag|branch)
            for A in ${TOK[*]:$((j+1))}; do case "$A" in --list|-l|-a|-r|--show-current|--contains|--points-at) ;; *) block "Subagent '$WRITER' may not create or move git $SUB refs." "$ROUTE_GIT" ;; esac; done ;;
        esac
      fi
      GIT_SUB="$SUB"
    fi
    i=$((i+1))
  done

  # Find the command word after assignments and wrappers.
  # Prefix assignments (NAME=value, NAME+=value) are checked for PATH and code-loading
  # variables. A wrapper named by absolute system path (/usr/bin/env) counts as the wrapper.
  ci=0; INENV=0
  while [ "$ci" -lt "$N" ]; do
    T="${TOK[$ci]}"
    case "$T" in
      [a-z_]*=*)
        AN="${T%%=*}"; AN="${AN%+}"
        case "$AN" in ''|*[!a-z0-9_]*) ;; *) assign_check "$T"; ci=$((ci+1)); continue ;; esac ;;
    esac
    if [ "$INENV" = 1 ]; then
      case "$T" in
        -u|-c|--unset|--chdir) ci=$((ci+2)); continue ;;
        -p) path_check "${TOK[$((ci+1))]:-}"; ci=$((ci+2)); continue ;;
        -*) ci=$((ci+1)); continue ;;
      esac
    fi
    W="$T"; if is_sysbin "$T"; then W="${T##*/}"; fi
    case "$W" in
      env) INENV=1; ci=$((ci+1)); continue ;;
      command|builtin|exec|eval|nohup|time|then|do|else|if|while|until|'!'|'{'|'}'|'$') ci=$((ci+1)); continue ;;
      nice|timeout|xargs)
        ci=$((ci+1))
        while [ "$ci" -lt "$N" ] && is_flag "${TOK[$ci]}"; do ci=$((ci+1)); done
        if [ "$W" = "timeout" ]; then ci=$((ci+1)); fi
        if [ "$W" = "xargs" ]; then XARGS=1; XARGS_SEEN=1; fi
        continue ;;
    esac
    break
  done
  [ "$ci" -lt "$N" ] || continue
  C="${TOK[$ci]}"
  GIT_SUB="${GIT_SUB:-}"
  ARGS=("${TOK[@]:$((ci+1))}")

  # Builtins that change how command names resolve or what code a shell loads.
  case "$C" in
    export|readonly|declare|typeset|local)
      for A in "${ARGS[@]}"; do assign_check "$A"; done ;;
    hash)
      for A in "${ARGS[@]}"; do case "$A" in --*) ;; -*p*) block "hash -p binds a command name to an arbitrary file." "$ROUTE_PATH" ;; esac; done ;;
    enable)
      for A in "${ARGS[@]}"; do case "$A" in --*) ;; -*f*) block "enable -f loads a shell builtin from a shared-object file." "$ROUTE_EXEC" ;; esac; done ;;
    pytest|py.test)
      block "$C discovers and runs repository files as test code, which policy cannot inspect." "ScholarChain tests run through sbt check. $ROUTE_EXEC" ;;
  esac

  # Track cd so relative targets resolve correctly.
  if [ "$C" = "cd" ]; then
    D="${ARGS[0]:-}"
    case "$D" in
      ''|-|'~'*|*'$'*) EFF_CWD="$SC_PROJECT_DIR" ;;
      /*) EFF_CWD="$D" ;;
      *) EFF_CWD="${EFF_CWD%/}/$D" ;;
    esac
    continue
  fi
  # After a cd, relative redirect targets in this segment land under the new directory.
  if [ "$EFF_CWD" != "$CWD" ]; then check_redirs "$SEG"; fi

  # Broad recursive deletes.
  if [ "$C" = "rm" ]; then
    REC=0; NT=0
    for A in "${ARGS[@]}"; do
      case "$A" in
        --recursive) REC=1 ;;
        --*) ;;
        -*r*) REC=1 ;;
        -*) ;;
        *) NT=$((NT+1))
           case "$A" in
             /|/\*|'~'|'~/'|'~/*'|'$home'|'$home/'|'${home}'|.|./|..|../|\*|./\*|.git|.git/|.claude|.claude/)
               block "rm on a broad path ('$A') is denied." "Delete only specific paths you own." ;;
           esac ;;
      esac
    done
    if [ "$REC" = 1 ] && [ "$NT" = 0 ]; then
      block "Recursive rm with targets that cannot be seen (for example via xargs) is denied." "Delete only specific literal paths you own."
    fi
  fi
  if [ "$C" = "find" ]; then
    for A in "${ARGS[@]}"; do case "$A" in -delete|-exec|-execdir|-ok|-okdir)
      [ "$A" = "-delete" ] && block "find -delete is denied." "Delete only specific literal paths you own."
      case " ${ARGS[*]} " in *" rm "*|*" shred "*|*" unlink "*) block "find -exec rm is denied." "Delete only specific literal paths you own." ;; esac ;;
    esac; done
  fi
  if [ "${XARGS:-0}" = 1 ]; then
    case "$C" in rm|rmdir|unlink|shred|mv|truncate) block "xargs $C hides its targets from policy checks." "Operate on literal paths you own." ;; esac
  fi
  XARGS=0

  # In-place editors bypass the ownership fence on the Edit tool.
  case "$C" in
    sed|gsed)
      for A in "${ARGS[@]}"; do case "$A" in -i*|--in-place*|-[a-z]*i) block "sed -i edits files outside the ownership fence." "Use the Edit tool so ownership is checked." ;; esac; done ;;
    perl)
      for A in "${ARGS[@]}"; do case "$A" in -i*|-[a-z]*i*) case "$A" in -e|-n|-p|-l) ;; *) block "perl -i edits files outside the ownership fence." "Use the Edit tool so ownership is checked." ;; esac ;; esac; done ;;
    patch|ed|ex|dd|truncate)
      block "$C modifies files outside the ownership fence." "Use the Write and Edit tools so ownership is checked." ;;
  esac

  # Search-tool options that run a program (ripgrep: a preprocessor per file, or a
  # hostname helper). The program could be any file, so they are refused like an
  # interpreter given a file.
  case "${C##*/}" in
    rg)
      for A in ${ARGS[@]+"${ARGS[@]}"}; do case "$A" in --pre|--pre=*|--hostname-bin|--hostname-bin=*)
        block "rg $A runs a program that policy cannot inspect." "Search without $A. $ROUTE_EXEC" ;;
      esac; done ;;
  esac
  # Phase 5 work order 50: every form of those options (attached values, --pre-glob, and
  # any --pre... spelling other than --pretty), rg decompression (-z, --search-zip runs
  # decompressors found on PATH), and the grep family. In the agent shell grep runs
  # ugrep (limitation 15), whose --filter runs filter programs, --pager and --view run a
  # pager or editor, -Q (--query) opens a TUI that runs the --view command, --config and
  # --- load a configuration file that can set those options, and --save-config writes
  # one. Long options are refused in every spelling that could abbreviate or extend
  # those names. ug loads ./.ugrep by default, ug+ and ugrep+ run filters by default, and
  # ugrep-indexer writes index files, so those commands are refused outright.
  case "${C##*/}" in
    rg)
      for A in ${ARGS[@]+"${ARGS[@]}"}; do case "$A" in
        --pretty) ;;
        --pre*|--hostname-bin*|--search-zip|--search-zip=*)
          block "rg $A runs a program that policy cannot inspect." "Search without $A. $ROUTE_EXEC" ;;
        --*) ;;
        -*z*) block "rg $A includes -z (--search-zip), which runs decompression programs found on PATH." "Search without -z. $ROUTE_EXEC" ;;
      esac; done ;;
    ug|ug+|ugrep+|ugrep-indexer)
      block "${C##*/} loads a .ugrep configuration file (ug), runs filter programs (ug+, ugrep+), or writes index files (ugrep-indexer), which policy cannot inspect." "Search with rg -F -n or grep and literal options. $ROUTE_EXEC" ;;
    grep|egrep|fgrep|ugrep|ggrep|zgrep|bsdgrep)
      for A in ${ARGS[@]+"${ARGS[@]}"}; do
        case "$A" in
          ---*) block "${C##*/} $A loads a ugrep configuration file, which can make it run filter, pager, or view programs." "Search without $A. $ROUTE_EXEC" ;;
          --?*)
            UA="${A#--}"; UA="${UA%%=*}"
            for UO in filter filter-magic-label pager view config save-config query; do
              case "$UO" in "$UA"*) block "${C##*/} $A is (or abbreviates) the ugrep option --$UO, which runs or loads a program or configuration that policy cannot inspect." "Search without $A. $ROUTE_EXEC" ;; esac
              case "$UA" in "$UO"*) block "${C##*/} $A is the ugrep option --$UO, which runs or loads a program or configuration that policy cannot inspect." "Search without $A. $ROUTE_EXEC" ;; esac
            done ;;
        esac
      done
      # -Q (query mode) is upper case, so it is matched in the raw command text.
      if printf '%s\n' "$CMD" | grep -Eq -- '(^|[[:space:];&|(])-[^-[:space:]]*Q'; then
        block "${C##*/} -Q (ugrep query mode) opens a TUI that runs the --view command, which policy cannot inspect." "Search without -Q. $ROUTE_EXEC"
      fi ;;
  esac

  # Write operands of file-mutating commands must be in the caller's territory.
  case "$C" in
    rm|rmdir|unlink|touch|mkdir|mv|tee)
      for A in "${ARGS[@]}"; do is_flag "$A" || check_target "$A" "$C"; done
      [ "$C" = "mv" ] && into_dir_check "$C" ;;
    cp|ln|install|rsync)
      LAST=""; for A in "${ARGS[@]}"; do is_flag "$A" || LAST="$A"; done
      [ -n "$LAST" ] && check_target "$LAST" "$C"
      [ "$C" = "rsync" ] || into_dir_check "$C"
      [ "$C" = "ln" ] && ln_sources_check ;;
    chmod|chown|chgrp)
      K=0; for A in "${ARGS[@]}"; do is_flag "$A" && continue; K=$((K+1)); [ "$K" -gt 1 ] && check_target "$A" "$C"; done ;;
  esac

  # Program-file execution authority. A file may be executed as a program (directly, by a
  # shell, by source or '.', or by an interpreter) only when it is a scripts/ entry in the
  # script-authority table, or a control-plane hook or hook test under .claude/hooks/.
  # Phase evidence (docs/agent-runs/**), other repository files, the temporary directory,
  # and every other location are refused. Standard system binaries may run by absolute path.
  ISSCRIPT=0
  CB="${C##*/}"
  # A command word containing '/' is a direct execution when it uses an explicit path form
  # (/, ./, ../, ~, $), names a scripts/ entry, has a script extension, or names an existing
  # file. Other slash-bearing words (regex fragments split out of quoted text, globs over
  # non-script files) are not executions. A segment that continues a word starting with a
  # command substitution, for example $(dirname x)/run, is not treated as a command word.
  DIRECT=0
  case "$C" in
    '<'*|'>'*|[0-9]'>'*|'&>'*) ;;
    /*/..|/*/../*|/..|/../*)
      block "Command path '$C' contains a '..' segment, so it cannot use the system-binary allowlist." "$ROUTE_EXEC" ;;
    /bin/*|/sbin/*|/usr/bin/*|/usr/sbin/*|/usr/libexec/*|/usr/local/bin/*|/opt/homebrew/bin/*|\
    /library/developer/commandlinetools/usr/bin/*|/applications/xcode.app/contents/developer/usr/bin/*)
      # The allowlist trusts the literal name. A glob, brace, or expansion (/bin/ba[s]h,
      # /bin/z?h, /bin/$x) hides which program runs, so its file argument would go unchecked.
      case "$C" in *[!a-z0-9._+/-]*)
        block "Command path '$C' is not a literal system binary name, so the program it runs cannot be checked." "$ROUTE_EXEC" ;;
      esac ;;
    /*|./*|../*|'~'*|'$'*|scripts/*) DIRECT=1 ;;
    */*.sh|*/*.bash|*/*.zsh|*/*.ksh|*/*.command|*/*.py|*/*.rb|*/*.pl|*/*.js|*/*.mjs|*/*.cjs|*/*.php|*/*.lua|*/*.ps1|*/*.sc) DIRECT=1 ;;
    */*)
      sc_resolve_rel "$C" "$EFF_CWD"
      if [ "$SC_LOC" = "repo" ] && [ -f "$SC_PROJECT_DIR/$SC_REL" ]; then DIRECT=1; fi ;;
  esac
  if [ "$DIRECT" = 1 ] && ! { [ "$CONT" = 1 ] && [ "$ci" = 0 ]; }; then
    exec_check "$C" "$ci"
  fi
  PF=""; PFIDX=-1; INLINE=0; INFO=0; STDINP=0; ITYPE=""
  case "$CB" in
    bash|sh|zsh|dash|ksh|fish) ITYPE=shell ;;
    source|.) ITYPE=source ;;
    python*|pypy*) ITYPE=python ;;
    node|nodejs) ITYPE=node ;;
    ruby|perl|php|lua|osascript|rscript|tclsh|groovy|pwsh|powershell) ITYPE=other ;;
    awk|gawk|mawk|nawk) ITYPE=awk ;;
  esac
  if [ -n "$ITYPE" ]; then
    if [ "${XARGS_SEEN:-0}" = 1 ]; then
      block "xargs $CB hides the program it runs from policy checks." "Run approved scripts by literal path."
    fi
    # Flags that make an interpreter load code from a file before or instead of its program.
    k=$((ci+1))
    while [ "$k" -lt "$N" ]; do
      A="${TOK[$k]}"
      case "$ITYPE:$CB:$A" in
        other:ruby:--*) ;;
        other:ruby:-*r*|other:ruby:-*i*)
          block "ruby $A requires a library, adds a load path, or edits files in place, outside policy checks." "$ROUTE_EXEC" ;;
        other:perl:-mlib*|other:perl:-m-lib*)
          block "perl $A adds a module load path that policy cannot inspect." "$ROUTE_EXEC" ;;
        other:php:-c*|other:php:*auto_prepend_file*|other:php:*auto_append_file*|other:php:*include_path*)
          block "php $A makes php load code from a file policy cannot inspect." "$ROUTE_EXEC" ;;
        node:*:-r|node:*:-r?*|node:*:--require*|node:*:--import*|node:*:--loader*|node:*:--experimental-loader*|node:*:--env-file*)
          block "node $A preloads code or environment from a file policy cannot inspect." "$ROUTE_EXEC" ;;
      esac
      k=$((k+1))
    done
    k=$((ci+1))
    while [ "$k" -lt "$N" ]; do
      A="${TOK[$k]}"
      case "$ITYPE:$A" in
        *:--version|*:--help|*:-version|*:-help|python:-v|node:-v|php:-v|*:-h) INFO=1 ;;
        *:'<'|*:'>'|*:'>>'|*:[0-9]'>'|*:[0-9]'>>'|*:'&>'|*:'&>>') k=$((k+1)) ;;   # redirect operand
        *:'<'*|*:'>'*|*:[0-9]'>'*|*:'&>'*) ;;
        awk:-f) PF="${TOK[$((k+1))]:-}"; PFIDX=$((k+1)); k=$((k+1)) ;;
        awk:*) ;;
        source:*) PF="$A"; PFIDX=$k; break ;;
        shell:-o|shell:+o|shell:--rcfile|shell:--init-file|python:-w|python:-x|node:-r|node:--require|node:--import|node:--loader) k=$((k+1)) ;;
        shell:--*|python:--*|node:--eval|node:--print) [ "$A" = "--eval" ] || [ "$A" = "--print" ] && INLINE=1 ;;
        *:-) STDINP=1 ;;
        shell:-*c*|shell:+*c*) INLINE=1 ;;
        shell:-*n*) INLINE=1 ;;   # bash -n: syntax check only, nothing executes
        shell:-*s*) STDINP=1 ;;
        python:-*c) INLINE=1; break ;;
        python:-m?*) pymod_check "${A#-m}"; INLINE=1; break ;;
        python:-*m) pymod_check "${TOK[$((k+1))]:-}"; INLINE=1; break ;;
        node:-e|node:-p|node:-pe) INLINE=1; break ;;
        other:-*e*|other:-r|other:-c|other:-command) INLINE=1; break ;;
        *:-*|*:+*) ;;
        *) if [ "$INLINE" = 0 ] && [ "$STDINP" = 0 ]; then PF="$A"; PFIDX=$k; fi; break ;;
      esac
      k=$((k+1))
    done
    if [ -n "$PF" ]; then
      exec_check "$PF" "$PFIDX"
    elif [ "$ITYPE" != awk ] && [ "$INLINE" = 0 ] && [ "$INFO" = 0 ]; then
      # No program file: the program comes from a heredoc (visible, allowed), an input
      # redirect (checked like a file), or a pipe or terminal (refused, it is not inspectable).
      HD=0; RIN=""; RINIDX=-1; k=$((ci+1))
      while [ "$k" -lt "$N" ]; do
        case "${TOK[$k]}" in
          '<<'*) HD=1 ;;
          '<') RIN="${TOK[$((k+1))]:-<}"; RINIDX=$((k+1)) ;;
          '<'*) RIN="${TOK[$k]#<}"; RINIDX=$k ;;
        esac
        k=$((k+1))
      done
      if [ "$HD" = 1 ]; then :
      elif [ -n "$RIN" ]; then exec_check "$RIN" "$RINIDX"
      else
        block "$CB would read its program from a pipe, process substitution, or the terminal, which policy cannot inspect." "Run an approved script by literal path, or pass inline code that is visible in the command."
      fi
    fi
  fi
  XARGS_SEEN=0

  # Operator fence: approved scripts plus read-only inspection only.
  if [ "$WRITER" = "deploy-engineer" ] || [ "$WRITER" = "incident-responder" ]; then
    if [ "$ISSCRIPT" = 0 ]; then
      if [ "$C" = "bash" ] || [ "$C" = "sh" ]; then
        case " ${TOK[*]} " in *" -n "*) ;; *) block "'$WRITER' may run only approved scripts and read-only inspection commands." "Allowed: approved scripts from docs/agents.md, git status, log, diff, show, rev-parse, read-only AWS verbs, and file reads." ;; esac
      elif ! operator_allowed "$C" "$ci"; then
        block "'$WRITER' may run only approved scripts and read-only inspection commands ('$C' is not allowed)." "Allowed: approved scripts from docs/agents.md, git status, log, diff, show, rev-parse, read-only AWS verbs, and file reads."
      fi
    fi
  fi
done <<EOF
$SEGS
EOF

# --- Terraform state reach (Phase 15 work order 01, incident I-12) ----------------------
# Uses the words of the raw-text scan above, so quoted pattern text is never read as a path
# or a separator, and wrappers, -c strings, substitutions, and here-documents read by a
# shell are covered. Each word carries a first character: G (unquoted glob or brace) or '-'.
st_block() { block "$1 would reach Terraform state ('$2')." "$SC_STATE_ROUTE"; }
st_path() {
  # st_path <word> <cwd> : sets SP, or fails when the word is not a literal path.
  case "$1" in
    '~') SP="$HOME" ;;
    '~/'*) SP="$HOME/${1#??}" ;;
    '$HOME'|'$HOME'/*) SP="$HOME${1#?????}" ;;
    '$TMPDIR'|'$TMPDIR'/*) SP="${TMPDIR:-/tmp}${1#???????}" ;;
    '~'*|*'$'*|*"$SEP"*) return 1 ;;
    /*) SP="$1" ;;
    *) SP="${2%/}/$1" ;;
  esac
}
ST_CUT='[*?[{(^<#]*'
st_prefix() {
  # st_prefix <glob word> : sets ST_PRE to its literal directory.
  ST_PRE="${1%%$ST_CUT}"
  case "$ST_PRE" in */*) ST_PRE="${ST_PRE%/*}/" ;; *) ST_PRE="." ;; esac
}
st_dir() {
  # st_dir <cmd> <word> <cwd> <strict> : refuse when recursion from the operand reaches state.
  local w="${2#?}"
  case "$2" in G*) st_prefix "$w"; w="$ST_PRE" ;; esac
  if ! st_path "$w" "$3"; then
    [ "$4" = 1 ] && st_block "Recursive search or listing by '$1' of a path that policy cannot resolve" "${2#?}"
    return 0
  fi
  if [ -d "$SP" ] && sc_state_reaches "$SP"; then st_block "Recursive search or listing by '$1'" "${2#?}"; fi
  return 0
}
st_fileglob() {
  # st_fileglob <cmd> <word> <cwd> : refuse a glob operand that could expand to a state file.
  case "$2" in G*) ;; *) return 0 ;; esac
  sc_state_glob_safe "${2#?}" && return 0
  st_prefix "${2#?}"
  st_path "$ST_PRE" "$3" || return 0
  if [ -d "$SP" ] && sc_state_reaches "$SP"; then st_block "Reading by '$1' with a glob that could match state" "${2#?}"; fi
  return 0
}
st_filter() {
  # st_filter <i|x> <glob> : record an inclusive or exclusive filter (dynamic scope).
  if [ "$1" = i ]; then
    if sc_state_glob_safe "$2"; then INC=1; else BAD=1; fi
  else
    case "$2" in
      '*.tfstate*'|'*tfstate*') EXC=1 ;;
      '**/*.tfstate*'|'**/*tfstate*') [ "$TOOLC" = rg ] && EXC=1 ;;
    esac
  fi
  return 0
}
st_opt() {
  # st_opt <option> <value> : one rg or grep-family option (dynamic scope).
  case "$1" in
    -e|--regexp) PAT=1 ;;
    -f|--file) PAT=1; NOSTD=1 ;;
    -g|--glob|--iglob) case "$2" in '!'*) st_filter x "${2#?}" ;; *) st_filter i "$2" ;; esac ;;
    -V|--version|--help) INFO=1 ;;
  esac
  if [ "$TOOLC" = rg ]; then
    case "$1" in
      --files) PAT=1; NOSTD=1 ;;
      -t|--type) if sc_state_type_safe "$2"; then TY=1; else TYBAD=1; fi ;;
      --type-add|--type-clear) TYBAD=1 ;;
      -h|--type-list) INFO=1 ;;
    esac
  else
    case "$1" in
      --include) st_filter i "$2" ;;
      --exclude) st_filter x "$2" ;;
      -r|-R|--rec*|--dereference-r*|--depth) REC=1 ;;
      -d|--dir*) case "$2" in *recurse*) REC=1 ;; esac ;;
      --reg*) PAT=1 ;;
    esac
  fi
  return 0
}
st_search() {
  # st_search <rg|grep|...> <piped> <cwd> <words...>
  local TOOLC="$1" piped="$2" cwd="$3" REC=0 PAT=0 NOSTD=0 INFO=0 INC=0 EXC=0 BAD=0 TY=0 TYBAD=0
  local shortv longv a w k ch skip="" dd=0 safe=0 ops
  shift 3; ops=()
  if [ "$TOOLC" = rg ]; then
    REC=1; shortv="ABCEMTdefgjmrt"
    longv=" --after-context --before-context --context --encoding --max-count --max-columns --max-depth --maxdepth --file --regexp --glob --iglob --type --type-not --type-add --type-clear --threads --replace --sort --sortr --color --colors --context-separator --dfa-size-limit --regex-size-limit --engine --field-context-separator --field-match-separator --ignore-file --max-filesize --path-separator --generate --hyperlink-format "
  else
    shortv="ABCDdefmgtOMJKN"
    longv=" --after-context --before-context --context --max-count --file --regexp --include --exclude --exclude-dir --include-dir --exclude-from --include-from --label --binary-files --directories --devices --glob --iglob --file-type --file-extension "
  fi
  for a in "$@"; do
    w="${a#?}"
    if [ -n "$skip" ]; then st_opt "$skip" "$w"; skip=""; continue; fi
    if [ "$dd" = 1 ]; then ops+=("$a"); continue; fi
    case "$w" in
      --) dd=1 ;;
      --*=*) st_opt "${w%%=*}" "${w#*=}" ;;
      --*) case "$longv" in *" $w "*) skip="$w" ;; *) st_opt "$w" "" ;; esac ;;
      -?*)
        k="${w#-}"
        while [ -n "$k" ]; do
          ch="${k:0:1}"; k="${k:1}"
          case "$shortv" in
            *"$ch"*) if [ -n "$k" ]; then st_opt "-$ch" "${k#=}"; else skip="-$ch"; fi; break ;;
            *) st_opt "-$ch" "" ;;
          esac
        done ;;
      *) ops+=("$a") ;;
    esac
  done
  [ "$INFO" = 1 ] && return 0
  if [ "$PAT" = 0 ] && [ "${#ops[@]}" -gt 0 ]; then
    if [ "${#ops[@]}" -gt 1 ]; then ops=("${ops[@]:1}"); else ops=(); fi
  fi
  if [ "${#ops[@]}" -eq 0 ]; then
    # No path: rg reads a piped stdin; grep without -r reads stdin; otherwise the directory.
    if [ "$TOOLC" = rg ] || [ "$TOOLC" = ugrep ]; then
      if [ "$piped" = 1 ] && [ "$NOSTD" = 0 ] && { [ "$TOOLC" = rg ] || [ "$REC" = 0 ]; }; then return 0; fi
      REC=1
    fi
    [ "$REC" = 1 ] || return 0
    ops=("-.")
  fi
  if [ "$BAD" = 0 ]; then
    if [ "$INC" = 1 ] || [ "$EXC" = 1 ] || { [ "$TY" = 1 ] && [ "$TYBAD" = 0 ]; }; then safe=1; fi
  fi
  for a in "${ops[@]}"; do
    case "$a" in
      G*) st_fileglob "$TOOLC" "$a" "$cwd" ;;
      *) [ "$safe" = 1 ] || st_dir "$TOOLC" "$a" "$cwd" "$REC" ;;
    esac
  done
  return 0
}
st_find() {
  # st_find <cwd> <words...> : every -o alternative needs a name filter that cannot match
  # state, or an explicit state exclusion, before its first action.
  local cwd="$1" a w v bad=0 ok=0 prune=0 act=0 neg=0 shallow=0 ex=0 TOOLC=find INC EXC BAD paths sub
  shift; paths=()
  while [ "$#" -gt 0 ]; do
    case "$1" in
      ?-H|?-L|?-P|?-E|?-X|?-d|?-s|?-x|?-O*) shift ;;
      ?-D) shift; [ "$#" -gt 0 ] && shift ;;
      ?-f) shift; [ "$#" -gt 0 ] && { paths+=("$1"); shift; } ;;
      ?-*|?'('|?'!') break ;;
      *) paths+=("$1"); shift ;;
    esac
  done
  [ "${#paths[@]}" -gt 0 ] || paths=("-.")
  while [ "$#" -gt 0 ]; do
    w="${1#?}"; shift
    case "$w" in
      ',') bad=1 ;;
      -o|-or)
        if [ "$ok" = 0 ] && ! { [ "$prune" = 1 ] && [ "$act" = 0 ]; }; then bad=1; fi
        ok=0; prune=0; act=0 ;;
      '!'|-not)
        [ "$neg" = 1 ] && bad=1
        neg=1; continue ;;
      '(') [ "$neg" = 1 ] && bad=1 ;;
      -name|-iname|-path|-ipath|-wholename|-iwholename)
        v="${1-}"; v="${v#?}"; [ "$#" -gt 0 ] && shift
        if [ "$act" = 0 ]; then
          INC=0; EXC=0; BAD=0
          if [ "$neg" = 1 ]; then st_filter x "$v"; else
            st_filter i "$v"
            case "$w:$v" in
              *[*?\[\\]*|*[tT][fF][sS][tT][aA][tT][eE]*) ;;
              -name:?*|-iname:?*) INC=1 ;;
            esac
          fi
          if [ "$INC" = 1 ] || [ "$EXC" = 1 ]; then ok=1; fi
        fi ;;
      -maxdepth) v="${1-}"; [ "$#" -gt 0 ] && shift; case "${v#?}" in 0|1) shallow=1 ;; esac ;;
      -exec|-execdir|-ok|-okdir)
        act=1; ex=1; sub=()
        while [ "$#" -gt 0 ]; do
          case "${1#?}" in ';'|+) shift; break ;; esac
          sub+=("$1"); shift
        done
        [ "${#sub[@]}" -gt 0 ] && st_cmd 0 "$cwd" "${sub[@]}" ;;
      -print*|-ls|-fprint*|-fls) act=1 ;;
      -prune) prune=1 ;;
    esac
    neg=0
  done
  if [ "$ok" = 0 ] && ! { [ "$prune" = 1 ] && [ "$act" = 0 ]; }; then bad=1; fi
  [ "$bad" = 0 ] && return 0
  [ "$shallow" = 1 ] && [ "$ex" = 0 ] && return 0   # one level of names, like ls <dir>
  for a in "${paths[@]}"; do st_dir find "$a" "$cwd" 1; done
  return 0
}
st_cmd() {
  # st_cmd <piped> <cwd> <words...> : judge one simple command.
  local piped="$1" cwd="$2" c="${3#?}" a w rec=0 n=0
  shift 3
  c="${c##*/}"
  case "$c" in *[A-Z]*) c="$(sc_lower "$c")" ;; esac
  case "$c" in
    rg|grep|egrep|fgrep|ugrep|ggrep|zgrep|zegrep|zfgrep|bsdgrep) st_search "$c" "$piped" "$cwd" "$@" ;;
    find|gfind|bfs) st_find "$cwd" "$@" ;;
    ls|gls|tree|ag|ack|fd)
      case "$c" in ls|gls) ;; *) rec=1 ;; esac
      for a in "$@"; do case "${a#?}" in --rec*) rec=1 ;; --*) ;; -*R*) rec=1 ;; esac; done
      [ "$rec" = 1 ] || return 0
      for a in "$@"; do
        case "${a#?}" in -*) continue ;; esac
        case "$c" in ag|ack|fd) n=$((n+1)); [ "$n" -gt 1 ] || continue ;; *) n=2 ;; esac
        st_dir "$c" "$a" "$cwd" 1
      done
      [ "$n" -gt 1 ] || st_dir "$c" "-." "$cwd" 1 ;;
    cat|less|more|head|tail|awk|gawk|mawk|nawk|sed|gsed|cut|base64|xxd|od|hexdump|strings|nl|tac|sort|uniq|diff|cmp|jq|yq|bat|zcat)
      for a in "$@"; do
        case "${a#?}" in -*) continue ;; esac
        st_fileglob "$c" "$a" "$cwd"
      done ;;
  esac
  return 0
}
US="$(printf '\037')"
ST_CWD=(); ST_CWD[0]="$CWD"
while IFS= read -r ZL; do
  [ -n "$ZL" ] || continue
  OLDIFS="$IFS"; IFS="$US"; TOK=($ZL); IFS="$OLDIFS"
  D="${TOK[1]}"
  if [ "${TOK[0]}" = ENTER ]; then ST_CWD[$D]="${ST_CWD[$((D-1))]:-$CWD}"; continue; fi
  case "${TOK[3]}" in
    -cd|-pushd|-popd)
      A="${TOK[4]:--~}"; A="${A#?}"
      case "$A" in -*) SP="$SC_PROJECT_DIR" ;; *) st_path "$A" "${ST_CWD[$D]}" || SP="$SC_PROJECT_DIR" ;; esac
      [ "${TOK[3]}" = -popd ] && SP="$SC_PROJECT_DIR"
      [ -d "$SP" ] && ST_CWD[$D]="$SP" ;;
    *) st_cmd "${TOK[2]}" "${ST_CWD[$D]}" "${TOK[@]:3}" ;;
  esac
done <<EOF
$ST_LINES
EOF

exit 0
