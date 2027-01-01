import { execFile } from 'node:child_process';
import { existsSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';

// Only use an explicitly installed helper outside the working repository.
export const diagnosticBinary = join(homedir(), '.nova-cli', 'bin',
  process.platform === 'win32' ? 'powers-diagnostic-v1.exe' : 'powers-diagnostic-v1');

export async function nativeDiagnostic(log, signal) {
  if (!log || signal?.aborted || process.env.NOVA_RUST_DIAGNOSTICS === '0' ||
      !existsSync(diagnosticBinary) || Buffer.byteLength(log) > 1048576) return null;
  return new Promise(resolve => {
    const child = execFile(diagnosticBinary, [], {
      timeout: 1500, killSignal: 'SIGKILL', maxBuffer: 256, windowsHide: true,
      cwd: homedir(), signal, env: process.platform === 'win32' ? { SystemRoot: process.env.SystemRoot } : {}
    }, (err, stdout) => {
      if (err || signal?.aborted) return resolve(null);
      const match = /^(storage|permission|dependency|compiler|test|error) ([1-9]\d{0,6})$/.exec(stdout.trim());
      if (!match) return resolve(null);
      const line = Number(match[2]);
      const excerpt = log.split('\n', line)[line-1]?.trim();
      resolve(excerpt ? { engine: 'rust', category: match[1], outputLine: line, excerpt: excerpt.slice(0, 240) } : null);
    });
    child.stdin?.on('error', () => resolve(null));
    child.stdin?.end(log);
  }).catch(() => null);
}
