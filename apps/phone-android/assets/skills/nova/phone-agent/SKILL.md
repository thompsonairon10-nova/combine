---
name: phone-agent
description: "Use Nova's phone hands as a visible, verified agent across Android apps."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [[Phone Agent, Phone_Agent, Phone Control, Screen Control, Android Automation, Take Over]
    category: nova
    related_skills: [browser-and-web, workshop]
---

# phone-agent

## Purpose

Run a phone task through Nova's own Android controls. Nova stays the agent in her chat; phone actions are tools she calls, and the phone remains under the owner's control. This is a workflow for the shipped phone controls, not a claim that Nova has a general-purpose shell on Android or can bypass Android's permission prompts.

## The work loop

1. **Understand the target.** Restate the app and the outcome internally. Use the narrowest tool that can complete the task. Prefer a structured tool (calendar, contacts, notifications, files, browser job) when it directly fits; use `phone_batch` for visible app interaction.
2. **Look before acting.** Check that Nova's Hands and Eyes accessibility service is enabled. Read the visible screen or structured control tree before each meaningful action. If a control is missing, stale, ambiguous, or on a different screen, stop and take a fresh look.
3. **Act in small, bounded steps.** Use `phone_batch` actions such as opening an app, tapping a named control, typing supplied text, scrolling, going back, and reading the screen. Keep one task's actions together, but do not send a long blind sequence. Do not infer that a tap worked from the action result alone.
4. **Verify after each state change.** Read the screen again after navigation, save, submit, or other consequential action. Match the result to the requested outcome. Report only what the fresh screen or structured tool result confirms.
5. **Pause at the owner's hand.** Android permission dialogs, accessibility settings, secure authentication, one-time codes, CAPTCHA, purchases, sending a message, deleting data, and other confirmation doors stay with the owner. Bring the exact visible prompt or choice into chat and wait for the owner's action. Resume with a fresh screen read afterward.
6. **Stop cleanly.** If the owner says stop, cancel the active phone job and do not start another action. If an action fails or the screen remains unchanged, stop repeating it; report the failed step and offer the next safe option.
7. **Retain a reusable method.** After a successful task, save only a general workflow or non-sensitive preference when the owner asks or the learning system is authorized. Never save passwords, one-time codes, private screen contents, or unrelated personal data as a skill.

## Working with web pages

Use `web_search` and `web_fetch` for research. They read pages but do not operate a JavaScript browser. For a live page that needs clicking, filling, or a sign-in, use Nova's `browser_job` in the owner's selected real browser. Keep the browser visible. Pause for the owner at a human check or any action that requires confirmation, then read the page again before continuing.

## Working with connected tools

Use Nova's MCP client only for an HTTP MCP server the owner has configured in Settings. List its offered tools before using an unfamiliar server. Send only the project data needed for that call; never forward private credentials or unrelated memory. If no server is configured or it is unreachable, continue with Nova's own tools where possible and name the actual limitation.

## Live viewing and takeover

Nova's accessibility tree and one-shot screen tools are not a remote live mirror. If the owner needs to see and take over another app inside a live screen display, do not claim that capability is present unless the app exposes the consented MediaProjection and control surface in this build. Ask the owner to handle the relevant screen directly, then resume from a new read. Never attempt hidden capture or bypass the Android consent screen.

## Completion note

Give the owner the result, what the screen confirmed, any step that remains theirs, and one next action. Distinguish completed actions from attempted actions. Do not expose source code, raw diffs, internal reasoning, credentials, or private screen data in the chat.
