// Regression tests: run_command structured execution state + result classification.
// Covers: successful TAP output, genuine test failures, mixed stdout/stderr,
// truncated output with complete raw logs, long-running commands (duplicate
// suppression), timeouts, cancellation, and the retry-controller descriptions.
// Isolated in a temp HOME; no network, no services.
import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, readFileSync, existsSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HOME = mkdtempSync(join(tmpdir(), 'nova-runcommand-'));
process.env.HOME = HOME;
process.env.USERPROFILE = HOME;
process.env.NOVA_LINK_HOME = join(HOME, '.nova-cli');

const { SisterTools, parseTapSummary, summarizeRunOutput } = await import('../nova-tools.mjs');
const { formatToolResult } = await import('../nova-context-manager.mjs');
const { createRecoveryTracker, noteAttempt, checkRecoveryAttempt, describeResultFailure, recoveryBlockerText } = await import('../nova-recovery.mjs');

const REPO = fileURLToPath(new URL('..', import.meta.url));
test.after(() => { try { rmSync(HOME, { recursive: true, force: true }); } catch {} });

test('successful TAP output: SUCCESS from exit code 0, final TAP summary parsed, full log kept', async () => {
  const r = await SisterTools.run_command('node --test tests/recovery.test.mjs', { cwd: REPO, timeout: 60000 });
  assert.equal(r.status, 'SUCCESS');
  assert.equal(r.ok, true);
  assert.equal(r.exitCode, 0);
  assert.equal(r.timedOut, false);
  assert.equal(r.cancelled, false);
  assert.ok(r.executionId && /^exec-/.test(r.executionId));
  assert.equal(r.outputKind, 'tap');
  assert.equal(r.tapSummary.complete, true);
  assert.equal(r.tapSummary.fail, 0);
  assert.ok(r.tapSummary.pass >= 1);
  assert.match(r.summary, /^TAP tests=\d+ pass=\d+ fail=0/);
  assert.ok(r.logPath && existsSync(r.logPath), 'complete run log persists on disk');
  const log = readFileSync(r.logPath, 'utf8');
  assert.match(log, /status: SUCCESS/);
  assert.match(log, /exit: 0/);
});

test('genuine test failure: FAILED from non-zero exit, TAP fail count in summary', async () => {
  const failTest = join(HOME, 'failing.test.mjs');
  writeFileSync(failTest, "import test from 'node:test'; import assert from 'node:assert/strict'; test('deliberately fails', () => { assert.equal(1, 2); });\n");
  const r = await SisterTools.run_command(`node --test ${JSON.stringify(failTest)}`, { timeout: 30000 });
  assert.equal(r.status, 'FAILED');
  assert.equal(r.ok, false);
  assert.equal(r.exitCode, 1);
  assert.equal(r.timedOut, false);
  assert.equal(r.outputKind, 'tap');
  assert.equal(r.tapSummary.complete, true);
  assert.ok(r.tapSummary.fail >= 1);
  assert.match(r.error, /exit code 1/);
});

test('an individual TAP "ok 9" line never makes a failed run a success', async () => {
  // Prints TAP-looking "ok 9" lines but exits 1 -> FAILED (exit code decides).
  const r = await SisterTools.run_command("printf 'TAP version 13\\nok 9 - individual test passed\\n'; exit 1", { timeout: 5000 });
  assert.equal(r.status, 'FAILED');
  assert.equal(r.ok, false);
  assert.equal(r.exitCode, 1);
  assert.equal(r.tapSummary.complete, false, 'individual ok lines are not a final TAP summary');

  // Same ok output, then hangs past the timeout -> TIMEOUT, never SUCCESS.
  const t = await SisterTools.run_command("printf 'TAP version 13\\nok 9 - individual test passed\\n'; sleep 4", { timeout: 400 });
  assert.equal(t.status, 'TIMEOUT');
  assert.equal(t.ok, false);
  assert.equal(t.timedOut, true);
  assert.equal(t.tapSummary.complete, false);
});

test('mixed stdout/stderr with exit 0 is SUCCESS; arbitrary "failed:" text in stdout is not a failure', async () => {
  const r = await SisterTools.run_command("printf 'stdout-line\\n'; printf 'stderr-line\\n' >&2; exit 0", { timeout: 5000 });
  assert.equal(r.status, 'SUCCESS');
  assert.equal(r.ok, true);
  assert.equal(r.exitCode, 0);
  assert.match(r.stdout, /stdout-line/);
  assert.doesNotMatch(r.stdout, /stderr-line/);
  assert.match(r.stderr, /stderr-line/);

  const noisy = await SisterTools.run_command("printf 'note: sub-task failed: retried and recovered\\n'; exit 0", { timeout: 5000 });
  assert.equal(noisy.status, 'SUCCESS');
  assert.equal(noisy.ok, true);
  assert.equal(noisy.stderr, '');
});

