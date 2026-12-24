#!/usr/bin/env node
/**
 * Custom-LLM runner for the ElevenLabs voice agent: reads an OpenAI-style
 * chat request {messages, tools, max_tokens} on stdin and answers through
 * Sister's own callLLM (Nova-Powers-CLI) with her configured model
 * (Muse Ember). Tools are forwarded so ElevenLabs tool orchestration
 * (client + webhook tools) keeps working on the Muse brain.
 * Output: one JSON line {text, toolCalls, model}.
 */
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { pathToFileURL } from 'node:url';

const raw = readFileSync(0, 'utf8');
let req;
try { req = JSON.parse(raw || '{}'); } catch { console.log(JSON.stringify({ error: 'invalid JSON' })); process.exit(0); }

const messages = Array.isArray(req.messages) ? req.messages : [];
const maxTokens = Math.max(64, Math.min(2000, Number(req.max_tokens || req.maxTokens || 700) || 700));

// Sanitize ElevenLabs tool definitions into strict OpenAI shape for
// OpenRouter: some tools (webhooks) arrive with null parameters or
// ElevenLabs-only keys (is_omitted, dynamic_variable, ...) inside
// properties — OpenRouter 400s on those, which used to fail every
// custom-LLM turn ("agent not available" 3000 at connect).
function sanitizeParams(p) {
  if (!p || typeof p !== 'object' || Array.isArray(p)) return { type: 'object', properties: {} };
  const props = {};
  const srcProps = (p.properties && typeof p.properties === 'object') ? p.properties : {};
  for (const [k, v] of Object.entries(srcProps)) {
    if (!v || typeof v !== 'object') { props[k] = { type: 'string' }; continue; }
    const clean = {};
    for (const key of ['type', 'description', 'enum', 'items', 'properties', 'required', 'additionalProperties', 'format']) {
      if (v[key] !== undefined) clean[key] = v[key];
    }
    if (!clean.type) clean.type = 'string';
    if (clean.type === 'object' && !clean.properties) clean.properties = {};
    props[k] = clean;
  }
  return { type: 'object', properties: props, ...(Array.isArray(p.required) ? { required: p.required.filter(r => r in props) } : {}) };
}
function sanitizeTools(list) {
  if (!Array.isArray(list) || !list.length) return undefined;
  const out = [];
  for (const t of list) {
    const fn = t?.function || t;
    if (!fn?.name) continue;
    out.push({ type: 'function', function: { name: String(fn.name), description: String(fn.description || ''), parameters: sanitizeParams(fn.parameters) } });
  }
  return out.length ? out : undefined;
}
const tools = sanitizeTools(req.tools);

const entry = join(homedir(), 'Nova-Powers-CLI', 'nova-powers.mjs');
const { callLLM, providerStatus } = await import(pathToFileURL(entry).href);
const model = (() => { try { return providerStatus?.().model || ''; } catch { return ''; } })();

async function attempt(useTools) {
  const out = await callLLM(messages, maxTokens, { tools: useTools });
  if (typeof out === 'string') return { text: out, toolCalls: [] };
  return { text: String(out?.text || ''), toolCalls: out?.toolCalls || [] };
}

try {
  let res;
  try {
    res = await attempt(tools);
  } catch (e) {
    // Last-resort: if the provider still rejects the tool payload, answer
    // without tools rather than failing the whole voice turn.
    if (!tools) throw e;
    console.error(`[llm_runner] tools attempt failed (${String(e?.message || e).slice(0, 160)}) — retrying without tools`);
    res = await attempt(undefined);
    res.degradedNoTools = true;
  }
  console.log(JSON.stringify({ ...res, model }));
} catch (e) {
  console.log(JSON.stringify({ error: String(e?.message || e).slice(0, 500), model }));
}
