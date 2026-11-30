# Work order 19: infra-engineer, make scripts/release-manifest.sh portable to macOS BSD tools

Owner: infra-engineer (author of scripts/release-manifest.sh). You may edit only scripts/release-manifest.sh.

## Failure (human-run C2 attempt 1, at commit f457492; human statement, repair-log.md row C2-1)
- The dry run passed (exit 0).
- The real run printed `STEP tree OK clean=true`, then:
  - `sed: --: No such file or directory`
  - `STEP check-log FAIL unexpected error (exit 1, line 255)`
  - exit 1. Nothing was written.
- The human read line 255 as `sed $'s/\x1b\\[[0-9;]*[A-Za-z]//g' -- "$CHECK_LOG_ABS"`.
- On macOS, BSD sed takes `--` after the script expression as a file operand.
- The human's suggestion: `sed -e '<expr>' "$CHECK_LOG_ABS"`, with no `--`.

## Task
1. **Fix line 255** so that it works with both BSD sed (macOS, this machine) and GNU sed.
   - It must still remove the ANSI escape sequences. The C1 log has them on the munit lines (work-order-14-report.md, item 5), so stripping them matters for the totals.
   - Make sure the escape byte really reaches sed. BSD sed does not interpret `\x1b` itself, so the `$'...'` quoting must produce the real ESC byte. Check that it does.
2. **Audit the whole script for every other non-portable form,** and fix each one you find. Examples:
   - `--` passed to sed, grep or awk after a pattern;
   - `sed -i`, `sed -E` and `sed -r` differences, and `\+`, `\?` and `\|` in basic regex;
   - `grep -P`, and `grep -o` or `grep -E` features;
   - `date -d`, `stat -c`, `readlink -f`, `sha256sum` against `shasum -a 256`, `xargs -r`, `mktemp` forms, `head -c`, `wc` padding, `sort -V`, `base64 -w`;
   - bash 4-only features under macOS bash 3.2, for example `mapfile`, `${x,,}` and associative arrays. Check which bash the shebang `/usr/bin/env bash` resolves to here, using `command -v bash` and `bash --version`.
3. **Self-test on this Mac's BSD tools, without running the script.**
   - The script is human-only: it is not in the script-authority table and it refuses under CLAUDECODE. Do not run it in any form, including `--help` and `--dry-run`.
   - Do not reproduce the script's end-to-end logic, and do not produce manifest content inline.
   - What you may do:
     - run `bash -n` and `shellcheck -x` on the script;
     - for each command form you changed, run that single command, exactly as it now appears, on a small fixture file that you create with Write under the system temporary directory (your session scratch under /private/tmp or $TMPDIR).
   - The fixtures:
     - a fixture with an ANSI-coloured munit line and an sbt `[info] Passed: Total 256, Failed 0, Errors 0, Passed 255, Skipped 1` line;
     - a fixture with a `[success]` line.
   - Show that each changed command gives the expected output with /usr/bin/sed and /usr/bin/grep, the BSD tools. Say which tool paths you used: in the agent shell, `rg`, `grep` and `find` may be shell functions, so call /usr/bin/sed, /usr/bin/grep and /usr/bin/awk by absolute path in the tests.
   - Do not read c1-clean-check.txt into a test pipeline. Read it with Read only, if you need its line shapes.
4. **If the fix changes behaviour** beyond portability, stop and report it.

## Rules
- Use Read to read the script. Shell search patterns must not contain backticks, `$`, `(`, `)`, `<`, `>`, `|` or `\`.
- No loops with `$var` command words, no sbt, docker, AWS or terraform, no git.
- After any refusal, stop that line of work and report it verbatim. Do not retry it in another form, and do not find another route to the same test.
- Do not touch infra/terraform.

## Report
- STATUS.
- The diff of every change, with line numbers.
- The audit table: each non-portable form found, its line, and fixed or not.
- The bash -n and shellcheck results.
- Each fixture test: the command, the tool path and the output.
- The residual risk: what cannot be proven without the human's run.
- COMMANDS RUN and REFUSALS.
