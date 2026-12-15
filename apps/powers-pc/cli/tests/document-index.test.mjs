import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync, unlinkSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { createHash } from 'node:crypto';
import { searchDocuments } from '../nova-document-index.mjs';

test('compiled index is searchable', () => {
  assert.ok(searchDocuments('claude-design').some(d => d.path.includes('claude-design')));
});
test('changed Markdown wins and missing text falls back to the compiled record', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-doc-index-test-'));
  try {
    mkdirSync(join(dir, 'generated'));
    writeFileSync(join(dir, 'nova-document-index.mjs'), readFileSync(new URL('../nova-document-index.mjs', import.meta.url)));
    const text = '# Original\n';
    const sha256 = createHash('sha256').update(text).digest('hex');
    writeFileSync(join(dir, 'generated/document-index.json'), JSON.stringify({
      documents: [{ path: 'README.md', sha256, embedded: true, text, headings: [] }]
    }));
    const mod = await import(pathToFileURL(join(dir, 'nova-document-index.mjs')).href);
    const file = join(dir, 'README.md');
    writeFileSync(file, text);
    assert.equal(mod.readIndexedDocument(file), text);
    writeFileSync(file, '# Changed\n');
    assert.equal(mod.readIndexedDocument(file), '# Changed\n');
    unlinkSync(file);
    assert.equal(mod.readIndexedDocument(file), text);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
