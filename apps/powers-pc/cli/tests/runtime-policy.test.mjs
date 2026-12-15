import test from 'node:test';
import assert from 'node:assert/strict';
import { executionLane, runtimeBudget, relevantFacts } from '../nova-runtime-policy.mjs';

test('simple requests stay fast and work requests retain a work budget', () => {
  assert.equal(executionLane('Hello'), 'fast');
  assert.equal(executionLane('What is wrong with this build?'), 'work');
  assert.equal(executionLane('Review cross-system architecture'), 'deep');
});
test('failures escalate and successful progress can de-escalate', () => {
  assert.equal(executionLane('Hello', 2), 'deep');
  assert.equal(executionLane('Hello', 0), 'fast');
});
test('resource pressure reduces parallel work', () => {
  assert.equal(runtimeBudget('work', { freeBytes: 100, totalBytes: 10000 }).parallelReads, 1);
  assert.equal(runtimeBudget('work', { freeBytes: 5e9, totalBytes: 10e9, loadPerCpu: 1 }).parallelReads, 1);
  assert.equal(runtimeBudget('work', { freeBytes: 5e9, totalBytes: 10e9, loadPerCpu: 0.2 }).parallelReads, 2);
  assert.ok(runtimeBudget('fast').contextTokens < runtimeBudget('deep').contextTokens);
});
test('memory selection is bounded and excludes credential fields', () => {
  const facts = { 'build system': { value: 'Gradle' }, 'build token': { value: 'private' }, 'other': { value: 'unrelated' } };
  assert.deepEqual(relevantFacts(facts, 'build Gradle').map(x => x.key), ['build system']);
  assert.deepEqual(relevantFacts(facts, 'hello'), []);
});
