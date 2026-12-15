import test from 'node:test';
import assert from 'node:assert/strict';
import { terminalStepRecord, terminalStepResult, terminalChatFrame } from '../nova-terminal-step.mjs';

test('steps carry specific files, links and commands', () => {
  const read = terminalStepRecord({ tool: 'read_file', path: '/project/android-automation.md' });
  assert.equal(read.target, 'android-automation.md');
  assert.equal(read.details.path, '/project/android-automation.md');
  assert.equal(terminalStepRecord({ tool: 'run_command', command: 'ls -la /private' }).detail, 'ls');
  const web = terminalStepRecord({ tool: 'web_fetch', url: 'https://user:pass@example.org/path?token=x' });
  assert.deepEqual(web.sites, ['example.org']);
  assert.equal(web.details.url, 'https://example.org/path');
});
test('edit details distinguish proposed code from applied changes', () => {
  const act = { tool: 'edit_file', path: '/app/Page.tsx', replacement: "import React from 'react';\nconst Page = () => null;" };
  const rec = terminalStepRecord(act);
  assert.equal(rec.details.frameworks, 'React');
  assert.match(rec.details.proposed, /const Page/);
  const result = terminalStepResult(act, { ok: true, diff: '+const Page = () => null;' });
  assert.equal(result.id, rec.id);
  assert.equal(result.state, 'done');
  assert.match(result.diff, /const Page/);
});
test('protected files and credential lines stay out of the record', () => {
  assert.equal(terminalStepRecord({ tool: 'read_file', path: '/tmp/.env' }).target, undefined);
  assert.equal(terminalStepRecord({ tool: 'search_web', query: 'api_key=private' }).target, undefined);
  assert.equal(terminalStepRecord({ tool: 'run_command', command: 'sk-private' }).detail, undefined);
  const edit = terminalStepRecord({ tool: 'write_file', path: '/app/.env', content: 'VALUE=private' });
  assert.equal(edit.details, undefined);
  const code = terminalStepRecord({ tool: 'write_file', path: '/app/config.js', content: 'const password = "abc";\nconst count = 1;' });
  assert.doesNotMatch(code.details.proposed, /abc/);
});

test('source excerpts are limited to code files and protected paths stay private', () => {
  const read = { tool: 'read_file', path: '/app/Page.tsx' };
  terminalStepRecord(read);
  assert.match(terminalStepResult(read, { ok: true, content: '1: const count = 1;' }).source, /count/);
  const protectedRead = { tool: 'read_file', path: '/app/credentials.js' };
  terminalStepRecord(protectedRead);
  assert.equal(terminalStepResult(protectedRead, { content: 'private' }).source, undefined);
  const preview = { tool: 'edit_file', path: '/app/Page.tsx', preview: true, replacement: 'const x = 1;' };
  terminalStepRecord(preview);
  const result = terminalStepResult(preview, { ok: true, preview: true, diff: '+const x = 1;' });
  assert.equal(result.state, 'preview');
  assert.equal(result.diff, undefined);
});

test('public progress explains actions without exposing raw data', () => {
  const rec = terminalStepRecord({tool:'edit_file', path:'/app/Page.tsx', content:'private source'});
  assert.match(rec.progress, /updating Page.tsx to make the requested change/);
  assert.doesNotMatch(rec.progress, /private source|\/app/);
  const cmd = terminalStepRecord({tool:'run_command', command:'echo super-secret-value'});
  assert.doesNotMatch(cmd.progress, /echo|super-secret-value/);
  const frame = terminalChatFrame('Powers', 'First line\nSecond line');
  assert.equal(JSON.parse(frame.slice('[chat:message] '.length)).text, 'First line\nSecond line');
});
