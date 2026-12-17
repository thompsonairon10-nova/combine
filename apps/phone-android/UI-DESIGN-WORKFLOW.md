# Nova UI design workflow

Use this workflow when Nova is asked to design or improve an app screen.

## Reference extractor

The open-source [`design.md`](https://github.com/sunil-dsb/design.md) project is kept as a development reference at `work/design-md-reference`. It extracts a public website's colors, typography, spacing, surfaces, and interaction states into a `DESIGN.md`, token data, and web-oriented theme files. Its license is MIT; see the checked-out repository's `LICENSE`.

It is a design research tool, not an Android runtime dependency. Do not add its Next.js, Tailwind, or Playwright packages to Nova's APK. Its generated Tailwind and shadcn files target web apps and are not Android layouts.

## Applying a reference to Nova Android screens

1. Identify the screen and the user task before choosing a visual reference.
2. Extract a design system from a public reference site when useful. Keep the generated artifacts with the app project being designed, not in Nova's runtime assets.
3. Translate relevant values into Nova's existing native Android UI: colors into `NovaTheme`, dimensions through `NovaUi.dp`, typography into Android text styles, and interactions into native accessible controls.
4. Keep the reference's visual principles while preserving Nova's navigation, theme behavior, accessibility, and existing component conventions. Do not copy web-only CSS or claim pixel parity on Android.
5. Build a representative screen, inspect it at phone size and large text size, and check light/dark themes, touch targets, overflow, loading, empty, and error states.
6. Report the source URL and distinguish extracted facts from design choices made during Android translation.

## Bundled app and web design skills

Nova ships three additional design references in `assets/skills/creative`:

- `appllama-app-design` adapts Appllama's MIT-licensed mobile app design guidance to Nova's actual preview and Android workflow. Its upstream Expo/MCP/simulator requirements are optional and are not APK dependencies.
- `ux-usability-foundations` adds task flow, error recovery, accessibility, and interaction-state checks from hueyexe's MIT-licensed skill collection.
- `ui-visual-composition` adds hierarchy, spacing, type, color, surfaces, and responsive-state guidance from the same MIT-licensed source.

`NovaSkillShelf` routes mobile app design requests through the app-design, usability, and composition skills; web design and review requests receive the matching web, usability, composition, and motion guidance. Keep the request's target clear: a standalone interactive HTML preview demonstrates a design, while a request to change Nova's shipped screen must modify the existing native Android UI and preserve its behavior.

For chat explanations, `NovaShowMe` adds standing diagram guidance to the assistant prompt and routes project plans, workflows, architecture, and other structural questions through the bundled `diagram-design` skill. The chat displays drawn SVG inside the existing HTML preview card; Mermaid source is not rendered as a diagram here. Keep diagrams concise and inline when they clarify the answer, and omit them for simple replies. Catalogue and library indexes are maintained with the bundled skill files.

Sources: [Appllama app design](https://github.com/Appllama/appllama-skills/tree/main/skills/appllama-app-design-skill), [UX Usability Foundations](https://github.com/hueyexe/frontend-agent-skills/tree/main/ux-usability-foundations), and [UI Visual Composition](https://github.com/hueyexe/frontend-agent-skills/tree/main/ui-visual-composition). Their MIT license files ship beside each skill.

## Current implementation boundary

Nova's UI in `project/src/com/nova/agent` is native Android view code. No Jetpack Compose dependency was found in the app source during integration. Use the existing `NovaTheme` and `NovaUi` helpers unless a separate, approved UI migration changes that boundary.
