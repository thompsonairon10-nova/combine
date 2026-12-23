import test from 'node:test';
import assert from 'node:assert/strict';
import {
  parseActionJson,
  parseNativeToolArguments,
  parseActionMatches,
  salvageActionJson,
  diagnoseJsonError,
  validateAction,
} from '../nova-action-parse.mjs';

test('strict valid action parses without repair', () => {
  const r = parseActionJson('{"tool":"read_file","path":"/tmp/x.txt"}');
  assert.equal(r.ok, true);
  assert.equal(r.repair, 'strict');
  assert.equal(r.act.tool, 'read_file');
});

test('unescaped newline inside string is repaired preserving meaning', () => {
  const raw = '{"tool":"write_file","path":"/tmp/x.txt","content":"line1\nline2"}';
  const r = parseActionJson(raw);
  assert.equal(r.ok, true, JSON.stringify(r));
  assert.equal(r.act.content, 'line1\nline2');
  assert.equal(r.repair, 'control-escaped');
});

test('unescaped tab inside string is repaired preserving meaning', () => {
  const raw = '{"tool":"run_command","cmd":"echo a\tb"}';
  const r = parseActionJson(raw);
  assert.equal(r.ok, true);
  assert.equal(r.act.cmd, 'echo a\tb');
});

test('other raw control characters inside strings are \\u-escaped preserving meaning', () => {
  const raw = '{"tool":"write_file","path":"/tmp/x","content":"a\u0001b\u000bc\u001fd"}';
  const r = parseActionJson(raw);
  assert.equal(r.ok, true, JSON.stringify(r));
  assert.equal(r.act.content, 'a\u0001b\u000bc\u001fd');
});

test('already-valid escaped controls are unchanged (strict)', () => {
  const raw = '{"tool":"write_file","path":"/tmp/x","content":"a\\nb\\tc\\u0041"}';
  const r = parseActionJson(raw);
  assert.equal(r.ok, true);
  assert.equal(r.repair, 'strict');
  assert.equal(r.act.content, 'a\nb\tcA');
});

test('invalid backslash escape (Windows path) is repaired preserving literal backslash', () => {
  // \T and \d are not valid JSON escapes, so the backslashes can only
  // have been meant literally. (Valid escapes like \f \n \t keep JSON
  // semantics by design — reinterpreting them would silently change
  // argument meaning; the recovery prompt tells models to double them.)
  const raw = '{"tool":"read_file","path":"C:\\Temp\\data.bin"}';
  const r = parseActionJson(raw);
  assert.equal(r.ok, true, JSON.stringify(r));
  assert.equal(r.act.path, 'C:\\Temp\\data.bin');
});

test('truncated closed-fence action fails as truncated without executing', () => {
  const r = parseActionJson('{"tool":"read_file","path":"/tmp/x');
  assert.equal(r.ok, false);
  assert.equal(r.kind, 'truncated');
  assert.ok(r.diagnostic && typeof r.diagnostic.position === 'number');
});

test('salvage closes a genuinely truncated open-fence action only when allowed', () => {
  const act = salvageActionJson('{"tool":"read_file","path":"/tmp/x');
  assert.deepEqual(act, { tool: 'read_file', path: '/tmp/x' });
});

test('schema failures are classified, not executed', () => {
  for (const raw of ['{"tool":123}', '["read_file"]', '{"path":"/tmp/x"}', '{"tool":""}', 'null']) {
    const r = parseActionJson(raw);
    assert.equal(r.ok, false, raw);
    assert.equal(r.kind, 'schema', raw);
  }
});

test('validateAction rejects non-objects and missing tool', () => {
  assert.equal(validateAction({ tool: 'read_file' }).ok, true);
  assert.equal(validateAction(null).ok, false);
  assert.equal(validateAction({}).ok, false);
  assert.equal(validateAction({ tool: '  ' }).ok, false);
});

test('diagnoseJsonError reports position and char codes without content leakage', () => {
  const raw = '{"tool":"write_file","content":"SECRET-CONTENT\nnext"}';
  let err;
  try { JSON.parse(raw); } catch (e) { err = e; }
  const d = diagnoseJsonError(raw, err);
  assert.equal(typeof d.position, 'number');
  assert.equal(d.charCode, 10);
  assert.ok(Array.isArray(d.contextCodes));
  assert.ok(!JSON.stringify(d).includes('SECRET-CONTENT'));
});

test('native tool arguments: valid, control-repaired, truncated, and garbage', () => {
  assert.deepEqual(parseNativeToolArguments('{"path":"/tmp/x"}'), { ok: true, args: { path: '/tmp/x' }, repair: 'strict' });
  const broken = parseNativeToolArguments('{"cmd":"echo a\nb"}');
  assert.equal(broken.ok, true);
  assert.equal(broken.args.cmd, 'echo a\nb');
  const trunc = parseNativeToolArguments('{"path":"/tmp/x');
  assert.equal(trunc.ok, false);
  assert.equal(trunc.kind, 'truncated');
  const junk = parseNativeToolArguments('not json at all');
  assert.equal(junk.ok, false);
});

test('parseActionMatches isolates a malformed block without losing valid ones', () => {
  const matches = [
    { 1: '{"tool":"read_file","path":"/tmp/a"}' },
    { 1: '{"tool":"write_file","path":"/tmp/b","content":"x\ny"}' },
    { 1: '{"tool":"read_file","path":"/tmp/c' },
  ];
  const r = parseActionMatches(matches);
  assert.equal(r.acts.length, 2);
  assert.equal(r.failures.length, 1);
  assert.equal(r.failures[0].index, 2);
  assert.equal(r.failures[0].kind, 'truncated');
  assert.equal(r.acts[1].content, 'x\ny');
});

test('empty input fails closed', () => {
  const r = parseActionJson('   ');
  assert.equal(r.ok, false);
  assert.equal(r.kind, 'empty');
});
