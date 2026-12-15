# Powers Terminal step details

Based on the Nova under-logo steps handoff by Airon D Thompson (Harlem), 2026-12-15.

## What appears

The Powers banner shows a short live headline. It uses Nova's shared step registry and holds a line for 3 seconds, with an immediate specific step replacing the initial Thinking phase. The last headline stays through gaps and clears when the turn finishes.

The conversation shows your messages, agent replies, and short public updates explaining what Powers is doing and why. The banner bubble retains its existing timing and appearance. Raw tool output, commands, code excerpts, timestamps and diagnostic lines are excluded from the Powers conversation. Separate shell tabs retain terminal output.

Public updates are generated from the action kind and safe file name. They describe the immediate purpose of an action and do not expose private model reasoning. A running Mac process must load the updated source to emit structured replies and progress. Older plain-text output cannot reconstruct missing multiline replies.

## Source and behavior

- `nova-terminal-step.mjs` builds the kind, target and detail record from real action arguments. The result record can carry status, source excerpts, links or diffs for the mirror, which the conversation does not display.
- `nova-powers.mjs` and `cli/nova-sister-worker.mjs` emit the records through the existing terminal mirror.
- `NovaMainActivity.kt` renders public progress and structured replies in the Powers conversation. `NovaTerminalBubble.kt` owns timing and gap behavior. `NovaStepsView.kt` supplies the shared headline wording.
- The viewer does not read arbitrary files on its own. It uses results from the tools that actually ran. Source and diffs are limited to 4,000 characters each, with credential-pattern filtering and protected paths excluded. URL credentials, queries and fragments are omitted. Filtering is best effort and cannot identify every possible secret.
- Framework names are shown only when recognized imports provide evidence. Other files show their file type. No complete repository is transferred. Historical plain-text steps do not gain details retroactively.

## Verification

Run `node --test tests/terminal-step.test.mjs` from the Powers CLI directory. Run `bash tests/terminal-bubble/run.sh` from the Android project repository. The tests cover record content, protected paths, preview status and bubble timing.

The running Powers CLI and intake worker must load the new source before new records appear. Conversation rendering requires an on-device check after installing the matching APK.
