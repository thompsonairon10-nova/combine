# Previews — how they were built
Interactive HTML always (MotionSites way), premium AAA Harlem style, tappable/replayable.
- `previews/nova-powers.html` — the face itself (same file shipped in APK / served by PC).
- `previews/nova-whole-thing.html` — whole thing: banner chat, Nova panel, steps, terminal,
  settings cards inside panel. Note: preview predates keep-list trim + one-time welcome.
- `previews/nova-settings-inside.html` — settings extraction, 19 tabs/688 items, cards/
  dropdowns/categories, search. Keep-list trim lives in shipped face (see SETTINGS.md).
Method: extract exact source items, render cards, QA mobile/tablet/desktop, no chips,
no fake runtime in shipped face (preview-only labels where a preview simulates).
