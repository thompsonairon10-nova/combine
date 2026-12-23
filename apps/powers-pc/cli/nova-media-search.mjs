import fs from 'node:fs';
import path from 'node:path';

const MEDIA_EXTS = new Set(['.mp4', '.mov', '.mkv', '.webm', '.mp3', '.wav', '.m4a']);
const TRANSCRIPT_EXTS = new Set(['.srt', '.vtt', '.txt', '.json']);

function parseSrtOrVtt(content) {
  const clips = [];
  const blocks = String(content || '').replace(/\r\n/g, '\n').split(/\n\n+/);
  for (const block of blocks) {
    const lines = block.split('\n').map(l => l.trim()).filter(Boolean);
    const tsIdx = lines.findIndex(l => l.includes('-->'));
    if (tsIdx === -1) continue;
    const [start, end] = lines[tsIdx].split('-->').map(s => s.trim().split(/\s+/)[0]);
    const text = lines.slice(tsIdx + 1).join(' ').trim();
    if (text) clips.push({ start, end, text });
  }
  return clips;
}

function walkFiles(dir, out = [], depth = 0) {
  if (depth > 5 || !fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.name.startsWith('.') || entry.name === 'node_modules') continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walkFiles(full, out, depth + 1);
    else out.push(full);
  }
  return out;
}

export function searchMedia(query, opts = {}) {
  const q = String(query || '').trim().toLowerCase();
  if (!q) return { ok: false, error: 'query required', matches: [] };
  const root = path.resolve(opts.dir || process.cwd());
  const limit = Math.max(1, Math.min(50, Number(opts.limit || 15) || 15));
  const terms = q.split(/\s+/).filter(Boolean);
  const files = walkFiles(root);
  const matches = [];

  for (const file of files) {
    const ext = path.extname(file).toLowerCase();
    const rel = path.relative(root, file);
    if (TRANSCRIPT_EXTS.has(ext)) {
      let raw = '';
      try { raw = fs.readFileSync(file, 'utf8'); } catch { continue; }
      if (ext === '.srt' || ext === '.vtt') {
        for (const clip of parseSrtOrVtt(raw)) {
          const hay = clip.text.toLowerCase();
          const hits = terms.filter(t => hay.includes(t)).length;
          if (hits > 0) matches.push({ file: rel, start: clip.start, end: clip.end, text: clip.text, score: hits / terms.length });
        }
      } else {
        const hay = raw.toLowerCase();
        const hits = terms.filter(t => hay.includes(t)).length;
        if (hits > 0) matches.push({ file: rel, start: '00:00:00', end: null, text: raw.slice(0, 240).replace(/\s+/g, ' '), score: hits / terms.length });
      }
    } else if (MEDIA_EXTS.has(ext)) {
      const hay = rel.toLowerCase();
      const hits = terms.filter(t => hay.includes(t)).length;
      if (hits > 0) matches.push({ file: rel, start: '00:00:00', end: null, text: `media file: ${rel}`, score: hits / terms.length });
    }
  }

  matches.sort((a, b) => b.score - a.score);
  return { ok: true, root, query, count: matches.length, matches: matches.slice(0, limit) };
}
