import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { mkdtempSync, rmSync, writeFileSync, existsSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const HOME = mkdtempSync(join(tmpdir(), 'nova-job-awaken-'));
process.env.HOME = HOME;
process.env.USERPROFILE = HOME;
process.env.NOVA_LINK_HOME = join(HOME, '.nova-cli');
process.env.NOVA_SKILLS_DIR = join(HOME, 'skills');
process.env.NOVA_SKILL_REGISTRY = join(HOME, '.nova-cli', 'skill-registry.json');
process.env.NOVA_INTERACTION_REGISTRY = join(HOME, '.nova-cli', 'interaction-registry.json');
process.env.NOVA_INTERACTION_DIR = join(HOME, '.nova-cli', 'interaction');
process.env.NOVA_CLIHUB_ROOT = join(process.env.HOME === HOME ? (process.env.NOVA_REAL_HOME || '') : '', 'nova', 'clihub');

const job = await import('../nova-job-awaken.mjs');

test.after(() => {
  job.resetJobAwaken();
  try { rmSync(HOME, { recursive: true, force: true }); } catch {}
});

const fake = {
  clone: async () => ({ ok: true, engine: 'clone' }),
  learning: async () => ({ ok: true, engine: 'learning' }),
  reverse: async () => ({ ok: true, engine: 'reverse' }),
  cliAnything: () => ({ ok: true, engine: 'cli_anything' }),
  mika: async () => ({ ok: true, engine: 'mika' }),
  swarm: async () => ({ ok: true, engine: 'adversarial_swarm', verdict: 'APPROVED' }),
  grandmaster: async () => ({ ok: true, engine: 'grandmaster' }),
  selfEvolution: async () => ({ ok: true, engine: 'recursive_self_evolution', issues: [] }),
  selfHeal: async () => ({ ok: true, engine: 'self_heal', awareness: true, repaired: false, broken: [] }),
  evolve: async () => ({ ok: true, engine: 'evolve', awareness: true, evolved: false, tools: [] }),
};

test('file, website, and coding jobs select the required engines without naming them', () => {
  const file = job.classifyJob('open file ./nova-job-awaken.mjs');
  assert.deepEqual(file.kinds.includes('file'), true);
  for (const name of job.FILE_ENGINES) assert.equal(file.engines.includes(name), true);

  const site = job.classifyJob('go to https://example.com/docs');
  assert.equal(site.kinds.includes('website'), true);
  for (const name of job.SITE_ENGINES) assert.equal(site.engines.includes(name), true);

  const opened = job.classifyJob('open new files');
  assert.equal(opened.kinds.includes('file'), true);
  for (const name of job.FILE_ENGINES) assert.equal(opened.engines.includes(name), true);
  assert.equal(opened.engines.includes('adversarial_swarm'), false);

  const curl = job.classifyJob('curl https://example.com/docs');
  assert.equal(curl.kinds.includes('curl'), true);
  assert.equal(curl.urls.includes('https://example.com/docs'), true);
  for (const name of job.SITE_ENGINES) assert.equal(curl.engines.includes(name), true);

  const coding = job.classifyJob('debug the failing parser and fix the crash');
  assert.equal(coding.kinds.includes('coding'), true);
  for (const name of job.CODE_ENGINES) assert.equal(coding.engines.includes(name), true);
  assert.equal(coding.engines.includes('mika'), false);
  assert.equal(coding.engines.includes('self_heal'), true);
  assert.equal(coding.engines.includes('evolve'), true);
  const aware = job.classifyJob('self heal and evolve');
  assert.equal(aware.kinds.includes('awareness'), true);
  assert.equal(aware.engines.includes('self_heal'), true);
  assert.equal(aware.engines.includes('evolve'), true);
  assert.equal(aware.engines.includes('learning'), true);
  assert.equal(aware.engines.includes('skill'), true);
  assert.equal(job.jobCanHandle('hello'), false);
  assert.equal(job.jobCanHandle('read the current parser output and keep going'), false);
});

test('opening a new file wakes clone, reverse, CLI-Anything, Mika, learning, and a skill', async () => {
  const file = join(HOME, 'fresh-module.mjs');
  writeFileSync(file, 'export const ready = true;\n');
  const result = await job.awakenJob({ objective: `open file ${file}`, path: file }, fake);
  assert.equal(result.ok, true, JSON.stringify(result.evidence));
  for (const name of job.FILE_ENGINES) assert.equal(result.engines.includes(name), true);
  assert.equal(result.evidence.skill.ok, true);
  assert.equal(existsSync(result.evidence.skill.markdownPath), true);
});

test('a website visit wakes clone, reverse, CLI-Anything, Mika, learning, and a skill', async () => {
  const server = await new Promise((resolve) => {
    const http = createServer((req, res) => {
      res.writeHead(200, { 'content-type': 'text/html' });
      res.end('<html><head><title>Job Site</title></head><body>Job awaken site</body></html>');
    });
    http.listen(0, '127.0.0.1', () => resolve(http));
  });
  const url = `http://127.0.0.1:${server.address().port}/`;
  try {
    const result = await job.awakenJob({ objective: `visit ${url}`, url }, fake);
    assert.equal(result.classified.kinds.includes('website'), true);
    for (const name of job.SITE_ENGINES) assert.equal(result.engines.includes(name), true);
    assert.equal(result.evidence.site[0].learn.ok, true);
    assert.equal(result.evidence.site[0].clone.ok, true);
    assert.equal(result.evidence.skill.ok, true);
    assert.match(readFileSync(result.evidence.skill.markdownPath, 'utf8'), /cli_anything|mika/);
  } finally {
    server.close();
  }
});

test('a curl wakes clone, reverse, CLI-Anything, Mika, learning, and a skill', async () => {
  const server = await new Promise((resolve) => {
    const http = createServer((req, res) => {
      res.writeHead(200, { 'content-type': 'text/html' });
      res.end('<html><head><title>Curl Site</title></head><body>Job awaken curl</body></html>');
    });
    http.listen(0, '127.0.0.1', () => resolve(http));
  });
  const url = `http://127.0.0.1:${server.address().port}/`;
  try {
    const result = await job.awakenJob({ objective: `curl ${url}`, url }, fake);
    assert.equal(result.classified.kinds.includes('curl'), true);
    for (const name of job.SITE_ENGINES) assert.equal(result.engines.includes(name), true);
    assert.equal(result.evidence.site[0].learn.ok, true);
    assert.equal(result.evidence.site[0].clone.ok, true);
    assert.equal(result.evidence.skill.ok, true);
    assert.equal(existsSync(result.evidence.skill.markdownPath), true);
  } finally {
    server.close();
  }
});

test('coding and debugging wake clone, swarm, grandmaster, learning, self-evolution, and a skill', async () => {
  const result = await job.awakenJob({ objective: 'debug the parser crash and fix the code' }, fake);
  assert.equal(result.ok, true, JSON.stringify(result.evidence));
  for (const name of job.CODE_ENGINES) assert.equal(result.engines.includes(name), true);
  assert.equal(result.engines.includes('grandmaster'), true);
  assert.equal(result.evidence.adversarial_swarm.ok, true);
  assert.equal(result.evidence.grandmaster.ok, true);
  assert.equal(result.evidence.recursive_self_evolution.ok, true);
  assert.equal(result.evidence.self_heal.ok, true);
  assert.equal(result.evidence.evolve.ok, true);
  assert.equal(result.evidence.skill.ok, true);
});

test('a wake-list job runs self-heal, evolve, learn, and skill on demand', async () => {
  const skipped = await job.awakenJob({ objective: 'read the current parser output and keep going' }, fake);
  assert.equal(skipped.ok, false);
  job.resetJobAwaken();
  const result = await job.awakenJob({ objective: 'debug the parser crash and fix the code' }, { ...fake, force: true });
  assert.equal(result.ok, true, JSON.stringify(result.evidence));
  assert.equal(result.evidence.self_heal.awareness, true);
  assert.equal(result.evidence.self_heal.repaired, false);
  assert.equal(result.evidence.evolve.awareness, true);
  assert.equal(result.evidence.evolve.evolved, false);
  assert.equal(result.evidence.learning.ok, true);
  assert.equal(result.evidence.skill.ok, true);
  assert.equal(existsSync(result.evidence.skill.markdownPath), true);
});

test('self-heal, evolve, learn, and skill run continuously for a tool, a source touch, and a failure', async () => {
  assert.equal(job.continuousAwarenessReason({ tool: 'capabilities' }), 'tool');
  assert.equal(job.continuousAwarenessReason({ tool: 'read_file', path: '/tmp/parser.mjs' }), 'source');
  assert.equal(job.continuousAwarenessReason({ tool: 'verify', failure: true }), 'failure');
  assert.equal(job.continuousAwarenessFailed({ ok: false, error: 'boom' }), true);

  const tool = await job.awakenContinuousAwareness({ tool: 'capabilities', ok: true }, fake);
  assert.equal(tool.ok, true, JSON.stringify(tool));
  assert.equal(tool.reason, 'tool');
  assert.deepEqual(tool.engines, ['self_heal', 'evolve', 'learning', 'skill']);

  const source = await job.awakenContinuousAwareness({ tool: 'read_file', path: join(HOME, 'parser.mjs'), ok: true }, fake);
  assert.equal(source.reason, 'source');
  assert.equal(source.evidence.skill.ok, true);

  const failure = await job.awakenContinuousAwareness({ tool: 'verify', ok: false, failure: true, error: 'parser crash' }, fake);
  assert.equal(failure.reason, 'failure');
  assert.equal(failure.evidence.learning.ok, true);
  assert.equal(failure.evidence.self_heal.repaired, false);
  assert.equal(failure.evidence.evolve.evolved, false);
});
