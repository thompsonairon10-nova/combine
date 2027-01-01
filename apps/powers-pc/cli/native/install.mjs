import { spawnSync } from 'node:child_process';
import { mkdirSync, renameSync, rmSync } from 'node:fs';
import { dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { diagnosticBinary } from './powers-diagnostic.mjs';

const source = fileURLToPath(new URL('./powers_diagnostic.rs', import.meta.url));
const temp = diagnosticBinary + '.' + process.pid + '.tmp' + (process.platform === 'win32' ? '.exe' : '');
mkdirSync(dirname(diagnosticBinary), { recursive: true, mode: 0o700 });
try {
  const build = spawnSync('rustc', ['--edition=2021', '-O', source, '-o', temp], { stdio: 'inherit' });
  if (build.error) throw build.error;
  if (build.status !== 0) throw new Error('Rust compilation failed. Existing helper retained.');
  renameSync(temp, diagnosticBinary);
  console.log('Installed ' + diagnosticBinary);
} finally {
  rmSync(temp, { force: true });
}
