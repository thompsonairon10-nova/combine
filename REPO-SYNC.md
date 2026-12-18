# Nova and Powers repository sync

## Roles

- `~/nova` is the standalone Nova Android source.
- `~/Nova-Powers-CLI` is the standalone Powers CLI source used by the Mac session.
- `~/combine` is the integration repository. Its `apps/phone-android` and
  `apps/powers-pc` trees include integration-specific wiring and may intentionally
  differ from the standalone repositories.

The sync tool copies only mapped source files. Generated catalogs, vault data,
logs, build output, signing material, and other runtime state are outside the
sync scope. Changes are copied into local working trees; the tool does not
create commits or push them.

Reusable Powers skills use a separate offline-first shelf so Markdown files
can sync without broadening the source-code map. From either Powers terminal,
use `/skill-shelf list`, `/skill-shelf init`, and `/skill-shelf sync`; new
session-harvested skills publish to Combine when the matching skill can be
copied safely. Skill use pulls safe one-sided edits automatically after the
baseline is initialized. The shelf also checks skill quality, stores local
revision snapshots for restore, and supports an explicit shareable-fact
handoff. See `apps/powers-pc/cli/SKILL-SHELF.md` for conflict handling.

## First use

From the Combine checkout, record the current state of the two source copies:

```sh
node tools/repo-sync.mjs --init
```

This is a read-only source operation: it copies no files. Equal files become
eligible for two-way sync. Files that already differ are marked for manual
review and left untouched. State is stored privately at
`~/.nova-cli/repo-sync-state.json`, outside Git.

## Sync changes

```sh
node tools/repo-sync.mjs --sync
```

When one side changed since the last sync, its version copies to the unchanged
side. If both sides changed differently, the tool reports a conflict and leaves
both files alone. Review those diffs, choose the intended version, then resolve
the file explicitly. For example:

```sh
node tools/repo-sync.mjs --resolve nova:project/src/com/nova/agent/NovaMainActivity.kt --from nova
node tools/repo-sync.mjs --resolve powers:nova-powers.mjs --from powers
```

`--from nova` or `--from powers` selects the standalone copy; `--from combine`
selects the integration copy. Resolution copies that version to its counterpart
and enables future sync for that file. New one-sided files in mapped source
areas are reported for explicit resolution too.

## GitHub

All three repositories use SSH remotes. After reviewing the resulting diffs,
commit and push each repository separately. No browser login or token is needed
while the configured SSH key remains authorized. The sync tool does not commit
or push, so it cannot publish unrelated dirty files by accident.

## Mapped areas

- Nova Kotlin agent source and the terminal history contract/echo fixtures.
- Powers top-level CLI modules, `cli/` helper modules, CLI tests, and
  `terminal-sync` source.

Generated documentation, catalogs, assets, build artifacts, credentials, and
repo-specific documentation remain owned by their respective repositories.
