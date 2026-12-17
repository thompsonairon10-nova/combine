---
name: diagram-design
description: "Design clear inline diagrams for plans, projects, workflows, systems, and explanations."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [diagram, diagrams, workflow, project plan, architecture, SVG, visualization]
    category: creative
    related_skills: [concept-diagrams, architecture-diagram, archify]
---

# Diagram Design

Use a diagram when a visual relationship makes an explanation easier to follow: project phases, a multi-step plan, a workflow, architecture, data flow, a decision, a comparison, or dependencies. Apply this automatically in chat when it adds clarity. Keep small factual answers in prose; avoid diagrams that merely decorate or repeat the text.

## In-chat format

Nova's chat displays diagrams through the existing HTML preview card. For an ordinary chat reply, draw the diagram as inline SVG inside one self-contained `html` fenced block. Do not emit Mermaid syntax or other diagram source as a code block: it appears as source text instead of a diagram.

- Keep the SVG compact and responsive (`viewBox`, `width="100%"`, sensible aspect ratio).
- Give it a short visible title and meaningful accessible name (`role="img"`, `aria-labelledby`, `<title>`).
- Use short labels, clear arrows, readable text, adequate contrast, and consistent spacing.
- Organize related items into a few named stages or groups. Prefer a simple left-to-right or top-to-bottom flow; use branches only when they explain a real choice.
- Keep it self-contained: inline SVG and CSS only; no remote fonts, images, scripts, or libraries.
- Put a brief plain-language lead-in and any key caveat outside the preview. Do not restate every node in prose.

## Choose the right diagram

- **Project breakdown or roadmap:** stages with outcomes, dependencies, and a clear sequence.
- **Workflow or process:** actions as nodes, arrows for order, branches for decisions.
- **Architecture or data flow:** systems/components as grouped nodes and labeled connections; do not invent components or protocols.
- **Comparison:** aligned columns or a compact matrix with the criteria named.
- **Explanation:** show the causal or structural relationships that answer the question.

For a detailed, requested diagram or a new visual artifact, use the relevant specialized skill (`architecture-diagram`, `concept-diagrams`, or `archify`) and follow the existing interactive preview contract. A normal chat diagram should remain compact rather than becoming a full dashboard. If facts are uncertain, label them as assumptions or ask for the missing detail instead of drawing invented certainty.
