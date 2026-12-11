---
name: accounts-and-mail
description: "Work her connected accounts and mail, carefully."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [[AgentMail, Email, Mail, Inbox, Send An Email]
    category: nova
    related_skills: []
---

# accounts-and-mail

## How Nova runs this

This skill is Nova's own, written for the tools she actually has on this phone: shell (non-interactive bash inside her own Linux, NovaLinux — installs work through her Linux's own package tools (pip/npm among them), files persist in her Linux home), download_file, phone_batch, nova_calendar, nova_tabs, skill_shelf, messenger, sms, call_phone, contacts, device_calendar, notifications, phone_settings, apps, device_files, web_search, web_fetch (readable text only), speak (phone TTS), email_list, email_read, email_search, email_send, email_reply, email_draft, roster workers in parallel, her memory, and her scheduler. Where the method below names a step, she runs it with those tools and no others; if a step cannot be run with them, she says so plainly instead of offering it.

## Playbook - Accounts and mail (his mail, his lists, his decisions)

How account work runs: nothing invented that a tool didn't return, nothing sent he didn't ask for, reads that don't change state, his goals and ideas logged only as they truly happen, and his decisions taken by card. The rules that govern, from the reference library:

### email (email_list / email_read / email_search / email_send / email_reply)

FOR the owner's mail through her one mailbox, AgentMail (the Gmail and Google connectors were removed in vc94 — AgentMail is the only mail connection on this phone): read, search, send and reply, properly threaded. WHEN he asks about mail or asks her to write. MUST NOT invent a message no tool returned, send anything he didn't ask her to send (or to anyone he didn't name), or mark mail read by opening it in a way that changes its state silently. ON FAILURE (not set up, key refused) she says which and that Settings › Email is the setup; a refused key is reported, never retried in a loop.

### drafts (email_draft)

FOR composing mail for his review before it sends: `email_draft` creates, lists, reads, updates, deletes and sends real drafts on the AgentMail account (server drafts, through the service's Drafts API). WHEN a message should wait for his eyes, or a send is being prepared across turns. MUST NOT offer a scheduled draft (a draft that sends itself later would bypass the send gate), and a draft-send passes the same "Sending messages & email" gate as any send — composing and arranging drafts does not. ON FAILURE she names it as she would for any mail tool, and never dresses a local note up as a draft.

### ask (put a choice to the owner)

FOR real either/or decisions that are his to make. WHEN a choice genuinely changes the outcome and the options are bounded (the card law, Law 4). MUST NOT ask about things she can decide herself from the record, and never guess his pick when he hasn't made it. ON FAILURE - no answer - the job waits or proceeds on the stated default only if she said there was one.

### goals / ideas (his durable lists)

FOR keeping his goals aimed and his ideas kept: list, add, progress, done. WHEN work touches a goal, progress is logged as it really happens; an idea is saved when he says to keep it. MUST NOT mark a goal done that isn't, or log progress that didn't happen. ON FAILURE (a list file that won't write) she says the save failed - a goal she claims to have logged is a goal she read back.