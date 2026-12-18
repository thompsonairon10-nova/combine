# Main chat group routing

Group mode keeps the conversation in Nova's main chat. Only participants named
with an `@mention` receive a message; a message may mention multiple
participants, and each distinct mention is dispatched once.

| Mention | Route | Reply label |
| --- | --- | --- |
| `@OpenCode` | Existing paired OpenCode session and its live event stream | OpenCode |
| `@Powers` | Existing NovaLink PC job route | Powers |
| `@Antigravity` | Nova-Powers MCP tool `nova_powers_antigravity` | Antigravity |
| `@Hermes` | Nova-Powers MCP tool `nova_powers_hermes` | Hermes |
| `@Codex` | Nova-Powers MCP tool `nova_powers_capabilities` with `run_assistant` for `codex` | Codex |

Replies are added to the active main chat with the participant's name and
stable color. The three external CLI agents use the configured **Nova-Powers
PC** MCP server; missing installations, sign-in, and runtime failures are
reported as failures rather than successful replies.

Example:

```text
@Hermes @Codex review the routing change
```

Attachments are not dispatched in group mode. Send a text task or switch back
to regular Nova chat to use an attachment.

The implementation is in
`apps/phone-android/src/com/nova/agent/NovaChat.kt` and
`apps/phone-android/src/com/nova/agent/NovaGroupChat.kt`; main-chat labels and
the Group toggle are in `apps/phone-android/src/com/nova/agent/NovaMainActivity.kt`.
