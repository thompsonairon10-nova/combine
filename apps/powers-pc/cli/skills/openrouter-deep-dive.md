# OpenRouter Deep Dive (traced live 2026-12-16)

## What it is
Unified API gateway to 400+ models (OpenAI, Anthropic, Meta, DeepSeek, Gemini, Grok, etc.) across multiple inference providers. Founded 2023 by Alex Atallah & Louis Vichy (NYC). Seed $12.5M (a16z), Series A $28M (Menlo), Series B $113M (CapitalG, ~$1.3B valuation, May 2026). ACQUIRED BY STRIPE for $7B+ — deal finalized Oct 2026. Claims 600T monthly tokens, 10M MAU. Started as the backend for 'Window AI'. Nov 2026: dropped several providers for logging user data.

## Core API shape
- Endpoint: POST https://openrouter.ai/api/v1/responses (OpenAI-compatible). Also /chat/completions legacy, plus dedicated endpoints for decisions, embeddings, image gen, TTS (/audio/speech), STT (/audio/transcriptions), video gen (/videos), batch (/batches).
- Auth: Authorization: Bearer <key>. Optional attribution headers HTTP-Referer + X-OpenRouter-Title put your app on leaderboards.
- Model discovery: GET /api/v1/models (add ?output_modalities=decisions|image|transcription|all for non-text).

## Routing (the heart of it)
- Auto Router (openrouter/auto): general-purpose. Narrows model pool via guardrails/ZDR/provider restrictions/BYOK/allowed+excluded lists -> a fast decision model rates 11 aspects of the request (task type, difficulty, speed needs, vision/codebase, etc.) -> policy weighs rating vs live prices, cache status, benchmarks, within your COST TIER -> routes through normal provider routing (health/latency/price) -> carries session signals across turns (model struggling? context cached?).
- Family: auto / auto-code (coding-agent policy: pass rate, completion time, cost-per-solved-task, weighs failed edits heavier) / auto-beta (graduation channel; per-request settings use plugin id auto-beta-router). GOTCHA: each slug only reads settings under ITS plugin id — settings under the sibling id are silently ignored.
- Pareto Router: tiered shortlist of coding models ranked by AA coding percentiles; min_coding_score controls strength tier; Nitro variant ranks by throughput.
- Fusion: multi-model deliberation — panel of experts in parallel (with web search/fetch) + judge model synthesizes consensus/contradictions/blind spots. Priced as SUM of all underlying completions.
- Free Models Router (openrouter/free): random free model selection.
- Router metadata: send X-OpenRouter-Metadata: enabled -> openrouter_metadata.pipeline shows resolved models, candidates, effort, estimated cost, reason for the pick (jev-router stage).

## Billing
Routers bill at the routed model's rate (API pricing shows -1). Fusion = sum of panel + judge calls. BYOK supported, plus Bedrock IAM roles, spend controls, service tiers, response caching, prompt caching.

## Ecosystem
Backend for Claude Code, Cursor, Codex CLI, OpenCode, Hermes Agent, Cline, Goose, Warp, Zed, GitHub Copilot, etc. Official Terraform provider. GitHub org: OpenRouterTeam. Docs index: openrouter.ai/docs/llms.txt.

## How OUR stack uses it (verified locally)
- /Users/aironthompson/NovaCLI/repos/nova/llm_runner.mjs — custom-LLM runner for the ElevenLabs voice agent: reads OpenAI-style chat on stdin, answers via Sister's callLLM (Muse Ember through OpenRouter), forwards tools. HARD-WON LESSON (real debugging): OpenRouter 400s on tool schemas containing null parameters or ElevenLabs-only keys (is_omitted, dynamic_variable) inside properties — that used to fail every custom-LLM turn ('agent not available' 3000 at connect). Fix = sanitizeParams(): whitelist only {type, description, enum, items, properties, required, additionalProperties, format}, coerce missing types to string, drop required entries not in props.
- Nova-Powers files touching OpenRouter: nova-powers-mcp.mjs, nova-powers-ui/fancy-server.mjs, nova-terminal-catalog.mjs, model-catalogs.json (469-model UI catalog in style-h).

## Gotchas worth remembering
1. Strict tool-schema validation — sanitize before sending.
2. auto-beta plugin-id trap (settings silently ignored under wrong id).
3. Provider logging varies per model — some 'Alpha' cloak models log prompts/completions; ZDR settings filter the pool.
4. Routers return 404 if no allowed provider serves a routable model.
5. Check response's `model` field to see which version actually served the request (esp. latest aliases like ~openai/gpt-sol-latest).
