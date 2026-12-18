import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

export function runInSandbox(command, opts = {}) {
  const cmd = String(command || '').trim();
  if (!cmd) return { ok: false, error: 'command required' };
  const cwd = path.resolve(opts.cwd || process.cwd());
  const dockerCheck = spawnSync('docker', ['info'], { encoding: 'utf8', timeout: 5000 });
  if (dockerCheck.status === 0) {
    const image = opts.image || 'node:22-slim';
    const args = ['run', '--rm', '-v', `${cwd}:/workspace`, '-w', '/workspace', image, 'bash', '-lc', cmd];
    const r = spawnSync('docker', args, { encoding: 'utf8', timeout: opts.timeoutMs || 120000 });
    return { ok: r.status === 0, mode: 'docker', image, code: r.status ?? 1, stdout: r.stdout || '', stderr: r.stderr || '' };
  }
  const wtDir = fs.mkdtempSync(path.join(os.tmpdir(), 'nova-sandbox-'));
  const wtAdd = spawnSync('git', ['-C', cwd, 'worktree', 'add', '--detach', wtDir], { encoding: 'utf8' });
  const runCwd = wtAdd.status === 0 ? wtDir : cwd;
  const r = spawnSync('bash', ['-lc', cmd], { cwd: runCwd, encoding: 'utf8', timeout: opts.timeoutMs || 120000 });
  if (wtAdd.status === 0) spawnSync('git', ['-C', cwd, 'worktree', 'remove', '--force', wtDir], { encoding: 'utf8' });
  else fs.rmSync(wtDir, { recursive: true, force: true });
  return { ok: r.status === 0, mode: wtAdd.status === 0 ? 'git-worktree' : 'local-fallback', code: r.status ?? 1, stdout: r.stdout || '', stderr: r.stderr || '' };
}
