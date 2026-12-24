import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { mkdtempSync, rmSync, readFileSync, existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const HOME = mkdtempSync(join(tmpdir(), 'nova-site-awaken-'));
process.env.HOME = HOME;
process.env.USERPROFILE = HOME;
process.env.NOVA_LINK_HOME = join(HOME, '.nova-cli');
process.env.NOVA_SKILLS_DIR = join(HOME, 'skills');
process.env.NOVA_SKILL_REGISTRY = join(HOME, '.nova-cli', 'skill-registry.json');
process.env.NOVA_INTERACTION_REGISTRY = join(HOME, '.nova-cli', 'interaction-registry.json');
process.env.NOVA_INTERACTION_DIR = join(HOME, '.nova-cli', 'interaction');

const site = await import('../nova-site-awaken.mjs');
const engine = await import('../nova-interaction.mjs');

test.after(() => {
  site.resetSiteAwaken();
  try { rmSync(HOME, { recursive: true, force: true }); } catch {}
});

function listen(handler) {
  return new Promise((resolve) => {
    const server = createServer(handler);
    server.listen(0, '127.0.0.1', () => resolve(server));
  });
}

test('website jobs are detected without naming clone, reverse, learning, or skill', () => {
  assert.deepEqual(site.extractWebsites('go to https://example.com/docs'), ['https://example.com/docs']);
  assert.equal(site.siteCanHandle('visit www.example.com'), true);
  assert.equal(site.siteCanHandle('learn this topic'), false);
  assert.equal(site.extractWebsites('open https://user:pass@example.com')[0], undefined);
});

test('a website visit learns, reverses, clones, and creates a skill', async () => {
  const server = await listen((req, res) => {
    if (req.url === '/app.js') {
      res.writeHead(200, { 'content-type': 'application/javascript' });
      res.end('fetch("/api/notes")');
      return;
    }
    if (req.url === '/api/notes') {
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ notes: ['site-awaken'] }));
      return;
    }
    res.writeHead(200, { 'content-type': 'text/html' });
    res.end('<html><head><title>Site Awaken Demo</title><script src="/app.js"></script></head><body><h1>Hello site</h1><a href="/api/notes">notes</a></body></html>');
  });
  const url = `http://127.0.0.1:${server.address().port}/`;
  try {
    const result = await site.awakenSite({ url });
    assert.equal(result.ok, true);
    assert.deepEqual(result.engines, ['learning', 'reverse', 'cloning', 'skill']);
    assert.equal(result.learn.ok, true);
    assert.equal(result.reverse.ok, true);
    assert.ok(result.reverse.routes >= 1);
    assert.equal(result.clone.ok, true);
    assert.equal(existsSync(result.clone.index), true);
    assert.match(readFileSync(result.clone.index, 'utf8'), /Hello site/);
    assert.equal(result.skill.ok, true);
    assert.equal(existsSync(result.skill.markdownPath), true);
    assert.match(readFileSync(result.skill.markdownPath, 'utf8'), /Site Awaken Demo|127\.0\.0\.1/);
    const again = await site.awakenSite({ url });
    assert.equal(again.reused, true);
    const viaEngine = await engine.runInteraction({ action: 'site-awaken', url, force: true });
    assert.equal(viaEngine.ok, true);
    assert.equal(viaEngine.skill.ok, true);
  } finally {
    server.close();
  }
});
