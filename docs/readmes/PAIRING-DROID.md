# Pairing / Droid — how it was built
1. Connection tab as-is carries the Droid server MCP and the Droid paired toggle.
   Connection is a toggle: ON = Droid stays paired; OFF = unpaired/manual.
2. Harlem's real pair code baked in phone source + PC server source (value REDACTED in this
   repo: `NOVA1-REDACTED-SEE-HARLEM`; never push the value). Host derived from baked code.
3. Stays paired: persisted native + localStorage, auto re-link on launch, 15s reconnect on
   drop, SSE drop re-pairs, never asks again while toggle on. `nova-powers` command starts
   automatically paired, no manual pair step.
4. Bridge injects `window.__NOVA_PC_HOST__` + `localStorage.novaPcHost`; `/api/` fetch/EventSource
   rewrite to `http://<pcHost>:17660`. No pcHost = bridge-offline honest, no fake runtime.
