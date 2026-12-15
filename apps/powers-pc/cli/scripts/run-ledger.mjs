#!/usr/bin/env node
// Live run ledger: append-only log of every tool/run with timestamp, exit, hash.
import { appendFileSync, mkdirSync, readFileSync, existsSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { join } from 'node:path';
const dir = process.env.NOVA_LEDGER_DIR || join(process.env.HOME, '.nova-cli', 'ledger');
mkdirSync(dir, { recursive: true });
const file = join(dir, 'runs.jsonl');
export function logRun({ cmd, exitCode, durationMs, output = '' }) {
  const entry = { ts: new Date().toISOString(), cmd: String(cmd).slice(0, 300), exitCode, durationMs, hash: createHash('sha256').update(String(output)).digest('hex').slice(0, 16), outLen: String(output).length };
  appendFileSync(file, JSON.stringify(entry) + '\n');
  return entry;
}
export function readLedger(limit = 50) {
  if (!existsSync(file)) return [];
  return readFileSync(file, 'utf8').trim().split('\n').filter(Boolean).slice(-limit).map(l => { try { return JSON.parse(l); } catch { return null; } }).filter(Boolean);
}
if (import.meta.url === `file://${process.argv[1]}`) {
  const n = Number(process.argv[2] || 50);
  console.log(JSON.stringify(readLedger(n), null, 2));
}
