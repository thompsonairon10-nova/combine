import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';

const LIMIT = 1024 * 1024;
const quote = s => JSON.stringify(s);

// Candidate tests run with an empty environment and an OS sandbox on macOS.
// The test may import ./candidate.mjs. No project files are copied implicitly.
export function previewSource(candidate, testSource = '') {
  if (typeof candidate !== 'string' || Buffer.byteLength(candidate) > LIMIT ||
      typeof testSource !== 'string' || Buffer.byteLength(testSource) > LIMIT)
    return { ok: false, error: 'Candidate and test must be text under 1 MiB each.' };
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'nova-sandbox-'));
  try {
    const file = path.join(dir, 'candidate.mjs');
    fs.writeFileSync(file, candidate, { mode: 0o600 });
    const env = { PATH: '/usr/bin:/bin', HOME: dir, TMPDIR: dir };
    const syntax = spawnSync(process.execPath, ['--check', file], {
      cwd: dir, env, timeout: 30000, encoding: 'utf8', maxBuffer: 65536
    });
    if (syntax.error || syntax.status !== 0)
      return { ok: false, stage: 'syntax', error: 'Candidate syntax check failed.' };
    if (!testSource) return { ok: true, verified: true, checks: ['syntax'] };
    if (process.platform !== 'darwin' || !fs.existsSync('/usr/bin/sandbox-exec'))
      return { ok: false, stage: 'test', error: 'An OS sandbox is unavailable for functional tests.' };
    fs.writeFileSync(path.join(dir, 'test.mjs'), testSource, { mode: 0o600 });
    const realDir = fs.realpathSync(dir);
    const profile = [
      '(version 1)', '(allow default)',
      '(deny network*)', '(deny process-fork)',
      '(deny process-exec (require-not (literal ' + quote(process.execPath) + ')))',
      '(deny file-write* (require-not (subpath ' + quote(realDir) + ')))',
      '(deny file-read* (require-all (subpath ' + quote(os.homedir()) + ') (require-not (literal ' + quote(process.execPath) + '))))',
      '(deny file-read* (subpath "/Volumes"))'
    ].join('\n');
    const result = spawnSync('/usr/bin/sandbox-exec',
      ['-p', profile, process.execPath, path.join(realDir, 'test.mjs')], {
        cwd: realDir, env, timeout: 30000, encoding: 'utf8', maxBuffer: 65536
      });
    if (result.error || result.status !== 0)
      return { ok: false, stage: 'test', error: 'Isolated functional test failed or could not run.', status: result.status };
    return { ok: true, verified: true, checks: ['syntax', 'isolated functional test'] };
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
}
