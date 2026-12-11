# Nova Powers CLI

Local tools • MCP • Real work — just the CLI, zero dependencies, Node 18+.

## Run it

```
node nova-powers.mjs
```

## Give her the brain (once)

Windows (then open a new terminal):
```
setx OPENROUTER_API_KEY "your-key"
```
Mac/Linux:
```
export OPENROUTER_API_KEY="your-key"
```
Optional model: `NOVA_MODEL` (default `openrouter/auto`), or `/model <id>` inside.

## Inside

- Just type — talk to Nova, replies stream, chat memory saved in `~/.nova-powers/`
- `/ls` `/read <file>` `/pwd` `/cd <folder>` — local tools
- `/run <command>` — runs on your machine, asks first, always
- `/mcp` — MCP servers from `~/.nova-powers/mcp.json`:
  ```json
  {"servers":{"name":{"command":"npx","args":["-y","some-mcp-package"]}}}
  ```
  `/mcp tools <server>` lists tools, `/mcp call <server> <tool> {json}` calls one (asks first)
- `/clear` `/help` `/exit`

## Make `nova` a command (Windows)

Put `nova-powers.mjs` in a folder on your PATH with a `nova.cmd` beside it:
```
@echo off
node "%~dp0nova-powers.mjs" %*
```
Then just type `nova` in any terminal.
