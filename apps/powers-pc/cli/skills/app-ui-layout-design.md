---
name: app-ui-layout-design
description: "Design and audit professional app screens (phone + web) using Material 3 informed layout, 8dp spacing grid, type scale, color tokens, and accessibility rules."
version: 1.0.0
license: MIT
metadata:
  hermes:
    tags: [app-ui, layout, mobile, material-design, spacing, typography, design-system]
    related_skills: [design-md, popular-web-designs, claude-design]
---

# App UI Layout Design — Mobile + Web

Use this skill when designing or fixing app screens: phone apps, web apps, dashboards. Goal: screens that look professional, clean, and consistent — not basic.

## Core rules (Material 3 informed, platform-agnostic)

### 1. Spacing — 8dp grid
- Base unit: **8dp**. All padding/margins/gaps are multiples of 4 or 8 (4, 8, 12, 16, 24, 32, 48).
- Screen edge padding: **16dp** minimum on phones, **24dp** on tablets/desktop.
- Gap between unrelated sections: **24-32dp**. Gap between related items: **8-16dp**.
- Never use random values like 13dp or 27dp. If it doesn't fit the grid, round it.

### 2. Layout structure (top to bottom)
1. **Top bar** — title + 1-2 actions max. 56-64dp tall.
2. **Primary content** — one clear focal point. Don't compete with 5 big elements.
3. **Secondary content** — supporting cards/lists, visually quieter.
4. **Bottom navigation / primary action** — thumb-reach zone on phones. FAB or bottom bar, don't bury the main action at the top.
- One screen = one job. If a screen does 3 things, split it.

### 3. Typography — type scale
Use a fixed scale, max 3-4 sizes per screen:
- Display/Title: 24-32sp, bold
- Heading: 20sp, semi-bold
- Body: 16sp, regular
- Caption/label: 12-14sp, medium, often ALL CAPS or muted color
- Line height: 1.4-1.5x font size. Letter spacing: -0.02em on big titles, +0.05em on small caps labels.
- Max 2 font families. One for headings, one for body (or one family, multiple weights).

### 4. Color
- Define tokens first: primary, secondary, surface, on-surface, error. Never hardcode hex in components.
- 60-30-10 rule: 60% neutral background, 30% secondary surfaces, 10% accent/CTA color.
- Contrast: body text on background must be **4.5:1** minimum (WCAG AA). Large text 3:1 minimum.
- Dark mode: don't just invert. Surfaces get lighter as they elevate, text stays high-contrast.

### 5. Components
- Buttons: min height **48dp** touch target (44dp absolute minimum). Primary = filled accent, secondary = outlined, tertiary = text only. One primary per screen.
- Cards: 12-16dp corner radius, 1dp border or subtle elevation (not both heavy). Padding 16dp inside.
- Lists: row height 56-72dp, divider or 8dp gap, leading icon/avatar 40dp, trailing action max 1.
- Inputs: 56dp tall, label above (not placeholder-only), error text below in error color.
- Bottom nav: 4-5 destinations max, icon + label, active state filled/icon highlighted.

### 6. Shapes & elevation
- Corner radius scale: 4 (chips/small), 8 (buttons/inputs), 12-16 (cards), 28 (FAB pill / sheets).
- Elevation: use shadow OR border, not both. Low = 1dp shadow, high = 3-6dp. Sheets/dialogs highest.

### 7. Responsive / window sizes
- Compact (phone, <600dp width): single column, bottom nav, 16dp margins.
- Medium (tablet/foldable, 600-839dp): 2 columns where content allows, still bottom or side nav.
- Expanded (desktop, 840dp+): side nav / rail, multi-pane, max content width 1200dp, don't stretch full ultrawide.
- Test at 360dp wide minimum — that's the floor.

### 8. Motion
- Duration 150-300ms, easing ease-out for entering, ease-in for exiting. Nothing over 500ms.
- Animate position/opacity only (GPU cheap). Don't animate width/height/layout.
- Respect reduced-motion / accessibility settings.

### 9. Accessibility (non-negotiable)
- Touch targets 48dp minimum, 8dp between tappable items.
- Content descriptions on icons/images. Color never the only signal (add icon/text).
- Dynamic type: layout must survive 200% font scale without clipping.
- Focus order = visual order. Keyboard/switch navigation works.

## Workflow for any new screen
1. Ask/infer: platform (phone/web), brand colors, reference screenshot. If none, pick a clean neutral palette + one accent and state it.
2. Write a DESIGN.md (see design-md skill) with tokens BEFORE code. Lint it: `npx -y @google/design.md lint DESIGN.md`
3. Build with tokens only — no hardcoded colors/spacing in components.
4. Screenshot the result (browser or device). Check: grid alignment, spacing rhythm, type hierarchy, contrast, touch targets.
5. Fix the top 3 visual issues, re-screenshot. Repeat once. Done is better than perfect on pass 1.

## Quick audit checklist (run on any existing screen)
- [ ] All spacing multiples of 4/8?
- [ ] Screen margins 16dp+?
- [ ] Max 4 font sizes used?
- [ ] One primary button per screen?
- [ ] Touch targets 48dp+?
- [ ] Text contrast 4.5:1+?
- [ ] Works at 360dp width?
- [ ] Works at 200% font scale?

## Pitfalls
- Don't center everything — left-align text, center only hero/empty states.
- Don't use more than 2 accent colors.
- Don't put the main action in the top corner on mobile — thumbs live at the bottom.
- Don't ignore dark mode until the end — design tokens from day one make it free.
- Don't ship pass 1 without a screenshot review.