test('truncated chat output: bounded valid JSON, structured state first, COMPLETE raw log on disk', async () => {
  const big = await SisterTools.run_command(`node -e "process.stdout.write('A'.repeat(20000))"`, { timeout: 15000 });
  assert.equal(big.status, 'SUCCESS');
  assert.equal(big.stdout.length, 20000);

  const formatted = formatToolResult(big, { outputLimit: 4000, excerptChars: 3000 });
  assert.ok(formatted.length <= 4000, `bounded length was ${formatted.length}`);
  let parsed;
  try { parsed = JSON.parse(formatted); } catch (e) { assert.fail('bounded tool result must remain valid JSON: ' + e.message); }
  assert.equal(parsed.status, 'SUCCESS');
  assert.equal(parsed.ok, true);
  assert.equal(parsed.exitCode, 0);
  assert.equal(parsed.executionId, big.executionId);
  assert.ok(parsed.rawLog?.stdoutFile && existsSync(parsed.rawLog.stdoutFile), 'raw stdout file exists');
  assert.equal(readFileSync(parsed.rawLog.stdoutFile, 'utf8').length, 20000, 'raw log is complete, not truncated');
  assert.ok(parsed.logPath && existsSync(parsed.logPath));
  assert.match(parsed.stdout, /chars omitted — complete stdout log preserved at/);
});

test('long-running command: a duplicate while RUNNING is never launched; the original finishes SUCCESS', async () => {
  const cmd = `node -e "setTimeout(() => console.log('long-finished'), 700)"`;
  const first = SisterTools.run_command(cmd, { timeout: 8000 });
  await new Promise((r) => setTimeout(r, 150));
  const dup = await SisterTools.run_command(cmd, { timeout: 8000 });
  assert.equal(dup.status, 'RUNNING');
  assert.equal(dup.running, true);
  assert.equal(dup.duplicate, true);
  assert.equal(dup.ok, false);
  assert.ok(dup.executionId, 'duplicate points at the running execution id');
  const original = await first;
  assert.equal(original.status, 'SUCCESS');
  assert.match(original.stdout, /long-finished/);
  assert.equal(dup.executionId, original.executionId);
});

test('a successful command is not retried; force:true re-runs deliberately', async () => {
  const cmd = `node -e "console.log('succeeded-once')"`;
  const first = await SisterTools.run_command(cmd, { timeout: 5000 });
  assert.equal(first.status, 'SUCCESS');
  const again = await SisterTools.run_command(cmd, { timeout: 5000 });
  assert.equal(again.status, 'SUCCESS');
  assert.equal(again.reused, true);
  assert.equal(again.executionId, first.executionId);
  assert.match(again.note || '', /already SUCCEEDED/);
  const forced = await SisterTools.run_command(cmd, { timeout: 5000, force: true });
  assert.equal(forced.status, 'SUCCESS');
  assert.equal(forced.reused, undefined);
  assert.notEqual(forced.executionId, first.executionId);
});

test('timeout: TIMEOUT with null exit code, SIGTERM and a real "timed out" error (not "Command failed")', async () => {
  const r = await SisterTools.run_command('sleep 3', { timeout: 400 });
  assert.equal(r.status, 'TIMEOUT');
  assert.equal(r.ok, false);
  assert.equal(r.timedOut, true);
  assert.equal(r.cancelled, false);
  assert.equal(r.exitCode, null);
  assert.equal(r.signal, 'SIGTERM');
  assert.match(r.error, /Command timed out after 400 ms and was killed \(SIGTERM\)/);
});

test('a command whose NAME contains "timeout" and exits 127 is FAILED, never TIMEOUT', async () => {
  const r = await SisterTools.run_command('nonexistent-timeout-tool-xyz hello', { timeout: 5000 });
  assert.equal(r.status, 'FAILED');
  assert.equal(r.ok, false);
  assert.equal(r.timedOut, false, 'the word timeout in the command text must not set timedOut');
  assert.equal(r.exitCode, 127);
  assert.match(r.error, /exit code 127/);
});

