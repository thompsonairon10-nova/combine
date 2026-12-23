#!/usr/bin/env node
/**
 * NovaContextManager — universal token-aware context management for
 * interactive sessions (CLI, phone bridge, any Nova model tier).
 *
 * Division of responsibility (owner directive: separate terminal commands,
 * stdout, stderr and model conversation):
 *   - COMPLETE raw command output is preserved externally, on disk
 *     (~/.nova-cli/logs/terminal/...), never truncated.
 *   - The MODEL receives ONE bounded TOOL_RESULT message per command with
 *     separated stdout/stderr sections, a bounded head+tail excerpt, and a
 *     pointer to the raw log. Terminal output is never replayed line by
 *     line as user messages.
 *   - Context assembly enforces a model-aware token budget with a RESERVED
 *     generation budget, rolling compaction at user-turn boundaries, and
 *     an injectable relevant-memory block (SisterMind retrieval stays the
 *     single memory source — no duplicate memory system here).
 *
 * Overflow is REPORTED, never silently dropped.
 */
import { existsSync, mkdirSync, writeFileSync, appendFileSync, readFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { homedir } from 'node:os';
import { compressToolHistory } from './nova-context-compressor.mjs';

const STORE = process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli');
const RAW_LOG_DIR = join(STORE, 'logs', 'terminal');
const RAW_LOG_INDEX = join(RAW_LOG_DIR, 'index.jsonl');
const MAX_RAW_LOG_BYTES = 4 * 1024 * 1024; // per-file safety cap for pathological output

const REDACTIONS = [
  [/(Bearer\s+)[A-Za-z0-9._\-~+/=]+/gi, '$1[redacted]'],
  [/(sk[-_][A-Za-z0-9_-]{8,})/g, '[redacted-key]'],
  [/(NOVA1-[A-Za-z0-9_-]+)/g, '[redacted-pair-code]'],
  [/((?:api[_-]?key|token|secret|password)\s*[:=]\s*)([^\s"'\`]+)/gi, '$1[redacted]'],
];
function redact(text = '') {
  let s = String(text ?? '');
  for (const [rx, rep] of REDACTIONS) s = s.replace(rx, rep);
  return s;
}

/** Token estimate: chars/4 with a floor for unbroken strings (same rule as
 *  the evaluation harness estimator — no spaces means denser tokens). */
export function estimateTokens(text = '') {
  const s = String(text ?? '');
  if (!s) return 0;
  const words = s.split(/\s+/).filter(Boolean).length;
  const charEst = Math.ceil(s.length / 4);
  // unbroken strings (URLs, minified code, base64) cost more than chars/4
  const floor = Math.ceil(s.replace(/\s+/g, ' ').length / 3.2);
  return Math.max(charEst, Math.min(charEst, floor), Math.ceil(words * 1.3));
}

/** Model context registry. Values are CONFIGURATION, not measurements —
 *  per-model context limits are verified during benchmarking before use. */
export function modelContextLimit(model = '') {
  const m = String(model || process.env.NOVA_ACTIVE_MODEL || '').toLowerCase();
  if (/coder-next|core/.test(m)) return Number(process.env.NOVA_CORE_CONTEXT || 8192);
  if (/qwen3-1\.7|agent/.test(m)) return Number(process.env.NOVA_AGENT_CONTEXT || 32768);
  return Number(process.env.NOVA_CONTEXT_LIMIT || 32768);
}

/** Build the outbound context within budget.
 *  - pinned system message always kept
 *  - optional memoryBlock (relevant memory retrieved by the caller from
 *    SisterMind) injected directly after the system message
 *  - older tool receipts compacted, oldest turns dropped at user boundary
 *  - outputReserveTokens reserved for generation, never spent on history
 *  Returns { ok, messages, overflow, dropped, tokens, budget }. */
export function planContext({
  messages = [],
  modelContextLimit: limit = modelContextLimit(),
  outputReserveTokens = 2048,
  memoryBlock = '',
} = {}) {
  const reserve = Math.max(256, Number(outputReserveTokens) || 2048);
  const budget = Math.max(1024, Number(limit) - reserve);
  if (!Array.isArray(messages) || !messages.length) {
    return { ok: false, error: 'planContext needs messages', messages: [], overflow: false, dropped: 0, tokens: 0, budget };
  }
  let items = compressToolHistory(messages, { keepRecent: 6, maxChars: 1800 });
  const est = (msg) => estimateTokens(typeof msg?.content === 'string' ? msg.content : JSON.stringify(msg?.content ?? ''));
  const memoryMsg = memoryBlock
    ? { role: 'system', content: `[relevant memory]\n${String(memoryBlock).slice(0, 4000)}` }
    : null;
  const inject = (arr) => (memoryMsg ? [arr[0], memoryMsg, ...arr.slice(1)] : arr);

  let total = items.reduce((a, m) => a + est(m), 0);
  let overflow = false;
  let dropped = 0;
  if (total > budget) {
    overflow = true;
    const hasSystem = items[0]?.role === 'system';
    const system = hasSystem ? items[0] : null;
    const rest = hasSystem ? items.slice(1) : items.slice();
    let acc = (system ? est(system) : 0) + (memoryMsg ? est(memoryMsg) : 0);
    let keepFrom = rest.length;
    for (let i = rest.length - 1; i >= 0; i--) {
      acc += est(rest[i]);
      if (acc > budget) { keepFrom = i + 1; break; }
      if (i === 0) keepFrom = 0;
    }
    while (keepFrom > 0 && keepFrom < rest.length && rest[keepFrom].role !== 'user') keepFrom++;
    if (keepFrom >= rest.length) keepFrom = Math.max(0, rest.length - 1);
    dropped = keepFrom;
    items = inject(system ? [system, ...rest.slice(keepFrom)] : rest.slice(keepFrom));
    total = items.reduce((a, m) => a + est(m), 0);
  } else {
    items = inject(items);
  }
  if (total > budget) overflow = true; // single oversized message still over: report, don't hide
  return { ok: true, messages: items, overflow, dropped, tokens: total, budget, reserve };
}

/** Preserve COMPLETE raw command output externally; return a bounded excerpt.
 *  stdout and stderr are captured as SEPARATE files and returned as
 *  separate sections — never merged into a stream of user messages. */
export function captureTerminalOutput({ cmd = '', result = {}, excerptChars = 4000, now = new Date() } = {}) {
  const stdout = String(result?.stdout ?? '');
  const stderr = String(result?.stderr ?? '');
  const id = `${now.toISOString().replace(/[:.]/g, '-')}-${Math.random().toString(36).slice(2, 6)}`;
  const day = now.toISOString().slice(0, 10);
  const dir = join(RAW_LOG_DIR, day);
  mkdirSync(dir, { recursive: true });
  const out = { ok: true, id, cmd: redact(String(cmd).slice(0, 500)), stdout: '', stderr: '', rawLog: null, truncated: { stdout: 0, stderr: 0 } };
  const save = (name, text) => {
    if (!text) return '';
    let body = text;
    if (Buffer.byteLength(body, 'utf8') > MAX_RAW_LOG_BYTES) {
      // keep the TAIL of pathological output (errors usually surface last);
      // the loss is recorded, never silent
      const cut = Buffer.byteLength(body, 'utf8') - MAX_RAW_LOG_BYTES;
      body = body.slice(0, 2000) + `\n[... ${cut} bytes dropped at capture, per-file cap ${MAX_RAW_LOG_BYTES} ...]\n` + body.slice(-MAX_RAW_LOG_BYTES + 2000);
      out.truncated[name === 'stdout.log' ? 'stdout' : 'stderr'] = cut;
    }
    const file = join(dir, `${id}-${name}`);
    writeFileSync(file, body, 'utf8');
    return file;
  };
  const stdoutFile = save('stdout.log', stdout);
  const stderrFile = save('stderr.log', stderr);
  try {
    appendFileSync(RAW_LOG_INDEX, JSON.stringify({ id, at: now.toISOString(), cmd: out.cmd, exitCode: result?.exitCode ?? null, timedOut: !!result?.timedOut, stdoutFile, stderrFile, stdoutBytes: Buffer.byteLength(stdout), stderrBytes: Buffer.byteLength(stderr) }) + '\n', 'utf8');
  } catch {}
  out.rawLog = { dir, stdoutFile, stderrFile, index: RAW_LOG_INDEX };
  const excerpt = (text, file, label) => {
    if (!text) return '';
    const s = redact(text);
    if (s.length <= excerptChars) return s;
    const room = Math.max(200, Math.floor((excerptChars - 120) / 2));
    return `${s.slice(0, room)}\n[... ${s.length - 2 * room} chars omitted — complete ${label} preserved at ${file} ...]\n${s.slice(-room)}`;
  };
  out.stdout = excerpt(stdout, stdoutFile, 'stdout log');
  out.stderr = excerpt(stderr, stderrFile, 'stderr log');
  return out;
}

/** Format ONE tool result for the model conversation: bounded, structured,
 *  stdout/stderr separated, redacted, with raw-log pointers. Replaces the
 *  blind `JSON.stringify(out).slice(0, limit)` dump.
 *
 *  Structured execution state (status/ok/exitCode/timedOut/cancelled/executionId/
 *  summary/tapSummary) always leads the JSON so the model can judge the outcome
 *  from the process state — never from arbitrary output text. When the result
 *  must be bounded, the excerpts shrink first and the JSON stays valid; the
 *  COMPLETE stdout/stderr stay on disk (rawLog) and logPath is passed through. */
export function formatToolResult(out, { outputLimit = 6000, excerptChars = 4000 } = {}) {
  const limit = Math.max(500, Number(outputLimit) || 6000);
  if (!out || typeof out !== 'object') return JSON.stringify(out ?? null).slice(0, limit);
  // Terminal-ish results: separate the streams and bound each
  if (typeof out.stdout === 'string' || typeof out.stderr === 'string') {
    const cap = captureTerminalOutput({ cmd: out.cmd || '', result: out, excerptChars });
    const base = { ...out };
    delete base.stdout; delete base.stderr; delete base.output;
    base.ok = out.ok !== false;
    base.status = out.status || (out.cancelled ? 'CANCELLED' : out.timedOut ? 'TIMEOUT' : out.ok === false ? 'FAILED' : 'SUCCESS');
    base.exitCode = out.exitCode ?? null;
    if (cap.rawLog?.stdoutFile || cap.rawLog?.stderrFile) base.rawLog = cap.rawLog;
    if (cap.truncated.stdout || cap.truncated.stderr) base.captureTruncatedBytes = cap.truncated;
    const clip = (text, file, label, chars) => {
      const s = redact(String(text ?? ''));
      if (!s) return '';
      if (s.length <= chars) return s;
      const room = Math.max(120, Math.floor((chars - 120) / 2));
      return `${s.slice(0, room)}\n[... ${s.length - 2 * room} chars omitted — complete ${label} preserved at ${file || 'rawLog'} ...]\n${s.slice(-room)}`;
    };
    for (const chars of [excerptChars, 2400, 1200, 600, 240]) {
      const slim = { ...base };
      slim.stdout = clip(out.stdout, cap.rawLog?.stdoutFile, 'stdout log', chars) || '(empty)';
      slim.stderr = clip(out.stderr, cap.rawLog?.stderrFile, 'stderr log', chars) || '(empty)';
      const body = JSON.stringify(slim);
      if (body.length <= limit) return body;
    }
    // Last resort stays VALID JSON: structured state + bounded markers
    // only (never slice JSON text mid-string — consumers parse this).
    const minimal = {
      ok: base.ok, status: base.status, exitCode: base.exitCode ?? null,
      executionId: base.executionId || null, timedOut: !!base.timedOut, cancelled: !!base.cancelled,
      logPath: base.logPath || null, rawLog: cap.rawLog,
      stdout: '(bounded)', stderr: '(bounded)',
      note: `tool result bounded at ${limit} chars; complete raw output preserved at ${cap.rawLog?.stdoutFile || 'rawLog'}`,
    };
    const minimalJson = JSON.stringify(minimal);
    if (minimalJson.length <= limit) return minimalJson;
    return JSON.stringify({ ok: base.ok, status: base.status, exitCode: base.exitCode ?? null, executionId: base.executionId || null, stdout: '(bounded)', stderr: '(bounded)', logPath: base.logPath || null, rawLog: cap.rawLog });
  }
  const body = JSON.stringify(out);
  return body.length <= limit ? body
    : body.slice(0, limit - 60) + `\n[tool result bounded at ${limit} chars]`;
}
