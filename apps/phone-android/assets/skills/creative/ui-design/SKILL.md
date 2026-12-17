---
name: ui-design
description: Visual direction, UI design refinement, responsive/accessibility guidance, and practical interface review.
author: Matthew Blode
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [design, frontend, ui, ux]
    category: creative
    related_skills: [frontend-design, auteur, rcs-frontend, ui-animation]
---

# UI Design

Adapted from [mblode/agent-skills](https://github.com/mblode/agent-skills/tree/main/skills/ui-design), MIT. This Nova version focuses on design/build guidance usable for single-file HTML previews and phone-side review. The full upstream skill targets React/Next projects and has optional browser audit procedures; those tools are not assumed here. See `LICENSE`.

## Route the task

- **New screen/page:** choose one visual direction based on subject and user, then build the page.
- **Existing screen, change requested:** preserve its identity and behavior, make only the named refinement.
- **Review requested:** report user-facing visual or interaction problems with concrete evidence; do not redesign unless asked.
- **Responsive/accessibility fix:** focus on that dimension and retain other product decisions.

## Build guidance

Inspect the existing UI, style tokens, and user constraints before changing it. Prefer the smallest complete layout that serves the task. Establish hierarchy with spacing, type, and useful visual grouping; keep surface and accent treatments consistent. Controls must communicate and perform their real action. Include useful loading, empty, and error states where relevant.

Keep layouts responsive, readable, keyboard operable, and visible with focus. Do not rely on color alone. Use comfortable tap targets and contrast. Honor reduced motion. Preserve current content and functional behavior unless the user asks to change them.

## Review guidance

Check the actual available screen/source. Separate observed defects from guesses. For each issue, say what a user experiences and give a specific correction. If no browser/rendering tool is available, say the visual state is unverified; never invent measurements or a pass verdict.
