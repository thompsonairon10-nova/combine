# RETIRED: top-level `apps/powers-pc/*.mjs` duplicates (2026-12-23)

The eight top-level modules that used to sit beside `cli/` have been
**retired and removed**. The canonical Nova-Powers CLI in this repo is
`apps/powers-pc/cli/nova-powers.mjs` (synced from the standalone
Nova-Powers-CLI repo by `tools/repo-sync.mjs`, powers group:
`.` → `apps/powers-pc/cli`). Never re-create top-level copies.

## Evidence this was safe (verified before removal)

- `nova-powers.mjs` (top) could not run at all: 43 of its 46 relative
  imports (`./nova-sandbox.mjs`, `./nova-tools.mjs`, …) do not exist at
  top level; `node nova-powers.mjs --help` failed immediately with
  `ERR_MODULE_NOT_FOUND`.
- `nova-powers-mcp.mjs` (top) likewise imported two missing modules
  and had diverged from the canonical `cli/` copy.
- No process was running any top-level file, and no launcher, server,
  terminal-sync, tool, or package reference pointed at the top-level
  paths (only Graphify's generated manifest mentioned them).
- Four modules that existed only at top level (`nova-agents-loader`,
  `nova-media-search`, `nova-sandbox-runner`, `nova-shared-state`)
  were first synchronized into `cli/` (SHA-256 verified identical to
  the standalone repo) so no capability was lost.
- `nova-action-parse.mjs` and `nova-terminal-render.mjs` (top) were
  byte-identical to their `cli/` copies.

## Restore (if ever needed)

The retired files remain in git history (introduced in `5822f20`,
last touched by `ef6069b`):

```sh
git show 5822f20:apps/powers-pc/nova-powers.mjs
```

Runtime version awareness (`cli/nova-runtime-version.mjs`) reports
this directory as `combine-top-level (retirement audit)` in duplicate
audits; after this retirement it correctly finds no modules there.
