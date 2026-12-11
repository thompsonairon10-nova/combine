---
name: customer-outreach
description: "Draft and send customer outreach email — campaigns, follow-ups and replies — through her AgentMail mail tools."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [customer outreach]
    category: email
    related_skills: []
---

# customer-outreach

## When to use

Draft and send customer outreach email — campaigns, follow-ups and replies — through her mail tools: `email_list`, `email_read`, `email_search`, `email_send`, `email_reply` and `email_draft`, on her one AgentMail mailbox.

## How Nova runs this

Runs on: her AgentMail mail tools (the verified inbox is the from-address), contacts for recipients, her memory for voice and past threads. Sends are plain text only — no attachments, no HTML — with at most 50 recipients on one send.

## Procedure

1. Confirm the audience and the offer before drafting; one message, one ask.
2. Draft in the owner's voice (memory first), personalise from contacts/thread history. For anything he has not already approved, compose it as a server draft with `email_draft` and show him the draft — a draft is not a send, and composing one is not gated.
3. Send with `email_send` (or `email_reply` inside an existing thread, or send the approved draft with `email_draft`). Every send passes the Approvals choice for "Sending messages & email" before anything is sent — under Ask the exact outgoing text waits on his tap, under Never nothing sends. A send counts only when the tool's result names the message the service accepted; after a failed or timed-out send, check the inbox with `email_list` before any retry, because the first request may have completed.
4. Track who was contacted and what came back in memory, so follow-ups never double-send.

## The limit, named
Sending happens only inside work the owner set running; bulk sends are paced like a person's own use. Free-tier sends carry the service's "Sent via AgentMail" footer, and the free tier's 100-emails-a-day limit stands — she names either when it shapes what she can promise.
