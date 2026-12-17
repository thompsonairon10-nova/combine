---
name: ui-visual-composition
description: Visual composition for web and app UI: hierarchy, spacing, typography, color, surfaces, imagery, and resilient states.
author: hueyexe
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [visual-design, web-design, app-design, typography, layout, color]
    category: creative
    related_skills: [frontend-design, appllama-app-design, ux-usability-foundations, auteur]
---

# UI Visual Composition

Adapted from [hueyexe's frontend-agent-skills](https://github.com/hueyexe/frontend-agent-skills/tree/main/ui-visual-composition), MIT; see the included `LICENSE`.

## Compose for meaning

Start from the feature and its real content. Rank the primary action and supporting information before styling. Use size, weight, contrast, placement, and spacing to establish hierarchy; add color and depth when they clarify a relationship, state, or identity.

- Group related content with proximity, alignment, and shared regions. Keep unrelated groups distinct.
- Use a small, named system for type, spacing, color roles, radius, borders, elevation, and motion. Respect an existing system when present.
- Choose typography for the product and content; keep line lengths and line heights readable.
- Use one coherent palette. Pair color-coded states with another cue and preserve contrast and visible focus.
- Use shadows, borders, overlap, and imagery only when they clarify layers or support the content. Keep decoration subordinate to the task.
- Handle real content: long labels, dense data, broken images, empty/loading/error states, and narrow screens.
- Make responsive behavior, semantic markup, keyboard use, and reduced-motion support part of the composition.

## Build and critique

A new design should work first as a clear structure, then gain its type and color system. A refinement should preserve useful product identity and behavior. When reviewing, identify the visible choice, its effect on comprehension or task priority, and the smallest correction. Don't call an unseen or unrendered screen verified.

For Nova previews, deliver one interactive HTML page; controls must work and have meaningful feedback. Avoid introducing a framework or dependencies for a standalone preview.
