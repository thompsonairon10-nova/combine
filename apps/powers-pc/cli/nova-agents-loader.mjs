import fs from 'node:fs';
import path from 'node:path';

const NAMES = ['AGENTS.md', 'codex.md', 'CODEX.md'];

export function loadMergedAgentsMd(startDir = process.cwd()) {
  const dirs = [];
  let cur = path.resolve(startDir);
  while (true) {
    dirs.push(cur);
    if (fs.existsSync(path.join(cur, '.git'))) break;
    const parent = path.dirname(cur);
    if (parent === cur) break;
    cur = parent;
  }
  dirs.reverse();
  const files = [];
  for (const d of dirs) {
    for (const name of NAMES) {
      const p = path.join(d, name);
      if (fs.existsSync(p)) {
        files.push({ path: p, content: fs.readFileSync(p, 'utf8') });
      }
    }
  }
  return {
    ok: true,
    count: files.length,
    files: files.map(f => f.path),
    merged: files.map(f => `# ${f.path}\n\n${f.content.trim()}`).join('\n\n---\n\n')
  };
}