test('cancellation: CANCELLED via the abort signal, distinct from TIMEOUT', async () => {
  const ac = new AbortController();
  setTimeout(() => ac.abort(), 200);
  const r = await SisterTools.run_command('sleep 5', { timeout: 10000, signal: ac.signal });
  assert.equal(r.status, 'CANCELLED');
  assert.equal(r.ok, false);
  assert.equal(r.cancelled, true);
  assert.equal(r.timedOut, false);
  assert.equal(r.exitCode, null);
  assert.equal(r.error, 'Command cancelled.');
});

test('killed by an external signal is FAILED with the signal, not TIMEOUT', { skip: process.platform === 'win32' }, async () => {
  const r = await SisterTools.run_command('kill -TERM $$', { timeout: 5000 });
  assert.equal(r.status, 'FAILED');
  assert.equal(r.timedOut, false);
  assert.equal(r.signal, 'SIGTERM');
});

test('summaries: TAP (complete + incomplete), JSON, compiler and plain text', () => {
  const complete = parseTapSummary('TAP version 13\nok 1 - a\nok 2 - b\n# tests 2\n# pass 2\n# fail 0\n');
  assert.equal(complete.complete, true);
  assert.equal(complete.tests, 2);
  assert.equal(complete.pass, 2);
  assert.equal(complete.fail, 0);
  const spec = parseTapSummary('✔ a (1ms)\n✔ b (1ms)\nℹ tests 2\nℹ pass 2\nℹ fail 0\n');
  assert.equal(spec.complete, true);
  assert.equal(spec.tests, 2);
  assert.equal(spec.pass, 2);
  assert.equal(spec.fail, 0);
  const specColored = parseTapSummary('\u001b[32m✔ a (1ms)\u001b[39m\n\u001b[34mℹ tests 1\u001b[39m\n\u001b[34mℹ pass 1\u001b[39m\n\u001b[34mℹ fail 0\u001b[39m\n');
  assert.equal(specColored.complete, true);
  assert.equal(specColored.pass, 1);
  const partial = parseTapSummary('TAP version 13\nok 1 - a\nok 9 - b\n');
  assert.equal(partial.complete, false);
  assert.equal(partial.okLines, 2);
  assert.equal(summarizeRunOutput({ status: 'SUCCESS', stdout: '{"ok":true,"items":[1]}' }).outputKind, 'json');
  assert.equal(summarizeRunOutput({ status: 'FAILED', stderr: 'src/app.ts:12:5: error TS2304: Cannot find name' }).outputKind, 'compiler');
  assert.equal(summarizeRunOutput({ status: 'SUCCESS', stdout: 'hello world' }).outputKind, 'text');
});

test('recovery: failure text comes from structured state (status/exit/error), never raw TAP output', async () => {
  // Reproduces the observed failure text: TAP stdout with "ok 9"/"type: 'test'".
  const tapBody = "type: 'test'\n  ...\n# Subtest: pipeline: hallucination guard...\nok 9 - pipeline: hallucination guard drops short noise, keeps control words\n  ---\n  duration_ms: 1.4\n  type: 'test'";
  const timeoutResult = { ok: false, status: 'TIMEOUT', timedOut: true, exitCode: null, signal: 'SIGTERM', durationMs: 120015, error: 'Command timed out after 120000 ms and was killed (SIGTERM).', output: tapBody, stdout: tapBody, stderr: '', logPath: '/tmp/run-timeout.log' };
  const exit127 = { ok: false, status: 'FAILED', timedOut: false, exitCode: 127, error: 'Command failed with exit code 127: zsh:1: command not found: timeout', output: tapBody, stdout: tapBody, stderr: 'zsh:1: command not found: timeout', logPath: '/tmp/run-127.log' };

  const desc = describeResultFailure(timeoutResult);
  assert.match(desc, /^TIMEOUT · Command timed out after 120000 ms/);
  assert.doesNotMatch(desc, /ok 9|type: 'test'/);
  assert.match(describeResultFailure(exit127), /^FAILED · exit 127 · Command failed with exit code 127/);
  assert.doesNotMatch(describeResultFailure(exit127), /ok 9|type: 'test'/);

  const t = createRecoveryTracker();
  const a1 = noteAttempt(t, { tool: 'debug_run', cmd: 'npm test' }, timeoutResult);
  assert.equal(a1.action, 'continue');
  assert.doesNotMatch(a1.error, /ok 9/);
  const a2 = noteAttempt(t, { tool: 'run_command', cmd: 'timeout 35s node --test' }, exit127);
  assert.equal(a2.action, 'switch');
  assert.doesNotMatch(a2.error, /ok 9/);
  // After two genuine failures the same method must switch; inspection stays available.
  assert.equal(checkRecoveryAttempt(t, { tool: 'run_command', cmd: 'anything' }).allowed, false);
  assert.equal(checkRecoveryAttempt(t, { tool: 'read_file', path: 'x' }).allowed, true);
  // The final blocker line is structured — never a TAP body.
  const t2 = createRecoveryTracker();
  noteAttempt(t2, { tool: 'run_command', cmd: 'a' }, timeoutResult);
  noteAttempt(t2, { tool: 'run_command', cmd: 'b' }, timeoutResult);
  noteAttempt(t2, { tool: 'read_file' }, { ok: false, error: 'nope' }).action;
  const blocked = noteAttempt(t2, { tool: 'read_file' }, { ok: false, error: 'nope' });
  assert.equal(blocked.action, 'block');
  assert.match(blocked.message, /last attempt using read_file failed: nope/);
  assert.doesNotMatch(blocked.message, /ok 9|type: 'test'/);
  assert.doesNotMatch(recoveryBlockerText('run_command', describeResultFailure(timeoutResult)), /ok 9|type: 'test'/);
});

