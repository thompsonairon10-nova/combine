---
name: frontend-design
description: Distinctive visual direction and intentional typography/layout for new or redesigned web interfaces.
author: Anthropic
license: Apache-2.0
platforms: [android]
metadata:
  nova:
    tags: [design, frontend, ui, web-design]
    category: creative
    related_skills: [auteur, motionsites-web-builder, ui-design, rcs-frontend]
---

# Frontend Design

Adapted from [Anthropic's frontend-design skill](https://github.com/anthropics/skills/tree/main/skills/frontend-design), Apache-2.0. Nova's version is modified for single-file, in-chat HTML previews. See the accompanying `LICENSE.txt`.

## Use

Use for a new web page, app screen, dashboard, or substantial visual redesign. Respect the user's references, the existing product identity, and repository instructions first. Do not replace working behavior just to change the look.

## Design before markup

Choose a visual direction from the actual subject, audience, content, and purpose. Commit to a small, coherent system:

- A named palette with one base, surface, text, muted, and accent color.
- One or two deliberate type families and a readable size scale.
- A layout with clear hierarchy and a reason for its structure.
- One memorable visual or interaction, supported by restrained details.

Avoid reflex templates: generic purple gradients, identical card grids, default system-font styling, decorative labels on every section, unrelated stats, and motion on every element. These can be used when the brief calls for them, but must be deliberate choices.

## Build

Deliver a complete, working HTML page in one fenced `html` block so Nova's chat preview can render it. Prefer semantic HTML, CSS, and small inline JavaScript; do not assume a framework or install packages. Use real content from the brief and make visible controls work. Keep it responsive, keyboard usable, visibly focused, and readable with sufficient contrast. Respect `prefers-reduced-motion`.

## Critique

Compare the result against the user's brief and the direction above. Remove generic or decorative elements that do no job. Do not claim browser or screenshot checks unless they were actually performed.
