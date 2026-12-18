# Powers Skills & Memory Shelf

Powers keeps its runtime memory private and local in `~/.nova-cli`. It does not
sync chat transcripts, credentials, or raw session data into source control.
Reusable Markdown skills are the shareable layer: the CLI can use them offline,
and Combine keeps its own local copy for the integrated app.

## Commands

Run from the Powers terminal:

- `/skill-shelf list` — compare the two local skill folders.
- `/skill-shelf show <name>` — inspect a skill.
- `/skill-shelf history [name]` — view local sync/publish history.
- `/skill-shelf init` — record a baseline; differences are marked for review.
- `/skill-shelf sync` — copy one-sided edits only when the recorded baseline
  shows the other side unchanged. Divergent edits remain untouched.
- `/skill-shelf publish <name>` — copy the CLI skill to Combine.
- `/skill-shelf pull <name>` — copy the Combine skill to the CLI.
- Add `--force` to publish/pull only after reviewing and choosing the source.

The shelf stores its baseline/history in `~/.nova-cli/skill-shelf-state.json`.
It never commits or pushes. Use the normal repo review and publishing steps
after inspecting both worktrees.

Combine and Powers may keep different app wiring and behavior. Only skill
Markdown is synchronized by this shelf; each app's code, provider settings,
pairing state, and private runtime memory remain independent.
