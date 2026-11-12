# Phase 02 — Work order 03 — test-engineer: placeholders and first tests

Ruling: `docs/agent-runs/phase-02/rulings-01.md`, items 2 and 3. Build context: `docs/agent-runs/phase-02/work-order-01-report.md` (MUnit 1.3.6; `check` passes `--exclude-tags=AwsLive` to MUnit in every project; sbt projects `contractTests`, `integrationTests`, `endToEndTests`, `adversarialTests` map to `tests/contracts`, `tests/integration`, `tests/end-to-end`, `tests/adversarial`).

## Create

1. Placeholders: `tests/integration/src/test/scala/.gitkeep`, `tests/end-to-end/src/test/scala/.gitkeep`, `tests/adversarial/src/test/scala/.gitkeep`. (`tests/contracts` gets real test files below, so no placeholder there.)
2. Under `tests/contracts/src/test/scala/` (choose a sensible package, e.g. `scholarchain.tests.contracts`):
   - One passing contract test that needs no AWS and asserts something real and specific about the build contract (not merely non-null). Since `core` has no code yet, a suitable target is the JSON library contract: a uPickle round trip of a small value with an exact expected JSON string. No production code.
   - One test tagged with an MUnit tag named exactly `AwsLive` that **fails unconditionally if it runs** (e.g. `fail("AwsLive test ran; check must exclude AwsLive")`), so a passing `sbt check` proves the exclusion works. Define the `AwsLive` tag in test scope under `tests/**` only.

## Verify and report

- `sbt -batch check` passes; show the real tail and the MUnit lines proving the contract test ran (count of tests run, passed).
- Prove the AwsLive test exists and is wired: run `sbt -batch "contractTests/testOnly -- --include-tags=AwsLive"` (or the equivalent that bypasses the exclusion) and show that it fails with your message. Report that failure as expected evidence, not as a defect. Then run `sbt -batch check` again so the marker is fresh after your last change.
- No edits outside `tests/**`. Report with your normal report contract and exact pass/fail/skip counts.
