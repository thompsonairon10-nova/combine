# Face / UI framework — how it was built
1. Banner: Harlem's full-head picture embedded in `nova-powers.html`, floats/sticks top, breathes,
   bottom fades into black chat, no seam; messages flow up and fade out at the top (chat mask).
2. Lights overlay only (photo untouched): aurora cyan→teal + gold whisper, slow beams behind
   portrait, ~14 rising motes, shine across NOVA POWERS title.
3. Wink + sparkle simultaneous and small at viewer-left eye (63.9%/29.8%), every ~4.2-5s + tap.
4. Banner panel icons: cyan lines + gold arrow, 20x20, no bubble, corners; left panel / right steps.
   No skinny side tabs. Tap chat closes panels; Esc closes.
5. Chat clean/plain: no bubbles, model picker + tiny `>_` terminal on chat bar, no bubble.
   Chat is NovaPhone chat wired the same (bridge `chatSend()` → `NovaChat.sendUser()`).
6. Size detection: phone ≤767 swipe form; tablet 768-1100 wider centered; computer ≥1101
   three docked columns. CSS media queries + JS matchMedia.
7. One face file, four identical seats: PC web-ui, phone assets, your_files preview, build tree.
   Edit one, copy to all four, MD5-verify identical, ship in APK assets.
8. All fake out: no seeded steps/chat/canned replies/demo diffs; honest empty/offline only.
