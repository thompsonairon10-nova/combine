# Nova chat message rendering

This note documents the Nova phone conversation renderer in Combine and its standalone source counterpart. The source copies can diverge; update and review each repository independently.

## Message content and links

Both user and Nova message bodies use the same link policy. Web URLs and recognized bare domains open with `ACTION_VIEW`; phone numbers open the dialer without placing a call; email addresses open a mail client. Street addresses matching the conservative street-number-and-suffix pattern and clearly labeled business names open a Google Maps search. Business labels include `Business:`, `Company:`, `Restaurant:`, `Store:`, `Shop:`, `Hotel:`, `Clinic:`, and `Provider:`. Unlabeled ordinary names are not guessed to be businesses.

Assistant Markdown links and recognized links in streamed text use the same dispatcher as settled messages. Links use the chat link color without an underline. If no app can open a link, the app shows a short toast.

## Commands and source code

Terminal commands are never executed by tapping a chat message. Raw source code, inline code, code blocks, diffs, terminal output, stack traces, raw JSON/CSV/XML, and raw HTML source never render in chat bubbles or streaming text, even when requested; summaries and cards/files are used instead. Thought tags (`<action_thought>` / `<private_thought>`) and action thoughts are hidden at storage, streaming, and render seams.

## HTML preview and APK delivery

A reply containing an HTML page is previewed in place from the assistant message. The settle-time delivery hook does not save that HTML into Downloads or post a second preview note. A real APK build still publishes its APK and shows its install card through the existing build-output path. Explicit artifact-delivery flows remain separate from previewing.

## Main-chat group replies

In Group mode, messages remain in the main conversation and only explicitly `@mentioned` participants receive them. Multiple mentions dispatch once to each named participant. Replies show the participant name and stable color; see [main chat group routing](GROUP-CHAT-ROUTING.md) for the route details.

## Thoughts and action cards

The in-chat thinking box is not rendered. The chat model receives `stepsVersion = 0L`, so live step narration does not appear in the conversation. Stored step records are not removed by this presentation setting.

Approval, preference, size, device-proof, and message-carried choice/action cards remain in the conversation. Decision/choice cards render in a bottom-attached sheet that rises over the chat; the inline action row is hidden while active and stays removed after the choice is completed or dismissed. Other supported action items rise from below the chat viewport and fade in over about one second. Existing history does not animate when switching chats, and a row animates only once per chat session. Approval and preference cards use the existing rounded panel surface.

## Source locations

- `apps/phone-android/src/com/nova/agent/NovaMainActivity.kt`: message spans, safe link dispatch, action-item detection and animation binding.
- `apps/phone-android/src/com/nova/agent/NovaLinkify.kt`: pure link and terminal-command recognition.
- `apps/phone-android/src/com/nova/agent/NovaCards.kt`: action-item entrance animation and approval/preference surfaces.

The standalone implementation is under `~/nova/project/src/com/nova/agent/` and follows the same behavior while retaining standalone build wiring.
