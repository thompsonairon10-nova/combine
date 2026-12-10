# Brain sync format

PC: `~/.nova-cli/` ⇄ Phone: `/sdcard/Nova/brain/`

Files: `shared-memory.json` (key → {value, ts} map, written by
`memWrite` in nova-omega.mjs), `memory.json` (SisterMind store).

Rule: PC SisterMind is authoritative; phone writes are
timestamped deltas. The full shared schema lands here when the
phone pane work starts — until then both sides keep their
current formats (no behaviour change in this scaffold).
