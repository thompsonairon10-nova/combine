# Generic wording audit

Checked 2026-12-15 in the Nova and Powers source repositories.

## Findings

- Nova has 131 project skill documents under `project/assets/skills`. 106 contain the same introductory statement about the phone tool inventory. 102 share the exact normalized long paragraph. This boilerplate repeats capability claims and can drift when tools change. Example `project/assets/skills/creative/claude-design/SKILL.md:17`.
- Powers has 243 Markdown files under `skills` including the index. It does not use that Nova introduction. Six documents repeat an ElevenLabs setup paragraph, and five repeat financial-data guidance. The latter belongs to a related financial skill family. Review the setup guidance before treating it as a universal prerequisite.
- Nova's `NovaAutoRun.doingFor` falls back to “Working on your phone” for unknown actions (`project/src/com/nova/agent/NovaAutoRun.kt:2653`). `NovaSteps.doingWordFor` falls back to “Working on it” (`NovaSteps.kt:197`). The compact renderer can still show “Working” when the record lacks a usable kind, deed and target (`NovaStepsView.kt:2662`). Read, list and fetch can also fall back when targets are missing.
- Powers' `nova-terminal-step.mjs` maps known tools to kinds and records targets where provided. Unknown tools become `tool`, which can still produce a generic headline. Add each new tool to the mapping and stamp a real target when available.
- Powers' system prompt contains blanket obedience and capability claims at `nova-powers.mjs:1144` and `:1146`, with a retry instruction at `:2975`. These statements do not establish that a tool can perform the requested action. Review them against the actual tool and approval boundaries.
- Placeholder mentions in design and finance skills often prohibit placeholders or demonstrate an incorrect example. The keyword matches alone do not establish that the skill is generic. No complete skill bodies were identical within the scanned collections.

## Scope and next review

The scan covered tracked skill documents and relevant source references. It was a text audit, not a runtime execution of every skill. The shared header and prompt instructions were identified for review and left unchanged. Verify tool availability against the live registry before changing the shared header across the library. Keep specialized instructions and attribution intact.
