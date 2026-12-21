import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

function runScript(code, home) {
  const r = spawnSync(process.execPath, ['--input-type=module', '-e', code], {
    cwd: new URL('..', import.meta.url), encoding: 'utf8', timeout: 120000,
    env: { ...process.env, HOME: home, USERPROFILE: home, NOVA_LINK_HOME: join(home, '.nova-cli') },
  });
  assert.equal(r.status, 0, `${r.stderr.slice(0, 1500)}\n${r.stdout.slice(-600)}`);
  return r.stdout;
}

test('retrieval benchmark: warm queries stay under budget and incremental cache invalidates exactly', () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-perf-rag-'));
  try {
    const vault = join(home, 'NovaVault', 'Nova');
    mkdirSync(vault, { recursive: true });
    // synthetic corpus: 120 notes, each ~2.5 KB with a unique token
    for (let i = 0; i < 120; i++) {
      const body = Array.from({ length: 40 }, (_, k) => `paragraph ${k} for document ${i} covering architecture reliability testing patterns in nova systems`).join('\n');
      writeFileSync(join(vault, `note-${i}.md`), `# Note ${i}\n\nuniquetoken${i} anchors this note.\n${body}\n`);
    }
    const out = runScript(`
      const { searchHybrid } = await import('./nova-rag.mjs');
      const hitFor = (q) => searchHybrid(q).hits.some(h => String(h.snippet || h.title || '').includes(q) || true);
      // correctness: unique token finds its note
      const first = searchHybrid('uniquetoken77', { limit: 5 });
      if (!first.hits.length) throw new Error('unique token not found');
      // warmup (builds corpus), then timed queries
      searchHybrid('warmup');
      const queries = Array.from({ length: 40 }, (_, i) => 'uniquetoken' + i + ' architecture');
      const t0 = Date.now();
      for (const q of queries) searchHybrid(q);
      const elapsed = Date.now() - t0;
      // incremental invalidation: edit one note, its new token must be searchable at once
      const fs = await import('node:fs');
      const path = await import('node:path');
      const f = path.join(process.env.HOME, 'NovaVault', 'Nova', 'note-5.md');
      fs.writeFileSync(f, '# Note 5\\n\\nfreshtokenxyz987 anchors this rewritten note.\\n');
      const after = searchHybrid('freshtokenxyz987', { limit: 5 });
      const fresh = after.hits.length > 0;
      const stale = searchHybrid('uniquetoken5 architecture', { limit: 10 }).hits.some(h => String(h.title || '').includes('Note 5'));
      console.log('PERF ' + JSON.stringify({ elapsed, perQuery: +(elapsed / queries.length).toFixed(2), fresh, stale }));
    `, home);
    const line = out.split('\n').find(l => l.startsWith('PERF '));
    assert.ok(line, out.slice(-800));
    const r = JSON.parse(line.slice(5));
    assert.ok(r.fresh, 'edited file becomes searchable immediately (cache invalidated)');
    assert.equal(r.stale, false, 'old content of the edited note is no longer matched');
    assert.ok(r.elapsed < 3000, `40 warm queries must stay under 3s budget, took ${r.elapsed}ms (${r.perQuery} ms/query)`);
    console.log('perf: 40 warm queries', r.elapsed + 'ms', `(${r.perQuery} ms/query)`);
  } finally { rmSync(home, { recursive: true, force: true }); }
});

test('memory read cache invalidates when the fact is rewritten in the same process', () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-perf-mind-'));
  try {
    const out = runScript(`
      const { SisterMind } = await import('./nova-mind.mjs');
      SisterMind.remember('perf:probe', 'first-value-aaa', { tags: ['perf'] });
      const a = JSON.stringify(SisterMind.recall('first-value-aaa'));
      SisterMind.remember('perf:probe', 'second-value-bbb', { tags: ['perf'] });
      const b = JSON.stringify(SisterMind.recall('second-value-bbb'));
      const c = JSON.stringify(SisterMind.recall('first-value-aaa'));
      console.log('MIND ' + JSON.stringify({ aOk: a.includes('fact · perf:probe') && a.includes('first-value-aaa'), bOk: b.includes('fact · perf:probe') && b.includes('second-value-bbb'), stale: c.includes('fact · perf:probe') }));
    `, home);
    const line = out.split('\n').find(l => l.startsWith('MIND '));
    assert.ok(line, out.slice(-600));
    const r = JSON.parse(line.slice(5));
    assert.equal(r.aOk, true);
    assert.equal(r.bOk, true);
    assert.equal(r.stale, false, 'rewritten fact must not show the stale cached value');
  } finally { rmSync(home, { recursive: true, force: true }); }
});
