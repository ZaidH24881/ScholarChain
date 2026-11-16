# Phase 4 work order 21: test-engineer (escape invisible characters; version literals)

Owner: test-engineer. Territory: `tests/**`. Follow `work-order-17-route.md` for every tool call.

## Rulings (rulings-10 item 5)
1. Replace the literal invisible bidi characters in `tests/adversarial/src/test/scala/scholarchain/tests/adversarial/UnicodeAdversarialSuite.scala:140, 141, 145` with Scala escapes (`‪`, `⁦`, and so on). Do not change what the tests assert. Scan every file under `tests/**` for any other literal Unicode format character (category Cf) and escape it too.
2. Confirm there are no `rbk-v1`, `wbk-v1`, `rft-v1`, `wft-v1` literals left anywhere under `tests/**` (work order 16 fixed tests/adversarial); fix any you find with the constants.

## Verification
Narrow sbt tasks only, one suite per command: `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.UnicodeAdversarialSuite"`, then `sbt -batch adversarialTests/Test/scalafmtCheck`. You may read JUnit XML reports with the Read tool.

## Report
Your report contract, plus each line changed and the escapes used.
