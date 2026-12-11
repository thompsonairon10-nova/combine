# Nova Powers CLI — how it was built
`apps/powers-cli/nova-powers.mjs`: zero dependencies, Node 18+, cyan block banner, gold rule,
OpenRouter via `OPENROUTER_API_KEY`/`NOVA_OPENROUTER_KEY` (env only, never committed),
`NOVA_MODEL` default `openrouter/auto`, streaming, history `~/.nova-powers/history.json`,
commands `/help /ls /read /pwd /cd /run /mcp /model /clear /exit`; `/run` and MCP calls ask
first; MCP stdio JSON-RPC from `~/.nova-powers/mcp.json`. Run: `node nova-powers.mjs`.
Download CLI was in Settings, then taken out on Harlem's order (168); CLI itself stands here.
