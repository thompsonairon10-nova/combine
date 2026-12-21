# Nova chat message rendering

This note documents the Nova phone conversation renderer in Combine and its standalone source counterpart. The source copies can diverge; update and review each repository independently.

## Message content and links

Both user and Nova message bodies use the same link policy. Web URLs and recognized bare domains open with `ACTION_VIEW`; phone numbers open the dialer without placing a call; email addresses open a mail client. Street addresses matching the conservative street-number-and-suffix pattern and clearly labeled business names open a Google Maps search. Business labels include `Business:`, `Company:`, `Restaurant:`, `Store:`, `Shop:`, `Hotel:`, `Clinic:`, and `Provider:`. Unlabeled ordinary names are not guessed to be businesses.

Assistant Markdown links and recognized links in streamed text use the same dispatcher as settled messages. Links use the chat link color without an underline. If no app can open a link, the app shows a short toast.

## Commands and source code

Terminal commands are never executed by tapping a chat message. Raw source code, inline code, code blocks, diffs, terminal output, stack traces, raw JSON/CSV/XML, and raw HTML source never render in chat bubbles or streaming text, even when requested; summaries and files are used instead. Thought tags (`<action_thought>` / `<private_thought>`) and action thoughts are hidden at storage, streaming, and render seams. Retired inline choice markup in older stored messages is stripped at display time.

## HTML preview and APK delivery

A reply containing an HTML page carries a plain "Open preview" action under the message. Tapping it opens the full-screen `NovaHtmlPreview` (the same sandboxed WebView, engine state bridge and failure line). The settle-time delivery hook does not save that HTML into Downloads or post a second preview note. A real APK build still publishes its APK; its plain note names the "install it" command that opens the installer. Explicit artifact-delivery flows remain separate from previewing.

## Main-chat group replies

In Group mode, messages remain in the main conversation and only explicitly `@mentioned` participants receive them. Multiple mentions dispatch once to each named participant. Replies show the participant name and stable color; see [main chat group routing](GROUP-CHAT-ROUTING.md) for the route details.

## Thoughts and plain-chat interaction

The in-chat thinking box is not rendered. The chat model receives `stepsVersion = 0L`, so live step narration does not appear in the conversation. Stored step records are not removed by this presentation setting.

The action-card system is removed: there are no option/decision cards, action sheets, pull-up overlays, card renderers, option chips, job/calendar/book/connector/live-display cards, or install cards. Choices are offered in plain chat words and the owner answers in the chat. Approval asks are posted as a plain chat message and answered by typing Yes, Always, No or Never; STOP withdraws a waiting request with the stopped-at-the-gate verdict. Connector setup lives on each connector's settings page as ordinary rows. The secure-entry surface (masked field, vault save/dismiss) remains as `NovaSecureEntry`. The book flow takes typed chat answers, the calendar posts a plain numbered agenda, research results post a plain "Found" note, and the live-display controls live on the Live view page.

## Source locations

- `project/src/com/nova/agent/NovaMainActivity.kt`: message spans, safe link dispatch, preview action and the message renderer.
- `project/src/com/nova/agent/NovaLinkify.kt`: pure link and terminal-command recognition.
- `project/src/com/nova/agent/NovaGate.kt`: approval gate and plain-chat request/answer text.
- `project/src/com/nova/agent/NovaPendingRequests.kt`: waiting-request registry behind the review icon and notification.
- `project/src/com/nova/agent/NovaSecureEntry.kt`: masked secure-entry surface.
- `project/src/com/nova/agent/NovaHtmlPreview.kt`: full-screen page preview and `NovaHtmlEngine` page rendering.
- `project/src/com/nova/agent/NovaChat.kt`: options-free message storage, plain-chat replies and STOP handling.

The Combine implementation is under `apps/phone-android/src/com/nova/agent/` and follows the same behavior while retaining Combine-specific app wiring.
