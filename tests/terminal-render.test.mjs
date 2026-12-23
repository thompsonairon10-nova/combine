import test from 'node:test';
import assert from 'node:assert/strict';
import { visibleWidth, fitLine, physicalRows } from '../nova-terminal-render.mjs';

test('visibleWidth ignores ANSI escape sequences', () => {
  assert.equal(visibleWidth('plain'), 5);
  assert.equal(visibleWidth('\x1b[1m\x1b[38;2;1;2;3mcolored\x1b[0m'), 7);
  assert.equal(visibleWidth(''), 0);
});

test('fitLine truncates long lines to the width with an ellipsis', () => {
  const out = fitLine('abcdefghij', 5);
  assert.equal(visibleWidth(out), 5);
  assert.ok(out.endsWith('…'));
});

test('fitLine leaves short lines untouched', () => {
  assert.equal(fitLine('short', 80), 'short');
  assert.equal(fitLine('\x1b[1mshort\x1b[0m', 80), '\x1b[1mshort\x1b[0m');
});

test('fitLine preserves ANSI sequences and appends reset when truncated', () => {
  const out = fitLine('\x1b[1mabcdefghij\x1b[0m', 5);
  assert.equal(visibleWidth(out), 5);
  assert.ok(out.includes('\x1b[1m'), 'opening ANSI preserved');
  assert.ok(out.endsWith('\x1b[0m'), 'reset appended after truncation');
});

test('fitLine at exactly width does not truncate', () => {
  assert.equal(fitLine('abcde', 5), 'abcde');
});

test('physicalRows counts wrapped rows like the terminal', () => {
  assert.equal(physicalRows(['abc'], 10), 1);
  assert.equal(physicalRows(['a'.repeat(25)], 10), 3);
  assert.equal(physicalRows([''], 10), 1);
  assert.equal(physicalRows(['abc', 'a'.repeat(21), 'x'], 10), 1 + 3 + 1);
});

test('fitted lines always occupy exactly one physical row', () => {
  // The invariant the repaint math depends on: after fitLine, every
  // line is one row at any terminal width >= 20.
  const cols = 60;
  const lines = [
    'Slash commands (↑/↓ move · Enter select · Esc cancel) /' + 'x'.repeat(80),
    '   /adversarial_swarm     Model-assisted builder/verifier/red-team review (task) with a very long description that keeps going and going',
    'short',
  ].map(l => fitLine(l, cols));
  assert.equal(physicalRows(lines, cols), lines.length);
});
