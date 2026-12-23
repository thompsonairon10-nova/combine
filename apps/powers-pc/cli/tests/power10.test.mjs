import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

test('Power-10 skill and runtime guidance are present', () => {
  const read = path => readFileSync(new URL(path, import.meta.url), 'utf8');
  const skill = read('../skills/youtube-powerful-10.md');
  for (let i = 1; i <= 10; i++) assert.ok(skill.includes(`**${i}.`));
  assert.ok(read('../nova-powers.mjs').includes('youtube-powerful-10'));
  assert.ok(read('../generated/youtube-10-powerful-things.md').includes('youtube.com/watch?'));
});
