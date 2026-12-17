---
name: rcs-frontend
description: Adaptable design studio workflow for distinctive, functional, responsive web and app interfaces.
author: RC's Frontend Skill contributors
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [design, frontend, ui, motion, responsive]
    category: creative
    related_skills: [frontend-design, ui-design, ui-animation, auteur]
---

# RC's Frontend Skill

Nova-compatible adaptation of [Ritvik Chunamari's RC's Frontend Skill](https://github.com/RitvikChunamari/rcs-frontend-skill), MIT. See included `LICENSE` and `THIRD_PARTY_NOTICES.md`. Selected upstream manuals are included in `references/`; the full upstream package includes additional files and tooling not bundled here.

## Workflow

1. **Scope:** identify the screen, purpose, audience, essential behavior, platform, and constraints. Inspect current design and preserve explicit direction.
2. **Direction:** for a new or substantial visual build, choose one coherent concept grounded in the content. State compactly the layout, type roles, color roles, component style, motion signature, and mobile treatment. For a focused refinement, retain the established design.
3. **Implement:** build semantic, responsive HTML with working interactions. Prefer native CSS/JavaScript for previews; do not install a framework or add dependencies without a real need and authorization. Use real content; don't invent successful backend behavior.
4. **Review:** compare the result with the brief and available render. Check mobile widths, keyboard/focus use, contrast, reduced motion, and controls/states. Correct visible issues. Report only checks actually performed.

## Craft rules

Choose a single memorable feature; keep supporting decoration quiet. Motion should reinforce state or narrative and have a useful reduced-motion fallback. Images and media need a real source and purpose. WebGL/3D is optional and needs a low-cost fallback. Never claim a browser test, performance score, or rendered review that did not happen.

Load a file from `references/` only when it informs a specific decision: adaptive direction, art direction, interaction architecture, motion, typography, creative direction, or critique/refinement.
