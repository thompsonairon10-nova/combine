import { execFile } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';

const source = readFileSync(new URL('./powers_diagnostic.rs', import.meta.url));
const version = createHash('sha256').update(source).digest('hex').slice(0,24);
export const diagnosticBinary = join(homedir(), '.nova-cli', 'bin',
  'powers-diagnostic-v2-' + version + (process.platform === 'win32' ? '.exe' : ''));

async function* chunks(err, out) {
  for (const text of [err, out]) {
    for (let start = 0; start < text.length;) {
      let end = Math.min(start + 65536, text.length);
      if (end < text.length && /[\uD800-\uDBFF]/.test(text[end-1])) end--;
      yield Buffer.from(text.slice(start, end));
      start = end;
    }
  }
}

export async function nativeDiagnostic(stderr, stdout, signal) {
  if ((!stderr && !stdout) || signal?.aborted || process.env.NOVA_RUST_DIAGNOSTICS === '0' ||
      !existsSync(diagnosticBinary)) return null;
  return new Promise(resolve => {
    const child = execFile(diagnosticBinary, [String(Buffer.byteLength(stderr))], {
      timeout: 1500, killSignal: 'SIGKILL', maxBuffer: 256, windowsHide: true,
      cwd: homedir(), signal, env: process.platform === 'win32' ? { SystemRoot: process.env.SystemRoot } : {}
    }, (err, output) => {
      if (err || signal?.aborted) return resolve(null);
      const match = /^v2 (stderr|stdout) (storage|permission|dependency|compiler|test|error) ([1-9]\d{0,8})$/.exec(output.trim());
      if (!match) return resolve(null);
      const [,stream,category,number] = match;
      const log = stream === 'stderr' ? stderr : stdout;
      const outputLine = Number(number);
      if (!log || outputLine > log.length) return resolve(null);
      let pos = 0;
      for (let n = 1; n < outputLine; n++) {
        pos = log.indexOf('\n',pos) + 1;
        if (!pos) return resolve(null);
      }
      if (pos >= log.length || log[pos] === '\n') return resolve(null);
      resolve({engine:'rust',category,stream,outputLine});
    });
    if (!child.stdin) return resolve(null);
    pipeline(Readable.from(chunks(stderr,stdout), {objectMode:false}), child.stdin)
      .catch(() => { child.kill('SIGKILL'); resolve(null); });
  }).catch(() => null);
}
