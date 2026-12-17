# Terminal (Hermes form) — how it was built

For the current phone terminal history behavior and source checks, see [the terminal pane README](../../apps/phone-android/TERMINAL-PANE.md). The notes below describe the earlier interface.

1. Harlem's Hermes screenshots = form spec: Shell 1 header, monospace transcript, gold-ruled
   user line, thinking line, agent name, needs-input question card (numbered options/checks,
   select/Enter/Tab hint), prompt status (model/road/time/path), extra key row
   (ESC TAB CTRL ALT - | / backspace arrows HOME END PGUP PGDN enter), Home/Terminal/Settings nav.
2. Harlem colors over that form. Terminal opens full page; visible red Exit button + `exit`
   command + ESC + Home nav close it.
3. `nova-powers` / `powers` command starts Powers automatically paired (baked pair, Droid toggle
   on), same as PC terminal road; steps render right panel.
4. Routing: the model shell tool runs in Nova's on-device phone Linux (no PC default/fallback). The paired PC Powers terminal remains a separate terminal pane via term-sync :17656.
5. Public funnel: terminal preview-only, token handing disabled publicly, LAN/Tailscale only.
6. Named gaps: CTRL/ALT local editing only (line-based, no PTY); question card rides numbered
   options in real message text until structured options bridge lands.
