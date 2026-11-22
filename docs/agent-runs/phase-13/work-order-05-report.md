# Work order 05 report (infra-engineer, package.sh run), as returned (condensed)

STATUS: COMPLETE. Command: `cd /Users/zaidhaidry/ScholarChain && scripts/package.sh --env dev`, run once in the background. Exit 0.

STEP lines: args, tools, git, manifest-dir, jobs, image, manifest. All OK.
- Versions: java 17.0.21+9, sbt 1.13.1, docker 29.4.0.
- `WARN dirty tree: the image is tagged 7fcb210ff858564520c7d88bad7c9bb0a4a37c50-dirty and the manifest is not releasable (deploy.sh refuses it)`. The EVIDENCE block listed 19 modified and 9 untracked paths outside `docs/agent-runs/`.

Build outputs:
- hadoop assembly jar: 13703030 bytes, sha256 136e637190682262117afa6b90daae6eaab45c87d94f10337c4a067e580e6c92
- spark assembly jar: 5977154 bytes, sha256 91919f73c8ccf793609f51850ff366497f0c3797cfa7dc551f3c8e17292ba30f
- services assembly jar: 39395811 bytes, sha256 fef52d12225c6bdac4a2499b7a20a8a4dfddca8d13b8de9238db1427f7aea26e
- image `scholarchain-dev-services:7fcb210ff858564520c7d88bad7c9bb0a4a37c50-dirty`, id sha256:2b4aaeea854b4c4716d3ca64838cc3feeb00e1b91e366c48d385e4f4449e59a5, linux/arm64, local only (not pushed)

Manifest:
- Written to `target/package/7fcb210ff858-dirty/package-manifest.json`, sha256 3fc65db75abd5a71b26e65b2ea6da6884747291f67b7e7a50ecc854454109c94, `"releasable": false`.
- Archived by the orchestrator as `docs/agent-runs/phase-13/package-manifest.json`. Same sha256, verified with `shasum -a 256`.

Risks reported:
- The image id is the manifest-list digest reported by Docker Desktop's containerd image store; the config digest is sha256:399c8c24…. This matters if IDs are compared across machines with different image stores.
- The manifest is under the ignored `target/`, so it must be archived. The orchestrator did that.
