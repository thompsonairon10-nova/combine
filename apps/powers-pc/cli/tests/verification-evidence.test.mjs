import test from 'node:test';
import assert from 'node:assert/strict';
import { verificationEvidence } from '../nova-verification-evidence.mjs';

test('large failures retain verdict, exit code, diagnostics and log reference', () => {
  const evidence = verificationEvidence({
    ok: false, verified: false, verdict: 'FAIL', exitCode: 2, timedOut: false,
    logPath: '/logs/run.log', output: 'x'.repeat(100000) + '\\nerror at end',
    locations: Array.from({length: 50}, () => ({file:'a.kt', line: 12, context:'e'.repeat(400)})),
  });
  assert.equal(evidence.verdict, 'FAIL');
  assert.equal(evidence.exitCode, 2);
  assert.equal(evidence.logPath, '/logs/run.log');
  assert.ok(evidence.outputTail.endsWith('error at end'));
  assert.equal(evidence.outputTruncated, true);
  assert.equal(evidence.locations.length, 8);
  assert.ok(JSON.stringify(evidence, null, 2).length < 12000);
});

test('successful short results retain their status', () => {
  const evidence = verificationEvidence({ok:true, verified:true, verdict:'PASS', exitCode:0, output:'all passed'});
  assert.equal(evidence.verified, true);
  assert.equal(evidence.outputTruncated, false);
  assert.equal(evidence.outputTail, 'all passed');
});

test('escaped output stays within the phone limit', () => {
  const evidence = verificationEvidence({
    ok:false, verdict:'FAIL', exitCode:1, output:'\u0000'.repeat(10000),
    locations: Array.from({length:8}, () => ({file:'\u0000'.repeat(250), context:'\u0000'.repeat(180)})),
  });
  assert.ok(JSON.stringify(evidence, null, 2).length <= 12000);
  assert.equal(evidence.outputTruncated, true);
});