test('recovery: RUNNING and CANCELLED results are exempt (not genuine failures)', () => {
  const t = createRecoveryTracker();
  const running = noteAttempt(t, { tool: 'run_command', cmd: 'sleep 9' }, { ok: false, status: 'RUNNING', running: true, duplicate: true, error: 'Already RUNNING' });
  assert.equal(running.action, 'exempt');
  const cancelled = noteAttempt(t, { tool: 'run_command', cmd: 'sleep 5' }, { ok: false, status: 'CANCELLED', cancelled: true, error: 'Command cancelled.' });
  assert.equal(cancelled.action, 'exempt');
  assert.equal(t.failures, 0);
  assert.equal(checkRecoveryAttempt(t, { tool: 'run_command', cmd: 'sleep 9' }).allowed, true);
});

test('output beyond the buffer limit is FAILED with an honest limit error, never TIMEOUT', async () => {
  const script = join(HOME, 'bigout.mjs');
  writeFileSync(script, 'process.stdout.write("x".repeat(20_000_000));\n');
  const r = await SisterTools.run_command(`node ${JSON.stringify(script)}`, { timeout: 60000 });
  assert.equal(r.status, 'FAILED');
  assert.equal(r.ok, false);
  assert.equal(r.timedOut, false, 'buffer-limit kill must not be misclassified as TIMEOUT');
  assert.match(r.error, /output exceeded the 16777216 byte limit/);
  assert.ok(r.logPath && existsSync(r.logPath), 'partial log preserved on disk');
  assert.equal(r.stdout.length, 16777216, 'stdout kept is exactly the buffer limit');
});

test('work tracking: a RUNNING duplicate does not poison the failure set', async () => {
  const { workSession } = await import('../nova-work.mjs');
  const store = join(HOME, 'work-store');
  const ws = workSession('fix the thing', REPO, store);
  ws.observe({ tool: 'write_file', path: join(REPO, 'x.mjs'), content: 'x' }, { ok: true }, 1);
  const dup = ws.observe(
    { tool: 'debug_run', cmd: 'node --test x.test.mjs' },
    { ok: false, status: 'RUNNING', running: true, duplicate: true, exitCode: null, timedOut: false, cancelled: false, output: '', error: 'Already RUNNING' },
    2,
  );
  assert.equal(dup.unresolved, 0, 'RUNNING duplicate must not register as an unresolved failure');
  const pass = ws.observe(
    { tool: 'debug_run', cmd: 'node --test x.test.mjs' },
    { ok: true, status: 'SUCCESS', exitCode: 0, timedOut: false, cancelled: false, output: 'ok 1 - x' },
    3,
  );
  assert.equal(pass.unresolved, 0);
  assert.equal(pass.proven, true, 'successful check after edit proves completion');
});

test('formatToolResult last-resort bounding stays valid JSON with structured state', () => {
  const out = {
    ok: true, status: 'SUCCESS', exitCode: 0, timedOut: false, cancelled: false,
    executionId: 'exec-bound-test', cmd: 'x'.repeat(5000), cwd: REPO, shell: 'zsh',
    stdout: 'y'.repeat(20000), stderr: '', output: 'y'.repeat(20000),
    durationMs: 10, logPath: '/tmp/run-bound.log', summary: 'Plain output', outputKind: 'text',
  };
  const formatted = formatToolResult(out, { outputLimit: 500, excerptChars: 4000 });
  const parsed = JSON.parse(formatted); // must not throw: never slice JSON text
  assert.equal(parsed.status, 'SUCCESS');
  assert.equal(parsed.ok, true);
  assert.equal(parsed.stdout, '(bounded)');
});
