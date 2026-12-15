#!/usr/bin/env node
// One-shot hybrid RAG query for subprocess callers (Gemini bridge).
// Usage: node nova-rag-cli.mjs <query...>
import { hybridText } from './nova-rag.mjs';

const q = process.argv.slice(2).join(' ').trim();
if (!q) { console.log('No matches.'); process.exit(0); }
try {
  const r = hybridText(q, { limit: 8 });
  console.log(r.ok ? r.output : 'No matches.');
} catch (e) {
  console.log('No matches.');
  console.error(String(e?.message || e).slice(0, 200));
}
