# Settings — wired the same as NovaPhone

The Settings face in `nova-powers.html` (left panel tab:
Chats / Phone / Settings; gear in the account row) mirrors
NovaPhone's settings setup exactly — same rows, same sources,
same rules. No web-invented settings.

## Rows

| Row (HTML) | NovaPhone source of truth | Wiring |
|---|---|---|
| Model | Phone model/provider selection ⇄ PC `~/.nova-cli/config.json` (`ModelOR`) | Picker on chat bar, this row, and phone selection are **one value**, synced PC ⇄ phone via the brain link. Backend: `GET /api/models` (Powers UI server). |
| Voice | Phone voice setting/state | Display of actual state; changes made on phone appear here and vice versa via brain sync. |
| Progress updates | Phone check-in/progress window (e.g. 06:30–21:30) | Same window value both sides. |
| Connections / MCP | Phone MCP connections ⇄ Powers MCP servers | Live status from Powers MCP (server list + state); currently preview text “Offline” until wired. |
| Keys + signing | Harlem-held keys (phone workshop keys / PC `NovaKeys-2026`) | Status only (“Harlem signs”) — key material never travels, never displays. Same rule as NovaPhone. |

## Rules (same as NovaPhone)

- **No fake switches:** a row that is read-only on NovaPhone stays
  read-only here; a row that changes a setting changes the one
  real value, both sides see it. Settings are named for what they
  are.
- **Model sync:** picker on the chat bar and the Settings model
  row move together (already true inside the page:
  `#settingsModel` updates from the picker) — and, once wired,
  with NovaPhone's own selection through brain sync.
- **Keys:** Harlem signs. The row shows status only; signing
  material stays in the workshop keystores, never in this repo,
  never over the link.

## Status

Preview rows today (Model picker ↔ Settings row sync works
inside the page). Live wiring = point each row at its Powers
endpoint (`/api/models`, MCP status, brain-synced settings
values) — same job as the chat/terminal wiring, no new backend.
