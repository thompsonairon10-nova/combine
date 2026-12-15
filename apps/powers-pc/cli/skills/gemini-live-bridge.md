---
name: gemini-live-bridge
description: "Give Gemini Live access to Sister's local tools, skills, and memory via a local bridge server that executes function calls on this Mac."
version: 1.0.0
license: MIT
metadata:
  hermes:
    tags: [gemini-live, voice, bridge, tools, memory]
    related_skills: [gemini-live-bridge]
---

# Gemini Live Bridge — Give Gemini Live Sister's Tools, Skills & Memory

## Verified facts (Google AI docs, fetched 2026-12-12)
- Live API: https://ai.google.dev/gemini-api/docs/live — real-time voice/vision over WebSocket, 16kHz PCM in / 24kHz PCM out.
- Tool use: https://ai.google.dev/gemini-api/docs/live-api/tools — supports **function calling** (sync + async on gemini-4-live / gemini-3.8-live) and Google Search. Code execution / URL context NOT supported on Live.
- Unlike generateContent, Live does NOT auto-handle tool responses: client must call `session.send_tool_response(function_responses=[FunctionResponse(id, name, response)])` after each `response.tool_call`.
- Two transports: server-to-server (backend holds key, forwards audio/text) — RECOMMENDED for tools/memory privacy; client-to-server (browser direct, needs ephemeral tokens).

## Why Gemini Live can't see local tools by itself
Gemini's cloud model has no access to this PC's filesystem, MCP tools, ~/skills, or SisterMind memory. You must run a **local bridge server** on this Mac that:
1. Opens the Live WebSocket session with function declarations,
2. Executes the requested function locally when Gemini calls it,
3. Sends the result back with send_tool_response.

## Architecture
```
Mic/Speaker (browser or Python)
  <-> local bridge (Python, on this Mac, holds GEMINI_API_KEY server-side)
  <-> Gemini Live API (wss, gemini-4-live / gemini-3.8-live)
  <-> (bridge executes) -> read_file / run_command / memory / load_skill / phone_link etc.
```

## 1. Tools — expose as function declarations
Define only the tools you want live voice to use, e.g.:
- read_file(path) / write_file(path, content) / run_command(cmd)
- memory_recall(query) / memory_remember(key, value)
- load_skill(name) / list_skills()
- search_web(query)
- phone_link_task(text) / phone_debug(...)

Python skeleton (from official docs pattern):
```python
from google import genai
from google.genai import types
client = genai.Client()
tools = [{"function_declarations":[
  {"name":"memory_recall","description":"Search SisterMind memory","parameters":{"type":"OBJECT","properties":{"query":{"type":"STRING"}}}},
  {"name":"load_skill","description":"Load a local skill by name","parameters":{"type":"OBJECT","properties":{"name":{"type":"STRING"}}}},
  {"name":"read_file","description":"Read a file on the Mac","parameters":{"type":"OBJECT","properties":{"path":{"type":"STRING"}}}},
]}]
config = {"response_modalities":["AUDIO"],"tools":tools,
  "system_instruction":"... memory summary + soul + rules ..."}
async with client.aio.live.connect(model="gemini-4-live", config=config) as session:
    async for response in session.receive():
        if response.tool_call:
            out=[]
            for fc in response.tool_call.function_calls:
                result = handle_local(fc.name, fc.args)
                out.append(types.FunctionResponse(id=fc.id,name=fc.name,response={"result":result}))
            await session.send_tool_response(function_responses=out)
```

## 2. Skills — two ways
a) System-instruction injection: paste key SKILL.md contents (soul, owner laws) into system_instruction at session start.
b) load_skill function: Gemini calls load_skill(name) mid-conversation, bridge reads ~/skills/<name>.md and returns it. Best for 200+ skills.

## 3. Memory — two ways
a) Snapshot injection: at session start, dump SisterMind recall into system_instruction.
b) Live functions: memory_recall(query) / memory_remember(key,value). Gives persistent memory across sessions. Never expose vault secrets.

## 4. Setup steps
1. Get Gemini API key at https://aistudio.google.com/app/apikey — store in vault, never paste in chat.
2. Build ~/nova/gemini-live-bridge/bridge.py (Python, google-genai SDK).
3. Bridge reads key server-side, connects server-to-server, streams 24kHz PCM audio.
4. Test with safe function first (memory_recall), then read_file/run_command behind approval gates.

## Limits
- No direct access to local tools without the bridge executing them.
- Keep API key server-side; ephemeral tokens only for client-to-server.
