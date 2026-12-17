---
name: ux-usability-foundations
description: Make web and app interfaces clear, forgiving, accessible, and aligned with users' task flow.
author: hueyexe
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [ux, usability, accessibility, forms, navigation, interaction]
    category: creative
    related_skills: [appllama-app-design, ui-design, ui-visual-composition, frontend-design]
---

# UX Usability Foundations

Adapted from [hueyexe's frontend-agent-skills](https://github.com/hueyexe/frontend-agent-skills/tree/main/ux-usability-foundations), MIT; see the included `LICENSE`.

## Start with the task

Identify what the user is trying to do, what success looks like, and what context they need. Design the next action to be obvious. Use the user's language, familiar patterns, visible state, and recognition rather than asking them to remember hidden instructions.

## Make the flow forgiving

- Keep primary actions prominent and secondary actions quieter. Reveal advanced choices when they become relevant.
- Make controls look and behave like what they are: links navigate, buttons act, selected states are visible, and essential actions aren't hidden behind hover or gestures.
- Give clear feedback after actions, including progress for delays and completion when the change isn't otherwise visible.
- Prevent errors where possible. Keep entered data on failure, explain the problem beside the relevant control, and show a useful recovery path. Prefer undo for reversible actions; confirm irreversible, costly, or risky actions.
- Keep the user's place and make back/forward navigation predictable.
- Include empty, loading, error, offline, disabled, selected, validation, and success states as appropriate.

## Accessibility is part of usability

Use semantic controls with accessible names, visible focus, logical keyboard order, persistent input labels, sufficient contrast, and touch-friendly targets. Pair color with text, shape, or position. Announce meaningful status changes and respect reduced motion. Do not claim a formal accessibility audit unless one was performed.

## Review

When critiquing, order findings by impact on task completion: comprehension, orientation, action discovery, choice priority, feedback, prevention/recovery, memory burden, and accessibility. Explain the user effect and concrete fix. Keep the review grounded in what is visible or supplied; label assumptions and unverified behavior.
