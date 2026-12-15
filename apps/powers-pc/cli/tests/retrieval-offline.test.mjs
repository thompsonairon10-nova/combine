import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

test('local retrieval refreshes changed files and excludes credential files', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-rag-test-'));
  try {
    const code = `
      import assert from 'node:assert/strict';
      import fs from 'node:fs';
      import path from 'node:path';
      import {searchHybrid, logExperience} from './nova-rag.mjs';
      const root = path.join(process.env.HOME,'NovaVault','Nova');
      fs.mkdirSync(root,{recursive:true});
      const file = path.join(root,'notes.md');
      fs.writeFileSync(file,'# Test\\nquartzunique is the current local test document with enough text to index.');
      fs.writeFileSync(path.join(root,'credentials.md'),'hiddencredentialunique is a private test value and must never be indexed.');
      assert.ok(searchHybrid('quartzunique').hits.some(h=>h.source.endsWith('notes.md')));
      assert.equal(searchHybrid('hiddencredentialunique').hits.length,0);
      fs.writeFileSync(file,'# Test\\nzirconunique is the current local test document with enough text to index.');
      assert.ok(searchHybrid('zirconunique').hits.some(h=>h.source.endsWith('notes.md')));
      assert.equal(searchHybrid('quartzunique').hits.length,0);
      assert.equal(logExperience({task:'token=example-private-value',outcome:'unverified'}).ok,true);
      const log=fs.readFileSync(path.join(process.env.HOME,'.nova-cli/memory/experience.jsonl'),'utf8');
      assert.ok(!log.includes('example-private-value'));
    `;
    const r = spawnSync(process.execPath,['--input-type=module','-e',code],{
      cwd:new URL('..',import.meta.url),encoding:'utf8',timeout:30000,
      env:{...process.env,HOME:dir,USERPROFILE:dir,NOVA_LINK_HOME:join(dir,'.nova-cli')}
    });
    assert.equal(r.status,0,r.stderr.slice(0,1000));
  } finally { rmSync(dir,{recursive:true,force:true}); }
});
