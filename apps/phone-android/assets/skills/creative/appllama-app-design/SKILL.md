---
name: appllama-app-design
description: Mobile app screen and flow design with native-feeling navigation, platform patterns, motion, and responsive interaction.
author: Appllama (Antmind Ventures Private Limited)
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [mobile, app-design, ui, ux, navigation, motion]
    category: creative
    related_skills: [ux-usability-foundations, ui-visual-composition, ui-animation, auteur]
---

# Mobile App Design

Nova-compatible adaptation of [Appllama's app-design skill](https://github.com/Appllama/appllama-skills/tree/main/skills/appllama-app-design-skill), MIT; see the included `LICENSE`. The upstream skill targets Expo/React Native and pairs with Appllama MCP. Nova does not assume that framework, MCP, a simulator, or other external services are available. This guide applies the mobile interaction and design principles to her actual project or to an interactive HTML preview.

## Design a screen and its flow

Start with the user's goal, the screen's role, and what should happen on primary and back actions. Preserve the app's existing design system and behavior. For a new concept, use platform conventions as a starting point and make a deliberate, consistent adaptation to the product.

- Use semantic colors, clear type hierarchy, stable spacing/radius tokens, and native-feeling controls. Respect Android or iOS conventions appropriate to the requested target; don't mix platform-specific patterns without reason.
- Treat safe areas, keyboard appearance, scrolling, touch reach, screen size, and orientation as part of the layout.
- Use familiar navigation: push to go deeper, replace when back should not return to a completed step, and use sheets/dialogs for short contextual tasks. Back should reverse navigation and preserve user work; don't trap it without a clear reason.
- Give every visible control a real action and a visible response. Include loading, empty, error, disabled, selected, and success states when relevant.
- Choose a restrained, consistent palette and component language. Avoid generic gradients, decorative glass, emoji icons, and repeated card furniture unless the brief calls for them.
- Use motion to communicate state or spatial continuity. Keep frequent actions immediate and respect reduced motion. Touch gestures need a visible alternative.

## Preview delivery

For a design request in chat, provide one complete, usable HTML page in one fenced `html` block so Nova's in-chat preview can render it. Make the preview responsive and touch friendly. If it cannot reproduce a native capability (for example, system navigation or haptics), represent the interaction clearly without claiming it is a real native implementation.

## Research and verification

Study supplied screenshots, current app screens, or available references when provided. Extract interaction patterns, not another product's exact composition, copy, branding, or assets. The Appllama MCP and simulator steps in the upstream skill are optional; if unavailable, say what could not be checked. Never claim a device run or frame-rate result without performing it.
