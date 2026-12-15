import { readFileSync, existsSync, realpathSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { dirname, resolve, relative, isAbsolute, basename } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const root = existsSync(resolve(here, 'generated/document-index.json')) ? here : resolve(here, '../../..');
let cached;
function index() {
  if (!cached) {
    try { cached = JSON.parse(readFileSync(resolve(root, 'generated/document-index.json'), 'utf8')).documents; }
    catch { cached = []; }
  }
  return cached;
}
export function searchDocuments(query = '') {
  const words = String(query).toLowerCase().trim().split(/\s+/).filter(Boolean);
  return index().filter(d => words.every(w => (d.path + '\n' + d.headings.map(h => h.title).join('\n')).toLowerCase().includes(w)))
    .map(({ path, headings, embedded }) => ({ path, headings, embedded }));
}
export function readIndexedDocument(file) {
  let absolute = resolve(file);
  try { absolute = existsSync(absolute) ? realpathSync(absolute) : resolve(realpathSync(dirname(absolute)), basename(absolute)); } catch {}
  const rel = relative(root, absolute).replace(/\\/g, '/');
  if (!rel || rel.startsWith('../') || isAbsolute(rel)) return readFileSync(absolute, 'utf8');
  const entry = index().find(d => d.path === rel);
  if (existsSync(absolute)) {
    const raw = readFileSync(absolute);
    const hash = createHash('sha256').update(raw).digest('hex');
    if (entry?.embedded && hash === entry.sha256) return entry.text;
    return raw.toString('utf8');
  }
  if (entry?.embedded) return entry.text;
  throw new Error('Document text is unavailable.');
}
