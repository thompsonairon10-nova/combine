---
name: ui-animation
description: Purposeful web UI motion, transitions, easing, gestures, and animation performance.
author: Matthew Blode
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [design, ui, animation, motion, frontend]
    category: creative
    related_skills: [motionsites-web-builder, auteur, frontend-design]
---

# UI Animation

Adapted from [mblode/agent-skills](https://github.com/mblode/agent-skills/tree/main/skills/ui-animation), MIT. Full MIT license and selected upstream motion references are included alongside this file.

## Decide first

Animate only to communicate feedback, orientation, continuity, or deliberate delight. Consider how often the user sees it; frequent controls should feel immediate. Keep focus and task completion immediate even when a visual transition runs.

## Implement

- Prefer CSS transitions for interruptible UI, then WAAPI or keyframes; use JavaScript animation only when needed.
- Animate `transform` and `opacity` for movement. Avoid layout animation and `transition: all`.
- Let a panel or overlay emerge from its trigger. Preserve spatial continuity between paired states; opening and closing should both feel complete.
- Keep routine UI motion under 300 ms. Use clear ease-out timing; avoid sluggish ease-in entrances.
- Make tap feedback work on touch, and do not make hover the only way to discover or use a control.
- For page reveals, choose a few meaningful moments; do not animate every section identically.
- Honor `prefers-reduced-motion` with a useful static or gentler presentation.

## In-chat HTML

Use inline CSS or small JavaScript in one HTML document. Do not introduce a motion framework or install packages for a preview. Make animation progressive enhancement; content and controls remain usable if it is disabled or fails.

## References

Read only what the task needs: `references/decision-framework.md`, `transition-recipes.md`, `scroll-animations.md`, `component-patterns.md`, `performance-deep-dive.md`, `spring-animations.md`, `gesture-drag.md`, or `review-format.md`. For screen recording measurement, do not pretend the optional analysis scripts or Python packages are present; describe that limitation.
