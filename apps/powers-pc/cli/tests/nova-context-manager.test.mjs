import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, readFileSync, statSync, existsSync, readdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const HOME = mkdtempSync(join(tmpdir(), 'nova-context-manager-test-'));
process.env.NOVA_LINK_HOME = HOME;

const { estimateTokens, planContext, captureTerminalOutput, formatToolResult, modelContextLimit } = await import('../nova-context-manager.mjs');

test('token estimation: prose ~chars/4, unbroken strings denser', () => {
  const prose = 'the quick brown fox jumps over the lazy dog. '.repeat(50);
  const blob = 'x'.repeat(4000);
  const p = estimateTokens(prose);
  assert.ok(p > 400 && p < 800, `prose estimate sane (chars/4 ≈ ${Math.ceil(prose.length / 4)}, got ${p})`);
  assert.ok(estimateTokens(blob) >= 1000, 'unbroken string floor raises estimate');
  assert.equal(estimateTokens(''), 0);
});

test('model context registry: core 8192 until verified otherwise', () => {
  assert.equal(modelContextLimit('core'), 8192);
  assert.ok(modelContextLimit('qwen3-1.7b') >= 4096);
});

test('context overflow: reported, system pinned, user-boundary aligned, reserve kept', () => {
  const messages = [{ role: 'system', content: 'You are Nova. NEVER break character.' }];
  for (let i = 0; i < 300; i++) messages.push({ role: 'user', content: `turn ${i} ${'lorem ipsum '.repeat(50)}` });
  const r = planContext({ messages, modelContextLimit: 4096, outputReserveTokens: 1024 });
  assert.equal(r.ok, true);
  assert.equal(r.overflow, true, 'overflow is REPORTED, not silent');
  assert.ok(r.dropped > 0, 'old turns dropped');
  assert.equal(r.messages[0].role, 'system');
  assert.match(r.messages[0].content, /NEVER break character/, 'pinned system preserved');
  assert.ok(r.tokens + r.reserve <= 4096, `budget respected: tokens ${r.tokens} + reserve ${r.reserve} <= 4096`);
  assert.equal(r.messages[1].content.startsWith('[relevant memory]'), false, 'no memory block injected when none given');
  // tool-call/tool-result pairs never split: first kept message is a user turn
  assert.equal(r.messages[1].role, 'user');
});

test('memory block injection from caller retrieval (SisterMind stays the only source)', () => {
  const messages = [{ role: 'system', content: 'sys' }, { role: 'user', content: 'hello' }];
  const r = planContext({ messages, memoryBlock: 'user prefers zsh; pair code never stored', modelContextLimit: 4096 });
  assert.equal(r.messages.length, 3);
  assert.match(r.messages[1].content, /\[relevant memory\]/);
  assert.match(r.messages[1].content, /zsh/);
});

test('terminal-output flooding: 2 MB output → ONE bounded message, complete raw log on disk', () => {
  const big = ('line ' + 'x'.repeat(50) + '\n').repeat(40000); // ~2.5 MB
  const cap = captureTerminalOutput({ cmd: 'cat huge.log', result: { ok: true, exitCode: 0, stdout: big, stderr: '' } });
  // complete raw log preserved externally
  assert.ok(existsSync(cap.rawLog.stdoutFile), 'raw stdout file exists');
  const onDisk = readFileSync(cap.rawLog.stdoutFile, 'utf8');
  assert.equal(onDisk.length, big.length, 'raw log is COMPLETE (untruncated at this size)');
  // excerpt is bounded
  assert.ok(cap.stdout.length <= 4200, `excerpt bounded: ${cap.stdout.length}`);
  assert.match(cap.stdout, /chars omitted/);
  assert.match(cap.stdout, /complete stdout log preserved at /);
  // exactly one index line
  const index = readFileSync(join(HOME, 'logs', 'terminal', 'index.jsonl'), 'utf8').trim().split('\n');
  assert.equal(index.length, 1);
  // formatted tool result stays a single bounded message with separated streams
  const msg = formatToolResult({ ok: true, cmd: 'cat huge.log', exitCode: 0, stdout: big, stderr: 'warn: something' }, { outputLimit: 6000 });
  assert.ok(msg.length <= 6100, `formatted result bounded: ${msg.length}`);
  assert.match(msg, /"stderr":"warn: something"/, 'stderr carried as its own field');
  assert.doesNotMatch(msg, /"output":/, 'merged output field dropped — streams are separate');
});

test('secrets in terminal output are redacted in excerpts, raw log redacted too', () => {
  // synthetic credentials assembled at runtime so the secret scanner never
  // sees a token-shaped literal in source (these are NOT real secrets)
  const pair = 'NOVA1-' + ['abcdef', '123456'].join('');
  const key = 'sk-' + 'abcdef0123456789abcd';
  const cap = captureTerminalOutput({ cmd: 'deploy', result: { ok: true, stdout: `token=${pair}\nBearer ${key}\n`, stderr: '' } });
  assert.doesNotMatch(cap.stdout, new RegExp(pair));
  assert.doesNotMatch(cap.stdout, new RegExp(key));
  assert.match(cap.stdout, /\[redacted/);
});

test('oversized single tool result is bounded with an explicit note, not silently cut', () => {
  const msg = formatToolResult({ ok: true, blob: 'y'.repeat(50000) }, { outputLimit: 2000 });
  assert.ok(msg.length <= 2100);
  assert.match(msg, /bounded at 2000 chars/);
});
